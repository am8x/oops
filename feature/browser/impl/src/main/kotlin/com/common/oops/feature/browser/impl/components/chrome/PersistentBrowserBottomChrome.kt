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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.common.oops.core.designsystem.component.OopsAtmosphericBackdrop
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.LocalBrowserSharedTransitionScope
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.core.ui.rememberOopsChromeHaptics
import com.common.oops.feature.browser.impl.R
import com.common.oops.feature.browser.impl.components.BrowserChromeVisibilityState
import com.common.oops.feature.browser.impl.components.DockedBarHorizontalPadding
import com.common.oops.feature.browser.impl.components.DockedBrowserBottomBar
import com.common.oops.feature.browser.impl.components.DockedCenterPlusButton
import com.common.oops.feature.browser.impl.components.DockedPlusButtonHeight
import com.common.oops.feature.browser.impl.components.DockedPlusButtonWidth
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Persistent bottom chrome layer shared across active browsing (`BROWSER`),
 * Tab Preview Sheet (`TWO_BUTTON_OVERVIEW`), and No Open Tabs (`TWO_BUTTON_OVERVIEW`).
 *
 * Layers three elements inside a single scroll-aware container:
 * 1. Bottom layer: Overview Archive and Settings buttons sitting beneath the docked bar on the left and right.
 * 2. Middle layer: [DockedBrowserBottomBar] container with the stacked tab preview button and
 *    chevron-up page options button, sliding down cohesively (`0f -> 1f`) when entering overview
 *    while the stacked preview cards shrink and fade out on their axis.
 * 3. Top layer: Stationary centered `+` [DockedCenterPlusButton] that stays in place across
 *    browser <-> overview transitions and scrolls together with the bar during webpage scrolling.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
internal fun PersistentBrowserBottomChrome(
    state: BrowserChromeVisibilityState,
    onEditCurrentUrl: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenNewTabSearch: () -> Unit,
    onOpenPageOptions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchivedTabs: () -> Unit = {},
    swipeController: TabSwipeController? = null,
    scrollBehavior: BottomAppBarScrollBehavior? = null,
    progressStateFlow: StateFlow<ActiveTabProgressState>? = null,
    modifier: Modifier = Modifier,
) {
    val isTwoButtonMode = state.isTwoButtonMode
    val animationsEnabled = rememberAreAnimationsEnabled()
    val revealProgressIndicator = if (progressStateFlow != null) {
        val reveal by progressStateFlow.collectSliceWithLifecycle { progressState ->
            val feedback = progressState.feedback
            feedback.revealBottomBar &&
                feedback.showLoadingIndicator &&
                !feedback.suppressIndicatorForSubFrame
        }
        reveal
    } else {
        false
    }

    LaunchedEffect(revealProgressIndicator, scrollBehavior) {
        if (revealProgressIndicator) {
            scrollBehavior?.state?.heightOffset = 0f
        }
    }

    val lastResetTwoButton = remember {
        object {
            var active: Boolean = false
        }
    }
    SideEffect {
        if (isTwoButtonMode && !lastResetTwoButton.active) {
            scrollBehavior?.state?.heightOffset = 0f
        }
        lastResetTwoButton.active = isTwoButtonMode
    }

    val sharedTransitionScope = LocalBrowserSharedTransitionScope.current
    val overlayModifier = if (sharedTransitionScope != null) {
        with(sharedTransitionScope) {
            Modifier.renderInSharedTransitionScopeOverlay(
                renderInOverlay = { isTransitionActive && state.isVisible },
                zIndexInOverlay = 1f,
            )
        }
    } else {
        Modifier
    }

    val motionScheme = OopsMotion.expressive
    val morphSpatialSpec = motionScheme.fastSpatialSpec<Float>()

    Box(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = state.isVisible,
            enter = slideInVertically(
                animationSpec = motionScheme.fastSpatialSpec(),
            ) { it } + fadeIn(animationSpec = motionScheme.fastEffectsSpec()),
            exit = slideOutVertically(
                animationSpec = motionScheme.fastSpatialSpec(),
            ) { it } + fadeOut(animationSpec = motionScheme.fastEffectsSpec()),
            modifier = Modifier
                .fillMaxWidth()
                .then(overlayModifier),
        ) {
            val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val fallbackBarHeightPx = with(LocalDensity.current) {
                (BottomAppBarDefaults.FlexibleBottomAppBarHeight + navBottomPadding).toPx()
            }
            val measuredBarHeight = remember { BarHeightHolder() }
            val activeScrollBehavior = if (isTwoButtonMode) null else scrollBehavior
            val morphProgress = remember {
                Animatable(if (isTwoButtonMode) 1f else 0f)
            }
            val morphProgressProvider = remember(morphProgress) { { morphProgress.value } }
            val stackedCardsScaleProvider = remember(morphProgress) {
                { 1f - 0.5f * smoothStep(0f, 0.75f, morphProgress.value) }
            }
            val stackedCardsAlphaProvider = remember(morphProgress) {
                { 1f - smoothStep(0f, 0.6f, morphProgress.value) }
            }

            SideEffect {
                val effectiveH = if (measuredBarHeight.px > 0) {
                    measuredBarHeight.px.toFloat()
                } else {
                    fallbackBarHeightPx
                }
                measuredBarHeight.applyHeightOffsetLimit(activeScrollBehavior, -effectiveH)
            }

            LaunchedEffect(isTwoButtonMode, animationsEnabled) {
                val target = if (isTwoButtonMode) 1f else 0f
                if (!animationsEnabled) {
                    morphProgress.snapTo(target)
                } else if (morphProgress.value != target || morphProgress.isRunning) {
                    morphProgress.animateTo(
                        targetValue = target,
                        animationSpec = morphSpatialSpec,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .onSizeChanged { size ->
                        measuredBarHeight.px = size.height
                        if (size.height > 0) {
                            measuredBarHeight.applyHeightOffsetLimit(activeScrollBehavior, -size.height.toFloat())
                        }
                    }
                    .graphicsLayer {
                        translationY = -(activeScrollBehavior?.state?.heightOffset ?: 0f)
                            .roundToInt()
                            .toFloat()
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                val showOverviewButtons by remember(isTwoButtonMode, morphProgress) {
                    derivedStateOf { isTwoButtonMode || morphProgress.value > 0.001f }
                }
                if (showOverviewButtons) {
                    OverviewSideButtonsRow(
                        isOverviewActive = isTwoButtonMode,
                        morphProgressProvider = morphProgressProvider,
                        onOpenArchivedTabs = onOpenArchivedTabs,
                        onOpenSettings = onOpenSettings,
                    )
                }

                DockedBrowserBottomBar(
                    activeTabCount = state.activeTabCount,
                    tabPreviews = state.tabPreviews,
                    stackedPreviewSlots = state.stackedPreviewSlots,
                    isPrivate = state.isPrivate,
                    onOpenTabs = onOpenTabs,
                    onOpenNewTabSearch = onOpenNewTabSearch,
                    onOpenPageOptions = onOpenPageOptions,
                    controlsEnabled = !isTwoButtonMode,
                    showCenterPlusButton = false,
                    swipeController = if (isTwoButtonMode) null else swipeController,
                    stackedCardsScaleProvider = stackedCardsScaleProvider,
                    stackedCardsAlphaProvider = stackedCardsAlphaProvider,
                    progressStateFlow = progressStateFlow,
                    modifier = Modifier
                        .graphicsLayer {
                            val effectiveH = if (measuredBarHeight.px > 0) {
                                measuredBarHeight.px.toFloat()
                            } else {
                                fallbackBarHeightPx
                            }
                            translationY = effectiveH * morphProgress.value
                        }
                        .then(
                            if (isTwoButtonMode) {
                                Modifier.clearAndSetSemantics {}
                            } else {
                                Modifier
                            },
                        ),
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(BottomAppBarDefaults.windowInsets)
                        .height(BottomAppBarDefaults.FlexibleBottomAppBarHeight)
                        .padding(horizontal = DockedBarHorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    DockedCenterPlusButton(
                        onClick = onOpenNewTabSearch,
                        onOpenPageOptions = if (isTwoButtonMode) null else onOpenPageOptions,
                    )
                }
            }
        }
        // The loading indicator is rendered inside DockedBrowserBottomBar so it slides, morphs,
        // and exits together with the bottom bar container instead of lingering as a detached
        // bottom-edge line when the bar is hidden, in overview, or on another screen.
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverviewSideButtonsRow(
    isOverviewActive: Boolean,
    morphProgressProvider: () -> Float,
    onOpenArchivedTabs: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // Match DockedBrowserBottomBar's FlexibleBottomAppBar horizontal padding, arrangement, and
    // center slot width so Archive and Settings align pixel-for-pixel with the stacked preview
    // and chevron-up buttons.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(BottomAppBarDefaults.windowInsets)
            .height(BottomAppBarDefaults.FlexibleBottomAppBarHeight)
            .padding(horizontal = DockedBarHorizontalPadding),
        horizontalArrangement = BottomAppBarDefaults.FlexibleHorizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverviewSideIconButton(
            iconRes = OopsIcons.ArchiveFilled,
            contentDescription = stringResource(R.string.feature_browser_impl_archived_tabs),
            isOverviewActive = isOverviewActive,
            morphProgressProvider = morphProgressProvider,
            onClick = onOpenArchivedTabs,
        )

        Spacer(
            modifier = Modifier.size(
                width = DockedPlusButtonWidth,
                height = DockedPlusButtonHeight,
            ),
        )

        OverviewSideIconButton(
            iconRes = OopsIcons.SettingsFilled,
            contentDescription = stringResource(R.string.feature_browser_impl_menu_settings),
            isOverviewActive = isOverviewActive,
            morphProgressProvider = morphProgressProvider,
            onClick = onOpenSettings,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverviewSideIconButton(
    iconRes: Int,
    contentDescription: String,
    isOverviewActive: Boolean,
    morphProgressProvider: () -> Float,
    onClick: () -> Unit,
) {
    val chromeHaptics = rememberOopsChromeHaptics()

    IconButton(
        onClick = {
            chromeHaptics.performSecondaryActionClick()
            onClick()
        },
        enabled = isOverviewActive,
        modifier = Modifier
            .size(
                IconButtonDefaults.mediumContainerSize(
                    IconButtonDefaults.IconButtonWidthOption.Uniform,
                ),
            )
            .graphicsLayer {
                alpha = if (isOverviewActive || morphProgressProvider() > 0.001f) 1f else 0f
            }
            .then(
                if (isOverviewActive) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier.clearAndSetSemantics {}
                },
            ),
        shape = IconButtonDefaults.mediumRoundShape,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
        )
    }
}

private class BarHeightHolder(var px: Int = 0) {
    private var lastAppliedHeightOffsetLimit = Float.NaN

    fun applyHeightOffsetLimit(
        scrollBehavior: BottomAppBarScrollBehavior?,
        limit: Float,
    ) {
        if (scrollBehavior == null) return
        if (lastAppliedHeightOffsetLimit == limit) return
        lastAppliedHeightOffsetLimit = limit
        scrollBehavior.state.heightOffsetLimit = limit
    }
}

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun PersistentBrowserBottomChromeBrowserPreview() {
    OopsTheme {
        Box(modifier = Modifier.fillMaxWidth()) {
            PersistentBrowserBottomChrome(
                state = BrowserChromeVisibilityState(
                    isVisible = true,
                    hasOpenTabs = true,
                    isTabSwitcherOpen = false,
                    isPrivate = false,
                    activeTabCount = 2,
                    tabPreviews = listOf(
                        TabSummary(
                            id = "t1",
                            url = "https://example.org",
                            title = "Example",
                            createdAtEpochMs = 1_700_000_000_000L,
                            lastAccessedAtEpochMs = 1_700_000_000_000L,
                        ),
                        TabSummary(
                            id = "t2",
                            url = "https://kotlinlang.org",
                            title = "Kotlin",
                            createdAtEpochMs = 1_700_000_001_000L,
                            lastAccessedAtEpochMs = 1_700_000_001_000L,
                        ),
                    ),
                    currentUrl = "https://kotlinlang.org/docs/home.html",
                ),
                onEditCurrentUrl = {},
                onOpenTabs = {},
                onOpenNewTabSearch = {},
                onOpenPageOptions = {},
                onOpenSettings = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun PersistentBrowserBottomChromeTabPreviewSheetPreview() {
    OopsTheme {
        Box(modifier = Modifier.fillMaxWidth()) {
            PersistentBrowserBottomChrome(
                state = BrowserChromeVisibilityState(
                    isVisible = true,
                    hasOpenTabs = true,
                    isTabSwitcherOpen = true,
                    isPrivate = false,
                    activeTabCount = 2,
                    currentUrl = "https://kotlinlang.org/docs/home.html",
                ),
                onEditCurrentUrl = {},
                onOpenTabs = {},
                onOpenNewTabSearch = {},
                onOpenPageOptions = {},
                onOpenSettings = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun PersistentBrowserBottomChromeNoOpenTabsPreview() {
    OopsTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            OopsAtmosphericBackdrop(modifier = Modifier.fillMaxSize())
            PersistentBrowserBottomChrome(
                state = BrowserChromeVisibilityState(
                    isVisible = true,
                    hasOpenTabs = false,
                    isTabSwitcherOpen = false,
                ),
                onEditCurrentUrl = {},
                onOpenTabs = {},
                onOpenNewTabSearch = {},
                onOpenPageOptions = {},
                onOpenSettings = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
