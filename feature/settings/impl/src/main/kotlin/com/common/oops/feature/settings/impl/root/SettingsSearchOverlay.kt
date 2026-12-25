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
package com.common.oops.feature.settings.impl.root

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExpandedFullScreenContainedSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsBackground
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.ui.OopsEmptyStatePlaceholder
import com.common.oops.core.ui.OopsEmptyStateShape
import com.common.oops.core.ui.OopsMotion
import com.common.oops.feature.settings.impl.R
import com.common.oops.feature.settings.impl.components.SettingsSegmentedContentPadding
import com.common.oops.feature.settings.impl.components.settingsLazyListContentPadding
import com.common.oops.feature.settings.impl.components.settingsSegmentedColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsSearchBarWithOverlay(
    supportsDynamicColor: Boolean,
    onSearchAction: (SettingsSearchAction) -> Unit,
    modifier: Modifier = Modifier,
    searchBarState: SearchBarState = rememberContainedSearchBarState(),
    textFieldState: TextFieldState = rememberTextFieldState(),
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val coroutineScope = rememberCoroutineScope()
    val searchBarColors = SearchBarDefaults.containedColors(state = searchBarState)
    LaunchedEffect(searchBarState.currentValue) {
        if (searchBarState.currentValue == SearchBarValue.Collapsed && textFieldState.text.isNotEmpty()) {
            textFieldState.clearText()
        }
    }
    val availability = remember(supportsDynamicColor) {
        SettingsAvailabilityContext(supportsDynamicColor = supportsDynamicColor)
    }
    val preparedIndex = remember(availability, configuration, context) {
        SettingsSearchIndex.prepare(
            availability = availability,
            resolveString = context::getString,
        )
    }
    val hasQuery by remember(textFieldState) {
        computedStateOf { textFieldState.text.isNotEmpty() }
    }
    val searchUiState by remember(textFieldState, preparedIndex) {
        derivedStateOf {
            SettingsSearchIndex.search(
                query = textFieldState.text.toString(),
                preparedIndex = preparedIndex,
            )
        }
    }

    val isSearchExpanded = searchBarState.currentValue == SearchBarValue.Expanded
    val searchBackState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = searchBackState,
        isBackEnabled = isSearchExpanded,
        onBackCompleted = {
            textFieldState.clearText()
            coroutineScope.launch {
                searchBarState.animateToCollapsed()
            }
        },
    )

    val inputField: @Composable () -> Unit = {
        val isExpanded = searchBarState.currentValue == SearchBarValue.Expanded
        SearchBarDefaults.InputField(
            textFieldState = textFieldState,
            searchBarState = searchBarState,
            onSearch = {
                val firstResult = (searchUiState as? SettingsSearchUiState.Results)
                    ?.groups
                    ?.firstOrNull()
                    ?.items
                    ?.firstOrNull()
                if (firstResult != null) {
                    coroutineScope.launch {
                        searchBarState.animateToCollapsed()
                        textFieldState.clearText()
                        onSearchAction(firstResult.action)
                    }
                }
            },
            placeholder = {
                Text(
                    text = stringResource(
                        if (isExpanded) {
                            R.string.feature_settings_impl_search_empty_prompt
                        } else {
                            R.string.feature_settings_impl_search_bar_placeholder
                        },
                    ),
                )
            },
            leadingIcon = {
                if (isExpanded) {
                    IconButton(
                        onClick = {
                            textFieldState.clearText()
                            coroutineScope.launch {
                                searchBarState.animateToCollapsed()
                            }
                        },
                    ) {
                        Icon(
                            painter = painterResource(OopsIcons.ChevronLeft),
                            contentDescription = stringResource(R.string.feature_settings_impl_navigate_back),
                        )
                    }
                } else {
                    Icon(
                        painter = painterResource(OopsIcons.Search),
                        contentDescription = null,
                    )
                }
            },
            trailingIcon = if (isExpanded && hasQuery) {
                {
                    IconButton(onClick = { textFieldState.clearText() }) {
                        Icon(
                            painter = painterResource(OopsIcons.CloseSmall),
                            contentDescription = stringResource(R.string.feature_settings_impl_clear_text_field),
                        )
                    }
                }
            } else {
                null
            },
            colors = searchBarColors.inputFieldColors,
        )
    }

    SearchBar(
        state = searchBarState,
        inputField = inputField,
        colors = searchBarColors,
        modifier = modifier.fillMaxWidth(),
    )

    ExpandedFullScreenContainedSearchBar(
        state = searchBarState,
        inputField = inputField,
        windowInsets = {
            SearchBarDefaults.fullScreenWindowInsets.only(
                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
            )
        },
        colors = searchBarColors,
    ) {
        AnimatedVisibility(
            visible = isSearchExpanded,
            enter = fadeIn(animationSpec = OopsMotion.standard.defaultEffectsSpec()),
            exit = fadeOut(animationSpec = OopsMotion.standard.fastEffectsSpec()),
            modifier = Modifier.fillMaxSize(),
        ) {
            SettingsSearchResultsContent(
                searchUiState = searchUiState,
                onSelectEntry = { entry ->
                    coroutineScope.launch {
                        searchBarState.animateToCollapsed()
                        textFieldState.clearText()
                        onSearchAction(entry.action)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsSearchResultsContent(
    searchUiState: SettingsSearchUiState,
    onSelectEntry: (SettingsSearchEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val standardMotionScheme = OopsMotion.standard
    AnimatedContent(
        targetState = searchUiState,
        contentKey = { state ->
            when (state) {
                SettingsSearchUiState.EmptyPrompt -> "empty_prompt"
                SettingsSearchUiState.NoResults -> "no_results"
                is SettingsSearchUiState.Results -> "results"
            }
        },
        transitionSpec = {
            fadeIn(
                animationSpec = standardMotionScheme.defaultEffectsSpec(),
            ) togetherWith fadeOut(
                animationSpec = standardMotionScheme.fastEffectsSpec(),
            )
        },
        label = "SettingsSearchResultsTransition",
        modifier = modifier.fillMaxSize(),
    ) { state ->
        when (state) {
            SettingsSearchUiState.EmptyPrompt -> {
                OopsEmptyStatePlaceholder(
                    iconRes = OopsIcons.FrameInspect,
                    title = stringResource(R.string.feature_settings_impl_search_empty_prompt),
                    subtitle = stringResource(R.string.feature_settings_impl_search_empty_prompt_subtitle),
                    badgeShape = OopsEmptyStateShape.Clover,
                    modifier = Modifier.imePadding(),
                )
            }

            SettingsSearchUiState.NoResults -> {
                OopsEmptyStatePlaceholder(
                    iconRes = OopsIcons.SearchOff,
                    title = stringResource(R.string.feature_settings_impl_search_no_results),
                    subtitle = stringResource(R.string.feature_settings_impl_search_no_results_subtitle),
                    badgeShape = OopsEmptyStateShape.Scalloped,
                    modifier = Modifier.imePadding(),
                )
            }

            is SettingsSearchUiState.Results -> {
                val itemColors = settingsSegmentedColors()
                val breadcrumbSeparator = stringResource(
                    R.string.feature_settings_impl_breadcrumb_separator,
                )
                val context = LocalContext.current
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = settingsLazyListContentPadding(),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    state.groups.forEachIndexed { groupIndex, group ->
                        item(
                            key = "header-${group.section.name}",
                            contentType = "section_header",
                        ) {
                            Text(
                                text = stringResource(group.sectionTitleRes),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .animateItem()
                                    .padding(
                                        start = 4.dp,
                                        end = 4.dp,
                                        top = if (groupIndex == 0) 8.dp else 20.dp,
                                        bottom = 8.dp,
                                    ),
                            )
                        }
                        itemsIndexed(
                            items = group.items,
                            key = { _, entry -> entry.id },
                            contentType = { _, _ -> "search_result" },
                        ) { index, entry ->
                            SegmentedListItem(
                                onClick = { onSelectEntry(entry) },
                                shapes = ListItemDefaults.segmentedShapes(
                                    index = index,
                                    count = group.items.size,
                                ),
                                colors = itemColors,
                                contentPadding = SettingsSegmentedContentPadding,
                                supportingContent = {
                                    val breadcrumb = remember(entry.id, breadcrumbSeparator, context) {
                                        entry.breadcrumbRes.joinToString(breadcrumbSeparator) { resId ->
                                            context.getString(resId)
                                        }
                                    }
                                    Text(text = breadcrumb)
                                },
                                modifier = Modifier.animateItem(),
                            ) {
                                Text(text = stringResource(entry.titleRes))
                            }
                        }
                    }
                }
            }
        }
    }
}

@ThemePreviews
@Composable
private fun SettingsSearchEmptyPromptPreview() {
    OopsTheme {
        OopsBackground {
            SettingsSearchResultsContent(
                searchUiState = SettingsSearchUiState.EmptyPrompt,
                onSelectEntry = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun SettingsSearchNoResultsPreview() {
    OopsTheme {
        OopsBackground {
            SettingsSearchResultsContent(
                searchUiState = SettingsSearchUiState.NoResults,
                onSelectEntry = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun SettingsSearchResultsPreview() {
    OopsTheme {
        OopsBackground {
            val sampleGroup = SettingsSearchResultGroup(
                section = SettingsRootSection.PRIVACY,
                sectionTitleRes = SettingsRootSection.PRIVACY.titleRes,
                items = SettingsSearchIndex.entries.filter {
                    it.section == SettingsRootSection.PRIVACY
                }.take(3),
            )
            SettingsSearchResultsContent(
                searchUiState = SettingsSearchUiState.Results(groups = listOf(sampleGroup)),
                onSelectEntry = {},
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun SettingsSearchBarCollapsedPreview() {
    OopsTheme {
        OopsBackground {
            Box(modifier = Modifier.padding(16.dp)) {
                SettingsSearchBarWithOverlay(
                    supportsDynamicColor = true,
                    onSearchAction = {},
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun SettingsSearchBarExpandedEmptyPreview() {
    OopsTheme {
        OopsBackground {
            SettingsSearchBarWithOverlay(
                supportsDynamicColor = true,
                onSearchAction = {},
                searchBarState = rememberContainedSearchBarState(
                    initialValue = SearchBarValue.Expanded,
                ),
                textFieldState = rememberTextFieldState(initialText = ""),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun SettingsSearchBarExpandedResultsPreview() {
    OopsTheme {
        OopsBackground {
            SettingsSearchBarWithOverlay(
                supportsDynamicColor = true,
                onSearchAction = {},
                searchBarState = rememberContainedSearchBarState(
                    initialValue = SearchBarValue.Expanded,
                ),
                textFieldState = rememberTextFieldState(initialText = "dns"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@ThemePreviews
@Composable
private fun SettingsSearchBarExpandedNoResultsPreview() {
    OopsTheme {
        OopsBackground {
            SettingsSearchBarWithOverlay(
                supportsDynamicColor = true,
                onSearchAction = {},
                searchBarState = rememberContainedSearchBarState(
                    initialValue = SearchBarValue.Expanded,
                ),
                textFieldState = rememberTextFieldState(initialText = "zzzz"),
            )
        }
    }
}
