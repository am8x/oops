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
import com.common.oops.core.browser.BrowserController
import com.common.oops.core.browser.BrowserInteractionController
import com.common.oops.core.browser.BrowserNavigationController
import com.common.oops.core.browser.BrowserPrivacyController
import com.common.oops.core.browser.BrowserSessionPersistenceBridge
import com.common.oops.core.browser.BrowserSurfaceHost
import com.common.oops.core.browser.BrowserTabController
import com.common.oops.core.browser.FindInPageController
import com.common.oops.core.browser.SiteSecurityController
import com.common.oops.core.browser.internal.downloads.DownloadHandoffHandler
import com.common.oops.core.browser.internal.engine.EngineSessionAdapter
import com.common.oops.core.browser.internal.engine.EngineStorageGateway
import com.common.oops.core.browser.internal.engine.GeckoRuntimeManager
import com.common.oops.core.browser.internal.engine.GeckoTabSessionCoordinator
import com.common.oops.core.browser.internal.engine.LowMemoryStateProvider
import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import com.common.oops.core.browser.internal.engine.NetworkMeteredChecker
import com.common.oops.core.browser.internal.finder.GeckoFindInPageHelper
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.state.TabRecord
import com.common.oops.core.browser.internal.thumbnails.TabThumbnailStore
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.common.network.di.ApplicationScope
import com.common.oops.core.model.browser.BrowserDownloadEvent
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.BrowserSessionState
import com.common.oops.core.model.browser.ContextMenuTarget
import com.common.oops.core.model.browser.NavigationTrigger
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified `@Singleton` [BrowserController] composing dedicated role coordinators via Kotlin
 * interface delegation while [BrowserModule] binds role-scoped interfaces directly to each coordinator.
 */
@Singleton
internal class GeckoBrowserController private constructor(
    private val graph: GeckoBrowserCoordinatorGraph,
    private val mainThreadDispatcher: MainThreadDispatcher,
) : BrowserController,
    BrowserNavigationController by graph.navigationCoordinator,
    BrowserTabController by graph.tabOperationsCoordinator,
    BrowserPrivacyController by graph.privacyCoordinator,
    SiteSecurityController by graph.siteSecurityController,
    FindInPageController by graph.findInPageHelper,
    BrowserInteractionController by graph.interactionCoordinator,
    BrowserSessionPersistenceBridge by graph.persistenceCoordinator {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        runtime: Lazy<GeckoRuntime>,
        runtimeManager: GeckoRuntimeManager,
        mainThreadDispatcher: MainThreadDispatcher,
        storageGateway: EngineStorageGateway,
        networkMeteredChecker: NetworkMeteredChecker,
        @ApplicationScope appScope: CoroutineScope,
        @Dispatcher(OopsDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        downloadHandoffHandler: DownloadHandoffHandler,
        thumbnailStore: TabThumbnailStore,
        lowMemoryStateProvider: LowMemoryStateProvider,
    ) : this(
        graph = GeckoBrowserCoordinatorGraph(
            appContext = appContext,
            runtime = runtime,
            runtimeManager = runtimeManager,
            mainThreadDispatcher = mainThreadDispatcher,
            storageGateway = storageGateway,
            networkMeteredChecker = networkMeteredChecker,
            appScope = appScope,
            ioDispatcher = ioDispatcher,
            downloadHandoffHandler = downloadHandoffHandler,
            thumbnailStore = thumbnailStore,
            onLowMemoryTrim = lowMemoryStateProvider::onTrimMemory,
        ),
        mainThreadDispatcher = mainThreadDispatcher,
    )

    init {
        graph.controllerProviderRef = this
    }

    internal val navigationCoordinator: GeckoNavigationCoordinator get() = graph.navigationCoordinator
    internal val tabOperationsCoordinator: GeckoTabOperationsCoordinator get() = graph.tabOperationsCoordinator
    internal val privacyCoordinator: GeckoPrivacyPolicyCoordinator get() = graph.privacyCoordinator
    internal val siteSecurityController: GeckoSiteSecurityController get() = graph.siteSecurityController
    internal val findInPageHelper: GeckoFindInPageHelper get() = graph.findInPageHelper
    internal val interactionCoordinator: GeckoInteractionCoordinator get() = graph.interactionCoordinator
    internal val persistenceCoordinator: GeckoSessionPersistenceCoordinator get() = graph.persistenceCoordinator
    internal val sessionCoordinator: GeckoTabSessionCoordinator get() = graph.sessionCoordinator

    override val surfaceHost: BrowserSurfaceHost = graph.sessionCoordinator

    internal fun openChildTabFromNewSession(parentTabId: String, initialUrl: String): GeckoSession = graph.sessionFactory.openChildTabFromNewSession(parentTabId, initialUrl)

    internal fun isInitialLoad(tabId: String): Boolean = graph.tabStateHolder.isInitialLoad(tabId)
    internal fun resetInitialLoad(tabId: String) = graph.tabStateHolder.resetInitialLoad(tabId)
    internal fun markNonInitialLoad(tabId: String) = graph.tabStateHolder.markNonInitialLoad(tabId)
    internal fun setPageLoadingUrl(tabId: String, url: String) = graph.tabStateHolder.setPageLoadingUrl(tabId, url)
    internal fun pageLoadingUrl(tabId: String): String? = graph.tabStateHolder.pageLoadingUrl(tabId)

    internal fun onContextMenuRequested(target: ContextMenuTarget) {
        graph.tabStateHolder.contextMenuRequestFlow.value = target
    }

    internal fun emitDownloadEvent(event: BrowserDownloadEvent) = graph.interactionCoordinator.emitDownloadEvent(event)

    internal fun currentUrlForTab(tabId: String): String = graph.tabStateHolder.currentUrlForTab(tabId)
    internal fun currentTitleForTab(tabId: String): String = graph.tabStateHolder.currentTitleForTab(tabId)

    internal fun emitVisitedPageIfNormal(tabId: String, url: String, title: String) = graph.tabStateHolder.historyEmitter.emitVisitedPageIfNormal(url, title, isTabPrivate(tabId))

    internal fun captureThumbnailIfSelected(tabId: String) {
        if (graph.tabStateHolder.selectedTabId() == tabId) {
            mainThreadDispatcher.run { graph.thumbnailHelper.capture(tabId) }
        }
    }

    internal fun clearFinderForTab(tabId: String) = graph.tabStateHolder.clearFindInPageForTab(tabId)
    internal fun clearFindInPageForTab(tabId: String) = graph.tabStateHolder.clearFindInPageForTab(tabId)

    internal fun updateTabRecord(tabId: String, transform: (TabRecord) -> TabRecord) = graph.tabStateHolder.updateTabRecord(tabId, transform)

    internal fun updateTabSessionState(tabId: String, transform: (BrowserSessionState) -> BrowserSessionState) = graph.tabStateHolder.updateTabSessionState(tabId, transform)

    internal fun recoverCrashedTabIfNeeded(tabId: String) = graph.tabOperationsCoordinator.recoverCrashedTabIfNeeded(tabId)

    internal fun onNavigationRequested(tabId: String, trigger: NavigationTrigger) = graph.navigationCoordinator.onNavigationRequested(tabId, trigger)

    internal fun onNonPageAction(tabId: String) = graph.navigationCoordinator.onNonPageAction(tabId)

    internal fun onPageStarted(tabId: String, progressStart: Int) = graph.navigationCoordinator.onPageStarted(tabId, progressStart)

    internal fun onProgressChanged(tabId: String, progress: Int) = graph.navigationCoordinator.onProgressChanged(tabId, progress)

    internal fun onPageStopped(tabId: String, success: Boolean, hasRealPage: Boolean, progressStop: Int) = graph.navigationCoordinator.onPageStopped(tabId, success, hasRealPage, progressStop)

    internal fun onLoadError(tabId: String, uri: String?, errorType: BrowserErrorType) = graph.navigationCoordinator.onLoadError(tabId, uri, errorType)

    internal fun markFirstFramePainted(tabId: String) = graph.navigationCoordinator.markFirstFramePainted(tabId)

    internal fun updateSerializedSessionState(tabId: String, serializedState: String) = graph.navigationCoordinator.updateSerializedSessionState(tabId, serializedState)

    internal fun isTabPrivate(tabId: String): Boolean = graph.tabStateHolder.isTabPrivate(tabId)

    internal fun onCrossOriginNavigation(tabId: String, newOrigin: String) = graph.navigationCoordinator.onCrossOriginNavigation(tabId, newOrigin)

    internal fun onLocationSecurityUpdated(
        tabId: String,
        url: String,
        perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
    ) = graph.navigationCoordinator.onLocationSecurityUpdated(tabId, url, perms)

    internal fun onSecurityChanged(
        tabId: String,
        securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
    ) = graph.navigationCoordinator.onSecurityChanged(tabId, securityInfo)

    internal fun onContentBlocked(
        tabId: String,
        event: ContentBlocking.BlockEvent,
        session: EngineSessionAdapter? = null,
    ) = graph.siteSecurityController.onContentBlocked(tabId, event, session)

    internal fun onCookieBannerDetected(tabId: String) = graph.siteSecurityController.onCookieBannerDetected(tabId)

    internal fun onCookieBannerHandled(tabId: String) = graph.siteSecurityController.onCookieBannerHandled(tabId)
}
