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
package com.common.oops.core.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.viewinterop.AndroidView
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

/**
 * Renders the engine surface [View] inside Jetpack Compose without coupling `:core:ui` or Compose
 * types into `:core:browser`. Callers supply [BrowserSurfaceCallbacks] and an optional
 * [BrowserSurfaceStateHolder] for imperative scroll-clipping and corner-radius updates.
 */
@Composable
fun BrowserSurface(
    selectedTabId: String?,
    hasPaintedFirstFrame: Boolean,
    callbacks: BrowserSurfaceCallbacks,
    modifier: Modifier = Modifier,
    stateHolder: BrowserSurfaceStateHolder = remember { BrowserSurfaceStateHolder() },
    isContentVisible: Boolean = true,
    coverColor: Color = Color.Black,
    dynamicToolbarMaxHeightPx: Int = 0,
    scrollOnlyMode: Boolean = false,
) {
    val nestedScrollInteropConnection = rememberNestedScrollInteropConnection()
    AndroidView(
        modifier = modifier.nestedScroll(nestedScrollInteropConnection),
        factory = { context ->
            callbacks.createSurfaceView(context).apply {
                stateHolder.bindView(this, callbacks)
                visibility = if (isContentVisible) View.VISIBLE else View.INVISIBLE
                if (!hasPaintedFirstFrame) {
                    callbacks.applyFirstPaintCover(this, coverColor.toArgb())
                }
                stateHolder.lastAttachedTabId = selectedTabId
                stateHolder.lastContentVisible = isContentVisible
                stateHolder.lastDynamicToolbarMaxHeightPx = dynamicToolbarMaxHeightPx
                stateHolder.lastScrollOnlyMode = scrollOnlyMode
                callbacks.onUpdateCornerRadiusPx(this, stateHolder.lastCornerRadiusPx)
                callbacks.onUpdateDynamicToolbarMaxHeight(this, dynamicToolbarMaxHeightPx)
                callbacks.onUpdateVerticalClipping(this, stateHolder.lastVerticalClippingPx)
                callbacks.onUpdateScrollOnlyMode(this, scrollOnlyMode)
                callbacks.attachView(this, selectedTabId)
            }
        },
        update = { view ->
            stateHolder.bindView(view, callbacks)
            if (stateHolder.lastContentVisible != isContentVisible) {
                view.visibility = if (isContentVisible) View.VISIBLE else View.INVISIBLE
                stateHolder.lastContentVisible = isContentVisible
            }
            if (stateHolder.lastDynamicToolbarMaxHeightPx != dynamicToolbarMaxHeightPx) {
                stateHolder.lastDynamicToolbarMaxHeightPx = dynamicToolbarMaxHeightPx
                callbacks.onUpdateDynamicToolbarMaxHeight(view, dynamicToolbarMaxHeightPx)
            }
            if (stateHolder.lastScrollOnlyMode != scrollOnlyMode) {
                stateHolder.lastScrollOnlyMode = scrollOnlyMode
                callbacks.onUpdateScrollOnlyMode(view, scrollOnlyMode)
            }
            if (selectedTabId != stateHolder.lastAttachedTabId) {
                stateHolder.lastAttachedTabId = selectedTabId
                callbacks.attachView(view, selectedTabId)
            }
        },
        onRelease = { view ->
            stateHolder.unbindView(view)
            callbacks.releaseView(view)
        },
    )
}

@ThemePreviews
@Composable
private fun BrowserSurfacePreview() {
    OopsTheme {
        BrowserSurface(
            selectedTabId = null,
            hasPaintedFirstFrame = false,
            callbacks = BrowserSurfaceCallbacks(
                createSurfaceView = { View(it) },
                applyFirstPaintCover = { _, _ -> },
                attachView = { _, _ -> },
                releaseView = {},
            ),
        )
    }
}
