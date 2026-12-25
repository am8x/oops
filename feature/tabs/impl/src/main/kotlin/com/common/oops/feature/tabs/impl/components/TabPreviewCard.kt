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

import android.content.Context
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.component.rememberIsDarkThemeSurface
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.LocalBrowserNavAnimatedVisibilityScope
import com.common.oops.core.ui.LocalSuppressBrowserSharedTransition
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.OverviewTabCardMetrics
import com.common.oops.core.ui.TabThumbnailCache
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.core.ui.rememberTabThumbnail
import com.common.oops.core.ui.sharedTabViewportBounds
import com.common.oops.feature.tabs.impl.R
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Minimal overview preview card for an open tab:
 * - Header: site favicon, single-line truncated title, and an accessible trailing close button
 *   with brisk ease-out slide-in on entry and fade-out when held in gather mode.
 * - Surface: display-proportional rounded preview card participating in `sharedBounds` viewport
 *   transitions. Private tabs render their live preview identical to normal tabs.
 * - Gestures: tap to select, upward swipe to close single tab, or press-and-hold to gather all
 *   cards with optional continuous upward swipe to clear all tabs.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TabPreviewCard(
    tab: TabSummary,
    isSelected: Boolean,
    metrics: OverviewTabCardMetrics,
    onClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isLoadingProvider: () -> Boolean = { false },
    activeLoadingTabIdFlow: StateFlow<String?>? = null,
    activeLoadingTabIdProvider: (() -> String?)? = null,
    useDarkBackdrop: Boolean = rememberIsDarkThemeSurface(),
    headerAlpha: () -> Float = { 1f },
    isPagerScrolling: () -> Boolean = { false },
    onInterruptGatherAnimation: () -> Unit = {},
    onGatherStart: () -> Unit = {},
    onGatherDrag: (Float) -> Unit = {},
    onGatherRelease: (shouldClearAll: Boolean) -> Unit = {},
    context: Context = LocalContext.current,
    density: Density = LocalDensity.current,
    haptic: HapticFeedback = LocalHapticFeedback.current,
    viewConfiguration: ViewConfiguration = LocalViewConfiguration.current,
    thumbnailCache: TabThumbnailCache = LocalTabThumbnailCache.current,
    suppressSharedTransition: Boolean = LocalSuppressBrowserSharedTransition.current,
    navVisibilityScope: AnimatedVisibilityScope? = LocalBrowserNavAnimatedVisibilityScope.current,
    animationsEnabled: Boolean = rememberAreAnimationsEnabled(),
    motionScheme: MotionScheme = OopsMotion.expressive,
) {
    val cs = MaterialTheme.colorScheme
    val activeNavVisibilityScope = navVisibilityScope.takeUnless { suppressSharedTransition }
    val singleDragOffsetY = remember(tab.id) { Animatable(0f) }
    var activeSwipeJob by remember(tab.id) { mutableStateOf<Job?>(null) }
    var rawSingleDragY by remember(tab.id) { mutableFloatStateOf(0f) }
    var cardBaseCenterY by remember { mutableFloatStateOf(0f) }
    var isActivelySingleDragging by remember(tab.id) { mutableStateOf(false) }
    var isSingleSwipeInProgress by remember(tab.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = remember(tab.url) { OopsUrlUtils.extractDisplayHost(tab.url) }
    val closeTabLabel = stringResource(R.string.feature_tabs_impl_close_tab)
    val a11yCustomActions = remember(closeTabLabel, onClose) {
        listOf(
            CustomAccessibilityAction(label = closeTabLabel) {
                onClose()
                true
            },
        )
    }

    val cardHeightPx = with(density) { metrics.cardHeight.toPx() }
    val thresholds = remember(cardHeightPx, density.density, viewConfiguration) {
        computeTabCardGestureThresholds(
            cardHeightPx = cardHeightPx,
            density = density.density,
            touchSlopPx = viewConfiguration.touchSlop,
            longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis,
        )
    }
    val flingTargetPx = with(density) { (metrics.viewportHeight * 1.15f).toPx() }
    val offscreenEdgeMarginPx = with(density) { 24.dp.toPx() }
    val dismissSpatialSpec = remember(animationsEnabled, motionScheme) {
        if (animationsEnabled) {
            spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 950f,
            )
        } else {
            motionScheme.fastSpatialSpec()
        }
    }
    val snapBackSpatialSpec = remember(motionScheme) { motionScheme.defaultSpatialSpec<Float>() }
    val cornerRadiusSpatialSpec = remember(motionScheme) { motionScheme.fastSpatialSpec<Dp>() }

    // Keep pointerInput on a stationary wrapper so vertical card translation never oscillates coordinates.
    Box(
        modifier = modifier
            .width(metrics.cardWidth)
            .tabCardPointerGestures(
                tabId = tab.id,
                viewportHeightKey = metrics.viewportHeight,
                thresholds = thresholds,
                haptic = haptic,
                isPagerScrolling = isPagerScrolling,
                onClick = onClick,
                onInterruptActiveAnimation = {
                    onInterruptGatherAnimation()
                    activeSwipeJob?.cancel()
                    activeSwipeJob = null
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        singleDragOffsetY.stop()
                    }
                    val liveY = if (isActivelySingleDragging) {
                        rawSingleDragY
                    } else {
                        singleDragOffsetY.value
                    }
                    if (liveY != 0f) {
                        rawSingleDragY = liveY
                        isActivelySingleDragging = true
                    } else {
                        isSingleSwipeInProgress = false
                    }
                    liveY
                },
                onCardBoundsResolved = { _, baseCenterY ->
                    cardBaseCenterY = baseCenterY
                },
                onSingleSwipeStart = {
                    isSingleSwipeInProgress = true
                    isActivelySingleDragging = true
                },
                onSingleSwipeDrag = { dragY ->
                    rawSingleDragY = dragY
                },
                onSingleSwipeRelease = { releaseOffsetY, velocityY, shouldDismiss ->
                    activeSwipeJob?.cancel()
                    isSingleSwipeInProgress = true
                    activeSwipeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        singleDragOffsetY.snapTo(releaseOffsetY)
                        isActivelySingleDragging = false
                        if (shouldDismiss) {
                            val offscreenClearancePx = if (cardBaseCenterY > 0f) {
                                cardBaseCenterY + cardHeightPx * 0.5f + offscreenEdgeMarginPx
                            } else {
                                flingTargetPx * 0.72f
                            }
                            var closeDispatched = false
                            singleDragOffsetY.animateTo(
                                targetValue = -(offscreenClearancePx * 1.25f),
                                initialVelocity = velocityY.coerceAtMost(-900f),
                                animationSpec = dismissSpatialSpec,
                            ) {
                                // Dispatch close immediately once the card clears the top edge so
                                // neighboring cards reflow without waiting on off-screen settle.
                                if (!closeDispatched && value <= -offscreenClearancePx) {
                                    closeDispatched = true
                                    onClose()
                                }
                            }
                            if (!closeDispatched) {
                                onClose()
                            }
                        } else {
                            singleDragOffsetY.animateTo(
                                targetValue = 0f,
                                initialVelocity = velocityY,
                                animationSpec = snapBackSpatialSpec,
                            )
                            isSingleSwipeInProgress = false
                        }
                    }
                },
                onGatherStart = onGatherStart,
                onGatherDrag = onGatherDrag,
                onGatherRelease = onGatherRelease,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = if (isActivelySingleDragging) {
                        rawSingleDragY
                    } else {
                        singleDragOffsetY.value
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TabPreviewCardHeader(
                tab = tab,
                host = host,
                navVisibilityScope = activeNavVisibilityScope,
                alphaProvider = headerAlpha,
                useDarkBackdrop = useDarkBackdrop,
                context = context,
                density = density,
                motionScheme = motionScheme,
            )
            Spacer(modifier = Modifier.height(12.dp))

            val animatedCornerRadiusState = if (activeNavVisibilityScope != null && isSelected) {
                activeNavVisibilityScope.transition.animateDp(
                    transitionSpec = { cornerRadiusSpatialSpec },
                    label = "tabCardCornerRadius",
                ) { transitionState ->
                    when (transitionState) {
                        EnterExitState.Visible -> metrics.cornerRadius
                        EnterExitState.PreEnter, EnterExitState.PostExit -> 0.dp
                    }
                }
            } else {
                null
            }
            val cornerRadiusProvider: () -> Dp = remember(animatedCornerRadiusState, metrics.cornerRadius) {
                { animatedCornerRadiusState?.value?.coerceAtLeast(0.dp) ?: metrics.cornerRadius }
            }
            val shape = remember(cornerRadiusProvider) {
                DynamicTabCardShape(cornerRadiusProvider)
            }
            var isCardVisibleInViewport by remember(tab.id) { mutableStateOf(isSelected) }
            val sharedBoundsModifier = if (
                isSelected &&
                !suppressSharedTransition &&
                !isSingleSwipeInProgress &&
                isCardVisibleInViewport
            ) {
                Modifier.sharedTabViewportBounds(
                    tabId = tab.id,
                    cornerRadiusProvider = cornerRadiusProvider,
                )
            } else {
                Modifier
            }

            Surface(
                modifier = Modifier
                    .width(metrics.cardWidth)
                    .height(metrics.cardHeight)
                    .onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
                        isCardVisibleInViewport = visible
                    }
                    .then(sharedBoundsModifier)
                    .semantics {
                        role = Role.Button
                        selected = isSelected
                        onClick {
                            onClick()
                            true
                        }
                        customActions = a11yCustomActions
                    },
                shape = shape,
                color = cs.surfaceContainerHigh,
                shadowElevation = 0.dp,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val thumbnailFlow = remember(tab.id, thumbnailCache) {
                        thumbnailCache.observeThumbnail(tab.id)
                    }
                    val cachedBitmap = rememberTabThumbnail(
                        tabId = tab.id,
                        thumbnailPath = tab.thumbnailPath,
                        thumbnailFlow = thumbnailFlow,
                        onWarmFromDisk = thumbnailCache::prewarmFromDisk,
                    )
                    if (cachedBitmap != null) {
                        Image(
                            bitmap = cachedBitmap,
                            contentDescription = tab.displayTitleOrNull(),
                            contentScale = ContentScale.FillWidth,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        val errorType = tab.errorType
                        if (errorType != null) {
                            TabErrorFallback(errorType = errorType)
                        }
                    }

                    TabCardLoadingIndicator(
                        tabId = tab.id,
                        isPrivate = tab.isPrivate,
                        isLoadingProvider = isLoadingProvider,
                        activeLoadingTabIdFlow = activeLoadingTabIdFlow,
                        activeLoadingTabIdProvider = activeLoadingTabIdProvider,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.TopCenter),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabCardLoadingIndicator(
    tabId: String,
    isPrivate: Boolean,
    isLoadingProvider: () -> Boolean,
    activeLoadingTabIdFlow: StateFlow<String?>?,
    activeLoadingTabIdProvider: (() -> String?)? = null,
    modifier: Modifier = Modifier,
) {
    val isLoading = when {
        activeLoadingTabIdProvider != null -> activeLoadingTabIdProvider() == tabId
        activeLoadingTabIdFlow != null -> activeLoadingTabIdFlow.collectSliceWithLifecycle(key = tabId) { it == tabId }.value
        else -> isLoadingProvider()
    }
    if (isLoading) {
        val cs = MaterialTheme.colorScheme
        LinearProgressIndicator(
            modifier = modifier,
            color = if (isPrivate) cs.tertiary else cs.primary,
            trackColor = Color.Transparent,
        )
    }
}

@Composable
private fun TabErrorFallback(errorType: BrowserErrorType) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TabErrorPlaceholder(
                size = 56.dp,
                color = cs.onSurfaceVariant.copy(alpha = 0.42f),
            )
            Text(
                text = stringResource(tabErrorTitleRes(errorType)),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private class DynamicTabCardShape(
    private val cornerRadiusProvider: () -> Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radiusPx = with(density) {
            cornerRadiusProvider().coerceAtLeast(0.dp).toPx()
        }
        return Outline.Rounded(
            RoundRect(
                rect = size.toRect(),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            ),
        )
    }
}
