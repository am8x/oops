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
import android.graphics.BitmapFactory
import android.util.LruCache
import com.common.oops.core.browser.BrowserThumbnailCache
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.model.browser.PreviewContinuityRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory-bounded in-memory cache of tab preview bitmaps using per-tab [ThumbnailCacheSlot]
 * observable streams. Overrides [LruCache.entryRemoved] so evicted bitmaps are cleared from their
 * slot flows immediately and unsubscribed slots are pruned.
 */
@Singleton
internal class LruTabThumbnailCache internal constructor(
    private val maxMemoryKb: Int,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BrowserThumbnailCache {

    @Inject
    constructor(
        @Dispatcher(OopsDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        maxMemoryKb = defaultMaxMemoryKb(),
        ioDispatcher = ioDispatcher,
    )

    private data class CacheEntry(
        val bitmap: Bitmap,
        val sizeKb: Int,
    )

    private class ThumbnailCacheSlot(
        val bitmapFlow: MutableStateFlow<Bitmap?> = MutableStateFlow(null),
    )

    private val lock = Any()
    private val slots = ConcurrentHashMap<String, ThumbnailCacheSlot>()
    private val continuityByTab = ConcurrentHashMap<String, PreviewContinuityRecord>()

    private val cache = object : LruCache<String, CacheEntry>(maxMemoryKb.coerceAtLeast(1)) {
        override fun sizeOf(key: String, value: CacheEntry): Int = value.sizeKb

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: CacheEntry,
            newValue: CacheEntry?,
        ) {
            if (newValue == null) {
                val slot = slots[key] ?: return
                slot.bitmapFlow.value = null
                if (slot.bitmapFlow.subscriptionCount.value == 0) {
                    slots.remove(key, slot)
                }
            }
        }
    }

    private fun slotFor(tabId: String): ThumbnailCacheSlot = synchronized(lock) {
        slots.getOrPut(tabId) { ThumbnailCacheSlot() }
    }

    override fun get(tabId: String?): Bitmap? {
        if (tabId.isNullOrBlank()) return null
        return synchronized(lock) { cache.get(tabId)?.bitmap }
    }

    override fun observeThumbnail(tabId: String): StateFlow<Bitmap?> = slotFor(tabId).bitmapFlow.asStateFlow()

    override fun putPreallocated(tabId: String, bitmap: Bitmap) {
        if (tabId.isBlank() || bitmap.isRecycled) return
        bitmap.prepareToDraw()
        val sizeKb = (bitmap.allocationByteCount / 1024).coerceAtLeast(1)
        val slot = slotFor(tabId)
        synchronized(lock) {
            cache.put(tabId, CacheEntry(bitmap = bitmap, sizeKb = sizeKb))
        }
        slot.bitmapFlow.value = bitmap
        recordRealPreview(tabId)
    }

    override fun continuityFor(tabId: String): PreviewContinuityRecord? = continuityByTab[tabId]

    override fun markTabPrivate(tabId: String, isPrivate: Boolean) {
        if (tabId.isBlank()) return
        continuityByTab.compute(tabId) { _, existing ->
            when {
                existing == null -> PreviewContinuityRecord(tabId = tabId, isPrivate = isPrivate)
                existing.isPrivate == isPrivate -> existing
                else -> PreviewContinuityRecord(tabId = tabId, isPrivate = isPrivate)
            }
        }
    }

    private fun recordRealPreview(tabId: String) {
        continuityByTab.compute(tabId) { _, existing ->
            val base = existing ?: PreviewContinuityRecord(tabId = tabId)
            base.copy(
                hasEverRenderedRealPreview = true,
                latestPreviewToken = base.latestPreviewToken + 1L,
            )
        }
    }

    override fun removeAll(tabIds: Collection<String>) {
        if (tabIds.isEmpty()) return
        synchronized(lock) {
            for (tabId in tabIds) {
                cache.remove(tabId)
                slots.remove(tabId)?.bitmapFlow?.value = null
                continuityByTab.remove(tabId)
            }
        }
    }

    override suspend fun prewarmFromDisk(tabId: String, thumbnailPath: String?) {
        if (tabId.isBlank() || thumbnailPath.isNullOrBlank()) return
        if (get(tabId) != null) return
        val decoded = withContext(ioDispatcher) {
            decodeSampledBitmap(thumbnailPath)
        } ?: return
        val sizeKb = (decoded.allocationByteCount / 1024).coerceAtLeast(1)
        val slot = slotFor(tabId)
        val stored = synchronized(lock) {
            val existing = cache.get(tabId)?.bitmap
            if (existing == null) {
                cache.put(tabId, CacheEntry(bitmap = decoded, sizeKb = sizeKb))
                decoded
            } else {
                existing
            }
        }
        if (stored !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        slot.bitmapFlow.value = stored
        if (continuityByTab[tabId]?.isPrivate != true) {
            recordRealPreview(tabId)
        }
    }

    @Suppress("DEPRECATION")
    override fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> evictAll()

            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                synchronized(lock) {
                    cache.trimToSize((maxMemoryKb / 2).coerceAtLeast(1))
                    pruneUnsubscribedEmptySlotsLocked()
                }
            }
        }
    }

    override fun evictAll() {
        synchronized(lock) {
            cache.evictAll()
            pruneUnsubscribedEmptySlotsLocked()
        }
    }

    private fun pruneUnsubscribedEmptySlotsLocked() {
        val iterator = slots.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.bitmapFlow.value == null &&
                entry.value.bitmapFlow.subscriptionCount.value == 0
            ) {
                iterator.remove()
            }
        }
    }

    internal fun activeSlotCount(): Int = slots.size

    internal fun activeContinuityCount(): Int = continuityByTab.size

    private fun decodeSampledBitmap(path: String): Bitmap? = runCatching {
        val file = File(path)
        if (!file.exists()) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sampleSize = calculateInSampleSize(
            rawWidth = bounds.outWidth,
            rawHeight = bounds.outHeight,
            targetWidth = MAX_THUMBNAIL_DECODE_WIDTH_PX,
        )
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (path.endsWith(".png", ignoreCase = true)) {
                Bitmap.Config.ARGB_8888
            } else {
                Bitmap.Config.RGB_565
            }
        }
        BitmapFactory.decodeFile(file.absolutePath, decodeOptions)?.also { decoded ->
            decoded.prepareToDraw()
        }
    }.getOrNull()

    private fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        targetWidth: Int,
    ): Int {
        var inSampleSize = 1
        if (rawWidth > targetWidth && rawHeight > 0) {
            val halfWidth = rawWidth / 2
            while (halfWidth / inSampleSize >= targetWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private companion object {
        const val MAX_THUMBNAIL_DECODE_WIDTH_PX = 540
        const val MIN_CACHE_KB = 8 * 1024
        const val MAX_CACHE_KB = 32 * 1024

        fun defaultMaxMemoryKb(): Int = (Runtime.getRuntime().maxMemory() / 1024L / 16L)
            .toInt()
            .coerceIn(MIN_CACHE_KB, MAX_CACHE_KB)
    }
}
