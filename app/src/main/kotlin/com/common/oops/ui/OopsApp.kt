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
package com.common.oops.ui

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.common.oops.BuildConfig
import com.common.oops.core.designsystem.component.LocalAtmosphereFlowController
import com.common.oops.core.designsystem.component.rememberAtmosphereFlowController
import com.common.oops.core.designsystem.theme.OopsBackground
import com.common.oops.core.navigation.toKeyedEntries
import com.common.oops.core.ui.LocalBrowserSharedTransitionScope
import com.common.oops.core.ui.LocalSuppressBrowserSharedTransition
import com.common.oops.core.ui.LocalTabThumbnailCache
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.TabThumbnailCache
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.feature.archive.api.ArchiveNavKey
import com.common.oops.feature.archive.api.navigateToArchive
import com.common.oops.feature.archive.impl.navigation.archiveEntry
import com.common.oops.feature.browser.api.BROWSER_BOTTOM_BAR_HEIGHT_DP
import com.common.oops.feature.browser.api.BrowserNavKey
import com.common.oops.feature.browser.api.PostSplashEntryMode
import com.common.oops.feature.browser.api.navigateToBrowser
import com.common.oops.feature.browser.impl.navigation.BrowserChromeOverlay
import com.common.oops.feature.browser.impl.navigation.browserEntry
import com.common.oops.feature.browser.impl.navigation.rememberBrowserChromeBridge
import com.common.oops.feature.downloads.api.DownloadsNavKey
import com.common.oops.feature.downloads.api.navigateToDownloads
import com.common.oops.feature.downloads.impl.navigation.downloadsEntry
import com.common.oops.feature.onboarding.api.OnboardingNavKey
import com.common.oops.feature.onboarding.impl.navigation.onboardingEntry
import com.common.oops.feature.settings.api.AppLinksConfig
import com.common.oops.feature.settings.api.SettingsDestinationNavKey
import com.common.oops.feature.settings.api.navigateToSettings
import com.common.oops.feature.settings.impl.navigation.settingsEntries
import com.common.oops.feature.tabs.api.TabsNavKey
import com.common.oops.feature.tabs.api.navigateToTabs
import com.common.oops.feature.tabs.impl.navigation.tabsEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Returns `true` when startup state is loaded and the user has not completed or skipped
 * first-run onboarding yet.
 */
internal fun shouldShowOnboarding(
    isStartupLoaded: Boolean,
    hasCompletedOnboarding: Boolean,
): Boolean = isStartupLoaded && !hasCompletedOnboarding

/**
 * Resolves the one-shot post-splash launch transition mode on cold start.
 */
internal fun resolveColdLaunchEntryMode(
    hasConsumedColdLaunch: Boolean,
    hasExternalViewIntentOnLaunch: Boolean,
    isStartupLoaded: Boolean,
    autoOpenKeyboardOnLaunch: Boolean,
): PostSplashEntryMode? {
    if (hasConsumedColdLaunch || !isStartupLoaded) return null
    return when {
        hasExternalViewIntentOnLaunch -> PostSplashEntryMode.DIRECT_LANDING
        autoOpenKeyboardOnLaunch -> PostSplashEntryMode.AUTO_OPEN_SEARCH
        else -> PostSplashEntryMode.DIRECT_LANDING
    }
}

/**
 * Root Compose shell hosting Navigation 3 [NavDisplay] inside [SharedTransitionLayout] alongside
 * the persistent bottom chrome and shared new-tab search sheet overlay.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
fun OopsApp(
    appState: OopsAppState,
    modifier: Modifier = Modifier,
    tabThumbnailCache: TabThumbnailCache = LocalTabThumbnailCache.current,
    externalLinkOpenedEvents: Flow<Unit> = emptyFlow(),
    privateScreenshotAttemptEvents: Flow<Unit> = emptyFlow(),
    onPrivateSurfaceVisibilityChanged: (Boolean) -> Unit = {},
    isStartupLoaded: Boolean = false,
    hasCompletedOnboarding: Boolean = false,
    autoOpenKeyboardOnLaunch: Boolean = true,
    hasExternalViewIntentOnLaunch: Boolean = false,
    pendingExternalUrl: String? = null,
    onConsumePendingExternalUrl: () -> String? = { null },
    onOpenPendingExternalUrl: (String) -> Unit = {},
    onOpenUrlInNewTab: (String) -> Unit = {},
) {
    ReportDrawnWhen { isStartupLoaded }
    val appLinksConfig = remember {
        AppLinksConfig(
            termsPrivacyUrl = BuildConfig.TERMS_PRIVACY_URL,
            contactTeamEmail = BuildConfig.CONTACT_TEAM_EMAIL,
        )
    }
    OopsBackground(modifier = modifier) {
        if (!isStartupLoaded) return@OopsBackground
        val snackbarHostState = remember { SnackbarHostState() }
        val isOffline by appState.isOffline.collectAsStateWithLifecycle()
        val chromeBridge = rememberBrowserChromeBridge()
        val isOnboardingVisible = shouldShowOnboarding(
            isStartupLoaded = isStartupLoaded,
            hasCompletedOnboarding = hasCompletedOnboarding,
        )

        var hasConsumedColdLaunch by rememberSaveable { mutableStateOf(false) }
        var postSplashEntryMode by remember { mutableStateOf(PostSplashEntryMode.NONE) }

        val isFullscreen by chromeBridge.isFullscreen.collectAsStateWithLifecycle(initialValue = false)
        val scrollToHideEnabled by chromeBridge.scrollToHideToolbarEnabled.collectAsStateWithLifecycle(initialValue = true)
        val isSearchCommitActive by chromeBridge.isSearchCommitActive.collectAsStateWithLifecycle(initialValue = false)
        val hasOpenTabs by chromeBridge.hasOpenTabs.collectAsStateWithLifecycle(
            initialValue = chromeBridge.hasOpenTabsNow,
        )
        val isPrivateSheetOpen by chromeBridge.isPrivateSheetOpen.collectAsStateWithLifecycle(
            initialValue = chromeBridge.isPrivateSheetOpenNow,
        )
        val hasPrivateTabs by chromeBridge.hasPrivateTabs.collectAsStateWithLifecycle(
            initialValue = chromeBridge.hasPrivateTabsNow,
        )
        val isActiveTabPrivate by chromeBridge.isActiveTabPrivate.collectAsStateWithLifecycle(
            initialValue = chromeBridge.isActiveTabPrivateNow,
        )
        val animationsEnabled = rememberAreAnimationsEnabled()
        val atmosphereFlowController = rememberAtmosphereFlowController()
        val lifecycleOwner = LocalLifecycleOwner.current
        var isLifecycleResumed by remember(lifecycleOwner) {
            mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        val currentKey = appState.navigationState.currentKey
        LaunchedEffect(currentKey) {
            val current = snackbarHostState.currentSnackbarData ?: return@LaunchedEffect
            if (current.visuals.duration != SnackbarDuration.Indefinite) {
                current.dismiss()
            }
        }
        val isSettingsKey = currentKey is SettingsDestinationNavKey
        val isArchiveKey = currentKey == ArchiveNavKey
        val isOverlayKey = isSettingsKey || isArchiveKey
        val nonOverlayCurrentKey = appState.navigationState.currentSubStack
            .lastOrNull { it !is SettingsDestinationNavKey && it != ArchiveNavKey }
            ?: appState.navigationState.startKey
        val isBrowserRoute = nonOverlayCurrentKey == BrowserNavKey
        val isTabSwitcherRoute = nonOverlayCurrentKey == TabsNavKey
        val isSearchSheetOpen by chromeBridge.isSearchSheetOpen.collectAsStateWithLifecycle(initialValue = false)
        val isPageOptionsOpen by chromeBridge.isPageOptionsOpen.collectAsStateWithLifecycle(initialValue = false)
        val isModalSheetObscuringBackdrop = isSearchSheetOpen || isPageOptionsOpen
        val isAutoOpenSearchPending = postSplashEntryMode == PostSplashEntryMode.AUTO_OPEN_SEARCH
        val isAtmosphereActive = !isOnboardingVisible &&
            (isTabSwitcherRoute || (!hasOpenTabs && isBrowserRoute)) &&
            !isOverlayKey &&
            !isModalSheetObscuringBackdrop &&
            !isAutoOpenSearchPending &&
            isLifecycleResumed
        val isPrivateVisible = !isOnboardingVisible &&
            !isOverlayKey &&
            (
                (isBrowserRoute && (isPrivateSheetOpen || isActiveTabPrivate)) ||
                    (isTabSwitcherRoute && (isPrivateSheetOpen || hasPrivateTabs))
                )
        val exitScrollBehavior = BottomAppBarDefaults.exitAlwaysScrollBehavior()
        val bottomBarScrollBehavior = remember(scrollToHideEnabled, exitScrollBehavior) {
            if (scrollToHideEnabled) exitScrollBehavior else null
        }

        OopsAppSystemEffects(
            appState = appState,
            chromeBridge = chromeBridge,
            atmosphereFlowController = atmosphereFlowController,
            lifecycleOwner = lifecycleOwner,
            snackbarHostState = snackbarHostState,
            isStartupLoaded = isStartupLoaded,
            isOnboardingVisible = isOnboardingVisible,
            isBrowserRoute = isBrowserRoute,
            isFullscreen = isFullscreen,
            scrollToHideEnabled = scrollToHideEnabled,
            isOverlayKey = isOverlayKey,
            isSettingsOpen = isSettingsKey,
            isAtmosphereActive = isAtmosphereActive,
            reducedMotion = !animationsEnabled,
            isPrivateVisible = isPrivateVisible,
            isOffline = isOffline,
            autoOpenKeyboardOnLaunch = autoOpenKeyboardOnLaunch,
            hasExternalViewIntentOnLaunch = hasExternalViewIntentOnLaunch,
            pendingExternalUrl = pendingExternalUrl,
            hasConsumedColdLaunch = hasConsumedColdLaunch,
            postSplashEntryMode = postSplashEntryMode,
            bottomBarExitScrollBehavior = exitScrollBehavior,
            externalLinkOpenedEvents = externalLinkOpenedEvents,
            privateScreenshotAttemptEvents = privateScreenshotAttemptEvents,
            onConsumePendingExternalUrl = onConsumePendingExternalUrl,
            onOpenPendingExternalUrl = onOpenPendingExternalUrl,
            onColdLaunchConsumed = { mode ->
                hasConsumedColdLaunch = true
                postSplashEntryMode = mode
            },
            onPostSplashEntryModeChanged = { postSplashEntryMode = it },
            onLifecycleResumedChanged = { isLifecycleResumed = it },
            onPrivateSurfaceVisibilityChanged = onPrivateSurfaceVisibilityChanged,
        )

        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                val bottomClearance = if ((isBrowserRoute || isTabSwitcherRoute) && !isOverlayKey && !isFullscreen) {
                    BROWSER_BOTTOM_BAR_HEIGHT_DP.dp
                } else {
                    0.dp
                }
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .safeDrawingPadding()
                        .padding(bottom = bottomClearance),
                )
            },
        ) { padding ->
            SharedTransitionLayout(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                CompositionLocalProvider(
                    LocalBrowserSharedTransitionScope provides this,
                    LocalSuppressBrowserSharedTransition provides (isSearchCommitActive || chromeBridge.isSearchCommitActiveNow),
                    LocalAtmosphereFlowController provides atmosphereFlowController,
                    LocalTabThumbnailCache provides tabThumbnailCache,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val showSnackbar: suspend (String, String?) -> Boolean = remember(snackbarHostState) {
                            { message, actionLabel ->
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = message,
                                    actionLabel = actionLabel,
                                    withDismissAction = actionLabel != null,
                                    duration = SnackbarDuration.Short,
                                ) == SnackbarResult.ActionPerformed
                            }
                        }
                        val expressiveMotionScheme = OopsMotion.expressive
                        val standardMotionScheme = OopsMotion.standard
                        if (!isOnboardingVisible) {
                            val isDirectLanding = postSplashEntryMode == PostSplashEntryMode.DIRECT_LANDING
                            val entryProvider = remember(
                                appState,
                                showSnackbar,
                                bottomBarScrollBehavior,
                                isDirectLanding,
                                chromeBridge,
                                expressiveMotionScheme,
                                standardMotionScheme,
                            ) {
                                entryProvider<NavKey> {
                                    browserEntry(
                                        onOpenTabs = { appState.navigator.navigateToTabs() },
                                        onOpenSettings = { appState.navigator.navigateToSettings() },
                                        onShowSnackbar = showSnackbar,
                                        useExternalBottomChrome = true,
                                        bottomBarScrollBehavior = bottomBarScrollBehavior,
                                        postSplashEntryMode = if (isDirectLanding) {
                                            PostSplashEntryMode.DIRECT_LANDING
                                        } else {
                                            PostSplashEntryMode.NONE
                                        },
                                        onPostSplashEntryFinished = {
                                            if (postSplashEntryMode == PostSplashEntryMode.DIRECT_LANDING) {
                                                postSplashEntryMode = PostSplashEntryMode.NONE
                                            }
                                        },
                                        chromeBridge = chromeBridge,
                                    )
                                    tabsEntry(
                                        onDismiss = {
                                            if (appState.navigationState.currentKey == TabsNavKey) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                        onShowUndoSnackbar = { message, actionLabel ->
                                            showSnackbar(message, actionLabel)
                                        },
                                        shouldSkipPopTransition = {
                                            !chromeBridge.hasOpenTabsNow || chromeBridge.isSearchCommitActiveNow
                                        },
                                        motionScheme = expressiveMotionScheme,
                                    )
                                    archiveEntry(
                                        onNavigateBack = {
                                            if (appState.navigationState.currentKey == ArchiveNavKey) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                        onTabRestored = {
                                            while (appState.navigationState.currentKey == ArchiveNavKey ||
                                                appState.navigationState.currentKey == TabsNavKey
                                            ) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                        onShowSnackbar = showSnackbar,
                                    )
                                    downloadsEntry(
                                        onNavigateBack = {
                                            if (appState.navigationState.currentKey == DownloadsNavKey) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                        onOpenSourcePage = { url ->
                                            chromeBridge.dismissSearchSheet()
                                            onOpenUrlInNewTab(url)
                                            appState.navigator.navigateToBrowser()
                                        },
                                        onShowSnackbar = showSnackbar,
                                        motionScheme = standardMotionScheme,
                                    )
                                    settingsEntries(
                                        onNavigateTo = appState.navigator::navigate,
                                        appLinksConfig = appLinksConfig,
                                        onNavigateBack = {
                                            if (appState.navigationState.currentKey != BrowserNavKey) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                        onOpenUrlInNewTab = { url ->
                                            chromeBridge.dismissSearchSheet()
                                            onOpenUrlInNewTab(url)
                                            appState.navigator.navigateToBrowser()
                                        },
                                        aboutLibrariesResId = com.common.oops.R.raw.aboutlibraries,
                                        onShowSnackbar = showSnackbar,
                                    )
                                    onboardingEntry(
                                        onOnboardingCompleted = {
                                            if (appState.navigationState.currentKey == OnboardingNavKey) {
                                                appState.navigator.goBack()
                                            }
                                        },
                                    )
                                }
                            }

                            val keyedEntries = appState.navigationState.toKeyedEntries(entryProvider)
                            val baseEntries = remember(keyedEntries) {
                                keyedEntries
                                    .filterNot { (key, _) ->
                                        key is SettingsDestinationNavKey || key == ArchiveNavKey
                                    }
                                    .map { it.second }
                                    .toMutableStateList()
                            }
                            val settingsEntries = remember(keyedEntries) {
                                keyedEntries
                                    .filter { (key, _) ->
                                        key is SettingsDestinationNavKey
                                    }
                                    .map { it.second }
                                    .toMutableStateList()
                            }
                            val archiveEntries = remember(keyedEntries) {
                                keyedEntries
                                    .filter { (key, _) ->
                                        key == ArchiveNavKey
                                    }
                                    .map { it.second }
                                    .toMutableStateList()
                            }
                            val isSettingsOpen = settingsEntries.isNotEmpty()
                            var exitSettingsEntries by remember {
                                mutableStateOf<List<NavEntry<NavKey>>>(emptyList())
                            }
                            var isSettingsExitAnimating by remember { mutableStateOf(false) }
                            SideEffect {
                                if (isSettingsOpen) {
                                    exitSettingsEntries = settingsEntries.toList()
                                    isSettingsExitAnimating = false
                                } else if (exitSettingsEntries.isNotEmpty()) {
                                    isSettingsExitAnimating = true
                                }
                            }
                            val displayedSettingsEntries = if (isSettingsOpen) {
                                settingsEntries
                            } else {
                                exitSettingsEntries
                            }
                            val isArchiveOpen = archiveEntries.isNotEmpty()
                            var exitArchiveEntries by remember {
                                mutableStateOf<List<NavEntry<NavKey>>>(emptyList())
                            }
                            var isArchiveExitAnimating by remember { mutableStateOf(false) }
                            SideEffect {
                                if (isArchiveOpen) {
                                    exitArchiveEntries = archiveEntries.toList()
                                    isArchiveExitAnimating = false
                                } else if (exitArchiveEntries.isNotEmpty()) {
                                    isArchiveExitAnimating = true
                                }
                            }
                            val displayedArchiveEntries = if (isArchiveOpen) {
                                archiveEntries
                            } else {
                                exitArchiveEntries
                            }

                            Box(
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                NavDisplay(
                                    entries = baseEntries,
                                    onBack = {
                                        if (!isSettingsOpen &&
                                            !isSettingsExitAnimating &&
                                            !isArchiveOpen &&
                                            !isArchiveExitAnimating &&
                                            appState.navigationState.currentKey != BrowserNavKey
                                        ) {
                                            appState.navigator.goBack()
                                        }
                                    },
                                    transitionSpec = {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    },
                                    popTransitionSpec = {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    },
                                    predictivePopTransitionSpec = { _ ->
                                        EnterTransition.None togetherWith ExitTransition.None
                                    },
                                )
                            }

                            BrowserChromeOverlay(
                                chromeBridge = chromeBridge,
                                postSplashEntryMode = postSplashEntryMode,
                                isBrowserRoute = isBrowserRoute,
                                isTabSwitcherOpen = isTabSwitcherRoute,
                                scrollBehavior = bottomBarScrollBehavior,
                                onOpenTabs = { appState.navigator.navigateToTabs() },
                                onOpenSettings = { appState.navigator.navigateToSettings() },
                                onOpenArchivedTabs = { appState.navigator.navigateToArchive() },
                                onDismissTabSwitcherIfOpen = {
                                    if (appState.navigationState.currentKey == TabsNavKey) {
                                        appState.navigator.goBack()
                                    }
                                },
                                onOpenDownloads = { appState.navigator.navigateToDownloads() },
                                onOpenUrlInNewTab = { url ->
                                    chromeBridge.dismissSearchSheet()
                                    onOpenUrlInNewTab(url)
                                    appState.navigator.navigateToBrowser()
                                },
                                onShowSnackbar = { message -> showSnackbar(message, null) },
                            )

                            OopsArchiveOverlayHost(
                                appState = appState,
                                isArchiveOpen = isArchiveOpen,
                                isArchiveExitAnimating = isArchiveExitAnimating,
                                displayedArchiveEntries = displayedArchiveEntries,
                                standardMotionScheme = standardMotionScheme,
                                onArchiveExitSettled = {
                                    isArchiveExitAnimating = false
                                    exitArchiveEntries = emptyList()
                                },
                            )

                            OopsSettingsOverlayHost(
                                appState = appState,
                                isSettingsOpen = isSettingsOpen,
                                isSettingsExitAnimating = isSettingsExitAnimating,
                                settingsEntriesSize = settingsEntries.size,
                                displayedSettingsEntries = displayedSettingsEntries,
                                standardMotionScheme = standardMotionScheme,
                                onSettingsExitSettled = {
                                    isSettingsExitAnimating = false
                                    exitSettingsEntries = emptyList()
                                },
                            )
                        }

                        AnimatedVisibility(
                            visible = isOnboardingVisible,
                            enter = EnterTransition.None,
                            exit = fadeOut(animationSpec = expressiveMotionScheme.defaultEffectsSpec()),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            val onboardingBackStack = rememberNavBackStack(OnboardingNavKey)
                            val onboardingEntries = rememberDecoratedNavEntries(
                                backStack = onboardingBackStack,
                                entryDecorators = listOf(
                                    rememberSaveableStateHolderNavEntryDecorator(),
                                    rememberViewModelStoreNavEntryDecorator(),
                                ),
                                entryProvider = entryProvider<NavKey> {
                                    onboardingEntry()
                                },
                            )
                            NavDisplay(
                                entries = onboardingEntries,
                                onBack = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}
