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

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.model.browser.TabSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TabSwipeGestureTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val nextTab = TabSummary(
        id = "next",
        url = "https://next.test",
        createdAtEpochMs = 1L,
        lastAccessedAtEpochMs = 1L,
    )
    private val previousTab = TabSummary(
        id = "previous",
        url = "https://previous.test",
        createdAtEpochMs = 1L,
        lastAccessedAtEpochMs = 1L,
    )

    private fun setBarContent(enabled: Boolean = true): Pair<TabSwipeController, MutableList<String>> {
        val commits = mutableListOf<String>()
        lateinit var controller: TabSwipeController
        var clicks = 0
        composeRule.setContent {
            OopsTheme {
                val scope = rememberCoroutineScope()
                controller = remember {
                    TabSwipeController(
                        scope = scope,
                        animationsEnabledProvider = { false },
                        settleAnimationSpecProvider = { tween(durationMillis = 1) },
                        resolveAdjacentTab = { next -> if (next) nextTab else previousTab },
                        onCommitTab = { commits += it },
                    )
                }
                Box(
                    modifier = Modifier
                        .size(width = 360.dp, height = 64.dp)
                        .testTag("bar")
                        .onSizeChanged {
                            controller.updateViewportSize(widthPx = it.width, heightPx = it.height)
                        }
                        .tabSwipeToSwitchTabs(controller = controller, enabled = enabled),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("bar_child")
                            .clickable { clicks++ },
                    )
                }
            }
        }
        clickedHolder = { clicks }
        return controller to commits
    }

    private var clickedHolder: () -> Int = { 0 }

    @Test
    fun `swipe left commits next tab and swipe right commits previous tab without clicking bar child`() {
        val (controller, commits) = setBarContent()
        val bar = composeRule.onNodeWithTag("bar")

        assertFalse(controller.isActive)
        bar.performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(listOf("next"), commits)
        assertEquals("next", controller.awaitingSelectionTabId)
        assertEquals(0, clickedHolder())

        composeRule.runOnUiThread { controller.notifySelectedTab("next") }
        composeRule.waitForIdle()
        assertFalse(controller.isActive)

        bar.performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(listOf("next", "previous"), commits)
        assertEquals("previous", controller.awaitingSelectionTabId)
        assertEquals(0, clickedHolder())
    }

    @Test
    fun `short horizontal drag below threshold cancels without committing`() {
        val (controller, commits) = setBarContent()
        composeRule.onNodeWithTag("bar").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(24f, 0f),
                durationMillis = 1500,
            )
        }
        composeRule.waitForIdle()
        assertTrue(commits.isEmpty())
        assertFalse(controller.isActive)
        assertEquals(0, clickedHolder())
    }

    @Test
    fun `vertical drags are left for the bar buttons and never switch tabs`() {
        val (controller, commits) = setBarContent()
        composeRule.onNodeWithTag("bar").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(0f, -48f),
                durationMillis = 200,
            )
        }
        composeRule.waitForIdle()
        assertTrue(commits.isEmpty())
        assertFalse(controller.isActive)
        assertEquals(0, clickedHolder())
    }

    @Test
    fun `disabled swipe setting ignores horizontal drags`() {
        val (controller, commits) = setBarContent(enabled = false)
        composeRule.onNodeWithTag("bar").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue(commits.isEmpty())
        assertFalse(controller.isActive)
    }

    @Test
    fun `taps on bar children still click`() {
        val (_, commits) = setBarContent()
        composeRule.onNodeWithTag("bar_child").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickedHolder())
        assertTrue(commits.isEmpty())
    }
}
