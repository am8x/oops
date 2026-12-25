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
package com.common.oops.feature.browser.impl.components.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.AddressBarSuggestion
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.data.BangCategory
import com.common.oops.core.model.data.BangShortcut
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.OopsPreviewParameterData
import com.common.oops.core.ui.RoundedScrollingLazyColumn
import com.common.oops.core.ui.search.BangTriggerBadge
import com.common.oops.feature.browser.impl.R
import com.common.oops.feature.browser.impl.SearchSheetState
import com.common.oops.feature.browser.impl.SearchSheetTarget

private val SuggestionsListShape = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomStart = 24.dp,
    bottomEnd = 24.dp,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SearchSheetSuggestionsContent(
    state: SearchSheetState,
    textFieldTextProvider: () -> String,
    onSubmit: (String) -> Unit,
    onHistoryItemClick: (HistoryEntry) -> Unit,
    onDeleteHistoryItem: (HistoryEntry) -> Unit,
    onBookmarkClick: (BookmarkItem) -> Unit,
    onSelectSearchSuggestion: (String) -> Unit,
    onDeleteRecentSearch: (String) -> Unit,
    onOpenClipboardLink: (String) -> Unit,
    onSelectBangSuggestion: (BangShortcut) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var userScrolledAway by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow {
            val offsetFromTop = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
            (if (listState.isScrollInProgress) 2 else 0) or (if (offsetFromTop) 1 else 0)
        }.collect { flags ->
            val scrolling = (flags and 2) != 0
            val offsetFromTop = (flags and 1) != 0
            if (scrolling && offsetFromTop) {
                userScrolledAway = true
            } else if (!offsetFromTop) {
                userScrolledAway = false
            }
        }
    }

    val scrollState = SuggestionScrollState(
        isBlankQuery = state.query.isBlank() && state.activeBang == null,
        target = state.target,
    )
    var previousScrollState by remember { mutableStateOf<SuggestionScrollState?>(null) }
    LaunchedEffect(scrollState) {
        if (shouldResetSuggestionScroll(previousScrollState, scrollState)) {
            userScrolledAway = false
            listState.scrollToItem(0)
        }
        previousScrollState = scrollState
    }

    LaunchedEffect(state) {
        if (!userScrolledAway && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
            listState.scrollToItem(0)
        }
    }

    val suggestionTypedColor = MaterialTheme.colorScheme.onSurface
    val suggestionSuffixColor = MaterialTheme.colorScheme.outline
    RoundedScrollingLazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        shape = SuggestionsListShape,
        contentPadding = PaddingValues(top = 2.dp, bottom = 0.dp),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        // Permanent zero-height top anchor prevents Compose LazyColumn key-anchoring from
        // scrolling downward when asynchronous suggestions prepend above the fallback row.
        item(key = "suggestions-top-anchor", contentType = "anchor") {
            Spacer(modifier = Modifier.height(0.dp))
        }
        if (state.query.isBlank() && state.activeBang == null) {
            blankQuerySuggestionItems(
                contentState = state,
                onBookmarkClick = onBookmarkClick,
                onOpenClipboardLink = onOpenClipboardLink,
                onSelectSearchSuggestion = onSelectSearchSuggestion,
                onDeleteRecentSearch = onDeleteRecentSearch,
                onHistoryItemClick = onHistoryItemClick,
                onDeleteHistoryItem = onDeleteHistoryItem,
            )
        } else {
            var hasPreviousSection = false
            state.typedInput?.let { typed ->
                item(key = "typed-input", contentType = "typed-input") {
                    SearchSheetListItem(
                        title = typed.query,
                        subtitle = null,
                        index = 0,
                        count = 1,
                        leadingContent = {
                            LeadingDrawableIcon(
                                icon = OopsIcons.Search,
                                tint = if (state.isPrivate) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        },
                        onClick = { onSubmit(textFieldTextProvider()) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier.suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            state.directNavigationUrl?.let { directUrl ->
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                item(key = "direct-url", contentType = "direct-url") {
                    val faviconUrl = remember(directUrl) {
                        OopsUrlUtils.deriveDefaultFaviconUrl(directUrl)
                    }
                    SearchSheetListItem(
                        title = stringResource(R.string.feature_browser_impl_go_to_url, directUrl),
                        subtitle = directUrl,
                        index = 0,
                        count = 1,
                        leadingContent = {
                            FaviconLeadingIcon(
                                faviconUrl = faviconUrl,
                                fallbackIcon = OopsIcons.History,
                                fallbackTint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        onClick = { onSubmit(textFieldTextProvider()) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = sectionGap)
                            .suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            if (state.bangSuggestions.isNotEmpty() && state.activeBang == null) {
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                itemsIndexed(
                    items = state.bangSuggestions,
                    key = { _, suggestion ->
                        "bang:${suggestion.shortcut.id}:${suggestion.shortcut.trigger}"
                    },
                    contentType = { _, _ -> "bang-suggestion" },
                ) { index, suggestion ->
                    val shortcut = suggestion.shortcut
                    val isAi = shortcut.category == BangCategory.AI
                    SearchSheetListItem(
                        title = shortcut.siteName,
                        subtitle = null,
                        index = index,
                        count = state.bangSuggestions.size,
                        leadingContent = {
                            LeadingDrawableIcon(
                                icon = OopsIcons.Search,
                                tint = if (isAi) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        },
                        trailingContent = {
                            BangTriggerBadge(
                                trigger = shortcut.trigger,
                            )
                        },
                        onClick = { onSelectBangSuggestion(shortcut) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = if (index == 0) sectionGap else 0.dp)
                            .suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            if (state.recentSearches.isNotEmpty()) {
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                itemsIndexed(
                    items = state.recentSearches,
                    key = { _, recent -> "recent-match:${recent.query}" },
                    contentType = { _, _ -> "recent-search" },
                ) { index, recent ->
                    SwipeableSearchSheetListItem(
                        title = recent.query,
                        subtitle = null,
                        index = index,
                        count = state.recentSearches.size,
                        leadingContent = {
                            RecentSearchLeadingIcon(recent = recent)
                        },
                        onClick = { onSelectSearchSuggestion(recent.query) },
                        onDelete = { onDeleteRecentSearch(recent.query) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = if (index == 0) sectionGap else 0.dp)
                            .suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            if (state.searchSuggestions.isNotEmpty()) {
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                itemsIndexed(
                    items = state.searchSuggestions,
                    key = { _, suggestion -> "suggest:${suggestion.query}" },
                    contentType = { _, _ -> "search-suggestion" },
                ) { index, suggestion ->
                    val styledTitle = remember(
                        suggestion.query,
                        state.query,
                        suggestionTypedColor,
                        suggestionSuffixColor,
                    ) {
                        buildSearchSuggestionAnnotatedString(
                            suggestion = suggestion.query,
                            query = state.query,
                            typedColor = suggestionTypedColor,
                            suggestionSuffixColor = suggestionSuffixColor,
                        )
                    }
                    SearchSheetListItem(
                        title = styledTitle,
                        subtitle = null,
                        index = index,
                        count = state.searchSuggestions.size,
                        leadingContent = {
                            LeadingDrawableIcon(
                                icon = OopsIcons.Search,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = { onSelectSearchSuggestion(suggestion.query) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = if (index == 0) sectionGap else 0.dp)
                            .suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            if (state.bookmarkMatches.isNotEmpty()) {
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                itemsIndexed(
                    items = state.bookmarkMatches,
                    key = { _, bookmark -> "bm:${bookmark.id}" },
                    contentType = { _, _ -> "bookmark" },
                ) { index, bookmark ->
                    val faviconUrl = remember(bookmark.url) {
                        OopsUrlUtils.deriveDefaultFaviconUrl(bookmark.url)
                    }
                    SearchSheetListItem(
                        title = bookmark.title.ifBlank { bookmark.url },
                        subtitle = bookmark.url,
                        index = index,
                        count = state.bookmarkMatches.size,
                        leadingContent = {
                            FaviconLeadingIcon(
                                faviconUrl = faviconUrl,
                                fallbackIcon = OopsIcons.Globe,
                                fallbackTint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        onClick = { onBookmarkClick(bookmark) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = if (index == 0) sectionGap else 0.dp)
                            .suggestionAnimateItem(this),
                    )
                }
                hasPreviousSection = true
            }

            if (state.historyItems.isNotEmpty()) {
                val sectionGap = if (hasPreviousSection) 12.dp else 0.dp
                itemsIndexed(
                    items = state.historyItems,
                    key = { _, entry -> "hist:${entry.id}" },
                    contentType = { _, _ -> "history" },
                ) { index, entry ->
                    val faviconUrl = remember(entry.url) {
                        OopsUrlUtils.deriveDefaultFaviconUrl(entry.url)
                    }
                    SwipeableSearchSheetListItem(
                        title = entry.title.ifBlank {
                            stringResource(R.string.feature_browser_impl_untitled_page)
                        },
                        subtitle = entry.url,
                        index = index,
                        count = state.historyItems.size,
                        leadingContent = {
                            FaviconLeadingIcon(
                                faviconUrl = faviconUrl,
                                fallbackIcon = OopsIcons.History,
                            )
                        },
                        onClick = { onHistoryItemClick(entry) },
                        onDelete = { onDeleteHistoryItem(entry) },
                        isPrivate = state.isPrivate,
                        modifier = Modifier
                            .padding(top = if (index == 0) sectionGap else 0.dp)
                            .suggestionAnimateItem(this),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Modifier.suggestionAnimateItem(scope: LazyItemScope): Modifier {
    val effectsSpec = OopsMotion.standard.fastEffectsSpec<Float>()
    val placementSpec = OopsMotion.standard.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    return with(scope) {
        animateItem(
            fadeInSpec = effectsSpec,
            placementSpec = placementSpec,
            fadeOutSpec = effectsSpec,
        )
    }
}

internal fun buildSearchSuggestionAnnotatedString(
    suggestion: String,
    query: String,
    typedColor: Color,
    suggestionSuffixColor: Color,
): AnnotatedString {
    if (query.isBlank() || !suggestion.startsWith(query, ignoreCase = true) || query.length >= suggestion.length) {
        return AnnotatedString(suggestion)
    }
    return buildAnnotatedString {
        withStyle(SpanStyle(color = typedColor)) {
            append(suggestion.substring(0, query.length))
        }
        withStyle(SpanStyle(color = suggestionSuffixColor)) {
            append(suggestion.substring(query.length))
        }
    }
}

@ThemePreviews
@Composable
private fun SearchSheetSuggestionsContentPreview() {
    OopsTheme {
        SearchSheetSuggestionsContent(
            state = SearchSheetState(
                target = SearchSheetTarget.NEW_TAB,
                query = "",
                isPrivate = false,
                pinnedSites = OopsPreviewParameterData.sampleBookmarks,
                historyItems = OopsPreviewParameterData.sampleHistoryEntries,
            ),
            textFieldTextProvider = { "" },
            onSubmit = {},
            onHistoryItemClick = {},
            onDeleteHistoryItem = {},
            onBookmarkClick = {},
            onSelectSearchSuggestion = {},
            onDeleteRecentSearch = {},
            onOpenClipboardLink = {},
        )
    }
}

@ThemePreviews
@Composable
private fun SearchSheetSuggestionsWithQueryPreview() {
    OopsTheme {
        SearchSheetSuggestionsContent(
            state = SearchSheetState(
                target = SearchSheetTarget.NEW_TAB,
                query = "compose",
                isPrivate = false,
                searchSuggestions = listOf(
                    AddressBarSuggestion.SearchSuggestion("compose material 3"),
                    AddressBarSuggestion.SearchSuggestion("compose navigation 3"),
                    AddressBarSuggestion.SearchSuggestion("android compose"),
                ),
            ),
            textFieldTextProvider = { "compose" },
            onSubmit = {},
            onHistoryItemClick = {},
            onDeleteHistoryItem = {},
            onBookmarkClick = {},
            onSelectSearchSuggestion = {},
            onDeleteRecentSearch = {},
            onOpenClipboardLink = {},
        )
    }
}

@ThemePreviews
@Composable
private fun SearchSheetBangSuggestionsPreview() {
    OopsTheme {
        SearchSheetSuggestionsContent(
            state = SearchSheetState(
                target = SearchSheetTarget.NEW_TAB,
                query = "!w",
                isPrivate = false,
                typedInput = AddressBarSuggestion.TypedInput("!w"),
                bangSuggestions = listOf(
                    AddressBarSuggestion.BangSuggestion(
                        BangShortcut(
                            id = 1,
                            trigger = "w",
                            siteName = "Wikipedia",
                            templateUrl = "https://en.wikipedia.org/w/index.php?search={searchTerms}",
                            category = BangCategory.SEARCH,
                        ),
                    ),
                    AddressBarSuggestion.BangSuggestion(
                        BangShortcut(
                            id = 2,
                            trigger = "chatgpt",
                            siteName = "ChatGPT",
                            templateUrl = "https://chatgpt.com/?q={searchTerms}",
                            category = BangCategory.AI,
                        ),
                    ),
                ),
            ),
            textFieldTextProvider = { "!w" },
            onSubmit = {},
            onHistoryItemClick = {},
            onDeleteHistoryItem = {},
            onBookmarkClick = {},
            onSelectSearchSuggestion = {},
            onDeleteRecentSearch = {},
            onOpenClipboardLink = {},
        )
    }
}
