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
package com.common.oops.feature.browser.impl.components.contextmenu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEachIndexed
import com.common.oops.core.model.browser.ContextMenuTarget

/**
 * Floating Material 3 Expressive [DropdownMenuPopup] web context menu anchored at the long-press
 * touch coordinates, populated with Firefox for Android's exact context menu actions and rules.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WebContextMenuPopup(
    target: ContextMenuTarget,
    canOpenInExternalApp: Boolean,
    onDismiss: () -> Unit,
    onAction: (WebContextMenuAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val actionGroups = remember(target, canOpenInExternalApp) {
        groupContextMenuActions(
            resolveWebContextMenuActions(target = target, canOpenInExternalApp = canOpenInExternalApp),
        )
    }
    if (actionGroups.isEmpty()) return

    val hasTouchCoordinates = target.screenX > 0 || target.screenY > 0
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = if (hasTouchCoordinates) {
                Modifier.offset { IntOffset(target.screenX, target.screenY) }
            } else {
                Modifier.align(Alignment.Center)
            },
        ) {
            DropdownMenuPopup(
                expanded = true,
                onDismissRequest = onDismiss,
                popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
                    MenuAnchorPosition.Below,
                ),
                modifier = modifier,
            ) {
                WebContextMenuGroups(
                    headerText = target.resolvedDisplayLink(),
                    isPrivate = target.isPrivate,
                    actionGroups = actionGroups,
                    onAction = onAction,
                )
            }
        }
    }
}

/**
 * Grouped Material 3 Expressive menu content shared between [WebContextMenuPopup] and Compose
 * previews.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WebContextMenuGroups(
    headerText: String,
    isPrivate: Boolean,
    actionGroups: List<List<WebContextMenuAction>>,
    onAction: (WebContextMenuAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasHeader = headerText.isNotBlank()
    val containerColor = if (isPrivate) {
        MaterialTheme.colorScheme.surfaceDim
    } else {
        MenuDefaults.groupStandardContainerColor
    }
    val allActions = remember(actionGroups) { actionGroups.flatten() }

    Column(
        modifier = modifier
            .widthIn(min = 180.dp, max = 280.dp)
            .width(IntrinsicSize.Max),
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(0, 1),
            modifier = Modifier.fillMaxWidth(),
            containerColor = containerColor,
        ) {
            if (hasHeader) {
                ZeroIntrinsicWidthBox(modifier = Modifier.fillMaxWidth()) {
                    MenuDefaults.DropdownMenuGroupLabel {
                        Text(
                            text = headerText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            var globalIndex = 0
            actionGroups.fastForEachIndexed { groupIndex, groupActions ->
                if (hasHeader || groupIndex > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    )
                }
                groupActions.fastForEachIndexed { _, action ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(action.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        shape = MenuDefaults.itemShape(globalIndex, allActions.size).shape,
                        onClick = { onAction(action) },
                        trailingContent = {
                            Icon(
                                painter = painterResource(action.icon),
                                contentDescription = null,
                                modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                            )
                        },
                    )
                    globalIndex++
                }
            }
        }
    }
}

internal fun groupContextMenuActions(
    actions: List<WebContextMenuAction>,
): List<List<WebContextMenuAction>> {
    if (actions.isEmpty()) return emptyList()
    val groups = mutableListOf<MutableList<WebContextMenuAction>>()
    for (action in actions) {
        val lastGroup = groups.lastOrNull()
        if (lastGroup == null || lastGroup.first().section != action.section) {
            groups.add(mutableListOf(action))
        } else {
            lastGroup.add(action)
        }
    }
    return groups
}

/**
 * Reports zero intrinsic width so the parent `Column(Modifier.width(IntrinsicSize.Max))` sizes
 * the menu strictly from the action groups while still measuring the header to that full width.
 */
@Composable
private fun ZeroIntrinsicWidthBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier,
        measurePolicy = object : MeasurePolicy {
            override fun MeasureScope.measure(
                measurables: List<Measurable>,
                constraints: Constraints,
            ): MeasureResult {
                val placeables = measurables.map { it.measure(constraints) }
                val width = placeables.maxOfOrNull { it.width } ?: constraints.minWidth
                val height = placeables.maxOfOrNull { it.height } ?: constraints.minHeight
                return layout(width, height) {
                    placeables.forEach { it.placeRelative(0, 0) }
                }
            }

            override fun IntrinsicMeasureScope.maxIntrinsicWidth(
                measurables: List<IntrinsicMeasurable>,
                height: Int,
            ): Int = 0

            override fun IntrinsicMeasureScope.minIntrinsicWidth(
                measurables: List<IntrinsicMeasurable>,
                height: Int,
            ): Int = 0
        },
    )
}
