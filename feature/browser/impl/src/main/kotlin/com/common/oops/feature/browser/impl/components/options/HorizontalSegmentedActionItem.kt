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
package com.common.oops.feature.browser.impl.components.options

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.feature.browser.impl.R

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HorizontalSegmentedActionItem(
    @DrawableRes icon: Int,
    label: String,
    index: Int,
    count: Int,
    enabled: Boolean,
    selected: Boolean,
    colors: ListItemColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SegmentedListItem(
        selected = selected,
        onClick = onClick,
        shapes = horizontalSegmentedShapes(index = index, count = count),
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun horizontalSegmentedShapes(
    index: Int,
    count: Int,
): ListItemShapes {
    val defaultShapes = ListItemDefaults.shapes()
    return remember(defaultShapes, index, count) {
        val outerRadius = 18.dp
        val innerRadius = 6.dp
        val baseShape = when {
            count <= 1 -> RoundedCornerShape(outerRadius)

            index == 0 -> RoundedCornerShape(
                topStart = outerRadius,
                bottomStart = outerRadius,
                topEnd = innerRadius,
                bottomEnd = innerRadius,
            )

            index == count - 1 -> RoundedCornerShape(
                topStart = innerRadius,
                bottomStart = innerRadius,
                topEnd = outerRadius,
                bottomEnd = outerRadius,
            )

            else -> RoundedCornerShape(innerRadius)
        }
        val activeShape = RoundedCornerShape(14.dp)
        defaultShapes.copy(
            shape = baseShape,
            selectedShape = activeShape,
            pressedShape = activeShape,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ZoomSplitButton(
    zoomOutEnabled: Boolean,
    zoomInEnabled: Boolean,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zoomOutDescription = stringResource(R.string.feature_browser_impl_zoom_out)
    val zoomInDescription = stringResource(R.string.feature_browser_impl_zoom_in)
    SplitButtonLayout(
        modifier = modifier,
        leadingButton = {
            SplitButtonDefaults.TonalLeadingButton(
                onClick = onZoomOut,
                enabled = zoomOutEnabled,
            ) {
                Icon(
                    painter = painterResource(OopsIcons.Remove),
                    contentDescription = zoomOutDescription,
                    modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize),
                )
            }
        },
        trailingButton = {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                    TooltipAnchorPosition.Above,
                ),
                tooltip = {
                    PlainTooltip(
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Assertive
                            paneTitle = zoomInDescription
                        },
                    ) {
                        Text(text = zoomInDescription)
                    }
                },
                state = rememberTooltipState(),
            ) {
                SplitButtonDefaults.TrailingButton(
                    onClick = onZoomIn,
                    enabled = zoomInEnabled,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    elevation = ButtonDefaults.filledTonalButtonElevation(),
                ) {
                    Icon(
                        painter = painterResource(OopsIcons.Add),
                        contentDescription = zoomInDescription,
                        modifier = Modifier.size(SplitButtonDefaults.TrailingIconSize),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SegmentedShortcutRow(
    @DrawableRes icon: Int,
    label: String,
    index: Int,
    count: Int,
    colors: ListItemColors,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean = false,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val baseShapes = ListItemDefaults.segmentedShapes(index = index, count = count)
    val resolvedShapes = if (index == count - 1) {
        val bottomCorner = CornerSize(24.dp)
        val concentricBottomShape = (baseShapes.shape as? CornerBasedShape)?.copy(
            bottomStart = bottomCorner,
            bottomEnd = bottomCorner,
        ) ?: baseShapes.shape
        baseShapes.copy(shape = concentricBottomShape)
    } else {
        baseShapes
    }
    SegmentedListItem(
        selected = selected,
        onClick = onClick,
        shapes = resolvedShapes,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        leadingContent = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
        supportingContent = supportingContent,
        trailingContent = trailingContent,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@ThemePreviews
@Composable
private fun ZoomSplitButtonPreview() {
    OopsTheme {
        ZoomSplitButton(
            zoomOutEnabled = true,
            zoomInEnabled = true,
            onZoomOut = {},
            onZoomIn = {},
        )
    }
}

@ThemePreviews
@Composable
private fun ZoomSplitButtonDisabledPreview() {
    OopsTheme {
        ZoomSplitButton(
            zoomOutEnabled = false,
            zoomInEnabled = false,
            onZoomOut = {},
            onZoomIn = {},
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@ThemePreviews
@Composable
private fun HorizontalSegmentedActionItemPreview() {
    OopsTheme {
        Row(horizontalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            HorizontalSegmentedActionItem(
                icon = OopsIcons.Keep,
                label = "Bookmark",
                index = 0,
                count = 2,
                enabled = true,
                selected = false,
                colors = ListItemDefaults.segmentedColors(),
                onClick = {},
                modifier = Modifier.weight(1f),
            )
            HorizontalSegmentedActionItem(
                icon = OopsIcons.Share,
                label = "Share",
                index = 1,
                count = 2,
                enabled = true,
                selected = false,
                colors = ListItemDefaults.segmentedColors(),
                onClick = {},
                modifier = Modifier.weight(1f),
            )
        }
    }
}
