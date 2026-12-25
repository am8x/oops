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
package com.common.oops.feature.browser.impl.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.FindInPageState
import com.common.oops.core.ui.OopsPreviewParameterData
import com.common.oops.feature.browser.impl.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Floating expressive Find-in-Page bar with a pill search field, trailing match navigation
 * buttons, and a matching circular dismiss button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun FindInPageBar(
    state: FindInPageState,
    onQueryChanged: (String) -> Unit,
    onFindPrevious: () -> Unit,
    onFindNext: () -> Unit,
    onClose: () -> Unit,
    onCloseFromImeHide: () -> Unit = onClose,
    modifier: Modifier = Modifier,
) {
    val textFieldState = rememberTextFieldState(initialText = state.query)
    val focusRequester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isImeVisible = WindowInsets.isImeVisible
    var hasShownIme by remember { mutableStateOf(false) }
    var isFieldFocused by remember { mutableStateOf(false) }

    LaunchedEffect(windowInfo, keyboardController) {
        snapshotFlow { windowInfo.isWindowFocused }
            .first { it }
        focusRequester.requestFocus()
        delay(50)
        keyboardController?.show()
    }

    LaunchedEffect(isFieldFocused, isImeVisible, keyboardController) {
        if (isFieldFocused && !isImeVisible && !hasShownIme) {
            delay(50)
            keyboardController?.show()
        }
    }

    LaunchedEffect(isImeVisible) {
        if (isImeVisible) {
            hasShownIme = true
        } else if (hasShownIme) {
            onCloseFromImeHide()
        }
    }

    LaunchedEffect(state.query) {
        if (textFieldState.text.toString() != state.query) {
            textFieldState.setTextAndPlaceCursorAtEnd(state.query)
        }
    }

    val currentQuery by rememberUpdatedState(state.query)
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { query ->
                if (query != currentQuery) {
                    onQueryChanged(query)
                }
            }
    }

    val contentColor = MaterialTheme.colorScheme.onSurface
    val subtleContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        focusedBorderColor = Color.Transparent,
        unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent,
        focusedTextColor = contentColor,
        unfocusedTextColor = contentColor,
        focusedPlaceholderColor = subtleContentColor,
        unfocusedPlaceholderColor = subtleContentColor,
        cursorColor = primaryColor,
    )
    val status = FindInPageStatusFormatter.format(state)
    val statusText = when (status) {
        FindInPageStatus.None -> null

        FindInPageStatus.NoMatches -> stringResource(R.string.feature_browser_impl_find_no_matches)

        is FindInPageStatus.Matches -> stringResource(
            R.string.feature_browser_impl_find_match_count,
            status.current,
            status.total,
        )
    }
    val statusDescription = when (status) {
        FindInPageStatus.None -> null

        FindInPageStatus.NoMatches -> stringResource(
            R.string.feature_browser_impl_find_no_matches_description,
        )

        is FindInPageStatus.Matches -> stringResource(
            R.string.feature_browser_impl_find_match_count_description,
            status.current,
            status.total,
        )
    }
    val isMatchNavigationEnabled = status is FindInPageStatus.Matches

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier.weight(1f),
        ) {
            OutlinedTextField(
                state = textFieldState,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        isFieldFocused = focusState.isFocused
                    },
                lineLimits = TextFieldLineLimits.SingleLine,
                shape = CircleShape,
                colors = textFieldColors,
                labelPosition = TextFieldLabelPosition.Inside(),
                placeholder = {
                    Text(text = stringResource(R.string.feature_browser_impl_find_placeholder))
                },
                trailingIcon = {
                    Row(
                        modifier = Modifier.padding(end = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (statusText != null && statusDescription != null) {
                            Text(
                                text = statusText,
                                modifier = Modifier.clearAndSetSemantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = statusDescription
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = subtleContentColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        FindNavigationIconButton(
                            icon = OopsIcons.ChevronUp,
                            contentDescription = stringResource(R.string.feature_browser_impl_find_previous),
                            enabled = isMatchNavigationEnabled,
                            onClick = onFindPrevious,
                        )
                        FindNavigationIconButton(
                            icon = OopsIcons.ChevronDown,
                            contentDescription = stringResource(R.string.feature_browser_impl_find_next),
                            enabled = isMatchNavigationEnabled,
                            onClick = onFindNext,
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { onFindNext() },
                textStyle = MaterialTheme.typography.bodyLarge,
            )
        }

        val closeButtonSize = IconButtonDefaults.mediumContainerSize(
            IconButtonDefaults.IconButtonWidthOption.Uniform,
        )
        Surface(
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier.size(closeButtonSize),
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(closeButtonSize),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = contentColor,
                ),
            ) {
                Icon(
                    painter = painterResource(OopsIcons.Close),
                    contentDescription = stringResource(R.string.feature_browser_impl_find_close),
                    modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FindNavigationIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(
            IconButtonDefaults.extraSmallContainerSize(
                IconButtonDefaults.IconButtonWidthOption.Uniform,
            ),
        ),
        shape = IconButtonDefaults.smallRoundShape,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(IconButtonDefaults.smallIconSize),
        )
    }
}

internal class FindInPagePreviewParameterProvider : PreviewParameterProvider<FindInPageState> {
    override val values: Sequence<FindInPageState> =
        OopsPreviewParameterData.sampleFindInPageStates.filter { it.isActive }.asSequence()
}

@ThemePreviews
@Composable
private fun FindInPageBarPreview(
    @PreviewParameter(FindInPagePreviewParameterProvider::class)
    state: FindInPageState,
) {
    OopsTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF3E6B89),
                            Color(0xFF9C6B43),
                        ),
                    ),
                ),
        ) {
            FindInPageBar(
                state = state,
                onQueryChanged = {},
                onFindPrevious = {},
                onFindNext = {},
                onClose = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun FindInPageBarBlankQueryPreview() {
    OopsTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF3E6B89),
                            Color(0xFF9C6B43),
                        ),
                    ),
                ),
        ) {
            FindInPageBar(
                state = FindInPageState(isActive = true, query = ""),
                onQueryChanged = {},
                onFindPrevious = {},
                onFindNext = {},
                onClose = {},
            )
        }
    }
}
