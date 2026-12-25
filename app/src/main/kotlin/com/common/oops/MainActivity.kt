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
package com.common.oops

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.common.oops.core.browser.BrowserController
import com.common.oops.core.data.browser.TabSessionSynchronizer
import com.common.oops.core.data.util.NetworkMonitor
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.ui.TabThumbnailCache
import com.common.oops.ui.OopsApp
import com.common.oops.ui.rememberOopsAppState
import com.common.oops.util.ExternalIntentHandler
import com.common.oops.util.VisualCompletenessQueue
import com.common.oops.util.darkScrim
import com.common.oops.util.lightScrim
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var networkMonitor: dagger.Lazy<NetworkMonitor>

    @Inject
    lateinit var tabSessionSynchronizer: dagger.Lazy<TabSessionSynchronizer>

    @Inject
    lateinit var browserController: dagger.Lazy<BrowserController>

    @Inject
    lateinit var visualCompletenessQueue: dagger.Lazy<VisualCompletenessQueue>

    @Inject
    lateinit var tabThumbnailCache: dagger.Lazy<TabThumbnailCache>

    private val viewModel: MainActivityViewModel by viewModels()
    private val externalLinkOpenedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    private val privateScreenshotAttemptEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    private var isPrivateSecurityActive = false
    private var isActivityStarted = false
    private var isScreenCaptureCallbackRegistered = false
    private val screenCaptureCallback: ScreenCaptureCallback? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ScreenCaptureCallback {
                privateScreenshotAttemptEvents.tryEmit(Unit)
            }
        } else {
            null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        val hasColdStartExternalViewIntent = savedInstanceState == null &&
            ExternalIntentHandler.extractSanitizedWebUrl(intent) != null
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        var uiState: MainActivityUiState by mutableStateOf(viewModel.uiState.value)

        lifecycleScope.launch {
            viewModel.isPrivateScreenshotBlockingActive.collect { shouldSecure ->
                if (isPrivateSecurityActive != shouldSecure) {
                    isPrivateSecurityActive = shouldSecure
                    updatePrivateScreenshotProtection()
                }
            }
        }
        lifecycleScope.launch {
            viewModel.uiState.collect { uiState = it }
        }

        splashScreen.setKeepOnScreenCondition {
            uiState.shouldKeepSplashScreen()
        }

        setContent {
            val appState = rememberOopsAppState(networkMonitor = networkMonitor.get())
            val isSystemDark = isSystemInDarkTheme()
            val darkTheme = uiState.shouldUseDarkTheme(isSystemDark)

            val startupUserData = (uiState as? MainActivityUiState.Success)?.userData
            val isStartupLoaded = startupUserData != null
            val hasCompletedOnboarding = startupUserData?.hasCompletedOnboarding ?: false
            val autoOpenKeyboardOnLaunch = startupUserData?.autoOpenKeyboardOnLaunch ?: true
            val isOnboardingVisible = isStartupLoaded && !hasCompletedOnboarding

            val visualQueuePosted = remember { mutableStateOf(false) }
            SideEffect {
                if (isStartupLoaded && !visualQueuePosted.value) {
                    visualQueuePosted.value = true
                    window.decorView.post {
                        visualCompletenessQueue.get().attachVisualCompletenessReady()
                    }
                }
            }

            val lastAppliedSystemBars = remember {
                object {
                    var initialized: Boolean = false
                    var darkTheme: Boolean = false
                    var isOnboardingVisible: Boolean = false
                }
            }
            SideEffect {
                if (!lastAppliedSystemBars.initialized ||
                    lastAppliedSystemBars.darkTheme != darkTheme ||
                    lastAppliedSystemBars.isOnboardingVisible != isOnboardingVisible
                ) {
                    lastAppliedSystemBars.initialized = true
                    lastAppliedSystemBars.darkTheme = darkTheme
                    lastAppliedSystemBars.isOnboardingVisible = isOnboardingVisible
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                        ) { darkTheme && !isOnboardingVisible },
                        navigationBarStyle = SystemBarStyle.auto(
                            lightScrim,
                            darkScrim,
                        ) { darkTheme },
                    )
                }
            }

            val pendingExternalUrl by viewModel.pendingExternalUrl.collectAsStateWithLifecycle()

            OopsTheme(
                darkTheme = darkTheme,
                androidTheme = uiState.shouldUseAndroidTheme,
                disableDynamicTheming = uiState.shouldDisableDynamicTheming,
            ) {
                OopsApp(
                    appState = appState,
                    tabThumbnailCache = tabThumbnailCache.get(),
                    externalLinkOpenedEvents = externalLinkOpenedEvents,
                    privateScreenshotAttemptEvents = privateScreenshotAttemptEvents,
                    onPrivateSurfaceVisibilityChanged = viewModel::setPrivateSurfaceRouteVisible,
                    isStartupLoaded = isStartupLoaded,
                    hasCompletedOnboarding = hasCompletedOnboarding,
                    autoOpenKeyboardOnLaunch = autoOpenKeyboardOnLaunch,
                    hasExternalViewIntentOnLaunch = hasColdStartExternalViewIntent,
                    pendingExternalUrl = pendingExternalUrl,
                    onConsumePendingExternalUrl = viewModel::consumePendingExternalUrl,
                    onOpenPendingExternalUrl = { url -> openExternalUrlInNewTab(url) },
                    onOpenUrlInNewTab = { url ->
                        val controller = browserController.get()
                        val tabsSnapshot = controller.tabsState.value
                        val isPrivate = tabsSnapshot.tabs.firstOrNull { it.id == tabsSnapshot.selectedTabId }?.isPrivate ?: false
                        controller.openNewTab(url = url, select = true, isPrivate = isPrivate)
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        updatePrivateScreenshotProtection()
        browserController.get().onAppForegrounded()
    }

    override fun onPause() {
        tabSessionSynchronizer.get().onAppPaused()
        super.onPause()
    }

    override fun onStop() {
        isActivityStarted = false
        updatePrivateScreenshotProtection()
        browserController.get().onAppStopped()
        super.onStop()
        tabSessionSynchronizer.get().onAppBackgrounded()
    }

    override fun onDestroy() {
        unregisterScreenCaptureCallbackSafely()
        super.onDestroy()
    }

    private var lastAppliedSecureFlag: Boolean? = null

    private fun updatePrivateScreenshotProtection() {
        if (lastAppliedSecureFlag != isPrivateSecurityActive) {
            if (isPrivateSecurityActive) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            lastAppliedSecureFlag = isPrivateSecurityActive
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = screenCaptureCallback ?: return
            val shouldRegister = isPrivateSecurityActive && isActivityStarted
            if (shouldRegister && !isScreenCaptureCallbackRegistered) {
                try {
                    registerScreenCaptureCallback(mainExecutor, callback)
                    isScreenCaptureCallbackRegistered = true
                } catch (_: SecurityException) {
                    isScreenCaptureCallbackRegistered = false
                } catch (_: IllegalStateException) {
                    isScreenCaptureCallbackRegistered = false
                }
            } else if (!shouldRegister && isScreenCaptureCallbackRegistered) {
                unregisterScreenCaptureCallbackSafely()
            }
        }
    }

    private fun unregisterScreenCaptureCallbackSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isScreenCaptureCallbackRegistered
        ) {
            val callback = screenCaptureCallback ?: return
            try {
                unregisterScreenCaptureCallback(callback)
            } catch (_: SecurityException) {
                // Ignore if permission state changed or platform rejected unregistration.
            } catch (_: IllegalStateException) {
                // Ignore if callback was already unregistered or window is tearing down.
            } finally {
                isScreenCaptureCallbackRegistered = false
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val sanitizedUrl = ExternalIntentHandler.extractSanitizedWebUrl(intent) ?: return
        intent?.data = null
        lifecycleScope.launch {
            val startupSuccess = viewModel.uiState.first { it is MainActivityUiState.Success } as MainActivityUiState.Success
            if (!startupSuccess.userData.hasCompletedOnboarding) {
                viewModel.setPendingExternalUrl(sanitizedUrl)
                return@launch
            }
            openExternalUrlInNewTab(sanitizedUrl)
        }
    }

    private fun openExternalUrlInNewTab(url: String) {
        lifecycleScope.launch {
            tabSessionSynchronizer.get().ensureRestored()
            browserController.get().openNewTab(
                url = url,
                parentTabId = null,
                select = true,
                isPrivate = false,
            )
            externalLinkOpenedEvents.tryEmit(Unit)
        }
    }
}
