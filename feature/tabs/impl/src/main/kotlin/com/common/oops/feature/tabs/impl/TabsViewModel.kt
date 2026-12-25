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
package com.common.oops.feature.tabs.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.port.TabControlPort
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.PartitionedTabs
import com.common.oops.core.model.data.AutoArchiveDuration
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
internal class TabsViewModel @Inject constructor(
    private val controller: TabControlPort,
    private val getPartitionedTabs: GetPartitionedTabsUseCase,
    userDataRepository: UserDataRepository,
) : ViewModel() {

    private var latestAutoArchiveDuration =
        userDataRepository.cachedUserData?.autoArchiveDuration ?: AutoArchiveDuration.DAYS_7
    private val _events = MutableSharedFlow<TabsEvent>(extraBufferCapacity = 16)
    val events: Flow<TabsEvent> = _events.asSharedFlow()

    val activeLoadingTabId: StateFlow<String?> = controller.activeLoadingTabId

    private data class TabsProjection(
        val snapshot: BrowserTabsSnapshot,
        val partitioned: PartitionedTabs,
    )

    private val initialProjection = TabsProjection(
        snapshot = controller.tabsState.value,
        partitioned = getPartitionedTabs(
            snapshot = controller.tabsState.value,
            autoArchiveDuration = latestAutoArchiveDuration,
        ),
    )

    private val projection: StateFlow<TabsProjection> = combine(
        controller.tabsState,
        userDataRepository.userData,
    ) { snapshot, userData ->
        latestAutoArchiveDuration = userData.autoArchiveDuration
        TabsProjection(
            snapshot = snapshot,
            partitioned = getPartitionedTabs(
                snapshot = snapshot,
                autoArchiveDuration = userData.autoArchiveDuration,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = initialProjection,
    )

    val uiState: StateFlow<TabsUiState> = projection
        .map { buildTabsReadyState(it.snapshot, it.partitioned) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = buildTabsReadyState(
                snapshot = initialProjection.snapshot,
                partitioned = initialProjection.partitioned,
            ),
        )

    private fun buildTabsReadyState(
        snapshot: BrowserTabsSnapshot,
        partitioned: PartitionedTabs,
    ): TabsUiState.Ready {
        val selectedId = partitioned.selectedTabId
        val selectedTab = snapshot.tabs.firstOrNull { it.id == selectedId }
        val isPrivateSession = selectedTab?.isPrivate == true
        val visibleIds = buildSet {
            partitioned.activeTabs.forEach { add(it.id) }
            partitioned.privateTabs.forEach { add(it.id) }
        }
        val visibleTabs = snapshot.tabs.filter { it.id in visibleIds }
        val orderedTabs = if (selectedTab != null && selectedTab.id in visibleIds) {
            visibleTabs.filterNot { it.id == selectedTab.id } + selectedTab
        } else {
            visibleTabs
        }
        return TabsUiState.Ready(
            tabs = orderedTabs,
            selectedTabId = selectedId,
            isPrivateSession = isPrivateSession,
        )
    }

    private fun currentReadyState(): TabsUiState.Ready = buildTabsReadyState(
        snapshot = projection.value.snapshot,
        partitioned = projection.value.partitioned,
    )

    init {
        viewModelScope.launch {
            projection
                .map { it.partitioned.expiredTabIds }
                .distinctUntilChanged()
                .collect { expiredIds ->
                    if (expiredIds.isNotEmpty()) {
                        controller.purgeExpiredTabs(expiredIds)
                    }
                }
        }
    }

    fun onTabClick(tabId: String) {
        val ready = currentReadyState()
        if (ready.tabs.none { it.id == tabId }) return
        controller.selectTab(tabId)
        _events.tryEmit(TabsEvent.DismissSheet)
    }

    fun onCloseTab(tabId: String) {
        val ready = currentReadyState()
        val target = ready.tabs.firstOrNull { it.id == tabId } ?: return
        if (!controller.archiveTab(tabId)) return
        if (!target.isPrivate) {
            _events.tryEmit(TabsEvent.ShowUndoSnackbar)
        }
        val remaining = getPartitionedTabs(
            snapshot = controller.tabsState.value,
            autoArchiveDuration = latestAutoArchiveDuration,
        )
        val remainingOpenTabs = remaining.activeTabs + remaining.privateTabs
        if (remainingOpenTabs.isEmpty()) {
            _events.tryEmit(TabsEvent.DismissSheet)
        } else if (controller.tabsState.value.selectedTabId == null) {
            remainingOpenTabs.lastOrNull()?.id?.let(controller::selectTab)
        }
    }

    fun onClearAllTabs() {
        val ready = currentReadyState()
        val ids = ready.tabs.mapTo(mutableSetOf()) { it.id }
        if (ids.isNotEmpty()) {
            controller.archiveTabs(ids)
            controller.clearUndoSnapshot()
        }
        _events.tryEmit(TabsEvent.DismissSheet)
    }

    fun onUndoClose() {
        controller.undoCloseTabs()
    }

    fun onUndoDismissed() {
        controller.clearUndoSnapshot()
    }
}
