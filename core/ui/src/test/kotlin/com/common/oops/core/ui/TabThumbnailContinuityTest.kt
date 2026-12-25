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

import com.common.oops.core.model.browser.PreviewContinuityRecord
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TabThumbnailContinuityTest {

    @Test
    fun `continuity with real preview never regresses to placeholder or letter fallback`() {
        val record = PreviewContinuityRecord(
            tabId = "tab-1",
            hasEverRenderedRealPreview = true,
            latestPreviewToken = 3L,
        )
        assertTrue(shouldRenderRealPreview(record, thumbnailPath = null, hasCachedBitmap = false))
        assertTrue(shouldRenderRealPreview(record, thumbnailPath = "/tmp/path.jpg", hasCachedBitmap = false))
        assertTrue(shouldRenderRealPreview(record, thumbnailPath = null, hasCachedBitmap = true))
        // Retention after repeated refresh/cache eviction keeps the real-preview guarantee.
        val refreshed = record.copy(latestPreviewToken = 4L)
        assertTrue(shouldRenderRealPreview(refreshed, thumbnailPath = null, hasCachedBitmap = false))
    }

    @Test
    fun `placeholder is only used before any real preview exists`() {
        assertFalse(shouldRenderRealPreview(null, thumbnailPath = null, hasCachedBitmap = false))
        val noPreviewYet = PreviewContinuityRecord(tabId = "tab-1", hasEverRenderedRealPreview = false, latestPreviewToken = 0L)
        assertFalse(shouldRenderRealPreview(noPreviewYet, thumbnailPath = null, hasCachedBitmap = false))
        assertFalse(shouldRenderRealPreview(noPreviewYet, thumbnailPath = "   ", hasCachedBitmap = false))
        assertTrue(shouldRenderRealPreview(noPreviewYet, thumbnailPath = "/tmp/new.jpg", hasCachedBitmap = false))
    }

    @Test
    fun `private continuity record retains mode isolation metadata`() {
        val privateRecord = PreviewContinuityRecord("p1", hasEverRenderedRealPreview = true, latestPreviewToken = 2L, isPrivate = true)
        assertTrue(privateRecord.isPrivate)
        assertTrue(privateRecord.hasEverRenderedRealPreview)
        assertTrue(privateRecord.latestPreviewToken > 0L)
    }
}
