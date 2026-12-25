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

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.common.oops.core.browser.BrowserSurfaceHost
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BrowserError
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.ui.BrowserSurfaceStateHolder
import com.common.oops.core.ui.LocalBrowserNavAnimatedVisibilityScope
import com.common.oops.core.ui.LocalBrowserSharedTransitionScope
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.core.ui.rememberTabThumbnail
import com.common.oops.core.ui.sharedTabViewportBounds
import com.common.oops.feature.browser.impl.BrowserUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
internal fun ActiveBrowserViewport(
    tabsStateFlow: StateFlow<BrowserTabsSnapshot>,
    progressFlow: StateFlow<ActiveTabProgressState>,
    surfaceHost: BrowserSurfaceHost,
    activeState: BrowserUiState.Active,
    bottomBarScrollBehavior: BottomAppBarScrollBehavior?,
    useExternalBottomChrome: Boolean,
    onOpenTabs: () -> Unit,
    onOpenNewTabSearch: () -> Unit,
    onOpenPageOptions: () -> Unit,
    onEditCurrentUrl: () -> Unit = {},
    onSwitchToAdjacentTab: (Boolean) -> Unit,
    onFindInPageQueryChanged: (String) -> Unit,
    onFindNextInPage: (Boolean) -> Unit,
    onClearFindInPage: () -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = activeState.session
    val hasPaintedFirstFrame by progressFlow.collectSliceWithLifecycle { it.hasPaintedFirstFrame }
    val allowColdStartCover by progressFlow.collectSliceWithLifecycle { state ->
        state.feedback.allowColdStartCover && !state.feedback.suppressIndicatorForSubFrame
    }
    val showInPlaceContinuityRequested by progressFlow.collectSliceWithLifecycle { state ->
        val feedback = state.feedback
        val isActive = feedback.phase == NavigationPhase.Activated ||
            feedback.phase == NavigationPhase.EngineLoading
        val hasPaintedNewDocument = feedback.phase == NavigationPhase.EngineLoading &&
            state.hasPaintedFirstFrame
        isActive &&
            !hasPaintedNewDocument &&
            feedback.progress < 100 &&
            !feedback.suppressIndicatorForSubFrame &&
            when (feedback.trigger) {
                NavigationTrigger.LinkTap,
                NavigationTrigger.AddressBarCommit,
                NavigationTrigger.Reload,
                NavigationTrigger.BackForward,
                NavigationTrigger.RetryLoad,
                -> true

                else -> false
            }
    }
    val animationsEnabled = rememberAreAnimationsEnabled()
    var continuityCoverTimedOut by remember(activeState.selectedTabId) { mutableStateOf(false) }
    LaunchedEffect(showInPlaceContinuityRequested, activeState.selectedTabId) {
        if (showInPlaceContinuityRequested) {
            delay(IN_PLACE_COVER_SAFETY_TIMEOUT_MS)
            continuityCoverTimedOut = true
        } else {
            continuityCoverTimedOut = false
        }
    }
    val showInPlaceContinuityCover =
        showInPlaceContinuityRequested && !continuityCoverTimedOut
    val expressiveMotionScheme = OopsMotion.expressive
    val density = LocalDensity.current
    val viewportCoverColor = MaterialTheme.colorScheme.surface
    val outerContainerColor = MaterialTheme.colorScheme.background
    val isFindInPageActive = !session.isFullscreen && session.findInPage.isActive

    val shouldResetBottomBarOffset = !activeState.scrollToHideToolbarEnabled ||
        isFindInPageActive ||
        session.isFullscreen ||
        !activeState.hasActivePage
    val lastResetState = remember {
        object {
            var active: Boolean = false
            var tabId: String? = null
            var findActive: Boolean = false
            var fullscreen: Boolean = false
        }
    }
    SideEffect {
        if (shouldResetBottomBarOffset) {
            if (!lastResetState.active ||
                lastResetState.tabId != activeState.selectedTabId ||
                lastResetState.findActive != isFindInPageActive ||
                lastResetState.fullscreen != session.isFullscreen
            ) {
                lastResetState.active = true
                lastResetState.tabId = activeState.selectedTabId
                lastResetState.findActive = isFindInPageActive
                lastResetState.fullscreen = session.isFullscreen
                bottomBarScrollBehavior?.state?.heightOffset = 0f
            }
        } else {
            lastResetState.active = false
        }
    }

    var isUserPullRefreshing by remember(activeState.selectedTabId) { mutableStateOf(false) }
    LaunchedEffect(
        isUserPullRefreshing,
        session.error,
        activeState.selectedTabId,
        progressFlow,
    ) {
        if (!isUserPullRefreshing) return@LaunchedEffect
        if (ActiveBrowserViewportRefreshState.shouldClearOnError(session.error != null)) {
            isUserPullRefreshing = false
            return@LaunchedEffect
        }
        var sawLoadingSincePullRefresh = false
        val timeoutJob = launch {
            delay(ActiveBrowserViewportRefreshState.REFRESH_TIMEOUT_MS)
            isUserPullRefreshing = false
        }
        try {
            progressFlow.collect { progressState ->
                val decision = ActiveBrowserViewportRefreshState.evaluateProgress(
                    sawLoading = sawLoadingSincePullRefresh,
                    isLoading = progressState.isLoading,
                    progress = progressState.progress,
                )
                sawLoadingSincePullRefresh = decision.sawLoading
                if (decision.shouldClearRefreshing) {
                    isUserPullRefreshing = false
                }
            }
        } finally {
            timeoutJob.cancel()
        }
    }

    var isFirstFrameReady by remember(activeState.selectedTabId) {
        mutableStateOf(hasPaintedFirstFrame || session.error != null)
    }
    LaunchedEffect(activeState.selectedTabId, hasPaintedFirstFrame, session.error) {
        if (session.error != null) {
            isFirstFrameReady = true
        } else if (hasPaintedFirstFrame) {
            if (!isFirstFrameReady) {
                isFirstFrameReady = true
            }
        } else {
            isFirstFrameReady = false
            delay(COLD_START_COVER_SAFETY_TIMEOUT_MS)
            isFirstFrameReady = true
        }
    }

    val statusBars = WindowInsets.statusBars
    val collapseFractionProvider: () -> Float = remember(session.isFullscreen, bottomBarScrollBehavior) {
        {
            if (session.isFullscreen || bottomBarScrollBehavior == null) {
                0f
            } else {
                val limit = bottomBarScrollBehavior.state.heightOffsetLimit
                val offset = bottomBarScrollBehavior.state.heightOffset
                if (limit < -0.5f) (offset / limit).coerceIn(0f, 1f) else 0f
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(outerContainerColor),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            val isSharedTransitionActive =
                LocalBrowserSharedTransitionScope.current?.isTransitionActive == true
            val selectedTabId = activeState.selectedTabId
            val showColdStartCover = shouldShowPolicyColdStartCover(
                hasError = session.error != null,
                isFirstFrameReady = isFirstFrameReady,
                allowColdStartCover = allowColdStartCover,
            )
            var keepPostTransitionCover by remember(activeState.selectedTabId) {
                mutableStateOf(false)
            }
            LaunchedEffect(isSharedTransitionActive, activeState.selectedTabId) {
                if (isSharedTransitionActive) {
                    keepPostTransitionCover = true
                } else if (keepPostTransitionCover) {
                    delay(70L)
                    keepPostTransitionCover = false
                }
            }
            val needTransitionBitmap = session.error == null &&
                (
                    showColdStartCover || isSharedTransitionActive || keepPostTransitionCover ||
                        showInPlaceContinuityCover
                    )
            val thumbnailBitmap = if (needTransitionBitmap) {
                val selectedThumbnailPath = remember(activeState.tabPreviews, selectedTabId) {
                    activeState.tabPreviews
                        .firstOrNull { it.id == selectedTabId }
                        ?.thumbnailPath
                }
                val thumbnailCache = LocalTabThumbnailCache.current
                val thumbnailFlow = remember(selectedTabId, thumbnailCache) {
                    selectedTabId?.takeIf { it.isNotBlank() }?.let(thumbnailCache::observeThumbnail)
                }
                rememberTabThumbnail(
                    tabId = selectedTabId,
                    thumbnailPath = selectedThumbnailPath,
                    thumbnailFlow = thumbnailFlow,
                    onWarmFromDisk = thumbnailCache::prewarmFromDisk,
                )
            } else {
                null
            }
            val transitionBitmap = thumbnailBitmap
            val isSharedCoverActive = (isSharedTransitionActive || keepPostTransitionCover) &&
                transitionBitmap != null
            val showSnapshotCover = session.error == null &&
                (showColdStartCover || isSharedCoverActive || showInPlaceContinuityCover)
            val mediumShape = MaterialTheme.shapes.medium
            val surfaceStateHolder = remember { BrowserSurfaceStateHolder() }
            SideEffect {
                if (session.isFullscreen) {
                    surfaceStateHolder.setCornerRadiusPx(0f)
                }
            }
            val navVisibilityScope = LocalBrowserNavAnimatedVisibilityScope.current
            val cornerRadiusSpatialSpec = remember(expressiveMotionScheme) {
                expressiveMotionScheme.fastSpatialSpec<androidx.compose.ui.unit.Dp>()
            }
            val transitionCornerRadiusState = if (navVisibilityScope != null) {
                navVisibilityScope.transition.animateDp(
                    transitionSpec = { cornerRadiusSpatialSpec },
                    label = "browserViewportTransitionCornerRadius",
                ) { transitionState ->
                    when (transitionState) {
                        EnterExitState.Visible -> 0.dp
                        EnterExitState.PreEnter, EnterExitState.PostExit -> 24.dp
                    }
                }
            } else {
                null
            }
            val transitionCornerRadiusProvider: () -> androidx.compose.ui.unit.Dp = remember(transitionCornerRadiusState) {
                { transitionCornerRadiusState?.value?.coerceAtLeast(0.dp) ?: 0.dp }
            }
            val isSurfaceVisible = !(isSharedTransitionActive && showSnapshotCover)
            // Match the persistent bottom chrome's full height, including the navigation bar inset,
            // so Gecko's dynamic toolbar reserves the same space as the visible browser bar.
            val baseBarHeightPx = with(density) { BrowserBottomBarHeight.roundToPx() } +
                WindowInsets.navigationBars.getBottom(density)
            val useDynamicToolbarClipping = useExternalBottomChrome &&
                activeState.scrollToHideToolbarEnabled &&
                !isFindInPageActive &&
                !session.isFullscreen &&
                activeState.hasActivePage
            val pullToRefreshState = rememberPullToRefreshState()

            val isPullToRefreshEnabled = activeState.pullToRefreshEnabled &&
                session.error == null &&
                !session.isFullscreen
            val pullIndicatorContainerColor = if (isPullToRefreshEnabled) {
                if (session.isPrivate) {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                } else {
                    PullToRefreshDefaults.loadingIndicatorContainerColor
                }
            } else {
                Color.Unspecified
            }
            val pullIndicatorColor = if (isPullToRefreshEnabled) {
                if (session.isPrivate) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    PullToRefreshDefaults.loadingIndicatorColor
                }
            } else {
                Color.Unspecified
            }
            val pullContentOffset = remember { Animatable(0f) }
            val pullContentMaxOffsetPx = remember(density) {
                with(density) { PullToRefreshDefaults.IndicatorMaxDistance.toPx() }
            }
            val pullRefreshEnterSpec = remember(expressiveMotionScheme) {
                expressiveMotionScheme.fastSpatialSpec<Float>()
            }
            var suppressPullOffsetUntilIdle by remember { mutableStateOf(false) }
            LaunchedEffect(isUserPullRefreshing, pullToRefreshState) {
                if (isUserPullRefreshing) {
                    suppressPullOffsetUntilIdle = true
                    pullContentOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = pullRefreshEnterSpec,
                    )
                } else {
                    snapshotFlow { pullToRefreshState.distanceFraction }.collect { fraction ->
                        if (suppressPullOffsetUntilIdle) {
                            if (fraction <= 0.001f) {
                                suppressPullOffsetUntilIdle = false
                            }
                            pullContentOffset.snapTo(0f)
                        } else {
                            pullContentOffset.snapTo(fraction.coerceAtLeast(0f))
                        }
                    }
                }
            }
            PullToRefreshBox(
                isRefreshing = isUserPullRefreshing,
                onRefresh = {
                    isUserPullRefreshing = true
                    onRetryLoad()
                },
                state = pullToRefreshState,
                enabled = isPullToRefreshEnabled,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(viewportCoverColor)
                    .then(
                        if (bottomBarScrollBehavior != null) {
                            Modifier.nestedScroll(bottomBarScrollBehavior.nestedScrollConnection)
                        } else {
                            Modifier
                        },
                    ),
                indicator = {
                    if (isPullToRefreshEnabled) {
                        PullToRefreshDefaults.LoadingIndicator(
                            state = pullToRefreshState,
                            isRefreshing = isUserPullRefreshing,
                            containerColor = pullIndicatorContainerColor,
                            color = pullIndicatorColor,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .graphicsLayer {
                                    translationY = if (session.isFullscreen) {
                                        0f
                                    } else {
                                        statusBars.getTop(this).toFloat() *
                                            (1f - collapseFractionProvider())
                                    }
                                },
                        )
                    }
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (session.isFullscreen) {
                                Modifier
                            } else {
                                Modifier.windowInsetsPadding(WindowInsets.statusBars)
                            },
                        )
                        .graphicsLayer {
                            translationY = pullContentOffset.value * pullContentMaxOffsetPx
                        }
                        .sharedTabViewportBounds(
                            tabId = activeState.selectedTabId,
                            cornerRadiusProvider = transitionCornerRadiusProvider,
                        )
                        .graphicsLayer {
                            val shouldClip = !session.isFullscreen && isSharedTransitionActive
                            clip = shouldClip
                            if (shouldClip) {
                                shape = mediumShape
                            }
                        }
                        .onSizeChanged { size ->
                            val nextCornerRadiusPx = if (
                                !session.isFullscreen &&
                                (isSharedTransitionActive || keepPostTransitionCover) &&
                                size.width > 0 &&
                                size.height > 0
                            ) {
                                mediumShape.topStart.toPx(
                                    Size(size.width.toFloat(), size.height.toFloat()),
                                    density,
                                )
                            } else {
                                0f
                            }
                            surfaceStateHolder.setCornerRadiusPx(nextCornerRadiusPx)
                        },
                ) {
                    DynamicClipBrowserSurface(
                        tabsStateFlow = tabsStateFlow,
                        progressStateFlow = progressFlow,
                        surfaceHost = surfaceHost,
                        surfaceStateHolder = surfaceStateHolder,
                        isContentVisible = isSurfaceVisible,
                        coverColor = viewportCoverColor,
                        useDynamicToolbarClipping = useDynamicToolbarClipping,
                        baseBottomBarPx = baseBarHeightPx,
                        bottomBarScrollBehavior = bottomBarScrollBehavior,
                        modifier = Modifier.fillMaxSize(),
                    )

                    if (session.error == null) {
                        ActiveTabColdStartCover(
                            visible = showSnapshotCover,
                            transitionBitmap = transitionBitmap,
                            isPrivate = session.isPrivate,
                            fallbackSurfaceColor = viewportCoverColor,
                            tabId = activeState.selectedTabId,
                            fadeOutAnimationSpec = when {
                                !animationsEnabled -> null
                                isSharedCoverActive -> expressiveMotionScheme.fastEffectsSpec()
                                else -> expressiveMotionScheme.defaultEffectsSpec()
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    session.error?.let { error ->
                        BrowserErrorPreviewCapture(
                            error = error,
                            tabId = activeState.selectedTabId,
                            isPrivate = session.isPrivate,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                if (!session.isFullscreen) {
                    StatusBarFill(
                        isPrivate = session.isPrivate,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .graphicsLayer {
                                alpha = 1f - STATUS_BAR_SCROLLED_ALPHA_REDUCTION *
                                    collapseFractionProvider()
                            },
                    )
                }
            }

            if (!session.isFullscreen && !useExternalBottomChrome) {
                BrowserBottomBar(
                    activeTabCount = activeState.activeTabCount,
                    tabPreviews = activeState.tabPreviews,
                    stackedPreviewSlots = activeState.stackedPreviewSlots,
                    currentUrl = session.url,
                    isPrivate = session.isPrivate,
                    addressBarDisplayText = activeState.addressBarDisplayText,
                    addressBarFaviconUrl = activeState.addressBarFaviconUrl,
                    addressBarSearchEngineId = activeState.addressBarSearchEngineId,
                    isAddressBarSearchQuery = activeState.isAddressBarSearchQuery,
                    progressStateFlow = progressFlow,
                    onEditCurrentUrl = onEditCurrentUrl,
                    onOpenTabs = onOpenTabs,
                    onOpenNewTabSearch = onOpenNewTabSearch,
                    onOpenPageOptions = onOpenPageOptions,
                    scrollBehavior = bottomBarScrollBehavior,
                )
            }
        }

        val showInlineFindInPage = !useExternalBottomChrome && isFindInPageActive
        val isImeVisible = if (showInlineFindInPage) WindowInsets.isImeVisible else false
        AnimatedVisibility(
            visible = showInlineFindInPage,
            enter = slideInVertically(
                animationSpec = expressiveMotionScheme.fastSpatialSpec(),
                initialOffsetY = { it },
            ) + fadeIn(animationSpec = expressiveMotionScheme.fastEffectsSpec()),
            exit = if (!isImeVisible) {
                ExitTransition.None
            } else {
                slideOutVertically(
                    animationSpec = expressiveMotionScheme.fastSpatialSpec(),
                    targetOffsetY = { it },
                ) + fadeOut(animationSpec = expressiveMotionScheme.fastEffectsSpec())
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            FindInPageBar(
                state = session.findInPage,
                onQueryChanged = onFindInPageQueryChanged,
                onFindPrevious = { onFindNextInPage(false) },
                onFindNext = { onFindNextInPage(true) },
                onClose = onClearFindInPage,
            )
        }
    }
}

@Composable
private fun BrowserErrorPreviewCapture(
    error: BrowserError,
    tabId: String?,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val thumbnailCache = LocalTabThumbnailCache.current
    val graphicsLayer = rememberGraphicsLayer()
    var hasCaptured by remember(tabId, error.type, error.failingUrl) {
        mutableStateOf(false)
    }
    LaunchedEffect(tabId, error.type, error.failingUrl, isPrivate, thumbnailCache) {
        if (tabId.isNullOrBlank()) return@LaunchedEffect
        // Wait for the error screen to be drawn into the graphics layer before reading pixels.
        withFrameNanos { }
        withFrameNanos { }
        val source = runCatching {
            graphicsLayer.toImageBitmap().asAndroidBitmap()
        }.getOrNull() ?: return@LaunchedEffect
        hasCaptured = true
        val scaled = withContext(Dispatchers.Default) {
            scaleErrorPreviewBitmap(source)
        }
        if (scaled !== source) {
            source.recycle()
        }
        thumbnailCache.putPreallocated(tabId, scaled)
    }
    BrowserErrorScreen(
        error = error,
        modifier = if (hasCaptured || tabId.isNullOrBlank()) {
            modifier
        } else {
            modifier.drawWithContent {
                graphicsLayer.record {
                    this@drawWithContent.drawContent()
                }
                drawLayer(graphicsLayer)
            }
        },
    )
}

private fun scaleErrorPreviewBitmap(source: Bitmap): Bitmap {
    if (source.width <= ERROR_PREVIEW_MAX_WIDTH_PX || source.width <= 0 || source.height <= 0) {
        return source
    }
    val ratio = ERROR_PREVIEW_MAX_WIDTH_PX.toFloat() / source.width.toFloat()
    val targetHeight = (source.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(source, ERROR_PREVIEW_MAX_WIDTH_PX, targetHeight, true)
        .let { if (it === source) source else it }
}

private const val ERROR_PREVIEW_MAX_WIDTH_PX = 540
private const val COLD_START_COVER_SAFETY_TIMEOUT_MS = 8_000L
private const val IN_PLACE_COVER_SAFETY_TIMEOUT_MS = 5_000L

@Composable
private fun StatusBarFill(
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val fillColor = MaterialTheme.colorScheme.surface
    val statusBars = WindowInsets.statusBars
    Box(
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val statusBarHeightPx = statusBars.getTop(this)
                val placeable = measurable.measure(
                    constraints.copy(minHeight = statusBarHeightPx, maxHeight = statusBarHeightPx),
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            }
            .drawBehind {
                drawRect(color = fillColor)
            },
    )
}

private const val STATUS_BAR_SCROLLED_ALPHA_REDUCTION = 0.4f

@ThemePreviews
@Composable
private fun StatusBarFillPreview() {
    OopsTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .background(Color(0xFF3A7BD5)),
        ) {
            StatusBarFill(
                isPrivate = false,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

/**
 * Policy-gated cold-start cover visibility: only allowed when the navigation feedback policy grants
 * cover (new tab/restore/crash recovery with no live surface), no error is present, and the new
 * document has not produced its first frame yet.
 */
internal fun shouldShowPolicyColdStartCover(
    hasError: Boolean,
    isFirstFrameReady: Boolean,
    allowColdStartCover: Boolean,
): Boolean = !hasError && !isFirstFrameReady && allowColdStartCover
