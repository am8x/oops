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

import com.common.oops.core.browser.internal.finder.FindInPageMapper
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.browser.internal.state.ActiveTabProgressPublisher
import com.common.oops.core.browser.internal.state.GeckoHistoryEmitter
import com.common.oops.core.browser.internal.state.GeckoSessionHolder
import com.common.oops.core.browser.internal.state.MultiTabStateStore
import com.common.oops.core.browser.internal.state.TabRecord
import com.common.oops.core.browser.internal.state.TabScopedInteractionQueue
import com.common.oops.core.browser.internal.state.sessionStateSignature
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.BrowserExternalUriEvent
import com.common.oops.core.model.browser.BrowserSessionState
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.ContextMenuTarget
import com.common.oops.core.model.browser.PersistedTab
import com.common.oops.core.model.browser.VisitedPageEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.GeckoSession

/**
 * Shared thread-safe tab/session state store and UI-observed reactive flows backing
 * [GeckoBrowserController] coordinators.
 */
internal class GeckoTabStateHolder(
    val sessionPermissionStore: SessionPermissionStore,
    val interactionQueue: TabScopedInteractionQueue,
    val progressPublisher: ActiveTabProgressPublisher,
    val lifecycleCoordinator: GeckoTabLifecycleCoordinator,
    val siteSecurityController: GeckoSiteSecurityController,
    private val runOnMainThread: (() -> Unit) -> Unit,
) {
    val stateLock = Any()
    val stateStore = MultiTabStateStore()
    val sessionHolders = mutableMapOf<String, GeckoSessionHolder>()

    @Volatile
    var isAppForeground: Boolean = true

    fun updateAppForeground(foreground: Boolean) {
        isAppForeground = foreground
    }

    private val _tabsState = MutableStateFlow(BrowserTabsSnapshot())
    val tabsState: StateFlow<BrowserTabsSnapshot> = _tabsState.asStateFlow()

    private val _activeNavigationState = MutableStateFlow(ActiveTabNavigationState())
    val activeNavigationState: StateFlow<ActiveTabNavigationState> = _activeNavigationState.asStateFlow()

    val persistedSnapshotFlow = MutableSharedFlow<List<PersistedTab>>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val visitedPagesFlow = MutableSharedFlow<VisitedPageEvent>(extraBufferCapacity = 32)
    val externalUriEventsFlow = MutableSharedFlow<BrowserExternalUriEvent>(extraBufferCapacity = 16)
    val userMessagesFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val privateSessionEndedEventsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val contextMenuRequestFlow = MutableStateFlow<ContextMenuTarget?>(null)

    val historyEmitter = GeckoHistoryEmitter(visitedPagesFlow)

    internal data class SnapshotEmission(
        val generation: Long,
        val tabs: BrowserTabsSnapshot,
        val nav: ActiveTabNavigationState,
        val selectedId: String?,
        val persisted: List<PersistedTab>?,
    )

    private var emissionGeneration = 0L
    private var lastPublishedGeneration = 0L
    private val publishLock = Any()
    private var lastPersistedSnapshot: List<PersistedTab>? = null
    private var lastSiteSecurityTabId: String? = null
    private var siteSecurityInitialized = false

    fun selectedTabId(): String? = synchronized(stateLock) { stateStore.selectedTabId }

    fun activeLiveSession(): GeckoSession? = synchronized(stateLock) {
        val selectedId = stateStore.selectedTabId ?: return null
        sessionHolders[selectedId]?.session
    }

    fun getSession(tabId: String): GeckoSession? = synchronized(stateLock) {
        sessionHolders[tabId]?.session
    }

    fun isTabPrivate(tabId: String): Boolean = synchronized(stateLock) {
        stateStore.getTab(tabId)?.isPrivate == true
    }

    fun currentUrlForTab(tabId: String): String = synchronized(stateLock) {
        stateStore.getTab(tabId)?.sessionState?.currentUrl.orEmpty()
    }

    fun currentTitleForTab(tabId: String): String = synchronized(stateLock) {
        stateStore.getTab(tabId)?.sessionState?.title.orEmpty()
    }

    fun isInitialLoad(tabId: String): Boolean = synchronized(stateLock) {
        sessionHolders[tabId]?.isInitialLoad ?: true
    }

    fun resetInitialLoad(tabId: String) {
        synchronized(stateLock) {
            sessionHolders.getOrPut(tabId) { GeckoSessionHolder() }.isInitialLoad = true
        }
    }

    fun markNonInitialLoad(tabId: String) {
        synchronized(stateLock) {
            val holder = sessionHolders.getOrPut(tabId) { GeckoSessionHolder() }
            holder.isInitialLoad = false
            holder.awaitingExternalOpen = false
        }
    }

    fun setPageLoadingUrl(tabId: String, url: String) {
        synchronized(stateLock) {
            val holder = sessionHolders.getOrPut(tabId) { GeckoSessionHolder() }
            holder.pageLoadingUrl = url
            holder.awaitingExternalOpen = false
        }
    }

    fun pageLoadingUrl(tabId: String): String? = synchronized(stateLock) {
        sessionHolders[tabId]?.pageLoadingUrl
    }

    fun updateTabRecord(tabId: String, transform: (TabRecord) -> TabRecord) {
        val emission = synchronized(stateLock) {
            val before = stateStore.getTab(tabId)
            if (!stateStore.updateTab(tabId, transform)) {
                return@synchronized null
            }
            val after = stateStore.getTab(tabId)
            // No-op callbacks (identical state updates) must not allocate/publish snapshots.
            if (after == before) return@synchronized null
            val summaryChanged = before?.cachedSummary != after?.cachedSummary
            val persistedChanged = before != null &&
                after != null &&
                persistedFieldsChanged(before, after)
            if (summaryChanged) {
                prepareSnapshotEmissionLocked(notifyPersistence = persistedChanged)
            } else {
                prepareNavigationOnlyEmissionLocked(notifyPersistence = persistedChanged)
            }
        }
        emission?.let(::publishSnapshotEmission)
    }

    private fun persistedFieldsChanged(before: TabRecord, after: TabRecord): Boolean = before.id != after.id ||
        before.createdAtEpochMs != after.createdAtEpochMs ||
        before.lastAccessedAtEpochMs != after.lastAccessedAtEpochMs ||
        before.parentTabId != after.parentTabId ||
        before.faviconUrl != after.faviconUrl ||
        before.thumbnailPath != after.thumbnailPath ||
        before.serializedSessionState != after.serializedSessionState ||
        before.isPrivate != after.isPrivate ||
        before.isArchived != after.isArchived ||
        before.sessionState.currentUrl != after.sessionState.currentUrl ||
        before.sessionState.title != after.sessionState.title

    /**
     * Builds a navigation-only emission reusing the already-published tabs snapshot, avoiding a
     * full tab list allocation/rebuild on transient session callbacks.
     */
    private fun prepareNavigationOnlyEmissionLocked(notifyPersistence: Boolean): SnapshotEmission {
        val persisted = if (notifyPersistence) {
            buildPersistedSnapshotLocked().takeIf { it != lastPersistedSnapshot }
        } else {
            null
        }
        return SnapshotEmission(
            generation = ++emissionGeneration,
            tabs = _tabsState.value,
            nav = stateStore.toActiveNavigationState(),
            selectedId = stateStore.selectedTabId,
            persisted = persisted,
        )
    }

    fun updateTabSessionState(
        tabId: String,
        transform: (BrowserSessionState) -> BrowserSessionState,
    ) {
        updateTabRecord(tabId) { record ->
            record.copy(sessionState = transform(record.sessionState))
        }
    }

    fun clearFindInPageForTab(tabId: String) {
        var emission: SnapshotEmission? = null
        val session = synchronized(stateLock) {
            val hadFindState = stateStore.getTab(tabId)?.sessionState?.findInPage?.let {
                it.isActive || it.query.isNotEmpty() || it.totalMatches > 0
            } == true
            if (hadFindState) {
                stateStore.updateTab(tabId) { record ->
                    record.copy(sessionState = record.sessionState.copy(findInPage = FindInPageMapper.cleared()))
                }
                emission = prepareSnapshotEmissionLocked()
            }
            sessionHolders[tabId]?.session
        }
        emission?.let(::publishSnapshotEmission)
        session ?: return
        runOnMainThread { session.finder.clear() }
    }

    fun buildPersistedSnapshotLocked(): List<PersistedTab> = stateStore.toPersistedSnapshot().map { persisted ->
        val holder = sessionHolders[persisted.id]
        val latestState = holder?.lastKnownSessionState
        if (!latestState.isNullOrBlank()) {
            val latestSig = holder.lastKnownSessionStateSignature
                ?: sessionStateSignature(latestState)
            if (holder.persistedSessionStateSignature != latestSig) {
                persisted.copy(serializedSessionState = latestState)
            } else {
                persisted
            }
        } else {
            persisted
        }
    }

    fun markSessionStatesPersisted(
        signaturesByTabId: Map<String, Long>,
        clearSuspendedInMemoryCopy: Boolean,
    ) {
        if (signaturesByTabId.isEmpty()) return
        synchronized(stateLock) {
            for ((tabId, signature) in signaturesByTabId) {
                val holder = sessionHolders[tabId] ?: continue
                holder.persistedSessionStateSignature = signature
                if (clearSuspendedInMemoryCopy && holder.session == null) {
                    val current = holder.lastKnownSessionState
                    val currentSig = holder.lastKnownSessionStateSignature
                        ?: current?.let(::sessionStateSignature)
                    if (current != null && currentSig == signature) {
                        holder.lastKnownSessionState = null
                    }
                }
            }
        }
    }

    fun prepareSnapshotEmissionLocked(notifyPersistence: Boolean = true): SnapshotEmission = SnapshotEmission(
        generation = ++emissionGeneration,
        tabs = stateStore.toTabsSnapshot(),
        nav = stateStore.toActiveNavigationState(),
        selectedId = stateStore.selectedTabId,
        persisted = if (notifyPersistence) {
            buildPersistedSnapshotLocked().takeIf { it != lastPersistedSnapshot }
        } else {
            null
        },
    )

    fun publishSnapshotEmission(emission: SnapshotEmission) {
        synchronized(publishLock) {
            if (emission.generation < lastPublishedGeneration) return
            lastPublishedGeneration = emission.generation
            // StateFlow already conflates equal values; skip the extra deep structural compare.
            _tabsState.value = emission.tabs
            _activeNavigationState.value = emission.nav
            emission.persisted?.let {
                lastPersistedSnapshot = it
                persistedSnapshotFlow.tryEmit(it)
            }
        }
        if (!siteSecurityInitialized || lastSiteSecurityTabId != emission.selectedId) {
            siteSecurityInitialized = true
            lastSiteSecurityTabId = emission.selectedId
            siteSecurityController.onActiveTabChanged(emission.selectedId)
        }
    }

    fun emitSnapshotsLocked(notifyPersistence: Boolean = true) {
        val selectedId = stateStore.selectedTabId
        _tabsState.value = stateStore.toTabsSnapshot()

        val newNav = stateStore.toActiveNavigationState()
        _activeNavigationState.value = newNav

        if (!siteSecurityInitialized || lastSiteSecurityTabId != selectedId) {
            siteSecurityInitialized = true
            lastSiteSecurityTabId = selectedId
            siteSecurityController.onActiveTabChanged(selectedId)
        }

        if (notifyPersistence) {
            val persisted = buildPersistedSnapshotLocked()
            if (persisted != lastPersistedSnapshot) {
                lastPersistedSnapshot = persisted
                persistedSnapshotFlow.tryEmit(persisted)
            }
        }
    }
}
