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

import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarDuration.Indefinite
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.common.oops.R
import com.common.oops.core.designsystem.component.AtmosphereFlowController
import com.common.oops.feature.browser.api.BrowserChromeBridge
import com.common.oops.feature.browser.api.BrowserNavKey
import com.common.oops.feature.browser.api.PostSplashEntryMode
import com.common.oops.feature.browser.api.navigateToBrowser
import kotlinx.coroutines.flow.Flow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OopsAppSystemEffects(
    appState: OopsAppState,
    chromeBridge: BrowserChromeBridge,
    atmosphereFlowController: AtmosphereFlowController,
    lifecycleOwner: LifecycleOwner,
    snackbarHostState: SnackbarHostState,
    isStartupLoaded: Boolean,
    isOnboardingVisible: Boolean,
    isBrowserRoute: Boolean,
    isFullscreen: Boolean,
    scrollToHideEnabled: Boolean,
    isOverlayKey: Boolean,
    isSettingsOpen: Boolean,
    isAtmosphereActive: Boolean,
    reducedMotion: Boolean,
    isPrivateVisible: Boolean,
    isOffline: Boolean,
    autoOpenKeyboardOnLaunch: Boolean,
    hasExternalViewIntentOnLaunch: Boolean,
    pendingExternalUrl: String?,
    hasConsumedColdLaunch: Boolean,
    postSplashEntryMode: PostSplashEntryMode,
    bottomBarExitScrollBehavior: BottomAppBarScrollBehavior,
    externalLinkOpenedEvents: Flow<Unit>,
    privateScreenshotAttemptEvents: Flow<Unit>,
    onConsumePendingExternalUrl: () -> String?,
    onOpenPendingExternalUrl: (String) -> Unit,
    onColdLaunchConsumed: (PostSplashEntryMode) -> Unit,
    onPostSplashEntryModeChanged: (PostSplashEntryMode) -> Unit,
    onLifecycleResumedChanged: (Boolean) -> Unit,
    onPrivateSurfaceVisibilityChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current

    LaunchedEffect(
        isStartupLoaded,
        isOnboardingVisible,
        autoOpenKeyboardOnLaunch,
        pendingExternalUrl,
        hasExternalViewIntentOnLaunch,
        hasConsumedColdLaunch,
    ) {
        if (!isStartupLoaded || isOnboardingVisible) return@LaunchedEffect
        val consumedPendingUrl = onConsumePendingExternalUrl()
        if (consumedPendingUrl != null) {
            onColdLaunchConsumed(PostSplashEntryMode.DIRECT_LANDING)
            chromeBridge.prepareColdLaunchSearchSheetIfNeeded(shouldAutoOpen = false)
            onOpenPendingExternalUrl(consumedPendingUrl)
            return@LaunchedEffect
        }
        val resolvedColdLaunchMode = resolveColdLaunchEntryMode(
            hasConsumedColdLaunch = hasConsumedColdLaunch,
            hasExternalViewIntentOnLaunch = hasExternalViewIntentOnLaunch,
            isStartupLoaded = isStartupLoaded,
            autoOpenKeyboardOnLaunch = autoOpenKeyboardOnLaunch,
        )
        if (resolvedColdLaunchMode != null) {
            onColdLaunchConsumed(resolvedColdLaunchMode)
            chromeBridge.prepareColdLaunchSearchSheetIfNeeded(
                shouldAutoOpen = resolvedColdLaunchMode == PostSplashEntryMode.AUTO_OPEN_SEARCH,
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            onLifecycleResumedChanged(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val lastSyncedState = remember {
        object {
            var hasPrivateVisibility: Boolean = false
            var privateVisible: Boolean = false
            var scrollOffsetResetActive: Boolean = false
        }
    }
    SideEffect {
        if (!lastSyncedState.hasPrivateVisibility || lastSyncedState.privateVisible != isPrivateVisible) {
            lastSyncedState.hasPrivateVisibility = true
            lastSyncedState.privateVisible = isPrivateVisible
            onPrivateSurfaceVisibilityChanged(isPrivateVisible)
        }
        atmosphereFlowController.setActive(isAtmosphereActive)
        atmosphereFlowController.setReducedMotion(reducedMotion)
        val shouldResetOffset = !scrollToHideEnabled || !isBrowserRoute || isFullscreen
        if (shouldResetOffset && !lastSyncedState.scrollOffsetResetActive) {
            bottomBarExitScrollBehavior.state.heightOffset = 0f
        }
        lastSyncedState.scrollOffsetResetActive = shouldResetOffset
    }

    LaunchedEffect(postSplashEntryMode, chromeBridge) {
        if (postSplashEntryMode == PostSplashEntryMode.AUTO_OPEN_SEARCH) {
            chromeBridge.isSearchSheetOpen.collect { isSearchSheetOpen ->
                if (!isSearchSheetOpen) {
                    onPostSplashEntryModeChanged(PostSplashEntryMode.NONE)
                }
            }
        }
    }

    LaunchedEffect(externalLinkOpenedEvents, appState, chromeBridge) {
        externalLinkOpenedEvents.collect {
            chromeBridge.dismissSearchSheet()
            if (postSplashEntryMode == PostSplashEntryMode.AUTO_OPEN_SEARCH) {
                onPostSplashEntryModeChanged(PostSplashEntryMode.NONE)
            }
            if (appState.navigationState.currentKey != BrowserNavKey) {
                appState.navigator.navigateToBrowser()
            }
        }
    }

    LaunchedEffect(isOffline, context) {
        if (isOffline) {
            snackbarHostState.showSnackbar(
                message = context.getString(R.string.not_connected),
                duration = Indefinite,
            )
        }
    }

    LaunchedEffect(privateScreenshotAttemptEvents, context) {
        privateScreenshotAttemptEvents.collect {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = context.getString(R.string.private_browsing_screenshot_blocked_snackbar),
                duration = SnackbarDuration.Short,
            )
        }
    }
}
