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
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewDisplay
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlotRole
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class BottomBarPreviewSelectorTest {

    private val useCase = GetPartitionedTabsUseCase()
    private val now = System.currentTimeMillis()

    private fun tab(
        id: String,
        isPrivate: Boolean = false,
        ageMs: Long = 0L,
        thumbnailPath: String? = null,
    ) = TabSummary(
        id = id,
        url = "https://$id.test",
        title = id,
        createdAtEpochMs = now - ageMs,
        lastAccessedAtEpochMs = now - ageMs,
        isPrivate = isPrivate,
        thumbnailPath = thumbnailPath,
    )

    private fun resolve(
        snapshot: BrowserTabsSnapshot,
        isPrivate: Boolean,
        next: Boolean,
    ): TabSummary? = resolveAdjacentTab(
        snapshot = snapshot,
        autoArchiveDuration = AutoArchiveDuration.HOURS_24,
        currentIsPrivate = isPrivate,
        next = next,
        getPartitionedTabs = useCase,
    )

    @Test
    fun `swiping left selects next tab and swiping right selects previous tab without wrapping`() {
        val snapshot = BrowserTabsSnapshot(
            tabs = listOf(tab("a"), tab("b"), tab("c")),
            selectedTabId = "b",
        )

        assertEquals("c", resolve(snapshot, isPrivate = false, next = true)?.id)
        assertEquals("a", resolve(snapshot, isPrivate = false, next = false)?.id)

        val atEnd = snapshot.copy(selectedTabId = "c")
        assertNull(resolve(atEnd, isPrivate = false, next = true))
        assertEquals("b", resolve(atEnd, isPrivate = false, next = false)?.id)

        val atStart = snapshot.copy(selectedTabId = "a")
        assertNull(resolve(atStart, isPrivate = false, next = false))
        assertEquals("b", resolve(atStart, isPrivate = false, next = true)?.id)
    }

    @Test
    fun `private and normal tabs never swipe into each other`() {
        val snapshot = BrowserTabsSnapshot(
            tabs = listOf(
                tab("n1"),
                tab("p1", isPrivate = true),
                tab("n2"),
                tab("p2", isPrivate = true),
            ),
            selectedTabId = "n1",
        )

        assertEquals("n2", resolve(snapshot, isPrivate = false, next = true)?.id)
        assertNull(resolve(snapshot, isPrivate = false, next = false)?.id)

        val privateSnapshot = snapshot.copy(selectedTabId = "p1")
        assertEquals("p2", resolve(privateSnapshot, isPrivate = true, next = true)?.id)
        assertNull(resolve(privateSnapshot, isPrivate = true, next = false)?.id)
    }

    @Test
    fun `archived tabs are skipped when resolving adjacent swipe targets`() {
        val snapshot = BrowserTabsSnapshot(
            tabs = listOf(
                tab("active"),
                tab("archived", ageMs = 200_000_000L),
                tab("fresh"),
            ),
            selectedTabId = "active",
        )

        assertEquals("fresh", resolve(snapshot, isPrivate = false, next = true)?.id)
    }

    @Test
    fun `selectBottomBarPreviews always returns full two slot model for zero one and many tabs`() {
        val zero = selectBottomBarPreviews(emptyList(), selectedTabId = null)
        assertIs<StackedPreviewSlots>(zero)
        assertEquals(StackedPreviewSlotRole.Front, zero.front.role)
        assertEquals(StackedPreviewSlotRole.Back, zero.back.role)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, zero.front.display)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, zero.back.display)

        val one = selectBottomBarPreviews(
            tabs = listOf(tab("solo")),
            selectedTabId = "solo",
            previewContinuity = { id ->
                if (id == "solo") {
                    PreviewContinuityRecord("solo", hasEverRenderedRealPreview = true, latestPreviewToken = 1L)
                } else {
                    null
                }
            },
        )
        assertEquals("solo", one.front.tabId)
        assertEquals(StackedPreviewDisplay.RealPreview("solo", "1"), one.front.display)
        assertEquals(null, one.back.tabId)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, one.back.display)

        val two = selectBottomBarPreviews(
            tabs = listOf(tab("a", ageMs = 2_000L, thumbnailPath = "/tmp/a.jpg"), tab("b", ageMs = 1_000L)),
            selectedTabId = "b",
        )
        assertEquals("b", two.front.tabId)
        assertEquals(StackedPreviewDisplay.LoadingPlaceholder("b"), two.front.display)
        assertEquals("a", two.back.tabId)
        assertEquals(StackedPreviewDisplay.RealPreview("a", "/tmp/a.jpg"), two.back.display)
    }
}
