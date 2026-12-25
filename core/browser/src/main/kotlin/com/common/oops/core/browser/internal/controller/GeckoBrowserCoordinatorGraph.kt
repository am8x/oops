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
package com.common.oops.core.browser.internal.controller

import android.content.Context
import com.common.oops.core.browser.internal.downloads.DownloadHandoffHandler
import com.common.oops.core.browser.internal.engine.EngineStorageGateway
import com.common.oops.core.browser.internal.engine.GeckoRuntimeManager
import com.common.oops.core.browser.internal.engine.GeckoSessionBridge
import com.common.oops.core.browser.internal.engine.GeckoSessionFactory
import com.common.oops.core.browser.internal.engine.GeckoTabSessionCoordinator
import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import com.common.oops.core.browser.internal.engine.NetworkMeteredChecker
import com.common.oops.core.browser.internal.engine.SpeculativeSessionHolder
import com.common.oops.core.browser.internal.extensions.GeckoZoomExtensionBridge
import com.common.oops.core.browser.internal.finder.GeckoFindInPageHelper
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.browser.internal.state.ActiveTabProgressPublisher
import com.common.oops.core.browser.internal.state.TabScopedInteractionQueue
import com.common.oops.core.browser.internal.thumbnails.GeckoTabThumbnailHelper
import com.common.oops.core.browser.internal.thumbnails.TabThumbnailStore
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import org.mozilla.geckoview.GeckoRuntime

/**
 * Assembles the cohesive role-scoped coordinators and state holders owned by
 * [GeckoBrowserController], allowing Hilt to bind role interfaces directly to coordinators.
 */
internal class GeckoBrowserCoordinatorGraph(
    appContext: Context,
    runtime: Lazy<GeckoRuntime>,
    runtimeManager: GeckoRuntimeManager,
    private val mainThreadDispatcher: MainThreadDispatcher,
    storageGateway: EngineStorageGateway,
    networkMeteredChecker: NetworkMeteredChecker,
    appScope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher,
    val downloadHandoffHandler: DownloadHandoffHandler,
    thumbnailStore: TabThumbnailStore,
    private val onLowMemoryTrim: (Int) -> Unit = {},
) {
    lateinit var controllerProviderRef: GeckoBrowserController

    private val sessionPermissionStore = SessionPermissionStore()
    private val interactionQueue = TabScopedInteractionQueue()
    private val progressPublisher = ActiveTabProgressPublisher()
    private val lifecycleCoordinator = GeckoTabLifecycleCoordinator(mainThreadDispatcher, appScope)

    val siteSecurityController: GeckoSiteSecurityController = GeckoSiteSecurityController(
        storageGateway = storageGateway,
        sessionPermissionStore = sessionPermissionStore,
        appScope = appScope,
        getSelectedTabId = { tabStateHolder.selectedTabId() },
    )

    val tabStateHolder: GeckoTabStateHolder = GeckoTabStateHolder(
        sessionPermissionStore = sessionPermissionStore,
        interactionQueue = interactionQueue,
        progressPublisher = progressPublisher,
        lifecycleCoordinator = lifecycleCoordinator,
        siteSecurityController = siteSecurityController,
        runOnMainThread = mainThreadDispatcher::run,
    )

    val privacyCoordinator: GeckoPrivacyPolicyCoordinator = GeckoPrivacyPolicyCoordinator(
        runtime = runtime,
        mainThreadDispatcher = mainThreadDispatcher,
        sessionPermissionStore = sessionPermissionStore,
        siteSecurityController = siteSecurityController,
        collectLiveSessions = {
            synchronized(tabStateHolder.stateLock) {
                GeckoPrivacyPolicyCoordinator.collectLiveSessions(tabStateHolder.sessionHolders)
            }
        },
        applyPreferredColorScheme = { darkThemeConfig ->
            mainThreadDispatcher.run {
                runtimeManager.setPreferredColorScheme(darkThemeConfig)
            }
        },
        invokeBypassReloadOnActiveTab = { bypassHttpsOnlyAndReload() },
        isRuntimeCreated = runtimeManager::hasRuntime,
        updateInitialSecurityConfig = runtimeManager::updateInitialSecurityConfig,
    )

    private val sessionBridge: GeckoSessionBridge = GeckoSessionBridge(
        appContext = appContext,
        runtime = runtime,
        appScope = appScope,
        ioDispatcher = ioDispatcher,
        interactionQueue = interactionQueue,
        downloadHandoffHandler = downloadHandoffHandler,
        sessionPermissionStore = sessionPermissionStore,
        networkMeteredChecker = networkMeteredChecker,
        externalUriEvents = tabStateHolder.externalUriEventsFlow,
        userMessages = tabStateHolder.userMessagesFlow,
        runOnMainThread = mainThreadDispatcher::run,
    )

    val sessionCoordinator: GeckoTabSessionCoordinator = GeckoTabSessionCoordinator(
        runtime = runtime,
        speculativeSessionHolder = SpeculativeSessionHolder(
            createSession = { isPrivate, isDesktopMode ->
                sessionBridge.createSession(
                    isPrivate = isPrivate,
                    isDesktopMode = isDesktopMode,
                    trackingProtectionLevel = privacyCoordinator.currentTrackingProtectionLevel,
                )
            },
            openSession = { session -> session.open(runtime.get()) },
            closeSession = { session ->
                mainThreadDispatcher.run {
                    if (session.isOpen) session.close()
                }
            },
            attachCrashObserver = sessionBridge::attachSpeculativeCrashObserver,
        ),
        runOnMainThread = mainThreadDispatcher::run,
        getSession = tabStateHolder::getSession,
        speculativeConnect = runtimeManager::speculativeConnect,
    )

    private val zoomExtensionBridge = GeckoZoomExtensionBridge(sessionBridge)

    val thumbnailHelper: GeckoTabThumbnailHelper = GeckoTabThumbnailHelper(
        thumbnailStore = thumbnailStore,
        getAttachedView = { sessionCoordinator.getAttachedView() },
        isTabEligible = { tabId, view, requireIdle ->
            synchronized(tabStateHolder.stateLock) {
                val progressSnapshot = progressPublisher.snapshotFor(tabId)
                GeckoTabThumbnailHelper.isRecordEligible(
                    record = tabStateHolder.stateStore.getTab(tabId),
                    session = tabStateHolder.sessionHolders[tabId]?.session,
                    view = view,
                    requireIdle = requireIdle,
                    hasPaintedFirstFrame = progressSnapshot.hasPaintedFirstFrame,
                    isLoading = progressSnapshot.isLoading,
                )
            }
        },
        onThumbnailSaved = { tabId, path ->
            tabStateHolder.updateTabRecord(tabId) { it.copy(thumbnailPath = path) }
        },
        shouldPersistToDisk = { tabId ->
            !tabStateHolder.isTabPrivate(tabId)
        },
    )

    val sessionFactory: GeckoSessionFactory = GeckoSessionFactory(
        runtime = runtime,
        mainThreadDispatcher = mainThreadDispatcher,
        stateHolder = tabStateHolder,
        sessionBridge = sessionBridge,
        sessionCoordinator = sessionCoordinator,
        zoomExtensionBridge = zoomExtensionBridge,
        privacyCoordinator = privacyCoordinator,
        thumbnailHelper = thumbnailHelper,
        controllerProvider = { controllerProviderRef },
        appScope = appScope,
        ioDispatcher = ioDispatcher,
        onSessionBecameLive = {},
    )

    val navigationCoordinator: GeckoNavigationCoordinator = GeckoNavigationCoordinator(
        stateHolder = tabStateHolder,
        sessionFactory = sessionFactory,
        sessionBridge = sessionBridge,
        sessionCoordinator = sessionCoordinator,
        zoomExtensionBridge = zoomExtensionBridge,
        privacyCoordinator = privacyCoordinator,
        mainThreadDispatcher = mainThreadDispatcher,
        appScope = appScope,
        captureNavigationPreview = thumbnailHelper::captureTransientPreview,
        onOpenNewTabUrl = { url ->
            tabOperationsCoordinator.openNewTab(
                url = url,
                parentTabId = null,
                select = true,
                isPrivate = false,
            )
        },
    )

    val tabOperationsCoordinator: GeckoTabOperationsCoordinator = GeckoTabOperationsCoordinator(
        stateHolder = tabStateHolder,
        sessionFactory = sessionFactory,
        navigationCoordinator = navigationCoordinator,
        sessionCoordinator = sessionCoordinator,
        privacyCoordinator = privacyCoordinator,
        thumbnailHelper = thumbnailHelper,
        thumbnailStore = thumbnailStore,
        mainThreadDispatcher = mainThreadDispatcher,
        onRemoveZoomPort = zoomExtensionBridge::removePort,
    )

    val findInPageHelper: GeckoFindInPageHelper = GeckoFindInPageHelper(
        runOnMainThread = mainThreadDispatcher::run,
        updateTabSessionState = tabStateHolder::updateTabSessionState,
        activeFinderInfo = {
            synchronized(tabStateHolder.stateLock) {
                val id = tabStateHolder.stateStore.selectedTabId ?: return@synchronized null
                Triple(
                    id,
                    tabStateHolder.sessionHolders[id]?.session,
                    tabStateHolder.stateStore.getTab(id)?.sessionState?.findInPage?.query.orEmpty(),
                )
            }
        },
        selectedTabIdProvider = { tabStateHolder.selectedTabId() },
    )

    val interactionCoordinator: GeckoInteractionCoordinator = GeckoInteractionCoordinator(
        stateHolder = tabStateHolder,
        interactionQueue = interactionQueue,
        downloadHandoffHandler = downloadHandoffHandler,
    )

    val persistenceCoordinator: GeckoSessionPersistenceCoordinator = GeckoSessionPersistenceCoordinator(
        stateHolder = tabStateHolder,
        sessionFactory = sessionFactory,
        tabOperationsCoordinator = tabOperationsCoordinator,
        downloadHandoffHandler = downloadHandoffHandler,
        onLowMemoryTrim = onLowMemoryTrim,
    )

    private fun bypassHttpsOnlyAndReload() {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val (targetId, failingUrl) = synchronized(tabStateHolder.stateLock) {
            val id = tabStateHolder.stateStore.selectedTabId ?: return
            val url = tabStateHolder.stateStore.getTab(id)?.sessionState?.error?.failingUrl
                ?.takeIf { it.isNotBlank() } ?: return
            tabStateHolder.stateStore.updateTab(id) {
                it.copy(sessionState = it.sessionState.copy(error = null))
            }
            emission = tabStateHolder.prepareSnapshotEmissionLocked()
            id to url
        }
        emission?.let(tabStateHolder::publishSnapshotEmission)
        val session = sessionFactory.acquireOrCreateSession(targetId, skipFallbackLoad = true) ?: return
        privacyCoordinator.allowHttpsOnlyBypassAndReload(targetId, failingUrl, session)
    }
}
