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
package com.common.oops.feature.browser.impl.components.chrome

import com.common.oops.core.model.browser.PreviewContinuityRecord
import com.common.oops.core.model.browser.TabSummary

/** Fixed role of each stacked preview card position. */
enum class StackedPreviewSlotRole {
    Front,
    Back,
}

/** Explicit display state for one stacked preview card slot. */
sealed interface StackedPreviewDisplay {
    data class RealPreview(
        val tabId: String,
        val thumbnailKey: String? = null,
    ) : StackedPreviewDisplay

    data class LoadingPlaceholder(
        val tabId: String,
    ) : StackedPreviewDisplay

    data object EmptyNoPreview : StackedPreviewDisplay
}

/** One fixed stacked preview slot. */
data class StackedPreviewSlot(
    val role: StackedPreviewSlotRole,
    val tabId: String? = null,
    val display: StackedPreviewDisplay,
) {
    init {
        require(
            (role == StackedPreviewSlotRole.Front && display !is StackedPreviewDisplay.EmptyNoPreview) ||
                (role == StackedPreviewSlotRole.Back && display !is StackedPreviewDisplay.EmptyNoPreview && tabId != null) ||
                display is StackedPreviewDisplay.EmptyNoPreview,
        ) {
            "slot display invariants must hold"
        }
        require(tabId == null || display !is StackedPreviewDisplay.EmptyNoPreview) {
            "tabId == null requires EmptyNoPreview"
        }
        require(tabId != null || display is StackedPreviewDisplay.EmptyNoPreview) {
            "tabId != null may only be RealPreview or LoadingPlaceholder"
        }
        require(role != StackedPreviewSlotRole.Front || display !is StackedPreviewDisplay.EmptyNoPreview || tabId == null) {
            "front slot with a tab cannot be empty"
        }
        when (display) {
            is StackedPreviewDisplay.RealPreview -> require(tabId == display.tabId) { "slot tabId must match display" }
            is StackedPreviewDisplay.LoadingPlaceholder -> require(tabId == display.tabId) { "slot tabId must match display" }
            StackedPreviewDisplay.EmptyNoPreview -> Unit
        }
    }
}

/** Exactly two stacked preview slots: the active front page and the companion back slot. */
data class StackedPreviewSlots(
    val front: StackedPreviewSlot,
    val back: StackedPreviewSlot,
) {
    init {
        require(front.role == StackedPreviewSlotRole.Front) { "front slot must have Front role" }
        require(back.role == StackedPreviewSlotRole.Back) { "back slot must have Back role" }
    }

    companion object {
        fun empty(): StackedPreviewSlots = StackedPreviewSlots(
            front = StackedPreviewSlot(
                role = StackedPreviewSlotRole.Front,
                tabId = null,
                display = StackedPreviewDisplay.EmptyNoPreview,
            ),
            back = StackedPreviewSlot(
                role = StackedPreviewSlotRole.Back,
                tabId = null,
                display = StackedPreviewDisplay.EmptyNoPreview,
            ),
        )
    }
}

/**
 * Builds the canonical two-slot stacked preview model for every tab count (zero, one, two, many).
 *
 * Visibility partition: only tabs matching [isPrivateMode] are considered so normal and private
 * previews never mix. Front is the selected (or most recent) visible tab; back is the
 * most-recent distinct visible tab, otherwise an explicit empty slot.
 */
fun buildStackedPreviewSlots(
    tabs: List<TabSummary>,
    selectedTabId: String?,
    previewContinuity: (tabId: String) -> PreviewContinuityRecord?,
    isPrivateMode: Boolean,
): StackedPreviewSlots {
    val visibleTabs = tabs.filter { !it.isArchived && it.isPrivate == isPrivateMode }
    val frontTab = visibleTabs.firstOrNull { it.id == selectedTabId }
        ?: visibleTabs.maxByOrNull { it.lastAccessedAtEpochMs }
    val backTab = frontTab?.let { front ->
        visibleTabs
            .asSequence()
            .filterNot { it.id == front.id }
            .maxByOrNull { it.lastAccessedAtEpochMs }
    }

    val frontSlot = if (frontTab == null) {
        StackedPreviewSlot(
            role = StackedPreviewSlotRole.Front,
            tabId = null,
            display = StackedPreviewDisplay.EmptyNoPreview,
        )
    } else {
        val continuity = previewContinuity(frontTab.id)?.takeIf { it.isPrivate == frontTab.isPrivate }
        StackedPreviewSlot(
            role = StackedPreviewSlotRole.Front,
            tabId = frontTab.id,
            display = displayFor(tab = frontTab, continuity = continuity, allowPlaceholder = true),
        )
    }

    val backSlot = if (backTab == null) {
        StackedPreviewSlot(
            role = StackedPreviewSlotRole.Back,
            tabId = null,
            display = StackedPreviewDisplay.EmptyNoPreview,
        )
    } else {
        val continuity = previewContinuity(backTab.id)?.takeIf { it.isPrivate == backTab.isPrivate }
        StackedPreviewSlot(
            role = StackedPreviewSlotRole.Back,
            tabId = backTab.id,
            display = displayFor(tab = backTab, continuity = continuity, allowPlaceholder = true),
        )
    }
    return StackedPreviewSlots(front = frontSlot, back = backSlot)
}

private fun displayFor(
    tab: TabSummary,
    continuity: PreviewContinuityRecord?,
    allowPlaceholder: Boolean,
): StackedPreviewDisplay {
    val hasContinuityPreview = continuity?.hasEverRenderedRealPreview == true
    val thumbnailPath = tab.thumbnailPath?.takeIf { it.isNotBlank() }
    return if (hasContinuityPreview || thumbnailPath != null) {
        val key = thumbnailPath ?: continuity?.latestPreviewToken?.takeIf { hasContinuityPreview }?.toString()
        StackedPreviewDisplay.RealPreview(tabId = tab.id, thumbnailKey = key)
    } else if (allowPlaceholder) {
        StackedPreviewDisplay.LoadingPlaceholder(tabId = tab.id)
    } else {
        StackedPreviewDisplay.EmptyNoPreview
    }
}
