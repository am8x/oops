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
package com.common.oops.feature.tabs.impl

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.designsystem.component.LocalAtmosphereFlowController
import com.common.oops.core.designsystem.component.OopsAtmosphericBackdrop
import com.common.oops.core.designsystem.component.rememberIsDarkThemeSurface
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.DevicePreviews
import com.common.oops.core.ui.LocalBrowserNavAnimatedVisibilityScope
import com.common.oops.core.ui.LocalSuppressBrowserSharedTransition
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.OopsNoOpenTabsStage
import com.common.oops.core.ui.calculateOverviewTabCardMetrics
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.core.ui.rememberOopsChromeHaptics
import com.common.oops.feature.tabs.impl.components.TAB_GATHER_ANCHOR_SCALE
import com.common.oops.feature.tabs.impl.components.TabCardGestureThresholds
import com.common.oops.feature.tabs.impl.components.TabGatherGestureState
import com.common.oops.feature.tabs.impl.components.TabPreviewCard
import com.common.oops.feature.tabs.impl.components.TabsGatherClearAllHintOverlay
import com.common.oops.feature.tabs.impl.components.directionalTabCardEnterExitModifier
import com.common.oops.feature.tabs.impl.components.rememberTabGatherCoordinator
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

private val SwitcherBottomChromeClearance = 64.dp

@Composable
internal fun TabsRoute(
    onDismiss: () -> Unit,
    onShowUndoSnackbar: suspend (message: String, actionLabel: String) -> Boolean,
    modifier: Modifier = Modifier,
    viewModel: TabsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val undoLabel = stringResource(R.string.feature_tabs_impl_undo)
    val tabClosedMessage = stringResource(R.string.feature_tabs_impl_tab_closed_message)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnShowUndoSnackbar by rememberUpdatedState(onShowUndoSnackbar)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                TabsEvent.DismissSheet -> latestOnDismiss()

                TabsEvent.ShowUndoSnackbar -> {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        val undone = latestOnShowUndoSnackbar(tabClosedMessage, undoLabel)
                        if (undone) {
                            viewModel.onUndoClose()
                        } else {
                            viewModel.onUndoDismissed()
                        }
                    }
                }
            }
        }
    }

    val tabsDismissBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = tabsDismissBackState,
        isBackEnabled = true,
        onBackCompleted = latestOnDismiss,
    )

    TabsSheetScreen(
        uiState = uiState,
        onDismiss = latestOnDismiss,
        onTabClick = viewModel::onTabClick,
        onCloseTab = viewModel::onCloseTab,
        onClearAllTabs = viewModel::onClearAllTabs,
        activeLoadingTabId = viewModel.activeLoadingTabId,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TabsSheetScreen(
    uiState: TabsUiState,
    onDismiss: () -> Unit,
    onTabClick: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onClearAllTabs: () -> Unit,
    modifier: Modifier = Modifier,
    activeLoadingTabId: StateFlow<String?> = remember { MutableStateFlow(null) },
    initialGatherState: TabGatherGestureState = TabGatherGestureState.Resting,
) {
    val readyState = uiState as TabsUiState.Ready
    val backgroundInteraction = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val gatherCoordinator = rememberTabGatherCoordinator(
        initialGatherState = initialGatherState,
        scope = scope,
    )
    val gatherState = gatherCoordinator.gatherState
    val gatherProgressState = gatherCoordinator.gatherProgressState
    val navVisibilityScope = LocalBrowserNavAnimatedVisibilityScope.current
    val isNavExiting = navVisibilityScope?.transition?.targetState == EnterExitState.PostExit
    val suppressSharedTransition = LocalSuppressBrowserSharedTransition.current
    val transitionState = rememberTabsSheetTransitionState(
        tabs = readyState.tabs,
        isNavExiting = isNavExiting,
        suppressSharedTransition = suppressSharedTransition,
    )
    val displayTabs = when {
        transitionState.freezeEmptyDuringNavExit -> emptyList()
        transitionState.frozenTabsDuringExit != null -> transitionState.frozenTabsDuringExit!!
        else -> readyState.tabs
    }
    val activeTransitionTabId = transitionState.frozenSelectedTabIdDuringExit ?: readyState.selectedTabId
    val hideEmptyStageForClosing = transitionState.isEmptyStageSuppressedDuringClose

    DisposableEffect(gatherCoordinator) {
        onDispose {
            gatherCoordinator.reset()
        }
    }

    SideEffect {
        if (readyState.tabs.isEmpty() && gatherCoordinator.gatherState !is TabGatherGestureState.Resting) {
            gatherCoordinator.gatherState = TabGatherGestureState.Resting
        }
    }

    var hadTabsInSwitcherBefore by rememberSaveable { mutableStateOf(readyState.tabs.isNotEmpty()) }
    var animateEmptyEmblemEntry by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(readyState.tabs.isNotEmpty()) {
        if (readyState.tabs.isNotEmpty()) {
            if (!hadTabsInSwitcherBefore) hadTabsInSwitcherBefore = true
            if (animateEmptyEmblemEntry) animateEmptyEmblemEntry = false
        } else if (hadTabsInSwitcherBefore) {
            hadTabsInSwitcherBefore = false
            animateEmptyEmblemEntry = true
        }
    }

    val isPrivateActive = remember(displayTabs, activeTransitionTabId) {
        displayTabs.firstOrNull { it.id == activeTransitionTabId }?.isPrivate == true
    }
    val isDarkSurface = rememberIsDarkThemeSurface()
    val useDarkBackdrop = isDarkSurface

    // Status and navigation bar icon appearance is owned centrally by MainActivity so transient
    // route changes never restore a stale light/dark icon style.
    val flowController = LocalAtmosphereFlowController.current
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { layoutSize ->
                viewportWidthPx = layoutSize.width
                viewportHeightPx = layoutSize.height
            }
            .clickable(
                interactionSource = backgroundInteraction,
                indication = null,
                enabled = gatherState is TabGatherGestureState.Resting && displayTabs.isNotEmpty(),
                onClick = onDismiss,
            ),
    ) {
        OopsAtmosphericBackdrop(
            modifier = Modifier.fillMaxSize(),
            isPrivateTintActive = isPrivateActive,
            isDarkSurface = isDarkSurface,
        )

        if (displayTabs.isEmpty()) {
            if (!hideEmptyStageForClosing && readyState.tabs.isEmpty()) {
                OopsNoOpenTabsStage(
                    animateLogoEntry = animateEmptyEmblemEntry,
                    emblemContentDescription = stringResource(R.string.feature_tabs_impl_oops_emblem_description),
                    bottomChromeClearance = SwitcherBottomChromeClearance * 0.5f,
                    renderBackdrop = false,
                    isPrivateTintActive = isPrivateActive,
                    onEmblemEntryConsumed = { animateEmptyEmblemEntry = false },
                )
            }
        } else {
            val hoistedContext = LocalContext.current
            val hoistedDensity = LocalDensity.current
            val hoistedHaptic = LocalHapticFeedback.current
            val hoistedViewConfiguration = LocalViewConfiguration.current
            val hoistedThumbnailCache = LocalTabThumbnailCache.current
            val hoistedAnimationsEnabled = rememberAreAnimationsEnabled()
            val expressiveMotionScheme = OopsMotion.expressive
            val reflowSpatialSpec = remember(expressiveMotionScheme) {
                expressiveMotionScheme.defaultSpatialSpec<Float>()
            }

            val onInterruptGatherAnimation: () -> Unit = remember(gatherCoordinator) {
                { gatherCoordinator.interruptGatherRelease() }
            }
            val containerSize = LocalWindowInfo.current.containerSize
            val navInsetsPadding = WindowInsets.navigationBars.asPaddingValues()
            val layoutDirection = LocalLayoutDirection.current
            val maxWidth = with(hoistedDensity) {
                (
                    containerSize.width.toDp() -
                        navInsetsPadding.calculateLeftPadding(layoutDirection) -
                        navInsetsPadding.calculateRightPadding(layoutDirection)
                    ).coerceAtLeast(1.dp)
            }
            val maxHeight = with(hoistedDensity) {
                (
                    containerSize.height.toDp() -
                        navInsetsPadding.calculateBottomPadding() -
                        SwitcherBottomChromeClearance
                    ).coerceAtLeast(1.dp)
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val browserViewportHeight = (maxHeight - statusBarTopPadding).coerceAtLeast(1.dp)
                    val metrics = remember(maxWidth, browserViewportHeight) {
                        calculateOverviewTabCardMetrics(
                            availableWidth = maxWidth,
                            availableHeight = browserViewportHeight,
                            viewportWidth = maxWidth,
                            viewportHeight = browserViewportHeight,
                            headerClearance = 56.dp,
                        )
                    }
                    val availableHeightPx = with(hoistedDensity) { maxHeight.toPx() }.coerceAtLeast(1f)
                    val slotStridePx = with(hoistedDensity) { (metrics.cardWidth + metrics.pageSpacing).toPx() }
                    val statusBarTopPx = with(hoistedDensity) { statusBarTopPadding.roundToPx() }
                    val fallbackCardHeightPx = with(hoistedDensity) { (metrics.cardHeight + 34.dp).roundToPx() }
                    var anchorCardHeightPx by remember { mutableIntStateOf(0) }
                    val selectedIndex = remember(displayTabs, activeTransitionTabId) {
                        displayTabs.indexOfFirst { it.id == activeTransitionTabId }
                            .takeIf { it >= 0 }
                            ?: displayTabs.lastIndex
                    }
                    val pagerState = rememberPagerState(initialPage = selectedIndex) { displayTabs.size }
                    val activeLoadingTabIdState = activeLoadingTabId.collectAsStateWithLifecycle()
                    val activeLoadingTabIdProvider = remember(activeLoadingTabIdState) {
                        { activeLoadingTabIdState.value }
                    }
                    val chromeHaptics = rememberOopsChromeHaptics()
                    val latestDisplayTabs by rememberUpdatedState(displayTabs)
                    LaunchedEffect(pagerState, chromeHaptics) {
                        var lastScrollTabId = latestDisplayTabs.getOrNull(pagerState.currentPage)?.id
                        snapshotFlow { pagerState.currentPage }.collect { pageIndex ->
                            val currentId = latestDisplayTabs.getOrNull(pageIndex)?.id
                            if (currentId != null && currentId != lastScrollTabId) {
                                if (pagerState.isScrollInProgress) {
                                    chromeHaptics.performTabScrollTick()
                                }
                                lastScrollTabId = currentId
                            }
                        }
                    }
                    LaunchedEffect(pagerState, flowController, slotStridePx) {
                        if (flowController == null || slotStridePx <= 0f) return@LaunchedEffect
                        var lastScrollPx = (pagerState.currentPage + pagerState.currentPageOffsetFraction) * slotStridePx
                        snapshotFlow {
                            (pagerState.currentPage + pagerState.currentPageOffsetFraction) * slotStridePx
                        }.collect { scrollPx ->
                            val dx = -(scrollPx - lastScrollPx)
                            lastScrollPx = scrollPx
                            if (viewportWidthPx > 0 && viewportHeightPx > 0 && abs(dx) > 0.5f) {
                                flowController.addImpulse(
                                    deltaX = dx,
                                    deltaY = 0f,
                                    viewportWidthPx = viewportWidthPx.toFloat(),
                                    viewportHeightPx = viewportHeightPx.toFloat(),
                                    strength = 0.55f,
                                )
                            }
                        }
                    }
                    val closingReflowOffsetX = remember { Animatable(0f) }
                    var reflowStartPage by remember { mutableIntStateOf(0) }
                    var reflowFromLeft by remember { mutableStateOf(true) }
                    var handledSuppressionToken by remember { mutableIntStateOf(0) }

                    LaunchedEffect(readyState.selectedTabId) {
                        val currentToken = transitionState.selectionSnapSuppressionToken
                        if (currentToken != handledSuppressionToken) {
                            handledSuppressionToken = currentToken
                            return@LaunchedEffect
                        }
                        if (pagerState.isScrollInProgress || transitionState.frozenTabsDuringExit != null) {
                            return@LaunchedEffect
                        }
                        val target = displayTabs.indexOfFirst { it.id == readyState.selectedTabId }
                            .takeIf { it >= 0 }
                            ?: displayTabs.lastIndex
                        if (target in displayTabs.indices && target != pagerState.currentPage) {
                            pagerState.scrollToPage(target)
                        }
                    }

                    val isVisuallyGathered = gatherCoordinator.isVisuallyGathered
                    val explicitGatherAnchorId = (gatherState as? TabGatherGestureState.Gathered)?.anchorTabId
                        ?: gatherCoordinator.lastGatherAnchorId?.takeIf { isVisuallyGathered }
                    val explicitAnchorPage = remember(displayTabs, explicitGatherAnchorId) {
                        explicitGatherAnchorId?.let { id ->
                            displayTabs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                        }
                    }
                    val headerAlphaProvider = remember(gatherCoordinator, gatherProgressState) {
                        {
                            if (gatherCoordinator.isVisuallyGathered) {
                                1f - gatherProgressState.value
                            } else {
                                1f
                            }
                        }
                    }
                    val isPagerScrollingProvider = remember(pagerState) {
                        { pagerState.isScrollInProgress }
                    }

                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = gatherState is TabGatherGestureState.Resting,
                        beyondViewportPageCount = 1,
                        contentPadding = PaddingValues(horizontal = metrics.horizontalContentPadding),
                        pageSpacing = metrics.pageSpacing,
                        flingBehavior = OopsMotion.pagerFlingBehavior(
                            pagerState = pagerState,
                            snapPositionalThreshold = TabCardGestureThresholds.DEFAULT_PAGER_SNAP_POSITIONAL_THRESHOLD,
                            pagerSnapDistance = PagerSnapDistance.atMost(displayTabs.size.coerceAtLeast(1)),
                        ),
                        modifier = Modifier.fillMaxSize(),
                        key = { displayTabs[it].id },
                    ) { page ->
                        val tab = displayTabs[page]
                        val isAnchorCard = isVisuallyGathered &&
                            (explicitGatherAnchorId == null || tab.id == explicitGatherAnchorId)
                        val distance = if (explicitAnchorPage != null) {
                            abs(page - explicitAnchorPage).coerceAtLeast(1)
                        } else {
                            1
                        }

                        val directionalEnterExitModifier = directionalTabCardEnterExitModifier(
                            navVisibilityScope = navVisibilityScope.takeUnless { suppressSharedTransition },
                            isSelectedTransitionCard = tab.id == activeTransitionTabId,
                            fromLeft = page < selectedIndex,
                            motionScheme = expressiveMotionScheme,
                        )

                        val cardZIndex = when {
                            isAnchorCard -> 10f
                            isVisuallyGathered -> (5f - distance).coerceAtLeast(0f)
                            else -> 0f
                        }
                        val onCardClick = remember(tab.id, chromeHaptics, gatherCoordinator, transitionState) {
                            {
                                if (gatherCoordinator.gatherState is TabGatherGestureState.Resting) {
                                    chromeHaptics.performTabExpandClick()
                                    transitionState.frozenTabsDuringExit = latestDisplayTabs
                                    transitionState.frozenSelectedTabIdDuringExit = tab.id
                                    onTabClick(tab.id)
                                }
                            }
                        }
                        val onCardClose = remember(tab.id, page, displayTabs.size, slotStridePx, transitionState) {
                            {
                                val totalBefore = displayTabs.size
                                if (totalBefore > 1) {
                                    val closedWasLast = page == totalBefore - 1
                                    val startOffsetX = if (closedWasLast) -slotStridePx else slotStridePx
                                    reflowFromLeft = closedWasLast
                                    reflowStartPage = page
                                    transitionState.requestSuppressNextSelectionSnap()
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        closingReflowOffsetX.snapTo(startOffsetX)
                                        onCloseTab(tab.id)
                                        closingReflowOffsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = reflowSpatialSpec,
                                        )
                                    }
                                    Unit
                                } else {
                                    transitionState.isEmptyStageSuppressedDuringClose = true
                                    onCloseTab(tab.id)
                                }
                            }
                        }
                        val onCardGatherStart = remember(tab.id, gatherCoordinator) {
                            { gatherCoordinator.startGather(tab.id) }
                        }
                        val onCardGatherDrag = remember(tab.id, gatherCoordinator) {
                            { dragY: Float -> gatherCoordinator.dragGather(tab.id, dragY) }
                        }
                        val onCardGatherRelease = remember(tab.id, availableHeightPx, gatherCoordinator, transitionState) {
                            { shouldClearAll: Boolean ->
                                gatherCoordinator.releaseGather(
                                    tabId = tab.id,
                                    shouldClearAll = shouldClearAll,
                                    availableHeightPx = availableHeightPx,
                                    onClearAllTabs = {
                                        transitionState.isEmptyStageSuppressedDuringClose = true
                                        onClearAllTabs()
                                    },
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = statusBarTopPadding)
                                .zIndex(cardZIndex)
                                .then(directionalEnterExitModifier)
                                .graphicsLayer {
                                    val gp = gatherProgressState.value
                                    val dragY = if (gatherCoordinator.gatherState is TabGatherGestureState.Gathered) {
                                        gatherCoordinator.gatherDragY
                                    } else {
                                        gatherCoordinator.gatherReleaseAnimY.value
                                    }
                                    val resolvedAnchorPage = explicitAnchorPage ?: pagerState.currentPage
                                    val relativePage = page - resolvedAnchorPage
                                    val resolvedDistance = abs(relativePage).coerceAtLeast(1)
                                    val reflowShift = if (reflowFromLeft || page >= reflowStartPage) {
                                        closingReflowOffsetX.value
                                    } else {
                                        0f
                                    }
                                    if (isVisuallyGathered && page == resolvedAnchorPage) {
                                        val s = lerp(1f, TAB_GATHER_ANCHOR_SCALE, gp)
                                        scaleX = s
                                        scaleY = s
                                        translationX = reflowShift
                                        translationY = dragY
                                        alpha = 1f
                                    } else {
                                        val s = lerp(
                                            1f,
                                            (0.93f - 0.03f * resolvedDistance).coerceAtLeast(0.74f),
                                            gp,
                                        )
                                        scaleX = s
                                        scaleY = s
                                        translationX = reflowShift -
                                            relativePage * slotStridePx * gp
                                        translationY = dragY * (1f - 0.04f * resolvedDistance).coerceAtLeast(0.85f)
                                        alpha = lerp(
                                            1f,
                                            (0.85f - 0.18f * resolvedDistance).coerceAtLeast(0f),
                                            gp,
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TabPreviewCard(
                                tab = tab,
                                isSelected = tab.id == activeTransitionTabId,
                                metrics = metrics,
                                activeLoadingTabIdProvider = activeLoadingTabIdProvider,
                                useDarkBackdrop = useDarkBackdrop,
                                headerAlpha = headerAlphaProvider,
                                isPagerScrolling = isPagerScrollingProvider,
                                onClick = onCardClick,
                                onClose = onCardClose,
                                onInterruptGatherAnimation = onInterruptGatherAnimation,
                                onGatherStart = onCardGatherStart,
                                onGatherDrag = onCardGatherDrag,
                                onGatherRelease = onCardGatherRelease,
                                context = hoistedContext,
                                density = hoistedDensity,
                                haptic = hoistedHaptic,
                                viewConfiguration = hoistedViewConfiguration,
                                thumbnailCache = hoistedThumbnailCache,
                                suppressSharedTransition = suppressSharedTransition,
                                navVisibilityScope = navVisibilityScope,
                                animationsEnabled = hoistedAnimationsEnabled,
                                motionScheme = expressiveMotionScheme,
                                modifier = if (explicitGatherAnchorId == null || tab.id == explicitGatherAnchorId) {
                                    Modifier.onSizeChanged { anchorCardHeightPx = it.height }
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }

                    TabsGatherClearAllHintOverlay(
                        visible = gatherState is TabGatherGestureState.Gathered,
                        statusBarTopPx = statusBarTopPx,
                        anchorCardHeightPxProvider = { anchorCardHeightPx },
                        fallbackCardHeightPx = fallbackCardHeightPx,
                        useDarkBackdrop = useDarkBackdrop,
                    )
                }

                // Reserve space matching the persistent shared bottom chrome (+ and revealed Settings).
                Spacer(modifier = Modifier.height(SwitcherBottomChromeClearance))
            }
        }
    }
}

@ThemePreviews
@Composable
private fun TabsSheetScreenPreview(
    @PreviewParameter(TabsUiStatePreviewParameterProvider::class)
    uiState: TabsUiState,
) {
    OopsTheme {
        TabsSheetScreen(
            uiState = uiState,
            onDismiss = {},
            onTabClick = {},
            onCloseTab = {},
            onClearAllTabs = {},
        )
    }
}

@ThemePreviews
@Composable
private fun TabsSheetScreenGatheredPreview() {
    val sampleState = TabsUiStatePreviewParameterProvider().values.first() as TabsUiState.Ready
    OopsTheme {
        TabsSheetScreen(
            uiState = sampleState,
            onDismiss = {},
            onTabClick = {},
            onCloseTab = {},
            onClearAllTabs = {},
            initialGatherState = TabGatherGestureState.Gathered(
                anchorTabId = sampleState.selectedTabId.orEmpty(),
            ),
        )
    }
}

@DevicePreviews
@Composable
private fun TabsSheetScreenDevicePreview() {
    OopsTheme {
        TabsSheetScreen(
            uiState = TabsUiStatePreviewParameterProvider().values.first(),
            onDismiss = {},
            onTabClick = {},
            onCloseTab = {},
            onClearAllTabs = {},
        )
    }
}
