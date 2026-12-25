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

import android.content.ComponentCallbacks2
import com.common.oops.core.browser.BrowserTabController
import com.common.oops.core.browser.internal.engine.GeckoSessionAdapter
import com.common.oops.core.browser.internal.engine.GeckoSessionFactory
import com.common.oops.core.browser.internal.engine.GeckoTabSessionCoordinator
import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import com.common.oops.core.browser.internal.finder.FindInPageMapper
import com.common.oops.core.browser.internal.security.SiteSecurityMapper
import com.common.oops.core.browser.internal.state.ActiveTabProgressPublisher
import com.common.oops.core.browser.internal.state.GeckoSessionHolder
import com.common.oops.core.browser.internal.state.MultiTabStateStore
import com.common.oops.core.browser.internal.state.TabRecord
import com.common.oops.core.browser.internal.thumbnails.GeckoTabThumbnailHelper
import com.common.oops.core.browser.internal.thumbnails.TabThumbnailStore
import com.common.oops.core.model.browser.BrowserError
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.model.browser.PersistedTab
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoSession
import kotlin.coroutines.resume

/**
 * Coordinates multi-tab lifecycle commands (open/select/close/undo/purge), memory-trim session
 * eviction, persistence snapshot restoration, and thumbnail captures.
 */
internal class GeckoTabOperationsCoordinator(
    private val stateHolder: GeckoTabStateHolder,
    private val sessionFactory: GeckoSessionFactory,
    private val navigationCoordinator: GeckoNavigationCoordinator,
    private val sessionCoordinator: GeckoTabSessionCoordinator,
    private val privacyCoordinator: GeckoPrivacyPolicyCoordinator,
    private val thumbnailHelper: GeckoTabThumbnailHelper,
    private val thumbnailStore: TabThumbnailStore,
    private val mainThreadDispatcher: MainThreadDispatcher,
    private val acquireSessionForTab: (String) -> Unit = { tabId -> sessionFactory.acquireOrCreateSession(tabId) },
    private val acquireNewTabSession: (String, Boolean) -> GeckoSession? = { tabId, skipFallbackLoad ->
        sessionFactory.acquireOrCreateSession(tabId = tabId, skipFallbackLoad = skipFallbackLoad)
    },
    private val syncAttachedViewForTab: (String?) -> Unit = { tabId -> sessionCoordinator.syncAttachedView(tabId) },
    private val deleteThumbnailFiles: (List<String>) -> Unit = { ids -> thumbnailStore.deleteThumbnails(ids) },
    private val onRemoveZoomPort: (String) -> Unit = {},
) : BrowserTabController {
    override val tabsState: StateFlow<BrowserTabsSnapshot> = stateHolder.tabsState

    private val deferredUndoThumbnailIds = mutableSetOf<String>()
    private val crashRecoveryAttemptsMs = HashMap<String, Long>()

    private data class CloseTabResult(
        val removed: TabRecord,
        val session: GeckoSession?,
        val privateSessionEnded: Boolean,
        val nextSelectedId: String?,
        val immediateThumbnailDeletes: List<String>,
    )

    private data class CloseTabsResult(
        val removed: List<TabRecord>,
        val sessions: List<GeckoSession>,
        val privateSessionEnded: Boolean,
        val nextSelectedId: String?,
        val immediateThumbnailDeletes: List<String>,
    )

    override fun openNewTab(
        url: String?,
        parentTabId: String?,
        select: Boolean,
        isPrivate: Boolean,
    ): String {
        val previousSelectedId = stateHolder.selectedTabId()
        if (select && previousSelectedId != null) {
            thumbnailHelper.capture(previousSelectedId)
        }

        val (created, effectiveSelect, emission) = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.openNewTab(
                url = url,
                parentTabId = parentTabId,
                select = select,
                isPrivate = isPrivate,
            )
            val isSelected = select || previousSelectedId == null
            stateHolder.sessionHolders.getOrPut(record.id) {
                GeckoSessionHolder()
            }
            if (isSelected) {
                stateHolder.progressPublisher.onTabSelected(
                    tabId = record.id,
                    defaultHasPaintedFirstFrame = url.isNullOrBlank(),
                )
            }
            Triple(record, isSelected, stateHolder.prepareSnapshotEmissionLocked())
        }
        stateHolder.publishSnapshotEmission(emission)
        if (!url.isNullOrBlank()) {
            navigationCoordinator.onNavigationRequested(created.id, NavigationTrigger.NewTabOpen)
        }

        if (!url.isNullOrBlank() || effectiveSelect) {
            val session = acquireNewTabSession(created.id, !url.isNullOrBlank())
            if (effectiveSelect) {
                stateHolder.lifecycleCoordinator.onTabActivated(created.id, previousSelectedId)
            }
            syncAttachedViewForTab(stateHolder.selectedTabId())
            if (!url.isNullOrBlank() && session != null) {
                mainThreadDispatcher.run { session.loadUri(url) }
            }
        } else {
            syncAttachedViewForTab(stateHolder.selectedTabId())
        }
        return created.id
    }

    fun openUrlInActiveOrNewTab(url: String) {
        if (url.isBlank()) return
        val hasSelected = stateHolder.selectedTabId() != null
        if (hasSelected) {
            navigationCoordinator.loadUrl(url)
        } else {
            openNewTab(url = url, parentTabId = null, select = true, isPrivate = false)
        }
    }

    override fun selectTab(tabId: String) {
        selectTabInternal(tabId = tabId, capturePreviousThumbnail = true)
    }

    override fun selectTabWithoutThumbnailCapture(tabId: String) {
        selectTabInternal(tabId = tabId, capturePreviousThumbnail = false)
    }

    private fun selectTabInternal(tabId: String, capturePreviousThumbnail: Boolean) {
        val previousSelectedId = stateHolder.selectedTabId()
        if (previousSelectedId != null && previousSelectedId != tabId) {
            if (capturePreviousThumbnail) {
                thumbnailHelper.capture(previousSelectedId)
            }
            val prev = synchronized(stateHolder.stateLock) {
                stateHolder.stateStore.updateTab(previousSelectedId) { record ->
                    record.copy(
                        sessionState = record.sessionState.copy(
                            findInPage = FindInPageMapper.cleared(),
                        ),
                    )
                }
                stateHolder.sessionHolders[previousSelectedId]?.session
            }
            prev?.let { session ->
                mainThreadDispatcher.run { session.finder.clear() }
            }
        }

        val (selectedRecord, emission) = synchronized(stateHolder.stateLock) {
            if (!stateHolder.stateStore.selectTab(tabId)) return
            val tab = stateHolder.stateStore.getTab(tabId)
            stateHolder.progressPublisher.onTabSelected(
                tabId = tabId,
                defaultHasPaintedFirstFrame = if (tab?.isCrashed == true) {
                    false
                } else {
                    tab?.sessionState?.hasPaintedFirstFrame ?: true
                },
            )
            tab to stateHolder.prepareSnapshotEmissionLocked()
        }
        stateHolder.publishSnapshotEmission(emission)
        if (selectedRecord != null) {
            privacyCoordinator.onTabSelected(tabId, SiteSecurityMapper.extractHost(selectedRecord.sessionState.currentUrl))
        }
        if (selectedRecord != null) {
            if (selectedRecord.isCrashed) {
                recoverCrashedTabIfNeeded(tabId)
            } else {
                sessionFactory.acquireOrCreateSession(tabId)
                stateHolder.lifecycleCoordinator.onTabActivated(tabId, previousSelectedId)
            }
        }
        sessionCoordinator.syncAttachedView(stateHolder.selectedTabId())
    }

    fun onAppForegrounded() {
        stateHolder.updateAppForeground(true)
        stateHolder.selectedTabId()?.let(::recoverCrashedTabIfNeeded)
    }

    fun onAppStopped() {
        stateHolder.updateAppForeground(false)
    }

    /**
     * Reloads a tab whose GeckoSession was crashed/killed (for example a renderer process
     * reclaimed by the OS while the app sat in the background). Without this recovery the
     * attached view is left empty and the user only sees a blank canvas.
     */
    fun recoverCrashedTabIfNeeded(tabId: String) {
        val now = System.currentTimeMillis()
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val urlToLoad = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.getTab(tabId) ?: return
            if (!record.isCrashed) return
            val url = record.sessionState.currentUrl
            val lastAttemptAt = crashRecoveryAttemptsMs[tabId] ?: 0L
            val canRetry = url.isNotBlank() &&
                (lastAttemptAt == 0L || now - lastAttemptAt >= CRASH_RECOVERY_RETRY_WINDOW_MS)
            if (url.isBlank()) {
                stateHolder.stateStore.updateTab(tabId) {
                    it.copy(
                        isCrashed = false,
                        sessionState = it.sessionState.copy(isCrashed = false),
                    )
                }
                emission = stateHolder.prepareSnapshotEmissionLocked()
                return@synchronized null
            }
            if (!canRetry) {
                stateHolder.stateStore.updateTab(tabId) {
                    it.copy(
                        isCrashed = false,
                        sessionState = it.sessionState.copy(
                            isCrashed = false,
                            error = BrowserError(failingUrl = url, type = BrowserErrorType.UNKNOWN),
                        ),
                    )
                }
                emission = stateHolder.prepareSnapshotEmissionLocked()
                return@synchronized null
            }
            crashRecoveryAttemptsMs[tabId] = now
            stateHolder.sessionHolders.getOrPut(tabId) { GeckoSessionHolder() }.apply {
                awaitingExternalOpen = false
                isInitialLoad = true
            }
            stateHolder.stateStore.updateTab(tabId) {
                it.copy(
                    isCrashed = false,
                    sessionState = it.sessionState.copy(
                        isCrashed = false,
                        error = null,
                    ),
                )
            }
            emission = stateHolder.prepareSnapshotEmissionLocked()
            url
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        val url = urlToLoad ?: return
        stateHolder.progressPublisher.setHasPaintedFirstFrame(tabId, false) {
            stateHolder.selectedTabId() == tabId
        }
        val session = sessionFactory.acquireOrCreateSession(
            tabId = tabId,
            skipFallbackLoad = true,
            restoreSavedState = false,
        )
        if (session == null) {
            var failureEmission: GeckoTabStateHolder.SnapshotEmission? = null
            synchronized(stateHolder.stateLock) {
                stateHolder.stateStore.updateTab(tabId) {
                    it.copy(
                        sessionState = it.sessionState.copy(
                            isLoading = false,
                            error = BrowserError(failingUrl = url, type = BrowserErrorType.UNKNOWN),
                        ),
                    )
                }
                failureEmission = stateHolder.prepareSnapshotEmissionLocked()
            }
            failureEmission?.let(stateHolder::publishSnapshotEmission)
            stateHolder.progressPublisher.setHasPaintedFirstFrame(tabId, true) {
                stateHolder.selectedTabId() == tabId
            }
            return
        }
        val selectedId = stateHolder.selectedTabId()
        if (selectedId == tabId) {
            stateHolder.lifecycleCoordinator.onTabActivated(tabId, null)
        }
        mainThreadDispatcher.run {
            if (session.isOpen) {
                session.loadUri(url)
            }
        }
        sessionCoordinator.syncAttachedView(selectedId)
    }

    override fun closeTab(tabId: String, selectParentIfExists: Boolean): Boolean {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val result = synchronized(stateHolder.stateLock) {
            val hadPrivate = stateHolder.stateStore.hasPrivateTabs()
            val closed = stateHolder.stateStore.closeTab(tabId, selectParentIfExists) ?: return false
            val holder = stateHolder.sessionHolders.remove(tabId)
            stateHolder.lifecycleCoordinator.removeTab(tabId)
            val evictPreviousUndo = deferredUndoThumbnailIds.toList()
            deferredUndoThumbnailIds.clear()
            val immediateDeletes = if (closed.isPrivate) {
                evictPreviousUndo + closed.id
            } else {
                deferredUndoThumbnailIds += closed.id
                evictPreviousUndo
            }
            val nextId = stateHolder.stateStore.selectedTabId
            val nextHasPainted = nextId?.let { stateHolder.stateStore.getTab(it)?.sessionState?.hasPaintedFirstFrame } ?: true
            stateHolder.progressPublisher.removeTabs(
                tabIds = listOf(tabId),
                nextSelectedTabId = nextId,
                nextDefaultHasPaintedFirstFrame = nextHasPainted,
            )
            emission = stateHolder.prepareSnapshotEmissionLocked()
            CloseTabResult(
                removed = closed,
                session = holder?.session,
                privateSessionEnded = hadPrivate && !stateHolder.stateStore.hasPrivateTabs(),
                nextSelectedId = nextId,
                immediateThumbnailDeletes = immediateDeletes,
            )
        }
        val (removed, sessionToClose, privateSessionEnded, nextSelectedId, immediateThumbnailDeletes) = result
        emission?.let(stateHolder::publishSnapshotEmission)
        onRemoveZoomPort(removed.id)
        stateHolder.interactionQueue.cancelForTab(removed.id)
        sessionToClose?.let { sessionFactory.closeAndDetachSessions(listOf(it)) }
        privacyCoordinator.onTabClosed(removed.id)
        if (immediateThumbnailDeletes.isNotEmpty()) {
            deleteThumbnailFiles(immediateThumbnailDeletes)
        }
        if (privateSessionEnded) {
            privacyCoordinator.onPrivateSessionEnded()
            stateHolder.privateSessionEndedEventsFlow.tryEmit(Unit)
        }
        nextSelectedId?.let { stateHolder.lifecycleCoordinator.onTabActivated(it, null) }
        sessionCoordinator.syncAttachedView(nextSelectedId)
        return true
    }

    override fun closeTabs(tabIds: Set<String>): Int {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val result = synchronized(stateHolder.stateLock) {
            val hadPrivate = stateHolder.stateStore.hasPrivateTabs()
            val closedList = stateHolder.stateStore.closeTabs(tabIds)
            if (closedList.isEmpty()) return 0
            val sessions = closedList.mapNotNull { stateHolder.sessionHolders.remove(it.id)?.session }
            closedList.forEach { stateHolder.lifecycleCoordinator.removeTab(it.id) }
            val evictPreviousUndo = deferredUndoThumbnailIds.toList()
            deferredUndoThumbnailIds.clear()
            val privateClosedIds = mutableListOf<String>()
            for (record in closedList) {
                if (record.isPrivate) {
                    privateClosedIds += record.id
                } else {
                    deferredUndoThumbnailIds += record.id
                }
            }
            val immediateDeletes = evictPreviousUndo + privateClosedIds
            val nextId = stateHolder.stateStore.selectedTabId
            val nextHasPainted = nextId?.let { stateHolder.stateStore.getTab(it)?.sessionState?.hasPaintedFirstFrame } ?: true
            stateHolder.progressPublisher.removeTabs(
                tabIds = closedList.map { it.id },
                nextSelectedTabId = nextId,
                nextDefaultHasPaintedFirstFrame = nextHasPainted,
            )
            emission = stateHolder.prepareSnapshotEmissionLocked()
            CloseTabsResult(
                removed = closedList,
                sessions = sessions,
                privateSessionEnded = hadPrivate && !stateHolder.stateStore.hasPrivateTabs(),
                nextSelectedId = nextId,
                immediateThumbnailDeletes = immediateDeletes,
            )
        }
        val (removed, sessionsToClose, privateSessionEnded, nextSelectedId, immediateThumbnailDeletes) = result
        emission?.let(stateHolder::publishSnapshotEmission)
        removed.forEach {
            onRemoveZoomPort(it.id)
            stateHolder.interactionQueue.cancelForTab(it.id)
            privacyCoordinator.onTabClosed(it.id)
        }
        sessionFactory.closeAndDetachSessions(sessionsToClose)
        if (immediateThumbnailDeletes.isNotEmpty()) {
            deleteThumbnailFiles(immediateThumbnailDeletes)
        }
        if (privateSessionEnded) {
            privacyCoordinator.onPrivateSessionEnded()
            stateHolder.privateSessionEndedEventsFlow.tryEmit(Unit)
        }
        nextSelectedId?.let { stateHolder.lifecycleCoordinator.onTabActivated(it, null) }
        sessionCoordinator.syncAttachedView(nextSelectedId)
        return removed.size
    }

    override fun archiveTab(tabId: String, selectParentIfExists: Boolean): Boolean {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val result = synchronized(stateHolder.stateLock) {
            val hadPrivate = stateHolder.stateStore.hasPrivateTabs()
            val archived = stateHolder.stateStore.archiveTab(tabId, selectParentIfExists) ?: return false
            val holder = stateHolder.sessionHolders.remove(tabId)
            stateHolder.lifecycleCoordinator.removeTab(tabId)
            val evictPreviousUndo = deferredUndoThumbnailIds.toList()
            deferredUndoThumbnailIds.clear()
            val immediateDeletes = if (archived.isPrivate) {
                evictPreviousUndo + archived.id
            } else {
                deferredUndoThumbnailIds += archived.id
                evictPreviousUndo
            }
            val nextId = stateHolder.stateStore.selectedTabId
            val nextHasPainted = nextId?.let { stateHolder.stateStore.getTab(it)?.sessionState?.hasPaintedFirstFrame } ?: true
            stateHolder.progressPublisher.removeTabs(
                tabIds = listOf(tabId),
                nextSelectedTabId = nextId,
                nextDefaultHasPaintedFirstFrame = nextHasPainted,
            )
            emission = stateHolder.prepareSnapshotEmissionLocked()
            CloseTabResult(
                removed = archived,
                session = holder?.session,
                privateSessionEnded = hadPrivate && !stateHolder.stateStore.hasPrivateTabs(),
                nextSelectedId = nextId,
                immediateThumbnailDeletes = immediateDeletes,
            )
        }
        val (removed, sessionToClose, privateSessionEnded, nextSelectedId, immediateThumbnailDeletes) = result
        emission?.let(stateHolder::publishSnapshotEmission)
        onRemoveZoomPort(removed.id)
        stateHolder.interactionQueue.cancelForTab(removed.id)
        sessionToClose?.let { sessionFactory.closeAndDetachSessions(listOf(it)) }
        privacyCoordinator.onTabClosed(removed.id)
        if (immediateThumbnailDeletes.isNotEmpty()) {
            deleteThumbnailFiles(immediateThumbnailDeletes)
        }
        if (privateSessionEnded) {
            privacyCoordinator.onPrivateSessionEnded()
            stateHolder.privateSessionEndedEventsFlow.tryEmit(Unit)
        }
        nextSelectedId?.let { stateHolder.lifecycleCoordinator.onTabActivated(it, null) }
        sessionCoordinator.syncAttachedView(nextSelectedId)
        return true
    }

    override fun archiveTabs(tabIds: Set<String>): Int {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val result = synchronized(stateHolder.stateLock) {
            val hadPrivate = stateHolder.stateStore.hasPrivateTabs()
            val archivedList = stateHolder.stateStore.archiveTabs(tabIds)
            if (archivedList.isEmpty()) return 0
            val sessions = archivedList.mapNotNull { stateHolder.sessionHolders.remove(it.id)?.session }
            archivedList.forEach { stateHolder.lifecycleCoordinator.removeTab(it.id) }
            val evictPreviousUndo = deferredUndoThumbnailIds.toList()
            deferredUndoThumbnailIds.clear()
            val privateClosedIds = mutableListOf<String>()
            for (record in archivedList) {
                if (record.isPrivate) {
                    privateClosedIds += record.id
                } else {
                    deferredUndoThumbnailIds += record.id
                }
            }
            val immediateDeletes = evictPreviousUndo + privateClosedIds
            val nextId = stateHolder.stateStore.selectedTabId
            val nextHasPainted = nextId?.let { stateHolder.stateStore.getTab(it)?.sessionState?.hasPaintedFirstFrame } ?: true
            stateHolder.progressPublisher.removeTabs(
                tabIds = archivedList.map { it.id },
                nextSelectedTabId = nextId,
                nextDefaultHasPaintedFirstFrame = nextHasPainted,
            )
            emission = stateHolder.prepareSnapshotEmissionLocked()
            CloseTabsResult(
                removed = archivedList,
                sessions = sessions,
                privateSessionEnded = hadPrivate && !stateHolder.stateStore.hasPrivateTabs(),
                nextSelectedId = nextId,
                immediateThumbnailDeletes = immediateDeletes,
            )
        }
        val (removed, sessionsToClose, privateSessionEnded, nextSelectedId, immediateThumbnailDeletes) = result
        emission?.let(stateHolder::publishSnapshotEmission)
        removed.forEach {
            onRemoveZoomPort(it.id)
            stateHolder.interactionQueue.cancelForTab(it.id)
            privacyCoordinator.onTabClosed(it.id)
        }
        sessionFactory.closeAndDetachSessions(sessionsToClose)
        if (immediateThumbnailDeletes.isNotEmpty()) {
            deleteThumbnailFiles(immediateThumbnailDeletes)
        }
        if (privateSessionEnded) {
            privacyCoordinator.onPrivateSessionEnded()
            stateHolder.privateSessionEndedEventsFlow.tryEmit(Unit)
        }
        nextSelectedId?.let { stateHolder.lifecycleCoordinator.onTabActivated(it, null) }
        sessionCoordinator.syncAttachedView(nextSelectedId)
        return removed.size
    }

    override fun undoCloseTabs(): Boolean {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val (restored, previousSelectedId, selectedId) = synchronized(stateHolder.stateLock) {
            val prevSelected = stateHolder.stateStore.selectedTabId
            val items = stateHolder.stateStore.undoCloseTabs()
            if (items.isEmpty()) return false
            for (item in items) {
                deferredUndoThumbnailIds.remove(item.id)
                stateHolder.sessionHolders[item.id] = GeckoSessionHolder(
                    initialLastKnownSessionState = item.serializedSessionState,
                )
            }
            val targetId = stateHolder.stateStore.selectedTabId
            val restoredProgress = items.associate { item ->
                item.id to ActiveTabProgressPublisher.TabProgressSnapshot(
                    hasPaintedFirstFrame = item.sessionState.hasPaintedFirstFrame,
                )
            }
            stateHolder.progressPublisher.onTabsRestored(restoredProgress, targetId)
            emission = stateHolder.prepareSnapshotEmissionLocked()
            Triple(items, prevSelected, targetId)
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        if (selectedId != null) {
            acquireSessionForTab(selectedId)
            stateHolder.lifecycleCoordinator.onTabActivated(selectedId, previousSelectedId)
        }
        if (restored.isNotEmpty()) {
            syncAttachedViewForTab(stateHolder.selectedTabId())
        }
        return restored.isNotEmpty()
    }

    override fun clearUndoSnapshot() {
        val toDelete = synchronized(stateHolder.stateLock) {
            val cleared = stateHolder.stateStore.clearUndoSnapshot().map { it.id }
            val combined = (cleared + deferredUndoThumbnailIds).distinct()
            deferredUndoThumbnailIds.clear()
            combined
        }
        if (toDelete.isNotEmpty()) {
            deleteThumbnailFiles(toDelete)
        }
    }

    override fun purgeExpiredTabs(tabIds: Set<String>) {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val (removed, sessionsToClose) = synchronized(stateHolder.stateLock) {
            val purged = stateHolder.stateStore.purgeExpiredTabs(tabIds)
            if (purged.isEmpty()) return
            val sessions = purged.mapNotNull { stateHolder.sessionHolders.remove(it.id)?.session }
            purged.forEach { stateHolder.lifecycleCoordinator.removeTab(it.id) }
            val nextId = stateHolder.stateStore.selectedTabId
            stateHolder.progressPublisher.removeTabs(
                tabIds = purged.map { it.id },
                nextSelectedTabId = nextId,
            )
            emission = stateHolder.prepareSnapshotEmissionLocked()
            purged to sessions
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        removed.forEach {
            onRemoveZoomPort(it.id)
            stateHolder.interactionQueue.cancelForTab(it.id)
            privacyCoordinator.onTabClosed(it.id)
        }
        sessionFactory.closeAndDetachSessions(sessionsToClose)
        thumbnailStore.deleteThumbnails(removed.map { it.id })
    }

    /**
     * Proactively enforces the balanced LRU cap (`MIN_ACTIVE_TABS = 3` background live sessions
     * plus the active selected tab, respecting the 180s form-data grace period).
     */
    fun enforceBackgroundSessionCap() {
        suspendBackgroundSessionsLocked(
            minActiveTabs = MultiTabStateStore.MIN_ACTIVE_TABS,
            respectFormDataGrace = true,
            flushBeforeClose = false,
        )
    }

    /**
     * Authoritative Firefox `TrimMemoryMiddleware`-aligned policy:
     * - No proactive tab cap during normal usage or non-critical trim levels (`MODERATE`, `LOW`,
     *   `UI_HIDDEN`, `BACKGROUND`) — only release the speculative pre-warm session.
     * - On `TRIM_MEMORY_RUNNING_CRITICAL` or `TRIM_MEMORY_COMPLETE`, suspend LRU background tabs
     *   while always keeping the selected tab plus [MultiTabStateStore.MIN_ACTIVE_TABS] (`3`) most
     *   recently accessed tabs live, flushing full session state before closing each session.
     */
    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE ||
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            sessionCoordinator.clearSpeculativeSession()
        }
        val shouldSuspendTabs = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (!shouldSuspendTabs) return

        suspendBackgroundSessionsLocked(
            minActiveTabs = MultiTabStateStore.MIN_ACTIVE_TABS,
            respectFormDataGrace = false,
            flushBeforeClose = true,
        )
    }

    private fun suspendBackgroundSessionsLocked(
        minActiveTabs: Int,
        respectFormDataGrace: Boolean,
        flushBeforeClose: Boolean,
    ) {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val suspended = synchronized(stateHolder.stateLock) {
            val result = stateHolder.lifecycleCoordinator.collectBackgroundSessionsToSuspend(
                stateStore = stateHolder.stateStore,
                minActiveTabs = minActiveTabs,
                respectFormDataGrace = respectFormDataGrace,
            ) { tabId ->
                stateHolder.sessionHolders[tabId]?.let {
                    it.session = null
                    it.awaitingExternalOpen = false
                }
            }
            if (result.isNotEmpty()) {
                emission = stateHolder.prepareSnapshotEmissionLocked()
            }
            result
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        if (suspended.isEmpty()) return

        for (record in suspended) {
            onRemoveZoomPort(record.tabId)
        }
        mainThreadDispatcher.run {
            for (record in suspended) {
                (record.session as? GeckoSessionAdapter)?.session?.let { geckoSession ->
                    sessionCoordinator.detachViewIfShowing(geckoSession)
                }
                if (flushBeforeClose && record.session.isOpen) {
                    record.session.flushSessionState()
                }
                if (record.session.isOpen) {
                    record.session.close()
                }
            }
        }
    }

    fun flushActiveSessionState() {
        val session = stateHolder.activeLiveSession() ?: return
        mainThreadDispatcher.run {
            if (session.isOpen) {
                session.flushSessionState()
            }
        }
    }

    override fun prepareSpeculativeSession(isPrivate: Boolean, speculativeUrl: String?) = sessionFactory.prepareSpeculativeSession(isPrivate, speculativeUrl)

    override fun clearSpeculativeSession() = sessionFactory.clearSpeculativeSession()

    override fun captureActiveThumbnail() {
        val selectedId = stateHolder.selectedTabId() ?: return
        mainThreadDispatcher.run {
            thumbnailHelper.capture(selectedId)
        }
    }

    override suspend fun captureActiveThumbnailBeforeTransition(timeoutMs: Long) {
        val selectedId = stateHolder.selectedTabId() ?: return
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                mainThreadDispatcher.run {
                    thumbnailHelper.capture(selectedId, requireIdle = false) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
    }

    fun restorePersistedSnapshot(tabs: List<PersistedTab>) {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val (oldSessions, selectedTabId) = synchronized(stateHolder.stateLock) {
            val existing = stateHolder.sessionHolders.values.mapNotNull { it.session }
            stateHolder.sessionHolders.clear()
            stateHolder.lifecycleCoordinator.clearAll()
            stateHolder.stateStore.restorePersistedSnapshot(tabs)
            val initialProgress = stateHolder.stateStore.tabs.associate { tab ->
                tab.id to ActiveTabProgressPublisher.TabProgressSnapshot(
                    hasPaintedFirstFrame = tab.sessionState.hasPaintedFirstFrame,
                )
            }
            for (tab in stateHolder.stateStore.tabs) {
                if (!tab.serializedSessionState.isNullOrBlank()) {
                    stateHolder.sessionHolders[tab.id] = GeckoSessionHolder(
                        initialLastKnownSessionState = tab.serializedSessionState,
                    )
                }
            }
            stateHolder.progressPublisher.resetAll(initialProgress, stateHolder.stateStore.selectedTabId)
            emission = stateHolder.prepareSnapshotEmissionLocked(notifyPersistence = false)
            existing to stateHolder.stateStore.selectedTabId
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        sessionFactory.closeAndDetachSessions(oldSessions)
        if (selectedTabId != null) {
            mainThreadDispatcher.post {
                acquireSessionForTab(selectedTabId)
                syncAttachedViewForTab(stateHolder.selectedTabId())
            }
        } else {
            syncAttachedViewForTab(null)
        }
    }

    fun currentPersistedSnapshot(): List<PersistedTab> = synchronized(stateHolder.stateLock) {
        stateHolder.buildPersistedSnapshotLocked()
    }
}

/** Minimum spacing between automatic crash recoveries before showing an error instead of looping. */
private const val CRASH_RECOVERY_RETRY_WINDOW_MS = 10_000L
