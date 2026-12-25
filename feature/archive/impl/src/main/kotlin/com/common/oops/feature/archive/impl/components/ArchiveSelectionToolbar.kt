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
package com.common.oops.feature.archive.impl.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.feature.archive.impl.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArchiveSelectionTopBar(
    selectedCount: Int,
    isAllSelected: Boolean,
    onCancelSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    modifier: Modifier = Modifier,
) {
    var showMenu by remember { mutableStateOf(false) }

    TopAppBar(
        modifier = modifier,
        title = {
            Text(
                text = stringResource(R.string.feature_archive_impl_selected_count, selectedCount),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(onClick = onCancelSelection) {
                Icon(
                    painter = painterResource(OopsIcons.Close),
                    contentDescription = stringResource(R.string.feature_archive_impl_clear_selection),
                )
            }
        },
        actions = {
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        painter = painterResource(OopsIcons.MoreVert),
                        contentDescription = stringResource(R.string.feature_archive_impl_more_options),
                    )
                }
                DropdownMenuPopup(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
                        MenuAnchorPosition.Below,
                    ),
                ) {
                    ArchiveSelectionMenuContent(
                        isAllSelected = isAllSelected,
                        onSelectAll = {
                            showMenu = false
                            onSelectAll()
                        },
                        onClearSelection = {
                            showMenu = false
                            onClearSelection()
                        },
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        scrollBehavior = scrollBehavior,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArchiveSelectionMenuContent(
    isAllSelected: Boolean,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DropdownMenuGroup(
        shapes = MenuDefaults.groupShape(index = 0, count = 1),
        containerColor = MenuDefaults.groupVibrantContainerColor,
        modifier = modifier
            .widthIn(min = 220.dp, max = 280.dp)
            .width(IntrinsicSize.Max),
    ) {
        if (isAllSelected) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.feature_archive_impl_clear_selection),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                shape = MenuDefaults.itemShape(0, 1).shape,
                colors = MenuDefaults.itemVibrantColors(),
                trailingContent = {
                    Icon(
                        painter = painterResource(OopsIcons.CloseSmall),
                        contentDescription = null,
                        modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                    )
                },
                onClick = onClearSelection,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.feature_archive_impl_select_all),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                shape = MenuDefaults.itemShape(0, 1).shape,
                colors = MenuDefaults.itemVibrantColors(),
                trailingContent = {
                    Icon(
                        painter = painterResource(OopsIcons.DoneAll),
                        contentDescription = null,
                        modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                    )
                },
                onClick = onSelectAll,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArchiveSelectionFloatingToolbar(
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val deleteLabel = stringResource(R.string.feature_archive_impl_delete_selected)
    val vibrantColors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()

    HorizontalFloatingToolbar(
        expanded = true,
        modifier = modifier,
        colors = vibrantColors,
        content = {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                    TooltipAnchorPosition.Above,
                ),
                tooltip = {
                    PlainTooltip(
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Assertive
                            paneTitle = deleteLabel
                        },
                    ) {
                        Text(text = deleteLabel)
                    }
                },
                state = rememberTooltipState(),
            ) {
                IconButton(onClick = onDeleteSelected) {
                    Icon(
                        painter = painterResource(OopsIcons.Delete),
                        contentDescription = deleteLabel,
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun ArchiveSelectionTopBarPreview() {
    OopsTheme {
        ArchiveSelectionTopBar(
            selectedCount = 3,
            isAllSelected = false,
            onCancelSelection = {},
            onSelectAll = {},
            onClearSelection = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun ArchiveSelectionTopBarAllSelectedPreview() {
    OopsTheme {
        ArchiveSelectionTopBar(
            selectedCount = 5,
            isAllSelected = true,
            onCancelSelection = {},
            onSelectAll = {},
            onClearSelection = {},
        )
    }
}

@ThemePreviews
@Composable
private fun ArchiveSelectionMenuSelectAllPreview() {
    OopsTheme {
        Box(modifier = Modifier.padding(16.dp)) {
            ArchiveSelectionMenuContent(
                isAllSelected = false,
                onSelectAll = {},
                onClearSelection = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun ArchiveSelectionMenuClearSelectionPreview() {
    OopsTheme {
        Box(modifier = Modifier.padding(16.dp)) {
            ArchiveSelectionMenuContent(
                isAllSelected = true,
                onSelectAll = {},
                onClearSelection = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun ArchiveSelectionFloatingToolbarPreview() {
    OopsTheme {
        Box(modifier = Modifier.padding(16.dp)) {
            ArchiveSelectionFloatingToolbar(
                onDeleteSelected = {},
            )
        }
    }
}
