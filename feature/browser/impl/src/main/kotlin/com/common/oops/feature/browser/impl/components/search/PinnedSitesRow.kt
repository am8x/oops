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
package com.common.oops.feature.browser.impl.components.search

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.ui.OopsPreviewParameterData
import com.common.oops.core.ui.search.browserSheetItemContainerColor
import com.common.oops.feature.browser.impl.components.options.horizontalSegmentedShapes
import kotlin.math.roundToInt

private const val MAX_VISIBLE_EQUAL_PINNED_SITES = 4

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PinnedSitesRow(
    pinnedSites: List<BookmarkItem>,
    isPrivate: Boolean,
    onPinnedSiteClick: (BookmarkItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = browserSheetItemContainerColor()
    val fallbackIconTint = MaterialTheme.colorScheme.onSurfaceVariant
    val itemColors = ListItemDefaults.segmentedColors(
        containerColor = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        supportingContentColor = fallbackIconTint,
        leadingContentColor = fallbackIconTint,
        trailingContentColor = fallbackIconTint,
    )

    if (pinnedSites.size <= MAX_VISIBLE_EQUAL_PINNED_SITES) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            pinnedSites.forEachIndexed { index, bookmark ->
                PinnedSiteSegmentedItem(
                    bookmark = bookmark,
                    index = index,
                    count = pinnedSites.size,
                    colors = itemColors,
                    fallbackIconTint = fallbackIconTint,
                    onClick = { onPinnedSiteClick(bookmark) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        val density = LocalDensity.current
        val gapPx = with(density) { ListItemDefaults.SegmentedGap.roundToPx() }
        var scrollOffsetPx by remember { mutableFloatStateOf(0f) }
        var maxScrollPx by remember { mutableFloatStateOf(0f) }
        val scrollableState = rememberScrollableState { delta ->
            val previous = scrollOffsetPx
            val next = (previous - delta).coerceIn(0f, maxScrollPx)
            scrollOffsetPx = next
            previous - next
        }
        Layout(
            content = {
                pinnedSites.forEachIndexed { index, bookmark ->
                    key(bookmark.id) {
                        PinnedSiteSegmentedItem(
                            bookmark = bookmark,
                            index = index,
                            count = pinnedSites.size,
                            colors = itemColors,
                            fallbackIconTint = fallbackIconTint,
                            onClick = { onPinnedSiteClick(bookmark) },
                        )
                    }
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .clipToBounds()
                .scrollable(
                    state = scrollableState,
                    orientation = Orientation.Horizontal,
                    flingBehavior = ScrollableDefaults.flingBehavior(),
                ),
        ) { measurables, constraints ->
            val viewportWidthPx = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                constraints.minWidth
            }
            val totalGapPx = gapPx * (MAX_VISIBLE_EQUAL_PINNED_SITES - 1)
            val itemWidthPx = ((viewportWidthPx - totalGapPx) / MAX_VISIBLE_EQUAL_PINNED_SITES)
                .coerceAtLeast(0)
            val itemConstraints = Constraints.fixedWidth(itemWidthPx)
            val placeables = measurables.map { it.measure(itemConstraints) }
            val heightPx = placeables.maxOfOrNull { it.height } ?: 0
            val contentWidthPx = if (placeables.isEmpty()) {
                0
            } else {
                placeables.size * itemWidthPx + (placeables.size - 1) * gapPx
            }
            val nextMaxScroll = (contentWidthPx - viewportWidthPx).coerceAtLeast(0).toFloat()
            maxScrollPx = nextMaxScroll
            if (scrollOffsetPx > nextMaxScroll) {
                scrollOffsetPx = nextMaxScroll
            }
            layout(viewportWidthPx, heightPx) {
                var x = -scrollOffsetPx.roundToInt()
                placeables.forEach { placeable ->
                    if (x + placeable.width >= 0 && x <= viewportWidthPx) {
                        placeable.placeRelative(x, 0)
                    }
                    x += placeable.width + gapPx
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PinnedSiteSegmentedItem(
    bookmark: BookmarkItem,
    index: Int,
    count: Int,
    colors: ListItemColors,
    fallbackIconTint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val faviconUrl = remember(bookmark.url) {
        OopsUrlUtils.deriveDefaultFaviconUrl(bookmark.url)
    }
    val displayTitle = remember(bookmark.title, bookmark.url) {
        bookmark.title.ifBlank {
            OopsUrlUtils.extractDisplayHost(bookmark.url)
        }
    }
    SegmentedListItem(
        onClick = onClick,
        shapes = horizontalSegmentedShapes(index = index, count = count),
        modifier = modifier,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            FaviconLeadingIcon(
                faviconUrl = faviconUrl,
                fallbackIcon = OopsIcons.Globe,
                fallbackTint = fallbackIconTint,
                iconSize = 24.dp,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@ThemePreviews
@Composable
private fun PinnedSitesRowPreview() {
    OopsTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            PinnedSitesRow(
                pinnedSites = OopsPreviewParameterData.sampleBookmarks + BookmarkItem(
                    id = "bm-4",
                    url = "https://www.google.com/search?q=vg",
                    title = "vg - Google Search",
                    createdAtEpochMs = 1_795_740_000_000L,
                ),
                isPrivate = false,
                onPinnedSiteClick = {},
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}
