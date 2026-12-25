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
package com.common.oops.core.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import kotlinx.coroutines.flow.StateFlow

private val LoadingBarHeight = 3.dp
private const val MIN_VISIBLE_FRACTION = 0.05f
private const val COMPLETION_DURATION_MS = 180

private val CompletionEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

@Immutable
private data class LoadingBarSlice(
    val isLoading: Boolean,
    val progress: Int,
)

/**
 * Leaf composable observing only [ActiveTabProgressState.isLoading] and
 * [ActiveTabProgressState.progress] so parent chrome never recomposes on progress ticks.
 */
@Composable
fun BrowserLoadingBar(
    progressStateFlow: StateFlow<ActiveTabProgressState>?,
    isPrivate: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (progressStateFlow == null) return
    val slice by progressStateFlow.collectSliceWithLifecycle { state ->
        val feedback = state.feedback
        val hasFeedbackLifecycle = feedback.phase != com.common.oops.core.model.browser.NavigationPhase.Idle
        val visible = if (hasFeedbackLifecycle) {
            feedback.showLoadingIndicator && !feedback.suppressIndicatorForSubFrame
        } else {
            state.isLoading
        }
        LoadingBarSlice(
            isLoading = enabled && visible,
            progress = if (hasFeedbackLifecycle) feedback.progress else state.progress,
        )
    }
    BrowserLoadingBar(
        isLoading = slice.isLoading,
        progress = slice.progress,
        isPrivate = isPrivate,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BrowserLoadingBar(
    isLoading: Boolean,
    progress: Int,
    isPrivate: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val effectsSpec = OopsMotion.standard.fastEffectsSpec<Float>()
    val animationsEnabled = rememberAreAnimationsEnabled()
    val clampedProgress = progress.coerceIn(0, 100)
    val progressFraction = remember { Animatable(0f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(isLoading, clampedProgress, animationsEnabled) {
        if (isLoading && clampedProgress < 100) {
            if (!visible) {
                progressFraction.snapTo(0f)
                visible = true
            }
            val targetFraction = if (clampedProgress > 0) {
                clampedProgress / 100f
            } else {
                MIN_VISIBLE_FRACTION
            }
            if (animationsEnabled) {
                progressFraction.animateTo(
                    targetValue = targetFraction,
                    animationSpec = ProgressIndicatorDefaults.ProgressAnimationSpec,
                )
            } else {
                progressFraction.snapTo(targetFraction)
            }
        } else if (visible) {
            // Complete the bar to 100% before dismissing it, whether the page finished loading
            // or Gecko already reported 100% progress so the indicator never hangs indefinitely.
            if (animationsEnabled) {
                progressFraction.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = COMPLETION_DURATION_MS,
                        easing = CompletionEasing,
                    ),
                )
            } else {
                progressFraction.snapTo(1f)
            }
            visible = false
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = effectsSpec),
        exit = fadeOut(animationSpec = effectsSpec),
        modifier = modifier,
    ) {
        val colorScheme = MaterialTheme.colorScheme
        val gradientColors = remember(isPrivate, colorScheme) {
            if (isPrivate) {
                listOf(
                    colorScheme.tertiary.copy(alpha = 0.85f),
                    colorScheme.tertiary,
                    colorScheme.secondary,
                )
            } else {
                listOf(
                    colorScheme.primary.copy(alpha = 0.85f),
                    colorScheme.primary,
                    colorScheme.tertiary,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(LoadingBarHeight)
                .clipToBounds()
                .drawBehind {
                    val brush = Brush.horizontalGradient(colors = gradientColors)
                    val strokePx = size.height
                    val halfStroke = strokePx * 0.5f
                    val cy = size.height * 0.5f
                    val fraction = progressFraction.value.coerceIn(0f, 1f)
                    if (size.width <= 0f || strokePx <= 0f || fraction <= 0f) return@drawBehind
                    val startX = halfStroke
                    val endX = (size.width * fraction - halfStroke).coerceAtLeast(startX)
                    if (endX > startX) {
                        drawLine(
                            brush = brush,
                            start = Offset(startX, cy),
                            end = Offset(endX, cy),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round,
                        )
                    }
                },
        )
    }
}

@ThemePreviews
@Composable
private fun BrowserLoadingBarPreview() {
    OopsTheme {
        BrowserLoadingBar(
            isLoading = true,
            progress = 55,
            isPrivate = false,
        )
    }
}
