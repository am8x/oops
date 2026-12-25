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
package com.common.oops.feature.browser.impl.components.chrome

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.core.ui.rememberTabThumbnail

internal val TabSwipeCardCornerRadius = 20.dp
private val TabSwipeCardShadowBlur = 18.dp
private val TabSwipeCardShadowOffsetY = 6.dp
private val TabSwipeCardOutlineWidth = 1.dp

/**
 * Renders the destination tab's page preview as a rounded card sliding in over the current page
 * while the user drags sideways on the bottom bar. The card is clipped inside the safe viewport
 * below the status bar and above the bottom chrome (never including the status bar) with rounded
 * top and bottom corners, follows the finger 1:1, and expands edge-to-edge as it settles into the
 * live page during commit. Swipe left brings the next tab in from the right; swipe right brings
 * the previous tab in from the left. Only the preview card layer redraws during the gesture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserTabSwipePreviewLayer(
    controller: TabSwipeController,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val bottomChromeHeightPx = WindowInsets.navigationBars.getBottom(density) +
        with(density) { BottomAppBarDefaults.FlexibleBottomAppBarHeight.roundToPx() }
    val cornerRadiusPx = with(density) { TabSwipeCardCornerRadius.toPx() }
    val windowHeightPx = LocalWindowInfo.current.containerSize.height.toFloat()
    val safeCenterY = (
        statusBarTopPx.toFloat() +
            (windowHeightPx - bottomChromeHeightPx).coerceAtLeast(statusBarTopPx.toFloat())
        ) / 2f
    val transformOriginY = if (windowHeightPx > 0f) {
        (safeCenterY / windowHeightPx).coerceIn(0f, 1f)
    } else {
        0.5f
    }
    val target = controller.targetTab
    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { layoutSize ->
                controller.updateViewportSize(
                    widthPx = layoutSize.width,
                    heightPx = layoutSize.height,
                )
            },
    ) {
        if (controller.isActive && target != null) {
            key(target.id) {
                TabSwipePreviewCard(
                    tab = target,
                    translationXProvider = controller::currentTranslationX,
                    scaleProvider = controller::currentScale,
                    cornerRadiusFactorProvider = controller::currentCornerRadiusFactor,
                    transformOriginY = transformOriginY,
                    topInsetPx = statusBarTopPx.toFloat(),
                    bottomInsetPx = bottomChromeHeightPx.toFloat(),
                    cornerRadiusPx = cornerRadiusPx,
                )
            }
        }
    }
}

@Composable
private fun TabSwipePreviewCard(
    tab: TabSummary,
    translationXProvider: () -> Float,
    scaleProvider: () -> Float,
    cornerRadiusFactorProvider: () -> Float,
    transformOriginY: Float,
    topInsetPx: Float,
    bottomInsetPx: Float,
    cornerRadiusPx: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val thumbnailCache = LocalTabThumbnailCache.current
    val thumbnailFlow = remember(tab.id, thumbnailCache) {
        thumbnailCache.observeThumbnail(tab.id)
    }
    val thumbnail = rememberTabThumbnail(
        tabId = tab.id,
        thumbnailPath = tab.thumbnailPath,
        thumbnailFlow = thumbnailFlow,
        onWarmFromDisk = thumbnailCache::prewarmFromDisk,
    )
    val coverColor = MaterialTheme.colorScheme.surface
    val outlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val topInsetDp = with(density) { topInsetPx.toDp() }
    val cardClipPath = remember { Path() }
    val shadowPaint = remember {
        Paint().apply {
            isAntiAlias = true
            maskFilter = BlurMaskFilter(
                with(density) { TabSwipeCardShadowBlur.toPx() },
                BlurMaskFilter.Blur.NORMAL,
            )
        }
    }
    val shadowOffsetPx = with(density) { TabSwipeCardShadowOffsetY.toPx() }
    val outlineWidthPx = with(density) { TabSwipeCardOutlineWidth.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = scaleProvider()
                translationX = translationXProvider()
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, transformOriginY)
            }
            .drawWithContent {
                val radiusFactor = cornerRadiusFactorProvider().coerceIn(0f, 1f)
                val top = topInsetPx
                val cardBottom = (size.height - bottomInsetPx).coerceAtLeast(top)
                val radius = cornerRadiusPx * radiusFactor
                val cardWidth = size.width
                val shadowAlpha = radiusFactor * 0.24f
                if (shadowAlpha > 0.005f && cardWidth > 0f && cardBottom > top) {
                    drawIntoCanvas { canvas ->
                        shadowPaint.color = Color.Black.copy(alpha = shadowAlpha).toArgb()
                        canvas.nativeCanvas.drawRoundRect(
                            shadowOffsetPx,
                            top + shadowOffsetPx,
                            cardWidth - shadowOffsetPx,
                            cardBottom + shadowOffsetPx,
                            radius,
                            radius,
                            shadowPaint,
                        )
                    }
                }
                cardClipPath.reset()
                cardClipPath.addRoundRect(
                    RoundRect(
                        rect = Rect(left = 0f, top = top, right = cardWidth, bottom = cardBottom),
                        cornerRadius = CornerRadius(radius, radius),
                    ),
                )
                clipPath(cardClipPath) {
                    this@drawWithContent.drawContent()
                }
                if (radius > 0.5f && cardBottom > top) {
                    drawRoundRect(
                        color = outlineColor,
                        topLeft = Offset(0f, top),
                        size = Size(cardWidth, cardBottom - top),
                        cornerRadius = CornerRadius(radius, radius),
                        style = Stroke(width = outlineWidthPx),
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(coverColor),
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topInsetDp),
                )
            }
        }
    }
}

private val PreviewSwipeTab = TabSummary(
    id = "swipe-preview-tab",
    url = "https://example.org",
    title = "Example",
    createdAtEpochMs = 1_700_000_000_000L,
    lastAccessedAtEpochMs = 1_700_000_000_000L,
)

@ThemePreviews
@Composable
private fun TabSwipePreviewCardNextPreview() {
    OopsTheme {
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            TabSwipePreviewCard(
                tab = PreviewSwipeTab,
                translationXProvider = { 140f },
                scaleProvider = { 0.95f },
                cornerRadiusFactorProvider = { 1f },
                transformOriginY = 0.45f,
                topInsetPx = with(density) { 32.dp.toPx() },
                bottomInsetPx = with(density) { 80.dp.toPx() },
                cornerRadiusPx = with(density) { TabSwipeCardCornerRadius.toPx() },
            )
        }
    }
}

@ThemePreviews
@Composable
private fun TabSwipePreviewCardPreviousPreview() {
    OopsTheme {
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            TabSwipePreviewCard(
                tab = PreviewSwipeTab,
                translationXProvider = { -140f },
                scaleProvider = { 0.97f },
                cornerRadiusFactorProvider = { 1f },
                transformOriginY = 0.45f,
                topInsetPx = with(density) { 32.dp.toPx() },
                bottomInsetPx = with(density) { 80.dp.toPx() },
                cornerRadiusPx = with(density) { TabSwipeCardCornerRadius.toPx() },
            )
        }
    }
}
