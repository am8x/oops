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
package com.common.oops.core.designsystem.component

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import android.graphics.Paint as AndroidPaint

// Canonical Oops launcher mark (lore v1.18 - V2 Option A Pirata One lowercase 'o') shared with
// `ic_launcher_foreground.xml`, `ic_launcher_monochrome_foreground.xml`, and `OopsCandyStickerMark`.
internal const val OOPS_EMBLEM_PATH_DATA =
    "M189.80,311.60L189.80,178.80C189.80,176.93 205.00,170.40 235.40,159.20C265.80,147.73 283.27,142.00 287.80,142.00C292.33,142.00 299.13,147.47 308.20,158.40C317.53,169.33 322.20,179.20 322.20,188.00L322.20,332.80C322.20,334.93 307.53,341.73 278.20,353.20C249.13,364.40 231.27,370.00 224.60,370.00C218.20,370.00 210.73,364.27 202.20,352.80C193.93,341.33 189.80,327.60 189.80,311.60ZM258.20,333.20C263.27,333.20 268.47,331.07 273.80,326.80L273.80,208.80C273.80,189.07 267.00,179.20 253.40,179.20C248.07,179.20 242.87,181.20 237.80,185.20L237.80,303.60C237.80,323.33 244.60,333.20 258.20,333.20Z"

private val AmbientShadowColor = Color(0xFF094366)
private val SkyGlowShadowColor = Color(0xFF84C4FF)
private val InnerShadowRimColor = Color(0xFF5694D1)

/**
 * Renders Oops's canonical Pirata One lowercase 'o' foreground mark parsed from the `512x512`
 * launcher foreground vector path (`ic_launcher_foreground.xml` /
 * `ic_launcher_monochrome_foreground.xml`, lore v1.18 - V2 Option A).
 */
@Composable
fun OopsForegroundEmblem(
    modifier: Modifier = Modifier,
) {
    val isInspectionMode = LocalInspectionMode.current
    val useNativeBlur = !isInspectionMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    Spacer(
        modifier = modifier.drawWithCache {
            val minDim = minOf(size.width, size.height)
            val basePath = PathParser().parsePathString(OOPS_EMBLEM_PATH_DATA).toPath()
            val rawBounds = basePath.getBounds()
            val glyphExtent = maxOf(rawBounds.width, rawBounds.height).coerceAtLeast(1f)

            // Fit the widest glyph extent to ~85% of the canvas so the wide launcher mark keeps
            // its pill proportion and soft glow & shadow never clip.
            val scale = (minDim * 0.85f) / glyphExtent
            val scaledCenterX = rawBounds.center.x * scale
            val scaledCenterY = rawBounds.center.y * scale
            val translateX = (size.width / 2f) - scaledCenterX
            val translateY = (size.height / 2f) - scaledCenterY

            fun buildTransformedPath(offsetXSvg: Float = 0f, offsetYSvg: Float = 0f): Path {
                val matrix = Matrix()
                matrix.translate(
                    x = translateX + offsetXSvg * scale,
                    y = translateY + offsetYSvg * scale,
                )
                matrix.scale(x = scale, y = scale)
                return Path().apply {
                    addPath(basePath)
                    transform(matrix)
                }
            }

            val glyphPath = buildTransformedPath()
            val glyphBounds = glyphPath.getBounds()
            val ambientShadowPath = buildTransformedPath(offsetXSvg = 0f, offsetYSvg = 11f)
            val roseGlowPath = buildTransformedPath(offsetXSvg = 0f, offsetYSvg = 7f)
            val innerHighlightPath = buildTransformedPath(offsetXSvg = 3.5f, offsetYSvg = 4.5f)
            val innerShadowPath = buildTransformedPath(offsetXSvg = -3.5f, offsetYSvg = -4.5f)

            val ambientBlurPaint = if (useNativeBlur) {
                AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    color = AmbientShadowColor.copy(alpha = 0.42f).toArgb()
                    maskFilter = BlurMaskFilter((14f * scale).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                }
            } else {
                null
            }

            val roseBlurPaint = if (useNativeBlur) {
                AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    color = SkyGlowShadowColor.copy(alpha = 0.22f).toArgb()
                    maskFilter = BlurMaskFilter((16f * scale).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                }
            } else {
                null
            }

            val primaryFillBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.46f),
                    0.52f to Color(0xFFFFF0FA).copy(alpha = 0.28f),
                    1.00f to Color(0xFFFFFAFF).copy(alpha = 0.40f),
                ),
                start = glyphBounds.topLeft,
                end = glyphBounds.bottomRight,
            )

            val sheenFillBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.36f),
                    0.35f to Color.White.copy(alpha = 0.04f),
                    0.68f to Color(0xFFFFE0F5).copy(alpha = 0.06f),
                    1.00f to Color.White.copy(alpha = 0.26f),
                ),
                start = Offset(glyphBounds.right, glyphBounds.top),
                end = Offset(glyphBounds.left, glyphBounds.bottom),
            )

            val outerStrokeBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to Color.White,
                    0.48f to Color.White.copy(alpha = 0.42f),
                    1.00f to Color(0xFFFFF2FC).copy(alpha = 0.88f),
                ),
                start = glyphBounds.topLeft,
                end = glyphBounds.bottomRight,
            )

            val outerStroke = Stroke(
                width = (2.4f * scale).coerceAtLeast(1.2f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            val innerRimStroke = Stroke(
                width = (3.2f * scale).coerceAtLeast(1.4f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            val softShadowStroke = Stroke(
                width = (12f * scale).coerceAtLeast(2f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = PathEffect.cornerPathEffect(4f * scale),
            )

            onDrawBehind {
                if (minDim <= 0f) return@onDrawBehind

                // 1. Soft ambient + rose-pink drop shadow glow beneath the glyph.
                if (ambientBlurPaint != null && roseBlurPaint != null) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawPath(ambientShadowPath.asAndroidPath(), ambientBlurPaint)
                        canvas.nativeCanvas.drawPath(roseGlowPath.asAndroidPath(), roseBlurPaint)
                    }
                } else {
                    drawPath(path = ambientShadowPath, color = AmbientShadowColor.copy(alpha = 0.20f))
                    drawPath(
                        path = ambientShadowPath,
                        color = AmbientShadowColor.copy(alpha = 0.14f),
                        style = softShadowStroke,
                    )
                    drawPath(
                        path = roseGlowPath,
                        color = SkyGlowShadowColor.copy(alpha = 0.14f),
                        style = softShadowStroke,
                    )
                }

                // 2. Frosted translucent Liquid Glass interior + secondary sheen.
                drawPath(path = glyphPath, brush = primaryFillBrush)
                drawPath(path = glyphPath, brush = sheenFillBrush)

                // 3. Clipped inner specular highlight & opposing shadow rim.
                clipPath(glyphPath) {
                    drawPath(
                        path = innerHighlightPath,
                        color = Color.White.copy(alpha = 0.72f),
                        style = innerRimStroke,
                    )
                    drawPath(
                        path = innerShadowPath,
                        color = InnerShadowRimColor.copy(alpha = 0.24f),
                        style = innerRimStroke,
                    )
                }

                // 4. Crisp white gradient outer stroke defining the emblem silhouette.
                drawPath(
                    path = glyphPath,
                    brush = outerStrokeBrush,
                    style = outerStroke,
                )
            }
        },
    )
}

@ThemePreviews
@Composable
private fun OopsForegroundEmblemPreview() {
    OopsTheme {
        Box(
            modifier = Modifier.size(220.dp),
            contentAlignment = Alignment.Center,
        ) {
            OopsAtmosphericBackdrop(modifier = Modifier.fillMaxSize())
            OopsForegroundEmblem(modifier = Modifier.size(160.dp))
        }
    }
}
