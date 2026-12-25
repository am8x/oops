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
package com.common.oops.feature.archive.impl

import app.cash.turbine.test
import com.common.oops.core.data.test.repository.TestUserDataRepository
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.AutoArchiveDuration
import com.common.oops.core.testing.domain.FakeTabControlPort
import com.common.oops.core.testing.util.TestDispatcherRule
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ArchiveViewModelTest {

    @get:Rule
    val dispatcherRule = TestDispatcherRule()

    private lateinit var controller: FakeTabControlPort
    private lateinit var userDataRepository: TestUserDataRepository

    @Before
    fun setup() {
        controller = FakeTabControlPort()
        userDataRepository = TestUserDataRepository()
    }

    private fun fixedCalendar(): Calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        set(2026, Calendar.DECEMBER, 13, 15, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }

    private fun TestScope.createViewModel(): ArchiveViewModel = ArchiveViewModel(
        browserController = controller,
        userDataRepository = userDataRepository,
        getPartitionedTabs = GetPartitionedTabsUseCase(),
        defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        calendarProvider = ::fixedCalendar,
    )

    @Test
    fun `partitions archived tabs excludes active sorts newest first and groups by time`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "active",
                    url = "https://active.test",
                    title = "Active",
                    createdAtEpochMs = now - 1_000L,
                    lastAccessedAtEpochMs = now - 1_000L,
                ),
                TabSummary(
                    id = "month-old",
                    url = "https://month.test",
                    title = "Month Old",
                    createdAtEpochMs = now - 10L * dayMs,
                    lastAccessedAtEpochMs = now - 10L * dayMs,
                ),
                TabSummary(
                    id = "yesterday",
                    url = "https://yesterday.test",
                    title = "Yesterday",
                    createdAtEpochMs = now - 30L * 3_600_000L,
                    lastAccessedAtEpochMs = now - 30L * 3_600_000L,
                ),
                TabSummary(
                    id = "week-old",
                    url = "https://week.test",
                    title = "Week Old",
                    createdAtEpochMs = now - 4L * dayMs,
                    lastAccessedAtEpochMs = now - 4L * dayMs,
                ),
            ),
            selectedTabId = "active",
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val state = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(state.hasAnyArchivedTabs).isTrue()
        assertThat(state.sections.map { it.group }).containsExactly(
            ArchiveTimeGroup.YESTERDAY,
            ArchiveTimeGroup.THIS_WEEK,
            ArchiveTimeGroup.THIS_MONTH,
        ).inOrder()
        assertThat(state.sections.flatMap { section -> section.tabs.map { it.id } })
            .containsExactly("yesterday", "week-old", "month-old")
            .inOrder()
    }

    @Test
    fun `search filters archived tabs by title or url and clear restores all`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "kotlin",
                    url = "https://kotlinlang.org/docs",
                    title = "Kotlin Docs",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
                TabSummary(
                    id = "compose",
                    url = "https://developer.android.com/compose",
                    title = "Jetpack UI",
                    createdAtEpochMs = now - 3L * dayMs,
                    lastAccessedAtEpochMs = now - 3L * dayMs,
                ),
            ),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onSearchQueryChanged("compose")
        advanceUntilIdle()
        val byUrl = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(byUrl.hasAnyArchivedTabs).isTrue()
        assertThat(byUrl.sections.flatMap { it.tabs }.map { it.id }).containsExactly("compose")

        viewModel.onSearchQueryChanged("kotlin docs")
        advanceUntilIdle()
        val byTitle = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(byTitle.sections.flatMap { it.tabs }.map { it.id }).containsExactly("kotlin")

        viewModel.onClearSearch()
        val cleared = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(cleared.query).isEmpty()
        assertThat(cleared.sections.flatMap { it.tabs }.map { it.id }).containsExactly("kotlin", "compose")
    }

    @Test
    fun `restoring archived tab selects tab and emits OpenRestoredTab`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "active",
                    url = "https://active.test",
                    createdAtEpochMs = now - 1_000L,
                    lastAccessedAtEpochMs = now - 1_000L,
                ),
                TabSummary(
                    id = "archived-1",
                    url = "https://archived1.test",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
            ),
            selectedTabId = "active",
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.events.test {
            viewModel.onRestoreArchivedTab("archived-1")
            assertThat(awaitItem()).isEqualTo(ArchiveEvent.OpenRestoredTab)
        }

        assertThat(controller.mutableTabsState.value.selectedTabId).isEqualTo("archived-1")
        val updatedState = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(updatedState.sections).isEmpty()
        assertThat(updatedState.hasAnyArchivedTabs).isFalse()
    }

    @Test
    fun `delete single emits ShowDeletedUndo and undo restores tab`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        val archived = TabSummary(
            id = "archived-1",
            url = "https://archived1.test/article",
            title = "Archived Article",
            createdAtEpochMs = now - 2L * dayMs,
            lastAccessedAtEpochMs = now - 2L * dayMs,
        )
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(archived),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.events.test {
            viewModel.onDeleteArchivedTab(archived)
            assertThat(awaitItem()).isEqualTo(ArchiveEvent.ShowDeletedUndo("archived1.test"))
        }

        assertThat((viewModel.uiState.value as ArchiveUiState.Ready).hasAnyArchivedTabs).isFalse()

        viewModel.onUndoDelete()
        val restoredState = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(restoredState.hasAnyArchivedTabs).isTrue()
        assertThat(restoredState.sections.flatMap { it.tabs }.map { it.id }).containsExactly("archived-1")
    }

    @Test
    fun `clear archive removes all archived tabs even when filtered without removing active tabs`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "active",
                    url = "https://active.test",
                    createdAtEpochMs = now - 1_000L,
                    lastAccessedAtEpochMs = now - 1_000L,
                ),
                TabSummary(
                    id = "archived-1",
                    url = "https://archived1.test",
                    title = "Alpha",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
                TabSummary(
                    id = "archived-2",
                    url = "https://archived2.test",
                    title = "Beta",
                    createdAtEpochMs = now - 3L * dayMs,
                    lastAccessedAtEpochMs = now - 3L * dayMs,
                ),
            ),
            selectedTabId = "active",
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onSearchQueryChanged("Alpha")
        viewModel.events.test {
            viewModel.onClearArchive()
            assertThat(awaitItem()).isEqualTo(ArchiveEvent.ShowCleared)
        }

        val state = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(state.hasAnyArchivedTabs).isFalse()
        assertThat(state.sections).isEmpty()
        assertThat(controller.mutableTabsState.value.tabs.map { it.id }).containsExactly("active")
    }

    @Test
    fun `AutoArchiveDuration NEVER hides archived tabs`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "old",
                    url = "https://old.test",
                    createdAtEpochMs = now - 5L * dayMs,
                    lastAccessedAtEpochMs = now - 5L * dayMs,
                ),
            ),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.NEVER)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val state = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(state.hasAnyArchivedTabs).isFalse()
        assertThat(state.sections).isEmpty()
    }

    @Test
    fun `search active toggle clears query when deactivated`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "archived-1",
                    url = "https://kotlinlang.org",
                    title = "Kotlin",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
            ),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onSearchActiveChange(true)
        viewModel.onSearchQueryChanged("compose")
        advanceUntilIdle()
        val searching = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(searching.isSearchActive).isTrue()
        assertThat(searching.query).isEqualTo("compose")
        assertThat(searching.sections).isEmpty()

        viewModel.onSearchActiveChange(false)
        val closed = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(closed.isSearchActive).isFalse()
        assertThat(closed.query).isEmpty()
        assertThat(closed.sections.flatMap { it.tabs }.map { it.id }).containsExactly("archived-1")
    }

    @Test
    fun `selection lifecycle and batch delete with undo`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "archived-1",
                    url = "https://one.test",
                    title = "One",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
                TabSummary(
                    id = "archived-2",
                    url = "https://two.test",
                    title = "Two",
                    createdAtEpochMs = now - 3L * dayMs,
                    lastAccessedAtEpochMs = now - 3L * dayMs,
                ),
            ),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onStartSelection("archived-1")
        assertThat((viewModel.uiState.value as ArchiveUiState.Ready).selectedIds)
            .containsExactly("archived-1")

        viewModel.onToggleSelection("archived-2")
        assertThat((viewModel.uiState.value as ArchiveUiState.Ready).selectedIds)
            .containsExactly("archived-1", "archived-2")

        viewModel.onToggleSelection("archived-1")
        assertThat((viewModel.uiState.value as ArchiveUiState.Ready).selectedIds)
            .containsExactly("archived-2")

        viewModel.onClearSelection()
        assertThat((viewModel.uiState.value as ArchiveUiState.Ready).selectedIds).isEmpty()

        viewModel.onSelectAll()
        val allSelected = (viewModel.uiState.value as ArchiveUiState.Ready).selectedIds
        assertThat(allSelected).containsExactly("archived-1", "archived-2")

        viewModel.events.test {
            viewModel.onDeleteSelectedTabs(allSelected)
            assertThat(awaitItem()).isEqualTo(ArchiveEvent.ShowDeletedUndo(itemLabel = "", count = 2))
        }

        val afterDelete = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(afterDelete.hasAnyArchivedTabs).isFalse()
        assertThat(afterDelete.selectedIds).isEmpty()

        viewModel.onUndoDelete()
        val afterUndo = viewModel.uiState.value as ArchiveUiState.Ready
        assertThat(afterUndo.hasAnyArchivedTabs).isTrue()
        assertThat(afterUndo.sections.flatMap { it.tabs }.map { it.id })
            .containsExactly("archived-1", "archived-2")
    }

    @Test
    fun `selection toggle preserves grouped content instance without recomputing archive`() = runTest {
        val now = fixedCalendar().timeInMillis
        val dayMs = 86_400_000L
        userDataRepository.setAutoArchiveDuration(AutoArchiveDuration.HOURS_24)
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "archived-1",
                    url = "https://one.test",
                    title = "One",
                    createdAtEpochMs = now - 2L * dayMs,
                    lastAccessedAtEpochMs = now - 2L * dayMs,
                ),
                TabSummary(
                    id = "archived-2",
                    url = "https://two.test",
                    title = "Two",
                    createdAtEpochMs = now - 3L * dayMs,
                    lastAccessedAtEpochMs = now - 3L * dayMs,
                ),
            ),
            selectedTabId = null,
        )

        val viewModel = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        viewModel.onToggleSelection("archived-1")
        val firstSelection = viewModel.uiState.value as ArchiveUiState.Ready
        viewModel.onToggleSelection("archived-2")
        val secondSelection = viewModel.uiState.value as ArchiveUiState.Ready

        assertThat(secondSelection.sections).isSameInstanceAs(firstSelection.sections)
        assertThat(firstSelection.selectedIds).containsExactly("archived-1")
        assertThat(secondSelection.selectedIds).containsExactly("archived-1", "archived-2")
        assertThat(secondSelection.sections.flatMap { it.tabs }.map { it.id })
            .containsExactly("archived-2", "archived-1")
    }
}
