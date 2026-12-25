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
package com.common.oops.core.browser.internal.engine

import android.content.Context
import com.common.oops.core.browser.internal.controller.GeckoBrowserController
import com.common.oops.core.browser.internal.delegates.OopsContentDelegate
import com.common.oops.core.browser.internal.delegates.OopsNavigationDelegate
import com.common.oops.core.browser.internal.delegates.OopsPermissionDelegate
import com.common.oops.core.browser.internal.delegates.OopsProgressDelegate
import com.common.oops.core.browser.internal.delegates.OopsPromptDelegate
import com.common.oops.core.browser.internal.downloads.DownloadHandoffHandler
import com.common.oops.core.browser.internal.extensions.GeckoFaviconExtensionBridge
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.browser.internal.security.TrackingProtectionMapper
import com.common.oops.core.browser.internal.state.GeckoHistoryEmitter
import com.common.oops.core.browser.internal.state.TabScopedInteractionQueue
import com.common.oops.core.model.browser.BrowserExternalUriEvent
import com.common.oops.core.model.data.SitePermissionSettings
import com.common.oops.core.model.data.TrackingProtectionLevel
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension

/**
 * Encapsulates [GeckoSession] creation, delegate wiring, desktop-mode settings, session state
 * restoration, and built-in zoom [WebExtension] port attachment for [GeckoBrowserController].
 */
internal class GeckoSessionBridge(
    private val appContext: Context,
    private val runtime: Lazy<GeckoRuntime>,
    private val appScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val interactionQueue: TabScopedInteractionQueue,
    private val downloadHandoffHandler: DownloadHandoffHandler,
    private val sessionPermissionStore: SessionPermissionStore,
    private val networkMeteredChecker: NetworkMeteredChecker,
    private val externalUriEvents: MutableSharedFlow<BrowserExternalUriEvent>,
    private val userMessages: MutableSharedFlow<String>,
    private val runOnMainThread: (() -> Unit) -> Unit,
) {
    private var zoomExtension: WebExtension? = null
    private var zoomExtensionRequested = false
    private val pendingZoomAttachments = mutableListOf<(WebExtension) -> Unit>()

    private val mainThreadDispatcher = object : MainThreadDispatcher {
        override fun run(block: () -> Unit) = runOnMainThread(block)
        override fun post(block: () -> Unit) = runOnMainThread(block)
    }

    private val faviconBridge = GeckoFaviconExtensionBridge(
        runtime = runtime,
        mainThreadDispatcher = mainThreadDispatcher,
    )

    fun prewarmBuiltInExtensions() {
        faviconBridge.prewarm()
        runOnMainThread { ensureZoomExtensionRequested() }
    }

    private fun ensureZoomExtensionRequested() {
        if (zoomExtension != null || zoomExtensionRequested) return
        zoomExtensionRequested = true
        runtime.get().webExtensionController
            .ensureBuiltIn(ZOOM_EXTENSION_LOCATION, ZOOM_EXTENSION_ID)
            .accept(
                { ext -> handleZoomExtensionResult(ext) },
                { handleZoomExtensionResult(null) },
            )
    }

    fun createSession(
        isPrivate: Boolean,
        isDesktopMode: Boolean,
        trackingProtectionLevel: TrackingProtectionLevel,
    ): GeckoSession = GeckoSession(
        GeckoSessionSettings.Builder()
            .usePrivateMode(isPrivate)
            .suspendMediaWhenInactive(false)
            .userAgentMode(
                if (isDesktopMode) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                },
            )
            .viewportMode(
                if (isDesktopMode) {
                    GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                },
            )
            .build(),
    ).apply {
        TrackingProtectionMapper.applyToSession(trackingProtectionLevel, this)
    }

    fun attachDelegates(
        session: GeckoSession,
        tabId: String,
        controller: GeckoBrowserController,
        historyEmitter: GeckoHistoryEmitter,
        trackingProtectionLevel: TrackingProtectionLevel,
        sitePermissionSettings: SitePermissionSettings,
        onSessionCrashed: (tabId: String) -> Unit,
    ): GeckoSession = session.apply {
        TrackingProtectionMapper.applyToSession(trackingProtectionLevel, this)
        val navDelegate = OopsNavigationDelegate(
            tabId = tabId,
            controller = controller,
            externalUriEvents = externalUriEvents,
        )
        navigationDelegate = navDelegate
        progressDelegate = OopsProgressDelegate(
            tabId = tabId,
            controller = controller,
            appScope = appScope,
        )
        historyDelegate = historyEmitter.createHistoryDelegate(
            isPrivate = { controller.isTabPrivate(tabId) },
            currentTitle = { controller.currentTitleForTab(tabId) },
            appRedirectUrl = { navDelegate.appRedirectUrl },
            onHistoryStateChanged = { canGoBack, canGoForward ->
                controller.updateTabSessionState(tabId) {
                    it.copy(canGoBack = canGoBack, canGoForward = canGoForward)
                }
            },
        )
        contentDelegate = OopsContentDelegate(
            tabId = tabId,
            controller = controller,
            appScope = appScope,
            interactionQueue = interactionQueue,
            downloadHandoffHandler = downloadHandoffHandler,
            userMessages = userMessages,
            onSessionCrashed = onSessionCrashed,
        )
        promptDelegate = OopsPromptDelegate(
            appContext = appContext,
            appScope = appScope,
            ioDispatcher = ioDispatcher,
            interactionQueue = interactionQueue,
            tabId = tabId,
            originProvider = { controller.currentUrlForTab(tabId) },
        )
        permissionDelegate = OopsPermissionDelegate(
            appContext = appContext,
            permissionStore = sessionPermissionStore,
            interactionQueue = interactionQueue,
            networkMeteredChecker = networkMeteredChecker,
            tabId = tabId,
        ).apply {
            this.sitePermissionSettings = sitePermissionSettings
        }
        contentBlockingDelegate = object : ContentBlocking.Delegate {
            override fun onContentBlocked(
                session: GeckoSession,
                event: ContentBlocking.BlockEvent,
            ) {
                controller.onContentBlocked(tabId, event, GeckoSessionAdapter(session, runtime))
            }
        }
    }

    fun attachSpeculativeCrashObserver(
        session: GeckoSession,
        onDead: (GeckoSession) -> Unit,
    ) {
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCrash(crashedSession: GeckoSession) {
                onDead(crashedSession)
            }

            override fun onKill(killedSession: GeckoSession) {
                onDead(killedSession)
            }
        }
    }

    fun createSessionWithDelegates(
        tabId: String,
        controller: GeckoBrowserController,
        historyEmitter: GeckoHistoryEmitter,
        isPrivate: Boolean,
        isDesktopMode: Boolean,
        trackingProtectionLevel: TrackingProtectionLevel,
        sitePermissionSettings: SitePermissionSettings,
        onSessionCrashed: (tabId: String) -> Unit,
    ): GeckoSession = attachDelegates(
        session = createSession(
            isPrivate = isPrivate,
            isDesktopMode = isDesktopMode,
            trackingProtectionLevel = trackingProtectionLevel,
        ),
        tabId = tabId,
        controller = controller,
        historyEmitter = historyEmitter,
        trackingProtectionLevel = trackingProtectionLevel,
        sitePermissionSettings = sitePermissionSettings,
        onSessionCrashed = onSessionCrashed,
    )

    fun attachZoomExtension(
        session: GeckoSession,
        onPortConnected: (WebExtension.Port) -> Int,
        onPortDisconnected: (WebExtension.Port) -> Unit,
    ) {
        runOnMainThread {
            val attach: (WebExtension) -> Unit = { ext ->
                session.webExtensionController.setMessageDelegate(
                    ext,
                    object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            val zoomPercent = onPortConnected(port)
                            port.setDelegate(
                                object : WebExtension.PortDelegate {
                                    override fun onPortMessage(message: Any, port: WebExtension.Port) = Unit

                                    override fun onDisconnect(disconnectedPort: WebExtension.Port) {
                                        onPortDisconnected(disconnectedPort)
                                    }
                                },
                            )
                            if (zoomPercent != 100) {
                                postZoomMessage(port, zoomPercent)
                            }
                        }
                    },
                    ZOOM_EXTENSION_NATIVE_APP,
                )
            }
            val existing = zoomExtension
            if (existing != null) {
                attach(existing)
            } else {
                pendingZoomAttachments += attach
                ensureZoomExtensionRequested()
            }
        }
    }

    internal fun enqueuePendingZoomAttachmentForTest(attachment: (WebExtension) -> Unit) {
        zoomExtensionRequested = true
        pendingZoomAttachments += attachment
    }

    internal fun pendingZoomAttachmentCount(): Int = pendingZoomAttachments.size

    internal fun isZoomExtensionRequested(): Boolean = zoomExtensionRequested

    internal fun handleZoomExtensionResult(ext: WebExtension?) {
        if (ext != null) {
            zoomExtension = ext
            pendingZoomAttachments.forEach { it(ext) }
        } else {
            zoomExtensionRequested = false
        }
        pendingZoomAttachments.clear()
    }

    fun attachFaviconExtension(
        session: GeckoSession,
        onFaviconFound: (url: String, pageOrigin: String) -> Unit,
    ) {
        faviconBridge.attachFaviconExtension(session, onFaviconFound)
    }

    fun sendZoomPercent(port: WebExtension.Port, zoomPercent: Int) {
        runOnMainThread {
            postZoomMessage(port, zoomPercent)
        }
    }

    fun applyDesktopModeSettings(session: GeckoSession, enabled: Boolean) {
        session.settings.userAgentMode = if (enabled) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        session.settings.viewportMode = if (enabled) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
    }

    fun restoreSessionStateIfValid(session: GeckoSession, serialized: String?): Boolean {
        if (serialized.isNullOrBlank()) return false
        val parsed = runCatching { GeckoSession.SessionState.fromString(serialized) }.getOrNull()
            ?: return false
        if (parsed.isEmpty()) return false
        session.restoreState(parsed)
        return true
    }

    private fun postZoomMessage(port: WebExtension.Port, zoomPercent: Int) {
        port.postMessage(
            JSONObject()
                .put("type", "zoom")
                .put("value", zoomPercent / 100.0),
        )
    }

    private companion object {
        const val ZOOM_EXTENSION_LOCATION = "resource://android/assets/oops_zoom/"
        const val ZOOM_EXTENSION_ID = "oops-zoom@common.oops"
        const val ZOOM_EXTENSION_NATIVE_APP = "oopsZoom"
    }
}
