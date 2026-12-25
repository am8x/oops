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
package com.common.oops.feature.browser.impl.components

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveBrowserViewportFeedbackTest {

    @Test
    fun `cold start cover only shows when policy allows and no first frame exists`() {
        assertTrue(
            shouldShowPolicyColdStartCover(
                hasError = false,
                isFirstFrameReady = false,
                allowColdStartCover = true,
            ),
        )
        assertFalse(
            shouldShowPolicyColdStartCover(
                hasError = false,
                isFirstFrameReady = false,
                allowColdStartCover = false,
            ),
        )
        assertFalse(
            shouldShowPolicyColdStartCover(
                hasError = false,
                isFirstFrameReady = true,
                allowColdStartCover = true,
            ),
        )
        assertFalse(
            shouldShowPolicyColdStartCover(
                hasError = true,
                isFirstFrameReady = false,
                allowColdStartCover = true,
            ),
        )
    }

    @Test
    fun `in place link anchor reload and back forward never allow cold start cover`() {
        val triggers = listOf(
            com.common.oops.core.model.browser.NavigationTrigger.LinkTap,
            com.common.oops.core.model.browser.NavigationTrigger.InPageFragment,
            com.common.oops.core.model.browser.NavigationTrigger.Reload,
            com.common.oops.core.model.browser.NavigationTrigger.BackForward,
            com.common.oops.core.model.browser.NavigationTrigger.AddressBarCommit,
            com.common.oops.core.model.browser.NavigationTrigger.SearchCommit,
            com.common.oops.core.model.browser.NavigationTrigger.RetryLoad,
            com.common.oops.core.model.browser.NavigationTrigger.NonPageAction,
        )
        for (trigger in triggers) {
            val state = com.common.oops.core.model.browser.NavigationFeedbackState.of(
                eventId = 1L,
                trigger = trigger,
                phase = com.common.oops.core.model.browser.NavigationPhase.Activated,
                showLoadingIndicator = trigger != com.common.oops.core.model.browser.NavigationTrigger.NonPageAction,
                progress = 0,
                allowColdStartCover = true,
            )
            assertFalse(state.allowColdStartCover, "cover must be false for $trigger")
            assertFalse(
                shouldShowPolicyColdStartCover(
                    hasError = false,
                    isFirstFrameReady = false,
                    allowColdStartCover = state.allowColdStartCover,
                ),
            )
        }
    }
}
