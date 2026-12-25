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

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

private const val STIR_MIN_INTERVAL_MS = 44L
private const val STIR_MAX_INTERVAL_MS = 115L
private const val STIR_MIN_DISTANCE_DP = 10f
private const val EMBLEM_DRAG_MIN_DISTANCE_DP = 14f
private const val FALLBACK_DRAG_INTERVAL_MS = 85L
private const val MAX_STIR_SPEED_DP_PER_SEC = 1800f

internal data class FluidDragHapticSample(
    val intervalMs: Long,
    val scale: Float,
)

/**
 * Computes velocity- and stretch-correlated `Resist` haptic interval and scale for dragging
 * through viscous fluid, following Android haptics guidelines (frequent drag textures stay light
 * and speed-paced, never buzzy).
 */
internal fun computeFluidDragHapticParams(
    speedDpPerSec: Float,
    distanceFromCenterDp: Float = 0f,
): FluidDragHapticSample {
    val safeSpeed = if (speedDpPerSec.isFinite()) speedDpPerSec.coerceAtLeast(0f) else 0f
    val safeDist = if (distanceFromCenterDp.isFinite()) distanceFromCenterDp.coerceAtLeast(0f) else 0f
    val speedFactor = (safeSpeed / MAX_STIR_SPEED_DP_PER_SEC).coerceIn(0f, 1f)
    val stretchFactor = (safeDist / 160f).coerceIn(0f, 1f)
    val intervalMs = (
        STIR_MAX_INTERVAL_MS - (STIR_MAX_INTERVAL_MS - STIR_MIN_INTERVAL_MS) * speedFactor
        ).roundToLong().coerceIn(STIR_MIN_INTERVAL_MS, STIR_MAX_INTERVAL_MS)
    val scale = (0.18f + speedFactor * 0.24f + stretchFactor * 0.14f).coerceIn(0.18f, 0.56f)
    return FluidDragHapticSample(intervalMs = intervalMs, scale = scale)
}

/**
 * Computes normalized release haptic intensity from displacement, twist angle, and fling speed.
 */
internal fun computeReleaseHapticIntensity(
    offsetXDp: Float,
    offsetYDp: Float,
    rotationDeg: Float,
    velocityX: Float,
    velocityY: Float,
): Float {
    val displacementTerm = (hypot(offsetXDp, offsetYDp) / 140f).coerceIn(0f, 1f)
    val rotationTerm = (abs(rotationDeg) / 90f).coerceIn(0f, 1f)
    val speed = hypot(velocityX, velocityY)
    val speedTerm = (speed / MAX_FLING_SPEED_PX_PER_SEC).coerceIn(0f, 1f)
    val combined = maxOf(displacementTerm * 0.65f + speedTerm * 0.55f, rotationTerm * 0.8f)
    return (0.35f + combined * 0.65f).coerceIn(0.35f, 1.0f)
}

/**
 * Zero-allocation gesture pacer enforcing both minimum travel distance and time interval between
 * fluid resistance ticks.
 */
internal class DragHapticPacer {
    private var lastTickTimeMs: Long = Long.MIN_VALUE
    private var accumulatedDistanceDp: Float = 0f

    fun reset() {
        lastTickTimeMs = Long.MIN_VALUE
        accumulatedDistanceDp = 0f
    }

    fun shouldEmit(
        nowMs: Long,
        stepDistanceDp: Float,
        intervalMs: Long,
        minDistanceDp: Float,
    ): Boolean {
        if (!stepDistanceDp.isFinite() || stepDistanceDp <= 0f) return false
        accumulatedDistanceDp += stepDistanceDp
        if (accumulatedDistanceDp < minDistanceDp) return false
        if (lastTickTimeMs != Long.MIN_VALUE && (nowMs - lastTickTimeMs) < intervalMs) {
            return false
        }
        lastTickTimeMs = nowMs
        accumulatedDistanceDp = 0f
        return true
    }
}

/**
 * Physics-coupled haptic controller for the empty tab sheet stage (`OopsNoOpenTabsStage` and
 * `EccentricCandyStickerEmblem`), aligned with Android haptics guidelines:
 * - Android 16+ (`BasicEnvelopeBuilder`) for viscous fluid swells and damped release settle.
 * - Android 11-15 (`VibrationEffect.Composition`) primitives (`Resist`, `Expand`, `Wobble`/`Bounce`).
 * - Action-oriented `View.performHapticFeedback(HapticFeedbackConstants.*)` fallback everywhere.
 */
@Stable
internal class OopsEmblemHaptics(
    private val context: Context,
    private val view: View,
    private val vibrator: Vibrator?,
    private val capabilities: VibratorHapticCapabilities,
    private val reducedMotion: Boolean,
    private val isInspectionMode: Boolean,
) {
    private val stirPacer = DragHapticPacer()
    private val emblemDragPacer = DragHapticPacer()
    private var gestureHapticsAllowed: Boolean = true
    private var lastStirSampleTimeMs: Long = 0L
    private var lastEmblemMoveTimeMs: Long = 0L

    private val touchAttributes: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Api33Haptics.createTouchAttributes()
    } else {
        null
    }

    private val prebuiltGrabEffect: VibrationEffect? = buildGrabEffect()
    private val prebuiltTwistTickEffect: VibrationEffect? = buildTwistTickEffect()

    fun onBackdropStirStart(nowMs: Long) {
        gestureHapticsAllowed = isTouchHapticsAllowed(context, isInspectionMode)
        stirPacer.reset()
        lastStirSampleTimeMs = nowMs
    }

    fun onBackdropStirStep(
        deltaXPx: Float,
        deltaYPx: Float,
        density: Float,
        nowMs: Long,
    ) {
        if (!canPerformHaptics()) return
        val dtMs = (nowMs - lastStirSampleTimeMs).coerceIn(4L, 120L)
        lastStirSampleTimeMs = nowMs
        val stepDp = hypot(deltaXPx, deltaYPx) / density.coerceAtLeast(1f)
        if (stepDp <= 0.1f) return
        val speedDpPerSec = (stepDp * 1000f) / dtMs.toFloat()
        val params = computeFluidDragHapticParams(speedDpPerSec = speedDpPerSec)
        val effectiveInterval = if (capabilities.supportsEnvelopes || capabilities.supportsLowTick) {
            params.intervalMs
        } else {
            maxOf(params.intervalMs, FALLBACK_DRAG_INTERVAL_MS)
        }
        if (!stirPacer.shouldEmit(nowMs, stepDp, effectiveInterval, STIR_MIN_DISTANCE_DP)) return
        playFluidTextureStep(scale = params.scale)
    }

    fun onBackdropStirEnd() {
        stirPacer.reset()
    }

    fun onEmblemGrab(nowMs: Long) {
        gestureHapticsAllowed = isTouchHapticsAllowed(context, isInspectionMode)
        emblemDragPacer.reset()
        lastEmblemMoveTimeMs = nowMs
        if (!canPerformHaptics()) return
        val effect = prebuiltGrabEffect
        if (effect != null && playVibratorEffect(effect)) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_START
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(constant)
    }

    fun onEmblemDragStep(
        deltaXPx: Float,
        deltaYPx: Float,
        offsetXPx: Float,
        offsetYPx: Float,
        density: Float,
        nowMs: Long,
    ) {
        if (!canPerformHaptics()) return
        val safeDensity = density.coerceAtLeast(1f)
        val dtMs = (nowMs - lastEmblemMoveTimeMs).coerceIn(4L, 120L)
        lastEmblemMoveTimeMs = nowMs
        val stepDp = hypot(deltaXPx, deltaYPx) / safeDensity
        if (stepDp <= 0.1f) return
        val speedDpPerSec = (stepDp * 1000f) / dtMs.toFloat()
        val distDp = hypot(offsetXPx, offsetYPx) / safeDensity
        val params = computeFluidDragHapticParams(
            speedDpPerSec = speedDpPerSec,
            distanceFromCenterDp = distDp,
        )
        val effectiveInterval = if (capabilities.supportsEnvelopes || capabilities.supportsLowTick) {
            params.intervalMs
        } else {
            maxOf(params.intervalMs, FALLBACK_DRAG_INTERVAL_MS)
        }
        if (!emblemDragPacer.shouldEmit(nowMs, stepDp, effectiveInterval, EMBLEM_DRAG_MIN_DISTANCE_DP)) {
            return
        }
        playFluidTextureStep(scale = params.scale)
    }

    fun onEmblemTwistDetent() {
        if (!canPerformHaptics()) return
        val effect = prebuiltTwistTickEffect
        if (effect != null && playVibratorEffect(effect)) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    fun onEmblemRelease(
        offsetXPx: Float,
        offsetYPx: Float,
        rotationDeg: Float,
        velocityXPx: Float,
        velocityYPx: Float,
        density: Float,
    ) {
        emblemDragPacer.reset()
        if (!canPerformHaptics()) return
        if (!shouldTriggerReleaseHaptic(
                offsetX = offsetXPx,
                offsetY = offsetYPx,
                rotationDeg = rotationDeg,
                velocityX = velocityXPx,
                velocityY = velocityYPx,
            )
        ) {
            return
        }
        val safeDensity = density.coerceAtLeast(1f)
        val intensity = computeReleaseHapticIntensity(
            offsetXDp = offsetXPx / safeDensity,
            offsetYDp = offsetYPx / safeDensity,
            rotationDeg = rotationDeg,
            velocityX = velocityXPx,
            velocityY = velocityYPx,
        )
        val effect = buildReleaseSettleEffect(intensity = intensity, hadTwist = abs(rotationDeg) > 12f)
        if (effect != null && playVibratorEffect(effect)) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_END
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(constant)
    }

    private fun canPerformHaptics(): Boolean = !isInspectionMode && !reducedMotion && gestureHapticsAllowed

    private fun playFluidTextureStep(scale: Float) {
        val effect = buildFluidTextureEffect(scale)
        if (effect != null && playVibratorEffect(effect)) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    private fun playVibratorEffect(effect: VibrationEffect): Boolean = playTouchVibrationEffect(
        vibrator = vibrator,
        hasVibrator = capabilities.hasVibrator,
        effect = effect,
        touchAttributes = touchAttributes,
    )

    private fun buildGrabEffect(): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createGrabLiftEffect()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (capabilities.supportsQuickRise && capabilities.supportsClick) {
                return Api30CompositionHaptics.createExpandLiftEffect()
            }
            if (capabilities.supportsClick) {
                return Api30CompositionHaptics.createClickEffect(scale = 0.55f)
            }
        }
        return null
    }

    private fun buildTwistTickEffect(): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.supportsTick) {
            return Api30CompositionHaptics.createTickEffect(scale = 0.65f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && capabilities.supportsLowTick) {
            return Api31CompositionHaptics.createLowTickEffect(scale = 0.75f)
        }
        return null
    }

    private fun buildFluidTextureEffect(scale: Float): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createViscousRippleEffect(scale)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && capabilities.supportsLowTick) {
            return Api31CompositionHaptics.createLowTickEffect(scale = scale)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.supportsTick) {
            return Api30CompositionHaptics.createTickEffect(scale = (scale * 0.75f).coerceIn(0.15f, 0.42f))
        }
        return null
    }

    private fun buildReleaseSettleEffect(intensity: Float, hadTwist: Boolean): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createHoneySettleEffect(intensity)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (hadTwist && capabilities.supportsSpin && capabilities.supportsThud) {
                return Api31CompositionHaptics.createSpinSettleEffect(intensity)
            }
            if (capabilities.supportsQuickFall && capabilities.supportsThud) {
                return Api31CompositionHaptics.createFallSettleEffect(intensity)
            }
            if (capabilities.supportsThud) {
                return Api31CompositionHaptics.createThudEffect(
                    scale = (intensity * 0.65f).coerceIn(0.25f, 0.75f),
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.supportsQuickFall) {
            return Api30CompositionHaptics.createQuickFallEffect(
                scale = (intensity * 0.55f).coerceIn(0.2f, 0.7f),
            )
        }
        return null
    }
}

@Composable
internal fun rememberOopsEmblemHaptics(
    reducedMotion: Boolean,
): OopsEmblemHaptics {
    val context = LocalContext.current
    val view = LocalView.current
    val isInspectionMode = LocalInspectionMode.current
    return remember(context, view, reducedMotion, isInspectionMode) {
        val (vibrator, capabilities) = if (isInspectionMode) {
            null to VibratorHapticCapabilities()
        } else {
            resolveCachedHapticHardware(context)
        }
        OopsEmblemHaptics(
            context = context,
            view = view,
            vibrator = vibrator,
            capabilities = capabilities,
            reducedMotion = reducedMotion,
            isInspectionMode = isInspectionMode,
        )
    }
}
