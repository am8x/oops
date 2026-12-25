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

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FlexibleBottomAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.ui.rememberOopsChromeHaptics
import com.common.oops.feature.browser.impl.R
import com.common.oops.feature.browser.impl.components.chrome.PillGestureDecision
import com.common.oops.feature.browser.impl.components.chrome.PillGesturePolicy
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots
import com.common.oops.feature.browser.impl.components.chrome.StackedTabPreviewsButton
import com.common.oops.feature.browser.impl.components.chrome.TabSwipeController
import com.common.oops.feature.browser.impl.components.chrome.tabSwipeToSwitchTabs
import kotlinx.coroutines.flow.StateFlow

/** Maximum height of the compact browser bottom bar (`<= 64.dp`). */
val BrowserBottomBarHeight = 64.dp

/**
 * Resting visual configurations of the persistent floating bottom bar.
 */
enum class FloatingBottomChromeMode {
    BROWSER,
    TWO_BUTTON_OVERVIEW,
}

/**
 * Shared state driving [com.common.oops.feature.browser.impl.components.chrome.PersistentBrowserBottomChrome] across `BrowserNavKey` and `TabsNavKey`.
 */
@Immutable
data class BrowserChromeVisibilityState(
    val isVisible: Boolean = false,
    val hasOpenTabs: Boolean = false,
    val isTabSwitcherOpen: Boolean = false,
    val isPrivate: Boolean = false,
    val activeTabCount: Int = 0,
    val tabPreviews: List<TabSummary> = emptyList(),
    val stackedPreviewSlots: StackedPreviewSlots? = null,
    val currentUrl: String = "",
    val addressBarDisplayText: String = "",
    val addressBarFaviconUrl: String? = null,
    val addressBarSearchEngineId: SearchEngineId? = null,
    val isAddressBarSearchQuery: Boolean = false,
) {
    val mode: FloatingBottomChromeMode
        get() = if (isTabSwitcherOpen || !hasOpenTabs) {
            FloatingBottomChromeMode.TWO_BUTTON_OVERVIEW
        } else {
            FloatingBottomChromeMode.BROWSER
        }

    val isTwoButtonMode: Boolean
        get() = mode == FloatingBottomChromeMode.TWO_BUTTON_OVERVIEW
}

internal val DockedBarHorizontalPadding = 36.dp
private val TopOutlineHairlineWidth = 0.75.dp
private val TopInnerHighlightHeight = 1.5.dp
internal val DockedPlusButtonWidth = 80.dp
internal val DockedPlusButtonHeight = 46.dp
private const val DOCKED_PLUS_CONTAINER_ALPHA = 0.72f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserBottomBar(
    activeTabCount: Int,
    tabPreviews: List<TabSummary>,
    stackedPreviewSlots: StackedPreviewSlots? = null,
    currentUrl: String = "",
    isPrivate: Boolean = false,
    addressBarDisplayText: String = "",
    addressBarFaviconUrl: String? = null,
    addressBarSearchEngineId: SearchEngineId? = null,
    isAddressBarSearchQuery: Boolean = false,
    progressStateFlow: StateFlow<ActiveTabProgressState>? = null,
    onEditCurrentUrl: () -> Unit = {},
    onOpenTabs: () -> Unit,
    onOpenNewTabSearch: () -> Unit,
    onOpenPageOptions: () -> Unit,
    swipeController: TabSwipeController? = null,
    modifier: Modifier = Modifier,
    scrollBehavior: BottomAppBarScrollBehavior? = null,
) {
    DockedBrowserBottomBar(
        activeTabCount = activeTabCount,
        tabPreviews = tabPreviews,
        stackedPreviewSlots = stackedPreviewSlots,
        isPrivate = isPrivate,
        onOpenTabs = onOpenTabs,
        onOpenNewTabSearch = onOpenNewTabSearch,
        onOpenPageOptions = onOpenPageOptions,
        swipeController = swipeController,
        scrollBehavior = scrollBehavior,
        progressStateFlow = progressStateFlow,
        modifier = modifier,
    )
}

/**
 * Full-width docked Material 3 Expressive [FlexibleBottomAppBar] with three balanced controls:
 * - Left: stacked tab preview cards button (`[onOpenTabs]`)
 * - Center: wide pill `FilledTonalIconButton` with `+` (`[onOpenNewTabSearch]`)
 * - Right: chevron-up `IconButton` for page options (`[onOpenPageOptions]`)
 *
 * Uses Material 3 [BottomAppBarDefaults] tokens for container color, arrangement, height, and
 * window insets, and draws a subtle top hairline outline and inner sheen on the top edge.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DockedBrowserBottomBar(
    activeTabCount: Int,
    tabPreviews: List<TabSummary>,
    stackedPreviewSlots: StackedPreviewSlots? = null,
    isPrivate: Boolean,
    onOpenTabs: () -> Unit,
    onOpenNewTabSearch: () -> Unit,
    onOpenPageOptions: () -> Unit,
    modifier: Modifier = Modifier,
    scrollBehavior: BottomAppBarScrollBehavior? = null,
    swipeController: TabSwipeController? = null,
    controlsEnabled: Boolean = true,
    showCenterPlusButton: Boolean = true,
    stackedCardsScaleProvider: () -> Float = { 1f },
    stackedCardsAlphaProvider: () -> Float = { 1f },
    progressStateFlow: StateFlow<ActiveTabProgressState>? = null,
) {
    val cs = MaterialTheme.colorScheme
    val chromeHaptics = rememberOopsChromeHaptics()
    val containerColor = BottomAppBarDefaults.containerColor
    val isDarkContainer = containerColor.luminance() < 0.5f
    val topHairlineColor = cs.outlineVariant.copy(alpha = if (isDarkContainer) 0.35f else 0.55f)
    val topInnerHighlightColor = if (isDarkContainer) {
        cs.onSurface.copy(alpha = 0.04f)
    } else {
        cs.surfaceContainerLowest.copy(alpha = 0.72f)
    }
    val pageOptionsDescription = stringResource(R.string.feature_browser_impl_page_options_button)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .tabSwipeToSwitchTabs(
                controller = swipeController,
                enabled = controlsEnabled,
            ),
    ) {
        FlexibleBottomAppBar(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithCache {
                    val hairlinePx = TopOutlineHairlineWidth.toPx()
                    val innerHighlightPx = TopInnerHighlightHeight.toPx()
                    onDrawWithContent {
                        drawContent()
                        drawRect(
                            color = topHairlineColor,
                            topLeft = Offset.Zero,
                            size = Size(size.width, hairlinePx),
                        )
                        drawRect(
                            color = topInnerHighlightColor,
                            topLeft = Offset(0f, hairlinePx),
                            size = Size(size.width, innerHighlightPx),
                        )
                    }
                },
            containerColor = containerColor,
            contentColor = cs.onSurface,
            contentPadding = PaddingValues(horizontal = DockedBarHorizontalPadding),
            horizontalArrangement = BottomAppBarDefaults.FlexibleHorizontalArrangement,
            expandedHeight = BottomAppBarDefaults.FlexibleBottomAppBarHeight,
            windowInsets = BottomAppBarDefaults.windowInsets,
            scrollBehavior = scrollBehavior,
        ) {
            StackedTabPreviewsButton(
                tabPreviews = tabPreviews,
                stackedPreviewSlots = stackedPreviewSlots,
                totalCount = activeTabCount.coerceAtLeast(tabPreviews.size),
                isPrivate = isPrivate,
                enabled = controlsEnabled,
                showContainerBackground = false,
                swipeController = if (controlsEnabled) swipeController else null,
                cardsScaleProvider = stackedCardsScaleProvider,
                cardsAlphaProvider = stackedCardsAlphaProvider,
                onClick = {
                    chromeHaptics.performTabsSwitcherClick()
                    onOpenTabs()
                },
            )

            if (showCenterPlusButton) {
                DockedCenterPlusButton(
                    onClick = onOpenNewTabSearch,
                    enabled = controlsEnabled,
                    onOpenPageOptions = onOpenPageOptions,
                )
            } else {
                Spacer(
                    modifier = Modifier.size(
                        width = DockedPlusButtonWidth,
                        height = DockedPlusButtonHeight,
                    ),
                )
            }

            IconButton(
                onClick = {
                    chromeHaptics.performSecondaryActionClick()
                    onOpenPageOptions()
                },
                enabled = controlsEnabled,
                modifier = Modifier
                    .size(
                        IconButtonDefaults.mediumContainerSize(
                            IconButtonDefaults.IconButtonWidthOption.Uniform,
                        ),
                    )
                    .semantics { contentDescription = pageOptionsDescription },
                shape = IconButtonDefaults.mediumRoundShape,
            ) {
                Icon(
                    painter = painterResource(OopsIcons.ChevronUp),
                    contentDescription = null,
                    modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
                )
            }
        }

        if (progressStateFlow != null) {
            BrowserLoadingBar(
                progressStateFlow = progressStateFlow,
                isPrivate = isPrivate,
                enabled = controlsEnabled,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
            )
        }
    }
}

/**
 * Shared wide pill `FilledTonalIconButton` with `+` for both the docked browser bar and the
 * two-button overview chrome, keeping the center action stationary across transitions.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DockedCenterPlusButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onOpenPageOptions: (() -> Unit)? = null,
) {
    val chromeHaptics = rememberOopsChromeHaptics()
    val newTabDescription = stringResource(R.string.feature_browser_impl_new_tab_search_button)
    val density = LocalDensity.current
    val viewConfiguration = LocalViewConfiguration.current
    val thresholds = remember(density, viewConfiguration.touchSlop) {
        PillGesturePolicy.thresholds(
            density = density,
            touchSlopPx = viewConfiguration.touchSlop,
        )
    }

    FilledTonalIconButton(
        onClick = {
            chromeHaptics.performPrimaryPlusClick()
            onClick()
        },
        enabled = enabled,
        modifier = modifier
            .size(width = DockedPlusButtonWidth, height = DockedPlusButtonHeight)
            .pointerInput(enabled, onOpenPageOptions, thresholds) {
                if (!enabled) return@pointerInput
                var totalDx = 0f
                var totalDy = 0f
                var triggered = false
                detectDragGestures(
                    onDragStart = {
                        totalDx = 0f
                        totalDy = 0f
                        triggered = false
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        totalDx += dragAmount.x
                        totalDy += dragAmount.y
                        if (!triggered) {
                            when (
                                val decision = PillGesturePolicy.decide(
                                    totalDxPx = totalDx,
                                    totalDyPx = totalDy,
                                    thresholds = thresholds,
                                )
                            ) {
                                PillGestureDecision.OpenPageOptions -> {
                                    triggered = true
                                    onOpenPageOptions?.invoke()
                                }

                                PillGestureDecision.None -> Unit
                            }
                        }
                    },
                )
            }
            .semantics { contentDescription = newTabDescription },
        shape = IconButtonDefaults.mediumRoundShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(
                alpha = DOCKED_PLUS_CONTAINER_ALPHA,
            ),
        ),
    ) {
        Icon(
            painter = painterResource(OopsIcons.Add),
            contentDescription = null,
            modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun BrowserBottomBarEmptyPreview() {
    OopsTheme {
        BrowserBottomBar(
            activeTabCount = 0,
            tabPreviews = emptyList(),
            currentUrl = "",
            isPrivate = false,
            onEditCurrentUrl = {},
            onOpenTabs = {},
            onOpenNewTabSearch = {},
            onOpenPageOptions = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun BrowserBottomBarSingleTabPreview() {
    OopsTheme {
        BrowserBottomBar(
            activeTabCount = 1,
            tabPreviews = listOf(
                TabSummary(
                    id = "t1",
                    url = "https://kotlinlang.org",
                    title = "Kotlin",
                    createdAtEpochMs = 1_700_000_000_000L,
                    lastAccessedAtEpochMs = 1_700_000_000_000L,
                ),
            ),
            currentUrl = "https://kotlinlang.org/docs/home.html",
            isPrivate = false,
            onEditCurrentUrl = {},
            onOpenTabs = {},
            onOpenNewTabSearch = {},
            onOpenPageOptions = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun BrowserBottomBarMultipleTabsPreview() {
    OopsTheme {
        BrowserBottomBar(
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
                    url = "https://developer.android.com/compose",
                    title = "Compose",
                    createdAtEpochMs = 1_700_000_001_000L,
                    lastAccessedAtEpochMs = 1_700_000_001_000L,
                ),
            ),
            currentUrl = "https://developer.android.com/compose",
            isPrivate = false,
            onEditCurrentUrl = {},
            onOpenTabs = {},
            onOpenNewTabSearch = {},
            onOpenPageOptions = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun BrowserBottomBarPrivatePreview() {
    OopsTheme {
        BrowserBottomBar(
            activeTabCount = 2,
            tabPreviews = listOf(
                TabSummary(
                    id = "p1",
                    url = "https://duckduckgo.com",
                    title = "DuckDuckGo",
                    createdAtEpochMs = 1_700_000_000_000L,
                    lastAccessedAtEpochMs = 1_700_000_000_000L,
                    isPrivate = true,
                ),
                TabSummary(
                    id = "p2",
                    url = "https://wikipedia.org",
                    title = "Wikipedia",
                    createdAtEpochMs = 1_700_000_001_000L,
                    lastAccessedAtEpochMs = 1_700_000_001_000L,
                    isPrivate = true,
                ),
            ),
            currentUrl = "https://wikipedia.org/wiki/Mozilla",
            isPrivate = true,
            onEditCurrentUrl = {},
            onOpenTabs = {},
            onOpenNewTabSearch = {},
            onOpenPageOptions = {},
        )
    }
}
