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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.component.LocalAtmosphereFlowController
import com.common.oops.core.designsystem.component.OopsAtmosphericBackdrop
import com.common.oops.core.designsystem.component.rememberIsDarkThemeSurface
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

/**
 * Shared full-bleed atmospheric No Open Tabs stage hosting the surface-adaptive Candy Land Sky
 * [OopsAtmosphericBackdrop] (with subtle Option 5B tactile film grain) and the centered interactive
 * **S3-04a Orbital Spark** Candy Sticker ([EccentricCandyStickerEmblem]), reusable across both the
 * Browser start state and Tab Switcher.
 */
@Composable
fun OopsNoOpenTabsStage(
    animateLogoEntry: Boolean,
    emblemContentDescription: String,
    modifier: Modifier = Modifier,
    bottomChromeClearance: Dp = 32.dp,
    renderBackdrop: Boolean = true,
    isPrivateTintActive: Boolean = false,
    onEmblemEntryConsumed: () -> Unit = {},
) {
    val isInspectionMode = LocalInspectionMode.current
    val isDarkSurface = rememberIsDarkThemeSurface()
    val useDarkBackdrop = isDarkSurface
    // Status and navigation bar icon appearance is owned centrally by MainActivity based on the
    // active app theme (and onboarding visibility) so transient route changes never leave stale
    // light/dark icons behind.

    val flowController = LocalAtmosphereFlowController.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val systemReducedMotion = remember(context, isInspectionMode) {
        if (isInspectionMode) false else context.isReducedMotionEnabled()
    }
    val reducedMotion = systemReducedMotion || (flowController?.isReducedMotion == true)
    val emblemHaptics = rememberOopsEmblemHaptics(reducedMotion = reducedMotion)
    val navBottomInsets = WindowInsets.navigationBars
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    val windowSize = LocalWindowInfo.current.containerSize
    val containerWidthDp = with(density) { windowSize.width.toDp() }
    val containerHeightDp = with(density) { windowSize.height.toDp() }

    Box(modifier = modifier.fillMaxSize()) {
        if (renderBackdrop) {
            OopsAtmosphericBackdrop(
                isPrivateTintActive = isPrivateTintActive,
                isDarkSurface = isDarkSurface,
                reducedMotion = reducedMotion,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val shorterDimension = minOf(containerWidthDp, containerHeightDp)
        val emblemSize = (shorterDimension * 0.48f).coerceIn(176.dp, 232.dp)
        // Start just below the bottom edge so the sticker glides smoothly up into rest.
        val entranceOffsetPx = with(density) { (containerHeightDp * 0.52f).toPx() }

        EccentricCandyStickerEmblem(
            contentDescriptionText = emblemContentDescription,
            emblemSize = emblemSize,
            animateLogoEntry = animateLogoEntry,
            entryOffsetPx = entranceOffsetPx,
            reducedMotion = reducedMotion,
            isDarkSurface = useDarkBackdrop,
            flowController = flowController,
            onEmblemEntryConsumed = onEmblemEntryConsumed,
            onGrab = emblemHaptics::onEmblemGrab,
            onDragStep = { deltaX, deltaY, offsetX, offsetY, uptimeMs ->
                emblemHaptics.onEmblemDragStep(
                    deltaXPx = deltaX,
                    deltaYPx = deltaY,
                    offsetXPx = offsetX,
                    offsetYPx = offsetY,
                    density = density.density,
                    nowMs = uptimeMs,
                )
            },
            onRelease = { offsetX, offsetY, rotationDeg, velX, velY ->
                emblemHaptics.onEmblemRelease(
                    offsetXPx = offsetX,
                    offsetYPx = offsetY,
                    rotationDeg = rotationDeg,
                    velocityXPx = velX,
                    velocityYPx = velY,
                    density = density.density,
                )
            },
            modifier = Modifier
                .align(Alignment.Center)
                .windowInsetsPadding(navBottomInsets)
                .padding(bottom = bottomChromeClearance),
        )
    }
}

@ThemePreviews
@Composable
private fun OopsNoOpenTabsStagePreview() {
    OopsTheme {
        OopsNoOpenTabsStage(
            animateLogoEntry = false,
            emblemContentDescription = "Oops logo",
        )
    }
}
