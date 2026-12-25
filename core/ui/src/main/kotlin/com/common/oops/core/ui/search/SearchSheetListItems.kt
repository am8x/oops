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
package com.common.oops.core.ui.search

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

/**
 * Resolves the container color for cards, tiles, and segmented list items inside browser
 * bottom sheets so they match the dark-mode tonal hierarchy while remaining clearly visible
 * in light mode.
 */
@Composable
fun browserSheetItemContainerColor(): Color {
    val colorScheme = MaterialTheme.colorScheme
    return remember(colorScheme) {
        if (colorScheme.surface.luminance() < 0.5f) {
            colorScheme.surfaceContainerHighest
        } else {
            colorScheme.surfaceContainerLow
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchSheetListItem(
    title: String,
    subtitle: String?,
    index: Int,
    count: Int,
    leadingContent: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrivate: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val annotatedTitle = remember(title) { AnnotatedString(title) }
    SearchSheetListItem(
        title = annotatedTitle,
        subtitle = subtitle,
        index = index,
        count = count,
        leadingContent = leadingContent,
        onClick = onClick,
        modifier = modifier,
        isPrivate = isPrivate,
        trailingContent = trailingContent,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchSheetListItem(
    title: AnnotatedString,
    subtitle: String?,
    index: Int,
    count: Int,
    leadingContent: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrivate: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = browserSheetItemContainerColor()
    val colors = ListItemDefaults.segmentedColors(
        containerColor = containerColor,
        contentColor = colorScheme.onSurface,
        supportingContentColor = colorScheme.onSurfaceVariant,
        leadingContentColor = colorScheme.onSurfaceVariant,
        trailingContentColor = colorScheme.onSurfaceVariant,
    )
    SegmentedListItem(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = colors,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        supportingContent = subtitle?.let { text ->
            {
                Text(
                    text = text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun BangTriggerBadge(
    trigger: String,
    modifier: Modifier = Modifier,
) {
    val labelStyle = MaterialTheme.typography.labelMedium
    val badgeStyle = remember(labelStyle) {
        labelStyle.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier,
    ) {
        Text(
            text = "!$trigger",
            style = badgeStyle,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@ThemePreviews
@Composable
private fun SearchSheetListItemPreview() {
    OopsTheme {
        SearchSheetListItem(
            title = "Wikipedia",
            subtitle = "Florida Man",
            index = 0,
            count = 1,
            leadingContent = {
                LeadingDrawableIcon(
                    icon = OopsIcons.Search,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            trailingContent = {
                BangTriggerBadge(trigger = "w")
            },
            onClick = {},
        )
    }
}
