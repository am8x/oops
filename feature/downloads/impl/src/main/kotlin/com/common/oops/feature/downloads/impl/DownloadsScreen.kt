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

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.model.browser.DownloadProgress
import com.common.oops.core.model.browser.DownloadRecord
import com.common.oops.core.ui.OopsEmptyStatePlaceholder
import com.common.oops.core.ui.OopsEmptyStateShape
import com.common.oops.core.ui.openDownloadUri
import com.common.oops.core.ui.openDownloadsFolder
import com.common.oops.core.ui.shareDownloadUris
import com.common.oops.feature.downloads.impl.components.DownloadsDialogHost
import com.common.oops.feature.downloads.impl.components.DownloadsListContent
import com.common.oops.feature.downloads.impl.components.DownloadsTopBar
import com.common.oops.feature.downloads.impl.components.DownloadsTopBarMode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
internal fun DownloadsRoute(
    onNavigateBack: () -> Unit,
    onOpenSourcePage: (String) -> Unit = {},
    onShowSnackbar: suspend (String, String?) -> Boolean = { _, _ -> false },
    modifier: Modifier = Modifier,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val deleteFilesOnRemove by viewModel.deleteDownloadedFilesFromDevice.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DownloadsEvent.ShowDeleteUndo -> {
                    val deletedMsg = resources.getString(
                        R.string.feature_downloads_impl_deleted_item,
                        event.fileName,
                    )
                    val undoLabel = resources.getString(R.string.feature_downloads_impl_undo)
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        val undone = onShowSnackbar(deletedMsg, undoLabel)
                        if (undone) {
                            viewModel.onUndoDelete(event.ids)
                        } else {
                            viewModel.onCommitDelete(event.ids)
                        }
                    }
                }
            }
        }
    }

    DownloadsScreen(
        uiState = uiState,
        progressFlow = viewModel.progressMap,
        onNavigateBack = onNavigateBack,
        onPause = viewModel::onPause,
        onResume = viewModel::onResume,
        onCancel = viewModel::onCancel,
        onRetry = viewModel::onRetry,
        onDeleteDownloads = viewModel::onDeleteDownloads,
        onSwipeDelete = viewModel::onSwipeDelete,
        onRenameDownload = viewModel::onRenameDownload,
        onFilterSelected = viewModel::onFilterSelected,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onSearchActiveChange = viewModel::onSearchActiveChange,
        onStartSelection = viewModel::onStartSelection,
        onToggleSelection = viewModel::onToggleSelection,
        onSelectAll = viewModel::onSelectAll,
        onClearSelection = viewModel::onClearSelection,
        onPauseAllActive = viewModel::onPauseAllActive,
        onResumeAllPaused = viewModel::onResumeAllPaused,
        onClearCompleted = viewModel::onClearCompleted,
        onCopyLinks = { urls ->
            viewModel.onCopyLinks(urls)
            val msg = resources.getString(
                if (urls.size > 1) {
                    R.string.feature_downloads_impl_copied_links
                } else {
                    R.string.feature_downloads_impl_copied_link
                },
            )
            scope.launch { onShowSnackbar(msg, null) }
        },
        onOpenFile = { record ->
            val result = openDownloadUri(
                context = context,
                uriString = record.destinationUri,
                mimeType = record.mimeType,
                fileName = record.fileName,
            )
            if (result.isFailure) {
                val ext = record.fileName.substringAfterLast('.', "").lowercase()
                val msg = if (ext.isNotEmpty()) {
                    resources.getString(R.string.feature_downloads_impl_open_failed_extension, ext)
                } else {
                    resources.getString(R.string.feature_downloads_impl_open_failed)
                }
                scope.launch { onShowSnackbar(msg, null) }
            }
        },
        onShareFiles = { records ->
            val launched = shareDownloadUris(
                context = context,
                items = records.mapNotNull { record ->
                    record.destinationUri?.let { uri -> uri to record.mimeType }
                },
                chooserTitle = records.singleOrNull()?.fileName,
            )
            if (!launched) {
                scope.launch {
                    onShowSnackbar(resources.getString(R.string.feature_downloads_impl_share_failed), null)
                }
            }
        },
        onOpenDownloadsFolder = {
            if (!openDownloadsFolder(context)) {
                scope.launch {
                    onShowSnackbar(resources.getString(R.string.feature_downloads_impl_open_folder_failed), null)
                }
            }
        },
        onOpenSourcePage = onOpenSourcePage,
        deleteFilesOnRemove = deleteFilesOnRemove,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DownloadsScreen(
    uiState: DownloadsUiState,
    onNavigateBack: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDeleteDownloads: (Set<String>, Boolean) -> Unit,
    onSwipeDelete: (DownloadRecord) -> Unit = {},
    onRenameDownload: (String, String) -> Unit,
    onFilterSelected: (DownloadFilterCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit = {},
    onSearchActiveChange: (Boolean) -> Unit = {},
    onStartSelection: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onPauseAllActive: () -> Unit,
    onResumeAllPaused: () -> Unit,
    onClearCompleted: () -> Unit,
    onCopyLinks: (List<String>) -> Unit,
    onOpenFile: (DownloadRecord) -> Unit,
    onShareFiles: (List<DownloadRecord>) -> Unit,
    onOpenSourcePage: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenDownloadsFolder: () -> Unit = {},
    deleteFilesOnRemove: Boolean = false,
    progressFlow: StateFlow<Map<String, DownloadProgress>> = EmptyDownloadProgressFlow,
) {
    val context = LocalContext.current
    var pendingLegacyStorageAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        val action = pendingLegacyStorageAction
        pendingLegacyStorageAction = null
        action?.invoke()
    }
    val runWithLegacyStorageGuard: (() -> Unit) -> Unit = { action ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingLegacyStorageAction = action
            legacyStorageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            action()
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentState = uiState as? DownloadsUiState.Content
    val downloads = contentState?.downloads.orEmpty()
    val sections = contentState?.sections.orEmpty()
    val totalDownloadsCount = contentState?.totalDownloadsCount ?: 0
    val selectedFilter = contentState?.selectedFilter ?: DownloadFilterCategory.ALL
    val availableFilters = contentState?.availableFilters ?: DownloadFilterCategory.entries
    val showFilterChips = contentState?.showFilterChips ?: false
    val searchQuery = contentState?.searchQuery.orEmpty()
    val isSearchActive = contentState?.isSearchActive ?: false
    val selectedIds = contentState?.selectedIds.orEmpty()
    val isSelectionMode = selectedIds.isNotEmpty()
    val hasAnyDownloads = totalDownloadsCount > 0
    val chromeFlags = contentState?.chromeFlags
    val hasActive = chromeFlags?.hasActive ?: false
    val hasPaused = chromeFlags?.hasPaused ?: false
    val hasCompleted = chromeFlags?.hasCompleted ?: false
    val hasLiveTransfers = chromeFlags?.hasLiveTransfers ?: false

    val textFieldState = rememberTextFieldState(initialText = searchQuery)
    var showOverflowMenu by remember { mutableStateOf(false) }
    var sheetRecord by remember { mutableStateOf<DownloadRecord?>(null) }
    var deleteDialogIds by remember { mutableStateOf<Set<String>?>(null) }
    var renameTarget by remember { mutableStateOf<DownloadRecord?>(null) }

    val selectedRecords = remember(downloads, selectedIds) {
        downloads.filter { it.id in selectedIds }
    }

    val selectionBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = selectionBackState,
        isBackEnabled = isSelectionMode,
        onBackCompleted = onClearSelection,
    )

    val searchBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = searchBackState,
        isBackEnabled = !isSelectionMode && isSearchActive,
        onBackCompleted = { onSearchActiveChange(false) },
    )

    val currentSearchQuery by rememberUpdatedState(searchQuery)
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { query ->
                if (query != currentSearchQuery) {
                    onSearchQueryChange(query)
                }
            }
    }

    LaunchedEffect(searchQuery) {
        if (textFieldState.text.toString() != searchQuery) {
            textFieldState.setTextAndPlaceCursorAtEnd(searchQuery)
        }
    }

    SideEffect {
        if (!hasAnyDownloads || isSelectionMode) {
            if (showOverflowMenu) {
                showOverflowMenu = false
            }
            if (isSearchActive) {
                onSearchActiveChange(false)
            }
        }
        if (isSelectionMode && sheetRecord != null) {
            sheetRecord = null
        }
    }

    Scaffold(
        modifier = if (isSelectionMode || isSearchActive) {
            modifier
        } else {
            modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
        },
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.exclude(WindowInsets.navigationBars),
        topBar = {
            val topBarMode = when {
                isSelectionMode -> DownloadsTopBarMode.SELECTION
                isSearchActive -> DownloadsTopBarMode.SEARCH
                else -> DownloadsTopBarMode.NORMAL
            }
            DownloadsTopBar(
                topBarMode = topBarMode,
                selectedCount = selectedIds.size,
                textFieldState = textFieldState,
                hasAnyDownloads = hasAnyDownloads,
                showOverflowMenu = showOverflowMenu,
                hasActive = hasActive,
                hasPaused = hasPaused,
                hasCompleted = hasCompleted,
                scrollBehavior = scrollBehavior,
                onNavigateBack = onNavigateBack,
                onClearSelection = onClearSelection,
                onSelectAll = onSelectAll,
                onSearchActiveChange = onSearchActiveChange,
                onShowOverflowMenuChange = { showOverflowMenu = it },
                onPauseAllActive = onPauseAllActive,
                onResumeAllPaused = onResumeAllPaused,
                onClearCompleted = onClearCompleted,
                onDeleteAllClick = {
                    val ids = downloads.mapTo(LinkedHashSet()) { it.id }
                    if (ids.isNotEmpty()) {
                        deleteDialogIds = ids
                    }
                },
            )
        },
    ) { padding ->
        when (uiState) {
            DownloadsUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator()
                }
            }

            is DownloadsUiState.Content -> {
                if (!hasAnyDownloads) {
                    OopsEmptyStatePlaceholder(
                        iconRes = OopsIcons.Download,
                        title = stringResource(R.string.feature_downloads_impl_empty_title),
                        subtitle = stringResource(R.string.feature_downloads_impl_empty_subtitle),
                        badgeShape = OopsEmptyStateShape.Hexagon,
                        modifier = Modifier.padding(padding),
                    )
                } else {
                    DownloadsListContent(
                        sections = sections,
                        selectedFilter = selectedFilter,
                        availableFilters = availableFilters,
                        showFilterChips = showFilterChips,
                        isSearchActive = isSearchActive,
                        searchQuery = searchQuery,
                        selectedIds = selectedIds,
                        selectedRecords = selectedRecords,
                        isSelectionMode = isSelectionMode,
                        navBarPadding = navBarPadding,
                        context = context,
                        hasLiveTransfers = hasLiveTransfers,
                        progressFlow = progressFlow,
                        onFilterSelected = onFilterSelected,
                        onSwipeDelete = onSwipeDelete,
                        onStartSelection = onStartSelection,
                        onToggleSelection = onToggleSelection,
                        onOpenFile = onOpenFile,
                        onShowDetailsSheet = { sheetRecord = it },
                        onPause = onPause,
                        onResume = { id -> runWithLegacyStorageGuard { onResume(id) } },
                        onCancel = onCancel,
                        onShareFiles = onShareFiles,
                        onRequestDeleteSelected = { deleteDialogIds = it },
                        modifier = Modifier.padding(padding),
                    )
                }
            }
        }
    }

    DownloadsDialogHost(
        downloads = downloads,
        sheetRecord = sheetRecord,
        deleteDialogIds = deleteDialogIds,
        renameTarget = renameTarget,
        deleteFilesOnRemove = deleteFilesOnRemove,
        onDismissSheet = { sheetRecord = null },
        onDismissDeleteDialog = { deleteDialogIds = null },
        onDismissRenameDialog = { renameTarget = null },
        onRequestDelete = { deleteDialogIds = it },
        onRequestRename = { renameTarget = it },
        onOpenFile = onOpenFile,
        onShareFiles = onShareFiles,
        onCopyLinks = onCopyLinks,
        onOpenSourcePage = onOpenSourcePage,
        onOpenDownloadsFolder = onOpenDownloadsFolder,
        onPause = onPause,
        onResume = { id -> runWithLegacyStorageGuard { onResume(id) } },
        onCancel = onCancel,
        onRetry = { id -> runWithLegacyStorageGuard { onRetry(id) } },
        onConfirmDelete = onDeleteDownloads,
        onConfirmRename = onRenameDownload,
    )
}

private val EmptyDownloadProgressFlow: StateFlow<Map<String, DownloadProgress>> =
    MutableStateFlow(emptyMap())
