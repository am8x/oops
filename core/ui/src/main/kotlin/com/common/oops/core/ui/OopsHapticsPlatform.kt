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
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi

internal data class VibratorHapticCapabilities(
    val hasVibrator: Boolean = false,
    val supportsEnvelopes: Boolean = false,
    val supportsLowTick: Boolean = false,
    val supportsTick: Boolean = false,
    val supportsClick: Boolean = false,
    val supportsQuickRise: Boolean = false,
    val supportsQuickFall: Boolean = false,
    val supportsSpin: Boolean = false,
    val supportsThud: Boolean = false,
)

@RequiresApi(Build.VERSION_CODES.Q)
internal object Api29PredefinedHaptics {
    @DoNotInline
    fun createClick(): VibrationEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)

    @DoNotInline
    fun createTick(): VibrationEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
}

@RequiresApi(Build.VERSION_CODES.R)
internal object Api30CompositionHaptics {
    @DoNotInline
    fun createSinglePrimitive(primitiveId: Int, scale: Float): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(primitiveId, scale.coerceIn(0.05f, 1.0f))
        .compose()

    @DoNotInline
    fun createClickEffect(scale: Float): VibrationEffect = createSinglePrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale)

    @DoNotInline
    fun createTickEffect(scale: Float): VibrationEffect = createSinglePrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale)

    @DoNotInline
    fun createQuickFallEffect(scale: Float): VibrationEffect = createSinglePrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, scale)

    @DoNotInline
    fun createExpandLiftEffect(): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.45f)
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f)
        .compose()

    @DoNotInline
    fun createPinLatchEffect(): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.42f)
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.78f, 50)
        .compose()

    @DoNotInline
    fun probeApi30Capabilities(vibrator: Vibrator): VibratorHapticCapabilities = VibratorHapticCapabilities(
        hasVibrator = true,
        supportsTick = runCatching {
            vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)
        }.getOrDefault(false),
        supportsClick = runCatching {
            vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
        }.getOrDefault(false),
        supportsQuickRise = runCatching {
            vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE)
        }.getOrDefault(false),
        supportsQuickFall = runCatching {
            vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL)
        }.getOrDefault(false),
    )
}

@RequiresApi(Build.VERSION_CODES.S)
internal object Api31CompositionHaptics {
    @DoNotInline
    fun createLowTickEffect(scale: Float): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale.coerceIn(0.05f, 1.0f))
        .compose()

    @DoNotInline
    fun createThudEffect(scale: Float): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale.coerceIn(0.05f, 1.0f))
        .compose()

    @DoNotInline
    fun createFallSettleEffect(intensity: Float): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(
            VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
            (0.55f * intensity).coerceIn(0.2f, 0.7f),
        )
        .addPrimitive(
            VibrationEffect.Composition.PRIMITIVE_THUD,
            (0.50f * intensity).coerceIn(0.2f, 0.65f),
            50,
        )
        .compose()

    @DoNotInline
    fun createSpinSettleEffect(intensity: Float): VibrationEffect = VibrationEffect.startComposition()
        .addPrimitive(
            VibrationEffect.Composition.PRIMITIVE_SPIN,
            (0.55f * intensity).coerceIn(0.25f, 0.7f),
        )
        .addPrimitive(
            VibrationEffect.Composition.PRIMITIVE_THUD,
            (0.45f * intensity).coerceIn(0.2f, 0.6f),
            50,
        )
        .compose()

    @DoNotInline
    fun probeCapabilities(
        vibrator: Vibrator,
        supportsEnvelopes: Boolean,
    ): VibratorHapticCapabilities {
        val supported = runCatching {
            vibrator.arePrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
                VibrationEffect.Composition.PRIMITIVE_SPIN,
                VibrationEffect.Composition.PRIMITIVE_THUD,
            )
        }.getOrNull() ?: BooleanArray(7) { false }

        return VibratorHapticCapabilities(
            hasVibrator = true,
            supportsEnvelopes = supportsEnvelopes,
            supportsLowTick = supported.getOrElse(0) { false },
            supportsTick = supported.getOrElse(1) { false },
            supportsClick = supported.getOrElse(2) { false },
            supportsQuickRise = supported.getOrElse(3) { false },
            supportsQuickFall = supported.getOrElse(4) { false },
            supportsSpin = supported.getOrElse(5) { false },
            supportsThud = supported.getOrElse(6) { false },
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object Api33Haptics {
    @DoNotInline
    fun createTouchAttributes(): VibrationAttributes = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)

    @DoNotInline
    fun vibrate(vibrator: Vibrator, effect: VibrationEffect, attributes: Any) {
        vibrator.vibrate(effect, attributes as VibrationAttributes)
    }
}

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
internal object Api36EnvelopeHaptics {
    @DoNotInline
    fun areEnvelopesSupported(vibrator: Vibrator): Boolean = runCatching { vibrator.areEnvelopeEffectsSupported() }.getOrDefault(false)

    @DoNotInline
    fun createViscousRippleEffect(scale: Float): VibrationEffect {
        val peak = (scale * 0.78f).coerceIn(0.15f, 0.50f)
        return VibrationEffect.BasicEnvelopeBuilder()
            .setInitialSharpness(0.14f)
            .addControlPoint(peak, 0.24f, 20L)
            .addControlPoint(0.0f, 0.14f, 24L)
            .build()
    }

    @DoNotInline
    fun createGrabLiftEffect(): VibrationEffect = VibrationEffect.BasicEnvelopeBuilder()
        .setInitialSharpness(0.20f)
        .addControlPoint(0.58f, 0.65f, 32L)
        .addControlPoint(0.0f, 0.35f, 28L)
        .build()

    @DoNotInline
    fun createHoneySettleEffect(intensity: Float): VibrationEffect {
        val peak = (0.68f * intensity).coerceIn(0.25f, 0.75f)
        val echo = (0.22f * intensity).coerceIn(0.10f, 0.30f)
        return VibrationEffect.BasicEnvelopeBuilder()
            .setInitialSharpness(0.45f)
            .addControlPoint(peak, 0.35f, 28L)
            .addControlPoint(echo, 0.14f, 55L)
            .addControlPoint(0.0f, 0.10f, 45L)
            .build()
    }

    @DoNotInline
    fun createTabExpandEffect(): VibrationEffect = VibrationEffect.BasicEnvelopeBuilder()
        .setInitialSharpness(0.20f)
        .addControlPoint(0.52f, 0.62f, 36L)
        .addControlPoint(0.0f, 0.30f, 32L)
        .build()

    @DoNotInline
    fun createPinLatchEffect(): VibrationEffect = VibrationEffect.BasicEnvelopeBuilder()
        .setInitialSharpness(0.35f)
        .addControlPoint(0.68f, 0.68f, 24L)
        .addControlPoint(0.0f, 0.40f, 26L)
        .build()

    @DoNotInline
    fun createUnpinReleaseEffect(): VibrationEffect = VibrationEffect.BasicEnvelopeBuilder()
        .setInitialSharpness(0.35f)
        .addControlPoint(0.42f, 0.25f, 22L)
        .addControlPoint(0.0f, 0.12f, 28L)
        .build()
}

private val hapticCacheLock = Any()

@Volatile
private var cachedHapticHardware: Pair<Vibrator?, VibratorHapticCapabilities>? = null

internal fun resolveCachedHapticHardware(context: Context): Pair<Vibrator?, VibratorHapticCapabilities> {
    cachedHapticHardware?.let { return it }
    return synchronized(hapticCacheLock) {
        cachedHapticHardware?.let { return@synchronized it }
        val appContext = context.applicationContext ?: context
        val vibrator = resolveVibrator(appContext)
        val capabilities = probeHapticCapabilities(vibrator)
        (vibrator to capabilities).also { cachedHapticHardware = it }
    }
}

internal fun resolveVibrator(context: Context): Vibrator? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }
}.getOrNull()

internal fun probeHapticCapabilities(vibrator: Vibrator?): VibratorHapticCapabilities {
    if (vibrator == null || !vibrator.hasVibrator()) return VibratorHapticCapabilities()
    val supportsEnvelopes = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
        Api36EnvelopeHaptics.areEnvelopesSupported(vibrator)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return Api31CompositionHaptics.probeCapabilities(
            vibrator = vibrator,
            supportsEnvelopes = supportsEnvelopes,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return Api30CompositionHaptics.probeApi30Capabilities(vibrator)
    }
    return VibratorHapticCapabilities(hasVibrator = true)
}

internal fun isTouchHapticsAllowed(
    context: Context,
    isInspectionMode: Boolean,
): Boolean = when {
    isInspectionMode -> false

    // On API 33+, VibrationAttributes.USAGE_TOUCH enforces system touch-haptic settings automatically.
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> true

    else -> runCatching {
        @Suppress("DEPRECATION")
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.HAPTIC_FEEDBACK_ENABLED,
            1,
        ) != 0
    }.getOrDefault(true)
}

internal fun playTouchVibrationEffect(
    vibrator: Vibrator?,
    hasVibrator: Boolean,
    effect: VibrationEffect,
    touchAttributes: Any?,
): Boolean {
    val activeVibrator = vibrator ?: return false
    if (!hasVibrator) return false
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && touchAttributes != null) {
            Api33Haptics.vibrate(activeVibrator, effect, touchAttributes)
        } else {
            activeVibrator.vibrate(effect)
        }
        true
    }.getOrDefault(false)
}
