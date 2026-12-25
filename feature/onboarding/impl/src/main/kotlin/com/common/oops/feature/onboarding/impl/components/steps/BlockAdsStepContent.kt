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
package com.common.oops.feature.onboarding.impl.components.steps

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsOnboardingTheme
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.DevicePreviews
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.feature.onboarding.impl.OnboardingStep
import com.common.oops.feature.onboarding.impl.R
import com.common.oops.feature.onboarding.impl.components.OnboardingBackdrop
import com.common.oops.feature.onboarding.impl.components.OnboardingBottomBar
import com.common.oops.feature.onboarding.impl.components.OnboardingPhoneFrame
import com.common.oops.feature.onboarding.impl.components.OnboardingTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Step 3 (`BLOCK_ADS`): Shares the unified phone-frame header geometry,
 * hosts stationary pre-rendered webpage screenshots (noisy vs. ad-free) with a horizontal
 * wipe-reveal crop transition, a cached lower gradient scrim, and a tilted bottom slide-in entry
 * for the elevated `"Block ads"` switch card gated on settled pager transition.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BlockAdsStepContent(
    isSettledOnBlockAds: Boolean,
    blockAdsEnabled: Boolean,
    onToggleBlockAds: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    animationsEnabled: Boolean = rememberAreAnimationsEnabled(),
) {
    val isInspectionMode = LocalInspectionMode.current
    val settleImmediately = isInspectionMode || !animationsEnabled
    var hasRunEntryDemo by rememberSaveable { mutableStateOf(false) }
    var displayedSwitchOn by rememberSaveable {
        mutableStateOf(settleImmediately && blockAdsEnabled)
    }

    val cardEntryProgress = remember {
        Animatable(if (settleImmediately || hasRunEntryDemo) 1f else 0f)
    }
    val cardTiltDegrees = remember {
        Animatable(if (settleImmediately || hasRunEntryDemo) 0f else -4.5f)
    }
    val cleanRevealFraction = remember {
        Animatable(if ((settleImmediately || hasRunEntryDemo) && displayedSwitchOn) 1f else 0f)
    }
    val cardSpatialSpec = OopsMotion.expressive.defaultSpatialSpec<Float>()
    val revealEffectsSpec = OopsMotion.expressive.defaultEffectsSpec<Float>()

    LaunchedEffect(isSettledOnBlockAds, animationsEnabled) {
        if (isSettledOnBlockAds) {
            if (!hasRunEntryDemo) {
                hasRunEntryDemo = true
                if (animationsEnabled && !isInspectionMode) {
                    displayedSwitchOn = false
                    cleanRevealFraction.snapTo(0f)
                    cardEntryProgress.snapTo(0f)
                    cardTiltDegrees.snapTo(-4.5f)
                    // Rise up from the bottom immediately on arrival while tilted, then stabilize flat to 0 degrees
                    val riseJob = launch {
                        cardEntryProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = cardSpatialSpec,
                        )
                    }
                    val tiltJob = launch {
                        delay(30L)
                        cardTiltDegrees.animateTo(
                            targetValue = 0f,
                            animationSpec = cardSpatialSpec,
                        )
                    }
                    riseJob.join()
                    tiltJob.join()
                    if (blockAdsEnabled) {
                        delay(40L)
                        displayedSwitchOn = true
                    }
                } else {
                    cardEntryProgress.snapTo(1f)
                    cardTiltDegrees.snapTo(0f)
                    displayedSwitchOn = blockAdsEnabled
                    cleanRevealFraction.snapTo(if (blockAdsEnabled) 1f else 0f)
                }
            } else {
                cardEntryProgress.snapTo(1f)
                cardTiltDegrees.snapTo(0f)
            }
        }
    }

    LaunchedEffect(blockAdsEnabled, hasRunEntryDemo) {
        if (hasRunEntryDemo && cardEntryProgress.value >= 1f) {
            displayedSwitchOn = blockAdsEnabled
        }
    }

    LaunchedEffect(displayedSwitchOn, settleImmediately) {
        val target = if (displayedSwitchOn) 1f else 0f
        if (settleImmediately) {
            cleanRevealFraction.snapTo(target)
        } else {
            cleanRevealFraction.animateTo(
                targetValue = target,
                animationSpec = revealEffectsSpec,
            )
        }
    }

    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val windowHeightDp = if (containerHeightPx > 0) {
        with(density) { containerHeightPx.toDp() }
    } else {
        LocalConfiguration.current.screenHeightDp.dp
    }
    val isCompactHeight = windowHeightDp < OnboardingTokens.CompactHeightBreakpoint

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (!isCompactHeight) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = OnboardingTokens.ScreenHorizontalPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(OnboardingTokens.HEADER_WEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    BlockAdsHeadline()
                }

                BlockAdsPhoneShowcase(
                    displayedSwitchOn = displayedSwitchOn,
                    isInspectionMode = isInspectionMode,
                    cleanRevealFractionProvider = { cleanRevealFraction.value },
                    modifier = Modifier
                        .weight(OnboardingTokens.PHONE_FRAME_WEIGHT)
                        .fillMaxWidth()
                        .padding(horizontal = OnboardingTokens.PhoneFrameHorizontalInset),
                )
            }

            BlockAdsToggleCard(
                checked = displayedSwitchOn,
                onToggle = { next ->
                    displayedSwitchOn = next
                    onToggleBlockAds(next)
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 560.dp)
                    .navigationBarsPadding()
                    .padding(horizontal = OnboardingTokens.BlockAdsCardHorizontalMargin)
                    .padding(bottom = OnboardingTokens.BlockAdsCardBottomClearance)
                    .graphicsLayer {
                        val progress = cardEntryProgress.value
                        alpha = (progress * 1.4f).coerceIn(0f, 1f)
                        translationY = (1f - progress) * 240.dp.toPx()
                        rotationZ = cardTiltDegrees.value
                    },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = OnboardingTokens.ScreenHorizontalPadding)
                    .padding(top = 16.dp, bottom = OnboardingTokens.ContentBottomClearance),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BlockAdsHeadline()

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                ) {
                    BlockAdsPhoneShowcase(
                        displayedSwitchOn = displayedSwitchOn,
                        isInspectionMode = isInspectionMode,
                        cleanRevealFractionProvider = { cleanRevealFraction.value },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = OnboardingTokens.PhoneFrameHorizontalInset),
                    )
                    BlockAdsToggleCard(
                        checked = displayedSwitchOn,
                        onToggle = { next ->
                            displayedSwitchOn = next
                            onToggleBlockAds(next)
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = OnboardingTokens.BlockAdsCardHorizontalMargin, vertical = 12.dp)
                            .graphicsLayer {
                                val progress = cardEntryProgress.value
                                alpha = (progress * 1.4f).coerceIn(0f, 1f)
                                translationY = (1f - progress) * 240.dp.toPx()
                                rotationZ = cardTiltDegrees.value
                            },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BlockAdsHeadline(modifier: Modifier = Modifier) {
    val prefix = stringResource(R.string.feature_onboarding_impl_block_ads_prefix)
    val emphasis = stringResource(R.string.feature_onboarding_impl_block_ads_emphasis)
    val suffix = stringResource(R.string.feature_onboarding_impl_block_ads_suffix)
    val headline = remember(prefix, emphasis, suffix) {
        buildAnnotatedString {
            append(prefix)
            append('\n')
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(emphasis)
            }
            append(' ')
            append(suffix)
        }
    }
    Text(
        text = headline,
        style = MaterialTheme.typography.displaySmallEmphasized,
        color = OnboardingTokens.InkOceanNavy,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Composable
private fun BlockAdsPhoneShowcase(
    displayedSwitchOn: Boolean,
    isInspectionMode: Boolean,
    cleanRevealFractionProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    OnboardingPhoneFrame(
        darkStatusBar = false,
        statusBarBackgroundColor = Color.White,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White),
        ) {
            // Stationary noisy screenshot underneath (decoded asynchronously off Main thread)
            AsyncImage(
                model = R.drawable.feature_onboarding_impl_article_noisy,
                placeholder = if (isInspectionMode) {
                    painterResource(R.drawable.feature_onboarding_impl_article_noisy)
                } else {
                    null
                },
                contentDescription = if (displayedSwitchOn) {
                    null
                } else {
                    stringResource(R.string.feature_onboarding_impl_article_preview_noisy_cd)
                },
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )

            // Stationary clean screenshot revealed via horizontal clip/crop wipe
            AsyncImage(
                model = R.drawable.feature_onboarding_impl_article_clean,
                placeholder = if (isInspectionMode) {
                    painterResource(R.drawable.feature_onboarding_impl_article_clean)
                } else {
                    null
                },
                contentDescription = if (displayedSwitchOn) {
                    stringResource(R.string.feature_onboarding_impl_article_preview_clean_cd)
                } else {
                    null
                },
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val revealRight = size.width * cleanRevealFractionProvider()
                        if (revealRight > 0f) {
                            clipRect(
                                left = 0f,
                                top = 0f,
                                right = revealRight,
                                bottom = size.height,
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    },
            )

            // Soft lower scrim over the bottom of the webpage screenshot behind the floating toggle
            Spacer(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(OnboardingTokens.BlockAdsScrimHeight)
                    .drawWithCache {
                        val scrimBrush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.38f to OnboardingTokens.ToggleCardScrimTopMid,
                            0.72f to OnboardingTokens.ToggleCardScrimMid,
                            1f to OnboardingTokens.ToggleCardScrimBottom,
                        )
                        onDrawBehind {
                            drawRect(brush = scrimBrush)
                        }
                    },
            )
        }
    }
}

@Composable
private fun BlockAdsToggleCard(
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(OnboardingTokens.BlockAdsCardCornerRadius),
        color = OnboardingTokens.ToggleCardContainer,
        border = BorderStroke(width = 1.dp, color = OnboardingTokens.ToggleCardBorder),
        shadowElevation = 14.dp,
        onClick = { onToggle(!checked) },
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(OopsIcons.Block),
                contentDescription = null,
                tint = OnboardingTokens.InkToggleCard,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(R.string.feature_onboarding_impl_block_ads_switch_label),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = OnboardingTokens.InkToggleCard,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = checked,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = OnboardingTokens.ActionCobalt,
                    uncheckedThumbColor = OnboardingTokens.ToggleCardUncheckedThumb,
                    uncheckedTrackColor = OnboardingTokens.ToggleCardUncheckedTrack,
                ),
            )
        }
    }
}

@DevicePreviews
@ThemePreviews
@Composable
private fun BlockAdsStepContentCleanPreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                OnboardingBackdrop(pageOffsetProvider = { 2f })
                BlockAdsStepContent(
                    isSettledOnBlockAds = true,
                    blockAdsEnabled = true,
                    onToggleBlockAds = {},
                )
                OnboardingBottomBar(
                    currentStep = OnboardingStep.BLOCK_ADS,
                    isPrimaryCtaEnabled = true,
                    pageOffsetProvider = { 2f },
                    onPrimaryAction = {},
                    onSkip = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@ThemePreviews
@Composable
private fun BlockAdsStepContentNoisyPreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                OnboardingBackdrop(pageOffsetProvider = { 2f })
                BlockAdsStepContent(
                    isSettledOnBlockAds = true,
                    blockAdsEnabled = false,
                    onToggleBlockAds = {},
                )
                OnboardingBottomBar(
                    currentStep = OnboardingStep.BLOCK_ADS,
                    isPrimaryCtaEnabled = true,
                    pageOffsetProvider = { 2f },
                    onPrimaryAction = {},
                    onSkip = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}
