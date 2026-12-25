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
package com.common.oops.feature.tabs.impl.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.component.rememberIsDarkThemeSurface
import com.common.oops.core.designsystem.theme.CandyLandSkyColors
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.OopsMotion
import com.common.oops.feature.tabs.impl.R
import kotlin.math.roundToInt

private val GatherHintCardGap = 20.dp
private val GatherHintMinBottomPadding = 12.dp

/**
 * Positions [TabsGatherClearAllHint] directly below the gathered anchor card's bottom edge,
 * clamped so it retains clearance above the persistent bottom chrome on compact screens.
 */
@Composable
internal fun TabsGatherClearAllHintOverlay(
    visible: Boolean,
    statusBarTopPx: Int,
    anchorCardHeightPxProvider: () -> Int,
    fallbackCardHeightPx: Int,
    modifier: Modifier = Modifier,
    useDarkBackdrop: Boolean = rememberIsDarkThemeSurface(),
) {
    val density = LocalDensity.current
    val hintCardGapPx = with(density) { GatherHintCardGap.roundToPx() }
    val minBottomPaddingPx = with(density) { GatherHintMinBottomPadding.roundToPx() }

    Layout(
        content = {
            TabsGatherClearAllHint(
                visible = visible,
                useDarkBackdrop = useDarkBackdrop,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        if (measurables.isEmpty()) {
            layout(constraints.maxWidth, constraints.maxHeight) {}
        } else {
            val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val placeable = measurables.first().measure(childConstraints)
            val measuredHeightPx = anchorCardHeightPxProvider()
            val resolvedCardHeightPx = if (measuredHeightPx > 0) {
                measuredHeightPx
            } else {
                fallbackCardHeightPx
            }
            val cardCenterYPx = statusBarTopPx + (constraints.maxHeight - statusBarTopPx) / 2
            val gatheredHalfCardPx =
                ((resolvedCardHeightPx / 2f) * TAB_GATHER_ANCHOR_SCALE).roundToInt()
            val desiredTopPx = cardCenterYPx + gatheredHalfCardPx + hintCardGapPx
            val maxTopPx = (constraints.maxHeight - placeable.height - minBottomPaddingPx)
                .coerceAtLeast(0)
            val x = ((constraints.maxWidth - placeable.width) / 2).coerceAtLeast(0)
            val y = desiredTopPx.coerceIn(0, maxTopPx)
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeRelative(x = x, y = y)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TabsGatherClearAllHint(
    visible: Boolean,
    modifier: Modifier = Modifier,
    useDarkBackdrop: Boolean = rememberIsDarkThemeSurface(),
) {
    val motionScheme = OopsMotion.expressive
    val hintColor = if (useDarkBackdrop) {
        Color.White.copy(alpha = 0.82f)
    } else {
        CandyLandSkyColors.InkOceanNavy.copy(alpha = 0.82f)
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(motionScheme.fastEffectsSpec()) +
            slideInVertically(motionScheme.fastSpatialSpec()) { it / 2 },
        exit = fadeOut(motionScheme.fastEffectsSpec()) +
            slideOutVertically(motionScheme.fastSpatialSpec()) { it / 2 },
        modifier = modifier,
    ) {
        Text(
            text = stringResource(R.string.feature_tabs_impl_swipe_up_clear_all),
            style = MaterialTheme.typography.titleSmall,
            color = hintColor,
            textAlign = TextAlign.Center,
        )
    }
}

@ThemePreviews
@Composable
private fun TabsGatherClearAllHintPreview() {
    OopsTheme {
        TabsGatherClearAllHint(visible = true)
    }
}
