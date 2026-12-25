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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsOnboardingTheme
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.DevicePreviews
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import com.common.oops.feature.onboarding.impl.R
import com.common.oops.feature.onboarding.impl.components.OnboardingBackdrop
import com.common.oops.feature.onboarding.impl.components.OnboardingTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WELCOME_BUTTON_DELAY_MS = 60L
private const val WELCOME_HEADLINE_START_SCALE = 1.24f
private val WelcomeHeadlineStartOffset = 22.dp
private val WelcomeButtonStartOffset = 14.dp
private val WelcomeHeadlineOpticalAlignment = BiasAlignment(0f, -0.06f)

/**
 * Step 1 (`WELCOME`): Minimal centered Twilight Lavender hero without the shared bottom bar.
 *
 * Places the `Instrument Serif` headline (*"Turn the / web down."*) at optical center with
 * the frosted-lavender forward-arrow CTA directly beneath it, preserving immediate tap
 * responsiveness from the first frame.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WelcomeStepContent(
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier,
    animationsEnabled: Boolean = rememberAreAnimationsEnabled(),
) {
    val isInspectionMode = LocalInspectionMode.current
    val shouldAnimate = animationsEnabled && !isInspectionMode

    var hasPlayedIntro by rememberSaveable { mutableStateOf(false) }
    val skipToSettled = !shouldAnimate || hasPlayedIntro

    val introProgress = remember {
        Animatable(if (skipToSettled) 1f else 0f)
    }
    val buttonProgress = remember {
        Animatable(if (skipToSettled) 1f else 0f)
    }

    val introEffectsSpec = OopsMotion.expressive.slowEffectsSpec<Float>()
    val buttonEffectsSpec = OopsMotion.expressive.defaultEffectsSpec<Float>()

    LaunchedEffect(skipToSettled) {
        if (skipToSettled) {
            introProgress.snapTo(1f)
            buttonProgress.snapTo(1f)
            return@LaunchedEffect
        }
        coroutineScope {
            launch {
                introProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = introEffectsSpec,
                )
            }
            launch {
                delay(WELCOME_BUTTON_DELAY_MS)
                buttonProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = buttonEffectsSpec,
                )
            }
        }
        hasPlayedIntro = true
    }

    val lineOne = stringResource(R.string.feature_onboarding_impl_welcome_line_one)
    val lineTwoPrefix = stringResource(R.string.feature_onboarding_impl_welcome_want)
    val emphasisWord = stringResource(R.string.feature_onboarding_impl_welcome_emphasis)

    val headline = remember(lineOne, lineTwoPrefix, emphasisWord) {
        buildAnnotatedString {
            append(lineOne)
            append('\n')
            append(lineTwoPrefix)
            append(' ')
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(emphasisWord)
            }
        }
    }

    val headlineStyle = MaterialTheme.typography.displayLargeEmphasized.copy(
        fontSize = 68.sp,
        lineHeight = 72.sp,
        letterSpacing = (-0.75).sp,
        shadow = Shadow(
            color = OnboardingTokens.WelcomeHeadlineShadow.copy(alpha = 0.18f),
            offset = Offset(0f, 4f),
            blurRadius = 16f,
        ),
    )
    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val windowHeightDp = if (containerHeightPx > 0) {
        with(density) { containerHeightPx.toDp() }
    } else {
        LocalConfiguration.current.screenHeightDp.dp
    }
    val buttonHeight = ButtonDefaults.MediumContainerHeight

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = OnboardingTokens.ScreenHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        if (windowHeightDp >= OnboardingTokens.CompactHeightBreakpoint) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp),
            ) {
                Column(
                    modifier = Modifier
                        .align(WelcomeHeadlineOpticalAlignment)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(OnboardingTokens.WelcomeHeadlineToButtonGap),
                ) {
                    Text(
                        text = headline,
                        style = headlineStyle,
                        color = OnboardingTokens.PastelSurfaceBase,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.graphicsLayer {
                            val progress = introProgress.value
                            val scale = lerp(WELCOME_HEADLINE_START_SCALE, 1f, progress)
                            alpha = lerp(0.18f, 1f, progress)
                            scaleX = scale
                            scaleY = scale
                            translationY = WelcomeHeadlineStartOffset.toPx() * (1f - progress)
                        },
                    )

                    WelcomePrimaryButton(
                        onClick = onPrimaryAction,
                        modifier = Modifier
                            .heightIn(min = buttonHeight)
                            .graphicsLayer {
                                val progress = buttonProgress.value
                                val scale = lerp(0.95f, 1f, progress)
                                alpha = progress
                                scaleX = scale
                                scaleY = scale
                                translationY = WelcomeButtonStartOffset.toPx() * (1f - progress)
                            },
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = OnboardingTokens.WelcomeCompactSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(
                    OnboardingTokens.WelcomeCompactSpacing,
                    Alignment.CenterVertically,
                ),
            ) {
                Text(
                    text = headline,
                    style = headlineStyle,
                    color = OnboardingTokens.PastelSurfaceBase,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                WelcomePrimaryButton(
                    onClick = onPrimaryAction,
                    modifier = Modifier.heightIn(min = buttonHeight),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WelcomePrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttonHeight = ButtonDefaults.MediumContainerHeight
    val buttonShapes = ButtonDefaults.shapesFor(buttonHeight)
    Button(
        onClick = onClick,
        shapes = buttonShapes,
        colors = ButtonDefaults.buttonColors(
            containerColor = OnboardingTokens.WelcomeButtonContainer,
            contentColor = OnboardingTokens.WelcomeButtonContent,
            disabledContainerColor = OnboardingTokens.WelcomeButtonContainer.copy(alpha = 0.45f),
            disabledContentColor = OnboardingTokens.WelcomeButtonContent.copy(alpha = 0.50f),
        ),
        border = BorderStroke(1.dp, OnboardingTokens.WelcomeButtonBorder),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 2.dp,
            pressedElevation = 0.dp,
        ),
        modifier = modifier,
        contentPadding = ButtonDefaults.contentPaddingFor(
            buttonHeight = buttonHeight,
            hasEndIcon = false,
        ),
    ) {
        Icon(
            painter = painterResource(OopsIcons.ArrowForward),
            contentDescription = stringResource(R.string.feature_onboarding_impl_lets_go),
            modifier = Modifier.size(ButtonDefaults.iconSizeFor(buttonHeight)),
        )
    }
}

@DevicePreviews
@ThemePreviews
@Composable
private fun WelcomeStepContentPreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                OnboardingBackdrop(pageOffsetProvider = { 0f })
                WelcomeStepContent(onPrimaryAction = {})
            }
        }
    }
}
