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

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import kotlin.math.cos
import kotlin.math.sin

// Single-pass surface-adaptive Candy Land Sky scattered mesh AGSL shader:
// Evaluates the exact 12 overlapping Gaussian-blurred ellipses from Figma `CandyLandSky_Scatter_Mesh`
// (`175:188` on a 390x844 reference canvas) over Light (#F5F8FD @ 96%) or Dark (#0B1020 @ 34%).
private const val FLOWING_GRADIENT_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float2 uFlow;
uniform float uEnergy;
uniform float uDark;
uniform float uPrivate;

float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Analytical Gaussian-blurred ellipse matching Figma LAYER_BLUR (sigma = blurRadius * 0.5)
// in isotropic 390x844 reference canvas coordinates.
float blurredEllipse(float2 pt, float2 c, float2 ab, float rotRad, float blurRadius) {
    float cs = cos(rotRad);
    float sn = sin(rotRad);
    float2 d = pt - c;
    float2 local = float2(d.x * cs + d.y * sn, -d.x * sn + d.y * cs);
    float k0 = length(local / ab);
    float signedDist;
    if (k0 < 0.0001) {
        signedDist = -min(ab.x, ab.y);
    } else {
        float k1 = length(local / (ab * ab));
        signedDist = (k0 * (k0 - 1.0)) / max(k1, 0.00001);
    }
    float sigma = blurRadius * 0.5;
    float z = clamp(signedDist / sigma, -18.0, 18.0);
    return 1.0 / (1.0 + exp(1.702 * z));
}

half4 blendOver(half4 dst, half3 srcRgb, float srcA) {
    float a = clamp(srcA, 0.0, 1.0);
    half3 rgb = dst.rgb * half(1.0 - a) + srcRgb * half(a);
    float outA = a + float(dst.a) * (1.0 - a);
    return half4(rgb, half(outA));
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float2 uv = fragCoord / res;
    float2 refPt = uv * float2(390.0, 844.0);
    float t = uTime * 0.34;

    // Subtle organic warp when stirred by touch, preserving exact Figma layout at rest.
    float2 flowRef = uFlow * float2(390.0, 844.0);
    float2 p = uv - 0.5 - uFlow * 0.28;
    float w1 = sin(p.x * 2.4 + p.y * 1.9 + t * 1.05);
    float w2 = cos(p.y * 2.2 - p.x * 2.1 - t * 0.80);
    float2 wPt = refPt + float2(w1, w2) * (uEnergy * 24.0);

    // Candy Land Sky Coolors palette
    half3 cSky   = half3(0.6353, 0.8235, 1.0000); // #A2D2FF
    half3 cIce   = half3(0.7412, 0.8784, 0.9961); // #BDE0FE
    half3 cLav   = half3(0.8039, 0.7059, 0.8588); // #CDB4DB
    half3 cBlush = half3(1.0000, 0.7843, 0.8667); // #FFC8DD
    half3 cRose  = half3(1.0000, 0.6863, 0.8000); // #FFAFCC

    half4 mesh = half4(0.0);

    // Layer 1: 7 broad atmospheric base pools (exact Figma centers, semi-axes, rotations, blurs)
    mesh = blendOver(mesh, cSky,   0.78 * blurredEllipse(wPt, float2( -1.351 + sin(t*0.61)*9.0, 161.367 + sin(t*0.52)*9.0) - flowRef*0.22, float2(260.0, 220.0),  0.38397, 150.0));
    mesh = blendOver(mesh, cRose,  0.72 * blurredEllipse(wPt, float2(441.045 + sin(t*0.54)*9.0, -19.811 + sin(t*0.48)*9.0) + flowRef*0.26, float2(250.0, 235.0), -0.48869, 155.0));
    mesh = blendOver(mesh, cLav,   0.74 * blurredEllipse(wPt, float2(105.710 + sin(t*0.46)*10.0, 442.192 + sin(t*0.57)*10.0) + flowRef*0.14, float2(270.0, 230.0),  0.31416, 160.0));
    mesh = blendOver(mesh, cIce,   0.78 * blurredEllipse(wPt, float2(121.349 + sin(t*0.50)*9.0, 485.324 + sin(t*0.63)*9.0) - flowRef*0.18, float2(240.0, 220.0), -0.27925, 150.0));
    mesh = blendOver(mesh, cBlush, 0.78 * blurredEllipse(wPt, float2(249.766 + sin(t*0.58)*9.0, 608.600 + sin(t*0.45)*9.0) + flowRef*0.22, float2(240.0, 220.0),  0.41888, 155.0));
    mesh = blendOver(mesh, cSky,   0.74 * blurredEllipse(wPt, float2(194.236 + sin(t*0.42)*9.0, 670.296 + sin(t*0.55)*9.0) - flowRef*0.16, float2(250.0, 220.0), -0.38397, 150.0));
    mesh = blendOver(mesh, cRose,  0.76 * blurredEllipse(wPt, float2(266.924 + sin(t*0.49)*9.0, 829.972 + sin(t*0.51)*9.0) + flowRef*0.20, float2(250.0, 230.0),  0.27925, 155.0));

    // Layer 2: 5 organic scattered painterly eddies
    mesh = blendOver(mesh, cIce,   0.56 * blurredEllipse(wPt, float2(259.563 + sin(t*0.66)*10.0, -42.752 + sin(t*0.59)*10.0) + flowRef*0.18, float2(170.0, 140.0), -0.61087, 115.0));
    mesh = blendOver(mesh, cBlush, 0.66 * blurredEllipse(wPt, float2(252.864 + sin(t*0.63)*9.0, 346.040 + sin(t*0.56)*9.0) + flowRef*0.28, float2(180.0, 160.0),  0.55851, 115.0));
    mesh = blendOver(mesh, cSky,   0.48 * blurredEllipse(wPt, float2(161.078 + sin(t*0.53)*10.0, 298.260 + sin(t*0.64)*10.0) - flowRef*0.24, float2(160.0, 135.0), -0.41888, 115.0));
    mesh = blendOver(mesh, cLav,   0.58 * blurredEllipse(wPt, float2(122.587 + sin(t*0.47)*10.0, 665.075 + sin(t*0.58)*10.0) + flowRef*0.16, float2(180.0, 145.0),  0.66323, 120.0));
    mesh = blendOver(mesh, cIce,   0.54 * blurredEllipse(wPt, float2(178.802 + sin(t*0.60)*9.0, 724.725 + sin(t*0.48)*9.0) - flowRef*0.14, float2(170.0, 140.0), -0.24435, 115.0));

    half3 lightBase = half3(0.9608, 0.9725, 0.9922); // #F5F8FD
    half3 darkBase  = half3(0.0431, 0.0627, 0.1255); // #0B1020
    half3 baseSurface = mix(lightBase, darkBase, half(uDark));
    float meshOpacity = mix(0.96, 0.34, uDark);

    half3 meshRgb = mesh.rgb / half(max(float(mesh.a), 0.001));
    half3 col = mix(baseSurface, meshRgb, half(float(mesh.a) * meshOpacity));

    // Optional private-mode deep violet tint.
    half3 privTint = half3(0.157, 0.051, 0.212);
    col = mix(col, privTint, half(uPrivate * 0.22));

    // Very subtle tactile film grain matching Option 5B (fine plum stipple on Light, soft film grain on Dark).
    float fine = hash12(floor(fragCoord));
    float soft = hash12(floor(fragCoord * 0.65) + 17.3);
    float stipple = (fine * 0.62 + soft * 0.38) - 0.5;
    half3 lightGrainColor = half3(0.196, 0.063, 0.180); // #32102E plum stipple
    half3 darkGrainColor  = half3(1.0, 1.0, 1.0);       // soft film grain
    half3 grainTint = mix(lightGrainColor, darkGrainColor, half(uDark));
    float grainStrength = mix(0.036, 0.026, uDark);
    float grainAmount = clamp(stipple * 2.0, -1.0, 1.0) * grainStrength;
    col = clamp(mix(col, grainTint, half(abs(grainAmount) * step(0.0, grainAmount))) + half3(min(grainAmount, 0.0) * 0.35), half3(0.0), half3(1.0));
    return half4(col, 1.0);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Api33FlowingGradient {
    @DoNotInline
    fun createShader(): RuntimeShader? = runCatching {
        RuntimeShader(FLOWING_GRADIENT_AGSL)
    }.getOrNull()

    @DoNotInline
    fun setSize(shader: RuntimeShader, width: Float, height: Float) {
        shader.setFloatUniform("uRes", width, height)
    }

    @DoNotInline
    fun updateTime(shader: RuntimeShader, timeSec: Float) {
        shader.setFloatUniform("uTime", timeSec)
    }

    @DoNotInline
    fun updateFlowAndMode(
        shader: RuntimeShader,
        flowX: Float,
        flowY: Float,
        energy: Float,
        darkFactor: Float,
        privateAlpha: Float,
    ) {
        shader.setFloatUniform("uFlow", flowX, flowY)
        shader.setFloatUniform("uEnergy", energy)
        shader.setFloatUniform("uDark", darkFactor)
        shader.setFloatUniform("uPrivate", privateAlpha)
    }
}

/**
 * Resolves whether the active Material theme is dark so atmospheric backdrops adapt smoothly
 * between Light (`#F5F8FD` + 96% mesh) and Dark (`#0B1020` + 34% mesh).
 */
@Composable
fun rememberIsDarkThemeSurface(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/**
 * Full-bleed surface-adaptive **Candy Land Sky** scattered-mesh backdrop.
 * Uses the exact same translucent 12-cloud mesh (`#A2D2FF`, `#BDE0FE`, `#CDB4DB`, `#FFC8DD`,
 * `#FFAFCC`) over Light (`#F5F8FD` @ 96% alpha) and Dark (`#0B1020` @ 34% alpha) base surfaces.
 */
@Composable
fun OopsAtmosphericBackdrop(
    modifier: Modifier = Modifier,
    isPrivateTintActive: Boolean = false,
    flowController: AtmosphereFlowController? = LocalAtmosphereFlowController.current,
    isActive: Boolean = true,
    reducedMotion: Boolean = false,
    isDarkSurface: Boolean = rememberIsDarkThemeSurface(),
) {
    val isInspectionMode = LocalInspectionMode.current
    val effectiveDarkSurface = isDarkSurface
    val applyPrivateDarkTint = isDarkSurface && isPrivateTintActive
    val shouldAnimate = isActive &&
        (flowController?.isActive ?: true) &&
        !reducedMotion &&
        (flowController?.isReducedMotion != true) &&
        !isInspectionMode
    val timeState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(shouldAnimate, flowController) {
        if (!shouldAnimate) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                if (lastNs != 0L) {
                    val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    timeState.floatValue = (timeState.floatValue + dt) % 628.3185f
                    flowController?.step(dt)
                }
                lastNs = frameNs
            }
        }
    }

    val runtimeShader = remember(isInspectionMode) {
        if (!isInspectionMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33FlowingGradient.createShader()
        } else {
            null
        }
    }
    val shaderBrush = remember(runtimeShader) {
        runtimeShader?.let { ShaderBrush(it) }
    }

    val darkFactor = if (effectiveDarkSurface) 1f else 0f
    val privateAlpha = if (applyPrivateDarkTint) 1f else 0f

    if (runtimeShader != null && shaderBrush != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val lastUniforms = remember(runtimeShader) {
            object {
                var initialized: Boolean = false
                var flowX: Float = Float.NaN
                var flowY: Float = Float.NaN
                var energy: Float = Float.NaN
                var darkFactor: Float = Float.NaN
                var privateAlpha: Float = Float.NaN
            }
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .drawWithCache {
                    Api33FlowingGradient.setSize(runtimeShader, size.width, size.height)
                    onDrawBehind {
                        Api33FlowingGradient.updateTime(runtimeShader, timeState.floatValue)
                        val fx = flowController?.flowOffsetX ?: 0f
                        val fy = flowController?.flowOffsetY ?: 0f
                        val energy = flowController?.flowEnergy ?: 0f
                        if (!lastUniforms.initialized ||
                            lastUniforms.flowX != fx ||
                            lastUniforms.flowY != fy ||
                            lastUniforms.energy != energy ||
                            lastUniforms.darkFactor != darkFactor ||
                            lastUniforms.privateAlpha != privateAlpha
                        ) {
                            lastUniforms.initialized = true
                            lastUniforms.flowX = fx
                            lastUniforms.flowY = fy
                            lastUniforms.energy = energy
                            lastUniforms.darkFactor = darkFactor
                            lastUniforms.privateAlpha = privateAlpha
                            Api33FlowingGradient.updateFlowAndMode(
                                shader = runtimeShader,
                                flowX = fx,
                                flowY = fy,
                                energy = energy,
                                darkFactor = darkFactor,
                                privateAlpha = privateAlpha,
                            )
                        }
                        drawRect(brush = shaderBrush)
                    }
                },
        )
    } else {
        FallbackFlowingGradientBackdrop(
            isDarkSurface = effectiveDarkSurface,
            isPrivateTintActive = applyPrivateDarkTint,
            timeProvider = { timeState.floatValue },
            flowController = flowController,
            modifier = modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FallbackFlowingGradientBackdrop(
    isDarkSurface: Boolean,
    isPrivateTintActive: Boolean,
    timeProvider: () -> Float,
    flowController: AtmosphereFlowController?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.drawWithCache {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) {
                onDrawBehind {}
            } else {
                val baseSurface = if (isDarkSurface) {
                    OopsAtmosphericPalette.DarkSurfaceBase
                } else {
                    OopsAtmosphericPalette.LightSurfaceBase
                }
                val meshAlpha = if (isDarkSurface) {
                    OopsAtmosphericPalette.DARK_MESH_ALPHA
                } else {
                    OopsAtmosphericPalette.LIGHT_MESH_ALPHA
                }
                val privateTintColor = OopsAtmosphericPalette.PrivateModeTint.copy(
                    alpha = OopsAtmosphericPalette.PRIVATE_TINT_ALPHA,
                )
                val layerBounds = Rect(0f, 0f, width, height)
                val meshLayerPaint = Paint().apply {
                    alpha = meshAlpha
                }
                val scaleXToCanvas = width / OopsAtmosphericPalette.REF_WIDTH
                val scaleYToCanvas = height / OopsAtmosphericPalette.REF_HEIGHT
                val cloudEntries = OopsAtmosphericPalette.ScatterClouds.map { spec ->
                    val peak = spec.alpha.coerceIn(0f, 1f)
                    val brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to spec.color.copy(alpha = peak),
                            0.35f to spec.color.copy(alpha = peak * 0.93f),
                            0.63f to spec.color.copy(alpha = peak * 0.50f),
                            0.82f to spec.color.copy(alpha = peak * 0.16f),
                            1.00f to Color.Transparent,
                        ),
                        center = Offset.Zero,
                        radius = 1f,
                    )
                    spec to brush
                }

                onDrawBehind {
                    val t = timeProvider() * 0.34f
                    val fxRef = (flowController?.flowOffsetX ?: 0f) * OopsAtmosphericPalette.REF_WIDTH
                    val fyRef = (flowController?.flowOffsetY ?: 0f) * OopsAtmosphericPalette.REF_HEIGHT

                    drawRect(color = baseSurface)

                    drawIntoCanvas { canvas ->
                        canvas.saveLayer(layerBounds, meshLayerPaint)
                        withTransform({
                            scale(scaleX = scaleXToCanvas, scaleY = scaleYToCanvas, pivot = Offset.Zero)
                        }) {
                            for (i in cloudEntries.indices) {
                                val (spec, brush) = cloudEntries[i]
                                val driftX = sin(t * (0.48f + i * 0.03f)) * 9f
                                val driftY = sin(t * (0.42f + i * 0.03f)) * 9f
                                val cx = spec.cxRef + driftX + fxRef * spec.flowParallax
                                val cy = spec.cyRef + driftY + fyRef * spec.flowParallax
                                val rx = spec.rxRef + spec.blurRadiusRef
                                val ry = spec.ryRef + spec.blurRadiusRef
                                withTransform({
                                    translate(left = cx, top = cy)
                                    rotate(degrees = spec.rotDeg, pivot = Offset.Zero)
                                    scale(scaleX = rx, scaleY = ry, pivot = Offset.Zero)
                                }) {
                                    drawCircle(
                                        brush = brush,
                                        radius = 1f,
                                        center = Offset.Zero,
                                    )
                                }
                            }
                        }
                        canvas.restore()
                    }

                    if (isPrivateTintActive) {
                        drawRect(color = privateTintColor)
                    }
                }
            }
        },
    )
}

@ThemePreviews
@Composable
private fun OopsAtmosphericBackdropPreview() {
    OopsTheme {
        Box(modifier = Modifier.size(width = 200.dp, height = 380.dp)) {
            OopsAtmosphericBackdrop(isActive = false)
        }
    }
}

@ThemePreviews
@Composable
private fun OopsAtmosphericBackdropPrivatePreview() {
    OopsTheme {
        Box(modifier = Modifier.size(width = 200.dp, height = 380.dp)) {
            OopsAtmosphericBackdrop(isPrivateTintActive = true, isActive = false)
        }
    }
}
