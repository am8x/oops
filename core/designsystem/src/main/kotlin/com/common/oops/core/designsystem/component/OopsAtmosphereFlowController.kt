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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.common.oops.core.designsystem.theme.CandyLandSkyColors
import kotlin.math.exp

/**
 * Single shared translucent **Candy Land Sky** scattered-cloud recipe matching the Figma
 * `Empty Tab Sheet Backdrop` (`175:6` on a `390 x 844` reference canvas). The exact same
 * 12 overlapping Gaussian-blurred ellipses composite inside `CandyLandSky_Scatter_Mesh` and
 * blend over [CandyLandSkyColors.EmptyTabLightSurface] (`0.96f`) or
 * [CandyLandSkyColors.EmptyTabDarkSurface] (`0.34f`).
 */
internal data class CandyScatterCloud(
    val cxRef: Float,
    val cyRef: Float,
    val rxRef: Float,
    val ryRef: Float,
    val rotDeg: Float,
    val blurRadiusRef: Float,
    val color: Color,
    val alpha: Float,
    val flowParallax: Float,
)

internal object OopsAtmosphericPalette {
    const val REF_WIDTH = 390f
    const val REF_HEIGHT = 844f

    val LightSurfaceBase = CandyLandSkyColors.EmptyTabLightSurface
    val DarkSurfaceBase = CandyLandSkyColors.EmptyTabDarkSurface
    const val LIGHT_MESH_ALPHA = 0.96f
    const val DARK_MESH_ALPHA = 0.34f

    val PrivateModeTint = Color(0xFF280D36)
    const val PRIVATE_TINT_ALPHA = 0.22f

    // Exact Figma relativeTransform centers, semi-axes, screen-space rotation angles,
    // and LAYER_BLUR radii from `CandyLandSky_Scatter_Mesh` (`175:188`).
    val ScatterClouds: List<CandyScatterCloud> = listOf(
        // Layer 1: 7 broad atmospheric base pools
        CandyScatterCloud(-1.351f, 161.367f, 260f, 220f, 22f, 150f, CandyLandSkyColors.PastelSkyBlue, 0.78f, -0.22f),
        CandyScatterCloud(441.045f, -19.811f, 250f, 235f, -28f, 155f, CandyLandSkyColors.PastelRosePink, 0.72f, 0.26f),
        CandyScatterCloud(105.710f, 442.192f, 270f, 230f, 18f, 160f, CandyLandSkyColors.PastelLavender, 0.74f, 0.14f),
        CandyScatterCloud(121.349f, 485.324f, 240f, 220f, -16f, 150f, CandyLandSkyColors.PastelIceBlue, 0.78f, -0.18f),
        CandyScatterCloud(249.766f, 608.600f, 240f, 220f, 24f, 155f, CandyLandSkyColors.PastelBlushPink, 0.78f, 0.22f),
        CandyScatterCloud(194.236f, 670.296f, 250f, 220f, -22f, 150f, CandyLandSkyColors.PastelSkyBlue, 0.74f, -0.16f),
        CandyScatterCloud(266.924f, 829.972f, 250f, 230f, 16f, 155f, CandyLandSkyColors.PastelRosePink, 0.76f, 0.20f),
        // Layer 2: 5 organic scattered painterly eddies
        CandyScatterCloud(259.563f, -42.752f, 170f, 140f, -35f, 115f, CandyLandSkyColors.PastelIceBlue, 0.56f, 0.18f),
        CandyScatterCloud(252.864f, 346.040f, 180f, 160f, 32f, 115f, CandyLandSkyColors.PastelBlushPink, 0.66f, 0.28f),
        CandyScatterCloud(161.078f, 298.260f, 160f, 135f, -24f, 115f, CandyLandSkyColors.PastelSkyBlue, 0.48f, -0.24f),
        CandyScatterCloud(122.587f, 665.075f, 180f, 145f, 38f, 120f, CandyLandSkyColors.PastelLavender, 0.58f, 0.16f),
        CandyScatterCloud(178.802f, 724.725f, 170f, 140f, -14f, 115f, CandyLandSkyColors.PastelIceBlue, 0.54f, -0.14f),
    )
}

/**
 * Ultra-lightweight, zero-allocation controller steering the flowing gradient backdrop colors
 * from touch gestures, tab scrolling, or ambient motion — with zero GL threads or FBOs.
 */
@Stable
class AtmosphereFlowController {
    private var _isActive: Boolean by mutableStateOf(true)
    val isActive: Boolean
        get() = _isActive

    private var _isReducedMotion: Boolean by mutableStateOf(false)
    val isReducedMotion: Boolean
        get() = _isReducedMotion

    var flowOffsetX: Float = 0f
        private set
    var flowOffsetY: Float = 0f
        private set
    var flowEnergy: Float = 0f
        private set

    private var flowVelX: Float = 0f
    private var flowVelY: Float = 0f

    fun setActive(active: Boolean) {
        if (_isActive != active) {
            _isActive = active
            if (!active) {
                reset()
            }
        }
    }

    fun setReducedMotion(reducedMotion: Boolean) {
        if (_isReducedMotion != reducedMotion) {
            _isReducedMotion = reducedMotion
            if (reducedMotion) {
                reset()
            }
        }
    }

    /**
     * Nudges the liquid gradient current with a normalized screen drag delta. Zero allocations.
     */
    fun addImpulse(
        deltaX: Float,
        deltaY: Float,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        strength: Float = 1f,
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
        val nx = (deltaX / viewportWidthPx).coerceIn(-0.25f, 0.25f)
        val ny = (deltaY / viewportHeightPx).coerceIn(-0.25f, 0.25f)
        flowVelX = (flowVelX + nx * 2.6f * strength).coerceIn(-1.6f, 1.6f)
        flowVelY = (flowVelY + ny * 2.6f * strength).coerceIn(-1.6f, 1.6f)
        val mag = kotlin.math.hypot(nx, ny) * 4.5f * strength
        flowEnergy = (flowEnergy + mag).coerceIn(0f, 1f)
    }

    /**
     * Advances damped spring drift for the flowing color field. Zero allocations.
     */
    fun step(dtSec: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        if (flowVelX == 0f && flowVelY == 0f && flowOffsetX == 0f && flowOffsetY == 0f && flowEnergy == 0f) {
            return
        }
        val damping = exp((-2.4f * dt).toDouble()).toFloat()
        val spring = 3.2f
        val ax = -spring * flowOffsetX
        val ay = -spring * flowOffsetY
        flowVelX = (flowVelX + ax * dt) * damping
        flowVelY = (flowVelY + ay * dt) * damping
        flowOffsetX = (flowOffsetX + flowVelX * dt).coerceIn(-0.35f, 0.35f)
        flowOffsetY = (flowOffsetY + flowVelY * dt).coerceIn(-0.35f, 0.35f)
        flowEnergy *= exp((-1.6f * dt).toDouble()).toFloat()
        if (kotlin.math.abs(flowOffsetX) < 0.0005f && kotlin.math.abs(flowVelX) < 0.0005f) {
            flowOffsetX = 0f
            flowVelX = 0f
        }
        if (kotlin.math.abs(flowOffsetY) < 0.0005f && kotlin.math.abs(flowVelY) < 0.0005f) {
            flowOffsetY = 0f
            flowVelY = 0f
        }
        if (flowEnergy < 0.001f) {
            flowEnergy = 0f
        }
    }

    fun reset() {
        flowOffsetX = 0f
        flowOffsetY = 0f
        flowVelX = 0f
        flowVelY = 0f
        flowEnergy = 0f
    }
}

val LocalAtmosphereFlowController = staticCompositionLocalOf<AtmosphereFlowController?> { null }

@Composable
fun rememberAtmosphereFlowController(): AtmosphereFlowController = remember {
    AtmosphereFlowController()
}
