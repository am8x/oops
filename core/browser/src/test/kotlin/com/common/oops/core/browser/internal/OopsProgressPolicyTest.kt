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
package com.common.oops.core.browser.internal

import com.common.oops.core.browser.internal.delegates.OopsProgressDelegate
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OopsProgressPolicyTest {

    @Test
    fun `about blank and empty urls never initiate spurious loading`() {
        assertTrue(OopsProgressDelegate.shouldIgnorePageStart(null))
        assertTrue(OopsProgressDelegate.shouldIgnorePageStart(""))
        assertTrue(OopsProgressDelegate.shouldIgnorePageStart("   "))
        assertTrue(OopsProgressDelegate.shouldIgnorePageStart("about:blank"))
        assertTrue(OopsProgressDelegate.shouldIgnoreProgressChange(null))
        assertTrue(OopsProgressDelegate.shouldIgnoreProgressChange("about:blank"))
    }

    @Test
    fun `real web urls allow loading start progress and completion recording`() {
        assertFalse(OopsProgressDelegate.shouldIgnorePageStart("https://example.org"))
        assertFalse(OopsProgressDelegate.shouldIgnoreProgressChange("https://example.org"))
        assertTrue(
            OopsProgressDelegate.shouldRecordCompletedPage(
                pageLoadingUrl = "https://example.org",
                currentTabUrl = "https://example.org",
                success = true,
            ),
        )
    }

    @Test
    fun `about blank or failed loads never record history or snapshots`() {
        assertFalse(
            OopsProgressDelegate.shouldRecordCompletedPage(
                pageLoadingUrl = "about:blank",
                currentTabUrl = "https://example.org",
                success = true,
            ),
        )
        assertFalse(
            OopsProgressDelegate.shouldRecordCompletedPage(
                pageLoadingUrl = "https://example.org",
                currentTabUrl = "about:blank",
                success = true,
            ),
        )
        assertFalse(
            OopsProgressDelegate.shouldRecordCompletedPage(
                pageLoadingUrl = "https://example.org",
                currentTabUrl = "https://example.org",
                success = false,
            ),
        )
    }

    @Test
    fun `resolved first paint url ignores stale initial about blank and uses restored real url`() {
        kotlin.test.assertEquals(
            "https://example.org/restored",
            OopsProgressDelegate.resolveFirstPaintPageUrl(
                pageLoadingUrl = "about:blank",
                currentTabUrl = "https://example.org/restored",
            ),
        )
        kotlin.test.assertEquals(
            "https://example.org/live",
            OopsProgressDelegate.resolveFirstPaintPageUrl(
                pageLoadingUrl = null,
                currentTabUrl = "https://example.org/live",
            ),
        )
        kotlin.test.assertNull(
            OopsProgressDelegate.resolveFirstPaintPageUrl(
                pageLoadingUrl = "about:blank",
                currentTabUrl = "about:blank",
            ),
        )
    }

    @Test
    fun `restored tab page stop marks first frame painted even when stale loading marker is blank`() {
        assertTrue(
            OopsProgressDelegate.shouldMarkFirstFramePainted(
                pageLoadingUrl = "about:blank",
                currentTabUrl = "https://example.org/restored",
                success = true,
                isInitialLoad = false,
            ),
        )
        assertFalse(
            OopsProgressDelegate.shouldMarkFirstFramePainted(
                pageLoadingUrl = "about:blank",
                currentTabUrl = "https://example.org/restored",
                success = true,
                isInitialLoad = true,
            ),
        )
        assertFalse(
            OopsProgressDelegate.shouldMarkFirstFramePainted(
                pageLoadingUrl = "https://example.org/restored",
                currentTabUrl = "https://example.org/restored",
                success = false,
                isInitialLoad = false,
            ),
        )
        assertTrue(
            OopsProgressDelegate.shouldMarkFirstFramePainted(
                pageLoadingUrl = "https://example.org/restored",
                currentTabUrl = "https://example.org/restored",
                success = true,
                isInitialLoad = true,
            ),
        )
    }

    @Test
    fun `initial progress floor is 25 and initial about-blank page stop is suppressed`() {
        kotlin.test.assertEquals(25, OopsProgressDelegate.PROGRESS_START)
        assertTrue(OopsProgressDelegate.shouldIgnorePageStop(isInitialLoad = true, pageLoadingUrl = "about:blank"))
        assertFalse(OopsProgressDelegate.shouldIgnorePageStop(isInitialLoad = false, pageLoadingUrl = "about:blank"))
        assertFalse(OopsProgressDelegate.shouldIgnorePageStop(isInitialLoad = true, pageLoadingUrl = "https://example.org"))
    }
}
