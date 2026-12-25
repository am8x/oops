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
package com.common.oops.core.ui.search

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest

/**
 * Shared Coil favicon request builder, synchronous memory-cache reader (matching Firefox's
 * `BrowserIcons.loadIconMemoryOnly`), and eager background prefetcher (matching Firefox's
 * `IconMessageHandler` and DuckDuckGo's `FaviconManager`).
 *
 * Normalizes every favicon request to a single canonical pixel size, transformation, and cache
 * key so tabs, stack preview, archive, and search sheets always hit the exact same memory and
 * disk cache entry immediately on frame 0.
 */
object FaviconImageRequests {
    const val CANONICAL_CACHE_SIZE_PX = 96
    private const val CACHE_KEY_PREFIX = "oops_favicon_circle:"

    fun cacheKey(faviconUrl: String): String = "$CACHE_KEY_PREFIX$faviconUrl"

    fun buildRequest(
        context: Context,
        faviconUrl: String,
    ): ImageRequest {
        val key = cacheKey(faviconUrl)
        return ImageRequest.Builder(context)
            .data(faviconUrl)
            .size(CANONICAL_CACHE_SIZE_PX)
            .transformations(CircularizeSquareFaviconTransformation)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .placeholderMemoryCacheKey(key)
            .crossfade(false)
            .build()
    }

    /**
     * Synchronously reads a pre-decoded circularized favicon bitmap from Coil's memory cache so
     * list rows and tab headers render instantaneously without flashing a placeholder.
     */
    fun getCachedBitmap(
        context: Context,
        faviconUrl: String,
    ): ImageBitmap? {
        if (faviconUrl.isBlank()) return null
        val key = MemoryCache.Key(cacheKey(faviconUrl))
        val entry = context.imageLoader.memoryCache?.get(key) ?: return null
        val bitmap = (entry.bitmap).takeUnless { it.isRecycled } ?: return null
        return bitmap.asImageBitmap()
    }

    /**
     * Synchronously checks if a favicon is already cached in memory before enqueueing a load.
     */
    fun isCachedInMemory(
        context: Context,
        faviconUrl: String,
    ): Boolean {
        if (faviconUrl.isBlank()) return false
        val key = MemoryCache.Key(cacheKey(faviconUrl))
        return context.imageLoader.memoryCache?.get(key) != null
    }

    /**
     * Eagerly enqueues favicon URLs into Coil's memory & disk caches so opening the tab switcher
     * or archive displays icons immediately without waiting for network or decoding.
     */
    fun prefetchFavicons(
        context: Context,
        urls: Iterable<String?>,
    ) {
        val loader = context.imageLoader
        val seen = HashSet<String>()
        for (raw in urls) {
            val url = raw?.trim().orEmpty()
            if (url.isEmpty() || !seen.add(url)) continue
            val key = MemoryCache.Key(cacheKey(url))
            if (loader.memoryCache?.get(key) != null) continue
            loader.enqueue(buildRequest(context, url))
        }
    }
}
