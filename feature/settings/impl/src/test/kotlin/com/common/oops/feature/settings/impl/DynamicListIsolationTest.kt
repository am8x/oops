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
package com.common.oops.feature.settings.impl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.model.data.BrowsingDataCategory
import com.common.oops.feature.settings.impl.privacy.ClearBrowsingDataSettingsScreen
import com.common.oops.feature.settings.impl.privacy.ClearBrowsingDataUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class DynamicListIsolationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun clearBrowsingData_togglingSingleCategory_updatesOnlyThatCategoryAndDeleteButtonState() {
        val context = RuntimeEnvironment.getApplication()
        var confirmedCategories: Set<BrowsingDataCategory>? = null
        var uiState by mutableStateOf(
            ClearBrowsingDataUiState(openTabCount = 3, historyCount = 12),
        )

        composeTestRule.setContent {
            OopsTheme {
                ClearBrowsingDataSettingsScreen(
                    uiState = uiState,
                    onNavigateBack = {},
                    onToggleCategory = { category ->
                        val updated = uiState.selectedCategories.toMutableSet().apply {
                            if (!add(category)) {
                                remove(category)
                            }
                        }
                        uiState = uiState.copy(selectedCategories = updated)
                    },
                    onOpenClearDataDialog = {
                        if (uiState.selectedCategories.isNotEmpty()) {
                            uiState = uiState.copy(isClearDataDialogOpen = true)
                        }
                    },
                    onDismissClearDataDialog = {
                        uiState = uiState.copy(isClearDataDialogOpen = false)
                    },
                    onConfirmClearData = {
                        confirmedCategories = uiState.selectedCategories
                    },
                )
            }
        }

        val openTabsLabel = context.getString(R.string.feature_settings_impl_clear_open_tabs)
        val historyLabel = context.getString(R.string.feature_settings_impl_clear_history)
        val cookiesLabel = context.getString(R.string.feature_settings_impl_clear_cookies)
        val cacheLabel = context.getString(R.string.feature_settings_impl_clear_cache)
        val permissionsLabel = context.getString(R.string.feature_settings_impl_clear_site_permissions)
        val deleteAction = context.getString(R.string.feature_settings_impl_delete_data_action)

        composeTestRule.onNodeWithText(cacheLabel).performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNode(isToggleable() and hasText(openTabsLabel, substring = true)).assertIsOn()
        composeTestRule.onNode(isToggleable() and hasText(historyLabel, substring = true)).assertIsOn()
        composeTestRule.onNode(isToggleable() and hasText(cookiesLabel, substring = true)).assertIsOn()
        composeTestRule.onNode(isToggleable() and hasText(cacheLabel, substring = true)).assertIsOff()
        composeTestRule.onNode(isToggleable() and hasText(permissionsLabel, substring = true)).assertIsOn()
        composeTestRule.onNodeWithText(deleteAction).assertIsEnabled()

        // Uncheck remaining categories; delete button disables once none are selected.
        composeTestRule.onNodeWithText(openTabsLabel).performClick()
        composeTestRule.onNodeWithText(historyLabel).performClick()
        composeTestRule.onNodeWithText(cookiesLabel).performClick()
        composeTestRule.onNodeWithText(permissionsLabel).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(deleteAction).assertIsNotEnabled()

        // Tapping disabled delete action must not open the dialog.
        composeTestRule.onNodeWithText(deleteAction).performClick()
        composeTestRule.waitForIdle()
        assertThat(uiState.isClearDataDialogOpen).isFalse()

        // Re-check a single category; delete button re-enables.
        composeTestRule.onNodeWithText(cacheLabel).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(deleteAction).assertIsEnabled()
        composeTestRule.onNodeWithText(deleteAction).performClick()
        composeTestRule.waitForIdle()

        assertThat(uiState.isClearDataDialogOpen).isTrue()
        assertThat(uiState.selectedCategories).containsExactly(BrowsingDataCategory.CACHE)
        composeTestRule.onNodeWithText(
            context.getString(R.string.feature_settings_impl_clear_dialog_summary_header),
        ).assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.feature_settings_impl_clear_action))
            .performClick()
        composeTestRule.waitForIdle()
        assertThat(confirmedCategories).containsExactly(BrowsingDataCategory.CACHE)
    }
}
