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

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsOnboardingTheme
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

private const val EMBLEM_UNMASKED_SCALE = 1.38f
private val EmblemStickerBorder = 3.5.dp
private val EmblemScuffWhiteHigh = Color.White.copy(alpha = 0.24f)
private val EmblemScuffWhiteLow = Color.White.copy(alpha = 0.20f)
private val EmblemScuffNavy = OnboardingTokens.InkOceanNavy.copy(alpha = 0.10f)
private val EmblemShadowColor = OnboardingTokens.InkOceanNavy.copy(alpha = 0.34f)

/**
 * Full launcher icon styled as a tilted, slightly scuffed vinyl sticker,
 * shared by Onboarding Step 1 (`WELCOME`) and the final step (`SET_DEFAULT`).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingEmblemSticker(
    size: Dp,
    contentDescription: String,
    rotationZProvider: () -> Float,
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = MaterialTheme.shapes.extraLarge,
    borderWidth: Dp = EmblemStickerBorder,
    shadowElevation: Dp = 8.dp,
) {
    val stickerShape = shape
    val density = LocalDensity.current
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = rotationZProvider()
            }
            .shadow(
                elevation = shadowElevation,
                shape = stickerShape,
                ambientColor = EmblemShadowColor,
                spotColor = EmblemShadowColor,
            )
            .clip(stickerShape)
            .drawWithCache {
                val borderWidthPx = borderWidth.toPx()
                val halfBorderPx = borderWidthPx * 0.5f
                val cornerRadiusPx = stickerShape.topStart.toPx(this.size, density) - halfBorderPx
                val borderCorner = CornerRadius(cornerRadiusPx.coerceAtLeast(0f))
                val borderStroke = Stroke(width = borderWidthPx)
                val borderTopLeft = Offset(halfBorderPx, halfBorderPx)
                val borderSize = this.size.copy(
                    width = (this.size.width - borderWidthPx).coerceAtLeast(0f),
                    height = (this.size.height - borderWidthPx).coerceAtLeast(0f),
                )
                val w = this.size.width
                val h = this.size.height
                val scuff1Start = Offset(w * 0.16f, h * 0.20f)
                val scuff1End = Offset(w * 0.26f, h * 0.13f)
                val scuff1Width = 1.2.dp.toPx()
                val scuff2Start = Offset(w * 0.19f, h * 0.84f)
                val scuff2End = Offset(w * 0.30f, h * 0.78f)
                val scuff2Width = 1.1.dp.toPx()
                val scuff3Start = Offset(w * 0.74f, h * 0.82f)
                val scuff3End = Offset(w * 0.83f, h * 0.73f)
                val scuff3Width = 1.0.dp.toPx()

                onDrawWithContent {
                    drawContent()
                    drawRoundRect(
                        color = OnboardingTokens.PastelSurfaceBase,
                        topLeft = borderTopLeft,
                        size = borderSize,
                        cornerRadius = borderCorner,
                        style = borderStroke,
                    )
                    // Subtle edge-zone vinyl scuff marks (kept outside the central icon artwork)
                    drawLine(
                        color = EmblemScuffWhiteHigh,
                        start = scuff1Start,
                        end = scuff1End,
                        strokeWidth = scuff1Width,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = EmblemScuffWhiteLow,
                        start = scuff2Start,
                        end = scuff2End,
                        strokeWidth = scuff2Width,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = EmblemScuffNavy,
                        start = scuff3Start,
                        end = scuff3End,
                        strokeWidth = scuff3Width,
                        cap = StrokeCap.Round,
                    )
                }
            }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val backdropModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = EMBLEM_UNMASKED_SCALE
                scaleY = EMBLEM_UNMASKED_SCALE
            }
            .then(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.blur(
                        radius = 3.dp,
                        edgeTreatment = BlurredEdgeTreatment.Rectangle,
                    )
                } else {
                    Modifier
                },
            )
        val context = LocalContext.current
        // Use ContextCompat so <layer-list> launcher backgrounds (e.g. vector + tiled grain)
        // render cleanly; Compose's painterResource() only supports VectorDrawable/raster types.
        val backgroundDrawable = remember(context) {
            ContextCompat.getDrawable(context, OopsIcons.LauncherBackground)?.mutate()
        }
        Spacer(
            modifier = backdropModifier.drawWithCache {
                val widthPx = this.size.width.toInt().coerceAtLeast(1)
                val heightPx = this.size.height.toInt().coerceAtLeast(1)
                backgroundDrawable?.setBounds(0, 0, widthPx, heightPx)
                onDrawBehind {
                    backgroundDrawable?.let { drawable ->
                        drawIntoCanvas { canvas ->
                            drawable.draw(canvas.nativeCanvas)
                        }
                    }
                }
            },
        )
        Image(
            painter = painterResource(OopsIcons.LauncherForeground),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = EMBLEM_UNMASKED_SCALE
                    scaleY = EMBLEM_UNMASKED_SCALE
                },
        )
    }
}

@ThemePreviews
@Composable
private fun OnboardingEmblemStickerPreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(
                modifier = Modifier.size(200.dp),
                contentAlignment = Alignment.Center,
            ) {
                OnboardingEmblemSticker(
                    size = OnboardingTokens.SetDefaultAppIconSize,
                    contentDescription = "Oops icon",
                    rotationZProvider = { OnboardingTokens.SET_DEFAULT_APP_ICON_TILT_DEGREES },
                )
            }
        }
    }
}

@ThemePreviews
@Composable
private fun OnboardingEmblemStickerCirclePreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(
                modifier = Modifier.size(200.dp),
                contentAlignment = Alignment.Center,
            ) {
                OnboardingEmblemSticker(
                    size = OnboardingTokens.SetDefaultAppIconSize,
                    contentDescription = "Oops circular icon",
                    rotationZProvider = { OnboardingTokens.SET_DEFAULT_APP_ICON_TILT_DEGREES },
                    shape = CircleShape,
                    borderWidth = OnboardingTokens.SetDefaultAppIconBorderWidth,
                )
            }
        }
    }
}
