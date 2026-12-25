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

import androidx.compose.ui.graphics.Color

/**
 * Shared **Candy Land Sky** Coolors palette (`#FFC8DD`, `#FFAFCC`, `#CDB4DB`, `#BDE0FE`,
 * `#A2D2FF`) plus surface-adaptive backdrop bases and high-contrast ink tokens used across
 * Onboarding, Empty Tab Sheet, and the Pirata One `'o'` Candy Sticker (`Option 3B`).
 */
object CandyLandSkyColors {
    val PastelLavender = Color(0xFFCDB4DB)
    val PastelBlushPink = Color(0xFFFFC8DD)
    val PastelRosePink = Color(0xFFFFAFCC)
    val PastelIceBlue = Color(0xFFBDE0FE)
    val PastelSkyBlue = Color(0xFFA2D2FF)
    val PastelSurfaceBase = Color(0xFFFCFEFF)

    // Surface-adaptive Empty Tab Sheet bases (shared translucent mesh composites on top)
    val EmptyTabLightSurface = Color(0xFFF5F8FD)
    val EmptyTabDarkSurface = Color(0xFF0B1020)

    // High-contrast ink anchors
    val InkOceanNavy = Color(0xFF094366)
    val InkDeepPlum = Color(0xFF3E1839)
    val InkTwilightIndigo = Color(0xFF192859)
    val InkSlateBlue = Color(0xFF2C4969)

    // Sticker gradient anchors (Candy Land Sky 3D pillowy body)
    val StickerSkyStart = Color(0xFF84C4FF)
    val StickerRoseEnd = Color(0xFFFF99BF)
    val StickerInnerOcclusion = Color(0xFF5D427A)
    val StickerDarkShadow = Color(0xFF040612)
}
