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
package com.common.oops.feature.tabs.impl.components

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.calculateOverviewTabCardMetrics
import com.common.oops.feature.tabs.impl.R
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class TabPreviewCardTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()

    private val metrics = calculateOverviewTabCardMetrics(
        availableWidth = 411.dp,
        availableHeight = 915.dp,
        viewportWidth = 411.dp,
        viewportHeight = 915.dp,
    )

    private fun tab(isPrivate: Boolean = false) = TabSummary(
        id = "tab-1",
        url = "https://example.test/page",
        title = "Example tab title",
        createdAtEpochMs = 1L,
        lastAccessedAtEpochMs = 1L,
        isPrivate = isPrivate,
    )

    private fun closeActionMatcher(closeLabel: String) = SemanticsMatcher("has close action") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions)
            ?.any { it.label == closeLabel } == true
    }

    @Test
    fun closeAction_isExposedAsAccessibilityActionWithoutSelectingCard() {
        val tab = tab()
        var closeCount = 0
        var selectCount = 0
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = { selectCount++ },
                        onClose = { closeCount++ },
                    )
                }
            }
        }

        val closeLabel = context.getString(R.string.feature_tabs_impl_close_tab)
        val node = composeTestRule.onNode(closeActionMatcher(closeLabel))
        val action = node.fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .first { it.label == closeLabel }
        action.action()
        composeTestRule.waitForIdle()

        assertThat(closeCount).isEqualTo(1)
        assertThat(selectCount).isEqualTo(0)
    }

    @Test
    fun tappingCardBody_selectsCardWithoutClosing() {
        val tab = tab()
        var closeCount = 0
        var selectCount = 0
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = { selectCount++ },
                        onClose = { closeCount++ },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText(tab.title).performTouchInput { click() }
        composeTestRule.waitForIdle()

        assertThat(selectCount).isEqualTo(1)
        assertThat(closeCount).isEqualTo(0)
    }

    @Test
    fun privateCard_exposesSameCloseAction() {
        val tab = tab(isPrivate = true)
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = {},
                        onClose = {},
                    )
                }
            }
        }

        val closeLabel = context.getString(R.string.feature_tabs_impl_close_tab)
        composeTestRule.onNode(closeActionMatcher(closeLabel)).assertExists()
    }

    @Test
    fun upwardSwipeOnCard_stillClosesTabWithoutSelecting() {
        val tab = tab()
        var closeCount = 0
        var selectCount = 0
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = { selectCount++ },
                        onClose = { closeCount++ },
                        modifier = Modifier.testTag("tab-card"),
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("tab-card").performTouchInput { swipeUp() }
        composeTestRule.waitForIdle()

        assertThat(closeCount).isEqualTo(1)
        assertThat(selectCount).isEqualTo(0)
    }

    @Test
    fun headerWithLongTitle_isInsetNarrowerThanPreviewCard() {
        val longTitle = "A very long tab title that should ellipsize before reaching the card edges"
        val tab = tab().copy(title = longTitle)
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = {},
                        onClose = {},
                        modifier = Modifier.testTag("tab-card"),
                    )
                }
            }
        }

        val cardBounds = composeTestRule.onNodeWithTag("tab-card").getUnclippedBoundsInRoot()
        val titleBounds = composeTestRule.onNodeWithText(longTitle).getUnclippedBoundsInRoot()

        assertThat(titleBounds.right.value).isAtMost(cardBounds.right.value - 24f + 1f)
        assertThat(titleBounds.left.value).isGreaterThan(cardBounds.left.value + 24f)
    }

    @Test
    fun missingPreviewThumbnail_doesNotRenderHostUrlInsideCard() {
        val tab = tab()
        composeTestRule.setContent {
            OopsTheme {
                Box(contentAlignment = Alignment.Center) {
                    TabPreviewCard(
                        tab = tab,
                        isSelected = false,
                        metrics = metrics,
                        onClick = {},
                        onClose = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("example.test").assertDoesNotExist()
    }
}
