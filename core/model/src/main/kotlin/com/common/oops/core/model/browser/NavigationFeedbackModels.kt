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
package com.common.oops.core.model.browser

import java.net.URI

/** Origin of a navigation lifecycle. Every real navigation has exactly one trigger. */
enum class NavigationTrigger {
    LinkTap,
    InPageFragment,
    AddressBarCommit,
    SearchCommit,
    Reload,
    BackForward,
    RetryLoad,
    NewTabOpen,
    TabRestore,
    CrashRecovery,
    NonPageAction,
}

/** Per-tab navigation lifecycle phase driving optimistic feedback and engine merge. */
enum class NavigationPhase {
    Idle,
    Activated,
    EngineLoading,
    Completing,
}

/**
 * Per-tab transient navigation feedback state (never persisted).
 *
 * Invariants:
 * - [showLoadingIndicator] is false whenever [phase] is [NavigationPhase.Idle].
 * - [progress] is clamped to `0..100`; `100` means completion observed and the indicator settles.
 * - [eventId] strictly increases per tab lifecycle; stale callbacks with an older id are dropped.
 * - [allowColdStartCover] is true only for a tab without a live rendered surface and only for
 *   [NavigationTrigger.NewTabOpen], [NavigationTrigger.TabRestore], or [NavigationTrigger.CrashRecovery].
 * - [suppressIndicatorForSubFrame] is true only when completion was observed before the first
 *   rendered frame after activation.
 * - [NonPageAction] never enters loading/cover/indicator state.
 */
data class NavigationFeedbackState(
    val eventId: Long = 0L,
    val trigger: NavigationTrigger? = null,
    val phase: NavigationPhase = NavigationPhase.Idle,
    val showLoadingIndicator: Boolean = false,
    val progress: Int = 0,
    val allowColdStartCover: Boolean = false,
    val revealBottomBar: Boolean = false,
    val suppressIndicatorForSubFrame: Boolean = false,
) {
    init {
        require(eventId >= 0L) { "eventId must be non-negative" }
        require(progress in 0..100) { "progress must be in 0..100" }
        require(!(phase == NavigationPhase.Idle && showLoadingIndicator)) {
            "Idle feedback must not show the loading indicator"
        }
        require(!(trigger == NavigationTrigger.NonPageAction && (showLoadingIndicator || allowColdStartCover))) {
            "NonPageAction must bypass loading feedback and cold-start cover"
        }
        require(!(allowColdStartCover && trigger != null && !trigger.allowsColdStartCoverWhenUnrendered())) {
            "Cold-start cover is only allowed for new tab, restore, or crash recovery triggers"
        }
    }

    /** Returns a copy with progress clamped into `0..100` and idle/terminal invariants normalized. */
    fun normalized(): NavigationFeedbackState {
        val clamped = progress.coerceIn(0, 100)
        val effectivePhase = if (trigger == NavigationTrigger.NonPageAction) NavigationPhase.Idle else phase
        val allowCover = allowColdStartCover &&
            (trigger == null || trigger.allowsColdStartCoverWhenUnrendered())
        val showIndicator = trigger != NavigationTrigger.NonPageAction &&
            effectivePhase != NavigationPhase.Idle &&
            showLoadingIndicator
        if (clamped == progress &&
            effectivePhase == phase &&
            allowCover == allowColdStartCover &&
            showIndicator == showLoadingIndicator
        ) {
            return this
        }
        return copy(
            phase = effectivePhase,
            showLoadingIndicator = showIndicator,
            progress = clamped,
            allowColdStartCover = allowCover,
        )
    }

    companion object {
        fun idle() = NavigationFeedbackState()

        /** Builds a sanitized feedback state, clamping progress and enforcing phase/trigger rules. */
        fun of(
            eventId: Long,
            trigger: NavigationTrigger,
            phase: NavigationPhase,
            showLoadingIndicator: Boolean,
            progress: Int,
            allowColdStartCover: Boolean = false,
            revealBottomBar: Boolean = false,
            suppressIndicatorForSubFrame: Boolean = false,
        ): NavigationFeedbackState = NavigationFeedbackState(
            eventId = eventId.coerceAtLeast(0L),
            trigger = trigger,
            phase = phase,
            showLoadingIndicator = showLoadingIndicator && phase != NavigationPhase.Idle &&
                trigger != NavigationTrigger.NonPageAction,
            progress = progress.coerceIn(0, 100),
            allowColdStartCover = allowColdStartCover && trigger.allowsColdStartCoverWhenUnrendered(),
            revealBottomBar = revealBottomBar && phase != NavigationPhase.Idle &&
                trigger != NavigationTrigger.NonPageAction,
            suppressIndicatorForSubFrame = suppressIndicatorForSubFrame && trigger != NavigationTrigger.NonPageAction,
        )
    }
}

fun NavigationTrigger?.allowsColdStartCoverWhenUnrendered(): Boolean = when (this) {
    NavigationTrigger.NewTabOpen,
    NavigationTrigger.TabRestore,
    NavigationTrigger.CrashRecovery,
    -> true

    else -> false
}

fun NavigationTrigger?.isInPlaceNavigation(): Boolean = when (this) {
    NavigationTrigger.LinkTap,
    NavigationTrigger.InPageFragment,
    NavigationTrigger.AddressBarCommit,
    NavigationTrigger.SearchCommit,
    NavigationTrigger.Reload,
    NavigationTrigger.BackForward,
    NavigationTrigger.RetryLoad,
    -> true

    else -> false
}

/**
 * Classifies whether [destinationUrl] differs from [sourceUrl] only by its fragment on the same
 * document/origin (including empty, `#`, and `#top` fragments), matching the `InPageFragment`
 * trigger rule in `data-model.md`.
 */
fun isSameDocumentFragmentNavigation(sourceUrl: String, destinationUrl: String): Boolean {
    if (sourceUrl.isBlank() || destinationUrl.isBlank()) return false
    val source = parseNavigationUri(sourceUrl) ?: return false
    val destination = parseNavigationUri(destinationUrl) ?: return false
    if (source.scheme != destination.scheme) return false
    if (source.host != destination.host) return false
    if ((source.port ?: -1) != (destination.port ?: -1)) return false
    if (source.path.orEmpty() != destination.path.orEmpty()) return false
    if (source.query.orEmpty() != destination.query.orEmpty()) return false
    val sourceFragment = source.fragment.orEmpty()
    val destinationFragment = destination.fragment.orEmpty()
    val sourceHasFragment = sourceUrl.contains('#')
    val destinationHasFragment = destinationUrl.contains('#')
    return sourceFragment != destinationFragment || sourceHasFragment != destinationHasFragment
}

/**
 * Classifies a same-document navigation by comparing the source and destination URLs. Returns
 * [NavigationTrigger.InPageFragment] when only the fragment differs, otherwise null (caller uses
 * its own trigger classification).
 */
fun classifySameDocumentFragment(sourceUrl: String, destinationUrl: String): NavigationTrigger? = if (isSameDocumentFragmentNavigation(sourceUrl, destinationUrl)) {
    NavigationTrigger.InPageFragment
} else {
    null
}

private fun parseNavigationUri(url: String): URI? = runCatching { URI(url) }.getOrNull()
