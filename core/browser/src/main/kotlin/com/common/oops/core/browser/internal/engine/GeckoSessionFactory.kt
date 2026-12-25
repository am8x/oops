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

import com.common.oops.core.browser.internal.controller.GeckoBrowserController
import com.common.oops.core.browser.internal.controller.GeckoPrivacyPolicyCoordinator
import com.common.oops.core.browser.internal.controller.GeckoTabStateHolder
import com.common.oops.core.browser.internal.extensions.GeckoZoomExtensionBridge
import com.common.oops.core.browser.internal.state.GeckoSessionHolder
import com.common.oops.core.browser.internal.thumbnails.GeckoTabThumbnailHelper
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import java.net.URI
import java.util.UUID

/**
 * Acquires, lazily restores, configures delegates/extensions, and shuts down [GeckoSession]
 * instances without performing heavy Gecko calls inside [GeckoTabStateHolder.stateLock].
 */
internal class GeckoSessionFactory(
    private val runtime: Lazy<GeckoRuntime>,
    private val mainThreadDispatcher: MainThreadDispatcher,
    private val stateHolder: GeckoTabStateHolder,
    private val sessionBridge: GeckoSessionBridge,
    private val sessionCoordinator: GeckoTabSessionCoordinator,
    private val zoomExtensionBridge: GeckoZoomExtensionBridge,
    private val privacyCoordinator: GeckoPrivacyPolicyCoordinator,
    private val thumbnailHelper: GeckoTabThumbnailHelper,
    private val controllerProvider: () -> GeckoBrowserController,
    private val appScope: CoroutineScope? = null,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onSessionBecameLive: () -> Unit = {},
) {
    @Volatile
    private var sessionStateLoader: (suspend (String) -> String?)? = null

    fun setSessionStateLoader(loader: (suspend (String) -> String?)?) {
        sessionStateLoader = loader
    }

    fun hasSessionStateLoader(): Boolean = sessionStateLoader != null

    internal fun isSessionStillInstalled(tabId: String, session: GeckoSession): Boolean = synchronized(stateHolder.stateLock) {
        val record = stateHolder.stateStore.getTab(tabId)
        val holder = stateHolder.sessionHolders[tabId]
        record != null && !record.isCrashed && holder?.session === session
    }
    private data class SessionPreparationPlan(
        val existingSession: GeckoSession?,
        val awaitingExternalOpen: Boolean,
        val isPrivate: Boolean,
        val isDesktopMode: Boolean,
        val serializedState: String?,
        val fallbackUrl: String,
    )

    fun warmUp() {
        mainThreadDispatcher.run {
            runtime.get()
            sessionBridge.prewarmBuiltInExtensions()
        }
    }

    fun prepareSpeculativeSession(isPrivate: Boolean, speculativeUrl: String?) {
        sessionCoordinator.prepareSpeculativeSession(isPrivate = isPrivate, speculativeUrl = speculativeUrl)
    }

    fun clearSpeculativeSession() {
        sessionCoordinator.clearSpeculativeSession()
    }

    fun closeAndDetachSessions(sessions: List<GeckoSession>) {
        for (session in sessions) {
            sessionCoordinator.detachViewIfShowing(session)
            sessionCoordinator.closeSessionSafely(session)
        }
    }

    fun acquireOrCreateSession(
        tabId: String,
        skipFallbackLoad: Boolean = false,
        restoreSavedState: Boolean = true,
    ): GeckoSession? {
        val plan = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.getTab(tabId) ?: return null
            if (record.isCrashed) return null
            val holder = stateHolder.sessionHolders.getOrPut(tabId) { GeckoSessionHolder() }
            val existing = holder.session
            if (existing != null) {
                stateHolder.stateStore.updateTab(tabId) { it.copy(isEngineSessionLive = true) }
                SessionPreparationPlan(
                    existingSession = existing,
                    awaitingExternalOpen = holder.awaitingExternalOpen,
                    isPrivate = record.isPrivate,
                    isDesktopMode = record.sessionState.isDesktopMode,
                    serializedState = null,
                    fallbackUrl = "",
                )
            } else {
                val progressSnap = stateHolder.progressPublisher.snapshotFor(tabId)
                val shouldAwaitFirstPaint = record.sessionState.currentUrl.isNotBlank() &&
                    record.sessionState.error == null
                if (shouldAwaitFirstPaint && progressSnap.hasPaintedFirstFrame) {
                    stateHolder.progressPublisher.setHasPaintedFirstFrame(tabId, false) {
                        stateHolder.stateStore.selectedTabId == tabId
                    }
                }
                SessionPreparationPlan(
                    existingSession = null,
                    awaitingExternalOpen = holder.awaitingExternalOpen,
                    isPrivate = record.isPrivate,
                    isDesktopMode = record.sessionState.isDesktopMode,
                    serializedState = if (restoreSavedState) {
                        (holder.lastKnownSessionState ?: record.serializedSessionState)
                            ?.takeIf(GeckoSessionStatePolicy::hasRestorableContent)
                    } else {
                        null
                    },
                    fallbackUrl = if (skipFallbackLoad) "" else record.sessionState.currentUrl,
                )
            }
        }

        val existing = plan.existingSession
        if (existing != null) {
            if (!existing.isOpen && !plan.awaitingExternalOpen) {
                mainThreadDispatcher.run {
                    if (!existing.isOpen) existing.open(runtime.get())
                }
            }
            return existing
        }

        val speculative = if (plan.serializedState.isNullOrBlank()) {
            sessionCoordinator.consumeSpeculativeSession(
                isPrivate = plan.isPrivate,
                isDesktopMode = plan.isDesktopMode,
            )
        } else {
            null
        }
        val created = if (speculative != null) {
            configureSessionDelegates(tabId = tabId, existingSession = speculative)
        } else {
            configureSessionDelegates(
                tabId = tabId,
                isPrivate = plan.isPrivate,
                isDesktopMode = plan.isDesktopMode,
            )
        }
        val shouldParseSerializedAsync = restoreSavedState &&
            appScope != null &&
            !skipFallbackLoad &&
            !plan.serializedState.isNullOrBlank()
        val loader = sessionStateLoader
        val shouldFetchSerializedLazily = restoreSavedState &&
            appScope != null &&
            !skipFallbackLoad &&
            !plan.isPrivate &&
            plan.serializedState.isNullOrBlank() &&
            plan.fallbackUrl.isNotBlank() &&
            loader != null
        val parsedState = if (shouldParseSerializedAsync || shouldFetchSerializedLazily) {
            null
        } else {
            plan.serializedState
                ?.takeIf(GeckoSessionStatePolicy::hasRestorableContent)
                ?.let { raw -> runCatching { GeckoSession.SessionState.fromString(raw) }.getOrNull() }
                ?.takeIf { !it.isEmpty() }
        }

        var sessionToCloseOnRace: GeckoSession? = null
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val installed = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.getTab(tabId)
            val holder = stateHolder.sessionHolders[tabId]
            if (record == null || holder == null) {
                sessionToCloseOnRace = created
                null
            } else if (holder.session != null) {
                sessionToCloseOnRace = created
                holder.session
            } else {
                holder.session = created
                holder.awaitingExternalOpen = false
                // A newly opened GeckoSession always starts with an initial about:blank load.
                // Keep it marked as an initial load until Gecko reports a real location/load so
                // restored tab metadata is not clobbered before restoreState/loadUri runs.
                holder.isInitialLoad = true
                stateHolder.lifecycleCoordinator.registerSession(
                    tabId = tabId,
                    isPrivate = record.isPrivate,
                    session = GeckoSessionAdapter(created, runtime),
                    lastKnownState = holder.lastKnownSessionState ?: record.serializedSessionState,
                )
                stateHolder.stateStore.updateTab(tabId) { it.copy(isEngineSessionLive = true) }
                emission = stateHolder.prepareSnapshotEmissionLocked()
                created
            }
        }
        sessionToCloseOnRace?.let { sessionCoordinator.closeSessionSafely(it) }
        if (installed !== created) return installed

        attachBuiltInExtensions(tabId, created)
        // Open the session before it becomes visible to an attached GeckoView. Restoring the
        // saved state can be deferred while parsing large history blobs, but the session itself
        // must already be open when the view attaches or it can remain blank until reattached.
        mainThreadDispatcher.run {
            if (!created.isOpen) {
                created.open(runtime.get())
            }
        }
        // Publish only after the session is open so Compose's first BrowserSurface attachment
        // can never hand GeckoView a closed session.
        emission?.let(stateHolder::publishSnapshotEmission)
        val rawSerialized = plan.serializedState
        if (shouldParseSerializedAsync) {
            val serializedToParse = rawSerialized.orEmpty()
            appScope.launch(defaultDispatcher) {
                val restoredState = if (GeckoSessionStatePolicy.isBlankOnlyHistory(serializedToParse)) {
                    null
                } else {
                    runCatching { GeckoSession.SessionState.fromString(serializedToParse) }
                        .getOrNull()
                        ?.takeIf { !it.isEmpty() }
                }
                if (!isSessionStillInstalled(tabId, created)) {
                    sessionCoordinator.closeSessionSafely(created)
                    return@launch
                }
                openAndApplyRestoredState(
                    tabId = tabId,
                    session = created,
                    restoredState = restoredState,
                    fallbackUrl = plan.fallbackUrl,
                )
            }
        } else if (shouldFetchSerializedLazily) {
            appScope.launch(ioDispatcher) {
                val fetchedRaw = runCatching { loader(tabId) }.getOrNull()
                val usableFetchedRaw = fetchedRaw
                    ?.takeIf(GeckoSessionStatePolicy::hasRestorableContent)
                if (usableFetchedRaw != null) {
                    synchronized(stateHolder.stateLock) {
                        val currentHolder = stateHolder.sessionHolders[tabId]
                        if (currentHolder?.session === created) {
                            currentHolder.lastKnownSessionState = usableFetchedRaw
                        }
                    }
                }
                val restoredState = usableFetchedRaw
                    ?.let { raw -> runCatching { GeckoSession.SessionState.fromString(raw) }.getOrNull() }
                    ?.takeIf { !it.isEmpty() }
                if (!isSessionStillInstalled(tabId, created)) {
                    sessionCoordinator.closeSessionSafely(created)
                    return@launch
                }
                openAndApplyRestoredState(
                    tabId = tabId,
                    session = created,
                    restoredState = restoredState,
                    fallbackUrl = plan.fallbackUrl,
                )
            }
        } else {
            openAndApplyRestoredState(
                tabId = tabId,
                session = created,
                restoredState = parsedState,
                fallbackUrl = plan.fallbackUrl,
            )
        }
        onSessionBecameLive()
        return created
    }

    private fun openAndApplyRestoredState(
        tabId: String,
        session: GeckoSession,
        restoredState: GeckoSession.SessionState?,
        fallbackUrl: String,
    ) {
        if (!isSessionStillInstalled(tabId, session)) {
            sessionCoordinator.closeSessionSafely(session)
            return
        }
        mainThreadDispatcher.run {
            if (!isSessionStillInstalled(tabId, session)) {
                return@run
            }
            if (!session.isOpen) {
                session.open(runtime.get())
            }
            if (restoredState != null) {
                session.restoreState(restoredState)
            } else if (fallbackUrl.isNotBlank()) {
                session.loadUri(fallbackUrl)
            }
        }
        if (restoredState != null && fallbackUrl.isNotBlank()) {
            scheduleRestoreFallbackCheck(
                tabId = tabId,
                session = session,
                fallbackUrl = fallbackUrl,
            )
        }
    }

    /**
     * SessionState restoration can silently leave a session on an empty document (for example
     * after stale/partially flushed state). If neither a real load nor a first paint starts soon
     * after restoring, reload the tab's persisted URL so recovery never sits on a blank canvas.
     */
    private fun scheduleRestoreFallbackCheck(
        tabId: String,
        session: GeckoSession,
        fallbackUrl: String,
    ) {
        val scope = appScope ?: return
        scope.launch(defaultDispatcher) {
            delay(RESTORE_FALLBACK_TIMEOUT_MS)
            val needsFallback = synchronized(stateHolder.stateLock) {
                val record = stateHolder.stateStore.getTab(tabId)
                val holder = stateHolder.sessionHolders[tabId]
                if (record == null || record.isCrashed || holder?.session !== session) {
                    return@launch
                }
                val progress = stateHolder.progressPublisher.snapshotFor(tabId)
                !progress.hasPaintedFirstFrame && !progress.isLoading
            }
            if (!needsFallback) return@launch
            mainThreadDispatcher.run {
                if (!isSessionStillInstalled(tabId, session) || !session.isOpen) {
                    return@run
                }
                session.loadUri(fallbackUrl)
            }
        }
    }

    fun openChildTabFromNewSession(parentTabId: String, initialUrl: String): GeckoSession {
        thumbnailHelper.capture(parentTabId)
        val (newTabId, parentIsPrivate) = synchronized(stateHolder.stateLock) {
            UUID.randomUUID().toString() to (stateHolder.stateStore.getTab(parentTabId)?.isPrivate == true)
        }
        val createdSession = configureSessionDelegates(newTabId, isPrivate = parentIsPrivate)
        val (selectedId, emission) = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.openNewTab(
                url = initialUrl,
                parentTabId = parentTabId,
                select = true,
                isPrivate = parentIsPrivate,
                tabId = newTabId,
            )
            val holder = GeckoSessionHolder(
                awaitingExternalOpen = true,
                session = createdSession,
            )
            stateHolder.sessionHolders[record.id] = holder
            stateHolder.lifecycleCoordinator.registerSession(
                tabId = record.id,
                isPrivate = parentIsPrivate,
                session = GeckoSessionAdapter(createdSession, runtime),
            )
            stateHolder.stateStore.updateTab(record.id) { it.copy(isEngineSessionLive = true) }
            stateHolder.progressPublisher.onTabSelected(
                tabId = record.id,
                defaultHasPaintedFirstFrame = initialUrl.isBlank(),
            )
            stateHolder.stateStore.selectedTabId to stateHolder.prepareSnapshotEmissionLocked()
        }
        stateHolder.publishSnapshotEmission(emission)
        attachBuiltInExtensions(newTabId, createdSession)
        stateHolder.lifecycleCoordinator.onTabActivated(newTabId, parentTabId)
        sessionCoordinator.syncAttachedView(selectedId)
        onSessionBecameLive()
        return createdSession
    }

    private fun attachBuiltInExtensions(tabId: String, session: GeckoSession) {
        zoomExtensionBridge.attachZoomExtension(
            tabId = tabId,
            session = session,
            getCurrentZoom = {
                synchronized(stateHolder.stateLock) {
                    stateHolder.stateStore.getTab(tabId)?.sessionState?.zoomPercent ?: 100
                }
            },
        )
        sessionBridge.attachFaviconExtension(session) { iconUrl, pageOrigin ->
            val isValidScheme = iconUrl.startsWith("https://", ignoreCase = true) ||
                iconUrl.startsWith("http://", ignoreCase = true) ||
                iconUrl.startsWith("data:image/", ignoreCase = true)
            if (!isValidScheme) return@attachFaviconExtension
            val currentUrl = stateHolder.currentUrlForTab(tabId)
            val currentOrigin = runCatching {
                val uri = URI(currentUrl)
                if (!uri.scheme.isNullOrBlank() && !uri.authority.isNullOrBlank()) {
                    "${uri.scheme}://${uri.authority}"
                } else {
                    ""
                }
            }.getOrDefault("")
            if (pageOrigin.isNotBlank() &&
                (currentOrigin.isBlank() || pageOrigin.equals(currentOrigin, ignoreCase = true))
            ) {
                stateHolder.updateTabRecord(tabId) { it.copy(faviconUrl = iconUrl) }
            }
        }
    }

    private fun handleSessionCrashed(crashedTabId: String) {
        val (deadSession, emission) = synchronized(stateHolder.stateLock) {
            val holder = stateHolder.sessionHolders[crashedTabId]
            val existing = holder?.session
            holder?.session = null
            holder?.awaitingExternalOpen = false
            stateHolder.stateStore.updateTab(crashedTabId) {
                it.copy(
                    isEngineSessionLive = false,
                    isCrashed = true,
                )
            }
            existing to stateHolder.prepareSnapshotEmissionLocked()
        }
        stateHolder.publishSnapshotEmission(emission)
        stateHolder.progressPublisher.setHasPaintedFirstFrame(crashedTabId, false) {
            stateHolder.selectedTabId() == crashedTabId
        }
        deadSession?.let { sessionCoordinator.detachViewIfShowing(it) }
        stateHolder.lifecycleCoordinator.onSessionCrashedOrKilled(crashedTabId)
        sessionCoordinator.syncAttachedView(stateHolder.selectedTabId())
        val shouldRecoverSelectedTab = stateHolder.isAppForeground &&
            stateHolder.selectedTabId() == crashedTabId &&
            stateHolder.currentUrlForTab(crashedTabId).isNotBlank()
        if (shouldRecoverSelectedTab) {
            mainThreadDispatcher.post {
                runCatching { controllerProvider().recoverCrashedTabIfNeeded(crashedTabId) }
            }
        }
    }

    private fun configureSessionDelegates(
        tabId: String,
        existingSession: GeckoSession? = null,
        isPrivate: Boolean = false,
        isDesktopMode: Boolean = false,
    ): GeckoSession {
        val controller = controllerProvider()
        return if (existingSession != null) {
            sessionBridge.attachDelegates(
                session = existingSession,
                tabId = tabId,
                controller = controller,
                historyEmitter = stateHolder.historyEmitter,
                trackingProtectionLevel = privacyCoordinator.currentTrackingProtectionLevel,
                sitePermissionSettings = privacyCoordinator.currentSitePermissionSettings,
                onSessionCrashed = ::handleSessionCrashed,
            )
        } else {
            sessionBridge.createSessionWithDelegates(
                tabId = tabId,
                controller = controller,
                historyEmitter = stateHolder.historyEmitter,
                isPrivate = isPrivate,
                isDesktopMode = isDesktopMode,
                trackingProtectionLevel = privacyCoordinator.currentTrackingProtectionLevel,
                sitePermissionSettings = privacyCoordinator.currentSitePermissionSettings,
                onSessionCrashed = ::handleSessionCrashed,
            )
        }
    }
}

/** Maximum time to wait for a restored session to start loading or paint before reloading its URL. */
private const val RESTORE_FALLBACK_TIMEOUT_MS = 1_500L
