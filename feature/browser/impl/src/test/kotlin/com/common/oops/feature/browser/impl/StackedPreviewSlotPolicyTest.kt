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

import com.common.oops.core.model.browser.PreviewContinuityRecord
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewDisplay
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlotRole
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots
import com.common.oops.feature.browser.impl.components.chrome.buildStackedPreviewSlots
import org.junit.Test
import kotlin.test.assertEquals

class StackedPreviewSlotPolicyTest {

    private fun tab(
        id: String,
        isPrivate: Boolean = false,
        lastAccessed: Long = 100L,
        thumbnailPath: String? = null,
        isArchived: Boolean = false,
    ) = TabSummary(
        id = id,
        url = "https://$id.test",
        title = id,
        createdAtEpochMs = lastAccessed,
        lastAccessedAtEpochMs = lastAccessed,
        isPrivate = isPrivate,
        thumbnailPath = thumbnailPath,
        isArchived = isArchived,
    )

    private fun build(
        tabs: List<TabSummary>,
        selectedTabId: String? = null,
        continuity: Map<String, PreviewContinuityRecord> = emptyMap(),
        isPrivateMode: Boolean = false,
    ) = buildStackedPreviewSlots(
        tabs = tabs,
        selectedTabId = selectedTabId,
        previewContinuity = { continuity[it] },
        isPrivateMode = isPrivateMode,
    )

    @Test
    fun `zero tabs still produces both Fixed roles as empty no preview slots`() {
        val slots = build(emptyList())
        assertEquals(StackedPreviewSlotRole.Front, slots.front.role)
        assertEquals(StackedPreviewSlotRole.Back, slots.back.role)
        assertEquals(null, slots.front.tabId)
        assertEquals(null, slots.back.tabId)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, slots.front.display)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, slots.back.display)
    }

    @Test
    fun `one tab loading shows front placeholder and back empty`() {
        val slots = build(listOf(tab("t1")), selectedTabId = "t1")
        assertEquals(StackedPreviewSlotRole.Front, slots.front.role)
        assertEquals("t1", slots.front.tabId)
        assertEquals(StackedPreviewDisplay.LoadingPlaceholder("t1"), slots.front.display)
        assertEquals(StackedPreviewSlotRole.Back, slots.back.role)
        assertEquals(null, slots.back.tabId)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, slots.back.display)
    }

    @Test
    fun `one tab with persisted thumbnail or continuity shows real preview and keeps empty back`() {
        val withPath = build(listOf(tab("t1", thumbnailPath = "/tmp/t1.jpg")), "t1")
        assertEquals(StackedPreviewDisplay.RealPreview("t1", "/tmp/t1.jpg"), withPath.front.display)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, withPath.back.display)

        val withContinuity = build(
            tabs = listOf(tab("t1")),
            selectedTabId = "t1",
            continuity = mapOf("t1" to PreviewContinuityRecord("t1", hasEverRenderedRealPreview = true, latestPreviewToken = 4L)),
        )
        assertEquals(StackedPreviewDisplay.RealPreview("t1", "4"), withContinuity.front.display)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, withContinuity.back.display)
    }

    @Test
    fun `two and many tabs select front by selection and back as most recent distinct tab`() {
        val tabs = listOf(
            tab("a", lastAccessed = 100L),
            tab("b", lastAccessed = 300L),
            tab("c", lastAccessed = 200L),
        )
        val selectedB = build(tabs, selectedTabId = "b")
        assertEquals("b", selectedB.front.tabId)
        assertEquals("c", selectedB.back.tabId)
        assertEquals(StackedPreviewSlotRole.Back, selectedB.back.role)

        val selectedC = build(tabs, selectedTabId = "c")
        assertEquals("c", selectedC.front.tabId)
        assertEquals("b", selectedC.back.tabId)

        val noSelection = build(tabs, selectedTabId = null)
        assertEquals("b", noSelection.front.tabId)
        assertEquals("c", noSelection.back.tabId)
    }

    @Test
    fun `selection reversal keeps roles deterministic and always two slots`() {
        val tabs = listOf(tab("a", lastAccessed = 100L), tab("b", lastAccessed = 200L))
        val first = build(tabs, selectedTabId = "a")
        val second = build(tabs.reversed(), selectedTabId = "b")
        assertEquals("a", first.front.tabId)
        assertEquals("b", first.back.tabId)
        assertEquals("b", second.front.tabId)
        assertEquals("a", second.back.tabId)
        assertEquals(StackedPreviewSlotRole.Front, first.front.role)
        assertEquals(StackedPreviewSlotRole.Back, first.back.role)
    }

    @Test
    fun `rapid add and close recomputes slots without collapsing`() {
        val one = build(listOf(tab("a")), "a")
        val two = build(listOf(tab("a"), tab("b", lastAccessed = 101L)), "b")
        val closedBackToFirst = build(listOf(tab("a")), "a")
        assertEquals(StackedPreviewDisplay.LoadingPlaceholder("a"), one.front.display)
        assertEquals("b", two.front.tabId)
        assertEquals("a", two.back.tabId)
        assertEquals(one.front, closedBackToFirst.front)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, closedBackToFirst.back.display)
    }

    @Test
    fun `normal and private partitioning never leaks previews across modes`() {
        val tabs = listOf(
            tab("n1", isPrivate = false, lastAccessed = 100L, thumbnailPath = "/tmp/n1.jpg"),
            tab("p1", isPrivate = true, lastAccessed = 200L, thumbnailPath = "/tmp/p1.jpg"),
            tab("p2", isPrivate = true, lastAccessed = 300L, thumbnailPath = "/tmp/p2.jpg"),
        )
        val normal = build(tabs, selectedTabId = "p2", isPrivateMode = false)
        assertEquals("n1", normal.front.tabId)
        assertEquals(null, normal.back.tabId)
        assertEquals(StackedPreviewDisplay.RealPreview("n1", "/tmp/n1.jpg"), normal.front.display)

        val privateMode = build(tabs, selectedTabId = "p2", isPrivateMode = true)
        assertEquals("p2", privateMode.front.tabId)
        assertEquals("p1", privateMode.back.tabId)
        assertEquals(StackedPreviewDisplay.RealPreview("p2", "/tmp/p2.jpg"), privateMode.front.display)
        assertEquals(StackedPreviewDisplay.RealPreview("p1", "/tmp/p1.jpg"), privateMode.back.display)
    }

    @Test
    fun `continuity record from another mode is ignored`() {
        val slots = build(
            tabs = listOf(tab("n1", isPrivate = false)),
            selectedTabId = "n1",
            continuity = mapOf(
                "n1" to PreviewContinuityRecord("n1", hasEverRenderedRealPreview = true, latestPreviewToken = 2L, isPrivate = true),
            ),
            isPrivateMode = false,
        )
        assertEquals(StackedPreviewDisplay.LoadingPlaceholder("n1"), slots.front.display)
    }

    @Test
    fun `archived tabs are ignored`() {
        val slots = build(
            tabs = listOf(tab("a"), tab("archived", lastAccessed = 500L, isArchived = true)),
            selectedTabId = "a",
        )
        assertEquals("a", slots.front.tabId)
        assertEquals(null, slots.back.tabId)
        assertEquals(StackedPreviewDisplay.EmptyNoPreview, slots.back.display)
    }

    @Test
    fun `slot invariants reject mismatched tab ids and roles`() {
        val front = StackedPreviewDisplay.LoadingPlaceholder("a")
        val valid = StackedPreviewSlots(
            front = com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlot(
                role = StackedPreviewSlotRole.Front,
                tabId = "a",
                display = front,
            ),
            back = com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlot(
                role = StackedPreviewSlotRole.Back,
                tabId = null,
                display = StackedPreviewDisplay.EmptyNoPreview,
            ),
        )
        assertEquals("a", valid.front.tabId)
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlot(
                role = StackedPreviewSlotRole.Front,
                tabId = "a",
                display = StackedPreviewDisplay.EmptyNoPreview,
            )
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots(
                front = valid.back,
                back = valid.back,
            )
        }
    }
}
