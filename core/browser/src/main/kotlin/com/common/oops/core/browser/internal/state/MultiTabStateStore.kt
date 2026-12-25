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
package com.common.oops.core.browser.internal.state

import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BrowserSessionState
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.PersistedTab
import java.util.UUID

/**
 * Pure Kotlin state machine for multi-tab ordering, `parentTabId` fallback, single/batch undo,
 * persistence hydration, and MRU=3 memory trimming (adapted from Firefox `TabListReducer` &
 * `TrimMemoryMiddleware`).
 */
internal class MultiTabStateStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val undoWindowMs: Long = DEFAULT_UNDO_WINDOW_MS,
) {
    private val _tabs = mutableListOf<TabRecord>()
    var selectedTabId: String? = null
        private set

    private var undoSnapshot: UndoCloseSnapshot? = null

    val tabs: List<TabRecord>
        get() = _tabs.toList()

    fun getTab(tabId: String): TabRecord? = _tabs.firstOrNull { it.id == tabId }

    fun selectedTab(): TabRecord? = selectedTabId?.let(::getTab)

    fun openNewTab(
        url: String? = null,
        parentTabId: String? = null,
        select: Boolean = true,
        isPrivate: Boolean = false,
        tabId: String = UUID.randomUUID().toString(),
    ): TabRecord {
        val now = clock()
        val normalizedUrl = url?.takeIf { it.isNotBlank() }.orEmpty()
        val record = TabRecord(
            id = tabId,
            createdAtEpochMs = now,
            lastAccessedAtEpochMs = now,
            parentTabId = parentTabId?.takeIf { pid -> _tabs.any { it.id == pid && !it.isArchived } },
            isPrivate = isPrivate,
            sessionState = BrowserSessionState(
                currentUrl = normalizedUrl,
                isPrivate = isPrivate,
            ),
        )
        val insertIndex = if (record.parentTabId != null) {
            val parentIndex = _tabs.indexOfFirst { it.id == record.parentTabId }
            if (parentIndex >= 0) parentIndex + 1 else _tabs.size
        } else {
            _tabs.size
        }
        _tabs.add(insertIndex, record)
        if (select || selectedTabId == null) {
            selectedTabId = record.id
        }
        return record
    }

    fun selectTab(tabId: String): Boolean {
        val index = _tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return false
        val now = clock()
        val previous = _tabs[index]
        _tabs[index] = previous.copy(
            lastAccessedAtEpochMs = now,
            isArchived = false,
        ).withSyncedSummary(previous)
        selectedTabId = tabId
        return true
    }

    fun updateTab(tabId: String, transform: (TabRecord) -> TabRecord): Boolean {
        val index = _tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return false
        val previous = _tabs[index]
        _tabs[index] = transform(previous).withSyncedSummary(previous)
        return true
    }

    fun closeTab(tabId: String, selectParentIfExists: Boolean = true): TabRecord? {
        val index = _tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return null

        val previousSelected = selectedTabId
        val removed = _tabs.removeAt(index)
        undoSnapshot = if (removed.isPrivate) {
            null
        } else {
            UndoCloseSnapshot(
                removedTabs = listOf(IndexedRemovedTab(index = index, record = removed.copy(isEngineSessionLive = false))),
                previousSelectedTabId = if (removed.id == previousSelected) previousSelected else null,
                expiresAtEpochMs = clock() + undoWindowMs,
            )
        }

        relinkChildren(closedId = removed.id, fallbackParentId = removed.parentTabId)

        if (previousSelected == removed.id) {
            selectedTabId = findNewSelectedTabId(
                remaining = _tabs,
                closedIndex = index,
                closedIsPrivate = removed.isPrivate,
                parentTabId = removed.parentTabId,
                selectParentIfExists = selectParentIfExists,
            )
        }
        return removed
    }

    fun closeTabs(tabIds: Set<String>): List<TabRecord> {
        if (tabIds.isEmpty()) return emptyList()
        val previousSelected = selectedTabId
        val removedIndexed = mutableListOf<IndexedRemovedTab>()
        val removedRecords = mutableListOf<TabRecord>()

        _tabs.forEachIndexed { index, record ->
            if (record.id in tabIds) {
                removedIndexed += IndexedRemovedTab(index = index, record = record.copy(isEngineSessionLive = false))
                removedRecords += record
            }
        }
        if (removedIndexed.isEmpty()) return emptyList()

        val firstRemovedIndex = removedIndexed.first().index
        val closedSelectedParent = removedRecords.firstOrNull { it.id == previousSelected }?.parentTabId

        _tabs.removeAll { it.id in tabIds }
        relinkChildrenBatch(removedRecords)

        val undoableRemoved = removedIndexed.filterNot { it.record.isPrivate }
        undoSnapshot = if (undoableRemoved.isEmpty()) {
            null
        } else {
            UndoCloseSnapshot(
                removedTabs = undoableRemoved,
                previousSelectedTabId = previousSelected?.takeIf { sel ->
                    undoableRemoved.any { it.record.id == sel }
                },
                expiresAtEpochMs = clock() + undoWindowMs,
            )
        }

        if (previousSelected != null && previousSelected in tabIds) {
            val closedSelectedIsPrivate = removedRecords.firstOrNull { it.id == previousSelected }?.isPrivate ?: false
            selectedTabId = findNewSelectedTabId(
                remaining = _tabs,
                closedIndex = firstRemovedIndex,
                closedIsPrivate = closedSelectedIsPrivate,
                parentTabId = closedSelectedParent,
                selectParentIfExists = true,
            )
        }
        return removedRecords
    }

    fun archiveTab(tabId: String, selectParentIfExists: Boolean = true): TabRecord? {
        val index = _tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return null
        val target = _tabs[index]
        if (target.isArchived) return null

        val previousSelected = selectedTabId
        val preArchive = target.copy(isEngineSessionLive = false)
        undoSnapshot = if (target.isPrivate) {
            null
        } else {
            UndoCloseSnapshot(
                removedTabs = listOf(IndexedRemovedTab(index = index, record = preArchive)),
                previousSelectedTabId = if (target.id == previousSelected) previousSelected else null,
                expiresAtEpochMs = clock() + undoWindowMs,
            )
        }

        if (shouldArchiveOnClear(target)) {
            _tabs[index] = target.copy(
                isArchived = true,
                isEngineSessionLive = false,
                lastAccessedAtEpochMs = clock(),
            ).withSyncedSummary(target)
        } else {
            _tabs.removeAt(index)
        }

        relinkChildren(closedId = target.id, fallbackParentId = target.parentTabId)

        if (previousSelected == target.id) {
            selectedTabId = findNewSelectedTabId(
                remaining = _tabs,
                closedIndex = index,
                closedIsPrivate = target.isPrivate,
                parentTabId = target.parentTabId,
                selectParentIfExists = selectParentIfExists,
            )
        }
        return preArchive
    }

    fun archiveTabs(tabIds: Set<String>): List<TabRecord> {
        if (tabIds.isEmpty()) return emptyList()
        val previousSelected = selectedTabId
        val affectedIndexed = mutableListOf<IndexedRemovedTab>()
        val affectedRecords = mutableListOf<TabRecord>()
        val idsToRemove = mutableSetOf<String>()
        val now = clock()

        for (index in _tabs.indices) {
            val record = _tabs[index]
            if (record.id in tabIds && !record.isArchived) {
                val preArchive = record.copy(isEngineSessionLive = false)
                affectedIndexed += IndexedRemovedTab(index = index, record = preArchive)
                affectedRecords += preArchive
                if (shouldArchiveOnClear(record)) {
                    _tabs[index] = record.copy(
                        isArchived = true,
                        isEngineSessionLive = false,
                        lastAccessedAtEpochMs = now,
                    ).withSyncedSummary(record)
                } else {
                    idsToRemove += record.id
                }
            }
        }
        if (affectedIndexed.isEmpty()) return emptyList()

        val firstAffectedIndex = affectedIndexed.first().index
        val closedSelectedParent = affectedRecords.firstOrNull { it.id == previousSelected }?.parentTabId

        if (idsToRemove.isNotEmpty()) {
            _tabs.removeAll { it.id in idsToRemove }
        }
        relinkChildrenBatch(affectedRecords)

        val undoableAffected = affectedIndexed.filterNot { it.record.isPrivate }
        undoSnapshot = if (undoableAffected.isEmpty()) {
            null
        } else {
            UndoCloseSnapshot(
                removedTabs = undoableAffected,
                previousSelectedTabId = previousSelected?.takeIf { sel ->
                    undoableAffected.any { it.record.id == sel }
                },
                expiresAtEpochMs = clock() + undoWindowMs,
            )
        }

        if (previousSelected != null && affectedRecords.any { it.id == previousSelected }) {
            val closedSelectedIsPrivate = affectedRecords.firstOrNull { it.id == previousSelected }?.isPrivate ?: false
            selectedTabId = findNewSelectedTabId(
                remaining = _tabs,
                closedIndex = firstAffectedIndex,
                closedIsPrivate = closedSelectedIsPrivate,
                parentTabId = closedSelectedParent,
                selectParentIfExists = true,
            )
        }
        return affectedRecords
    }

    fun undoCloseTabs(): List<TabRecord> {
        val snapshot = undoSnapshot ?: return emptyList()
        undoSnapshot = null
        if (clock() > snapshot.expiresAtEpochMs) return emptyList()

        val restored = mutableListOf<TabRecord>()
        for ((index, record) in snapshot.removedTabs.sortedBy { it.index }) {
            _tabs.removeAll { it.id == record.id }
            val safeIndex = index.coerceIn(0, _tabs.size)
            val updatedRecord = record.copy(isEngineSessionLive = false)
            _tabs.add(safeIndex, updatedRecord)
            restored += updatedRecord
        }
        val targetSelected = snapshot.previousSelectedTabId
        if (targetSelected != null && _tabs.any { it.id == targetSelected && !it.isArchived }) {
            selectedTabId = targetSelected
        }
        return restored
    }

    fun clearUndoSnapshot(): List<TabRecord> {
        val snapshot = undoSnapshot ?: return emptyList()
        undoSnapshot = null
        return snapshot.removedTabs.map { it.record }
    }

    fun purgeExpiredTabs(tabIds: Set<String>): List<TabRecord> {
        if (tabIds.isEmpty()) return emptyList()
        val removed = _tabs.filter { it.id in tabIds && it.id != selectedTabId }
        if (removed.isEmpty()) return emptyList()
        val removedIds = removed.mapTo(mutableSetOf()) { it.id }
        _tabs.removeAll { it.id in removedIds }
        relinkChildrenBatch(removed)
        return removed
    }

    fun restorePersistedSnapshot(persistedTabs: List<PersistedTab>) {
        _tabs.clear()
        undoSnapshot = null
        val sorted = persistedTabs.sortedBy { it.orderIndex }
        for (tab in sorted) {
            _tabs += TabRecord(
                id = tab.id,
                createdAtEpochMs = tab.createdAtEpochMs,
                lastAccessedAtEpochMs = tab.lastAccessedAtEpochMs,
                parentTabId = tab.parentTabId,
                faviconUrl = tab.faviconUrl,
                thumbnailPath = tab.thumbnailPath,
                serializedSessionState = tab.serializedSessionState,
                isEngineSessionLive = false,
                isArchived = tab.isArchived,
                sessionState = BrowserSessionState(
                    currentUrl = tab.url,
                    title = tab.title,
                    hasPaintedFirstFrame = tab.url.isBlank(),
                ),
            )
        }
        val selectedFromPersistence = sorted.firstOrNull { it.isSelected && !it.isArchived }?.id
        selectedTabId = selectedFromPersistence?.takeIf { id -> _tabs.any { it.id == id && !it.isArchived } }
    }

    fun selectTabIdsToSuspend(minActiveTabs: Int = MIN_ACTIVE_TABS): List<String> = selectTabIdsToSuspend(tabs = _tabs, selectedTabId = selectedTabId, minActiveTabs = minActiveTabs)

    fun toTabsSnapshot(): BrowserTabsSnapshot = BrowserTabsSnapshot(
        tabs = _tabs.map { it.cachedSummary },
        selectedTabId = selectedTabId,
    )

    fun toPersistedSnapshot(): List<PersistedTab> = _tabs
        .asSequence()
        .filterNot { it.isPrivate }
        .mapIndexed { index, record ->
            record.toPersistedTab(orderIndex = index, selectedTabId = selectedTabId)
        }
        .toList()

    fun toActiveSessionState(): BrowserSessionState = selectedTab()?.let { it.sessionState.copy(isPrivate = it.isPrivate) } ?: BrowserSessionState()

    fun hasPrivateTabs(): Boolean = _tabs.any { it.isPrivate }

    fun toActiveProgressState(): ActiveTabProgressState {
        val selectedId = selectedTabId
        val sessionState = selectedId?.let { getTab(it)?.sessionState } ?: BrowserSessionState()
        return ActiveTabProgressState(
            tabId = selectedId,
            isLoading = sessionState.isLoading,
            progress = sessionState.progress,
            hasPaintedFirstFrame = sessionState.hasPaintedFirstFrame,
            pagePaintSequence = sessionState.pagePaintSequence,
        )
    }

    fun toActiveNavigationState(): ActiveTabNavigationState {
        val selectedId = selectedTabId
        val record = selectedId?.let { getTab(it) }
        val sessionState = record?.sessionState ?: BrowserSessionState()
        return ActiveTabNavigationState(
            tabId = selectedId,
            url = sessionState.currentUrl,
            title = sessionState.title,
            isPrivate = record?.isPrivate ?: false,
            canGoBack = sessionState.canGoBack,
            canGoForward = sessionState.canGoForward,
            isSecure = sessionState.isSecure,
            isDesktopMode = sessionState.isDesktopMode,
            zoomLevel = sessionState.zoomPercent,
            isFullscreen = sessionState.isFullscreen,
            findInPage = sessionState.findInPage,
            isCrashed = record?.isCrashed ?: false,
            error = sessionState.error,
        )
    }

    private fun relinkChildren(closedId: String, fallbackParentId: String?) {
        val validFallback = fallbackParentId?.takeIf { it != closedId }
        for (i in _tabs.indices) {
            if (_tabs[i].parentTabId == closedId) {
                _tabs[i] = _tabs[i].copy(parentTabId = validFallback)
            }
        }
    }

    private fun relinkChildrenBatch(removedRecords: List<TabRecord>) {
        if (removedRecords.isEmpty()) return
        val removedById = removedRecords.associateBy { it.id }
        for (i in _tabs.indices) {
            val currentParentId = _tabs[i].parentTabId ?: continue
            if (currentParentId in removedById) {
                _tabs[i] = _tabs[i].copy(parentTabId = findNewParentId(currentParentId, removedById))
            }
        }
    }

    private fun findNewParentId(
        parentId: String?,
        removedById: Map<String, TabRecord>,
        visited: MutableSet<String> = hashSetOf(),
    ): String? {
        if (parentId == null) return null
        val removedParent = removedById[parentId] ?: return parentId
        if (!visited.add(parentId)) return null
        return findNewParentId(removedParent.parentTabId, removedById, visited)
    }

    internal companion object {
        const val DEFAULT_UNDO_WINDOW_MS = 15_000L
        const val MIN_ACTIVE_TABS = 3
        private const val ABOUT_BLANK = "about:blank"

        private fun shouldArchiveOnClear(record: TabRecord): Boolean {
            if (record.isPrivate) return false
            val url = record.sessionState.currentUrl.trim()
            return url.isNotEmpty() && !url.equals(ABOUT_BLANK, ignoreCase = true)
        }

        fun findNewSelectedTabId(
            remaining: List<TabRecord>,
            closedIndex: Int,
            closedIsPrivate: Boolean,
            parentTabId: String?,
            selectParentIfExists: Boolean,
        ): String? {
            if (remaining.isEmpty()) return null
            val sameMode: (TabRecord) -> Boolean = { !it.isArchived && it.isPrivate == closedIsPrivate }
            val anyOpen: (TabRecord) -> Boolean = { !it.isArchived }

            return findMatchingTabId(remaining, closedIndex, parentTabId, selectParentIfExists, sameMode)
                ?: findMatchingTabId(remaining, closedIndex, parentTabId, selectParentIfExists, anyOpen)
        }

        private fun findMatchingTabId(
            remaining: List<TabRecord>,
            closedIndex: Int,
            parentTabId: String?,
            selectParentIfExists: Boolean,
            predicate: (TabRecord) -> Boolean,
        ): String? {
            if (selectParentIfExists && parentTabId != null) {
                val parent = remaining.firstOrNull { it.id == parentTabId && predicate(it) }
                if (parent != null) return parent.id
            }

            if (closedIndex in remaining.indices && predicate(remaining[closedIndex])) {
                return remaining[closedIndex].id
            }

            val maxSteps = maxOf(remaining.lastIndex - closedIndex, closedIndex)
            for (steps in 1..maxSteps) {
                val nextIndex = closedIndex + steps
                if (nextIndex in remaining.indices && predicate(remaining[nextIndex])) {
                    return remaining[nextIndex].id
                }
                val prevIndex = closedIndex - steps
                if (prevIndex in remaining.indices && predicate(remaining[prevIndex])) {
                    return remaining[prevIndex].id
                }
            }
            return null
        }

        fun selectTabIdsToSuspend(
            tabs: List<TabRecord>,
            selectedTabId: String?,
            minActiveTabs: Int = MIN_ACTIVE_TABS,
        ): List<String> = tabs
            .asSequence()
            .filter { it.isEngineSessionLive && !it.isCrashed && it.id != selectedTabId }
            .sortedByDescending { maxOf(it.lastAccessedAtEpochMs, it.createdAtEpochMs) }
            .drop(minActiveTabs.coerceAtLeast(0))
            .map { it.id }
            .toList()
    }
}
