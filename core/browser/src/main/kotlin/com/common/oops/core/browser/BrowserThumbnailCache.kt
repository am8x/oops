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

import android.graphics.Bitmap
import com.common.oops.core.model.browser.PreviewContinuityRecord
import kotlinx.coroutines.flow.StateFlow

/**
 * UI-toolkit-independent contract for the memory-bounded per-tab preview bitmap cache exposed by
 * `:core:browser`.
 */
interface BrowserThumbnailCache {
    fun get(tabId: String?): Bitmap?

    fun observeThumbnail(tabId: String): StateFlow<Bitmap?>

    fun putPreallocated(tabId: String, bitmap: Bitmap)

    fun removeAll(tabIds: Collection<String>)

    suspend fun prewarmFromDisk(tabId: String, thumbnailPath: String?)

    fun trimMemory(level: Int) = Unit

    fun evictAll() = Unit

    /** Returns per-tab preview continuity metadata, or null when the tab has no record. */
    fun continuityFor(tabId: String): PreviewContinuityRecord? = null

    /** Records whether [tabId] belongs to private mode for continuity/isolation tracking. */
    fun markTabPrivate(tabId: String, isPrivate: Boolean) = Unit
}
