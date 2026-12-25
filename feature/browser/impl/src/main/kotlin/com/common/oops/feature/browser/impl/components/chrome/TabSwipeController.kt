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
package com.common.oops.feature.browser.impl.components.chrome

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.common.oops.core.model.browser.TabSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Pure gesture and card-transform math for swiping sideways on the browser bottom bar to switch
 * adjacent tabs.
 * - Swiping left resolves the next tab (whose page card slides in from the right over the current
 *   page); swiping right resolves the previous tab (enters from the left).
 * - The incoming card follows the finger 1:1, stays inset below the status bar and above the
 *   bottom chrome with rounded corners during the drag, and expands edge-to-edge as it commits.
 * - Releasing past [COMMIT_FRACTION] of the screen width or with a matching fling commits the
 *   switch; a reverse fling cancels it.
 */
internal object TabSwipeGesturePolicy {
    const val COMMIT_FRACTION = 0.25f
    const val OVERSCROLL_FRACTION = 0.20f
    const val INCOMING_SCALE_MIN = 0.95f
    const val SCALE_RAMP_START = 0.45f
    const val CORNER_FLATTEN_START = 0.90f

    fun progress(
        next: Boolean,
        totalDxPx: Float,
        containerWidthPx: Float,
    ): Float {
        if (containerWidthPx <= 0f) return 0f
        val raw = if (next) -totalDxPx / containerWidthPx else totalDxPx / containerWidthPx
        return raw.coerceIn(0f, 1f)
    }

    /**
     * Incoming card translation: next tab starts off-screen right (`+width`) and slides left;
     * previous tab starts off-screen left (`-width`) and slides right; `0` at full commit.
     */
    fun cardTranslationX(
        next: Boolean,
        progress: Float,
        containerWidthPx: Float,
    ): Float {
        val remaining = (1f - progress.coerceIn(0f, 1f))
        val directionSign = if (next) 1f else -1f
        return directionSign * remaining * containerWidthPx
    }

    /**
     * Incoming card scale: stays at [INCOMING_SCALE_MIN] while entering, then grows to full size
     * over the last part of the swipe as it settles into the live page.
     */
    fun scaleForProgress(progress: Float): Float {
        val ramp = smoothStep(
            edge0 = SCALE_RAMP_START,
            edge1 = 1f,
            x = progress.coerceIn(0f, 1f),
        )
        return INCOMING_SCALE_MIN + (1f - INCOMING_SCALE_MIN) * ramp
    }

    /**
     * Rounded corners stay constant while sliding and flatten out in the final settle so the card
     * hands off seamlessly to the edge-to-edge live page.
     */
    fun cornerRadiusFactor(progress: Float): Float = 1f - smoothStep(
        edge0 = CORNER_FLATTEN_START,
        edge1 = 1f,
        x = progress.coerceIn(0f, 1f),
    )

    fun decideCommit(
        next: Boolean,
        progress: Float,
        velocityXpxPerSec: Float,
        minimumFlingVelocityPxPerSec: Float,
    ): Boolean {
        val velocityMatchesDirection = if (next) velocityXpxPerSec <= 0f else velocityXpxPerSec >= 0f
        val absVelocity = abs(velocityXpxPerSec)
        val reverseFling = absVelocity >= minimumFlingVelocityPxPerSec && !velocityMatchesDirection
        if (reverseFling) return false
        return progress >= COMMIT_FRACTION || absVelocity >= minimumFlingVelocityPxPerSec
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/**
 * Shared card-stack motion for the bottom-bar tab preview button. As the swipe progresses from
 * `0f` to `1f`, the active front card recedes to the smaller back pose while the previous card
 * expands into the front pose. Each card keeps its own preview throughout because the tabs stay
 * keyed and only their transform pose is interpolated from swipe progress.
 */
internal object TabSwipeStackMotion {
    const val FRONT_OFFSET_X_DP = 4.5f
    const val FRONT_OFFSET_Y_DP = -4f
    const val FRONT_ROTATION_Z = 11f
    const val FRONT_SCALE = 1f
    const val BACK_OFFSET_X_DP = -4.5f
    const val BACK_OFFSET_Y_DP = 4f
    const val BACK_ROTATION_Z = -13f
    const val BACK_SCALE = 0.88f

    private fun t(progress: Float): Float = progress.coerceIn(0f, 1f)

    fun activeCardOffsetXDp(progress: Float): Float = lerpFloat(FRONT_OFFSET_X_DP, BACK_OFFSET_X_DP, t(progress))

    fun activeCardOffsetYDp(progress: Float): Float = lerpFloat(FRONT_OFFSET_Y_DP, BACK_OFFSET_Y_DP, t(progress))

    fun activeCardRotationZ(progress: Float): Float = lerpFloat(FRONT_ROTATION_Z, BACK_ROTATION_Z, t(progress))

    fun activeCardScale(progress: Float): Float = lerpFloat(FRONT_SCALE, BACK_SCALE, t(progress))

    fun previousCardOffsetXDp(progress: Float): Float = lerpFloat(BACK_OFFSET_X_DP, FRONT_OFFSET_X_DP, t(progress))

    fun previousCardOffsetYDp(progress: Float): Float = lerpFloat(BACK_OFFSET_Y_DP, FRONT_OFFSET_Y_DP, t(progress))

    fun previousCardRotationZ(progress: Float): Float = lerpFloat(BACK_ROTATION_Z, FRONT_ROTATION_Z, t(progress))

    fun previousCardScale(progress: Float): Float = lerpFloat(BACK_SCALE, FRONT_SCALE, t(progress))

    fun previousCardOnTop(progress: Float): Boolean = progress >= 0.5f

    private fun lerpFloat(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction
}

/**
 * State holder coordinating the bottom-bar horizontal swipe gesture and the incoming page card
 * preview that slides over the active page. High-frequency drag/spring progress lives in Compose
 * state read only inside draw/graphics layers so the bottom bar never recomposes while the finger
 * moves.
 */
@Stable
internal class TabSwipeController(
    private val scope: CoroutineScope,
    private val animationsEnabledProvider: () -> Boolean,
    private val settleAnimationSpecProvider: () -> AnimationSpec<Float>,
    private val resolveAdjacentTab: (next: Boolean) -> TabSummary?,
    private val onCommitTab: (tabId: String) -> Unit,
) {
    var viewportWidthPx: Int = 0
        private set

    var targetTab: TabSummary? by mutableStateOf(null)
        private set

    var isActive: Boolean by mutableStateOf(false)
        private set

    var isDragging: Boolean by mutableStateOf(false)
        private set

    var awaitingSelectionTabId: String? by mutableStateOf(null)
        private set

    private var directionNext: Boolean = true
    private var dragProgress by mutableFloatStateOf(0f)
    private var settleAnimatable by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
    private var settleJob: Job? = null
    private var awaitingSelectionJob: Job? = null

    fun updateViewportSize(widthPx: Int, heightPx: Int) {
        viewportWidthPx = widthPx.coerceAtLeast(0)
    }

    fun canStartGesture(): Boolean = !isActive && viewportWidthPx > 0

    fun beginDrag(next: Boolean, totalDxPx: Float): Boolean {
        if (!canStartGesture()) return false
        isActive = true
        isDragging = true
        directionNext = next
        targetTab = resolveAdjacentTab(next)
        dragProgress = TabSwipeGesturePolicy.progress(
            next = next,
            totalDxPx = totalDxPx,
            containerWidthPx = viewportWidthPx.toFloat(),
        )
        return true
    }

    fun updateDrag(totalDxPx: Float) {
        if (!isDragging) return
        dragProgress = TabSwipeGesturePolicy.progress(
            next = directionNext,
            totalDxPx = totalDxPx,
            containerWidthPx = viewportWidthPx.toFloat(),
        )
    }

    fun endDrag(velocityXpxPerSec: Float, minimumFlingVelocityPxPerSec: Float) {
        if (!isActive || !isDragging) return
        isDragging = false
        val target = targetTab
        if (target == null) {
            reset()
            return
        }
        val next = directionNext
        val startProgress = dragProgress
        val shouldCommit = TabSwipeGesturePolicy.decideCommit(
            next = next,
            progress = startProgress,
            velocityXpxPerSec = velocityXpxPerSec,
            minimumFlingVelocityPxPerSec = minimumFlingVelocityPxPerSec,
        )
        val widthPx = viewportWidthPx.toFloat()
        if (!animationsEnabledProvider() || widthPx <= 0f) {
            if (shouldCommit) {
                finishCommit(target)
            } else {
                reset()
            }
            return
        }
        val progressVelocity = if (next) {
            -velocityXpxPerSec / widthPx
        } else {
            velocityXpxPerSec / widthPx
        }
        val initialVelocity = if (shouldCommit) {
            progressVelocity.coerceAtLeast(0f)
        } else {
            progressVelocity.coerceAtMost(0f)
        }
        val anim = Animatable(startProgress)
        settleAnimatable = anim
        settleJob?.cancel()
        settleJob = scope.launch {
            try {
                anim.animateTo(
                    targetValue = if (shouldCommit) 1f else 0f,
                    animationSpec = settleAnimationSpecProvider(),
                    initialVelocity = initialVelocity,
                )
                settleAnimatable = null
                if (shouldCommit) {
                    finishCommit(target)
                } else {
                    reset()
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            }
        }
    }

    private fun finishCommit(target: TabSummary) {
        dragProgress = 1f
        settleAnimatable = null
        onCommitTab(target.id)
        awaitingSelectionTabId = target.id
        awaitingSelectionJob?.cancel()
        awaitingSelectionJob = scope.launch {
            delay(SELECTION_HANDOFF_TIMEOUT_MS)
            if (awaitingSelectionTabId == target.id) {
                reset()
            }
        }
    }

    fun notifySelectedTab(selectedTabId: String?) {
        val awaiting = awaitingSelectionTabId ?: return
        if (selectedTabId == awaiting) {
            awaitingSelectionJob?.cancel()
            awaitingSelectionJob = null
            reset()
        }
    }

    fun cancel() {
        settleJob?.cancel()
        settleJob = null
        awaitingSelectionJob?.cancel()
        awaitingSelectionJob = null
        settleAnimatable = null
        reset()
    }

    private fun reset() {
        settleAnimatable = null
        awaitingSelectionTabId = null
        isActive = false
        isDragging = false
        targetTab = null
        dragProgress = 0f
    }

    fun currentProgress(): Float = (settleAnimatable?.value ?: dragProgress).coerceIn(0f, 1f)

    fun currentTranslationX(): Float = TabSwipeGesturePolicy.cardTranslationX(
        next = directionNext,
        progress = currentProgress(),
        containerWidthPx = viewportWidthPx.toFloat(),
    )

    fun currentScale(): Float = TabSwipeGesturePolicy.scaleForProgress(currentProgress())

    fun currentCornerRadiusFactor(): Float = TabSwipeGesturePolicy.cornerRadiusFactor(currentProgress())

    fun currentStackSwapProgress(): Float = currentProgress()

    private companion object {
        const val SELECTION_HANDOFF_TIMEOUT_MS = 1000L
    }
}
