/*
 * Copyright 2026 Oops Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.common.oops.core.browser.internal.navigation

import com.common.oops.core.model.browser.NavigationFeedbackState
import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-tab tokenized navigation lifecycle tracker:
 * `Idle -> Activated -> EngineLoading -> Completing -> Idle`.
 *
 * Each activation increments the tab's monotonic `eventId`. Engine callbacks carrying an older
 * event id are dropped. Background tabs update their own record only; UI reads the selected tab's
 * state via [activeStateFor].
 */
internal class NavigationFeedbackTracker {

    private data class TabLifecycle(
        val state: NavigationFeedbackState = NavigationFeedbackState(),
        val lastEventId: Long = 0L,
        val firstFrameRenderedForEvent: Boolean = false,
    )

    private val lifecycleByTab = ConcurrentHashMap<String, TabLifecycle>()
    private val lock = Any()

    fun activate(
        tabId: String,
        trigger: NavigationTrigger,
        hasLiveRenderedSurface: Boolean,
        hasEngineProgress: Boolean,
        barHiddenMode: BarHiddenMode,
        isPrivate: Boolean,
    ): NavigationFeedbackState = synchronized(lock) {
        val current = lifecycleByTab[tabId]
        if (trigger == NavigationTrigger.NonPageAction) {
            return current?.state?.normalized() ?: NavigationFeedbackState()
        }
        val nextEventId = (current?.lastEventId ?: 0L) + 1L
        val state = NavigationLoadFeedbackPolicy.activatedState(
            eventId = nextEventId,
            trigger = trigger,
            hasLiveRenderedSurface = hasLiveRenderedSurface,
            hasEngineProgress = hasEngineProgress,
            barHiddenMode = barHiddenMode,
            isPrivate = isPrivate,
        )
        lifecycleByTab[tabId] = TabLifecycle(
            state = state,
            lastEventId = nextEventId,
            firstFrameRenderedForEvent = false,
        )
        state
    }

    fun onFrameRendered(tabId: String, eventId: Long? = null): NavigationFeedbackState? = synchronized(lock) {
        val current = lifecycleByTab[tabId] ?: return null
        if (eventId != null && eventId != current.lastEventId) return null
        lifecycleByTab[tabId] = current.copy(firstFrameRenderedForEvent = true)
        current.state
    }

    fun onEngineLoading(
        tabId: String,
        progressStart: Int,
        eventId: Long? = null,
    ): NavigationFeedbackState? = synchronized(lock) {
        val current = lifecycleByTab[tabId] ?: if (eventId == null) {
            val nextId = 1L
            val state = NavigationFeedbackState.of(
                eventId = nextId,
                trigger = NavigationTrigger.LinkTap,
                phase = NavigationPhase.EngineLoading,
                showLoadingIndicator = true,
                progress = progressStart,
            )
            lifecycleByTab[tabId] = TabLifecycle(
                state = state,
                lastEventId = nextId,
                firstFrameRenderedForEvent = true,
            )
            return state
        } else {
            return null
        }
        if (eventId != null && eventId < current.lastEventId) return null
        if (eventId != null && eventId > current.lastEventId) return null
        val trigger = current.state.trigger ?: NavigationTrigger.LinkTap
        if (trigger == NavigationTrigger.NonPageAction) return current.state
        val next = current.state.copy(
            trigger = trigger,
            phase = NavigationPhase.EngineLoading,
            showLoadingIndicator = !current.state.suppressIndicatorForSubFrame,
            progress = progressStart.coerceIn(0, 100),
        ).normalized()
        lifecycleByTab[tabId] = current.copy(state = next)
        next
    }

    fun onProgress(
        tabId: String,
        progress: Int,
        eventId: Long? = null,
    ): NavigationFeedbackState? = synchronized(lock) {
        val current = lifecycleByTab[tabId] ?: return null
        if (eventId != null && eventId < current.lastEventId) return null
        if (eventId != null && eventId > current.lastEventId) return null
        val state = current.state
        if (state.phase == NavigationPhase.Idle || state.phase == NavigationPhase.Completing) {
            return state
        }
        val clamped = progress.coerceIn(0, 100)
        if (state.progress == clamped) return state
        val next = state.copy(progress = clamped).normalized()
        lifecycleByTab[tabId] = current.copy(state = next)
        next
    }

    fun onCompletion(
        tabId: String,
        success: Boolean,
        progressStop: Int,
        completedBeforeFirstRenderedFrame: Boolean? = null,
        eventId: Long? = null,
    ): NavigationFeedbackState? = synchronized(lock) {
        val current = lifecycleByTab[tabId] ?: return null
        if (eventId != null && eventId < current.lastEventId) return null
        if (eventId != null && eventId > current.lastEventId) return null
        val state = current.state
        if (state.phase == NavigationPhase.Idle) return state
        val trigger = state.trigger ?: NavigationTrigger.LinkTap
        val subFrame = completedBeforeFirstRenderedFrame ?: !current.firstFrameRenderedForEvent
        val decision = NavigationLoadFeedbackPolicy.decideOnCompletion(
            event = NavigationEvent(
                tabId = tabId,
                eventId = current.lastEventId,
                trigger = trigger,
                progress = progressStop.coerceIn(0, 100),
            ),
            completedBeforeFirstRenderedFrame = subFrame,
        )
        val nextProgress = if (success) {
            progressStop.coerceIn(0, 100)
        } else {
            state.progress.coerceIn(0, 100)
        }
        val next = state.copy(
            phase = NavigationPhase.Completing,
            showLoadingIndicator = decision.showLoadingIndicator && !decision.suppressIndicatorForSubFrame,
            progress = nextProgress,
            allowColdStartCover = decision.allowColdStartCover,
            revealBottomBar = decision.revealBottomBar,
            suppressIndicatorForSubFrame = decision.suppressIndicatorForSubFrame,
        ).normalized()
        lifecycleByTab[tabId] = current.copy(
            state = next,
            firstFrameRenderedForEvent = current.firstFrameRenderedForEvent || decision.suppressIndicatorForSubFrame,
        )
        next
    }

    fun settle(tabId: String, eventId: Long? = null): NavigationFeedbackState? = synchronized(lock) {
        val current = lifecycleByTab[tabId] ?: return null
        if (eventId != null && eventId < current.lastEventId) return null
        if (eventId != null && eventId > current.lastEventId) return null
        val state = current.state
        if (state.phase == NavigationPhase.Idle) return state
        val next = NavigationFeedbackState(eventId = current.lastEventId)
        lifecycleByTab[tabId] = TabLifecycle(
            state = next,
            lastEventId = current.lastEventId,
            firstFrameRenderedForEvent = false,
        )
        next
    }

    fun currentEventId(tabId: String): Long = lifecycleByTab[tabId]?.lastEventId ?: 0L

    fun currentState(tabId: String): NavigationFeedbackState? = lifecycleByTab[tabId]?.state?.normalized()

    fun activeStateFor(selectedTabId: String?): NavigationFeedbackState {
        if (selectedTabId == null) return NavigationFeedbackState()
        return lifecycleByTab[selectedTabId]?.state?.normalized() ?: NavigationFeedbackState()
    }

    fun removeTab(tabId: String) {
        lifecycleByTab.remove(tabId)
    }

    fun clearAll() {
        lifecycleByTab.clear()
    }
}
