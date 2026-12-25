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
package com.common.oops.core.ui.search

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.data.ActiveBangSelection
import com.common.oops.core.model.data.BangCategory
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.R

private enum class CorePillTrailingMode {
    PAGE_ACTIONS,
    CLEAR,
    IDLE_ACTIONS,
    NONE,
}

/**
 * Shared pill-shaped search and address input bar backed by Material 3 Expressive's state-based
 * filled [TextField] with [CircleShape] and [TextFieldDefaults.tonalColors].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OopsSearchInputPill(
    state: TextFieldState,
    isPrivate: Boolean,
    canTogglePrivate: Boolean,
    focusRequester: FocusRequester,
    onClearQuery: () -> Unit,
    onTogglePrivateMode: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnlyOverride: Boolean = false,
    isEditing: Boolean = true,
    pageActions: OopsPageOptionsPillActions? = null,
    isVoiceInPill: Boolean = false,
    isVoiceProcessing: Boolean = false,
    voiceActionButton: (@Composable () -> Unit)? = null,
    voiceOverlay: (@Composable () -> Unit)? = null,
    activeBang: ActiveBangSelection? = null,
    onClearActiveBang: () -> Unit = {},
    containerColorOverride: Color? = null,
    trailingActionAlphaProvider: () -> Float = { 1f },
    pageActionsRevealAlphaProvider: () -> Float = { 1f },
    completionInput: String = "",
    completionSuffix: String = "",
) {
    val rawContainerColor = if (isPrivate) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        MaterialTheme.colorScheme.surfaceBright
    }
    val pillContainerColor = containerColorOverride ?: rawContainerColor
    val pillContentColor = MaterialTheme.colorScheme.onSurface

    val showPageActions = pageActions != null && !isEditing
    val voiceActive = !showPageActions && isVoiceInPill
    val motionScheme = OopsMotion.expressive
    val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()
    val fastSpatialFloatSpec = motionScheme.fastSpatialSpec<Float>()
    val fastSpatialIntSizeSpec = motionScheme.fastSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val idleContentAlphaState = animateFloatAsState(
        targetValue = if (voiceActive) 0f else 1f,
        animationSpec = fastEffectsSpec,
        label = "SearchInputPillIdleContentAlpha",
    )

    val cursorColor = if (voiceActive || readOnlyOverride) Color.Transparent else MaterialTheme.colorScheme.primary
    val baseTonalColors = TextFieldDefaults.tonalColors()
    val defaultColors = remember(baseTonalColors, pillContentColor, cursorColor) {
        baseTonalColors.copy(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedTextColor = pillContentColor,
            unfocusedTextColor = pillContentColor,
            focusedPlaceholderColor = pillContentColor,
            unfocusedPlaceholderColor = pillContentColor,
            cursorColor = cursorColor,
            focusedLeadingIconColor = pillContentColor,
            unfocusedLeadingIconColor = pillContentColor,
            focusedTrailingIconColor = pillContentColor,
            unfocusedTrailingIconColor = pillContentColor,
        )
    }
    val hasText by remember(state) {
        derivedStateOf { state.text.isNotEmpty() }
    }
    // Avoid reading idleContentAlphaState.value in composition (which recomposes the whole TextField
    // and allocates TextFieldColors.copy every animation frame). Snap text color cleanly to hidden
    // when voice capture owns the pill; placeholder still fades smoothly in graphicsLayer.
    val colors = remember(defaultColors, pillContentColor, voiceActive, hasText) {
        if (voiceActive && hasText) {
            defaultColors.copy(
                focusedTextColor = Color.Transparent,
                unfocusedTextColor = Color.Transparent,
            )
        } else {
            defaultColors
        }
    }

    val interactionSource = remember { MutableInteractionSource() }
    val bodyLargeStyle = MaterialTheme.typography.bodyLarge
    val textFieldTextStyle = remember(bodyLargeStyle, showPageActions) {
        bodyLargeStyle.copy(
            textAlign = if (showPageActions) TextAlign.Center else TextAlign.Start,
        )
    }
    val keyboardOptions = remember {
        KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
        )
    }
    val completionSuffixColor = MaterialTheme.colorScheme.outline
    val completionOutputTransformation = remember(completionInput, completionSuffix, completionSuffixColor) {
        if (completionSuffix.isEmpty()) {
            null
        } else {
            OutputTransformation {
                val bufferText = asCharSequence().toString()
                if (
                    completionInput.isNotEmpty() &&
                    bufferText == completionInput &&
                    length == completionInput.length
                ) {
                    val suffixStart = length
                    append(completionSuffix)
                    addStyle(SpanStyle(color = completionSuffixColor), suffixStart, length)
                }
            }
        }
    }

    LaunchedEffect(showPageActions, pageActions) {
        if (showPageActions) {
            interactionSource.interactions.collect { interaction ->
                if (interaction is PressInteraction.Release) {
                    pageActions.onEnterEditMode()
                }
            }
        }
    }

    val trailingMode = when {
        showPageActions -> CorePillTrailingMode.PAGE_ACTIONS
        voiceActive -> CorePillTrailingMode.IDLE_ACTIONS
        hasText || activeBang != null -> CorePillTrailingMode.CLEAR
        canTogglePrivate || voiceActionButton != null -> CorePillTrailingMode.IDLE_ACTIONS
        else -> CorePillTrailingMode.NONE
    }
    val hasTrailingSlot = pageActions != null ||
        voiceActive ||
        hasText ||
        activeBang != null ||
        canTogglePrivate ||
        voiceActionButton != null

    val leadingSlot: (@Composable () -> Unit)? = when {
        showPageActions -> {
            {
                CorePillPageActionRow(
                    alphaProvider = pageActionsRevealAlphaProvider,
                    contentPadding = PaddingValues(
                        start = PageActionsOuterPadding,
                        end = PageActionsInnerPadding,
                    ),
                ) {
                    CorePillActionIconButton(
                        icon = OopsIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.core_ui_back),
                        enabled = pageActions!!.canGoBack,
                        onClick = pageActions.onGoBack,
                    )
                    CorePillActionIconButton(
                        icon = OopsIcons.ChevronRight,
                        contentDescription = stringResource(R.string.core_ui_forward),
                        enabled = pageActions.canGoForward,
                        onClick = pageActions.onGoForward,
                    )
                }
            }
        }

        !showPageActions && !voiceActive && activeBang != null -> {
            {
                ActiveBangFaviconIndicator(
                    activeBang = activeBang,
                    onClick = onClearActiveBang,
                    modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                )
            }
        }

        else -> null
    }

    val pillContainerModifier = if (isEditing) {
        modifier
            .fillMaxWidth()
            .background(pillContainerColor, CircleShape)
    } else {
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(pillContainerColor)
    }
    Box(
        modifier = pillContainerModifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        SearchPillLoadingGlowEffect(
            isLoading = !showPageActions && isVoiceProcessing,
            isPrivate = isPrivate,
            modifier = Modifier.matchParentSize(),
        )

        TextField(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (
                        !voiceActive &&
                        activeBang != null &&
                        state.text.isEmpty() &&
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.Backspace
                    ) {
                        onClearActiveBang()
                        true
                    } else {
                        false
                    }
                },
            enabled = enabled,
            readOnly = showPageActions || voiceActive || readOnlyOverride,
            textStyle = textFieldTextStyle,
            placeholder = {
                val placeholderText = when {
                    activeBang != null && activeBang.category == BangCategory.AI ->
                        stringResource(R.string.core_ui_bang_placeholder_ask, activeBang.siteName)

                    activeBang != null ->
                        stringResource(R.string.core_ui_bang_placeholder_search, activeBang.siteName)

                    else -> stringResource(R.string.core_ui_address_bar_placeholder)
                }
                Text(
                    text = placeholderText,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = if (showPageActions) TextAlign.Center else TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = (if (showPageActions) Modifier.fillMaxWidth() else Modifier)
                        .graphicsLayer { alpha = idleContentAlphaState.value },
                )
            },
            leadingIcon = leadingSlot,
            trailingIcon = if (hasTrailingSlot) {
                {
                    if (showPageActions) {
                        CorePillPageActionRow(
                            alphaProvider = pageActionsRevealAlphaProvider,
                            contentPadding = PaddingValues(
                                start = PageActionsInnerPadding,
                                end = PageActionsOuterPadding,
                            ),
                        ) {
                            CorePillActionIconButton(
                                icon = OopsIcons.Link2,
                                contentDescription = stringResource(R.string.core_ui_copy_link),
                                enabled = pageActions!!.canCopyAndReload,
                                onClick = pageActions.onCopyLink,
                            )
                            CorePillActionIconButton(
                                icon = if (pageActions.isLoading) {
                                    OopsIcons.Close
                                } else {
                                    OopsIcons.Refresh
                                },
                                contentDescription = stringResource(
                                    if (pageActions.isLoading) {
                                        R.string.core_ui_stop
                                    } else {
                                        R.string.core_ui_reload
                                    },
                                ),
                                enabled = pageActions.canCopyAndReload,
                                onClick = pageActions.onReloadOrStop,
                            )
                        }
                    } else {
                        AnimatedContent(
                            targetState = trailingMode,
                            transitionSpec = {
                                if (initialState == CorePillTrailingMode.PAGE_ACTIONS) {
                                    EnterTransition.None.togetherWith(ExitTransition.None)
                                } else {
                                    (
                                        fadeIn(animationSpec = fastEffectsSpec) +
                                            scaleIn(
                                                initialScale = 0.8f,
                                                animationSpec = fastSpatialFloatSpec,
                                            )
                                        ).togetherWith(
                                        fadeOut(animationSpec = fastEffectsSpec) +
                                            scaleOut(
                                                targetScale = 0.8f,
                                                animationSpec = fastSpatialFloatSpec,
                                            ),
                                    )
                                }
                            },
                            contentAlignment = Alignment.Center,
                            label = "SearchInputPillTrailingAction",
                        ) { mode ->
                            when (mode) {
                                CorePillTrailingMode.PAGE_ACTIONS -> Unit

                                CorePillTrailingMode.CLEAR -> {
                                    IconButton(
                                        onClick = onClearQuery,
                                        modifier = Modifier
                                            .morphReveal(trailingActionAlphaProvider)
                                            .padding(end = 4.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(OopsIcons.CancelFilled),
                                            contentDescription = stringResource(R.string.core_ui_clear_input),
                                        )
                                    }
                                }

                                CorePillTrailingMode.IDLE_ACTIONS -> {
                                    Row(
                                        modifier = Modifier
                                            .morphReveal(trailingActionAlphaProvider)
                                            .padding(end = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        voiceActionButton?.invoke()

                                        AnimatedVisibility(
                                            visible = canTogglePrivate && !voiceActive,
                                            enter = fadeIn(fastEffectsSpec) +
                                                expandHorizontally(fastSpatialIntSizeSpec),
                                            exit = fadeOut(fastEffectsSpec) +
                                                shrinkHorizontally(fastSpatialIntSizeSpec),
                                        ) {
                                            val toggleIcon = if (isPrivate) {
                                                OopsIcons.EyesFilled
                                            } else {
                                                OopsIcons.Eyes
                                            }
                                            val toggleDescription = stringResource(
                                                if (isPrivate) {
                                                    R.string.core_ui_private_toggle_on
                                                } else {
                                                    R.string.core_ui_private_toggle_off
                                                },
                                            )

                                            val haptic = LocalHapticFeedback.current
                                            IconToggleButton(
                                                checked = isPrivate,
                                                onCheckedChange = { checked ->
                                                    haptic.performHapticFeedback(
                                                        if (checked) {
                                                            HapticFeedbackType.ToggleOn
                                                        } else {
                                                            HapticFeedbackType.ToggleOff
                                                        },
                                                    )
                                                    onTogglePrivateMode()
                                                },
                                                colors = IconButtonDefaults.iconToggleButtonColors(
                                                    containerColor = Color.Transparent,
                                                    contentColor = pillContentColor,
                                                    checkedContainerColor = Color.Transparent,
                                                    checkedContentColor = pillContentColor,
                                                ),
                                            ) {
                                                Icon(
                                                    painter = painterResource(toggleIcon),
                                                    contentDescription = toggleDescription,
                                                )
                                            }
                                        }
                                    }
                                }

                                CorePillTrailingMode.NONE -> Unit
                            }
                        }
                    }
                }
            } else {
                null
            },
            keyboardOptions = keyboardOptions,
            onKeyboardAction = { onSubmit() },
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = completionOutputTransformation,
            interactionSource = interactionSource,
            shape = CircleShape,
            colors = colors,
        )

        voiceOverlay?.invoke()
    }
}

@ThemePreviews
@Composable
private fun OopsSearchInputPillPreview() {
    OopsTheme {
        OopsSearchInputPill(
            state = rememberTextFieldState(),
            isPrivate = false,
            canTogglePrivate = true,
            focusRequester = remember { FocusRequester() },
            onClearQuery = {},
            onTogglePrivateMode = {},
            onSubmit = {},
        )
    }
}
