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
import com.common.oops.core.model.browser.allowsColdStartCoverWhenUnrendered

/** How the persistent bottom chrome is currently hidden (if at all). */
enum class BarHiddenMode {
    Visible,
    ScrollHidden,
    FullscreenHidden,
    TransientHidden,
}

data class FeedbackDecision(
    val showLoadingIndicator: Boolean,
    val allowColdStartCover: Boolean,
    val revealBottomBar: Boolean,
    val suppressIndicatorForSubFrame: Boolean,
)

data class NavigationEvent(
    val tabId: String,
    val eventId: Long,
    val trigger: NavigationTrigger,
    val progress: Int = 0,
    val isPrivate: Boolean = false,
)

/**
 * Pure navigation feedback policy implementing the normative trigger table in
 * `specs/042-browser-speed-stability-fixes/contracts/navigation-load-feedback-contract.md`.
 */
object NavigationLoadFeedbackPolicy {

    fun decideOnActivation(
        trigger: NavigationTrigger,
        hasLiveRenderedSurface: Boolean,
        hasEngineProgress: Boolean,
        barHiddenMode: BarHiddenMode,
        isPrivate: Boolean,
    ): FeedbackDecision {
        if (trigger == NavigationTrigger.NonPageAction) {
            return FeedbackDecision(
                showLoadingIndicator = false,
                allowColdStartCover = false,
                revealBottomBar = false,
                suppressIndicatorForSubFrame = false,
            )
        }
        val allowCover = trigger.allowsColdStartCoverWhenUnrendered() && !hasLiveRenderedSurface
        val showIndicator = when {
            trigger == NavigationTrigger.InPageFragment && hasEngineProgress -> true
            else -> true
        }
        return FeedbackDecision(
            showLoadingIndicator = showIndicator,
            allowColdStartCover = allowCover,
            revealBottomBar = showIndicator && barHiddenMode != BarHiddenMode.Visible,
            suppressIndicatorForSubFrame = false,
        )
    }

    fun decideOnCompletion(
        event: NavigationEvent,
        completedBeforeFirstRenderedFrame: Boolean,
    ): FeedbackDecision {
        if (event.trigger == NavigationTrigger.NonPageAction) {
            return FeedbackDecision(
                showLoadingIndicator = false,
                allowColdStartCover = false,
                revealBottomBar = false,
                suppressIndicatorForSubFrame = false,
            )
        }
        if (completedBeforeFirstRenderedFrame) {
            return FeedbackDecision(
                showLoadingIndicator = false,
                allowColdStartCover = false,
                revealBottomBar = false,
                suppressIndicatorForSubFrame = true,
            )
        }
        return FeedbackDecision(
            showLoadingIndicator = false,
            allowColdStartCover = false,
            revealBottomBar = false,
            suppressIndicatorForSubFrame = false,
        )
    }

    /** Builds the optimistic [NavigationFeedbackState] for an accepted navigation activation. */
    fun activatedState(
        eventId: Long,
        trigger: NavigationTrigger,
        hasLiveRenderedSurface: Boolean,
        hasEngineProgress: Boolean,
        barHiddenMode: BarHiddenMode,
        isPrivate: Boolean,
    ): NavigationFeedbackState {
        if (trigger == NavigationTrigger.NonPageAction) {
            return NavigationFeedbackState(eventId = eventId)
        }
        val decision = decideOnActivation(
            trigger = trigger,
            hasLiveRenderedSurface = hasLiveRenderedSurface,
            hasEngineProgress = hasEngineProgress,
            barHiddenMode = barHiddenMode,
            isPrivate = isPrivate,
        )
        return NavigationFeedbackState.of(
            eventId = eventId,
            trigger = trigger,
            phase = NavigationPhase.Activated,
            showLoadingIndicator = decision.showLoadingIndicator,
            progress = 0,
            allowColdStartCover = decision.allowColdStartCover,
            revealBottomBar = decision.revealBottomBar,
            suppressIndicatorForSubFrame = decision.suppressIndicatorForSubFrame,
        )
    }
}
