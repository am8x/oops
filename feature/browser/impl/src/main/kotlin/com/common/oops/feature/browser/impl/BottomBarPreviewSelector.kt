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
package com.common.oops.feature.browser.impl

import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.PreviewContinuityRecord
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.AutoArchiveDuration
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots
import com.common.oops.feature.browser.impl.components.chrome.buildStackedPreviewSlots

/**
 * Delegates to the fixed two-slot [buildStackedPreviewSlots] policy so every call returns exactly
 * `front` and `back` roles (no list-size branching for zero/one/two tabs).
 */
internal fun selectBottomBarPreviews(
    tabs: List<TabSummary>,
    selectedTabId: String?,
    previewContinuity: (tabId: String) -> PreviewContinuityRecord? = { null },
    isPrivateMode: Boolean = false,
): StackedPreviewSlots = buildStackedPreviewSlots(
    tabs = tabs,
    selectedTabId = selectedTabId,
    previewContinuity = previewContinuity,
    isPrivateMode = isPrivateMode,
)

/**
 * Resolves the adjacent visible tab for a horizontal bottom-bar swipe, mirroring Firefox's
 * `ToolbarGestureHandler`: only tabs in the active tab's privacy group are eligible and the list
 * does not wrap at either end.
 */
internal fun resolveAdjacentTab(
    snapshot: BrowserTabsSnapshot,
    autoArchiveDuration: AutoArchiveDuration,
    currentIsPrivate: Boolean,
    next: Boolean,
    getPartitionedTabs: GetPartitionedTabsUseCase,
): TabSummary? {
    val partitioned = getPartitionedTabs(
        snapshot = snapshot,
        autoArchiveDuration = autoArchiveDuration,
    )
    val tabs = if (currentIsPrivate) partitioned.privateTabs else partitioned.activeTabs
    if (tabs.size <= 1) return null
    val selectedId = partitioned.selectedTabId ?: snapshot.selectedTabId ?: return null
    val currentIndex = tabs.indexOfFirst { it.id == selectedId }
    if (currentIndex < 0) return null
    val targetIndex = if (next) currentIndex + 1 else currentIndex - 1
    return tabs.getOrNull(targetIndex)
}

internal fun selectAdjacentTabId(
    snapshot: BrowserTabsSnapshot,
    autoArchiveDuration: AutoArchiveDuration,
    isPrivate: Boolean,
    next: Boolean,
    getPartitionedTabs: GetPartitionedTabsUseCase,
): String? = resolveAdjacentTab(
    snapshot = snapshot,
    autoArchiveDuration = autoArchiveDuration,
    currentIsPrivate = isPrivate,
    next = next,
    getPartitionedTabs = getPartitionedTabs,
)?.id
