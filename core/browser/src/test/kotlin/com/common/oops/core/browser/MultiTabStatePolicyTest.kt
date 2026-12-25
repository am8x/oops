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
package com.common.oops.core.browser

import com.common.oops.core.browser.internal.state.MultiTabStateStore
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiTabStatePolicyTest {

    private var currentTime = 1_000_000_000L
    private val store = MultiTabStateStore(clock = { currentTime })

    @Test
    fun `openNewTab appends standalone tabs and inserts child tab immediately after parent`() {
        val t1 = store.openNewTab(url = "https://one.test", tabId = "t1")
        val t2 = store.openNewTab(url = "https://two.test", tabId = "t2")
        val child = store.openNewTab(url = "https://child.test", parentTabId = t1.id, tabId = "child")

        assertEquals(listOf("t1", "child", "t2"), store.tabs.map { it.id })
        assertEquals(child.id, store.selectedTabId)
        assertEquals(t1.id, child.parentTabId)
        assertEquals(t2.id, store.tabs[2].id)
    }

    @Test
    fun `closing child tab selects parentTabId when enabled and relinks grandchildren`() {
        store.openNewTab(url = "https://parent.test", tabId = "parent")
        store.openNewTab(url = "https://other.test", tabId = "other")
        store.openNewTab(url = "https://child.test", parentTabId = "parent", tabId = "child")
        store.openNewTab(url = "https://grandchild.test", parentTabId = "child", tabId = "grandchild")
        store.selectTab("child")

        val closed = store.closeTab("child", selectParentIfExists = true)

        assertNotNull(closed)
        assertEquals("parent", store.selectedTabId)
        assertEquals("parent", store.getTab("grandchild")?.parentTabId)
    }

    @Test
    fun `closing selected tab without parent selects nearest active tab`() {
        store.openNewTab(url = "https://a.test", tabId = "a")
        store.openNewTab(url = "https://b.test", tabId = "b")
        store.openNewTab(url = "https://c.test", tabId = "c")
        store.selectTab("b")

        store.closeTab("b", selectParentIfExists = false)
        assertEquals("c", store.selectedTabId)

        store.closeTab("c", selectParentIfExists = false)
        assertEquals("a", store.selectedTabId)
    }

    @Test
    fun `closing last tab in mode falls back to remaining open tab and prefers same-mode neighbor`() {
        store.openNewTab(url = "https://old.test", tabId = "old", isPrivate = false)
        currentTime += 100_000_000L
        store.openNewTab(url = "https://private.test", tabId = "priv", isPrivate = true)

        // Closing the only private tab falls back to the remaining normal tab in the unified space.
        store.closeTab("priv")
        assertEquals("old", store.selectedTabId)
        assertEquals(listOf("old"), store.tabs.map { it.id })

        // Closing a fresh normal tab falls back to older remaining normal tab regardless of age.
        store.openNewTab(url = "https://fresh.test", tabId = "fresh", isPrivate = false)
        store.closeTab("fresh")
        assertEquals("old", store.selectedTabId)
    }

    @Test
    fun `batch close falls back to remaining open tab and private tabs are non-undoable`() {
        store.openNewTab(url = "https://normal.test", tabId = "normal")
        currentTime += 100_000_000L
        store.openNewTab(url = "https://private.test", tabId = "private", isPrivate = true)

        store.closeTabs(setOf("private"))

        assertEquals("normal", store.selectedTabId)
        assertEquals(listOf("normal"), store.tabs.map { it.id })
        assertTrue(store.undoCloseTabs().isEmpty())
        assertEquals("normal", store.selectedTabId)
    }

    @Test
    fun `single and batch undo restore tabs at original indices and restore selection`() {
        store.openNewTab(url = "https://a.test", tabId = "a")
        store.openNewTab(url = "https://b.test", tabId = "b")
        store.openNewTab(url = "https://c.test", tabId = "c")
        store.selectTab("b")

        store.closeTab("b")
        assertEquals(listOf("a", "c"), store.tabs.map { it.id })
        assertTrue(store.undoCloseTabs().isNotEmpty())
        assertEquals(listOf("a", "b", "c"), store.tabs.map { it.id })
        assertEquals("b", store.selectedTabId)

        store.closeTabs(setOf("a", "c"))
        assertEquals(listOf("b"), store.tabs.map { it.id })
        assertTrue(store.undoCloseTabs().isNotEmpty())
        assertEquals(listOf("a", "b", "c"), store.tabs.map { it.id })
        assertEquals("b", store.selectedTabId)
    }

    @Test
    fun `trimMemory policy retains selected tab and top 3 MRU live tabs while suspending older live tabs`() {
        for (i in 1..6) {
            currentTime += 1_000L
            store.openNewTab(url = "https://site$i.test", tabId = "t$i")
            store.updateTab("t$i") {
                it.copy(
                    isEngineSessionLive = true,
                    serializedSessionState = "state-$i",
                )
            }
        }
        // Make t1 the selected tab even though it was accessed earliest before selection
        currentTime += 1_000L
        store.selectTab("t1")

        // Live non-selected tabs ordered MRU desc: t6, t5, t4, t3, t2 -> keep t6, t5, t4; suspend t3, t2
        val toSuspend = store.selectTabIdsToSuspend(minActiveTabs = MultiTabStateStore.MIN_ACTIVE_TABS)

        assertEquals(setOf("t3", "t2"), toSuspend.toSet())
        assertEquals("state-2", store.getTab("t2")?.serializedSessionState)
        assertEquals("state-3", store.getTab("t3")?.serializedSessionState)
    }

    @Test
    fun `isDesktopMode defaults false on new tabs and stays isolated per tab across switches`() {
        val t1 = store.openNewTab(url = "https://one.test", tabId = "t1")
        assertFalse(t1.sessionState.isDesktopMode)
        assertFalse(store.toActiveSessionState().isDesktopMode)

        store.updateTab("t1") { record ->
            record.copy(sessionState = record.sessionState.copy(isDesktopMode = true))
        }
        assertTrue(store.toActiveSessionState().isDesktopMode)

        val t2 = store.openNewTab(url = "https://two.test", tabId = "t2")
        assertFalse(t2.sessionState.isDesktopMode)
        assertFalse(store.toActiveSessionState().isDesktopMode)

        store.selectTab("t1")
        assertTrue(store.toActiveSessionState().isDesktopMode)

        store.selectTab("t2")
        assertFalse(store.toActiveSessionState().isDesktopMode)
    }
}
