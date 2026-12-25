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

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.feature.browser.impl.R
import java.io.File

internal val MiniCardCutoutStrokeWidth = 2.dp
internal val MiniCardWidth = 24.dp
internal val MiniCardHeight = 26.dp

/**
 * Medium round tonal button rendering two unconditionally composed stacked miniature preview cards
 * (front + back fixed roles) inside its circular tonal container, with a crisp container-colored
 * cutout separator and high-contrast card outlines. Geometry never depends on tab count or display
 * state. During overview transitions, its stacked cards collapse into the center while revealing
 * the Settings icon at its core.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StackedTabPreviewsButton(
    tabPreviews: List<TabSummary>,
    totalCount: Int,
    isPrivate: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isSettingsMode: Boolean = false,
    showContainerBackground: Boolean = true,
    swipeController: TabSwipeController? = null,
    stackedPreviewSlots: StackedPreviewSlots? = null,
    cardsScaleProvider: () -> Float = { 1f },
    cardsAlphaProvider: () -> Float = { 1f },
    settingsAlphaProvider: () -> Float = { 0f },
) {
    val tabsDescription = stringResource(R.string.feature_browser_impl_tabs_button, totalCount)
    val settingsDescription = stringResource(R.string.feature_browser_impl_menu_settings)
    val description = if (isSettingsMode) settingsDescription else tabsDescription
    val cs = MaterialTheme.colorScheme
    val colorEffectsSpec = com.common.oops.core.ui.OopsMotion.expressive.fastEffectsSpec<Color>()
    val surfaceReferenceColor by animateColorAsState(
        targetValue = when {
            !showContainerBackground -> cs.surfaceContainer
            isPrivate -> cs.surfaceContainerHigh
            else -> cs.secondaryContainer
        },
        animationSpec = colorEffectsSpec,
        label = "StackedTabButtonContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !showContainerBackground -> cs.onSurface
            isPrivate -> cs.onSurface
            else -> cs.onSecondaryContainer
        },
        animationSpec = colorEffectsSpec,
        label = "StackedTabButtonContentColor",
    )

    val showSettingsIconButton by remember(isSettingsMode, cardsAlphaProvider) {
        derivedStateOf { isSettingsMode && cardsAlphaProvider() <= 0.01f }
    }

    val frontTabId = tabPreviews.lastOrNull()?.id
    val previousCardOnTop by remember(swipeController, frontTabId) {
        derivedStateOf {
            val controller = swipeController
            controller != null &&
                controller.isActive &&
                controller.targetTab != null &&
                controller.awaitingSelectionTabId != frontTabId &&
                controller.currentStackSwapProgress() >= 0.5f
        }
    }
    val swapProgressProvider: () -> Float = remember(swipeController, frontTabId) {
        {
            val controller = swipeController
            when {
                controller == null -> 0f
                !controller.isActive || controller.targetTab == null -> 0f
                controller.awaitingSelectionTabId == frontTabId -> 0f
                else -> controller.currentStackSwapProgress()
            }
        }
    }
    val activeSwipeTargetTab = if (swipeController != null && swipeController.isActive) {
        swipeController.targetTab
    } else {
        null
    }

    val thumbnailCache = LocalTabThumbnailCache.current
    val computedSlots = if (stackedPreviewSlots != null) {
        stackedPreviewSlots
    } else {
        buildStackedPreviewSlots(
            tabs = tabPreviews,
            selectedTabId = tabPreviews.lastOrNull()?.id,
            previewContinuity = thumbnailCache::continuityFor,
            isPrivateMode = isPrivate,
        )
    }
    val slots = if (activeSwipeTargetTab != null && activeSwipeTargetTab.id != computedSlots.front.tabId) {
        val continuity = thumbnailCache.continuityFor(activeSwipeTargetTab.id)
            ?.takeIf { it.isPrivate == activeSwipeTargetTab.isPrivate }
        val backDisplay = when {
            continuity?.hasEverRenderedRealPreview == true -> StackedPreviewDisplay.RealPreview(
                tabId = activeSwipeTargetTab.id,
                thumbnailKey = activeSwipeTargetTab.thumbnailPath
                    ?: continuity.latestPreviewToken.toString(),
            )

            !activeSwipeTargetTab.thumbnailPath.isNullOrBlank() -> StackedPreviewDisplay.RealPreview(
                tabId = activeSwipeTargetTab.id,
                thumbnailKey = activeSwipeTargetTab.thumbnailPath,
            )

            else -> StackedPreviewDisplay.LoadingPlaceholder(activeSwipeTargetTab.id)
        }
        computedSlots.copy(
            back = StackedPreviewSlot(
                role = StackedPreviewSlotRole.Back,
                tabId = activeSwipeTargetTab.id,
                display = backDisplay,
            ),
        )
    } else {
        computedSlots
    }
    val tabSummariesById = remember(tabPreviews, activeSwipeTargetTab) {
        buildMap {
            tabPreviews.forEach { put(it.id, it) }
            activeSwipeTargetTab?.let { put(it.id, it) }
        }
    }

    val stackedContent: @Composable () -> Unit = {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scale = cardsScaleProvider()
                        scaleX = scale
                        scaleY = scale
                        alpha = cardsAlphaProvider()
                        transformOrigin = TransformOrigin.Center
                        if (!showContainerBackground) {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Both fixed roles are always composed with stable role keys; no list-size or
                // single-card collapse branch exists.
                key("front", slots.front.tabId) {
                    val frontSlot = slots.front
                    SwipeMiniTabPreviewCard(
                        tab = frontSlot.tabId?.let(tabSummariesById::get),
                        display = frontSlot.display,
                        activeCard = true,
                        isFront = !previousCardOnTop,
                        progressProvider = swapProgressProvider,
                        isPrivate = isPrivate,
                        showContainerBackground = showContainerBackground,
                        containerColor = surfaceReferenceColor,
                        contentColor = contentColor,
                        modifier = Modifier
                            .testTag(STACKED_PREVIEW_FRONT_TEST_TAG)
                            .zIndex(if (previousCardOnTop) 0f else 1f),
                    )
                }
                key("back", slots.back.tabId) {
                    val backSlot = slots.back
                    SwipeMiniTabPreviewCard(
                        tab = backSlot.tabId?.let(tabSummariesById::get),
                        display = backSlot.display,
                        activeCard = false,
                        isFront = previousCardOnTop,
                        progressProvider = swapProgressProvider,
                        isPrivate = isPrivate,
                        showContainerBackground = showContainerBackground,
                        containerColor = surfaceReferenceColor,
                        contentColor = contentColor,
                        modifier = Modifier
                            .testTag(STACKED_PREVIEW_BACK_TEST_TAG)
                            .zIndex(if (previousCardOnTop) 1f else 0f),
                    )
                }
            }

            if (!showSettingsIconButton && showContainerBackground) {
                Icon(
                    painter = painterResource(OopsIcons.SettingsFilled),
                    contentDescription = null,
                    modifier = Modifier
                        .size(IconButtonDefaults.mediumIconSize)
                        .graphicsLayer {
                            val settingsAlpha = settingsAlphaProvider()
                            alpha = settingsAlpha
                            val scale = 0.65f + 0.35f * settingsAlpha
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin.Center
                        },
                )
            }
        }
    }

    if (showSettingsIconButton) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .size(
                    IconButtonDefaults.mediumContainerSize(
                        IconButtonDefaults.IconButtonWidthOption.Uniform,
                    ),
                )
                .semantics {
                    this.contentDescription = description
                },
            shape = IconButtonDefaults.mediumRoundShape,
            colors = IconButtonDefaults.iconButtonColors(contentColor = cs.onSurface),
        ) {
            Icon(
                painter = painterResource(OopsIcons.SettingsFilled),
                contentDescription = null,
                modifier = Modifier
                    .size(IconButtonDefaults.mediumIconSize)
                    .graphicsLayer {
                        val settingsAlpha = settingsAlphaProvider()
                        alpha = settingsAlpha
                        val scale = 0.65f + 0.35f * settingsAlpha
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin.Center
                    },
            )
        }
    } else if (showContainerBackground) {
        val interactionSource = remember { MutableInteractionSource() }
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = modifier
                .size(
                    IconButtonDefaults.mediumContainerSize(
                        widthOption = IconButtonDefaults.IconButtonWidthOption.Uniform,
                    ),
                )
                .translucentPressScale(
                    interactionSource = interactionSource,
                    enabled = enabled,
                )
                .clip(IconButtonDefaults.mediumRoundShape)
                .semantics {
                    this.role = Role.Button
                    this.contentDescription = description
                },
            shape = IconButtonDefaults.mediumRoundShape,
            color = surfaceReferenceColor,
            contentColor = contentColor,
            content = stackedContent,
        )
    } else {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .size(
                    IconButtonDefaults.mediumContainerSize(
                        IconButtonDefaults.IconButtonWidthOption.Uniform,
                    ),
                )
                .semantics {
                    this.contentDescription = description
                },
            shape = IconButtonDefaults.mediumRoundShape,
            content = stackedContent,
        )
    }
}

internal const val STACKED_PREVIEW_FRONT_TEST_TAG = "stacked_preview_front_slot"
internal const val STACKED_PREVIEW_BACK_TEST_TAG = "stacked_preview_back_slot"

@Composable
private fun SwipeMiniTabPreviewCard(
    tab: TabSummary?,
    display: StackedPreviewDisplay,
    activeCard: Boolean,
    isFront: Boolean,
    progressProvider: () -> Float,
    isPrivate: Boolean,
    showContainerBackground: Boolean,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    val swipeModifier = modifier.graphicsLayer {
        val progress = progressProvider()
        val scale: Float
        if (activeCard) {
            translationX = TabSwipeStackMotion.activeCardOffsetXDp(progress).dp.toPx()
            translationY = TabSwipeStackMotion.activeCardOffsetYDp(progress).dp.toPx()
            rotationZ = TabSwipeStackMotion.activeCardRotationZ(progress)
            scale = TabSwipeStackMotion.activeCardScale(progress)
        } else {
            translationX = TabSwipeStackMotion.previousCardOffsetXDp(progress).dp.toPx()
            translationY = TabSwipeStackMotion.previousCardOffsetYDp(progress).dp.toPx()
            rotationZ = TabSwipeStackMotion.previousCardRotationZ(progress)
            scale = TabSwipeStackMotion.previousCardScale(progress)
        }
        scaleX = scale
        scaleY = scale
    }
    MiniTabPreviewCard(
        tab = tab,
        display = display,
        isFront = isFront,
        isPrivate = isPrivate,
        showContainerBackground = showContainerBackground,
        containerColor = containerColor,
        contentColor = contentColor,
        cardWidth = MiniCardWidth,
        cardHeight = MiniCardHeight,
        modifier = swipeModifier,
    )
}

@Composable
private fun MiniTabPreviewCard(
    tab: TabSummary?,
    display: StackedPreviewDisplay,
    isFront: Boolean,
    isPrivate: Boolean,
    showContainerBackground: Boolean,
    containerColor: Color,
    contentColor: Color,
    cardWidth: Dp,
    cardHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val cardShape = MaterialTheme.shapes.extraSmall
    val isDarkContainer = containerColor.luminance() < 0.5f
    val cardFill = when {
        !showContainerBackground && isDarkContainer -> lerp(containerColor, contentColor, 0.20f)
        !showContainerBackground -> cs.surfaceContainerLowest
        isPrivate && isFront -> lerp(containerColor, cs.tertiary, 0.42f)
        isPrivate -> lerp(containerColor, cs.tertiary, 0.20f)
        isFront && isDarkContainer -> lerp(containerColor, contentColor, 0.46f)
        isFront -> cs.surfaceContainerLowest
        isDarkContainer -> lerp(containerColor, contentColor, 0.24f)
        else -> lerp(containerColor, contentColor, 0.22f)
    }
    val cardOutlineColor = when {
        !showContainerBackground -> Color.Transparent
        isPrivate -> cs.tertiary.copy(alpha = if (isFront) 0.68f else 0.42f)
        isFront -> contentColor.copy(alpha = if (isDarkContainer) 0.56f else 0.44f)
        else -> contentColor.copy(alpha = if (isDarkContainer) 0.34f else 0.32f)
    }

    val outerModifier = if (isFront) {
        modifier
            .size(
                width = cardWidth + MiniCardCutoutStrokeWidth * 2,
                height = cardHeight + MiniCardCutoutStrokeWidth * 2,
            )
            .drawBehind {
                val cornerPx = cardShape.topStart.toPx(size, this) + MiniCardCutoutStrokeWidth.toPx()
                if (showContainerBackground) {
                    drawRoundRect(
                        color = containerColor,
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                    )
                } else {
                    drawRoundRect(
                        color = Color.Black,
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        blendMode = BlendMode.Clear,
                    )
                }
            }
            .padding(MiniCardCutoutStrokeWidth)
    } else {
        modifier.size(width = cardWidth, height = cardHeight)
    }

    Box(modifier = outerModifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(cardShape)
                .background(cardFill)
                .then(
                    if (cardOutlineColor != Color.Transparent) {
                        Modifier.border(1.dp, cardOutlineColor, cardShape)
                    } else {
                        Modifier
                    },
                ),
        ) {
            if (tab != null && display !is StackedPreviewDisplay.EmptyNoPreview) {
                val thumbnailCache = LocalTabThumbnailCache.current
                val thumbnailFlow = remember(tab.id, thumbnailCache) {
                    thumbnailCache.observeThumbnail(tab.id)
                }
                val inMemoryBitmap by thumbnailFlow.collectAsState()
                val cachedBitmap = remember(inMemoryBitmap) { inMemoryBitmap?.asImageBitmap() }
                if (cachedBitmap != null) {
                    Image(
                        bitmap = cachedBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (display is StackedPreviewDisplay.RealPreview) {
                    val thumbPath = tab.thumbnailPath
                    if (!thumbPath.isNullOrBlank()) {
                        val context = LocalContext.current
                        val density = LocalDensity.current
                        val targetWidthPx = with(density) { cardWidth.roundToPx().coerceAtLeast(1) }
                        val targetHeightPx = with(density) { cardHeight.roundToPx().coerceAtLeast(1) }
                        val request = remember(thumbPath, targetWidthPx, targetHeightPx) {
                            ImageRequest.Builder(context)
                                .data(File(thumbPath))
                                .size(targetWidthPx, targetHeightPx)
                                .build()
                        }
                        AsyncImage(
                            model = request,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Suppress("unused")
private fun compareStackPreviewOrder(a: TabSummary, b: TabSummary): Int {
    val byCreated = a.createdAtEpochMs.compareTo(b.createdAtEpochMs)
    return if (byCreated != 0) byCreated else a.id.compareTo(b.id)
}
