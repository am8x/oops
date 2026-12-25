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
package com.common.oops.feature.browser.impl.components.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.model.browser.TabSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StackedTabPreviewsButtonTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun tab(id: String, private: Boolean = false) = TabSummary(
        id = id,
        url = "https://$id.test",
        title = id,
        createdAtEpochMs = 100L,
        lastAccessedAtEpochMs = 100L,
        isPrivate = private,
        thumbnailPath = "/tmp/$id.jpg",
    )

    @Test
    fun `both slots are always composed with fixed resting geometry for zero one and two tabs`() {
        var tabs by mutableStateOf<List<TabSummary>>(emptyList())
        var slots by mutableStateOf<StackedPreviewSlots?>(null)
        composeRule.setContent {
            OopsTheme(darkTheme = false) {
                Box(modifier = Modifier.size(64.dp)) {
                    StackedTabPreviewsButton(
                        tabPreviews = tabs,
                        totalCount = tabs.size,
                        isPrivate = false,
                        onClick = {},
                        stackedPreviewSlots = slots,
                    )
                }
            }
        }

        fun bounds() = mapOf(
            "front" to composeRule.onNodeWithTag(STACKED_PREVIEW_FRONT_TEST_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot(),
            "back" to composeRule.onNodeWithTag(STACKED_PREVIEW_BACK_TEST_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot(),
        )

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(STACKED_PREVIEW_FRONT_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        composeRule.onNodeWithTag(STACKED_PREVIEW_BACK_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val zeroBounds = bounds()
        composeRule.runOnIdle {
            // 24dp x 26dp + 2dp cutout stroke on each side for the front slot.
            check(zeroBounds.getValue("front").let { it.right - it.left } == 28.dp) { "front width ${zeroBounds.getValue("front")}" }
            check(zeroBounds.getValue("front").let { it.bottom - it.top } == 30.dp)
            check(zeroBounds.getValue("back").let { it.right - it.left } == 24.dp)
            check(zeroBounds.getValue("back").let { it.bottom - it.top } == 26.dp)
            tabs = listOf(tab("one"))
            slots = buildStackedPreviewSlots(tabs, "one", { null }, false)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(STACKED_PREVIEW_FRONT_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        composeRule.onNodeWithTag(STACKED_PREVIEW_BACK_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val oneBounds = bounds()
        composeRule.runOnIdle {
            check(oneBounds.getValue("front").let { it.right - it.left } == 28.dp)
            check(oneBounds.getValue("front").let { it.bottom - it.top } == 30.dp)
            check(oneBounds.getValue("back").let { it.right - it.left } == 24.dp)
            check(oneBounds.getValue("back").let { it.bottom - it.top } == 26.dp)
            tabs = listOf(tab("one"), tab("two"))
            slots = buildStackedPreviewSlots(tabs, "two", { null }, false)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(STACKED_PREVIEW_FRONT_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        composeRule.onNodeWithTag(STACKED_PREVIEW_BACK_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val twoBounds = bounds()
        composeRule.runOnIdle {
            check(twoBounds.getValue("front").let { it.right - it.left } == 28.dp)
            check(twoBounds.getValue("front").let { it.bottom - it.top } == 30.dp)
            check(twoBounds.getValue("back").let { it.right - it.left } == 24.dp)
            check(twoBounds.getValue("back").let { it.bottom - it.top } == 26.dp)
        }
    }

    @Test
    fun `private dark theme renders both slots`() {
        composeRule.setContent {
            OopsTheme(darkTheme = true) {
                Box(modifier = Modifier.size(64.dp)) {
                    StackedTabPreviewsButton(
                        tabPreviews = listOf(tab("p1", private = true)),
                        totalCount = 1,
                        isPrivate = true,
                        onClick = {},
                    )
                }
            }
        }
        composeRule.onNodeWithTag(STACKED_PREVIEW_FRONT_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
        composeRule.onNodeWithTag(STACKED_PREVIEW_BACK_TEST_TAG, useUnmergedTree = true).fetchSemanticsNode()
    }
}
