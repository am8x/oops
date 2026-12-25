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
package com.common.oops.feature.archive.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.archive.GetArchivedTabsUseCase
import com.common.oops.core.domain.port.TabControlPort
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.AutoArchiveDuration
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.util.Calendar
import javax.inject.Inject

/**
 * ViewModel for the archived tabs manager, supporting chronological grouping, search filtering,
 * multi-selection, single-tab restoration, undoable deletion, and bulk archive clearance.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class ArchiveViewModel internal constructor(
    private val browserController: TabControlPort,
    userDataRepository: UserDataRepository,
    private val getPartitionedTabs: GetPartitionedTabsUseCase,
    private val getArchivedTabs: GetArchivedTabsUseCase = GetArchivedTabsUseCase(getPartitionedTabs),
    defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val calendarProvider: () -> Calendar = { Calendar.getInstance() },
) : ViewModel() {

    @Inject
    constructor(
        browserController: TabControlPort,
        userDataRepository: UserDataRepository,
        getPartitionedTabs: GetPartitionedTabsUseCase,
        getArchivedTabs: GetArchivedTabsUseCase,
        @Dispatcher(OopsDispatchers.Default) defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        browserController = browserController,
        userDataRepository = userDataRepository,
        getPartitionedTabs = getPartitionedTabs,
        getArchivedTabs = getArchivedTabs,
        defaultDispatcher = defaultDispatcher,
        calendarProvider = { Calendar.getInstance() },
    )

    private var latestAutoArchiveDuration: AutoArchiveDuration =
        userDataRepository.cachedUserData?.autoArchiveDuration ?: AutoArchiveDuration.HOURS_24

    private val searchQuery = MutableStateFlow("")
    private val isSearchActive = MutableStateFlow(false)
    private val selectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val _events = MutableSharedFlow<ArchiveEvent>(extraBufferCapacity = 16)
    val events: Flow<ArchiveEvent> = _events.asSharedFlow()

    private data class ArchiveContent(
        val query: String,
        val sections: List<ArchiveTimeGroupSection>,
        val hasAnyArchivedTabs: Boolean,
        val allArchivedTabIds: Set<String>,
        val visibleTabIds: Set<String>,
    )

    private fun buildContent(
        snapshot: BrowserTabsSnapshot,
        autoArchiveDuration: AutoArchiveDuration,
        query: String,
    ): ArchiveContent {
        val organized = getArchivedTabs(
            snapshot = snapshot,
            autoArchiveDuration = autoArchiveDuration,
            searchQuery = query,
            nowMs = calendarProvider().timeInMillis,
            calendarProvider = calendarProvider,
        )
        val sections = organized.sections.map { section ->
            ArchiveTimeGroupSection(
                group = section.bucket.toUiGroup(),
                tabs = section.tabs,
            )
        }
        val visibleIds = sections.flatMapTo(HashSet()) { section ->
            section.tabs.map { it.id }
        }
        return ArchiveContent(
            query = query,
            sections = sections,
            hasAnyArchivedTabs = organized.totalArchivedCount > 0,
            allArchivedTabIds = organized.allArchivedTabIds,
            visibleTabIds = visibleIds,
        )
    }

    private fun applySelectionToReadyState(
        content: ArchiveContent,
        searchActive: Boolean,
        currentSelectedIds: Set<String>,
    ): ArchiveUiState.Ready = ArchiveUiState.Ready(
        query = content.query,
        isSearchActive = searchActive,
        hasAnyArchivedTabs = content.hasAnyArchivedTabs,
        sections = content.sections,
        allArchivedTabIds = content.allArchivedTabIds,
        selectedIds = if (currentSelectedIds.isEmpty()) {
            emptySet()
        } else {
            currentSelectedIds.intersect(content.visibleTabIds)
        },
    )

    private val initialUiState: ArchiveUiState = userDataRepository.cachedUserData?.let { cached ->
        applySelectionToReadyState(
            content = buildContent(
                snapshot = browserController.tabsState.value,
                autoArchiveDuration = cached.autoArchiveDuration,
                query = "",
            ),
            searchActive = false,
            currentSelectedIds = emptySet(),
        )
    } ?: ArchiveUiState.Loading

    private val contentFlow = combine(
        browserController.tabsState,
        userDataRepository.userData.map { it.autoArchiveDuration }.distinctUntilChanged(),
        searchQuery.debounce { query -> if (query.isBlank()) 0L else 150L }.distinctUntilChanged(),
    ) { snapshot, autoArchiveDuration, query ->
        latestAutoArchiveDuration = autoArchiveDuration
        buildContent(
            snapshot = snapshot,
            autoArchiveDuration = autoArchiveDuration,
            query = query,
        )
    }

    val uiState: StateFlow<ArchiveUiState> = combine(
        contentFlow,
        isSearchActive,
        selectedIds,
    ) { content, searchActive, currentSelectedIds ->
        applySelectionToReadyState(
            content = content,
            searchActive = searchActive,
            currentSelectedIds = currentSelectedIds,
        )
    }
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = initialUiState,
        )

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
    }

    fun onSearchActiveChange(active: Boolean) {
        isSearchActive.value = active
        if (!active) {
            searchQuery.value = ""
        }
    }

    fun onClearSearch() {
        searchQuery.value = ""
    }

    fun onStartSelection(tabId: String) {
        selectedIds.update { it + tabId }
    }

    fun onToggleSelection(tabId: String) {
        selectedIds.update { current ->
            if (tabId in current) current - tabId else current + tabId
        }
    }

    fun onSelectAll() {
        val currentSections = (uiState.value as? ArchiveUiState.Ready)?.sections ?: return
        selectedIds.value = currentSections.flatMapTo(LinkedHashSet()) { section ->
            section.tabs.map { it.id }
        }
    }

    fun onClearSelection() {
        selectedIds.value = emptySet()
    }

    fun onRestoreArchivedTab(tabId: String) {
        browserController.selectTab(tabId)
        _events.tryEmit(ArchiveEvent.OpenRestoredTab)
    }

    fun onDeleteArchivedTab(tab: TabSummary) {
        selectedIds.update { it - tab.id }
        val closed = browserController.closeTabs(setOf(tab.id))
        if (closed > 0) {
            val label = OopsUrlUtils.extractDisplayHost(tab.url).ifBlank { tab.title }
            _events.tryEmit(ArchiveEvent.ShowDeletedUndo(itemLabel = label, count = 1))
        }
    }

    fun onDeleteSelectedTabs(ids: Set<String>) {
        if (ids.isEmpty()) return
        val tabsSnapshot = browserController.tabsState.value.tabs
        val singleTab = if (ids.size == 1) {
            val targetId = ids.first()
            tabsSnapshot.find { it.id == targetId }
        } else {
            null
        }
        selectedIds.update { it - ids }
        val closed = browserController.closeTabs(ids)
        if (closed > 0) {
            val label = singleTab?.let { tab ->
                OopsUrlUtils.extractDisplayHost(tab.url).ifBlank { tab.title }
            }.orEmpty()
            _events.tryEmit(ArchiveEvent.ShowDeletedUndo(itemLabel = label, count = closed))
        }
    }

    fun onUndoDelete() {
        browserController.undoCloseTabs()
    }

    fun onClearArchive() {
        selectedIds.value = emptySet()
        val archivedIds = getPartitionedTabs(
            snapshot = browserController.tabsState.value,
            autoArchiveDuration = latestAutoArchiveDuration,
            nowEpochMs = calendarProvider().timeInMillis,
        ).archivedTabs.mapTo(mutableSetOf()) { it.id }
        if (archivedIds.isEmpty()) return
        val closed = browserController.closeTabs(archivedIds)
        if (closed > 0) {
            _events.tryEmit(ArchiveEvent.ShowCleared)
        }
    }
}
