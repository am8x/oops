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
package com.common.oops.feature.downloads.impl

import app.cash.turbine.test
import com.common.oops.core.data.test.repository.FakeDownloadRepository
import com.common.oops.core.data.test.repository.TestClipboardRepository
import com.common.oops.core.data.test.repository.TestUserDataRepository
import com.common.oops.core.domain.downloads.DownloadCategory
import com.common.oops.core.domain.downloads.DownloadDateBucket
import com.common.oops.core.domain.downloads.GetOrganizedDownloadsUseCase
import com.common.oops.core.model.browser.DownloadRecord
import com.common.oops.core.model.browser.DownloadStatus
import com.common.oops.core.testing.util.TestDispatcherRule
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class DownloadsViewModelTest {

    @get:Rule
    val dispatcherRule = TestDispatcherRule()

    @Test
    fun `swipeDelete hides download immediately and undo restores it`() = runTest {
        val repo = FakeDownloadRepository()
        val first = DownloadRecord(
            id = "1",
            fileName = "guide.pdf",
            url = "https://example.org/guide.pdf",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 200L,
        )
        val second = DownloadRecord(
            id = "2",
            fileName = "clip.mp4",
            url = "https://cdn.sample.net/clip.mp4",
            status = DownloadStatus.DOWNLOADING,
            createdAtEpochMs = 100L,
        )
        repo.emitDownloads(listOf(first, second))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val initial = awaitItem() as DownloadsUiState.Content
            assertThat(initial.downloads).containsExactly(first, second).inOrder()

            viewModel.onSwipeDelete(first)
            val afterDelete = awaitItem() as DownloadsUiState.Content
            assertThat(afterDelete.downloads).containsExactly(second)

            viewModel.onUndoDelete(setOf("1"))
            val restored = awaitItem() as DownloadsUiState.Content
            assertThat(restored.downloads).containsExactly(first, second).inOrder()
        }
    }

    @Test
    fun `commitDelete permanently removes pending downloads`() = runTest {
        val repo = FakeDownloadRepository()
        val item = DownloadRecord(
            id = "1",
            fileName = "guide.pdf",
            url = "https://example.org/guide.pdf",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 200L,
        )
        repo.emitDownloads(listOf(item))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val initial = awaitItem() as DownloadsUiState.Content
            assertThat(initial.downloads).containsExactly(item)

            viewModel.onSwipeDelete(item)
            val afterDelete = awaitItem() as DownloadsUiState.Content
            assertThat(afterDelete.downloads).isEmpty()

            viewModel.onCommitDelete(setOf("1"))
            expectNoEvents()
        }
        assertThat(repo.getDownload("1")).isNull()
    }

    @Test
    fun `filterDownloadsByQuery matches filename or host case-insensitively`() {
        val useCase = GetOrganizedDownloadsUseCase()
        val pdf = DownloadRecord(
            id = "1",
            fileName = "Release-Notes.pdf",
            url = "https://example.org/Release-Notes.pdf",
            createdAtEpochMs = 200L,
        )
        val apk = DownloadRecord(
            id = "2",
            fileName = "app-debug.apk",
            url = "https://builds.mozilla.org/app-debug.apk",
            createdAtEpochMs = 100L,
        )
        val downloads = listOf(pdf, apk)

        assertThat(useCase(downloads, DownloadCategory.ALL, "  ", emptySet()).sections.flatMap { it.records })
            .containsExactly(pdf, apk).inOrder()
        assertThat(useCase(downloads, DownloadCategory.ALL, "notes", emptySet()).sections.flatMap { it.records })
            .containsExactly(pdf)
        assertThat(useCase(downloads, DownloadCategory.ALL, "MOZILLA", emptySet()).sections.flatMap { it.records })
            .containsExactly(apk)
        assertThat(useCase(downloads, DownloadCategory.ALL, "nonexistent", emptySet()).sections)
            .isEmpty()
    }

    @Test
    fun `downloads are sorted newest first by default`() = runTest {
        val repo = FakeDownloadRepository()
        val smallNewest = DownloadRecord(
            id = "1",
            fileName = "zebra.txt",
            url = "https://example.org/zebra.txt",
            totalBytes = 100L,
            createdAtEpochMs = 300L,
        )
        val largeOldest = DownloadRecord(
            id = "2",
            fileName = "alpha.zip",
            url = "https://example.org/alpha.zip",
            totalBytes = 5_000L,
            createdAtEpochMs = 100L,
        )
        val mediumMiddle = DownloadRecord(
            id = "3",
            fileName = "Middle.pdf",
            url = "https://example.org/Middle.pdf",
            bytesDownloaded = 1_000L,
            totalBytes = null,
            createdAtEpochMs = 200L,
        )
        repo.emitDownloads(listOf(largeOldest, smallNewest, mediumMiddle))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val newest = awaitItem() as DownloadsUiState.Content
            assertThat(newest.downloads).containsExactly(smallNewest, mediumMiddle, largeOldest).inOrder()
        }
    }

    @Test
    fun `onResumeAllPaused resumes only paused items`() = runTest {
        val repo = FakeDownloadRepository()
        val paused = DownloadRecord(
            id = "1",
            fileName = "one.bin",
            url = "https://example.org/one.bin",
            status = DownloadStatus.PAUSED,
            createdAtEpochMs = 300L,
        )
        val completed = DownloadRecord(
            id = "2",
            fileName = "two.bin",
            url = "https://example.org/two.bin",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 200L,
        )
        repo.emitDownloads(listOf(paused, completed))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            awaitItem()
            viewModel.onResumeAllPaused()
            val updated = awaitItem() as DownloadsUiState.Content
            assertThat(updated.downloads.first { it.id == "1" }.status).isEqualTo(DownloadStatus.QUEUED)
            assertThat(updated.downloads.first { it.id == "2" }.status).isEqualTo(DownloadStatus.COMPLETED)
        }
    }

    @Test
    fun `onPauseAllActive pauses only downloading and queued items`() = runTest {
        val repo = FakeDownloadRepository()
        val downloading = DownloadRecord(
            id = "1",
            fileName = "one.bin",
            url = "https://example.org/one.bin",
            status = DownloadStatus.DOWNLOADING,
            createdAtEpochMs = 300L,
        )
        val queued = DownloadRecord(
            id = "2",
            fileName = "two.bin",
            url = "https://example.org/two.bin",
            status = DownloadStatus.QUEUED,
            createdAtEpochMs = 200L,
        )
        val completed = DownloadRecord(
            id = "3",
            fileName = "three.bin",
            url = "https://example.org/three.bin",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 100L,
        )
        repo.emitDownloads(listOf(downloading, queued, completed))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            awaitItem()
            viewModel.onPauseAllActive()
            val updated = awaitItem() as DownloadsUiState.Content
            assertThat(updated.downloads.map { it.status }).containsExactly(
                DownloadStatus.PAUSED,
                DownloadStatus.PAUSED,
                DownloadStatus.COMPLETED,
            ).inOrder()
        }
    }

    @Test
    fun `selection mode starts on long press, toggles items, supports select all, and exits when empty`() = runTest {
        val repo = FakeDownloadRepository()
        val first = DownloadRecord(id = "1", fileName = "a.pdf", url = "https://example.org/a.pdf", createdAtEpochMs = 300L)
        val second = DownloadRecord(id = "2", fileName = "b.png", url = "https://example.org/b.png", createdAtEpochMs = 200L)
        val third = DownloadRecord(id = "3", fileName = "c.mp3", url = "https://example.org/c.mp3", createdAtEpochMs = 100L)
        repo.emitDownloads(listOf(first, second, third))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val initial = awaitItem() as DownloadsUiState.Content
            assertThat(initial.isSelectionMode).isFalse()

            viewModel.onStartSelection("1")
            val started = awaitItem() as DownloadsUiState.Content
            assertThat(started.isSelectionMode).isTrue()
            assertThat(started.selectedIds).containsExactly("1")

            viewModel.onToggleSelection("2")
            val added = awaitItem() as DownloadsUiState.Content
            assertThat(added.selectedIds).containsExactly("1", "2")

            viewModel.onToggleSelection("1")
            val removed = awaitItem() as DownloadsUiState.Content
            assertThat(removed.selectedIds).containsExactly("2")

            viewModel.onToggleSelection("2")
            val exited = awaitItem() as DownloadsUiState.Content
            assertThat(exited.isSelectionMode).isFalse()
            assertThat(exited.selectedIds).isEmpty()

            viewModel.onSelectAll()
            val allSelected = awaitItem() as DownloadsUiState.Content
            assertThat(allSelected.selectedIds).containsExactly("1", "2", "3")

            viewModel.onClearSelection()
            val cleared = awaitItem() as DownloadsUiState.Content
            assertThat(cleared.isSelectionMode).isFalse()
        }
    }

    @Test
    fun `filter category filters downloads while preserving totalDownloadsCount`() = runTest {
        val repo = FakeDownloadRepository()
        val doc = DownloadRecord(id = "1", fileName = "spec.pdf", url = "https://a.test/spec.pdf", mimeType = "application/pdf", createdAtEpochMs = 400L)
        val img = DownloadRecord(id = "2", fileName = "pic.png", url = "https://a.test/pic.png", mimeType = "image/png", createdAtEpochMs = 300L)
        val audio = DownloadRecord(id = "3", fileName = "song.mp3", url = "https://a.test/song.mp3", mimeType = "audio/mpeg", createdAtEpochMs = 200L)
        val archive = DownloadRecord(id = "4", fileName = "pack.zip", url = "https://a.test/pack.zip", mimeType = "application/zip", createdAtEpochMs = 100L)
        repo.emitDownloads(listOf(doc, img, audio, archive))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val all = awaitItem() as DownloadsUiState.Content
            assertThat(all.downloads).hasSize(4)
            assertThat(all.totalDownloadsCount).isEqualTo(4)
            assertThat(all.availableFilters).containsExactly(
                DownloadFilterCategory.ALL,
                DownloadFilterCategory.DOCUMENTS,
                DownloadFilterCategory.IMAGES,
                DownloadFilterCategory.AUDIO,
                DownloadFilterCategory.OTHER,
            ).inOrder()

            viewModel.onFilterSelected(DownloadFilterCategory.IMAGES)
            val images = awaitItem() as DownloadsUiState.Content
            assertThat(images.downloads).containsExactly(img)
            assertThat(images.totalDownloadsCount).isEqualTo(4)

            viewModel.onFilterSelected(DownloadFilterCategory.OTHER)
            val others = awaitItem() as DownloadsUiState.Content
            assertThat(others.downloads).containsExactly(archive)
            assertThat(others.totalDownloadsCount).isEqualTo(4)
        }
    }

    @Test
    fun `groupDownloadsByCompletionDate groups by completion timestamp into Today, Yesterday, and Date`() {
        val baseCalendar = {
            Calendar.getInstance(Locale.US).apply {
                set(2026, Calendar.DECEMBER, 13, 14, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
        val todayCompletion = baseCalendar().apply { set(Calendar.HOUR_OF_DAY, 10) }.timeInMillis
        val yesterdayCompletion = baseCalendar().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        val dec10Completion = baseCalendar().apply { add(Calendar.DAY_OF_YEAR, -3) }.timeInMillis

        val finishedTodayStartedEarlier = DownloadRecord(
            id = "1",
            fileName = "today.pdf",
            url = "https://example.org/today.pdf",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = dec10Completion,
            updatedAtEpochMs = todayCompletion,
        )
        val finishedYesterday = DownloadRecord(
            id = "2",
            fileName = "yesterday.mp3",
            url = "https://example.org/yesterday.mp3",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = yesterdayCompletion,
            updatedAtEpochMs = yesterdayCompletion,
        )
        val finishedOlder = DownloadRecord(
            id = "3",
            fileName = "older.pptx",
            url = "https://example.org/older.pptx",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = dec10Completion,
            updatedAtEpochMs = dec10Completion,
        )

        val sections = GetOrganizedDownloadsUseCase()(
            records = listOf(finishedOlder, finishedYesterday, finishedTodayStartedEarlier),
            selectedFilter = DownloadCategory.ALL,
            searchQuery = "",
            pendingDeletionIds = emptySet(),
            nowMs = baseCalendar().timeInMillis,
            calendarProvider = baseCalendar,
        ).sections

        assertThat(sections).hasSize(3)
        assertThat(sections[0].bucket).isEqualTo(DownloadDateBucket.Today)
        assertThat(sections[0].records).containsExactly(finishedTodayStartedEarlier)
        assertThat(sections[1].bucket).isEqualTo(DownloadDateBucket.Yesterday)
        assertThat(sections[1].records).containsExactly(finishedYesterday)
        assertThat(sections[2].bucket).isInstanceOf(DownloadDateBucket.Date::class.java)
        assertThat(
            com.common.oops.core.ui.formatDownloadDateLabel(
                (sections[2].bucket as DownloadDateBucket.Date).dayStartEpochMs,
                locale = Locale.US,
            ),
        ).isEqualTo("Dec 10")
        assertThat(sections[2].records).containsExactly(finishedOlder)
    }

    @Test
    fun `renameDownload and deleteDownloads update repository state`() = runTest {
        val repo = FakeDownloadRepository()
        val first = DownloadRecord(
            id = "1",
            fileName = "old.pdf",
            url = "https://example.org/old.pdf",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 200L,
            updatedAtEpochMs = 200L,
        )
        val second = DownloadRecord(
            id = "2",
            fileName = "two.png",
            url = "https://example.org/two.png",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )
        repo.emitDownloads(listOf(first, second))

        val clipboard = TestClipboardRepository()
        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = clipboard,
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.onRenameDownload("1", "new.pdf")
        assertThat(repo.getDownload("1")?.fileName).isEqualTo("new.pdf")

        viewModel.onCopyLinks(listOf(first.url, second.url))
        assertThat(clipboard.lastCopiedText).isEqualTo("${first.url}\n${second.url}")

        viewModel.onDeleteDownloads(setOf("1", "2"), deleteFile = false)
        assertThat(repo.getDownload("1")).isNull()
        assertThat(repo.getDownload("2")).isNull()
    }

    @Test
    fun `progress ticks update progressMap without re-emitting uiState`() = runTest {
        val repo = FakeDownloadRepository()
        val active = DownloadRecord(
            id = "1",
            fileName = "archive.zip",
            url = "https://example.org/archive.zip",
            status = DownloadStatus.DOWNLOADING,
            bytesDownloaded = 0L,
            totalBytes = 1_000L,
            createdAtEpochMs = 200L,
        )
        repo.emitDownloads(listOf(active))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val initial = awaitItem() as DownloadsUiState.Content
            assertThat(initial.downloads).containsExactly(active)

            repo.updateProgress("1", bytesDownloaded = 250L, totalBytes = 1_000L)
            repo.updateProgress("1", bytesDownloaded = 750L, totalBytes = 1_000L)
            expectNoEvents()
        }

        val progress = viewModel.progressMap.value["1"]
        assertThat(progress?.bytesDownloaded).isEqualTo(750L)
        assertThat(progress?.fraction).isWithin(0.001f).of(0.75f)
    }

    @Test
    fun `selection toggle reuses organized content without rebuilding sections`() = runTest {
        val repo = FakeDownloadRepository()
        val first = DownloadRecord(
            id = "1",
            fileName = "guide.pdf",
            url = "https://example.org/guide.pdf",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 200L,
        )
        val second = DownloadRecord(
            id = "2",
            fileName = "clip.mp4",
            url = "https://cdn.sample.net/clip.mp4",
            status = DownloadStatus.COMPLETED,
            createdAtEpochMs = 100L,
        )
        repo.emitDownloads(listOf(first, second))

        val viewModel = DownloadsViewModel(
            downloadRepository = repo,
            clipboardRepository = TestClipboardRepository(),
            userDataRepository = TestUserDataRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        viewModel.uiState.test {
            val initial = awaitItem() as DownloadsUiState.Content
            viewModel.onToggleSelection("1")
            val selected = awaitItem() as DownloadsUiState.Content
            assertThat(selected.sections).isSameInstanceAs(initial.sections)
            assertThat(selected.downloads).isSameInstanceAs(initial.downloads)
            assertThat(selected.selectedIds).containsExactly("1")

            viewModel.onClearSelection()
            val cleared = awaitItem() as DownloadsUiState.Content
            assertThat(cleared.sections).isSameInstanceAs(initial.sections)
            assertThat(cleared.selectedIds).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }
}
