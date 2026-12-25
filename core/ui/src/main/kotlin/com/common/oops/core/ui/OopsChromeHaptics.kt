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

internal enum class ChromeHapticKind {
    PrimaryPlus,
    TabsSwitcher,
    SecondaryAction,
    TabScrollTick,
    TabExpand,
    PinWebsite,
    UnpinWebsite,
}

internal fun resolveChromeFallbackConstant(
    kind: ChromeHapticKind,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Int = when (kind) {
    ChromeHapticKind.PrimaryPlus -> HapticFeedbackConstants.VIRTUAL_KEY

    ChromeHapticKind.TabsSwitcher, ChromeHapticKind.SecondaryAction ->
        HapticFeedbackConstants.CONTEXT_CLICK

    ChromeHapticKind.TabScrollTick ->
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }

    ChromeHapticKind.TabExpand ->
        if (sdkInt >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }

    ChromeHapticKind.PinWebsite ->
        when {
            sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.TOGGLE_ON
            sdkInt >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CONFIRM
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }

    ChromeHapticKind.UnpinWebsite ->
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.TOGGLE_OFF
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
}

/**
 * Provides clear, importance-weighted discrete haptics across Oops's floating bottom chrome,
 * Tab Preview Switcher transitions, and website pin/unpin toggles.
 */
@Stable
class OopsChromeHaptics internal constructor(
    private val context: Context,
    private val view: View,
    private val vibrator: Vibrator?,
    private val capabilities: VibratorHapticCapabilities,
    private val reducedMotion: Boolean,
    private val isInspectionMode: Boolean,
) {
    private val touchAttributes: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Api33Haptics.createTouchAttributes()
    } else {
        null
    }

    private val primaryPlusEffect: VibrationEffect? = buildPrimaryPlusEffect()
    private val tabsSwitcherEffect: VibrationEffect? = buildTabsSwitcherEffect()
    private val tabScrollTickEffect: VibrationEffect? = buildTabScrollTickEffect()
    private val tabExpandEffect: VibrationEffect? = buildTabExpandEffect()
    private val pinWebsiteEffect: VibrationEffect? = buildPinWebsiteEffect()
    private val unpinWebsiteEffect: VibrationEffect? = buildUnpinWebsiteEffect()

    fun performPrimaryPlusClick() {
        performChromeClick(kind = ChromeHapticKind.PrimaryPlus, effect = primaryPlusEffect)
    }

    fun performTabsSwitcherClick() {
        performChromeClick(kind = ChromeHapticKind.TabsSwitcher, effect = tabsSwitcherEffect)
    }

    fun performSecondaryActionClick() {
        performChromeClick(kind = ChromeHapticKind.SecondaryAction, effect = tabsSwitcherEffect)
    }

    fun performTabScrollTick() {
        performChromeClick(kind = ChromeHapticKind.TabScrollTick, effect = tabScrollTickEffect)
    }

    fun performTabExpandClick() {
        performChromeClick(kind = ChromeHapticKind.TabExpand, effect = tabExpandEffect)
    }

    fun performPinWebsite() {
        performChromeClick(kind = ChromeHapticKind.PinWebsite, effect = pinWebsiteEffect)
    }

    fun performUnpinWebsite() {
        performChromeClick(kind = ChromeHapticKind.UnpinWebsite, effect = unpinWebsiteEffect)
    }

    private fun performChromeClick(
        kind: ChromeHapticKind,
        effect: VibrationEffect?,
    ) {
        if (isInspectionMode || reducedMotion) return
        if (!isTouchHapticsAllowed(context, isInspectionMode)) return
        if (effect != null &&
            playTouchVibrationEffect(
                vibrator = vibrator,
                hasVibrator = capabilities.hasVibrator,
                effect = effect,
                touchAttributes = touchAttributes,
            )
        ) {
            return
        }
        view.performHapticFeedback(resolveChromeFallbackConstant(kind))
    }

    private fun buildPrimaryPlusEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.supportsClick) {
            return Api30CompositionHaptics.createClickEffect(scale = 0.70f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createClick()
        }
        return null
    }

    private fun buildTabsSwitcherEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (capabilities.supportsClick) {
                return Api30CompositionHaptics.createClickEffect(scale = 0.48f)
            }
            if (capabilities.supportsTick) {
                return Api30CompositionHaptics.createTickEffect(scale = 0.62f)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createTick()
        }
        return null
    }

    private fun buildTabScrollTickEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && capabilities.supportsLowTick) {
            return Api31CompositionHaptics.createLowTickEffect(scale = 0.42f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.supportsTick) {
            return Api30CompositionHaptics.createTickEffect(scale = 0.42f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createTick()
        }
        return null
    }

    private fun buildTabExpandEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createTabExpandEffect()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (capabilities.supportsQuickRise && capabilities.supportsClick) {
                return Api30CompositionHaptics.createExpandLiftEffect()
            }
            if (capabilities.supportsClick) {
                return Api30CompositionHaptics.createClickEffect(scale = 0.58f)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createClick()
        }
        return null
    }

    private fun buildPinWebsiteEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createPinLatchEffect()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (capabilities.supportsTick && capabilities.supportsClick) {
                return Api30CompositionHaptics.createPinLatchEffect()
            }
            if (capabilities.supportsClick) {
                return Api30CompositionHaptics.createClickEffect(scale = 0.72f)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createClick()
        }
        return null
    }

    private fun buildUnpinWebsiteEffect(): VibrationEffect? {
        if (!capabilities.hasVibrator) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && capabilities.supportsEnvelopes) {
            return Api36EnvelopeHaptics.createUnpinReleaseEffect()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (capabilities.supportsQuickFall) {
                return Api30CompositionHaptics.createQuickFallEffect(scale = 0.45f)
            }
            if (capabilities.supportsTick) {
                return Api30CompositionHaptics.createTickEffect(scale = 0.48f)
            }
            if (capabilities.supportsClick) {
                return Api30CompositionHaptics.createClickEffect(scale = 0.45f)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Api29PredefinedHaptics.createTick()
        }
        return null
    }
}

@Composable
fun rememberOopsChromeHaptics(): OopsChromeHaptics {
    val context = LocalContext.current
    val view = LocalView.current
    val isInspectionMode = LocalInspectionMode.current
    val reducedMotion = remember(context, isInspectionMode) {
        if (isInspectionMode) false else context.isReducedMotionEnabled()
    }
    return remember(context, view, reducedMotion, isInspectionMode) {
        val (vibrator, capabilities) = if (isInspectionMode) {
            null to VibratorHapticCapabilities()
        } else {
            resolveCachedHapticHardware(context)
        }
        OopsChromeHaptics(
            context = context,
            view = view,
            vibrator = vibrator,
            capabilities = capabilities,
            reducedMotion = reducedMotion,
            isInspectionMode = isInspectionMode,
        )
    }
}
