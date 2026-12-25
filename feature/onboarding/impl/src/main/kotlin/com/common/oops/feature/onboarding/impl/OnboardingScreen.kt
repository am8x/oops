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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.designsystem.theme.OopsOnboardingTheme
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.feature.onboarding.impl.components.OnboardingBackdrop
import com.common.oops.feature.onboarding.impl.components.OnboardingBottomBar
import com.common.oops.feature.onboarding.impl.components.steps.BlockAdsStepContent
import com.common.oops.feature.onboarding.impl.components.steps.HighlightsStepContent
import com.common.oops.feature.onboarding.impl.components.steps.SetDefaultStepContent
import com.common.oops.feature.onboarding.impl.components.steps.WelcomeStepContent

/**
 * Single unified 4-screen onboarding host coordinating the frosted/grainy gradient backdrop,
 * directional [HorizontalPager], [NavigationBackHandler] backward stepping, and shared [OnboardingBottomBar].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingScreen(
    uiState: OnboardingUiState.Ready,
    onStepSelected: (OnboardingStep) -> Unit,
    onAdvanceStep: () -> Unit,
    onNavigateBackStep: () -> Boolean,
    onToggleBlockAds: (Boolean) -> Unit,
    onSetDefaultClicked: () -> Unit,
    onSkipOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAreAnimationsEnabled()
    val pagerState = rememberPagerState(
        initialPage = uiState.currentStep.index,
        pageCount = { OnboardingStep.entries.size },
    )
    val pagerScrollSpec = OopsMotion.expressive.defaultSpatialSpec<Float>()

    LaunchedEffect(uiState.currentStep) {
        val targetPage = uiState.currentStep.index
        if (pagerState.currentPage != targetPage || pagerState.currentPageOffsetFraction != 0f) {
            if (animationsEnabled) {
                pagerState.animateScrollToPage(
                    page = targetPage,
                    animationSpec = pagerScrollSpec,
                )
            } else {
                pagerState.scrollToPage(targetPage)
            }
        }
    }

    val onboardingBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = onboardingBackState,
        isBackEnabled = uiState.isBackNavigationEnabled,
        onBackCompleted = { onNavigateBackStep() },
    )

    val pageOffsetProvider: () -> Float = remember(pagerState) {
        { pagerState.currentPage + pagerState.currentPageOffsetFraction }
    }
    val showBottomBar by remember(pagerState) {
        derivedStateOf {
            pagerState.currentPage > 0 || pagerState.currentPageOffsetFraction > 0.001f
        }
    }
    val isSettledOnBlockAds by remember(pagerState, uiState.currentStep) {
        derivedStateOf {
            uiState.currentStep == OnboardingStep.BLOCK_ADS &&
                pagerState.targetPage == OnboardingStep.BLOCK_ADS.index
        }
    }

    OopsOnboardingTheme {
        Box(modifier = modifier.fillMaxSize()) {
            OnboardingBackdrop(
                pageOffsetProvider = pageOffsetProvider,
                animationsEnabled = animationsEnabled,
            )

            HorizontalPager(
                state = pagerState,
                userScrollEnabled = false,
                beyondViewportPageCount = 0,
                modifier = Modifier.fillMaxSize(),
            ) { pageIndex ->
                when (OnboardingStep.fromIndex(pageIndex)) {
                    OnboardingStep.WELCOME -> WelcomeStepContent(
                        onPrimaryAction = onAdvanceStep,
                        animationsEnabled = animationsEnabled,
                    )

                    OnboardingStep.HIGHLIGHTS -> HighlightsStepContent()

                    OnboardingStep.BLOCK_ADS -> BlockAdsStepContent(
                        isSettledOnBlockAds = isSettledOnBlockAds,
                        blockAdsEnabled = uiState.blockAdsEnabled,
                        onToggleBlockAds = onToggleBlockAds,
                        animationsEnabled = animationsEnabled,
                    )

                    OnboardingStep.SET_DEFAULT -> SetDefaultStepContent()
                }
            }

            if (showBottomBar) {
                OnboardingBottomBar(
                    currentStep = uiState.currentStep,
                    isPrimaryCtaEnabled = uiState.isPrimaryCtaEnabled,
                    pageOffsetProvider = pageOffsetProvider,
                    onPrimaryAction = {
                        if (uiState.currentStep == OnboardingStep.SET_DEFAULT) {
                            onSetDefaultClicked()
                        } else {
                            onAdvanceStep()
                        }
                    },
                    onSkip = onSkipOnboarding,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun OnboardingScreenPreviewContent(state: OnboardingUiState.Ready) {
    OopsTheme {
        OnboardingScreen(
            uiState = state,
            onStepSelected = {},
            onAdvanceStep = {},
            onNavigateBackStep = { false },
            onToggleBlockAds = {},
            onSetDefaultClicked = {},
            onSkipOnboarding = {},
        )
    }
}

@ThemePreviews
@Composable
private fun OnboardingStep1WelcomePreview() {
    OnboardingScreenPreviewContent(
        state = OnboardingUiState.Ready(currentStep = OnboardingStep.WELCOME),
    )
}

@ThemePreviews
@Composable
private fun OnboardingStep2HighlightsPreview() {
    OnboardingScreenPreviewContent(
        state = OnboardingUiState.Ready(currentStep = OnboardingStep.HIGHLIGHTS),
    )
}

@ThemePreviews
@Composable
private fun OnboardingStep3BlockAdsPreview() {
    OnboardingScreenPreviewContent(
        state = OnboardingUiState.Ready(
            currentStep = OnboardingStep.BLOCK_ADS,
            blockAdsEnabled = true,
        ),
    )
}

@ThemePreviews
@Composable
private fun OnboardingStep4SetDefaultPreview() {
    OnboardingScreenPreviewContent(
        state = OnboardingUiState.Ready(currentStep = OnboardingStep.SET_DEFAULT),
    )
}
