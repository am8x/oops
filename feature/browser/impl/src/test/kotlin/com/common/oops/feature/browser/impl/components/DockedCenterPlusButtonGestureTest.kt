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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.feature.browser.impl.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DockedCenterPlusButtonGestureTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val description = RuntimeEnvironment.getApplication()
        .getString(R.string.feature_browser_impl_new_tab_search_button)

    @Test
    fun tapOpensSearchEditAndDoesNotTriggerPageOptions() {
        var clicks = 0
        var options = 0
        composeRule.setContent {
            OopsTheme {
                DockedCenterPlusButton(
                    onClick = { clicks++ },
                    onOpenPageOptions = { options++ },
                )
            }
        }

        composeRule.onNodeWithContentDescription(description).performClick()

        assertEquals(1, clicks)
        assertEquals(0, options)
    }

    @Test
    fun horizontalDragsOnPillNeverTriggerClickOrPageOptions() {
        var clicks = 0
        var options = 0
        composeRule.setContent {
            OopsTheme {
                DockedCenterPlusButton(
                    onClick = { clicks++ },
                    onOpenPageOptions = { options++ },
                )
            }
        }

        val node = composeRule.onNodeWithContentDescription(description)
        node.performTouchInput { swipeLeft() }
        node.performTouchInput { swipeRight() }

        assertEquals(0, clicks)
        assertEquals(0, options)
    }

    @Test
    fun upwardSwipeOpensPageOptionsWithoutOpeningSearchEdit() {
        var clicks = 0
        var options = 0
        composeRule.setContent {
            OopsTheme {
                DockedCenterPlusButton(
                    onClick = { clicks++ },
                    onOpenPageOptions = { options++ },
                )
            }
        }

        composeRule.onNodeWithContentDescription(description).performTouchInput {
            swipe(start = center, end = center + Offset(0f, -40f), durationMillis = 200)
        }

        assertEquals(1, options)
        assertEquals(0, clicks)
    }

    @Test
    fun belowThresholdDragIsRejectedWithoutSynthesizingTap() {
        var clicks = 0
        var options = 0
        composeRule.setContent {
            OopsTheme {
                DockedCenterPlusButton(
                    onClick = { clicks++ },
                    onOpenPageOptions = { options++ },
                )
            }
        }

        composeRule.onNodeWithContentDescription(description).performTouchInput {
            swipe(start = center, end = center + Offset(20f, 0f), durationMillis = 250)
        }

        assertEquals(0, clicks)
        assertEquals(0, options)
    }

    @Test
    fun adjacentLinkOutsidePillBoundsReceivesOwnTouches() {
        var clicks = 0
        var linkClicks = 0
        composeRule.setContent {
            OopsTheme {
                Box {
                    DockedCenterPlusButton(
                        onClick = { clicks++ },
                        onOpenPageOptions = {},
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 96.dp, y = 4.dp)
                            .size(width = 64.dp, height = 40.dp)
                            .testTag("adjacent_link")
                            .clickable(role = Role.Button) { linkClicks++ },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("adjacent_link").performClick()
        assertEquals(1, linkClicks)
        assertEquals(0, clicks)

        composeRule.onNodeWithContentDescription(description).performClick()
        assertEquals(1, clicks)
        assertEquals(1, linkClicks)
    }
}
