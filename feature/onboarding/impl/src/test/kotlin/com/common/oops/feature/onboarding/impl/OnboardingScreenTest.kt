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
package com.common.oops.feature.onboarding.impl

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.feature.onboarding.impl.components.steps.BlockAdsStepContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnboardingScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun welcomeCta_respondsImmediatelyWithoutEntranceLockout() {
        val context = RuntimeEnvironment.getApplication()
        var advanced = false
        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            OopsTheme {
                OnboardingScreen(
                    uiState = OnboardingUiState.Ready(currentStep = OnboardingStep.WELCOME),
                    onStepSelected = {},
                    onAdvanceStep = { advanced = true },
                    onNavigateBackStep = { false },
                    onToggleBlockAds = {},
                    onSetDefaultClicked = {},
                    onSkipOnboarding = {},
                )
            }
        }

        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.feature_onboarding_impl_lets_go))
            .assertIsDisplayed()
            .performClick()

        assertTrue(advanced)
    }

    @Test
    fun blockAdsStep_preservesToggleStateAcrossStateRestoration() {
        val context = RuntimeEnvironment.getApplication()
        val restorationTester = StateRestorationTester(composeTestRule)
        var blockAdsEnabled by mutableStateOf(true)

        restorationTester.setContent {
            OopsTheme {
                BlockAdsStepContent(
                    isSettledOnBlockAds = true,
                    blockAdsEnabled = blockAdsEnabled,
                    onToggleBlockAds = { blockAdsEnabled = it },
                    animationsEnabled = false,
                )
            }
        }

        composeTestRule.onNodeWithText(context.getString(R.string.feature_onboarding_impl_block_ads_switch_label))
            .assertIsDisplayed()
        composeTestRule.onNode(isToggleable()).assertIsOn()

        composeTestRule.onNode(isToggleable()).performClick()
        composeTestRule.onNode(isToggleable()).assertIsOff()

        restorationTester.emulateSavedInstanceStateRestore()

        composeTestRule.onNode(isToggleable()).assertIsOff()
    }

    @Test
    fun compactAndLandscapeContainer_rendersAllFourStepsWithoutClipping() {
        val context = RuntimeEnvironment.getApplication()
        var uiState by mutableStateOf(OnboardingUiState.Ready(currentStep = OnboardingStep.WELCOME))

        composeTestRule.setContent {
            OopsTheme {
                Box(modifier = Modifier.size(width = 640.dp, height = 400.dp)) {
                    OnboardingScreen(
                        uiState = uiState,
                        onStepSelected = { step -> uiState = uiState.copy(currentStep = step) },
                        onAdvanceStep = {
                            val next = (uiState.currentStep.index + 1).coerceAtMost(OnboardingStep.SET_DEFAULT.index)
                            uiState = uiState.copy(currentStep = OnboardingStep.fromIndex(next))
                        },
                        onNavigateBackStep = { false },
                        onToggleBlockAds = { uiState = uiState.copy(blockAdsEnabled = it) },
                        onSetDefaultClicked = {},
                        onSkipOnboarding = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithContentDescription(context.getString(R.string.feature_onboarding_impl_lets_go))
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithText(context.getString(R.string.feature_onboarding_impl_highlights_cta))
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithText(context.getString(R.string.feature_onboarding_impl_next))
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithText(context.getString(R.string.feature_onboarding_impl_set_default))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.feature_onboarding_impl_skip))
            .assertIsDisplayed()
    }

    @Test
    fun backNavigation_stepsBackwardOnActiveStepsAndDisablesDuringCompletion() {
        var uiState by mutableStateOf(OnboardingUiState.Ready(currentStep = OnboardingStep.BLOCK_ADS))
        var backCalls = 0

        composeTestRule.setContent {
            OopsTheme {
                OnboardingScreen(
                    uiState = uiState,
                    onStepSelected = {},
                    onAdvanceStep = {},
                    onNavigateBackStep = {
                        backCalls++
                        val prev = (uiState.currentStep.index - 1).coerceAtLeast(0)
                        uiState = uiState.copy(currentStep = OnboardingStep.fromIndex(prev))
                        true
                    },
                    onToggleBlockAds = {},
                    onSetDefaultClicked = {},
                    onSkipOnboarding = {},
                )
            }
        }

        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
        composeTestRule.waitForIdle()
        assertEquals(1, backCalls)
        assertEquals(OnboardingStep.HIGHLIGHTS, uiState.currentStep)

        // When completing, back handler is disabled so completion cannot be unwound
        uiState = uiState.copy(isCompleting = true)
        composeTestRule.waitForIdle()
        assertEquals(false, uiState.isBackNavigationEnabled)
    }
}
