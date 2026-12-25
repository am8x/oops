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
package com.common.oops.feature.browser.impl.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.common.oops.core.browser.BrowserSurfaceHost
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.ui.BrowserSurface
import com.common.oops.core.ui.BrowserSurfaceCallbacks
import com.common.oops.core.ui.BrowserSurfaceStateHolder
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DynamicClipBrowserSurface(
    tabsStateFlow: StateFlow<BrowserTabsSnapshot>,
    progressStateFlow: StateFlow<ActiveTabProgressState>,
    surfaceHost: BrowserSurfaceHost,
    surfaceStateHolder: BrowserSurfaceStateHolder,
    isContentVisible: Boolean,
    coverColor: Color,
    useDynamicToolbarClipping: Boolean,
    baseBottomBarPx: Int,
    bottomBarScrollBehavior: BottomAppBarScrollBehavior?,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(
        useDynamicToolbarClipping,
        bottomBarScrollBehavior,
        baseBottomBarPx,
        surfaceStateHolder,
    ) {
        if (!useDynamicToolbarClipping) {
            surfaceStateHolder.setVerticalClippingPx(0)
            return@LaunchedEffect
        }
        snapshotFlow {
            val offsetPx = (bottomBarScrollBehavior?.state?.heightOffset ?: 0f)
                .roundToInt()
                .coerceIn(-baseBottomBarPx, 0)
            if (abs(baseBottomBarPx + offsetPx) in 0..2) {
                -baseBottomBarPx
            } else {
                offsetPx
            }
        }.collect { clippingPx ->
            surfaceStateHolder.setVerticalClippingPx(clippingPx)
        }
    }

    ControllerBrowserSurface(
        tabsStateFlow = tabsStateFlow,
        progressStateFlow = progressStateFlow,
        surfaceHost = surfaceHost,
        surfaceStateHolder = surfaceStateHolder,
        modifier = modifier,
        isContentVisible = isContentVisible,
        coverColor = coverColor,
        dynamicToolbarMaxHeightPx = if (useDynamicToolbarClipping) baseBottomBarPx else 0,
    )
}

@Composable
internal fun ControllerBrowserSurface(
    tabsStateFlow: StateFlow<BrowserTabsSnapshot>,
    progressStateFlow: StateFlow<ActiveTabProgressState>,
    surfaceHost: BrowserSurfaceHost,
    modifier: Modifier = Modifier,
    surfaceStateHolder: BrowserSurfaceStateHolder = remember { BrowserSurfaceStateHolder() },
    isContentVisible: Boolean = true,
    coverColor: Color = Color.Black,
    dynamicToolbarMaxHeightPx: Int = 0,
) {
    val selectedTabId by tabsStateFlow.collectSliceWithLifecycle { it.selectedTabId }
    val hasPaintedFirstFrame by progressStateFlow.collectSliceWithLifecycle { it.hasPaintedFirstFrame }
    val callbacks = remember(surfaceHost) {
        BrowserSurfaceCallbacks(
            createSurfaceView = surfaceHost::createView,
            applyFirstPaintCover = surfaceHost::applyFirstPaintCover,
            attachView = surfaceHost::attachView,
            releaseView = surfaceHost::releaseView,
            onUpdateCornerRadiusPx = surfaceHost::setCornerRadiusPx,
            onUpdateDynamicToolbarMaxHeight = surfaceHost::setDynamicToolbarMaxHeightPx,
            onUpdateVerticalClipping = surfaceHost::setVerticalClippingPx,
            onUpdateScrollOnlyMode = surfaceHost::setScrollOnlyMode,
        )
    }

    BrowserSurface(
        selectedTabId = selectedTabId,
        hasPaintedFirstFrame = hasPaintedFirstFrame,
        callbacks = callbacks,
        modifier = modifier,
        stateHolder = surfaceStateHolder,
        isContentVisible = isContentVisible,
        coverColor = coverColor,
        dynamicToolbarMaxHeightPx = dynamicToolbarMaxHeightPx,
    )
}

@Composable
internal fun ViewportBrowserLoadingBar(
    progressStateFlow: StateFlow<ActiveTabProgressState>,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    BrowserLoadingBar(
        progressStateFlow = progressStateFlow,
        isPrivate = isPrivate,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ActiveTabColdStartCover(
    visible: Boolean,
    transitionBitmap: ImageBitmap?,
    isPrivate: Boolean,
    fallbackSurfaceColor: Color,
    modifier: Modifier = Modifier,
    tabId: String? = null,
    fadeOutAnimationSpec: FiniteAnimationSpec<Float>? = OopsMotion.expressive.defaultEffectsSpec(),
) {
    // Retain the last captured bitmap across the fade-out exit so clearing the live transition
    // bitmap request does not flash a solid fallback color mid-dissolve.
    var retainedBitmap by remember(tabId) { mutableStateOf(transitionBitmap) }
    SideEffect {
        if (transitionBitmap != null && retainedBitmap !== transitionBitmap) {
            retainedBitmap = transitionBitmap
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = if (fadeOutAnimationSpec != null) {
            fadeOut(animationSpec = fadeOutAnimationSpec)
        } else {
            ExitTransition.None
        },
        modifier = modifier,
    ) {
        LaunchedEffect(transition.currentState, transition.targetState, visible, transitionBitmap) {
            if (!visible &&
                transitionBitmap == null &&
                transition.currentState == EnterExitState.PostExit &&
                transition.targetState == EnterExitState.PostExit
            ) {
                retainedBitmap = null
            }
        }
        val effectiveBitmap = transitionBitmap ?: retainedBitmap
        if (effectiveBitmap != null) {
            Image(
                bitmap = effectiveBitmap,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(fallbackSurfaceColor),
            )
        }
    }
}

@ThemePreviews
@Composable
private fun ActiveTabColdStartCoverSurfacePreview() {
    OopsTheme {
        ActiveTabColdStartCover(
            visible = true,
            transitionBitmap = null,
            isPrivate = false,
            fallbackSurfaceColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@ThemePreviews
@Composable
private fun ActiveTabColdStartCoverPrivatePreview() {
    OopsTheme {
        ActiveTabColdStartCover(
            visible = true,
            transitionBitmap = null,
            isPrivate = true,
            fallbackSurfaceColor = Color.Black,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
