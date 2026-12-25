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
package com.common.oops.core.browser.internal.state

import com.common.oops.core.browser.internal.navigation.BarHiddenMode
import com.common.oops.core.browser.internal.navigation.NavigationFeedbackTracker
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.NavigationFeedbackState
import com.common.oops.core.model.browser.NavigationTrigger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Isolates high-frequency transient load progress (`0..100`), loading flags, first-paint
 * state, and typed navigation feedback from [MultiTabStateStore] and room persistence snapshots so
 * progress ticks never allocate tab lists or trigger database autosaves.
 */
internal class ActiveTabProgressPublisher {

    data class TabProgressSnapshot(
        val isLoading: Boolean = false,
        val progress: Int = 0,
        val hasPaintedFirstFrame: Boolean = true,
        val pagePaintSequence: Int = 0,
        val feedback: NavigationFeedbackState = NavigationFeedbackState(),
    )

    private val perTabProgress = ConcurrentHashMap<String, TabProgressSnapshot>()
    private val feedbackTracker = NavigationFeedbackTracker()
    private val publishLock = Any()

    private val _activeProgressState = MutableStateFlow(ActiveTabProgressState())
    val activeProgressState: StateFlow<ActiveTabProgressState> = _activeProgressState.asStateFlow()

    fun snapshotFor(tabId: String): TabProgressSnapshot = perTabProgress[tabId] ?: TabProgressSnapshot()

    fun feedbackFor(tabId: String): NavigationFeedbackState = snapshotFor(tabId).feedback

    /**
     * Publishes optimistic activation feedback synchronously within the input handler. Returns the
     * feedback state carrying the new monotonic `eventId` for this tab.
     */
    fun onNavigationActivated(
        tabId: String,
        trigger: NavigationTrigger,
        hasLiveRenderedSurface: Boolean,
        hasEngineProgress: Boolean = false,
        barHiddenMode: BarHiddenMode = BarHiddenMode.Visible,
        isPrivate: Boolean = false,
        isSelectedTab: () -> Boolean,
    ): NavigationFeedbackState {
        val feedback = feedbackTracker.activate(
            tabId = tabId,
            trigger = trigger,
            hasLiveRenderedSurface = hasLiveRenderedSurface,
            hasEngineProgress = hasEngineProgress,
            barHiddenMode = barHiddenMode,
            isPrivate = isPrivate,
        )
        val updated = perTabProgress.compute(tabId) { _, existing ->
            val current = existing ?: TabProgressSnapshot()
            if (trigger == NavigationTrigger.NonPageAction) {
                current
            } else {
                current.copy(
                    isLoading = feedback.phase != com.common.oops.core.model.browser.NavigationPhase.Idle &&
                        feedback.showLoadingIndicator,
                    progress = feedback.progress,
                    hasPaintedFirstFrame = if (feedback.allowColdStartCover) false else current.hasPaintedFirstFrame,
                    feedback = feedback,
                )
            }
        } ?: return feedback
        publishIfSelected(tabId, updated, isSelectedTab)
        return feedback
    }

    fun onNavigationFrameRendered(tabId: String, eventId: Long? = null) {
        feedbackTracker.onFrameRendered(tabId, eventId)
    }

    fun onPageStart(
        tabId: String,
        progressStart: Int,
        eventId: Long? = null,
        isSelectedTab: () -> Boolean,
    ) {
        val feedback = feedbackTracker.onEngineLoading(tabId, progressStart, eventId)
        if (eventId != null && feedback == null) return
        updateTabProgress(tabId, isSelectedTab) { current ->
            current.copy(
                isLoading = true,
                progress = feedback?.progress ?: progressStart.coerceIn(0, 100),
                // A new document navigation clears the old painting; keep the previous-page
                // cover visible until the new document produces its first contentful paint.
                hasPaintedFirstFrame = false,
                feedback = feedback ?: current.feedback,
            )
        }
    }

    fun onProgressChange(
        tabId: String,
        progress: Int,
        eventId: Long? = null,
        isSelectedTab: () -> Boolean,
    ) {
        val clamped = progress.coerceIn(0, 100)
        val feedback = feedbackTracker.onProgress(tabId, clamped, eventId)
        if (eventId != null && feedback == null) return
        updateTabProgress(tabId, isSelectedTab) { current ->
            val nextFeedback = feedback ?: current.feedback
            val nextProgress = clamped
            if (current.progress == nextProgress && current.feedback == nextFeedback) {
                current
            } else {
                current.copy(progress = nextProgress, feedback = nextFeedback)
            }
        }
    }

    fun onPageStop(
        tabId: String,
        success: Boolean,
        hasRealPage: Boolean,
        progressStop: Int,
        eventId: Long? = null,
        completedBeforeFirstRenderedFrame: Boolean? = null,
        isSelectedTab: () -> Boolean,
    ) {
        val feedback = feedbackTracker.onCompletion(
            tabId = tabId,
            success = success,
            progressStop = progressStop,
            completedBeforeFirstRenderedFrame = completedBeforeFirstRenderedFrame,
            eventId = eventId,
        )
        if (eventId != null && feedback == null) return
        updateTabProgress(tabId, isSelectedTab) { current ->
            current.copy(
                isLoading = false,
                progress = feedback?.progress ?: progressStop.coerceIn(0, 100),
                hasPaintedFirstFrame = if (success && hasRealPage) true else current.hasPaintedFirstFrame,
                feedback = feedback ?: current.feedback,
            )
        }
    }

    fun onFirstFramePainted(
        tabId: String,
        eventId: Long? = null,
        isSelectedTab: () -> Boolean,
    ) {
        feedbackTracker.onFrameRendered(tabId, eventId)
        updateTabProgress(tabId, isSelectedTab) { current ->
            val nextFeedback = if (current.feedback.allowColdStartCover) {
                current.feedback.copy(allowColdStartCover = false)
            } else {
                current.feedback
            }
            current.copy(
                hasPaintedFirstFrame = true,
                pagePaintSequence = current.pagePaintSequence + 1,
                feedback = nextFeedback,
            )
        }
    }

    fun onLoadError(
        tabId: String,
        eventId: Long? = null,
        completedBeforeFirstRenderedFrame: Boolean? = null,
        isSelectedTab: () -> Boolean,
    ) {
        val currentSnapshot = perTabProgress[tabId] ?: TabProgressSnapshot()
        val feedback = feedbackTracker.onCompletion(
            tabId = tabId,
            success = false,
            progressStop = currentSnapshot.progress,
            completedBeforeFirstRenderedFrame = completedBeforeFirstRenderedFrame,
            eventId = eventId,
        )
        if (eventId != null && feedback == null) return
        updateTabProgress(tabId, isSelectedTab) { current ->
            current.copy(
                isLoading = false,
                hasPaintedFirstFrame = true,
                feedback = feedback ?: current.feedback,
            )
        }
    }

    fun settleNavigationFeedback(
        tabId: String,
        eventId: Long? = null,
        isSelectedTab: () -> Boolean,
    ) {
        val feedback = feedbackTracker.settle(tabId, eventId) ?: return
        updateTabProgress(tabId, isSelectedTab) { current ->
            current.copy(
                isLoading = false,
                feedback = feedback,
            )
        }
    }

    fun setHasPaintedFirstFrame(
        tabId: String,
        hasPaintedFirstFrame: Boolean,
        isSelectedTab: () -> Boolean,
    ) {
        updateTabProgress(tabId, isSelectedTab) { current ->
            val nextFeedback = if (hasPaintedFirstFrame && current.feedback.allowColdStartCover) {
                current.feedback.copy(allowColdStartCover = false)
            } else {
                current.feedback
            }
            if (current.hasPaintedFirstFrame == hasPaintedFirstFrame && current.feedback == nextFeedback) {
                current
            } else {
                current.copy(
                    hasPaintedFirstFrame = hasPaintedFirstFrame,
                    feedback = nextFeedback,
                )
            }
        }
    }

    fun onTabSelected(
        tabId: String?,
        defaultHasPaintedFirstFrame: Boolean = true,
    ) {
        synchronized(publishLock) {
            if (tabId == null) {
                val empty = ActiveTabProgressState()
                if (_activeProgressState.value != empty) {
                    _activeProgressState.value = empty
                }
                return
            }
            val entry = perTabProgress.getOrPut(tabId) {
                TabProgressSnapshot(hasPaintedFirstFrame = defaultHasPaintedFirstFrame)
            }
            val next = ActiveTabProgressState(
                tabId = tabId,
                isLoading = entry.isLoading,
                progress = entry.progress,
                hasPaintedFirstFrame = entry.hasPaintedFirstFrame,
                pagePaintSequence = entry.pagePaintSequence,
                feedback = entry.feedback,
            )
            if (_activeProgressState.value != next) {
                _activeProgressState.value = next
            }
        }
    }

    fun removeTabs(
        tabIds: Collection<String>,
        nextSelectedTabId: String?,
        nextDefaultHasPaintedFirstFrame: Boolean = true,
    ) {
        for (id in tabIds) {
            perTabProgress.remove(id)
            feedbackTracker.removeTab(id)
        }
        onTabSelected(nextSelectedTabId, nextDefaultHasPaintedFirstFrame)
    }

    fun resetAll(
        initialEntries: Map<String, TabProgressSnapshot>,
        selectedTabId: String?,
    ) {
        synchronized(publishLock) {
            perTabProgress.clear()
            feedbackTracker.clearAll()
            perTabProgress.putAll(initialEntries)
            onTabSelected(selectedTabId, defaultHasPaintedFirstFrame = true)
        }
    }

    fun onTabsRestored(
        restoredEntries: Map<String, TabProgressSnapshot>,
        selectedTabId: String?,
    ) {
        synchronized(publishLock) {
            perTabProgress.putAll(restoredEntries)
            onTabSelected(selectedTabId, defaultHasPaintedFirstFrame = true)
        }
    }

    private fun publishIfSelected(
        tabId: String,
        updated: TabProgressSnapshot,
        isSelectedTab: () -> Boolean,
    ) {
        if (!isSelectedTab()) return
        synchronized(publishLock) {
            if (!isSelectedTab()) return
            val next = ActiveTabProgressState(
                tabId = tabId,
                isLoading = updated.isLoading,
                progress = updated.progress,
                hasPaintedFirstFrame = updated.hasPaintedFirstFrame,
                pagePaintSequence = updated.pagePaintSequence,
                feedback = updated.feedback,
            )
            if (_activeProgressState.value != next) {
                _activeProgressState.value = next
            }
        }
    }

    private fun updateTabProgress(
        tabId: String,
        isSelectedTab: () -> Boolean,
        transform: (TabProgressSnapshot) -> TabProgressSnapshot,
    ) {
        val updated = perTabProgress.compute(tabId) { _, existing ->
            transform(existing ?: TabProgressSnapshot())
        } ?: return
        publishIfSelected(tabId, updated, isSelectedTab)
    }
}
