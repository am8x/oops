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
package com.common.oops.core.ui

import android.graphics.Bitmap
import com.common.oops.core.model.browser.PreviewContinuityRecord
import kotlinx.coroutines.flow.StateFlow

/**
 * Memory-bounded per-tab preview thumbnail cache contract decoupled from `:core:browser`.
 */
interface TabThumbnailCache {
    fun get(tabId: String?): Bitmap?

    fun observeThumbnail(tabId: String): StateFlow<Bitmap?>

    fun putPreallocated(tabId: String, bitmap: Bitmap)

    fun removeAll(tabIds: Collection<String>)

    suspend fun prewarmFromDisk(tabId: String, thumbnailPath: String?)

    fun continuityFor(tabId: String): PreviewContinuityRecord? = null
}
