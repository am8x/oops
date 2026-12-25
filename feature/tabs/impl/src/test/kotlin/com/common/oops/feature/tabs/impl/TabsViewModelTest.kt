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
package com.common.oops.feature.tabs.impl

import app.cash.turbine.test
import com.common.oops.core.data.test.repository.TestUserDataRepository
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.TabLifecyclePolicy
import com.common.oops.core.domain.port.TabControlPort
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.AutoArchiveDuration
import com.common.oops.core.testing.domain.FakeTabControlPort
import com.common.oops.core.testing.util.TestDispatcherRule
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TabsViewModelTest {

    @get:Rule
    val dispatcherRule = TestDispatcherRule()

    private lateinit var controller: FakeTabControlPort
    private lateinit var userDataRepository: TestUserDataRepository
    private lateinit var viewModel: TabsViewModel

    @Before
    fun setup() {
        controller = FakeTabControlPort()
        userDataRepository = TestUserDataRepository()
        viewModel = TabsViewModel(
            controller = controller,
            getPartitionedTabs = GetPartitionedTabsUseCase(),
            userDataRepository = userDataRepository,
        )
    }

    @Test
    fun `uiState shows normal and private tabs in one unified space with active tab rightmost and purges 30 day expired tabs`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "n1",
                    url = "https://one.test",
                    createdAtEpochMs = now - 60_000L,
                    lastAccessedAtEpochMs = now - 60_000L,
                ),
                TabSummary(
                    id = "p1",
                    url = "https://private.test",
                    createdAtEpochMs = now - 30_000L,
                    lastAccessedAtEpochMs = now - 30_000L,
                    isPrivate = true,
                ),
                TabSummary(
                    id = "n2",
                    url = "https://two.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "archived",
                    url = "https://archived.test",
                    createdAtEpochMs = now - TabLifecyclePolicy.ARCHIVE_INACTIVITY_MS - 10_000L,
                    lastAccessedAtEpochMs = now - TabLifecyclePolicy.ARCHIVE_INACTIVITY_MS - 10_000L,
                ),
                TabSummary(
                    id = "expired",
                    url = "https://expired.test",
                    createdAtEpochMs = now - TabLifecyclePolicy.ARCHIVED_EXPIRATION_MS - 10_000L,
                    lastAccessedAtEpochMs = now - TabLifecyclePolicy.ARCHIVED_EXPIRATION_MS - 10_000L,
                ),
            ),
            selectedTabId = "n1",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        assertEquals(listOf(setOf("expired")), controller.purgedBatches)
        val ready = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertEquals(listOf("p1", "n2", "n1"), ready.tabs.map { it.id })
        assertEquals("n1", ready.selectedTabId)
        assertEquals(false, ready.isPrivateSession)

        // Updating an unrelated display setting or re-collecting uiState must not re-purge the same batch
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.DAYS_7)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(setOf("expired")), controller.purgedBatches)
    }

    @Test
    fun `switching selectedTabId moves newly active tab to rightmost slot`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "t1", url = "https://one.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "t2", url = "https://two.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "t3", url = "https://three.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
            ),
            selectedTabId = "t2",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val initialReady = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertEquals(listOf("t1", "t3", "t2"), initialReady.tabs.map { it.id })

        controller.mutableTabsState.value = controller.mutableTabsState.value.copy(selectedTabId = "t1")
        val updatedReady = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertEquals(listOf("t2", "t3", "t1"), updatedReady.tabs.map { it.id })
    }

    @Test
    fun `private session still displays all open tabs in one unified space with selected private tab rightmost`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "n1", url = "https://normal.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "p1", url = "https://priv1.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now, isPrivate = true),
                TabSummary(id = "p2", url = "https://priv2.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now, isPrivate = true),
            ),
            selectedTabId = "p1",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val ready = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertEquals(listOf("n1", "p2", "p1"), ready.tabs.map { it.id })
        assertEquals("p1", ready.selectedTabId)
        assertTrue(ready.isPrivateSession)
    }

    @Test
    fun `onTabClick selects visible same-mode tab and dismisses sheet`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "t1", url = "https://one.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "t2", url = "https://two.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
            ),
            selectedTabId = "t1",
        )
        viewModel.events.test {
            viewModel.onTabClick("t2")
            assertEquals(listOf("t2"), controller.selectedTabCalls)
            assertEquals(TabsEvent.DismissSheet, awaitItem())
        }
    }

    @Test
    fun `onTabClick allows switching across normal and private tabs while rejecting unknown ids`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "p1", url = "https://priv.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now, isPrivate = true),
                TabSummary(id = "n1", url = "https://normal.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
            ),
            selectedTabId = "p1",
        )
        viewModel.events.test {
            viewModel.onTabClick("missing")
            expectNoEvents()
            assertTrue(controller.selectedTabCalls.isEmpty())

            viewModel.onTabClick("n1")
            assertEquals(listOf("n1"), controller.selectedTabCalls)
            assertEquals(TabsEvent.DismissSheet, awaitItem())
        }
    }

    @Test
    fun `onCloseTab emits Undo for normal tab, skips Undo for private tab, and falls back to remaining open tabs`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "t1",
                    url = "https://one.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "t2",
                    url = "https://two.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "p1",
                    url = "https://priv.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                    isPrivate = true,
                ),
            ),
            selectedTabId = "t1",
        )

        viewModel.events.test {
            viewModel.onCloseTab("t1")
            assertIs<TabsEvent.ShowUndoSnackbar>(awaitItem())
            assertEquals("t2", controller.tabsState.value.selectedTabId)
            assertEquals(listOf("t2", "p1"), controller.tabsState.value.tabs.filterNot { it.isArchived }.map { it.id })
            expectNoEvents()

            // Switch to private tab, close it: non-undoable, falls back to remaining normal tab t2.
            controller.mutableTabsState.value = controller.tabsState.value.copy(selectedTabId = "p1")
            viewModel.onCloseTab("p1")
            expectNoEvents()
            assertEquals("t2", controller.tabsState.value.selectedTabId)

            // Closing the last remaining tab dismisses the sheet.
            viewModel.onCloseTab("t2")
            assertIs<TabsEvent.ShowUndoSnackbar>(awaitItem())
            assertEquals(TabsEvent.DismissSheet, awaitItem())
            assertNull(controller.tabsState.value.selectedTabId)
        }
    }

    @Test
    fun `onClearAllTabs clears both normal and private tabs and dismisses sheet`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "n1",
                    url = "https://one.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "n2",
                    url = "https://two.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "p1",
                    url = "https://priv.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                    isPrivate = true,
                ),
            ),
            selectedTabId = "p1",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.events.test {
            viewModel.onClearAllTabs()
            assertEquals(TabsEvent.DismissSheet, awaitItem())
        }
        val ready = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertTrue(ready.tabs.isEmpty())
        assertEquals(setOf("n1", "n2", "p1"), controller.archivedBatchHistory.last())
        assertTrue(controller.tabsState.value.tabs.none { !it.isArchived })
    }

    @Test
    fun `autoArchiveDuration preference excludes archived tabs from carousel`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "active",
                    url = "https://active.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "15h",
                    url = "https://fifteen.test",
                    createdAtEpochMs = now - 15L * 3_600_000L,
                    lastAccessedAtEpochMs = now - 15L * 3_600_000L,
                ),
            ),
            selectedTabId = "active",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        assertEquals(
            listOf("15h", "active"),
            assertIs<TabsUiState.Ready>(viewModel.uiState.value).tabs.map { it.id },
        )

        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_12)
        val updated = assertIs<TabsUiState.Ready>(viewModel.uiState.value)
        assertEquals(listOf("active"), updated.tabs.map { it.id })
    }

    @Test
    fun `initial AutoArchiveDuration seeds from cachedUserData and mode-boundary close selects remaining open tab`() = runTest {
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_12)
        val now = System.currentTimeMillis()
        var clearUndoCalls = 0
        val delegatePort = object : TabControlPort by controller {
            override fun archiveTab(tabId: String, selectParentIfExists: Boolean): Boolean {
                val removed = controller.mutableTabsState.value.tabs.firstOrNull { it.id == tabId } ?: return false
                val remaining = controller.mutableTabsState.value.tabs.filterNot { it.id == tabId }
                // Simulate MultiTabStateStore mode-boundary behavior leaving selectedTabId null when mode empties.
                val sameModeSelected = remaining.lastOrNull { !it.isArchived && it.isPrivate == removed.isPrivate }?.id
                controller.mutableTabsState.value = BrowserTabsSnapshot(
                    tabs = remaining,
                    selectedTabId = sameModeSelected,
                )
                return true
            }

            override fun clearUndoSnapshot() {
                clearUndoCalls++
                controller.clearUndoSnapshot()
            }
        }
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "n1", url = "https://normal.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "p1", url = "https://priv.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now, isPrivate = true),
                TabSummary(
                    id = "stale15h",
                    url = "https://stale.test",
                    createdAtEpochMs = now - 15L * 3_600_000L,
                    lastAccessedAtEpochMs = now - 15L * 3_600_000L,
                ),
            ),
            selectedTabId = "p1",
        )

        val seededVm = TabsViewModel(
            controller = delegatePort,
            getPartitionedTabs = GetPartitionedTabsUseCase(),
            userDataRepository = userDataRepository,
        )

        // Initial value (before uiState collection) uses cachedUserData HOURS_12, excludes stale15h,
        // and includes both open normal and private tabs with active tab p1 rightmost.
        val initialReady = assertIs<TabsUiState.Ready>(seededVm.uiState.value)
        assertEquals(listOf("n1", "p1"), initialReady.tabs.map { it.id })
        assertTrue(initialReady.isPrivateSession)

        // When controller leaves selectedTabId null after closing p1, fallback selects remaining open tab n1.
        seededVm.onCloseTab("p1")
        assertEquals(listOf("n1"), controller.selectedTabCalls)

        // Dismissing undo snackbar triggers clearUndoSnapshot(), as does onClearAllTabs().
        seededVm.onUndoDismissed()
        assertEquals(1, clearUndoCalls)
        seededVm.onClearAllTabs()
        assertEquals(2, clearUndoCalls)
    }

    @Test
    fun `cleared single and batch tabs move into archive and undo unarchives single tab`() = runTest {
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.NEVER)
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(id = "n1", url = "https://one.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "n2", url = "https://two.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now),
                TabSummary(id = "p1", url = "https://priv.test", createdAtEpochMs = now, lastAccessedAtEpochMs = now, isPrivate = true),
            ),
            selectedTabId = "n2",
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Unified carousel shows both normal and private tabs with selected tab rightmost.
        assertEquals(
            listOf("n1", "p1", "n2"),
            assertIs<TabsUiState.Ready>(viewModel.uiState.value).tabs.map { it.id },
        )

        // Closing n1 archives it while excluding it from open carousel tabs.
        viewModel.onCloseTab("n1")
        assertEquals(
            listOf("p1", "n2"),
            assertIs<TabsUiState.Ready>(viewModel.uiState.value).tabs.map { it.id },
        )
        assertTrue(controller.tabsState.value.tabs.first { it.id == "n1" }.isArchived)

        // Undo restores n1 back to active tabs (FakeTabControlPort appends restored tabs before moving selected rightmost).
        viewModel.onUndoClose()
        assertEquals(false, controller.tabsState.value.tabs.first { it.id == "n1" }.isArchived)
        assertEquals(
            listOf("p1", "n1", "n2"),
            assertIs<TabsUiState.Ready>(viewModel.uiState.value).tabs.map { it.id },
        )

        // Clearing all tabs archives normal webpage tabs and removes private tabs.
        viewModel.onClearAllTabs()
        val finalTabs = controller.tabsState.value.tabs
        assertEquals(setOf("n1", "n2"), finalTabs.map { it.id }.toSet())
        assertTrue(finalTabs.all { it.isArchived })
    }
}
