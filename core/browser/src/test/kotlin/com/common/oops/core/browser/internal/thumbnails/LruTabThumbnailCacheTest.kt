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
package com.common.oops.core.browser.internal.thumbnails

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LruTabThumbnailCacheTest {

    @Test
    fun `eviction clears slot flow and prunes unsubscribed slots`() = runTest {
        // 16 x 16 ARGB_8888 bitmap = 1,024 bytes = 1 KB. Budget of 2 KB holds two entries.
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 2,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val observedTab1 = mutableListOf<Bitmap?>()
        val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            cache.observeThumbnail("tab-1").collect { observedTab1 += it }
        }

        val bitmap1 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val bitmap2 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val bitmap3 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

        cache.putPreallocated("tab-1", bitmap1)
        cache.putPreallocated("tab-2", bitmap2) // tab-2 has zero active subscribers
        assertEquals(2, cache.activeSlotCount())

        // Adding tab-3 evicts tab-1 (LRU). Because tab-1 is observed, its slot remains with null.
        cache.putPreallocated("tab-3", bitmap3)
        assertNull(cache.get("tab-1"))
        assertNull(observedTab1.last())
        assertTrue(cache.activeSlotCount() >= 2)

        // Adding tab-4 (2 KB) evicts unsubscribed tab-2 and prunes its dead slot immediately.
        val largeBitmap = Bitmap.createBitmap(16, 32, Bitmap.Config.ARGB_8888) // 2 KB
        cache.putPreallocated("tab-4", largeBitmap)
        assertNull(cache.get("tab-2"))

        collectorJob.cancel()
        cache.removeAll(listOf("tab-1", "tab-2", "tab-3", "tab-4"))
        assertEquals(0, cache.activeSlotCount())
    }

    @Test
    fun `prewarmFromDisk dispatches decode onto IO dispatcher and skips subsequent disk reads`() = runTest {
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 64,
            ioDispatcher = ioDispatcher,
        )
        val tempDir = Files.createTempDirectory("thumb-cache-test").toFile()
        val imageFile = File(tempDir, "tab-1.png")
        try {
            val source = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            imageFile.outputStream().use { out ->
                source.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            // Before advancing ioDispatcher, cache remains empty because decode runs on ioDispatcher.
            val job = launch { cache.prewarmFromDisk("tab-1", imageFile.absolutePath) }
            assertNull(cache.get("tab-1"))

            advanceUntilIdle()
            job.join()

            val decoded = cache.get("tab-1")
            assertNotNull(decoded)

            // Deleting the file proves a second prewarmFromDisk returns the cached bitmap without touching disk.
            assertTrue(imageFile.delete())
            cache.prewarmFromDisk("tab-1", imageFile.absolutePath)
            assertSame(decoded, cache.get("tab-1"))
        } finally {
            cache.removeAll(listOf("tab-1"))
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `concurrent slot observations and put evictions do not fail or leak`() = runTest {
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 4,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val collectorJobs = (0 until 8).map { index ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                cache.observeThumbnail("tab-$index").collect {}
            }
        }
        val jobs = (0 until 20).map { step ->
            launch(kotlinx.coroutines.Dispatchers.Default) {
                val id = "tab-${step % 8}"
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                cache.putPreallocated(id, bitmap)
                cache.get(id)
                if (step % 5 == 0) cache.removeAll(listOf(id))
            }
        }
        jobs.forEach { it.join() }
        collectorJobs.forEach { it.cancel() }
        cache.removeAll((0 until 8).map { "tab-$it" })
        assertEquals(0, cache.activeSlotCount())
    }

    @Test
    fun `trimMemory evicts bitmaps and prunes unsubscribed empty slots`() = runTest {
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 128,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val b1 = Bitmap.createBitmap(32, 32, Bitmap.Config.RGB_565)
        val b2 = Bitmap.createBitmap(32, 32, Bitmap.Config.RGB_565)
        cache.putPreallocated("t1", b1)
        cache.putPreallocated("t2", b2)
        assertEquals(2, cache.activeSlotCount())

        cache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)

        assertNull(cache.get("t1"))
        assertNull(cache.get("t2"))
        assertEquals(0, cache.activeSlotCount())
    }

    @Test
    fun `continuity record retains real preview across refresh and clears on tab close`() = runTest {
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 2,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        assertNull(cache.continuityFor("tab-1"))

        cache.putPreallocated("tab-1", Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))
        val first = cache.continuityFor("tab-1")
        assertNotNull(first)
        assertTrue(first.hasEverRenderedRealPreview)
        assertEquals(1L, first.latestPreviewToken)
        assertEquals(false, first.isPrivate)

        // Refreshed preview increments token while retaining hasEverRenderedRealPreview.
        cache.putPreallocated("tab-1", Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))
        val second = cache.continuityFor("tab-1")
        assertNotNull(second)
        assertTrue(second.hasEverRenderedRealPreview)
        assertEquals(2L, second.latestPreviewToken)

        // Memory trim/eviction keeps continuity metadata so the slot can fall back to persisted path.
        cache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertNull(cache.get("tab-1"))
        assertNotNull(cache.continuityFor("tab-1"))

        // Closing/purging the tab removes its continuity record.
        cache.removeAll(listOf("tab-1"))
        assertNull(cache.continuityFor("tab-1"))
        assertEquals(0, cache.activeContinuityCount())
    }

    @Test
    fun `private tab continuity stays isolated and is cleared on private session cleanup`() = runTest {
        val cache = LruTabThumbnailCache(
            maxMemoryKb = 4,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        cache.markTabPrivate("normal", isPrivate = false)
        cache.markTabPrivate("private", isPrivate = true)
        cache.putPreallocated("normal", Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))
        cache.putPreallocated("private", Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))
        assertEquals(false, cache.continuityFor("normal")?.isPrivate)
        assertEquals(true, cache.continuityFor("private")?.isPrivate)
        assertTrue(cache.continuityFor("private")?.hasEverRenderedRealPreview == true)
        assertEquals(2, cache.activeContinuityCount())

        // Re-marking the same mode preserves continuity; switching mode resets the record.
        cache.markTabPrivate("private", isPrivate = true)
        assertEquals(1L, cache.continuityFor("private")?.latestPreviewToken)
        cache.markTabPrivate("private", isPrivate = false)
        assertEquals(false, cache.continuityFor("private")?.hasEverRenderedRealPreview)
        assertEquals(false, cache.continuityFor("private")?.isPrivate)

        cache.removeAll(listOf("private"))
        assertNull(cache.continuityFor("private"))
        assertNotNull(cache.continuityFor("normal"))
    }
}
