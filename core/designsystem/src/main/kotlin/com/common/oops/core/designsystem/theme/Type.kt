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
package com.common.oops.core.designsystem.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.common.oops.core.designsystem.R

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

internal val bodyFontFamily = FontFamily(
    Font(
        googleFont = GoogleFont("Geist"),
        fontProvider = provider,
    ),
)

internal val displayFontFamily = FontFamily(
    Font(
        googleFont = GoogleFont("Google Sans Flex"),
        fontProvider = provider,
        weight = FontWeight.Normal,
    ),
    Font(
        googleFont = GoogleFont("Google Sans Flex"),
        fontProvider = provider,
        weight = FontWeight.Medium,
    ),
    Font(
        googleFont = GoogleFont("Google Sans Flex"),
        fontProvider = provider,
        weight = FontWeight.SemiBold,
    ),
    Font(
        googleFont = GoogleFont("Google Sans Flex"),
        fontProvider = provider,
        weight = FontWeight.Bold,
    ),
)

internal val onboardingDisplayFontFamily = FontFamily(
    Font(
        googleFont = GoogleFont("Instrument Serif"),
        fontProvider = provider,
        weight = FontWeight.Normal,
        style = FontStyle.Normal,
    ),
    Font(
        googleFont = GoogleFont("Instrument Serif"),
        fontProvider = provider,
        weight = FontWeight.Normal,
        style = FontStyle.Italic,
    ),
)

private val DisplayLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

private fun TextStyle.withDisplayMetrics(
    displayFont: FontFamily,
    lineHeight: TextUnit,
): TextStyle = copy(
    fontFamily = displayFont,
    lineHeight = lineHeight,
    lineHeightStyle = DisplayLineHeightStyle,
)

// Default Material 3 typography values
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val baseline = Typography()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun createOopsTypography(displayFont: FontFamily): Typography = Typography(
    displayLarge = baseline.displayLarge.withDisplayMetrics(displayFont, lineHeight = 58.sp),
    displayMedium = baseline.displayMedium.withDisplayMetrics(displayFont, lineHeight = 46.sp),
    displaySmall = baseline.displaySmall.withDisplayMetrics(displayFont, lineHeight = 38.sp),
    headlineLarge = baseline.headlineLarge.withDisplayMetrics(displayFont, lineHeight = 35.sp),
    headlineMedium = baseline.headlineMedium.withDisplayMetrics(displayFont, lineHeight = 31.sp),
    headlineSmall = baseline.headlineSmall.withDisplayMetrics(displayFont, lineHeight = 27.sp),
    titleLarge = baseline.titleLarge.copy(fontFamily = bodyFontFamily),
    titleMedium = baseline.titleMedium.copy(fontFamily = bodyFontFamily),
    titleSmall = baseline.titleSmall.copy(fontFamily = bodyFontFamily),
    bodyLarge = baseline.bodyLarge.copy(fontFamily = bodyFontFamily),
    bodyMedium = baseline.bodyMedium.copy(fontFamily = bodyFontFamily),
    bodySmall = baseline.bodySmall.copy(fontFamily = bodyFontFamily),
    labelLarge = baseline.labelLarge.copy(fontFamily = bodyFontFamily),
    labelMedium = baseline.labelMedium.copy(fontFamily = bodyFontFamily),
    labelSmall = baseline.labelSmall.copy(fontFamily = bodyFontFamily),
    displayLargeEmphasized = baseline.displayLargeEmphasized.withDisplayMetrics(displayFont, lineHeight = 58.sp),
    displayMediumEmphasized = baseline.displayMediumEmphasized.withDisplayMetrics(displayFont, lineHeight = 46.sp),
    displaySmallEmphasized = baseline.displaySmallEmphasized.withDisplayMetrics(displayFont, lineHeight = 38.sp),
    headlineLargeEmphasized = baseline.headlineLargeEmphasized.withDisplayMetrics(displayFont, lineHeight = 35.sp),
    headlineMediumEmphasized = baseline.headlineMediumEmphasized.withDisplayMetrics(displayFont, lineHeight = 31.sp),
    headlineSmallEmphasized = baseline.headlineSmallEmphasized.withDisplayMetrics(displayFont, lineHeight = 27.sp),
    titleLargeEmphasized = baseline.titleLargeEmphasized.copy(fontFamily = bodyFontFamily),
    titleMediumEmphasized = baseline.titleMediumEmphasized.copy(fontFamily = bodyFontFamily),
    titleSmallEmphasized = baseline.titleSmallEmphasized.copy(fontFamily = bodyFontFamily),
    bodyLargeEmphasized = baseline.bodyLargeEmphasized.copy(fontFamily = bodyFontFamily),
    bodyMediumEmphasized = baseline.bodyMediumEmphasized.copy(fontFamily = bodyFontFamily),
    bodySmallEmphasized = baseline.bodySmallEmphasized.copy(fontFamily = bodyFontFamily),
    labelLargeEmphasized = baseline.labelLargeEmphasized.copy(fontFamily = bodyFontFamily),
    labelMediumEmphasized = baseline.labelMediumEmphasized.copy(fontFamily = bodyFontFamily),
    labelSmallEmphasized = baseline.labelSmallEmphasized.copy(fontFamily = bodyFontFamily),
)

val InstrumentSerifFontFamily: FontFamily = onboardingDisplayFontFamily

internal val OopsTypography = createOopsTypography(displayFontFamily)

internal val OopsOnboardingTypography = createOopsTypography(onboardingDisplayFontFamily)
