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
package com.common.oops.feature.browser.impl

import androidx.compose.runtime.Immutable
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.AddressBarSuggestion
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.BrowserInteractionRequest
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.browser.UrlAutocompleteResult
import com.common.oops.core.model.data.ActiveBangSelection
import com.common.oops.core.model.data.OpenLinksInAppsMode
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.feature.browser.impl.components.chrome.StackedPreviewSlots

enum class SearchSheetTarget {
    NEW_TAB,
    EDIT_CURRENT_TAB,
}

@Immutable
data class SearchSheetState(
    val target: SearchSheetTarget = SearchSheetTarget.NEW_TAB,
    val query: String = "",
    val isPrivate: Boolean = false,
    val canTogglePrivate: Boolean = true,
    val typedInput: AddressBarSuggestion.TypedInput? = null,
    val pinnedSites: List<BookmarkItem> = emptyList(),
    val recentSearches: List<AddressBarSuggestion.RecentSearch> = emptyList(),
    val historyItems: List<HistoryEntry> = emptyList(),
    val bookmarkMatches: List<BookmarkItem> = emptyList(),
    val clipboardLink: AddressBarSuggestion.ClipboardLink? = null,
    val searchSuggestions: List<AddressBarSuggestion.SearchSuggestion> = emptyList(),
    val bangSuggestions: List<AddressBarSuggestion.BangSuggestion> = emptyList(),
    val activeBang: ActiveBangSelection? = null,
    val urlAutocomplete: UrlAutocompleteResult? = null,
    val directNavigationUrl: String? = null,
    val searchEngineName: String = "Google",
    val searchEngineFaviconUrl: String = "https://www.google.com/favicon.ico",
)

@Immutable
sealed interface BrowserUiState {
    @Immutable
    data class Active(
        val session: ActiveTabNavigationState = ActiveTabNavigationState(),
        val selectedTabId: String? = null,
        val activeInteraction: BrowserInteractionRequest? = null,
        val hasOpenTabs: Boolean = false,
        val activeTabCount: Int = 0,
        val tabPreviews: List<TabSummary> = emptyList(),
        val stackedPreviewSlots: StackedPreviewSlots? = null,
        val isCurrentPageBookmarked: Boolean = false,
        val searchSheet: SearchSheetState? = null,
        val isPageOptionsOpen: Boolean = false,
        val hasActivePage: Boolean = false,
        val pullToRefreshEnabled: Boolean = true,
        val scrollToHideToolbarEnabled: Boolean = true,
        val swipeAddressBarToSwitchTabsEnabled: Boolean = true,
        val openLinksInAppsMode: OpenLinksInAppsMode = OpenLinksInAppsMode.ASK_BEFORE_OPENING,
        val addressBarDisplayText: String = "",
        val addressBarFaviconUrl: String? = null,
        val addressBarSearchEngineId: SearchEngineId? = null,
        val isAddressBarSearchQuery: Boolean = false,
    ) : BrowserUiState
}
