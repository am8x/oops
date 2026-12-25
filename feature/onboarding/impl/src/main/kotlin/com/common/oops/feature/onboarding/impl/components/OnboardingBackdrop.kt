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

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalInspectionMode
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import android.graphics.Color as AndroidColor

private const val ONBOARDING_GRAIN_AGSL = """
float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
half4 main(float2 fragCoord) {
    float2 p1 = floor(fragCoord);
    float2 p2 = floor(fragCoord * 0.5);
    float n = mix(hash12(p1), hash12(p2 + 19.7), 0.44);
    float centered = n - 0.5;
    float shade = centered > 0.0 ? 1.0 : 0.0;
    float a = abs(centered) * 0.24;
    return half4(half3(shade * a), half(a));
}
"""

private data class RadialGlowSpec(
    val centerXFraction: Float,
    val centerYFraction: Float,
    val radiusMinDimFraction: Float,
    val color: Color,
    val peakAlpha: Float,
)

private data class StepBackdropPalette(
    val stop0: Color,
    val stop1: Color,
    val stop2: Color,
    val stop3: Color,
    val stop4: Color,
    val stop2Pos: Float,
    val gradientTransformA: Float,
    val gradientTransformB: Float,
    val gradientTransformTx: Float,
    val radialGlows: List<RadialGlowSpec> = emptyList(),
    val bottomScrimColor: Color,
    val bottomScrimAlpha: Float,
    val bottomScrimTopFraction: Float,
    val frostAlpha: Float,
    val grainStrength: Float,
)

private fun threeStopPalette(
    top: Color,
    middle: Color,
    bottom: Color,
    midStop: Float,
    gradientTransformA: Float,
    gradientTransformB: Float,
    gradientTransformTx: Float,
    radialGlows: List<RadialGlowSpec> = emptyList(),
    bottomScrimColor: Color,
    bottomScrimAlpha: Float,
    bottomScrimTopFraction: Float,
    frostAlpha: Float,
    grainStrength: Float,
): StepBackdropPalette = StepBackdropPalette(
    stop0 = top,
    stop1 = lerp(top, middle, 0.25f / midStop),
    stop2 = middle,
    stop3 = lerp(middle, bottom, (0.62f - midStop) / (1f - midStop)),
    stop4 = bottom,
    stop2Pos = midStop,
    gradientTransformA = gradientTransformA,
    gradientTransformB = gradientTransformB,
    gradientTransformTx = gradientTransformTx,
    radialGlows = radialGlows,
    bottomScrimColor = bottomScrimColor,
    bottomScrimAlpha = bottomScrimAlpha,
    bottomScrimTopFraction = bottomScrimTopFraction,
    frostAlpha = frostAlpha,
    grainStrength = grainStrength,
)

private val StepPalettes = listOf(
    // Step 1: Welcome (Twilight Lavender monochromatic: #5C428F -> #CDB4DB + sculpted lavender light folds)
    StepBackdropPalette(
        stop0 = OnboardingTokens.WelcomeTwilightBase,
        stop1 = lerp(OnboardingTokens.WelcomeTwilightBase, OnboardingTokens.PastelLavender, 0.25f),
        stop2 = lerp(OnboardingTokens.WelcomeTwilightBase, OnboardingTokens.PastelLavender, 0.52f),
        stop3 = lerp(OnboardingTokens.WelcomeTwilightBase, OnboardingTokens.PastelLavender, 0.68f),
        stop4 = OnboardingTokens.PastelLavender,
        stop2Pos = 0.52f,
        gradientTransformA = 0.58f,
        gradientTransformB = 0.81f,
        gradientTransformTx = 0.10f,
        radialGlows = listOf(
            RadialGlowSpec(
                centerXFraction = 0.179f,
                centerYFraction = 0.118f,
                radiusMinDimFraction = 0.718f,
                color = OnboardingTokens.WelcomeTwilightShadowTopLeft,
                peakAlpha = 0.86f,
            ),
            RadialGlowSpec(
                centerXFraction = 1.231f,
                centerYFraction = 0.509f,
                radiusMinDimFraction = 0.897f,
                color = OnboardingTokens.WelcomeTwilightShadowRight,
                peakAlpha = 0.78f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.360f,
                centerYFraction = 0.440f,
                radiusMinDimFraction = 0.780f,
                color = OnboardingTokens.PastelLavender,
                peakAlpha = 0.68f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.380f,
                centerYFraction = 0.580f,
                radiusMinDimFraction = 0.580f,
                color = OnboardingTokens.WelcomeTwilightSkylightCore,
                peakAlpha = 0.36f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.385f,
                centerYFraction = 0.818f,
                radiusMinDimFraction = 0.692f,
                color = OnboardingTokens.PastelLavender,
                peakAlpha = 0.86f,
            ),
            RadialGlowSpec(
                centerXFraction = 1.128f,
                centerYFraction = 0.948f,
                radiusMinDimFraction = 0.667f,
                color = OnboardingTokens.WelcomeTwilightShadowBottomRight,
                peakAlpha = 0.72f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.500f,
                centerYFraction = 0.464f,
                radiusMinDimFraction = 0.462f,
                color = OnboardingTokens.WelcomeTwilightCenterLift,
                peakAlpha = 0.32f,
            ),
        ),
        frostAlpha = 0f,
        bottomScrimColor = OnboardingTokens.BackdropDepthWelcome,
        bottomScrimAlpha = 0.16f,
        bottomScrimTopFraction = 0.50f,
        grainStrength = 0.78f,
    ),
    // Step 2: Built to get out of your way (Warm Blush -> Rose -> Lavender-Rose + backlit card halo)
    StepBackdropPalette(
        stop0 = Color(0xFFFFD6E6),
        stop1 = OnboardingTokens.PastelBlushPink,
        stop2 = lerp(OnboardingTokens.PastelBlushPink, OnboardingTokens.PastelRosePink, 0.65f),
        stop3 = OnboardingTokens.PastelRosePink,
        stop4 = Color(0xFFD4BBE2),
        stop2Pos = 0.52f,
        gradientTransformA = 0.08f,
        gradientTransformB = 0.99f,
        gradientTransformTx = 0f,
        radialGlows = listOf(
            RadialGlowSpec(
                centerXFraction = 0.846f,
                centerYFraction = 0.166f,
                radiusMinDimFraction = 0.564f,
                color = Color(0xFFFFE4EE),
                peakAlpha = 0.62f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.256f,
                centerYFraction = 0.877f,
                radiusMinDimFraction = 0.564f,
                color = OnboardingTokens.PastelLavender,
                peakAlpha = 0.50f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.50f,
                centerYFraction = 0.509f,
                radiusMinDimFraction = 0.538f,
                color = Color(0xFFFFF5F8),
                peakAlpha = 0.48f,
            ),
        ),
        bottomScrimColor = OnboardingTokens.BackdropDepthHighlights,
        bottomScrimAlpha = 0.22f,
        bottomScrimTopFraction = 0.40f,
        frostAlpha = 0f,
        grainStrength = 0.78f,
    ),
    // Step 3: Block Ads (Cool Ice -> Sky -> Periwinkle-Lavender + backlit card halo)
    StepBackdropPalette(
        stop0 = Color(0xFFCCE7FF),
        stop1 = OnboardingTokens.PastelIceBlue,
        stop2 = lerp(OnboardingTokens.PastelIceBlue, OnboardingTokens.PastelSkyBlue, 0.65f),
        stop3 = OnboardingTokens.PastelSkyBlue,
        stop4 = Color(0xFFC5BCE3),
        stop2Pos = 0.52f,
        gradientTransformA = 0.08f,
        gradientTransformB = 0.99f,
        gradientTransformTx = 0f,
        radialGlows = listOf(
            RadialGlowSpec(
                centerXFraction = 0.282f,
                centerYFraction = 0.178f,
                radiusMinDimFraction = 0.564f,
                color = Color(0xFFDDF0FF),
                peakAlpha = 0.62f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.872f,
                centerYFraction = 0.877f,
                radiusMinDimFraction = 0.564f,
                color = OnboardingTokens.PastelLavender,
                peakAlpha = 0.46f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.50f,
                centerYFraction = 0.509f,
                radiusMinDimFraction = 0.538f,
                color = Color(0xFFF2F9FF),
                peakAlpha = 0.48f,
            ),
        ),
        bottomScrimColor = OnboardingTokens.BackdropDepthBlockAds,
        bottomScrimAlpha = 0.24f,
        bottomScrimTopFraction = 0.40f,
        frostAlpha = 0f,
        grainStrength = 0.78f,
    ),
    // Step 4: Set Default (The Reunion: Lavender -> Pearl Mist + Rose/Sky top blooms + backlit icon halo)
    StepBackdropPalette(
        stop0 = OnboardingTokens.PastelLavender,
        stop1 = Color(0xFFDECBE9),
        stop2 = Color(0xFFE8DCF0),
        stop3 = Color(0xFFEFE6F5),
        stop4 = Color(0xFFF5F7FC),
        stop2Pos = 0.48f,
        gradientTransformA = 0.08f,
        gradientTransformB = 0.99f,
        gradientTransformTx = 0f,
        radialGlows = listOf(
            RadialGlowSpec(
                centerXFraction = 0.282f,
                centerYFraction = 0.178f,
                radiusMinDimFraction = 0.538f,
                color = OnboardingTokens.PastelRosePink,
                peakAlpha = 0.68f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.821f,
                centerYFraction = 0.201f,
                radiusMinDimFraction = 0.538f,
                color = OnboardingTokens.PastelSkyBlue,
                peakAlpha = 0.68f,
            ),
            RadialGlowSpec(
                centerXFraction = 0.50f,
                centerYFraction = 0.403f,
                radiusMinDimFraction = 0.538f,
                color = OnboardingTokens.PastelSurfaceBase,
                peakAlpha = 0.52f,
            ),
        ),
        bottomScrimColor = OnboardingTokens.BackdropDepthSetDefault,
        bottomScrimAlpha = 0f,
        bottomScrimTopFraction = 0.50f,
        frostAlpha = 0.04f,
        grainStrength = 0.45f,
    ),
)

private class CachedRadialGlow(
    val brush: Brush,
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val peakAlpha: Float,
)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Api33OnboardingGrain {
    @DoNotInline
    fun createBrush(): ShaderBrush? = runCatching {
        ShaderBrush(RuntimeShader(ONBOARDING_GRAIN_AGSL))
    }.getOrNull()
}

private object FallbackPaperGrainCache {
    @Volatile
    var cachedBrush: ShaderBrush? = null

    fun getOrCreateSync(tileSize: Int = 128): ShaderBrush {
        cachedBrush?.let { return it }
        val brush = createFallbackPaperGrainBrush(tileSize)
        cachedBrush = brush
        return brush
    }
}

private fun createFallbackPaperGrainBrush(tileSize: Int = 128): ShaderBrush {
    val pixels = IntArray(tileSize * tileSize)
    for (y in 0 until tileSize) {
        for (x in 0 until tileSize) {
            val n1 = tileHash(x, y)
            val n2 = tileHash((x / 2) + 19, (y / 2) + 37)
            val n = n1 * 0.56f + n2 * 0.44f
            val centered = n - 0.5f
            val shade = if (centered > 0f) 255 else 0
            val alpha = (abs(centered) * 0.24f * 255f).toInt().coerceIn(0, 255)
            pixels[y * tileSize + x] = AndroidColor.argb(alpha, shade, shade, shade)
        }
    }
    val bitmap = Bitmap.createBitmap(pixels, tileSize, tileSize, Bitmap.Config.ARGB_8888)
    return ShaderBrush(
        ImageShader(
            image = bitmap.asImageBitmap(),
            tileModeX = TileMode.Repeated,
            tileModeY = TileMode.Repeated,
        ),
    )
}

private fun tileHash(x: Int, y: Int): Float {
    var h = (x * 374761393) xor (y * 668265263)
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h ushr 8).toFloat() / 16777216f
}

private fun createStepBaseBrush(
    palette: StepBackdropPalette,
    width: Float,
    height: Float,
): Brush? {
    if (palette.stop0 == palette.stop2 && palette.stop2 == palette.stop4) {
        return null
    }
    return if (palette.gradientTransformA == 0f && palette.gradientTransformB == 1f && palette.gradientTransformTx == 0f) {
        Brush.verticalGradient(
            0f to palette.stop0,
            0.25f to palette.stop1,
            palette.stop2Pos to palette.stop2,
            0.62f to palette.stop3,
            1f to palette.stop4,
            startY = 0f,
            endY = height,
        )
    } else {
        val gx = palette.gradientTransformA / width
        val gy = palette.gradientTransformB / height
        val lenSq = gx * gx + gy * gy
        if (lenSq <= 0f) {
            null
        } else {
            Brush.linearGradient(
                0f to palette.stop0,
                0.25f to palette.stop1,
                palette.stop2Pos to palette.stop2,
                0.62f to palette.stop3,
                1f to palette.stop4,
                start = Offset(
                    x = (-palette.gradientTransformTx * gx) / lenSq,
                    y = (-palette.gradientTransformTx * gy) / lenSq,
                ),
                end = Offset(
                    x = ((1f - palette.gradientTransformTx) * gx) / lenSq,
                    y = ((1f - palette.gradientTransformTx) * gy) / lenSq,
                ),
            )
        }
    }
}

private fun createStepScrimBrush(
    palette: StepBackdropPalette,
    height: Float,
): Brush? {
    if (palette.bottomScrimAlpha <= 0.005f) return null
    val topStop = palette.bottomScrimTopFraction.coerceIn(0f, 0.95f)
    val midLowStop = topStop + (1f - topStop) * 0.42f
    val midHighStop = topStop + (1f - topStop) * 0.74f
    val color = palette.bottomScrimColor
    val baseAlpha = palette.bottomScrimAlpha
    return Brush.verticalGradient(
        topStop to Color.Transparent,
        midLowStop to color.copy(alpha = baseAlpha * 0.28f),
        midHighStop to color.copy(alpha = baseAlpha * 0.72f),
        1f to color.copy(alpha = baseAlpha),
        startY = 0f,
        endY = height,
    )
}

private val SplashHarmonizedTwilight = Color(0xFF6B50A0)
private val SplashHarmonizedMid = lerp(OnboardingTokens.WelcomeTwilightBase, OnboardingTokens.PastelLavender, 0.45f)
private val SplashHarmonizedBottom = lerp(OnboardingTokens.WelcomeTwilightBase, OnboardingTokens.PastelLavender, 0.82f)
private val SplashPalette = threeStopPalette(
    top = SplashHarmonizedTwilight,
    middle = SplashHarmonizedMid,
    bottom = SplashHarmonizedBottom,
    midStop = 0.52f,
    gradientTransformA = StepPalettes[0].gradientTransformA,
    gradientTransformB = StepPalettes[0].gradientTransformB,
    gradientTransformTx = StepPalettes[0].gradientTransformTx,
    bottomScrimColor = Color.Transparent,
    bottomScrimAlpha = 0f,
    bottomScrimTopFraction = 1f,
    frostAlpha = 0f,
    grainStrength = 0f,
)

/**
 * Full-bleed onboarding backdrop interpolating pastel gradients with radial color blooms
 * and paper-grain texture across Steps 1–4 using [Modifier.drawWithCache] with zero per-frame
 * allocations and zero idle VSync redraws once the 500ms Welcome entrance settles.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingBackdrop(
    pageOffsetProvider: () -> Float,
    modifier: Modifier = Modifier,
    animationsEnabled: Boolean = rememberAreAnimationsEnabled(),
) {
    val isInspectionMode = LocalInspectionMode.current
    val api33Brush = remember(isInspectionMode) {
        if (!isInspectionMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33OnboardingGrain.createBrush()
        } else {
            null
        }
    }
    val grainBrush by produceState(
        initialValue = api33Brush ?: if (isInspectionMode) {
            FallbackPaperGrainCache.getOrCreateSync()
        } else {
            FallbackPaperGrainCache.cachedBrush
        },
        key1 = api33Brush,
        key2 = isInspectionMode,
    ) {
        if (value == null) {
            value = withContext(Dispatchers.Default) {
                FallbackPaperGrainCache.getOrCreateSync()
            }
        }
    }

    val shouldAnimateIntro = animationsEnabled && !isInspectionMode
    val introEffectsSpec = OopsMotion.expressive.slowEffectsSpec<Float>()
    val step1IntroProgress = remember {
        Animatable(if (shouldAnimateIntro) 0f else 1f)
    }
    LaunchedEffect(shouldAnimateIntro) {
        if (shouldAnimateIntro) {
            step1IntroProgress.animateTo(
                targetValue = 1f,
                animationSpec = introEffectsSpec,
            )
        } else {
            step1IntroProgress.snapTo(1f)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val width = size.width
                val height = size.height
                val minDim = size.minDimension
                val maxDim = size.maxDimension

                val baseBrushes = if (width > 0f && height > 0f) {
                    Array(StepPalettes.size) { index ->
                        createStepBaseBrush(StepPalettes[index], width, height)
                    }
                } else {
                    emptyArray()
                }
                val splashBrush = if (width > 0f && height > 0f) {
                    createStepBaseBrush(SplashPalette, width, height)
                } else {
                    null
                }
                val stepGlows = Array(StepPalettes.size) { stepIdx ->
                    val specs = StepPalettes[stepIdx].radialGlows
                    Array(specs.size) { glowIdx ->
                        val spec = specs[glowIdx]
                        val radius = (minDim * spec.radiusMinDimFraction).coerceAtLeast(1f)
                        CachedRadialGlow(
                            brush = Brush.radialGradient(
                                0f to spec.color,
                                0.55f to spec.color.copy(alpha = 0.35f),
                                1f to spec.color.copy(alpha = 0f),
                                center = Offset.Zero,
                                radius = radius,
                            ),
                            centerX = width * spec.centerXFraction,
                            centerY = height * spec.centerYFraction,
                            radius = radius,
                            peakAlpha = spec.peakAlpha,
                        )
                    }
                }
                val frostBrush = Brush.radialGradient(
                    0f to Color.White,
                    0.5f to Color.White.copy(alpha = 0.35f),
                    1f to Color.Transparent,
                    center = Offset(width * 0.45f, height * 0.50f),
                    radius = (maxDim * 0.75f).coerceAtLeast(1f),
                )
                val scrimBrushes = if (height > 0f) {
                    Array(StepPalettes.size) { index ->
                        createStepScrimBrush(StepPalettes[index], height)
                    }
                } else {
                    emptyArray()
                }

                onDrawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                    val clamped = pageOffsetProvider().coerceIn(0f, StepPalettes.lastIndex.toFloat())
                    val baseIndex = floor(clamped).toInt().coerceIn(0, StepPalettes.lastIndex)
                    val nextIndex = (baseIndex + 1).coerceAtMost(StepPalettes.lastIndex)
                    val fraction = clamped - baseIndex
                    val intro = step1IntroProgress.value
                    val step1Weight = (1f - clamped).coerceIn(0f, 1f)
                    val splashBlend = (1f - intro) * step1Weight

                    val from = StepPalettes[baseIndex]
                    val to = StepPalettes[nextIndex]
                    val fromBrush = baseBrushes[baseIndex]
                    if (fromBrush != null) {
                        drawRect(brush = fromBrush)
                    } else {
                        drawRect(color = from.stop0)
                    }
                    if (baseIndex != nextIndex && fraction > 0.005f) {
                        val toBrush = baseBrushes[nextIndex]
                        if (toBrush != null) {
                            drawRect(brush = toBrush, alpha = fraction)
                        } else {
                            drawRect(color = to.stop0, alpha = fraction)
                        }
                    }
                    if (splashBlend > 0.005f && splashBrush != null) {
                        drawRect(brush = splashBrush, alpha = splashBlend)
                    }

                    val fromGlowWeight = if (baseIndex == nextIndex) 1f else 1f - fraction
                    if (fromGlowWeight > 0.005f) {
                        val glows = stepGlows[baseIndex]
                        for (index in glows.indices) {
                            val glow = glows[index]
                            if (baseIndex == 0) {
                                val isSkylightBeam = index == 2 || index == 3 || index == 4
                                val sweepOffsetX = if (isSkylightBeam) 0.08f * (1f - intro) * size.width else 0f
                                val sweepOffsetY = if (isSkylightBeam) {
                                    0.18f * (1f - intro) * size.height
                                } else {
                                    0.05f * (1f - intro) * size.height
                                }
                                val introAlphaScale = if (isSkylightBeam) {
                                    0.28f + 0.72f * intro
                                } else {
                                    0.20f + 0.80f * intro
                                }
                                drawCachedGlow(
                                    glow = glow,
                                    weight = fromGlowWeight * introAlphaScale,
                                    offsetX = sweepOffsetX,
                                    offsetY = sweepOffsetY,
                                )
                            } else {
                                drawCachedGlow(glow = glow, weight = fromGlowWeight)
                            }
                        }
                    }
                    if (baseIndex != nextIndex && fraction > 0.005f) {
                        val glows = stepGlows[nextIndex]
                        for (index in glows.indices) {
                            drawCachedGlow(glow = glows[index], weight = fraction)
                        }
                    }

                    val frostAlpha = from.frostAlpha + (to.frostAlpha - from.frostAlpha) * fraction
                    if (frostAlpha > 0.005f) {
                        drawRect(brush = frostBrush, alpha = frostAlpha.coerceIn(0f, 1f))
                    }

                    val fromScrim = scrimBrushes[baseIndex]
                    if (fromScrim != null) {
                        val introScale = if (baseIndex == 0) 0.25f + 0.75f * intro else 1f
                        val alpha = (1f - fraction) * introScale
                        if (alpha > 0.005f) {
                            drawRect(brush = fromScrim, alpha = alpha)
                        }
                    }
                    if (baseIndex != nextIndex && fraction > 0.005f) {
                        val toScrim = scrimBrushes[nextIndex]
                        if (toScrim != null) {
                            drawRect(brush = toScrim, alpha = fraction)
                        }
                    }

                    val grainStrength =
                        (from.grainStrength + (to.grainStrength - from.grainStrength) * fraction) *
                            (1f - 0.55f * splashBlend)
                    val activeGrain = grainBrush
                    if (grainStrength > 0.005f && activeGrain != null) {
                        drawRect(brush = activeGrain, alpha = grainStrength.coerceIn(0f, 1f))
                    }
                }
            },
    )
}

private fun DrawScope.drawCachedGlow(
    glow: CachedRadialGlow,
    weight: Float,
    offsetX: Float = 0f,
    offsetY: Float = 0f,
) {
    val alpha = (glow.peakAlpha * weight).coerceIn(0f, 1f)
    if (alpha <= 0.005f || glow.radius <= 0f) return
    translate(left = glow.centerX + offsetX, top = glow.centerY + offsetY) {
        drawCircle(
            brush = glow.brush,
            radius = glow.radius,
            center = Offset.Zero,
            alpha = alpha,
        )
    }
}

@ThemePreviews
@Composable
private fun OnboardingBackdropPreview() {
    OopsTheme {
        OnboardingBackdrop(pageOffsetProvider = { 0f })
    }
}

@ThemePreviews
@Composable
private fun OnboardingBackdropHighlightsPreview() {
    OopsTheme {
        OnboardingBackdrop(pageOffsetProvider = { 1f })
    }
}

@ThemePreviews
@Composable
private fun OnboardingBackdropBlockAdsPreview() {
    OopsTheme {
        OnboardingBackdrop(pageOffsetProvider = { 2f })
    }
}

@ThemePreviews
@Composable
private fun OnboardingBackdropSetDefaultPreview() {
    OopsTheme {
        OnboardingBackdrop(pageOffsetProvider = { 3f })
    }
}
