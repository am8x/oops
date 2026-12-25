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

import android.content.Context
import android.graphics.Bitmap
import com.common.oops.core.browser.BrowserThumbnailCache
import com.common.oops.core.browser.internal.engine.LowMemoryStateProvider
import com.common.oops.core.browser.internal.view.OopsGeckoView
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.common.network.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Captures and persists scaled JPEG tab previews under `cacheDir/tab_thumbnails/<tabId>_<seq>.jpg`,
 * dispatching scaling, copying, and JPEG compression off the main thread onto a bounded IO
 * dispatcher and tracking per-tab file paths to avoid directory scans on save/delete.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
internal class TabThumbnailStore @Inject constructor(
    @ApplicationContext private val appContext: Context,
    @ApplicationScope private val appScope: CoroutineScope,
    @Dispatcher(OopsDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    private val lowMemoryStateProvider: LowMemoryStateProvider,
    private val thumbnailCache: BrowserThumbnailCache,
) {
    private val thumbnailDispatcher: CoroutineDispatcher = ioDispatcher.limitedParallelism(MAX_PARALLEL_IO)
    private val sequence = AtomicLong(0L)
    private val indexInitialized = AtomicBoolean(false)
    private val diskLock = Any()
    private val knownPathsByTab = ConcurrentHashMap<String, MutableSet<String>>()
    private val maxDiskCacheBytes: Long = MAX_DISK_CACHE_BYTES
    private val thumbnailDir: File by lazy {
        File(appContext.cacheDir, THUMBNAIL_DIR_NAME).apply { mkdirs() }
    }

    fun isLowMemory(): Boolean = lowMemoryStateProvider.isLowMemory()

    fun captureThumbnail(
        view: OopsGeckoView,
        tabId: String,
        persistToDisk: Boolean = true,
        isPrivate: Boolean = !persistToDisk,
        onCapturedInMemory: (() -> Unit)? = null,
        onSaved: (String?) -> Unit,
    ) {
        if (isLowMemory()) {
            onCapturedInMemory?.invoke()
            onSaved(null)
            return
        }
        view.capturePixels().accept(
            { bitmap ->
                if (bitmap == null) {
                    onCapturedInMemory?.invoke()
                    onSaved(null)
                    return@accept
                }
                appScope.launch(thumbnailDispatcher) {
                    if (!BitmapCaptureValidator.isValidNonBlackCapture(bitmap)) {
                        if (!bitmap.isRecycled) {
                            bitmap.recycle()
                        }
                        onCapturedInMemory?.invoke()
                        onSaved(null)
                        return@launch
                    }
                    val scaledForCache = scaleBitmapIfNeeded(bitmap).let { candidate ->
                        if (candidate === bitmap) {
                            val config = bitmap.config ?: Bitmap.Config.ARGB_8888
                            bitmap.copy(config, false) ?: candidate
                        } else {
                            candidate
                        }
                    }
                    thumbnailCache.markTabPrivate(tabId, isPrivate = isPrivate)
                    thumbnailCache.putPreallocated(tabId, scaledForCache)
                    onCapturedInMemory?.invoke()
                    if (persistToDisk) {
                        val savedPath = writeScaledBitmapJpeg(tabId, scaledForCache, bitmap)
                        onSaved(savedPath)
                    } else {
                        if (scaledForCache !== bitmap && !bitmap.isRecycled) {
                            bitmap.recycle()
                        }
                        onSaved(null)
                    }
                }
            },
            {
                onCapturedInMemory?.invoke()
                onSaved(null)
            },
        )
    }

    fun deleteThumbnails(tabIds: Collection<String>) {
        if (tabIds.isEmpty()) return
        thumbnailCache.removeAll(tabIds)
        appScope.launch(thumbnailDispatcher) {
            ensureExistingFilesIndexed()
            for (tabId in tabIds) {
                deleteThumbnailsForTab(tabId, keepFile = null)
            }
        }
    }

    private fun writeScaledBitmapJpeg(tabId: String, scaled: Bitmap, source: Bitmap): String? = runCatching {
        ensureExistingFilesIndexed()
        if (!thumbnailDir.exists()) {
            thumbnailDir.mkdirs()
        }
        val version = "${System.currentTimeMillis()}_${sequence.incrementAndGet()}"
        val targetFile = File(thumbnailDir, "${tabId}_$version.jpg")
        val tempFile = File(thumbnailDir, "${tabId}_$version.jpg.tmp")
        try {
            FileOutputStream(tempFile).use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            val paths = knownPathsByTab.getOrPut(tabId) { ConcurrentHashMap.newKeySet() }
            paths.add(targetFile.absolutePath)
            deleteThumbnailsForTab(tabId, keepFile = targetFile)
            synchronized(diskLock) {
                enforceDiskSizeCapAndSweepOrphansLocked(protectedPath = targetFile.absolutePath)
            }
            targetFile.absolutePath
        } finally {
            if (scaled !== source && !source.isRecycled) {
                source.recycle()
            }
        }
    }.getOrNull()

    private fun ensureExistingFilesIndexed() {
        if (!indexInitialized.compareAndSet(false, true)) return
        synchronized(diskLock) {
            runCatching {
                val files = thumbnailDir.listFiles() ?: return@runCatching
                for (file in files) {
                    if (!file.isFile) continue
                    if (file.name.endsWith(".tmp")) {
                        file.delete()
                        continue
                    }
                    if (!file.name.endsWith(".jpg")) continue
                    val tabId = parseTabIdFromFilename(file.name)
                    knownPathsByTab.getOrPut(tabId) { ConcurrentHashMap.newKeySet() }
                        .add(file.absolutePath)
                }
                enforceDiskSizeCapAndSweepOrphansLocked(protectedPath = null)
            }
        }
    }

    internal fun enforceDiskSizeCapAndSweepOrphansLocked(
        protectedPath: String?,
        capBytes: Long = maxDiskCacheBytes,
    ) {
        val files = thumbnailDir.listFiles() ?: return
        var totalBytes = 0L
        val candidates = ArrayList<File>()
        val staleTempCutoffMs = System.currentTimeMillis() - STALE_TEMP_FILE_AGE_MS
        for (file in files) {
            if (!file.isFile) continue
            if (file.name.endsWith(".tmp")) {
                if (file.lastModified() <= staleTempCutoffMs) {
                    file.delete()
                }
                continue
            }
            if (!file.name.endsWith(".jpg")) continue
            val len = file.length()
            totalBytes += len
            if (file.absolutePath != protectedPath) {
                candidates += file
            }
        }
        if (totalBytes <= capBytes) return
        candidates.sortBy { it.lastModified() }
        for (oldest in candidates) {
            if (totalBytes <= capBytes) break
            val fileLen = oldest.length()
            val filePath = oldest.absolutePath
            if (oldest.delete()) {
                totalBytes -= fileLen
                val tabId = parseTabIdFromFilename(oldest.name)
                knownPathsByTab[tabId]?.let { set ->
                    set.remove(filePath)
                    if (set.isEmpty()) {
                        knownPathsByTab.remove(tabId, set)
                    }
                }
            }
        }
    }

    private fun parseTabIdFromFilename(fileName: String): String {
        val stem = fileName.removeSuffix(".jpg")
        val separatorIdx = stem.lastIndexOf('_')
        return if (separatorIdx > 0) {
            val prefixBeforeSeq = stem.substring(0, separatorIdx)
            val timestampIdx = prefixBeforeSeq.lastIndexOf('_')
            if (timestampIdx > 0) prefixBeforeSeq.substring(0, timestampIdx) else stem
        } else {
            stem
        }
    }

    private fun deleteThumbnailsForTab(tabId: String, keepFile: File?) {
        runCatching {
            val tracked = knownPathsByTab[tabId]
            val keepPath = keepFile?.absolutePath
            if (tracked != null) {
                val iterator = tracked.iterator()
                while (iterator.hasNext()) {
                    val path = iterator.next()
                    if (keepPath != null && path == keepPath) continue
                    File(path).delete()
                    iterator.remove()
                }
                if (tracked.isEmpty() && keepPath == null) {
                    knownPathsByTab.remove(tabId)
                }
            }
            val legacyFile = File(thumbnailDir, "$tabId.jpg")
            if (keepPath != legacyFile.absolutePath && legacyFile.exists()) {
                legacyFile.delete()
            }
        }
    }

    private fun scaleBitmapIfNeeded(source: Bitmap): Bitmap {
        if (source.width <= MAX_THUMBNAIL_WIDTH_PX || source.width <= 0 || source.height <= 0) {
            return source
        }
        val ratio = MAX_THUMBNAIL_WIDTH_PX.toFloat() / source.width.toFloat()
        val targetHeight = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, MAX_THUMBNAIL_WIDTH_PX, targetHeight, true)
    }

    private companion object {
        const val THUMBNAIL_DIR_NAME = "tab_thumbnails"
        const val MAX_THUMBNAIL_WIDTH_PX = 540
        const val JPEG_QUALITY = 82
        const val MAX_PARALLEL_IO = 3
        const val MAX_DISK_CACHE_BYTES = 100L * 1024L * 1024L
        const val STALE_TEMP_FILE_AGE_MS = 5L * 60L * 1000L
    }
}
