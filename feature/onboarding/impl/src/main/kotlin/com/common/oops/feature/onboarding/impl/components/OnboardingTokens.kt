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
package com.common.oops.feature.onboarding.impl.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ShapeDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.CandyLandSkyColors

/**
 * Centralized design tokens for the 4-screen onboarding flow: shared 5-color pastel palette,
 * high-contrast semantic inks, 4dp/8dp spatial rhythm, and phone-frame geometry.
 */
internal object OnboardingTokens {
    // Shared onboarding pastel palette: ["#CDB4DB", "#FFC8DD", "#FFAFCC", "#BDE0FE", "#A2D2FF"]
    val PastelLavender = CandyLandSkyColors.PastelLavender
    val PastelBlushPink = CandyLandSkyColors.PastelBlushPink
    val PastelRosePink = CandyLandSkyColors.PastelRosePink
    val PastelIceBlue = CandyLandSkyColors.PastelIceBlue
    val PastelSkyBlue = CandyLandSkyColors.PastelSkyBlue
    val PastelSurfaceBase = CandyLandSkyColors.PastelSurfaceBase

    // Primary interactive accent & high-contrast inks
    val ActionCobalt = Color(0xFF0C4BF2)
    val InkOceanNavy = CandyLandSkyColors.InkOceanNavy
    val InkDeepPlum = CandyLandSkyColors.InkDeepPlum
    val InkTwilightIndigo = CandyLandSkyColors.InkTwilightIndigo
    val InkSlateBlue = CandyLandSkyColors.InkSlateBlue
    val InkCardPrimary = Color(0xFF161336)
    val InkCardSecondary = Color(0xFF5D505A)
    val InkToggleCard = Color(0xFF121622)

    // Shared screen & chrome spacing
    val ScreenHorizontalPadding = 20.dp
    val CompactHeightBreakpoint = 560.dp

    // Bottom bar geometry & colors (Steps 2–4)
    val BottomBarHorizontalPadding = 20.dp
    val BottomBarVerticalPadding = 14.dp
    val BottomBarWaveHeight = 5.dp
    val BottomBarWaveCount = 11
    val BottomBarSlotClearance = 12.dp
    val ContentBottomClearance = 108.dp

    // Bottom-to-top backdrop depth scrim tints
    val BackdropDepthWelcome = lerp(PastelLavender, InkTwilightIndigo, 0.30f)
    val BackdropDepthHighlights = lerp(PastelRosePink, InkDeepPlum, 0.36f)
    val BackdropDepthBlockAds = lerp(PastelSkyBlue, InkOceanNavy, 0.42f)
    val BackdropDepthSetDefault = lerp(PastelLavender, InkTwilightIndigo, 0.28f)

    val BottomBarContainerColors = listOf(
        lerp(PastelSurfaceBase, PastelBlushPink, 0.36f), // Step 2 (HIGHLIGHTS): Soft pearl-blush
        lerp(PastelSurfaceBase, PastelSkyBlue, 0.34f), // Step 3 (BLOCK_ADS): Airy sky-blue
        lerp(PastelSurfaceBase, PastelLavender, 0.36f), // Step 4 (SET_DEFAULT): Soft pearl-lavender
    )

    val StepIndicatorColors = listOf(
        InkDeepPlum, // Step 2 (HIGHLIGHTS)
        InkOceanNavy, // Step 3 (BLOCK_ADS)
        ActionCobalt, // Step 4 (SET_DEFAULT)
    )

    // Step 1: Welcome (Twilight Lavender monochromatic hero)
    val WelcomeTwilightBase = Color(0xFF5C428F)
    val WelcomeTwilightShadowTopLeft = Color(0xFF462F75)
    val WelcomeTwilightShadowRight = Color(0xFF4E367E)
    val WelcomeTwilightShadowBottomRight = Color(0xFF523A85)
    val WelcomeTwilightSkylightCore = Color(0xFFE3D3F0)
    val WelcomeTwilightCenterLift = Color(0xFF9E82C8)
    val WelcomeHeadlineShadow = Color(0xFF3A2566)
    val WelcomeHeadlineToButtonGap = 28.dp
    val WelcomeCompactSpacing = 24.dp
    val WelcomeButtonContainer = Color(0xFFEFE7F7)
    val WelcomeButtonContent = Color(0xFF4B337D)
    val WelcomeButtonBorder = Color.White.copy(alpha = 0.90f)

    // Step 2: Highlights
    val HighlightsHeadlineGap = 36.dp
    val HighlightsCompactSpacing = 28.dp
    val HighlightCardContainer = BottomBarContainerColors.first()
    val HighlightCardContentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp)
    val HighlightCardOuterCorner = ShapeDefaults.ExtraLarge.topStart
    val HighlightCardInnerCorner = ShapeDefaults.Small.topStart
    val HighlightBadgeSize = 40.dp
    val HighlightBadgeIconSize = 20.dp
    val BadgePrivacyRose = Color(0xFFC8376B)
    val BadgeExtensionsPlum = Color(0xFF7E4499)
    val BadgeBangsCobalt = ActionCobalt
    val BadgeNavigateCerulean = Color(0xFF0B69A3)

    // Step 3: Phone showcase framing & Block Ads
    const val HEADER_WEIGHT = 0.22f
    const val PHONE_FRAME_WEIGHT = 0.78f
    val PhoneFrameHorizontalInset = 12.dp
    val PhoneFrameOuterCorner = 48.dp
    val PhoneFrameBezelPadding = 10.dp
    val PhoneFrameInnerCorner = 38.dp
    val PhoneFrameBezelBorderColor = Color.White.copy(alpha = 0.95f)
    val PhoneFrameHardwareButtonColor = Color.White.copy(alpha = 0.88f)
    val PhoneFrameDarkInk = Color(0xFF151824)

    val BlockAdsCardHorizontalMargin = 16.dp
    val BlockAdsCardBottomClearance = 116.dp
    val BlockAdsCardCornerRadius = 20.dp
    val BlockAdsScrimHeight = 256.dp
    val ToggleCardContainer = lerp(PastelSurfaceBase, PastelIceBlue, 0.22f)
    val ToggleCardBorder = lerp(PastelSurfaceBase, PastelIceBlue, 0.56f)
    val ToggleCardUncheckedThumb = Color(0xFF546482)
    val ToggleCardUncheckedTrack = Color(0xFFDCE6F2)
    val ToggleCardScrimTopMid = lerp(PastelSurfaceBase, PastelIceBlue, 0.45f).copy(alpha = 0.38f)
    val ToggleCardScrimMid = lerp(PastelIceBlue, PastelSkyBlue, 0.35f).copy(alpha = 0.78f)
    val ToggleCardScrimBottom = lerp(PastelSkyBlue, InkOceanNavy, 0.14f).copy(alpha = 0.96f)

    // Step 4: Set Default
    val SetDefaultAppIconSize = 176.dp
    val SetDefaultAppIconBorderWidth = 6.dp
    const val SET_DEFAULT_APP_ICON_TILT_DEGREES = 6f
    val SetDefaultIconToTitleGap = 52.dp
    val SetDefaultTitleToSubtitleGap = 22.dp
    val SetDefaultSubtitleMaxWidth = 316.dp
}
