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
package com.common.oops.core.ui

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val MAX_FLING_SPEED_PX_PER_SEC = 5500f
internal const val ROTATION_DETENT_STEP_DEG = 15f
internal const val MAX_SPIN_SPEED_DEG_PER_SEC = 2400f
internal const val REST_STICKER_TILT_DEG = 0f

/**
 * Computes incremental angular rotation (in degrees) imparted by a pointer step `(deltaX, deltaY)`
 * at `(posX, posY)` relative to the sticker pivot `(pivotX, pivotY)`.
 * Returns `0f` when the pointer is within [minArmRadiusPx] of the pivot (pure drag zone).
 */
internal fun computeEccentricSpinDeltaDeg(
    posX: Float,
    posY: Float,
    deltaX: Float,
    deltaY: Float,
    pivotX: Float,
    pivotY: Float,
    minArmRadiusPx: Float,
): Float {
    if (!posX.isFinite() || !posY.isFinite() || !deltaX.isFinite() || !deltaY.isFinite()) return 0f
    val rx = posX - pivotX
    val ry = posY - pivotY
    val rSq = rx * rx + ry * ry
    if (rSq < minArmRadiusPx * minArmRadiusPx || rSq <= 1f) return 0f
    // 2D cross product (r x delta) / |r|^2 = dTheta (radians)
    val dThetaRad = (rx * deltaY - ry * deltaX) / rSq
    return Math.toDegrees(dThetaRad.toDouble()).toFloat().coerceIn(-45f, 45f)
}

internal fun clampSpinVelocityDegPerSec(
    angularVelDegPerSec: Float,
    maxSpeedDegPerSec: Float = MAX_SPIN_SPEED_DEG_PER_SEC,
): Float {
    if (!angularVelDegPerSec.isFinite() || maxSpeedDegPerSec <= 0f) return 0f
    return angularVelDegPerSec.coerceIn(-maxSpeedDegPerSec, maxSpeedDegPerSec)
}

/**
 * Resolves the nearest angle congruent to [targetModDeg] (modulo 360°) from [currentAngleDeg],
 * so an eccentric spinner settles smoothly forward/nearest without unwinding full revolutions.
 */
internal fun nearestCongruentAngleDeg(
    currentAngleDeg: Float,
    targetModDeg: Float = REST_STICKER_TILT_DEG,
): Float {
    if (!currentAngleDeg.isFinite()) return targetModDeg
    val turns = ((currentAngleDeg - targetModDeg) / 360f).roundToInt()
    return targetModDeg + turns * 360f
}

internal fun clampFlingVelocity(
    velocityX: Float,
    velocityY: Float,
    maxSpeedPxPerSec: Float = MAX_FLING_SPEED_PX_PER_SEC,
): Offset {
    if (!velocityX.isFinite() || !velocityY.isFinite() || maxSpeedPxPerSec <= 0f) {
        return Offset.Zero
    }
    val speed = hypot(velocityX, velocityY)
    if (speed <= maxSpeedPxPerSec || speed == 0f) {
        return Offset(velocityX, velocityY)
    }
    val factor = maxSpeedPxPerSec / speed
    return Offset(velocityX * factor, velocityY * factor)
}

/**
 * Computes how many [detentStepDeg] angular increments were crossed from [previousDetentAngle]
 * to [currentAngle] and returns `(ticksCrossed, updatedDetentAngle)`.
 */
internal fun computeDetentTicksCrossed(
    previousDetentAngle: Float,
    currentAngle: Float,
    detentStepDeg: Float = ROTATION_DETENT_STEP_DEG,
): Pair<Int, Float> {
    if (!previousDetentAngle.isFinite() || !currentAngle.isFinite() || detentStepDeg <= 0f) {
        return 0 to previousDetentAngle
    }
    val signedSteps = ((currentAngle - previousDetentAngle) / detentStepDeg).toInt()
    if (signedSteps == 0) {
        return 0 to previousDetentAngle
    }
    return abs(signedSteps) to (previousDetentAngle + signedSteps * detentStepDeg)
}

/**
 * Zero-allocation variant returning the updated detent angle if at least one [detentStepDeg]
 * increment was crossed, or [previousDetentAngle] unchanged otherwise.
 */
internal fun computeNextDetentAngleIfCrossed(
    previousDetentAngle: Float,
    currentAngle: Float,
    detentStepDeg: Float = ROTATION_DETENT_STEP_DEG,
): Float {
    if (!previousDetentAngle.isFinite() || !currentAngle.isFinite() || detentStepDeg <= 0f) {
        return previousDetentAngle
    }
    val signedSteps = ((currentAngle - previousDetentAngle) / detentStepDeg).toInt()
    if (signedSteps == 0) {
        return previousDetentAngle
    }
    return previousDetentAngle + signedSteps * detentStepDeg
}

internal fun shouldTriggerReleaseHaptic(
    offsetX: Float,
    offsetY: Float,
    rotationDeg: Float,
    velocityX: Float,
    velocityY: Float,
): Boolean = hypot(offsetX, offsetY) > 18f ||
    abs(rotationDeg) > 10f ||
    hypot(velocityX, velocityY) > 450f
