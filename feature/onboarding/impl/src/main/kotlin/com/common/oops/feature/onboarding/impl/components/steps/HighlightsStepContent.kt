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

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsOnboardingTheme
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.DevicePreviews
import com.common.oops.feature.onboarding.impl.OnboardingStep
import com.common.oops.feature.onboarding.impl.R
import com.common.oops.feature.onboarding.impl.components.OnboardingBackdrop
import com.common.oops.feature.onboarding.impl.components.OnboardingBottomBar
import com.common.oops.feature.onboarding.impl.components.OnboardingTokens

private data class HighlightFeatureRow(
    @param:DrawableRes val icon: Int,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descRes: Int,
    val badgeContainerColor: Color,
    val badgeContentColor: Color = Color.White,
)

private val HighlightRows = listOf(
    HighlightFeatureRow(
        icon = OopsIcons.BackHand,
        titleRes = R.string.feature_onboarding_impl_highlight_privacy_title,
        descRes = R.string.feature_onboarding_impl_highlight_privacy_desc,
        badgeContainerColor = OnboardingTokens.BadgePrivacyRose,
    ),
    HighlightFeatureRow(
        icon = OopsIcons.Mop,
        titleRes = R.string.feature_onboarding_impl_highlight_archive_title,
        descRes = R.string.feature_onboarding_impl_highlight_archive_desc,
        badgeContainerColor = OnboardingTokens.BadgeExtensionsPlum,
    ),
    HighlightFeatureRow(
        icon = OopsIcons.Bolt,
        titleRes = R.string.feature_onboarding_impl_highlight_bangs_title,
        descRes = R.string.feature_onboarding_impl_highlight_bangs_desc,
        badgeContainerColor = OnboardingTokens.BadgeBangsCobalt,
    ),
    HighlightFeatureRow(
        icon = OopsIcons.SwipeVertical,
        titleRes = R.string.feature_onboarding_impl_highlight_navigate_title,
        descRes = R.string.feature_onboarding_impl_highlight_navigate_desc,
        badgeContainerColor = OnboardingTokens.BadgeNavigateCerulean,
    ),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun rememberHighlightSegmentedShapes(count: Int): List<ListItemShapes> {
    val baseShapesList = List(count) { index ->
        ListItemDefaults.segmentedShapes(index = index, count = count)
    }
    return remember(baseShapesList) {
        val outerCorner = OnboardingTokens.HighlightCardOuterCorner
        val innerCorner = OnboardingTokens.HighlightCardInnerCorner
        baseShapesList.mapIndexed { index, baseShapes ->
            val baseCornerShape = baseShapes.shape as? CornerBasedShape ?: return@mapIndexed baseShapes
            val resolvedShape = when {
                count <= 1 -> baseCornerShape.copy(all = outerCorner)

                index == 0 -> baseCornerShape.copy(
                    topStart = outerCorner,
                    topEnd = outerCorner,
                    bottomStart = innerCorner,
                    bottomEnd = innerCorner,
                )

                index == count - 1 -> baseCornerShape.copy(
                    topStart = innerCorner,
                    topEnd = innerCorner,
                    bottomStart = outerCorner,
                    bottomEnd = outerCorner,
                )

                else -> baseCornerShape.copy(all = innerCorner)
            }
            baseShapes.copy(shape = resolvedShape)
        }
    }
}

/**
 * Step 2 (`HIGHLIGHTS`): Centered `"Oops minds its own business."` headline with italic emphasis
 * and pearl-lavender-tinted [SegmentedListItem] card stack matching Step 2's bottom bar container.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HighlightsStepContent(
    modifier: Modifier = Modifier,
) {
    val itemColors = ListItemDefaults.segmentedColors(
        containerColor = OnboardingTokens.HighlightCardContainer,
        contentColor = OnboardingTokens.InkCardPrimary,
        supportingContentColor = OnboardingTokens.InkCardSecondary,
        leadingContentColor = OnboardingTokens.InkCardPrimary,
        trailingContentColor = OnboardingTokens.InkCardSecondary,
    )
    val prefix = stringResource(R.string.feature_onboarding_impl_highlights_prefix)
    val lineTwoPrefix = stringResource(R.string.feature_onboarding_impl_highlights_line_two_prefix)
    val emphasis = stringResource(R.string.feature_onboarding_impl_highlights_emphasis)
    val headline = remember(prefix, lineTwoPrefix, emphasis) {
        buildAnnotatedString {
            append(prefix)
            append('\n')
            append(lineTwoPrefix)
            append(' ')
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(emphasis)
            }
        }
    }

    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val windowHeightDp = if (containerHeightPx > 0) {
        with(density) { containerHeightPx.toDp() }
    } else {
        LocalConfiguration.current.screenHeightDp.dp
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (windowHeightDp >= OnboardingTokens.CompactHeightBreakpoint) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = OnboardingTokens.ScreenHorizontalPadding)
                    .padding(top = 16.dp, bottom = OnboardingTokens.ContentBottomClearance),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.weight(0.80f))

                Text(
                    text = headline,
                    style = MaterialTheme.typography.displaySmallEmphasized,
                    color = OnboardingTokens.InkDeepPlum,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(OnboardingTokens.HighlightsHeadlineGap))
                Spacer(modifier = Modifier.weight(0.40f))

                HighlightCardsStack(itemColors = itemColors)

                Spacer(modifier = Modifier.weight(1.0f))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = OnboardingTokens.ScreenHorizontalPadding)
                    .padding(top = 24.dp, bottom = OnboardingTokens.ContentBottomClearance),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(OnboardingTokens.HighlightsCompactSpacing),
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.displaySmallEmphasized,
                    color = OnboardingTokens.InkDeepPlum,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                HighlightCardsStack(itemColors = itemColors)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HighlightCardsStack(
    itemColors: ListItemColors,
    modifier: Modifier = Modifier,
) {
    val shapes = rememberHighlightSegmentedShapes(count = HighlightRows.size)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        HighlightRows.forEachIndexed { index, row ->
            SegmentedListItem(
                shapes = shapes[index],
                colors = itemColors,
                contentPadding = OnboardingTokens.HighlightCardContentPadding,
                leadingContent = {
                    Box(
                        modifier = Modifier
                            .size(OnboardingTokens.HighlightBadgeSize)
                            .clip(CircleShape)
                            .background(row.badgeContainerColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(row.icon),
                            contentDescription = null,
                            tint = row.badgeContentColor,
                            modifier = Modifier.size(OnboardingTokens.HighlightBadgeIconSize),
                        )
                    }
                },
                supportingContent = {
                    Text(
                        text = stringResource(row.descRes),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
            ) {
                Text(
                    text = stringResource(row.titleRes),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@DevicePreviews
@ThemePreviews
@Composable
private fun HighlightsStepContentPreview() {
    OopsTheme {
        OopsOnboardingTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                OnboardingBackdrop(pageOffsetProvider = { 1f })
                HighlightsStepContent()
                OnboardingBottomBar(
                    currentStep = OnboardingStep.HIGHLIGHTS,
                    isPrimaryCtaEnabled = true,
                    pageOffsetProvider = { 1f },
                    onPrimaryAction = {},
                    onSkip = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}
