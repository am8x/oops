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
package com.common.oops.feature.settings.impl.privacy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.model.data.BrowsingDataCategory
import com.common.oops.feature.settings.impl.R
import com.common.oops.feature.settings.impl.components.ClearBrowsingDataDialog
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class ClearBrowsingDataDialogTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun dialog_showsPromptOnlyAndOmitsCategoryCounts() {
        composeTestRule.setContent {
            OopsTheme {
                ClearBrowsingDataDialog(
                    confirmation = rememberClearBrowsingDataConfirmation(
                        selectedCategories = setOf(
                            BrowsingDataCategory.HISTORY,
                            BrowsingDataCategory.CACHE,
                        ),
                        openTabCount = 3,
                        historyCount = 12,
                    ),
                    isClearing = false,
                    onConfirmClear = {},
                    onDismiss = {},
                )
            }
        }

        val historyLabel = context.getString(R.string.feature_settings_impl_clear_history)
        val cacheLabel = context.getString(R.string.feature_settings_impl_clear_cache)
        val openTabsLabel = context.getString(R.string.feature_settings_impl_clear_open_tabs)
        val cookiesLabel = context.getString(R.string.feature_settings_impl_clear_cookies)
        val permissionsLabel = context.getString(R.string.feature_settings_impl_clear_site_permissions)

        composeTestRule.onNodeWithText(
            context.getString(R.string.feature_settings_impl_clear_dialog_summary_header),
        ).assertIsDisplayed()
        composeTestRule.onNodeWithText(historyLabel, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(cacheLabel, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(openTabsLabel, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(cookiesLabel, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(permissionsLabel, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(context.getString(R.string.feature_settings_impl_clear_action))
            .assertIsEnabled()
    }

    @Test
    fun dialog_withEmptySelection_showsPromptAndDisablesConfirm() {
        var confirmCount = 0
        composeTestRule.setContent {
            OopsTheme {
                ClearBrowsingDataDialog(
                    confirmation = ClearBrowsingDataConfirmation(
                        selected = emptyList(),
                        items = emptyList(),
                    ),
                    isClearing = false,
                    onConfirmClear = { confirmCount++ },
                    onDismiss = {},
                )
            }
        }

        composeTestRule.onNodeWithText(
            context.getString(R.string.feature_settings_impl_clear_dialog_empty_selection),
        ).assertIsDisplayed()
        val confirm = composeTestRule.onNodeWithText(
            context.getString(R.string.feature_settings_impl_clear_action),
        )
        confirm.assertIsNotEnabled()
        confirm.performClick()
        composeTestRule.waitForIdle()
        assertThat(confirmCount).isEqualTo(0)
    }

    @Test
    fun dialog_confirmAndCancel_invokeTheirCallbacks() {
        var confirmCount = 0
        var dismissCount = 0
        composeTestRule.setContent {
            OopsTheme {
                ClearBrowsingDataDialog(
                    confirmation = rememberClearBrowsingDataConfirmation(
                        selectedCategories = setOf(BrowsingDataCategory.HISTORY),
                        openTabCount = 1,
                        historyCount = 4,
                    ),
                    isClearing = false,
                    onConfirmClear = { confirmCount++ },
                    onDismiss = { dismissCount++ },
                )
            }
        }

        composeTestRule.onNodeWithText(context.getString(R.string.feature_settings_impl_clear_action))
            .performClick()
        composeTestRule.onNodeWithText(context.getString(R.string.feature_settings_impl_cancel_action))
            .performClick()
        composeTestRule.waitForIdle()
        assertThat(confirmCount).isEqualTo(1)
        assertThat(dismissCount).isEqualTo(1)
    }
}
