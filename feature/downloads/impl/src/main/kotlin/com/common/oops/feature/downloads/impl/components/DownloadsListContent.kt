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
package com.common.oops.feature.downloads.impl.components

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.domain.downloads.DownloadDateBucket
import com.common.oops.core.model.browser.DownloadProgress
import com.common.oops.core.model.browser.DownloadRecord
import com.common.oops.core.model.browser.DownloadStatus
import com.common.oops.core.ui.OopsEmptyStatePlaceholder
import com.common.oops.core.ui.OopsEmptyStateShape
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.formatDownloadDateLabel
import com.common.oops.feature.downloads.impl.DownloadDateSection
import com.common.oops.feature.downloads.impl.DownloadFilterCategory
import com.common.oops.feature.downloads.impl.R
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun DownloadsListContent(
    sections: List<DownloadDateSection>,
    selectedFilter: DownloadFilterCategory,
    availableFilters: List<DownloadFilterCategory>,
    showFilterChips: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    selectedIds: Set<String>,
    selectedRecords: List<DownloadRecord>,
    isSelectionMode: Boolean,
    navBarPadding: Dp,
    context: Context,
    hasLiveTransfers: Boolean = false,
    progressFlow: StateFlow<Map<String, DownloadProgress>>,
    onFilterSelected: (DownloadFilterCategory) -> Unit,
    onSwipeDelete: (DownloadRecord) -> Unit,
    onStartSelection: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
    onOpenFile: (DownloadRecord) -> Unit,
    onShowDetailsSheet: (DownloadRecord) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onShareFiles: (List<DownloadRecord>) -> Unit,
    onRequestDeleteSelected: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spatialOffsetSpec = OopsMotion.standard.fastSpatialSpec<IntOffset>()
    val spatialSizeSpec = OopsMotion.standard.fastSpatialSpec<IntSize>()
    val effectsFloatSpec = OopsMotion.standard.fastEffectsSpec<Float>()
    val longClickHint = stringResource(R.string.feature_downloads_impl_select_item_hint)
    val deleteContentDescription = stringResource(R.string.feature_downloads_impl_delete)
    val deletePainter = painterResource(OopsIcons.Delete)
    val closePainter = painterResource(OopsIcons.Close)
    val moreVertPainter = painterResource(OopsIcons.MoreVert)
    val restColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val dismissColor = MaterialTheme.colorScheme.errorContainer
    val onErrorContainerColor = MaterialTheme.colorScheme.onErrorContainer

    Box(modifier = modifier.fillMaxSize()) {
        // Placed first for accessibility focus order before scrolling content.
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
            val hasShareable = selectedRecords.any {
                it.status == DownloadStatus.COMPLETED && !it.destinationUri.isNullOrBlank()
            }
            DownloadsSelectionFloatingToolbar(
                canShare = hasShareable,
                onShareSelected = { onShareFiles(selectedRecords) },
                onDeleteSelected = { onRequestDeleteSelected(selectedIds) },
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 0.dp,
                bottom = (if (isSelectionMode) 96.dp else 24.dp) + navBarPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            stickyHeader(
                key = "filter_chips",
                contentType = "filter_chips",
            ) {
                AnimatedVisibility(
                    visible = showFilterChips,
                    enter = expandVertically(spatialSizeSpec) + fadeIn(effectsFloatSpec),
                    exit = shrinkVertically(spatialSizeSpec) + fadeOut(effectsFloatSpec),
                ) {
                    DownloadsFilterChipsRow(
                        selectedFilter = selectedFilter,
                        onSelectFilter = onFilterSelected,
                        availableFilters = availableFilters,
                    )
                }
            }

            if (sections.isEmpty()) {
                item(
                    key = "filter_empty",
                    contentType = "filter_empty",
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.72f),
                        contentAlignment = Alignment.Center,
                    ) {
                        val isSearchEmpty = isSearchActive && searchQuery.isNotBlank()
                        OopsEmptyStatePlaceholder(
                            iconRes = if (isSearchEmpty) {
                                OopsIcons.SearchOff
                            } else {
                                OopsIcons.FolderOff
                            },
                            title = stringResource(
                                if (isSearchEmpty) {
                                    R.string.feature_downloads_impl_search_no_results
                                } else {
                                    R.string.feature_downloads_impl_filter_empty_title
                                },
                            ),
                            subtitle = stringResource(
                                if (isSearchEmpty) {
                                    R.string.feature_downloads_impl_search_no_results_subtitle
                                } else {
                                    R.string.feature_downloads_impl_filter_empty_subtitle
                                },
                            ),
                            badgeShape = OopsEmptyStateShape.Scalloped,
                            badgeSize = 84.dp,
                            iconSize = 36.dp,
                        )
                    }
                }
            } else {
                sections.forEachIndexed { sectionIndex, section ->
                    item(
                        key = "header-${section.key}",
                        contentType = "date_header",
                    ) {
                        val headerText = when (val bucket = section.bucket) {
                            DownloadDateBucket.Today ->
                                stringResource(R.string.feature_downloads_impl_group_today)

                            DownloadDateBucket.Yesterday ->
                                stringResource(R.string.feature_downloads_impl_group_yesterday)

                            is DownloadDateBucket.Date -> remember(bucket.dayStartEpochMs) {
                                formatDownloadDateLabel(bucket.dayStartEpochMs)
                            }
                        }
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .animateItem(
                                    fadeInSpec = effectsFloatSpec,
                                    placementSpec = spatialOffsetSpec,
                                    fadeOutSpec = effectsFloatSpec,
                                )
                                .padding(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = if (sectionIndex == 0) 6.dp else 16.dp,
                                    bottom = 6.dp,
                                ),
                        )
                    }
                    itemsIndexed(
                        items = section.records,
                        key = { _, item -> item.id },
                        contentType = { _, _ -> "download_item" },
                    ) { index, record ->
                        val dismissState = rememberSwipeToDismissBoxState()
                        val segmentedShapes = ListItemDefaults.segmentedShapes(
                            index = index,
                            count = section.records.size,
                        )
                        val itemShape = segmentedShapes.shape
                        val dismissDirection by remember(dismissState) {
                            derivedStateOf { dismissState.dismissDirection }
                        }

                        SwipeToDismissBox(
                            state = dismissState,
                            gesturesEnabled = !isSelectionMode,
                            onDismiss = { onSwipeDelete(record) },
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
                                            painter = deletePainter,
                                            contentDescription = deleteContentDescription,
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
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .animateItem(
                                    fadeInSpec = effectsFloatSpec,
                                    placementSpec = spatialOffsetSpec,
                                    fadeOutSpec = effectsFloatSpec,
                                ),
                        ) {
                            DownloadListItem(
                                record = record,
                                index = index,
                                count = section.records.size,
                                context = context,
                                isSelected = record.id in selectedIds,
                                isSelectionMode = isSelectionMode,
                                longClickLabel = longClickHint,
                                progressFlow = progressFlow,
                                segmentedShapes = segmentedShapes,
                                closePainter = closePainter,
                                moreVertPainter = moreVertPainter,
                                onClick = {
                                    if (isSelectionMode) {
                                        onToggleSelection(record.id)
                                    } else if (record.status == DownloadStatus.COMPLETED) {
                                        onOpenFile(record)
                                    } else {
                                        onShowDetailsSheet(record)
                                    }
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        onStartSelection(record.id)
                                    } else {
                                        onToggleSelection(record.id)
                                    }
                                },
                                onMenuClick = { onShowDetailsSheet(record) },
                                onPause = { onPause(record.id) },
                                onResume = { onResume(record.id) },
                                onCancel = { onCancel(record.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}
