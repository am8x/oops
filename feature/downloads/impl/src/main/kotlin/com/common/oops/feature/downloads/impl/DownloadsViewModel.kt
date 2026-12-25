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
package com.common.oops.feature.downloads.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.data.downloads.DownloadRepository
import com.common.oops.core.data.repository.ClipboardRepository
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.domain.downloads.GetOrganizedDownloadsUseCase
import com.common.oops.core.model.browser.DownloadProgress
import com.common.oops.core.model.browser.DownloadRecord
import com.common.oops.core.model.browser.DownloadStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@OptIn(FlowPreview::class)
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val clipboardRepository: ClipboardRepository,
    private val userDataRepository: UserDataRepository,
    private val getOrganizedDownloads: GetOrganizedDownloadsUseCase = GetOrganizedDownloadsUseCase(),
    @Dispatcher(OopsDispatchers.Default) defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val progressMap: StateFlow<Map<String, DownloadProgress>> = downloadRepository.downloadProgress

    val deleteDownloadedFilesFromDevice: StateFlow<Boolean> = userDataRepository.userData
        .map { it.deleteDownloadedFilesFromDevice }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = userDataRepository.cachedUserData?.deleteDownloadedFilesFromDevice ?: false,
        )

    private val pendingDeletionIds = MutableStateFlow<Set<String>>(emptySet())
    private val selectedFilter = MutableStateFlow(DownloadFilterCategory.ALL)
    private val searchQuery = MutableStateFlow("")
    private val isSearchActive = MutableStateFlow(false)
    private val selectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val _events = MutableSharedFlow<DownloadsEvent>(extraBufferCapacity = 8)
    val events: Flow<DownloadsEvent> = _events.asSharedFlow()

    private val debouncedSearchQuery = searchQuery
        .debounce { query -> if (query.isBlank()) 0L else SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()

    private val contentFlow: Flow<DownloadsUiState.Content> = combine(
        downloadRepository.downloads,
        pendingDeletionIds,
        selectedFilter,
        debouncedSearchQuery,
        isSearchActive,
    ) { downloads, pendingIds, currentFilter, currentQuery, searchActive ->
        buildDownloadsUiState(
            downloads = downloads,
            pendingIds = pendingIds,
            currentFilter = currentFilter,
            currentQuery = currentQuery,
            searchActive = searchActive,
            currentSelectedIds = emptySet(),
            getOrganizedDownloads = getOrganizedDownloads,
        )
    }

    val uiState: StateFlow<DownloadsUiState> = combine(
        contentFlow,
        selectedIds,
    ) { content, currentSelectedIds ->
        if (currentSelectedIds.isEmpty()) {
            content
        } else {
            val visibleIds = content.downloads.mapTo(HashSet(content.downloads.size)) { it.id }
            val activeSelectedIds = currentSelectedIds.intersect(visibleIds)
            if (activeSelectedIds == content.selectedIds) {
                content
            } else {
                content.copy(selectedIds = activeSelectedIds)
            }
        }
    }
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DownloadsUiState.Loading,
        )

    fun onPause(downloadId: String) {
        viewModelScope.launch { downloadRepository.pauseDownload(downloadId) }
    }

    fun onResume(downloadId: String) {
        viewModelScope.launch { downloadRepository.resumeDownload(downloadId) }
    }

    fun onCancel(downloadId: String) {
        viewModelScope.launch { downloadRepository.cancelDownload(downloadId) }
    }

    fun onRetry(downloadId: String) {
        viewModelScope.launch { downloadRepository.retryDownload(downloadId) }
    }

    fun onDelete(downloadId: String, deleteFile: Boolean = true) {
        selectedIds.update { it - downloadId }
        viewModelScope.launch { downloadRepository.removeDownload(downloadId, deleteFile) }
    }

    fun onDeleteDownloads(ids: Set<String>, deleteFile: Boolean) {
        if (ids.isEmpty()) return
        selectedIds.update { it - ids }
        viewModelScope.launch {
            downloadRepository.deleteDownloads(ids, deleteFile)
        }
    }

    fun onRenameDownload(downloadId: String, newFileName: String) {
        viewModelScope.launch {
            downloadRepository.renameDownload(downloadId, newFileName)
        }
    }

    fun onFilterSelected(category: DownloadFilterCategory) {
        selectedFilter.value = category
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun onSearchActiveChange(active: Boolean) {
        isSearchActive.value = active
        if (!active) {
            searchQuery.value = ""
        }
    }

    fun onStartSelection(downloadId: String) {
        selectedIds.update { it + downloadId }
    }

    fun onToggleSelection(downloadId: String) {
        selectedIds.update { current ->
            if (downloadId in current) current - downloadId else current + downloadId
        }
    }

    fun onSelectAll() {
        val currentDownloads = (uiState.value as? DownloadsUiState.Content)?.downloads ?: return
        selectedIds.value = currentDownloads.mapTo(LinkedHashSet()) { it.id }
    }

    fun onClearSelection() {
        selectedIds.value = emptySet()
    }

    fun onPauseAllActive() {
        val currentDownloads = (uiState.value as? DownloadsUiState.Content)?.downloads ?: return
        val activeIds = currentDownloads
            .filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
            .mapTo(LinkedHashSet()) { it.id }
        if (activeIds.isEmpty()) return
        viewModelScope.launch {
            downloadRepository.pauseDownloads(activeIds)
        }
    }

    fun onResumeAllPaused() {
        val currentDownloads = (uiState.value as? DownloadsUiState.Content)?.downloads ?: return
        val pausedIds = currentDownloads
            .filter { it.status == DownloadStatus.PAUSED }
            .mapTo(LinkedHashSet()) { it.id }
        if (pausedIds.isEmpty()) return
        viewModelScope.launch {
            downloadRepository.resumeDownloads(pausedIds)
        }
    }

    fun onClearCompleted() {
        viewModelScope.launch { downloadRepository.clearCompleted() }
    }

    fun onSwipeDelete(record: DownloadRecord) {
        val ids = setOf(record.id)
        selectedIds.update { it - record.id }
        pendingDeletionIds.update { it + record.id }
        _events.tryEmit(DownloadsEvent.ShowDeleteUndo(ids = ids, fileName = record.fileName))
    }

    fun onUndoDelete(ids: Set<String>) {
        pendingDeletionIds.update { it - ids }
    }

    fun onCommitDelete(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(NonCancellable) {
                commitIds(ids)
            }
        }
    }

    fun onCopyLink(url: String) {
        viewModelScope.launch { clipboardRepository.copyText("Download URL", url) }
    }

    fun onCopyLinks(urls: List<String>) {
        val joined = urls.filter { it.isNotBlank() }.joinToString(separator = "\n")
        if (joined.isEmpty()) return
        viewModelScope.launch { clipboardRepository.copyText("Download URLs", joined) }
    }

    override fun onCleared() {
        val remaining = pendingDeletionIds.value
        if (remaining.isNotEmpty()) {
            pendingDeletionIds.value = emptySet()
            downloadRepository.commitPendingDeletions(
                remaining,
                deleteFile = deleteDownloadedFilesFromDevice.value,
            )
        }
        super.onCleared()
    }

    private suspend fun commitIds(ids: Set<String>) {
        val toDelete = pendingDeletionIds.value.intersect(ids)
        if (toDelete.isEmpty()) return
        pendingDeletionIds.update { it - toDelete }
        downloadRepository.deleteDownloads(
            toDelete,
            deleteFile = deleteDownloadedFilesFromDevice.value,
        )
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 150L
    }
}
