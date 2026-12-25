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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.data.BangShortcut
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.feature.browser.impl.SearchSheetState
import com.common.oops.feature.browser.impl.components.options.PageOptionsActionGrid
import com.common.oops.feature.browser.impl.components.search.SearchSheetSuggestionsContent
import com.common.oops.feature.browser.impl.components.search.rememberSearchInputController
import com.common.oops.feature.browser.impl.components.security.PageOptionsSheetContentMode
import com.common.oops.feature.browser.impl.components.security.SiteSettingsSheetContent
import com.common.oops.feature.browser.impl.components.security.SiteSettingsUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Page Options Bottom Sheet opened via the bottom bar's right Arrow button or upward swipe.
 * Displays an interactive [SearchInputPill] (with Back, Forward, centered URL, Copy Link, and
 * Reload/Stop) that morphs in place into live URL/search suggestions when tapped, above direct
 * page actions (Bookmark, Find in Page, Share, Desktop Site) and browser shortcuts.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PageOptionsBottomSheet(
    session: ActiveTabNavigationState,
    progressStateFlow: StateFlow<ActiveTabProgressState>,
    hasActivePage: Boolean,
    isCurrentPageBookmarked: Boolean,
    onDismiss: () -> Unit,
    onGoBack: () -> Unit,
    onGoForward: () -> Unit,
    onEditCurrentUrl: () -> Unit,
    onCopyLink: () -> Unit,
    onReloadOrStop: () -> Unit,
    onToggleBookmark: () -> Unit,
    onFindInPage: () -> Unit,
    onShareLink: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onNewPrivateTab: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenBookmarks: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
    isSiteSettingsOpen: Boolean = false,
    siteSettingsState: SiteSettingsUiState? = null,
    onOpenSiteSettings: () -> Unit = {},
    onCloseSiteSettings: () -> Unit = {},
    onToggleTrackingProtection: (exempt: Boolean) -> Unit = {},
    onToggleCookieBannerException: (exempt: Boolean) -> Unit = {},
    onToggleBlockAds: (enabled: Boolean) -> Unit = {},
    onToggleForceDarkTheme: (enabled: Boolean) -> Unit = {},
    onClearSiteData: () -> Unit = {},
    onZoomIn: () -> Unit = {},
    onZoomOut: () -> Unit = {},
    onResetZoom: () -> Unit = {},
    editSheetState: SearchSheetState? = null,
    onQueryChanged: (String) -> Unit = {},
    onClearQuery: () -> Unit = {},
    onSubmitUrlOrSearch: (String) -> Unit = {},
    onHistoryItemClick: (HistoryEntry) -> Unit = {},
    onDeleteHistoryItem: (HistoryEntry) -> Unit = {},
    onBookmarkClick: (BookmarkItem) -> Unit = {},
    onSelectSearchSuggestion: (String) -> Unit = onSubmitUrlOrSearch,
    onDeleteRecentSearch: (String) -> Unit = {},
    onOpenClipboardLink: (String) -> Unit = onSelectSearchSuggestion,
    onSelectBangSuggestion: (BangShortcut) -> Unit = {},
    onClearActiveBang: () -> Unit = {},
    onTogglePrivateMode: () -> Unit = {},
    exitMode: SheetExitMode? = null,
    onExitAnimationFinished: () -> Unit = {},
    onCommitNavigation: (() -> Unit)? = null,
) {
    var lastEditSheetState by remember { mutableStateOf(editSheetState) }
    SideEffect {
        if (editSheetState != null && lastEditSheetState !== editSheetState) {
            lastEditSheetState = editSheetState
        }
    }
    val isEditing = editSheetState != null || (exitMode == SheetExitMode.COMMIT && lastEditSheetState != null)
    val activeEditSheet = editSheetState ?: lastEditSheetState
    val displayUrl = remember(hasActivePage, session.url) {
        if (hasActivePage) OopsUrlUtils.extractDisplayHost(session.url) else ""
    }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isInspectionMode = LocalInspectionMode.current

    val inputController = rememberSearchInputController(
        sessionKey = "page-options",
        initialQuery = if (isEditing && activeEditSheet != null) activeEditSheet.query else displayUrl,
        selectAllOnInit = isEditing,
        syncedQuery = activeEditSheet?.query ?: displayUrl,
        urlAutocomplete = activeEditSheet?.urlAutocomplete,
        enabled = isEditing && exitMode == null,
        onQueryChanged = onQueryChanged,
        onClearQuery = onClearQuery,
        activeBangKey = activeEditSheet?.activeBang?.trigger,
    )

    LaunchedEffect(isEditing, exitMode) {
        if (editSheetState != null && exitMode == null) {
            inputController.resetText(editSheetState.query, selectAll = true)
            if (!isInspectionMode) {
                delay(160)
                focusRequester.requestFocus()
                keyboardController?.show()
            }
        }
    }

    LaunchedEffect(isEditing, displayUrl, exitMode) {
        if (!isEditing && exitMode == null) {
            inputController.resetText(displayUrl, selectAll = false)
        }
    }

    val dispatchCommit: (action: () -> Unit) -> Unit = remember(keyboardController, focusManager, onCommitNavigation) {
        { action ->
            keyboardController?.hide()
            focusManager.clearFocus()
            onCommitNavigation?.invoke()
            action()
        }
    }

    val pillPinScale = remember { Animatable(1f) }
    var previousBookmarked by remember { mutableStateOf(isCurrentPageBookmarked) }
    val pinPulseSpec = OopsMotion.expressive.fastSpatialSpec<Float>()

    LaunchedEffect(isCurrentPageBookmarked) {
        if (isCurrentPageBookmarked && !previousBookmarked) {
            pillPinScale.animateTo(
                targetValue = 1.045f,
                animationSpec = pinPulseSpec,
            )
            pillPinScale.animateTo(
                targetValue = 1f,
                animationSpec = pinPulseSpec,
            )
        }
        previousBookmarked = isCurrentPageBookmarked
    }

    val isLoading by progressStateFlow.collectSliceWithLifecycle { it.isLoading }
    val contentMode = when {
        isEditing -> PageOptionsSheetContentMode.SearchEdit
        isSiteSettingsOpen && siteSettingsState != null -> PageOptionsSheetContentMode.SiteSettings
        else -> PageOptionsSheetContentMode.Options
    }

    val isPrivate = activeEditSheet?.isPrivate ?: session.isPrivate
    DockedBrowserModalSheet(
        onDismiss = onDismiss,
        containerColor = if (isPrivate) {
            MaterialTheme.colorScheme.surfaceDim
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        fillMaxHeightFraction = if (contentMode == PageOptionsSheetContentMode.SearchEdit) 0.7f else null,
        exitMode = exitMode,
        onExitAnimationFinished = onExitAnimationFinished,
        modifier = modifier,
    ) {
        val siteSettingsBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
        NavigationBackHandler(
            state = siteSettingsBackState,
            isBackEnabled = contentMode == PageOptionsSheetContentMode.SiteSettings && exitMode == null,
            onBackCompleted = onCloseSiteSettings,
        )

        val spatialSpec = OopsMotion.expressive.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
        val effectsSpec = OopsMotion.expressive.fastEffectsSpec<Float>()
        val sizeSpec = OopsMotion.expressive.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()

        AnimatedContent(
            targetState = contentMode == PageOptionsSheetContentMode.SiteSettings,
            transitionSpec = {
                if (targetState) {
                    (slideInVertically(animationSpec = spatialSpec) { it / 8 } + fadeIn(animationSpec = effectsSpec))
                        .togetherWith(slideOutVertically(animationSpec = spatialSpec) { -it / 12 } + fadeOut(animationSpec = effectsSpec))
                } else {
                    (slideInVertically(animationSpec = spatialSpec) { -it / 12 } + fadeIn(animationSpec = effectsSpec))
                        .togetherWith(slideOutVertically(animationSpec = spatialSpec) { it / 8 } + fadeOut(animationSpec = effectsSpec))
                }.using(
                    SizeTransform(
                        clip = true,
                        sizeAnimationSpec = { _, _ -> sizeSpec },
                    ),
                )
            },
            label = "PageOptionsToSiteSettings",
            modifier = if (contentMode == PageOptionsSheetContentMode.SearchEdit) {
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            } else {
                Modifier.fillMaxWidth()
            },
        ) { showSiteSettings ->
            if (showSiteSettings && siteSettingsState != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SiteSettingsSheetContent(
                        uiState = siteSettingsState,
                        onToggleTrackingProtection = onToggleTrackingProtection,
                        onToggleCookieBannerException = onToggleCookieBannerException,
                        onToggleBlockAds = onToggleBlockAds,
                        onToggleForceDarkTheme = onToggleForceDarkTheme,
                        onClearSiteData = onClearSiteData,
                        onOpenSettings = {
                            onCloseSiteSettings()
                            onOpenSettings()
                        },
                    )
                }
            } else {
                Column(
                    modifier = if (isEditing) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                ) {
                    SearchInputPill(
                        state = inputController.textFieldState,
                        isPrivate = activeEditSheet?.isPrivate ?: session.isPrivate,
                        canTogglePrivate = activeEditSheet?.canTogglePrivate ?: true,
                        focusRequester = focusRequester,
                        onClearQuery = inputController::clear,
                        onTogglePrivateMode = onTogglePrivateMode,
                        onSubmit = {
                            val raw = inputController.submissionText()
                            if (raw.isNotBlank() || activeEditSheet?.activeBang != null) {
                                dispatchCommit { onSubmitUrlOrSearch(raw) }
                            }
                        },
                        isEditing = isEditing,
                        completionInput = inputController.completionInput,
                        completionSuffix = inputController.completionSuffix,
                        activeBang = if (isEditing) activeEditSheet?.activeBang else null,
                        onClearActiveBang = onClearActiveBang,
                        pageActions = PageOptionsPillActions(
                            canGoBack = hasActivePage && session.canGoBack,
                            canGoForward = hasActivePage && session.canGoForward,
                            canCopyAndReload = hasActivePage,
                            isLoading = isLoading,
                            onGoBack = onGoBack,
                            onGoForward = onGoForward,
                            onCopyLink = onCopyLink,
                            onReloadOrStop = onReloadOrStop,
                            onEnterEditMode = onEditCurrentUrl,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 16.dp,
                                top = 16.dp,
                                end = 16.dp,
                                bottom = 10.dp,
                            )
                            .graphicsLayer {
                                scaleX = pillPinScale.value
                                scaleY = pillPinScale.value
                            },
                    )
                    val resolvedSheetState = activeEditSheet
                    if (isEditing && resolvedSheetState != null) {
                        SearchSheetSuggestionsContent(
                            state = resolvedSheetState,
                            textFieldTextProvider = { inputController.displayText },
                            onSubmit = { raw ->
                                val resolved = inputController.submissionText(raw)
                                if (resolved.isNotBlank() || resolvedSheetState.activeBang != null) {
                                    dispatchCommit { onSubmitUrlOrSearch(resolved) }
                                }
                            },
                            onHistoryItemClick = { entry ->
                                if (entry.url.isNotBlank()) {
                                    dispatchCommit { onHistoryItemClick(entry) }
                                }
                            },
                            onDeleteHistoryItem = onDeleteHistoryItem,
                            onBookmarkClick = { bookmark ->
                                if (bookmark.url.isNotBlank()) {
                                    dispatchCommit { onBookmarkClick(bookmark) }
                                }
                            },
                            onSelectSearchSuggestion = { query ->
                                if (query.isNotBlank()) {
                                    dispatchCommit { onSelectSearchSuggestion(query) }
                                }
                            },
                            onDeleteRecentSearch = onDeleteRecentSearch,
                            onOpenClipboardLink = { url ->
                                if (url.isNotBlank()) {
                                    dispatchCommit { onOpenClipboardLink(url) }
                                }
                            },
                            onSelectBangSuggestion = onSelectBangSuggestion,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clipToBounds(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            PageOptionsActionGrid(
                                session = session,
                                hasActivePage = hasActivePage,
                                isCurrentPageBookmarked = isCurrentPageBookmarked,
                                onToggleBookmark = onToggleBookmark,
                                onFindInPage = onFindInPage,
                                onShareLink = onShareLink,
                                onZoomOut = onZoomOut,
                                onZoomIn = onZoomIn,
                                onResetZoom = onResetZoom,
                                onToggleDesktopMode = onToggleDesktopMode,
                                onOpenSiteSettings = onOpenSiteSettings,
                                onOpenDownloads = onOpenDownloads,
                                blockedTrackerCount = siteSettingsState?.securityInfo?.blockedTrackerCount,
                            )
                        }
                    }
                }
            }
        }
    }
}

@ThemePreviews
@Composable
private fun PageOptionsBottomSheetPreview() {
    OopsTheme {
        val previewProgressState = remember {
            MutableStateFlow(ActiveTabProgressState(isLoading = false))
        }
        PageOptionsBottomSheet(
            session = ActiveTabNavigationState(
                url = "https://developer.android.com/jetpack/compose",
                title = "Jetpack Compose",
                canGoBack = true,
                canGoForward = false,
                isSecure = true,
                isDesktopMode = false,
            ),
            progressStateFlow = previewProgressState,
            hasActivePage = true,
            isCurrentPageBookmarked = false,
            onDismiss = {},
            onGoBack = {},
            onGoForward = {},
            onEditCurrentUrl = {},
            onCopyLink = {},
            onReloadOrStop = {},
            onToggleBookmark = {},
            onFindInPage = {},
            onShareLink = {},
            onToggleDesktopMode = {},
            onOpenDownloads = {},
        )
    }
}
