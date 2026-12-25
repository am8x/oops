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

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot

internal data class PillGestureThresholds(
    val verticalUpPx: Float,
    val touchSlopPx: Float,
)

internal sealed interface PillGestureDecision {
    data object None : PillGestureDecision

    data object OpenPageOptions : PillGestureDecision
}

/**
 * Pure, density-aware decision logic for the rendered bottom center pill. Upward drags open page
 * options; horizontal drags on the bottom bar are handled by the shared bar swipe controller.
 */
internal object PillGesturePolicy {
    val UpwardThreshold: Dp = 24.dp
    const val LONG_PRESS_TIMEOUT_MS = 400L

    fun thresholds(density: Density, touchSlopPx: Float): PillGestureThresholds = PillGestureThresholds(
        verticalUpPx = with(density) { UpwardThreshold.toPx() },
        touchSlopPx = touchSlopPx,
    )

    fun decide(
        totalDxPx: Float,
        totalDyPx: Float,
        thresholds: PillGestureThresholds,
    ): PillGestureDecision {
        val absX = abs(totalDxPx)
        val absY = abs(totalDyPx)
        val upwardExceeded = -totalDyPx >= maxOf(thresholds.verticalUpPx, thresholds.touchSlopPx)
        return if (upwardExceeded && absY > absX) {
            PillGestureDecision.OpenPageOptions
        } else {
            PillGestureDecision.None
        }
    }

    fun isDraggedBeyondSlop(totalDxPx: Float, totalDyPx: Float, touchSlopPx: Float): Boolean = hypot(totalDxPx.toDouble(), totalDyPx.toDouble()) >= touchSlopPx

    fun isTap(
        dragged: Boolean,
        durationMs: Long,
        longPressTimeoutMs: Long,
        withinBounds: Boolean,
        triggered: Boolean,
    ): Boolean = !dragged && !triggered && withinBounds && durationMs < longPressTimeoutMs
}
