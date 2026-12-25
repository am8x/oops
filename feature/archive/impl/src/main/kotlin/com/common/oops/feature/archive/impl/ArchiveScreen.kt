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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.OopsEmptyStatePlaceholder
import com.common.oops.core.ui.OopsEmptyStateShape
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.search.FaviconImageRequests
import com.common.oops.feature.archive.impl.components.ArchiveClearConfirmDialog
import com.common.oops.feature.archive.impl.components.ArchiveInlineSearchBar
import com.common.oops.feature.archive.impl.components.ArchiveListItem
import com.common.oops.feature.archive.impl.components.ArchiveOverflowMenu
import com.common.oops.feature.archive.impl.components.ArchiveSelectionFloatingToolbar
import com.common.oops.feature.archive.impl.components.ArchiveSelectionTopBar
import com.common.oops.feature.archive.impl.components.ArchiveTooltipIconButton
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Composable
internal fun ArchiveRoute(
    onNavigateBack: () -> Unit,
    onTabRestored: () -> Unit,
    onShowSnackbar: suspend (message: String, actionLabel: String?) -> Boolean,
    modifier: Modifier = Modifier,
    viewModel: ArchiveViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val context = LocalContext.current

    val readySections = (uiState as? ArchiveUiState.Ready)?.sections
    val archivedFaviconUrls = remember(readySections) {
        readySections?.let(::archivedFaviconUrls).orEmpty()
    }
    LaunchedEffect(archivedFaviconUrls, context) {
        if (archivedFaviconUrls.isNotEmpty()) {
            FaviconImageRequests.prefetchFavicons(context, archivedFaviconUrls)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ArchiveEvent.OpenRestoredTab -> onTabRestored()

                is ArchiveEvent.ShowDeletedUndo -> {
                    val undoLabel = resources.getString(R.string.feature_archive_impl_undo)
                    val message = when {
                        event.count > 1 -> resources.getString(
                            R.string.feature_archive_impl_items_deleted,
                            event.count,
                        )

                        event.itemLabel.isNotBlank() -> resources.getString(
                            R.string.feature_archive_impl_item_deleted,
                            event.itemLabel,
                        )

                        else -> resources.getString(R.string.feature_archive_impl_item_deleted_fallback)
                    }
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        val undone = onShowSnackbar(message, undoLabel)
                        if (undone) {
                            viewModel.onUndoDelete()
                        }
                    }
                }

                ArchiveEvent.ShowCleared -> {
                    val clearedMessage = resources.getString(R.string.feature_archive_impl_cleared)
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        onShowSnackbar(clearedMessage, null)
                    }
                }
            }
        }
    }

    ArchiveScreen(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onSearchQueryChanged = viewModel::onSearchQueryChanged,
        onSearchActiveChange = viewModel::onSearchActiveChange,
        onStartSelection = viewModel::onStartSelection,
        onToggleSelection = viewModel::onToggleSelection,
        onSelectAll = viewModel::onSelectAll,
        onClearSelection = viewModel::onClearSelection,
        onRestoreArchivedTab = viewModel::onRestoreArchivedTab,
        onDeleteArchivedTab = viewModel::onDeleteArchivedTab,
        onDeleteSelectedTabs = viewModel::onDeleteSelectedTabs,
        onClearArchive = viewModel::onClearArchive,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArchiveScreen(
    uiState: ArchiveUiState,
    onNavigateBack: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    onStartSelection: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onRestoreArchivedTab: (String) -> Unit,
    onDeleteArchivedTab: (TabSummary) -> Unit,
    onDeleteSelectedTabs: (Set<String>) -> Unit,
    onClearArchive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val readyState = uiState as? ArchiveUiState.Ready
    val hasAnyArchivedTabs = readyState?.hasAnyArchivedTabs ?: false
    val searchQuery = readyState?.query.orEmpty()
    val isSearchActive = readyState?.isSearchActive ?: false
    val selectedIds = readyState?.selectedIds.orEmpty()
    val isSelectionMode = selectedIds.isNotEmpty()
    val textFieldState = rememberTextFieldState(initialText = searchQuery)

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

    val rootBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = rootBackState,
        isBackEnabled = !isSelectionMode && !isSearchActive,
        onBackCompleted = onNavigateBack,
    )

    val currentSearchQuery by rememberUpdatedState(searchQuery)
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { query ->
                if (query != currentSearchQuery) {
                    onSearchQueryChanged(query)
                }
            }
    }

    LaunchedEffect(searchQuery) {
        if (textFieldState.text.toString() != searchQuery) {
            textFieldState.setTextAndPlaceCursorAtEnd(searchQuery)
        }
    }

    SideEffect {
        if (!hasAnyArchivedTabs || isSelectionMode) {
            if (showOverflowMenu) {
                showOverflowMenu = false
            }
            if (isSearchActive) {
                onSearchActiveChange(false)
            }
        }
    }

    val scaffoldModifier = if (isSelectionMode || isSearchActive) {
        modifier.fillMaxSize()
    } else {
        modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
    }
    Scaffold(
        modifier = scaffoldModifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.exclude(WindowInsets.navigationBars),
        topBar = {
            val topBarMode = when {
                isSelectionMode -> ArchiveTopBarMode.SELECTION
                isSearchActive -> ArchiveTopBarMode.SEARCH
                else -> ArchiveTopBarMode.NORMAL
            }
            val spatialSpec = OopsMotion.standard.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
            val effectsSpec = OopsMotion.standard.fastEffectsSpec<Float>()
            AnimatedContent(
                targetState = topBarMode,
                transitionSpec = {
                    (fadeIn(animationSpec = effectsSpec) + slideInVertically(animationSpec = spatialSpec) { -it / 4 })
                        .togetherWith(
                            fadeOut(animationSpec = effectsSpec) +
                                slideOutVertically(animationSpec = spatialSpec) { -it / 4 },
                        )
                        .using(SizeTransform(clip = false))
                },
                label = "archive_top_bar",
            ) { mode ->
                when (mode) {
                    ArchiveTopBarMode.SELECTION -> {
                        ArchiveSelectionTopBar(
                            selectedCount = selectedIds.size,
                            isAllSelected = readyState != null &&
                                selectedIds.isNotEmpty() &&
                                readyState.sections.all { section ->
                                    section.tabs.all { tab -> tab.id in selectedIds }
                                },
                            onCancelSelection = onClearSelection,
                            onSelectAll = onSelectAll,
                            onClearSelection = onClearSelection,
                        )
                    }

                    ArchiveTopBarMode.SEARCH -> {
                        ArchiveInlineSearchBar(
                            textFieldState = textFieldState,
                            onCloseSearch = { onSearchActiveChange(false) },
                        )
                    }

                    ArchiveTopBarMode.NORMAL -> {
                        MediumFlexibleTopAppBar(
                            title = {
                                Text(
                                    text = stringResource(R.string.feature_archive_impl_title),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            navigationIcon = {
                                ArchiveTooltipIconButton(
                                    iconRes = OopsIcons.ArrowBack,
                                    contentDescription = stringResource(R.string.feature_archive_impl_back),
                                    onClick = onNavigateBack,
                                )
                            },
                            actions = {
                                if (hasAnyArchivedTabs) {
                                    ArchiveTooltipIconButton(
                                        iconRes = OopsIcons.Search,
                                        contentDescription = stringResource(R.string.feature_archive_impl_search),
                                        onClick = { onSearchActiveChange(true) },
                                    )
                                    Box {
                                        ArchiveTooltipIconButton(
                                            iconRes = OopsIcons.MoreVert,
                                            contentDescription = stringResource(
                                                R.string.feature_archive_impl_more_options,
                                            ),
                                            onClick = { showOverflowMenu = true },
                                        )
                                        ArchiveOverflowMenu(
                                            expanded = showOverflowMenu,
                                            onDismiss = { showOverflowMenu = false },
                                            onClearArchive = {
                                                showOverflowMenu = false
                                                showClearConfirmDialog = true
                                            },
                                        )
                                    }
                                }
                            },
                            scrollBehavior = scrollBehavior,
                        )
                    }
                }
            }
        },
    ) { padding ->
        when (uiState) {
            ArchiveUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator()
                }
            }

            is ArchiveUiState.Ready -> {
                if (!uiState.hasAnyArchivedTabs) {
                    ArchiveImeSafeEmptyState(modifier = Modifier.padding(padding)) {
                        OopsEmptyStatePlaceholder(
                            iconRes = OopsIcons.ArchiveFilled,
                            title = stringResource(R.string.feature_archive_impl_empty_title),
                            subtitle = stringResource(R.string.feature_archive_impl_empty_subtitle),
                            badgeShape = OopsEmptyStateShape.Clover,
                        )
                    }
                } else if (uiState.sections.isEmpty()) {
                    ArchiveImeSafeEmptyState(modifier = Modifier.padding(padding)) {
                        OopsEmptyStatePlaceholder(
                            iconRes = OopsIcons.SearchOff,
                            title = stringResource(R.string.feature_archive_impl_empty_search_title),
                            subtitle = stringResource(R.string.feature_archive_impl_empty_search_subtitle),
                            badgeShape = OopsEmptyStateShape.Scalloped,
                        )
                    }
                } else {
                    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val spatialOffsetSpec = OopsMotion.standard.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
                    val effectsFloatSpec = OopsMotion.standard.fastEffectsSpec<Float>()
                    val hoistedContext = LocalContext.current
                    val hoistedDensity = LocalDensity.current
                    val hoistedLongClickLabel = stringResource(R.string.feature_archive_impl_select_item_hint)
                    val hoistedUntitledLabel = stringResource(R.string.feature_archive_impl_untitled)
                    val hoistedDeleteLabel = stringResource(R.string.feature_archive_impl_delete)
                    val hoistedDeletePainter = painterResource(OopsIcons.Delete)
                    val restColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    val dismissColor = MaterialTheme.colorScheme.errorContainer
                    val onErrorContainerColor = MaterialTheme.colorScheme.onErrorContainer
                    val currentSelectedIds by rememberUpdatedState(selectedIds)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                    ) {
                        AnimatedVisibility(
                            visible = isSelectionMode,
                            enter = fadeIn(effectsFloatSpec) + slideInVertically(spatialOffsetSpec) { it / 2 },
                            exit = fadeOut(effectsFloatSpec) + slideOutVertically(spatialOffsetSpec) { it / 2 },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .offset(y = -FloatingToolbarDefaults.ScreenOffset)
                                .zIndex(1f),
                        ) {
                            ArchiveSelectionFloatingToolbar(
                                onDeleteSelected = { onDeleteSelectedTabs(selectedIds) },
                            )
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                top = 8.dp,
                                end = 16.dp,
                                bottom = (if (isSelectionMode) 96.dp else 24.dp) + navBarBottom,
                            ),
                            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                        ) {
                            uiState.sections.forEachIndexed { sectionIndex, section ->
                                item(
                                    key = "header-${section.group.name}",
                                    contentType = "group_header",
                                ) {
                                    Text(
                                        text = stringResource(section.group.labelRes),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = effectsFloatSpec,
                                                placementSpec = spatialOffsetSpec,
                                                fadeOutSpec = effectsFloatSpec,
                                            )
                                            .padding(
                                                start = 4.dp,
                                                top = if (sectionIndex == 0) 4.dp else 16.dp,
                                                bottom = 6.dp,
                                            ),
                                    )
                                }
                                itemsIndexed(
                                    items = section.tabs,
                                    key = { _, tab -> tab.id },
                                    contentType = { _, _ -> "archived_tab" },
                                ) { index, tab ->
                                    val dismissState = rememberSwipeToDismissBoxState()
                                    val segmentedShapes = ListItemDefaults.segmentedShapes(
                                        index = index,
                                        count = section.tabs.size,
                                    )
                                    val itemShape = segmentedShapes.shape
                                    val isSelectedProvider = remember(tab.id) {
                                        { tab.id in currentSelectedIds }
                                    }
                                    val onItemClick = remember(tab.id, isSelectionMode) {
                                        {
                                            if (isSelectionMode) {
                                                onToggleSelection(tab.id)
                                            } else {
                                                onRestoreArchivedTab(tab.id)
                                            }
                                        }
                                    }
                                    val onItemLongClick = remember(tab.id, isSelectionMode) {
                                        {
                                            if (!isSelectionMode) {
                                                onStartSelection(tab.id)
                                            } else {
                                                onToggleSelection(tab.id)
                                            }
                                        }
                                    }
                                    val dismissDirection by remember(dismissState) {
                                        derivedStateOf { dismissState.dismissDirection }
                                    }

                                    SwipeToDismissBox(
                                        state = dismissState,
                                        gesturesEnabled = !isSelectionMode,
                                        onDismiss = {
                                            onDeleteArchivedTab(tab)
                                        },
                                        backgroundContent = {
                                            val alignment = when (dismissDirection) {
                                                SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                                SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                                                SwipeToDismissBoxValue.Settled -> null
                                            }
                                            if (alignment != null) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(itemShape)
                                                        .drawBehind {
                                                            drawRect(
                                                                lerp(
                                                                    restColor,
                                                                    dismissColor,
                                                                    dismissState.progress,
                                                                ),
                                                            )
                                                        }
                                                        .padding(horizontal = 20.dp),
                                                ) {
                                                    Icon(
                                                        painter = hoistedDeletePainter,
                                                        contentDescription = hoistedDeleteLabel,
                                                        tint = onErrorContainerColor,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .wrapContentSize(alignment)
                                                            .graphicsLayer {
                                                                val p = dismissState.progress.coerceIn(0f, 1f)
                                                                val scale = 0.8f + 0.2f * p
                                                                scaleX = scale
                                                                scaleY = scale
                                                                alpha = (0.4f + 0.6f * p).coerceIn(0f, 1f)
                                                            },
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = effectsFloatSpec,
                                            placementSpec = spatialOffsetSpec,
                                            fadeOutSpec = effectsFloatSpec,
                                        ),
                                    ) {
                                        ArchiveListItem(
                                            tab = tab,
                                            index = index,
                                            count = section.tabs.size,
                                            isSelectedProvider = isSelectedProvider,
                                            isSelectionMode = isSelectionMode,
                                            onClick = onItemClick,
                                            onLongClick = onItemLongClick,
                                            context = hoistedContext,
                                            density = hoistedDensity,
                                            longClickLabel = hoistedLongClickLabel,
                                            untitledLabel = hoistedUntitledLabel,
                                            segmentedShapes = segmentedShapes,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirmDialog) {
        ArchiveClearConfirmDialog(
            onConfirm = {
                showClearConfirmDialog = false
                onClearArchive()
            },
            onDismiss = { showClearConfirmDialog = false },
        )
    }
}

@Composable
private fun ArchiveImeSafeEmptyState(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scrollState = rememberScrollState()
    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                content()
            }
        },
    ) { measurables, constraints ->
        val minHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight
        val maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else Constraints.Infinity
        val placeable = measurables.first().measure(
            constraints.copy(minHeight = minHeight, maxHeight = maxHeight),
        )
        layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }
}

private enum class ArchiveTopBarMode {
    NORMAL,
    SEARCH,
    SELECTION,
}

internal fun archivedFaviconUrls(sections: List<ArchiveTimeGroupSection>): List<String> = sections.flatMap { section ->
    section.tabs.mapNotNull { tab ->
        tab.faviconUrl?.takeIf { it.isNotBlank() }
            ?: OopsUrlUtils.deriveDefaultFaviconUrl(tab.url)
    }
}
