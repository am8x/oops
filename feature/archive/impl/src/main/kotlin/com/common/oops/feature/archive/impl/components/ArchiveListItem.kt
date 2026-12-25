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

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.search.SiteFaviconBadge
import com.common.oops.feature.archive.impl.R

/**
 * Archived tab row rendered as a selectable segmented list item.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun ArchiveListItem(
    tab: TabSummary,
    index: Int,
    count: Int,
    isSelectedProvider: () -> Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    isSelectionMode: Boolean = false,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current,
    density: Density = LocalDensity.current,
    longClickLabel: String? = null,
    untitledLabel: String? = null,
    segmentedShapes: ListItemShapes = ListItemDefaults.segmentedShapes(index = index, count = count),
) {
    val isSelected by remember(isSelectedProvider) {
        derivedStateOf(isSelectedProvider)
    }
    val domain = remember(tab.url) { OopsUrlUtils.extractDisplayHost(tab.url) }
    val resolvedUntitledLabel = untitledLabel ?: stringResource(R.string.feature_archive_impl_untitled)
    val title = tab.title.ifBlank { domain.ifBlank { resolvedUntitledLabel } }
    val resolvedLongClickLabel = longClickLabel ?: stringResource(R.string.feature_archive_impl_select_item_hint)
    val itemShape = if (isSelected) segmentedShapes.selectedShape else segmentedShapes.shape
    val colorScheme = MaterialTheme.colorScheme
    val unselectedContainerColor = colorScheme.surfaceVariant
    val selectedContainerColor = colorScheme.secondaryContainer
    val contentColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val supportingColor = if (isSelected) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val rowModifier = if (!isSelectionMode) {
        modifier
            .fillMaxWidth()
            .clip(itemShape)
            .background(color = unselectedContainerColor, shape = itemShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = resolvedLongClickLabel,
            )
            .padding(
                start = 20.dp,
                top = 14.dp,
                bottom = 14.dp,
                end = 20.dp,
            )
    } else {
        val animatedContainerColor = animateColorAsState(
            targetValue = if (isSelected) selectedContainerColor else unselectedContainerColor,
            animationSpec = OopsMotion.standard.fastEffectsSpec(),
            label = "ArchiveItemContainerColor",
        )
        modifier
            .fillMaxWidth()
            .clip(itemShape)
            .drawBehind {
                drawRect(animatedContainerColor.value)
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = resolvedLongClickLabel,
            )
            .padding(
                start = 20.dp,
                top = 14.dp,
                bottom = 14.dp,
                end = 20.dp,
            )
    }

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (isSelected) {
                Box(
                    modifier = Modifier.size(ArchiveFaviconSize),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(OopsIcons.Check),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                val resolvedFaviconUrl = remember(tab.faviconUrl, tab.url) {
                    tab.faviconUrl?.takeIf { it.isNotBlank() }
                        ?: OopsUrlUtils.deriveDefaultFaviconUrl(tab.url)
                }
                SiteFaviconBadge(
                    faviconUrl = resolvedFaviconUrl,
                    host = domain,
                    isPrivate = tab.isPrivate,
                    size = ArchiveFaviconSize,
                    context = context,
                    density = density,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (domain.isNotBlank()) {
                    Text(
                        text = domain,
                        style = MaterialTheme.typography.bodyMedium,
                        color = supportingColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val ArchiveFaviconSize = 24.dp

@ThemePreviews
@Composable
private fun ArchiveListItemPreview() {
    OopsTheme {
        ArchiveListItem(
            tab = TabSummary(
                id = "1",
                url = "https://developer.android.com/jetpack/compose",
                title = "Jetpack Compose Documentation",
                createdAtEpochMs = 1L,
                lastAccessedAtEpochMs = 1L,
            ),
            index = 0,
            count = 1,
            isSelectedProvider = { false },
            onClick = {},
            onLongClick = {},
        )
    }
}

@ThemePreviews
@Composable
private fun ArchiveListItemSelectedPreview() {
    OopsTheme {
        ArchiveListItem(
            tab = TabSummary(
                id = "1",
                url = "https://developer.android.com/jetpack/compose",
                title = "Jetpack Compose Documentation",
                createdAtEpochMs = 1L,
                lastAccessedAtEpochMs = 1L,
            ),
            index = 0,
            count = 1,
            isSelectedProvider = { true },
            onClick = {},
            onLongClick = {},
        )
    }
}
