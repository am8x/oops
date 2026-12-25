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

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.ui.ClipboardFeedbackPolicy
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.search.FaviconImageRequests
import com.common.oops.feature.browser.impl.BrowserUiState
import com.common.oops.feature.browser.impl.BrowserViewModel
import com.common.oops.feature.browser.impl.ExternalAppLinkHandler
import com.common.oops.feature.browser.impl.R
import com.common.oops.feature.browser.impl.components.chrome.BrowserTabSwipePreviewLayer
import com.common.oops.feature.browser.impl.components.chrome.PersistentBrowserBottomChrome
import com.common.oops.feature.browser.impl.components.chrome.rememberTabSwipeController
import com.common.oops.feature.browser.impl.components.contextmenu.WebContextMenuAction
import com.common.oops.feature.browser.impl.components.contextmenu.WebContextMenuPopup
import com.common.oops.feature.browser.impl.components.contextmenu.resolvedDisplayLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Maximum time to keep the swipe card covering a loading destination tab. */
private const val SWIPE_SELECTION_READY_TIMEOUT_MS = 4_000L

/** Settle time after the live destination is ready so its first frame lands before reveal. */
private const val SWIPE_SELECTION_SETTLE_DELAY_MS = 80L

/**
 * Root-level persistent bottom chrome, [SearchCommitTransitionVeil], [NewTabSearchBottomSheet],
 * and [PageOptionsBottomSheet] host shared across `BrowserNavKey` and `TabsNavKey`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BrowserPersistentChromeHost(
    viewModel: BrowserViewModel,
    isBrowserRoute: Boolean,
    isTabSwitcherOpen: Boolean,
    scrollBehavior: BottomAppBarScrollBehavior?,
    onOpenTabs: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchivedTabs: () -> Unit,
    onDismissTabSwitcherIfOpen: () -> Unit,
    onSearchCommitActiveChanged: (Boolean) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenBookmarks: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenUrlInNewTab: (String) -> Unit = {},
    onShowSnackbar: suspend (String) -> Unit = {},
    isColdLaunchSearchGlowActive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val coreState by viewModel.coreUiState.collectAsStateWithLifecycle()
    val isChromeVisible = (isBrowserRoute || isTabSwitcherOpen) && !coreState.session.isFullscreen
    val isFindInPageVisible = isBrowserRoute && !coreState.session.isFullscreen && coreState.session.findInPage.isActive
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val contextMenuTarget by viewModel.contextMenuCoordinator.contextMenuRequest.collectAsStateWithLifecycle()
    val downloadStartedMessage = stringResource(R.string.feature_browser_impl_download_started)
    var pendingContextMenuDownload by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        val action = pendingContextMenuDownload
        pendingContextMenuDownload = null
        action?.invoke()
    }
    val startContextMenuDownload: (String, Boolean) -> Unit = { url, isPrivate ->
        val launchDownload: () -> Unit = {
            viewModel.contextMenuCoordinator.downloadUrl(url, isPrivate)
            scope.launch { onShowSnackbar(downloadStartedMessage) }
            Unit
        }
        val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            pendingContextMenuDownload = launchDownload
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchDownload()
        }
    }
    var isPreparingTabsTransition by remember { mutableStateOf(false) }
    val swipeController = rememberTabSwipeController(
        resolveAdjacentTab = viewModel::resolveAdjacentTabForSwipe,
        onCommitTab = viewModel::onSelectTabForSwipe,
    )
    val tabSwipeEnabled = isBrowserRoute &&
        !isTabSwitcherOpen &&
        coreState.swipeAddressBarToSwitchTabsEnabled &&
        coreState.hasOpenTabs &&
        coreState.activeTabCount > 1 &&
        !coreState.session.isFullscreen
    LaunchedEffect(tabSwipeEnabled) {
        if (!tabSwipeEnabled) swipeController.cancel()
    }
    DisposableEffect(swipeController) {
        onDispose { swipeController.cancel() }
    }
    val awaitingSwipeSelectionTabId = swipeController.awaitingSelectionTabId
    LaunchedEffect(coreState.selectedTabId, awaitingSwipeSelectionTabId) {
        val awaitingTabId = awaitingSwipeSelectionTabId ?: return@LaunchedEffect
        if (coreState.selectedTabId != awaitingTabId) return@LaunchedEffect
        // Keep the full-screen destination card covering the viewport until the selected tab's
        // live view has attached, finished loading, and painted beneath it. This prevents empty
        // canvas, loading skeleton, or previous-tab flashes when the swipe card hands off.
        // Give the selected tab's view attach and navigation-start events a couple of frames to
        // land while the destination card still covers the viewport, then wait until the live
        // tab has finished loading and painted beneath it.
        repeat(2) {
            withFrameNanos { }
        }
        withTimeoutOrNull(SWIPE_SELECTION_READY_TIMEOUT_MS) {
            viewModel.activeProgressState.first { progress ->
                progress.tabId == awaitingTabId &&
                    progress.hasPaintedFirstFrame &&
                    !progress.isLoading
            }
        }
        repeat(2) {
            withFrameNanos { }
        }
        delay(SWIPE_SELECTION_SETTLE_DELAY_MS)
        if (swipeController.awaitingSelectionTabId == awaitingTabId) {
            swipeController.notifySelectedTab(awaitingTabId)
        }
    }

    val faviconUrlsToPrefetch = remember(coreState.tabPreviews, coreState.addressBarFaviconUrl) {
        buildList {
            coreState.addressBarFaviconUrl?.takeIf { it.isNotBlank() }?.let(::add)
            for (tab in coreState.tabPreviews) {
                val resolved = tab.faviconUrl?.takeIf { it.isNotBlank() }
                    ?: OopsUrlUtils.deriveDefaultFaviconUrl(tab.url)
                if (!resolved.isNullOrBlank()) add(resolved)
            }
        }
    }
    LaunchedEffect(faviconUrlsToPrefetch, context) {
        if (faviconUrlsToPrefetch.isNotEmpty()) {
            FaviconImageRequests.prefetchFavicons(context, faviconUrlsToPrefetch)
        }
    }

    val commitCoordinator = rememberSearchCommitTransitionCoordinator()
    DisposableEffect(commitCoordinator, onSearchCommitActiveChanged) {
        onDispose {
            onSearchCommitActiveChanged(false)
        }
    }
    var lastReportedVeilActive by remember { mutableStateOf<Boolean?>(null) }
    val currentVeilActive = commitCoordinator.isVeilActive
    SideEffect {
        if (lastReportedVeilActive != currentVeilActive) {
            lastReportedVeilActive = currentVeilActive
            onSearchCommitActiveChanged(currentVeilActive)
        }
    }
    SearchCommitTransitionEffect(
        coordinator = commitCoordinator,
        selectedTabId = coreState.selectedTabId,
        session = coreState.session,
        progressStateFlow = viewModel.activeProgressState,
    )

    SideEffect {
        if (!isTabSwitcherOpen && isPreparingTabsTransition) {
            isPreparingTabsTransition = false
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        SearchCommitTransitionVeil(coordinator = commitCoordinator)

        BrowserTabSwipePreviewLayer(
            controller = swipeController,
            modifier = Modifier.fillMaxSize(),
        )

        PersistentBrowserBottomChrome(
            state = BrowserChromeVisibilityState(
                isVisible = isChromeVisible,
                hasOpenTabs = coreState.hasOpenTabs,
                isTabSwitcherOpen = isTabSwitcherOpen,
                isPrivate = coreState.session.isPrivate,
                activeTabCount = coreState.activeTabCount,
                tabPreviews = coreState.tabPreviews,
                stackedPreviewSlots = coreState.stackedPreviewSlots,
                currentUrl = coreState.session.url,
                addressBarDisplayText = coreState.addressBarDisplayText,
                addressBarFaviconUrl = coreState.addressBarFaviconUrl,
                addressBarSearchEngineId = coreState.addressBarSearchEngineId,
                isAddressBarSearchQuery = coreState.isAddressBarSearchQuery,
            ),
            onEditCurrentUrl = viewModel::onEditCurrentUrl,
            onOpenTabs = {
                if (!isPreparingTabsTransition && !isTabSwitcherOpen) {
                    isPreparingTabsTransition = true
                    scope.launch {
                        try {
                            viewModel.prepareTabsTransition()
                            onOpenTabs()
                        } finally {
                            isPreparingTabsTransition = false
                        }
                    }
                }
            },
            onOpenNewTabSearch = viewModel::onOpenNewTabSearch,
            onOpenPageOptions = viewModel::onOpenPageOptions,
            onOpenSettings = onOpenSettings,
            onOpenArchivedTabs = onOpenArchivedTabs,
            swipeController = swipeController.takeIf { tabSwipeEnabled },
            scrollBehavior = scrollBehavior,
            progressStateFlow = viewModel.activeProgressState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        val bottomChromeClearance = if (isChromeVisible) BrowserBottomBarHeight else 0.dp
        val imeInsets = WindowInsets.ime
        val navBarInsets = WindowInsets.navigationBars
        val findInPageInsets = remember(bottomChromeClearance, imeInsets, navBarInsets) {
            imeInsets.union(
                navBarInsets.add(WindowInsets(bottom = bottomChromeClearance)),
            )
        }
        val expressiveMotionScheme = OopsMotion.expressive
        AnimatedVisibility(
            visible = isFindInPageVisible,
            enter = slideInVertically(
                animationSpec = expressiveMotionScheme.fastSpatialSpec(),
                initialOffsetY = { it / 2 },
            ) + fadeIn(
                animationSpec = expressiveMotionScheme.fastEffectsSpec(),
            ),
            exit = slideOutVertically(
                animationSpec = expressiveMotionScheme.fastSpatialSpec(),
                targetOffsetY = { it / 2 },
            ) + fadeOut(
                animationSpec = expressiveMotionScheme.fastEffectsSpec(),
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(findInPageInsets),
        ) {
            FindInPageBar(
                state = coreState.session.findInPage,
                onQueryChanged = viewModel::onFindInPageQueryChanged,
                onFindPrevious = { viewModel.onFindNextInPage(forward = false) },
                onFindNext = { viewModel.onFindNextInPage(forward = true) },
                onClose = viewModel::onClearFindInPage,
            )
        }

        BrowserChromeOverlayLayerSlot(
            viewModel = viewModel,
            commitCoordinator = commitCoordinator,
            onSearchCommitActiveChanged = onSearchCommitActiveChanged,
            scrimColor = if (isColdLaunchSearchGlowActive) {
                Color.Black.copy(alpha = 0.24f)
            } else {
                BottomSheetDefaults.ScrimColor
            },
            onDismissTabSwitcherIfOpen = onDismissTabSwitcherIfOpen,
            onOpenHistory = onOpenHistory,
            onOpenBookmarks = onOpenBookmarks,
            onOpenDownloads = onOpenDownloads,
            onOpenSettings = onOpenSettings,
            onShowSnackbar = onShowSnackbar,
        )

        contextMenuTarget?.let { target ->
            val copiedUrlMessage = stringResource(R.string.feature_browser_impl_copied_url)
            val copiedImageMessage = stringResource(R.string.feature_browser_impl_copied_image)
            val copiedEmailMessage = stringResource(R.string.feature_browser_impl_copied_email_address)
            val candidate = remember(target.requestId, target.linkUrl, target.srcUrl) {
                target.resolvedDisplayLink()
            }
            val canOpenInExternalApp by produceState(
                initialValue = false,
                key1 = target.requestId,
                key2 = candidate,
            ) {
                value = if (candidate.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        ExternalAppLinkHandler.resolveTargetAppLabel(context, candidate) != null
                    }
                } else {
                    false
                }
            }
            WebContextMenuPopup(
                target = target,
                canOpenInExternalApp = canOpenInExternalApp,
                onDismiss = viewModel.contextMenuCoordinator::dismiss,
                onAction = { action ->
                    when (action) {
                        is WebContextMenuAction.OpenInNewTab ->
                            viewModel.contextMenuCoordinator.openInNewTab(action.url, isPrivate = false)

                        is WebContextMenuAction.OpenInPrivateTab ->
                            viewModel.contextMenuCoordinator.openInNewTab(action.url, isPrivate = true)

                        is WebContextMenuAction.CopyLink -> {
                            viewModel.contextMenuCoordinator.copyCleanUrl(action.url)
                            if (ClipboardFeedbackPolicy.shouldShowInAppConfirmation(Build.VERSION.SDK_INT)) {
                                scope.launch { onShowSnackbar(copiedUrlMessage) }
                            }
                        }

                        is WebContextMenuAction.ShareLink -> {
                            viewModel.contextMenuCoordinator.dismiss()
                            sharePageLink(context, target.linkText ?: target.titleOrAlt.orEmpty(), action.url)
                        }

                        is WebContextMenuAction.ShareImage -> {
                            viewModel.contextMenuCoordinator.dismiss()
                            sharePageLink(context, target.titleOrAlt.orEmpty(), action.imageUrl)
                        }

                        is WebContextMenuAction.OpenImageInNewTab ->
                            viewModel.contextMenuCoordinator.openInNewTab(action.imageUrl, isPrivate = target.isPrivate)

                        is WebContextMenuAction.CopyImage -> {
                            viewModel.contextMenuCoordinator.copyRawUrl(action.imageUrl, label = "Image URL")
                            if (ClipboardFeedbackPolicy.shouldShowInAppConfirmation(Build.VERSION.SDK_INT)) {
                                scope.launch { onShowSnackbar(copiedImageMessage) }
                            }
                        }

                        is WebContextMenuAction.SaveImage ->
                            startContextMenuDownload(action.imageUrl, target.isPrivate)

                        is WebContextMenuAction.SaveFileToDevice ->
                            startContextMenuDownload(action.mediaUrl, target.isPrivate)

                        is WebContextMenuAction.AddToContact -> {
                            viewModel.contextMenuCoordinator.dismiss()
                            addEmailToContact(context, action.email)
                        }

                        is WebContextMenuAction.ShareEmailAddress -> {
                            viewModel.contextMenuCoordinator.dismiss()
                            sharePageLink(context, title = "", url = action.email)
                        }

                        is WebContextMenuAction.CopyEmailAddress -> {
                            viewModel.contextMenuCoordinator.copyRawUrl(action.email, label = "Email")
                            if (ClipboardFeedbackPolicy.shouldShowInAppConfirmation(Build.VERSION.SDK_INT)) {
                                scope.launch { onShowSnackbar(copiedEmailMessage) }
                            }
                        }

                        is WebContextMenuAction.OpenInExternalApp -> {
                            viewModel.contextMenuCoordinator.dismiss()
                            ExternalAppLinkHandler.launchExternalApp(context, action.url)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun BrowserChromeOverlayLayerSlot(
    viewModel: BrowserViewModel,
    commitCoordinator: SearchCommitTransitionCoordinator,
    onSearchCommitActiveChanged: (Boolean) -> Unit,
    scrimColor: Color,
    onDismissTabSwitcherIfOpen: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowSnackbar: suspend (String) -> Unit,
) {
    val overlayState by viewModel.overlayUiState.collectAsStateWithLifecycle()
    var keepOverlayMountedForExit by remember { mutableStateOf(false) }
    val hasModalSheetOpen = overlayState.hasModalSheetOpen
    val shouldMountOverlay = hasModalSheetOpen || keepOverlayMountedForExit
    SideEffect {
        if (hasModalSheetOpen && !keepOverlayMountedForExit) {
            keepOverlayMountedForExit = true
        }
    }
    if (!shouldMountOverlay) return
    BrowserChromeOverlayLayerContent(
        viewModel = viewModel,
        commitCoordinator = commitCoordinator,
        onSearchCommitActiveChanged = onSearchCommitActiveChanged,
        scrimColor = scrimColor,
        onDismissTabSwitcherIfOpen = onDismissTabSwitcherIfOpen,
        onOpenHistory = onOpenHistory,
        onOpenBookmarks = onOpenBookmarks,
        onOpenDownloads = onOpenDownloads,
        onOpenSettings = onOpenSettings,
        onShowSnackbar = onShowSnackbar,
        onAllOverlayExitsFinished = {
            if (!overlayState.hasModalSheetOpen) {
                keepOverlayMountedForExit = false
            }
        },
    )
}

@Composable
private fun BrowserChromeOverlayLayerContent(
    viewModel: BrowserViewModel,
    commitCoordinator: SearchCommitTransitionCoordinator,
    onSearchCommitActiveChanged: (Boolean) -> Unit,
    scrimColor: Color,
    onDismissTabSwitcherIfOpen: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowSnackbar: suspend (String) -> Unit,
    onAllOverlayExitsFinished: () -> Unit,
) {
    val activeState = viewModel.uiState.collectAsStateWithLifecycle().value as? BrowserUiState.Active ?: return
    val isSiteSettingsOpen by viewModel.siteSecurityCoordinator.isSiteSettingsOpen.collectAsStateWithLifecycle()
    val siteSettingsState by viewModel.siteSecurityCoordinator.siteSettingsState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val copiedUrlMessage = stringResource(R.string.feature_browser_impl_copied_url)
    val siteDataClearedMessage = stringResource(R.string.feature_browser_impl_security_site_data_cleared)

    SearchCommitOverlayLayer(
        activeState = activeState,
        progressStateFlow = viewModel.activeProgressState,
        commitCoordinator = commitCoordinator,
        onCommitTransitionStarted = { onSearchCommitActiveChanged(true) },
        onOverlayExitFinished = onAllOverlayExitsFinished,
        scrimColor = scrimColor,
        onDismissSearchSheet = viewModel::onDismissSearchSheet,
        onSearchQueryChanged = viewModel::onSearchQueryChanged,
        onClearSearchQuery = viewModel::onClearSearchQuery,
        onToggleSearchPrivateMode = viewModel::onToggleSearchPrivateMode,
        onSubmitSearchInput = { rawInput ->
            if (rawInput.isNotBlank()) {
                onDismissTabSwitcherIfOpen()
            }
            viewModel.onSubmitSearchInput(rawInput)
        },
        onOpenHistoryItemFromSheet = { entry ->
            onDismissTabSwitcherIfOpen()
            viewModel.onOpenHistoryItemFromSheet(entry)
        },
        onDeleteHistoryItemFromSheet = viewModel::onDeleteHistoryItemFromSheet,
        onOpenBookmarkFromSheet = { bookmark ->
            onDismissTabSwitcherIfOpen()
            viewModel.onOpenBookmarkFromSheet(bookmark)
        },
        onSelectSearchSuggestion = { query ->
            if (query.isNotBlank()) {
                onDismissTabSwitcherIfOpen()
            }
            viewModel.onSelectSearchSuggestion(query)
        },
        onDeleteRecentSearch = viewModel::onDeleteRecentSearch,
        onOpenClipboardLink = { url ->
            if (url.isNotBlank()) {
                onDismissTabSwitcherIfOpen()
            }
            viewModel.onOpenClipboardLink(url)
        },
        onSelectBangSuggestion = viewModel::onSelectBangSuggestion,
        onClearActiveBang = viewModel::onClearActiveBang,
        onDismissPageOptions = viewModel::onDismissPageOptions,
        onGoBack = viewModel::onGoBack,
        onGoForward = viewModel::onGoForward,
        onEditCurrentUrl = viewModel::onStartPageOptionsUrlEdit,
        onCopyLink = {
            if (viewModel.onCopyCurrentUrl() &&
                ClipboardFeedbackPolicy.shouldShowInAppConfirmation(Build.VERSION.SDK_INT)
            ) {
                scope.launch { onShowSnackbar(copiedUrlMessage) }
            }
        },
        onReloadOrStop = viewModel::onReloadOrStop,
        onToggleBookmark = viewModel::onToggleBookmark,
        onFindInPage = viewModel::onStartFindInPage,
        onShareLink = {
            viewModel.onDismissPageOptions()
            val session = activeState.session
            if (session.url.isNotBlank()) {
                sharePageLink(context, session.title, session.url)
            }
        },
        onToggleDesktopMode = viewModel::onToggleDesktopMode,
        onNewPrivateTab = viewModel::onNewPrivateTab,
        onOpenHistory = {
            viewModel.onDismissPageOptions()
            onOpenHistory()
        },
        onOpenBookmarks = {
            viewModel.onDismissPageOptions()
            onOpenBookmarks()
        },
        onOpenDownloads = {
            viewModel.onDismissPageOptions()
            onOpenDownloads()
        },
        onOpenSettings = {
            viewModel.siteSecurityCoordinator.closeSiteSettings()
            viewModel.onDismissPageOptions()
            onOpenSettings()
        },
        isSiteSettingsOpen = isSiteSettingsOpen,
        siteSettingsState = siteSettingsState,
        onOpenSiteSettings = viewModel.siteSecurityCoordinator::openSiteSettings,
        onCloseSiteSettings = viewModel.siteSecurityCoordinator::closeSiteSettings,
        onToggleTrackingProtection = viewModel.siteSecurityCoordinator::toggleTrackingProtection,
        onToggleCookieBannerException = viewModel.siteSecurityCoordinator::toggleCookieBannerException,
        onToggleBlockAds = viewModel.siteSecurityCoordinator::toggleBlockAds,
        onToggleForceDarkTheme = viewModel.siteSecurityCoordinator::toggleForceDarkTheme,
        onClearSiteData = {
            viewModel.siteSecurityCoordinator.clearSiteData {
                scope.launch { onShowSnackbar(siteDataClearedMessage) }
            }
        },
        onZoomIn = viewModel::onZoomIn,
        onZoomOut = viewModel::onZoomOut,
        onResetZoom = viewModel::onResetZoom,
    )
}
