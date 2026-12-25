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
package com.common.oops.core.browser.testing

import com.common.oops.core.browser.BrowserController
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BrowserDownloadEvent
import com.common.oops.core.model.browser.BrowserExternalUriEvent
import com.common.oops.core.model.browser.BrowserInteractionRequest
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.ContextMenuTarget
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.model.browser.PersistedTab
import com.common.oops.core.model.browser.SitePermissionEntry
import com.common.oops.core.model.browser.SitePermissionScope
import com.common.oops.core.model.browser.SitePermissionState
import com.common.oops.core.model.browser.SiteSecurityInfo
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.browser.VisitedPageEvent
import com.common.oops.core.model.data.AdBlockerPolicy
import com.common.oops.core.model.data.BrowsingDataCategory
import com.common.oops.core.model.data.CookieBannerMode
import com.common.oops.core.model.data.DarkThemeConfig
import com.common.oops.core.model.data.DohProtectionLevel
import com.common.oops.core.model.data.HttpsOnlyMode
import com.common.oops.core.model.data.SitePermissionSettings
import com.common.oops.core.model.data.TrackingProtectionLevel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Full-featured fake implementing [BrowserController] and all decomposed role interfaces
 * for JVM and Hilt tests across `:core:data`, `:feature:browser:impl`, and `:app`.
 */
@Singleton
class FakeBrowserController @Inject constructor(
    override val surfaceHost: FakeBrowserSurfaceHost,
) : BrowserController {

    constructor() : this(FakeBrowserSurfaceHost())

    val mutableTabsState = MutableStateFlow(BrowserTabsSnapshot())
    override val tabsState: StateFlow<BrowserTabsSnapshot> = mutableTabsState.asStateFlow()

    val mutableActiveProgressState = MutableStateFlow(ActiveTabProgressState())
    override val activeProgressState: StateFlow<ActiveTabProgressState> = mutableActiveProgressState.asStateFlow()

    var navigationFrameRenderedCount: Int = 0
        private set

    override fun onNavigationFrameRendered() {
        navigationFrameRenderedCount++
    }

    val mutableActiveLoadingTabId = MutableStateFlow<String?>(null)
    val activeLoadingTabId: StateFlow<String?> = mutableActiveLoadingTabId.asStateFlow()

    val mutableActiveNavigationState = MutableStateFlow(ActiveTabNavigationState())
    override val activeNavigationState: StateFlow<ActiveTabNavigationState> = mutableActiveNavigationState.asStateFlow()

    val mutableActiveSiteSecurityState = MutableStateFlow<SiteSecurityInfo?>(null)
    override val activeSiteSecurityState: StateFlow<SiteSecurityInfo?> = mutableActiveSiteSecurityState.asStateFlow()

    val mutableContextMenuRequest = MutableStateFlow<ContextMenuTarget?>(null)
    override val contextMenuRequest: StateFlow<ContextMenuTarget?> = mutableContextMenuRequest.asStateFlow()

    val mutableInteractionRequest = MutableStateFlow<BrowserInteractionRequest?>(null)
    override val interactionRequest: StateFlow<BrowserInteractionRequest?> = mutableInteractionRequest.asStateFlow()

    private val _persistedSnapshot = MutableSharedFlow<List<PersistedTab>>(
        replay = 1,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val persistedSnapshot: Flow<List<PersistedTab>> = _persistedSnapshot.asSharedFlow()

    private val _visitedPages = MutableSharedFlow<VisitedPageEvent>(extraBufferCapacity = 16)
    override val visitedPages: Flow<VisitedPageEvent> = _visitedPages.asSharedFlow()

    private val _externalUriEvents = MutableSharedFlow<BrowserExternalUriEvent>(extraBufferCapacity = 16)
    override val externalUriEvents: Flow<BrowserExternalUriEvent> = _externalUriEvents.asSharedFlow()

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val userMessages: Flow<String> = _userMessages.asSharedFlow()

    private val _downloadEvents = MutableSharedFlow<BrowserDownloadEvent>(extraBufferCapacity = 16)
    override val downloadEvents: Flow<BrowserDownloadEvent> = _downloadEvents.asSharedFlow()

    private val _privateSessionEndedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override val privateSessionEndedEvents: Flow<Unit> = _privateSessionEndedEvents.asSharedFlow()

    val loadedUrls = mutableListOf<String>()
    val navigationTriggers = mutableListOf<Pair<String, NavigationTrigger>>()
    val openedUrls = mutableListOf<String>()
    val openedTabs = mutableListOf<OpenedTabCall>()
    val selectedTabCalls = mutableListOf<String>()
    val closedTabIds = mutableListOf<String>()
    val closedBatchHistory = mutableListOf<Set<String>>()
    val purgedBatches = mutableListOf<Set<String>>()
    val speculativePrepareCalls = mutableListOf<Pair<Boolean, String?>>()
    val findQueries = mutableListOf<String>()
    val findNextDirections = mutableListOf<Boolean>()
    val directDownloads = mutableListOf<Triple<String, String?, Boolean>>()
    val trimMemoryLevels = mutableListOf<Int>()
    var restoredTabs: List<PersistedTab> = emptyList()
    var persistedTabsSnapshot: List<PersistedTab> = emptyList()
    var backPressedConsumed: Boolean = false
    var reloadCount: Int = 0
    var stopCount: Int = 0
    var goBackCount: Int = 0
    var goForwardCount: Int = 0
    var exitFullscreenCount: Int = 0
    var undoCloseCount: Int = 0
    var speculativeClearCount: Int = 0
    var findStartCount: Int = 0
    var findClearCount: Int = 0
    var flushCount: Int = 0
    var warmUpCount: Int = 0
    var captureThumbnailCount: Int = 0
    var httpsOnlyBypassCount: Int = 0
    var trackingCalls: Int = 0
    var httpsOnlyCalls: Int = 0
    var lastDesktopMode: Boolean? = null
    val desktopModeCalls = mutableListOf<Boolean>()
    var lastZoomPercent: Int? = null

    private var nextTabCounter = 1
    private var undoRemovedTabs: List<TabSummary> = emptyList()
    private var undoPreviousSelectedId: String? = null

    data class OpenedTabCall(
        val id: String,
        val url: String?,
        val parentTabId: String?,
        val select: Boolean,
        val isPrivate: Boolean,
    )

    override fun loadUrl(url: String) {
        loadedUrls += url
        mutableActiveNavigationState.value = mutableActiveNavigationState.value.copy(
            url = url,
            error = null,
        )
    }

    override fun reload() {
        reloadCount++
    }

    override fun stopLoading() {
        stopCount++
    }

    override fun goBack() {
        goBackCount++
    }

    override fun goForward() {
        goForwardCount++
    }

    override fun exitFullscreen() {
        exitFullscreenCount++
    }

    override fun setDesktopMode(enabled: Boolean) {
        lastDesktopMode = enabled
        desktopModeCalls += enabled
        mutableActiveNavigationState.value = mutableActiveNavigationState.value.copy(
            isDesktopMode = enabled,
        )
    }

    override fun setZoomPercent(zoomPercent: Int) {
        lastZoomPercent = zoomPercent
        mutableActiveNavigationState.value = mutableActiveNavigationState.value.copy(
            zoomLevel = zoomPercent,
        )
    }

    override suspend fun processBackPressed(): Boolean = backPressedConsumed

    override fun openNewTab(
        url: String?,
        parentTabId: String?,
        select: Boolean,
        isPrivate: Boolean,
    ): String {
        val id = "fake-tab-${nextTabCounter++}"
        openedTabs += OpenedTabCall(id, url, parentTabId, select, isPrivate)
        val now = System.currentTimeMillis()
        val summary = TabSummary(
            id = id,
            url = url.orEmpty(),
            title = "",
            createdAtEpochMs = now,
            lastAccessedAtEpochMs = now,
            parentTabId = parentTabId,
            isPrivate = isPrivate,
        )
        val current = mutableTabsState.value
        mutableTabsState.value = current.copy(
            tabs = current.tabs + summary,
            selectedTabId = if (select) id else current.selectedTabId,
        )
        if (select) {
            mutableActiveNavigationState.value = ActiveTabNavigationState(
                url = url.orEmpty(),
                isPrivate = isPrivate,
                isDesktopMode = false,
            )
        }
        return id
    }

    override fun navigate(url: String, trigger: NavigationTrigger) {
        navigationTriggers += url to trigger
        openUrlInActiveOrNewTab(url)
    }

    override fun openUrlInActiveOrNewTab(url: String) {
        openedUrls += url
        if (mutableTabsState.value.selectedTabId == null) {
            openNewTab(url = url, select = true)
        } else {
            loadUrl(url)
        }
    }

    override fun selectTab(tabId: String) {
        selectedTabCalls += tabId
        val current = mutableTabsState.value
        val index = current.tabs.indexOfFirst { it.id == tabId }
        if (index >= 0) {
            val updated = current.tabs.toMutableList()
            val target = updated[index]
            if (target.isArchived) {
                updated[index] = target.copy(isArchived = false)
            }
            mutableTabsState.value = current.copy(tabs = updated, selectedTabId = tabId)
        }
    }

    override fun archiveTab(tabId: String, selectParentIfExists: Boolean): Boolean {
        val current = mutableTabsState.value
        val index = current.tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return false
        val target = current.tabs[index]
        if (target.isArchived) return false
        closedTabIds += tabId
        undoPreviousSelectedId = current.selectedTabId
        undoRemovedTabs = if (target.isPrivate) emptyList() else listOf(target)
        val shouldArchive = !target.isPrivate &&
            target.url.isNotBlank() &&
            !target.url.equals("about:blank", ignoreCase = true)
        val remaining = current.tabs.toMutableList()
        if (shouldArchive) {
            remaining[index] = target.copy(isArchived = true)
        } else {
            remaining.removeAt(index)
        }
        val nextSelected = if (current.selectedTabId == tabId) {
            remaining.firstOrNull { !it.isArchived && it.isPrivate == target.isPrivate }?.id
        } else {
            current.selectedTabId
        }
        mutableTabsState.value = BrowserTabsSnapshot(tabs = remaining, selectedTabId = nextSelected)
        return true
    }

    override fun archiveTabs(tabIds: Set<String>): Int {
        if (tabIds.isEmpty()) return 0
        val current = mutableTabsState.value
        val affected = current.tabs.filter { it.id in tabIds && !it.isArchived }
        if (affected.isEmpty()) return 0
        closedBatchHistory += tabIds
        undoPreviousSelectedId = current.selectedTabId
        undoRemovedTabs = affected.filterNot { it.isPrivate }
        val remaining = current.tabs.mapNotNull { tab ->
            if (tab.id !in tabIds || tab.isArchived) {
                tab
            } else if (!tab.isPrivate && tab.url.isNotBlank() && !tab.url.equals("about:blank", ignoreCase = true)) {
                tab.copy(isArchived = true)
            } else {
                null
            }
        }
        val nextSelected = if (current.selectedTabId in tabIds) {
            remaining.firstOrNull { !it.isArchived }?.id
        } else {
            current.selectedTabId
        }
        mutableTabsState.value = BrowserTabsSnapshot(tabs = remaining, selectedTabId = nextSelected)
        return affected.size
    }

    override fun closeTab(tabId: String, selectParentIfExists: Boolean): Boolean {
        val current = mutableTabsState.value
        val target = current.tabs.firstOrNull { it.id == tabId } ?: return false
        closedTabIds += tabId
        undoPreviousSelectedId = current.selectedTabId
        undoRemovedTabs = if (target.isPrivate) emptyList() else listOf(target)
        val remaining = current.tabs.filterNot { it.id == tabId }
        val nextSelected = if (current.selectedTabId == tabId) {
            remaining.firstOrNull { it.isPrivate == target.isPrivate }?.id
        } else {
            current.selectedTabId
        }
        mutableTabsState.value = BrowserTabsSnapshot(tabs = remaining, selectedTabId = nextSelected)
        return true
    }

    override fun closeTabs(tabIds: Set<String>): Int {
        if (tabIds.isEmpty()) return 0
        val current = mutableTabsState.value
        val removed = current.tabs.filter { it.id in tabIds }
        if (removed.isEmpty()) return 0
        closedBatchHistory += tabIds
        undoPreviousSelectedId = current.selectedTabId
        undoRemovedTabs = removed.filterNot { it.isPrivate }
        val remaining = current.tabs.filterNot { it.id in tabIds }
        val nextSelected = if (current.selectedTabId in tabIds) {
            remaining.firstOrNull()?.id
        } else {
            current.selectedTabId
        }
        mutableTabsState.value = BrowserTabsSnapshot(tabs = remaining, selectedTabId = nextSelected)
        return removed.size
    }

    override fun undoCloseTabs(): Boolean {
        undoCloseCount++
        if (undoRemovedTabs.isEmpty()) return false
        val current = mutableTabsState.value
        mutableTabsState.value = BrowserTabsSnapshot(
            tabs = current.tabs + undoRemovedTabs,
            selectedTabId = undoPreviousSelectedId ?: current.selectedTabId,
        )
        undoRemovedTabs = emptyList()
        return true
    }

    override fun clearUndoSnapshot() {
        undoRemovedTabs = emptyList()
        undoPreviousSelectedId = null
    }

    override fun purgeExpiredTabs(tabIds: Set<String>) {
        if (tabIds.isEmpty()) return
        purgedBatches += tabIds
        val current = mutableTabsState.value
        mutableTabsState.value = current.copy(tabs = current.tabs.filterNot { it.id in tabIds })
    }

    override fun prepareSpeculativeSession(isPrivate: Boolean, speculativeUrl: String?) {
        speculativePrepareCalls += isPrivate to speculativeUrl
    }

    override fun clearSpeculativeSession() {
        speculativeClearCount++
    }

    override fun captureActiveThumbnail() {
        captureThumbnailCount++
    }

    override fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        trackingCalls++
    }

    override fun setHttpsOnlyMode(mode: HttpsOnlyMode) {
        httpsOnlyCalls++
    }

    override fun setDohSettings(level: DohProtectionLevel, providerUri: String) = Unit

    override fun setGlobalPrivacyControlEnabled(enabled: Boolean) = Unit

    override fun setSitePermissionSettings(settings: SitePermissionSettings) = Unit

    val preferredColorSchemeHistory = mutableListOf<DarkThemeConfig>()
    val adBlockerPolicyHistory = mutableListOf<AdBlockerPolicy>()
    val forceDarkThemeHistory = mutableListOf<Boolean>()

    override fun setCookieBannerMode(normalMode: CookieBannerMode, privateMode: CookieBannerMode) = Unit

    override fun setPreferredColorScheme(darkThemeConfig: DarkThemeConfig) {
        preferredColorSchemeHistory += darkThemeConfig
    }

    override fun setAdBlockerPolicy(policy: AdBlockerPolicy) {
        adBlockerPolicyHistory += policy
    }

    override fun setForceDarkThemeEnabled(enabled: Boolean) {
        forceDarkThemeHistory += enabled
    }

    override fun allowHttpsOnlyBypassAndReload() {
        httpsOnlyBypassCount++
    }

    override suspend fun clearEngineData(categories: Set<BrowsingDataCategory>): Result<Unit> = Result.success(Unit)

    override suspend fun getSitePermissions(origin: String, isPrivate: Boolean): List<SitePermissionEntry> = emptyList()

    override suspend fun setSitePermission(
        origin: String,
        scope: SitePermissionScope,
        decision: SitePermissionState,
        isPrivate: Boolean,
    ) = Unit

    override suspend fun setTrackingProtectionException(origin: String, exempt: Boolean, isPrivate: Boolean) = Unit

    override suspend fun setCookieBannerException(domain: String, exempt: Boolean, isPrivate: Boolean) = Unit

    override suspend fun clearSiteData(domain: String): Result<Unit> = Result.success(Unit)

    override fun startFindInPage() {
        findStartCount++
    }

    override fun findInPage(query: String) {
        findQueries += query
    }

    override fun findNextInPage(forward: Boolean) {
        findNextDirections += forward
    }

    override fun clearFindInPage() {
        findClearCount++
    }

    override fun dismissScriptPrompt(requestId: String) {
        if (mutableInteractionRequest.value?.requestId == requestId) {
            mutableInteractionRequest.value = null
        }
    }

    override fun confirmScriptDialog(requestId: String, accepted: Boolean) = dismissScriptPrompt(requestId)

    override fun submitScriptPrompt(requestId: String, value: String?) = dismissScriptPrompt(requestId)

    override fun resolveChoicePrompt(requestId: String, selectedIds: List<String>?) = dismissScriptPrompt(requestId)

    override fun resolveDateTimePrompt(requestId: String, value: String?) = dismissScriptPrompt(requestId)

    override fun resolveColorPrompt(requestId: String, color: String?) = dismissScriptPrompt(requestId)

    override fun resolveAuthPrompt(requestId: String, username: String?, password: String?) = dismissScriptPrompt(requestId)

    override fun resolveFileUpload(requestId: String, uriStrings: List<String>) = dismissScriptPrompt(requestId)

    override fun resolveOsPermission(requestId: String, grants: Map<String, Boolean>) = dismissScriptPrompt(requestId)

    override fun resolveSitePermission(requestId: String, allow: Boolean) = dismissScriptPrompt(requestId)

    override fun resolveDownload(requestId: String, confirmed: Boolean) = dismissScriptPrompt(requestId)

    override fun dismissContextMenu() {
        mutableContextMenuRequest.value = null
    }

    override fun startDownloadFromUrl(url: String, fileName: String?, isPrivate: Boolean) {
        directDownloads += Triple(url, fileName, isPrivate)
    }

    override fun restorePersistedSnapshot(tabs: List<PersistedTab>) {
        restoredTabs = tabs
    }

    override fun currentPersistedSnapshot(): List<PersistedTab> = persistedTabsSnapshot

    override fun flushActiveSessionState() {
        flushCount++
    }

    override fun trimMemory(level: Int) {
        trimMemoryLevels += level
    }

    override fun warmUp() {
        warmUpCount++
    }

    fun tryEmitPersistedSnapshot(tabs: List<PersistedTab>) {
        persistedTabsSnapshot = tabs
        _persistedSnapshot.tryEmit(tabs)
    }

    suspend fun emitPersistedSnapshot(tabs: List<PersistedTab>) {
        persistedTabsSnapshot = tabs
        _persistedSnapshot.emit(tabs)
    }

    suspend fun emitVisitedPage(event: VisitedPageEvent) {
        _visitedPages.emit(event)
    }

    suspend fun emitExternalUri(event: BrowserExternalUriEvent) {
        _externalUriEvents.emit(event)
    }

    suspend fun emitUserMessage(message: String) {
        _userMessages.emit(message)
    }

    suspend fun emitDownloadEvent(event: BrowserDownloadEvent) {
        _downloadEvents.emit(event)
    }

    suspend fun emitPrivateSessionEnded() {
        _privateSessionEndedEvents.emit(Unit)
    }
}
