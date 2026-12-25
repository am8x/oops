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

import com.common.oops.core.browser.BrowserNavigationController
import com.common.oops.core.browser.BrowserTabController
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.domain.AddressBarSuggestionsResult
import com.common.oops.core.domain.BangQueryResolver
import com.common.oops.core.domain.GetAddressBarSuggestionsUseCase
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.ResolveNavigationInputUseCase
import com.common.oops.core.domain.SearchEngineCatalog
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.BrowserInteractionRequest
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.NavigationInput
import com.common.oops.core.model.data.ActiveBangSelection
import com.common.oops.core.model.data.BangCatalogSnapshot
import com.common.oops.core.model.data.BangShortcut
import com.common.oops.core.model.data.UserData
import com.common.oops.core.model.data.toActiveSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import java.util.concurrent.atomic.AtomicReference

internal const val MIN_ZOOM_PERCENT = 30
internal const val MAX_ZOOM_PERCENT = 300
internal const val DEFAULT_ZOOM_PERCENT = 100
internal const val ZOOM_STEP_PERCENT = 10

internal data class BrowserCoreInputs(
    val session: ActiveTabNavigationState,
    val tabsSnapshot: BrowserTabsSnapshot,
    val interaction: BrowserInteractionRequest?,
    val userData: UserData,
    val bangCatalog: BangCatalogSnapshot = BangCatalogSnapshot.EmptyDisabled,
)

internal data class BrowserOverlayInputs(
    val searchDraft: SearchDraft?,
    val isPageOptionsOpen: Boolean,
    val isBookmarked: Boolean,
    val suggestions: AddressBarSuggestionsResult,
)

internal fun composeBrowserUiState(
    core: BrowserCoreInputs,
    overlay: BrowserOverlayInputs,
    resolveNavigationInput: ResolveNavigationInputUseCase,
    getPartitionedTabs: GetPartitionedTabsUseCase,
): BrowserUiState.Active {
    val searchSheetState = overlay.searchDraft?.let { draft ->
        buildSearchSheetState(
            draft = draft,
            suggestions = overlay.suggestions,
            userData = core.userData,
            bangCatalog = core.bangCatalog,
            resolveNavigationInput = resolveNavigationInput,
        )
    }
    return mapToBrowserUiState(
        session = core.session,
        tabsSnapshot = core.tabsSnapshot,
        activeInteraction = core.interaction,
        userData = core.userData,
        getPartitionedTabs = getPartitionedTabs,
        isBookmarked = overlay.isBookmarked,
        searchSheet = searchSheetState,
        isPageOptionsOpen = overlay.isPageOptionsOpen,
    )
}

internal fun applyBrowserOverlayState(
    coreState: BrowserUiState.Active,
    overlay: BrowserOverlayInputs,
    userData: UserData,
    bangCatalog: BangCatalogSnapshot,
    resolveNavigationInput: ResolveNavigationInputUseCase,
): BrowserUiState.Active {
    val searchSheetState = overlay.searchDraft?.let { draft ->
        buildSearchSheetState(
            draft = draft,
            suggestions = overlay.suggestions,
            userData = userData,
            bangCatalog = bangCatalog,
            resolveNavigationInput = resolveNavigationInput,
        )
    }
    return coreState.copy(
        searchSheet = searchSheetState,
        isPageOptionsOpen = overlay.isPageOptionsOpen,
        isCurrentPageBookmarked = overlay.isBookmarked,
    )
}

internal data class SearchDraft(
    val target: SearchSheetTarget,
    val query: String,
    val previousQuery: String = "",
    val isPrivate: Boolean,
    val activeBang: ActiveBangSelection? = null,
    val allowClipboardLookup: Boolean = true,
)

internal fun applySearchQueryChange(
    current: SearchDraft,
    newQuery: String,
    bangsEnabled: Boolean,
    catalog: BangCatalogSnapshot,
): SearchDraft {
    if (!bangsEnabled) {
        return current.copy(
            previousQuery = current.query,
            query = newQuery,
            activeBang = null,
            allowClipboardLookup = true,
        )
    }
    if (current.activeBang == null) {
        val activated = BangQueryResolver.extractLeadingActivatedBang(newQuery, catalog)
        if (activated != null) {
            return current.copy(
                previousQuery = "",
                query = activated.remainingQuery,
                activeBang = activated.shortcut.toActiveSelection(),
                allowClipboardLookup = true,
            )
        }
    }
    return current.copy(
        previousQuery = current.query,
        query = newQuery,
        allowClipboardLookup = true,
    )
}

internal fun applyBangSelection(
    current: SearchDraft,
    shortcut: BangShortcut,
): SearchDraft {
    val remaining = BangQueryResolver.stripActiveBangToken(current.query)
    return current.copy(
        previousQuery = "",
        query = remaining,
        activeBang = shortcut.toActiveSelection(),
        allowClipboardLookup = true,
    )
}

internal fun buildSearchSheetState(
    draft: SearchDraft,
    suggestions: AddressBarSuggestionsResult,
    userData: UserData,
    resolveNavigationInput: ResolveNavigationInputUseCase,
    bangCatalog: BangCatalogSnapshot = BangCatalogSnapshot.EmptyDisabled,
): SearchSheetState {
    val effectiveCatalog = if (userData.bangsEnabled) bangCatalog else BangCatalogSnapshot.EmptyDisabled
    val effectiveActiveBang = if (userData.bangsEnabled) draft.activeBang else null
    val trimmed = draft.query.trim()
    val dedupedHistory = suggestions.historyMatches.map { it.entry }
    val bookmarkMatches = if (trimmed.isEmpty() || !userData.searchBookmarks) {
        emptyList()
    } else {
        suggestions.bookmarkMatches
    }
    val directUrl = if (trimmed.isEmpty() || effectiveActiveBang != null) {
        null
    } else {
        (
            resolveNavigationInput(
                rawInput = draft.query,
                searchEngineId = userData.searchEngineId,
                customSearchUrl = userData.customSearchEngineUrl,
                activeBang = null,
                bangCatalog = effectiveCatalog,
            ) as? NavigationInput.Url
            )?.normalizedUrl
    }
    return SearchSheetState(
        target = draft.target,
        query = draft.query,
        isPrivate = draft.isPrivate,
        canTogglePrivate = true,
        typedInput = suggestions.typedInput,
        pinnedSites = suggestions.pinnedSites,
        recentSearches = suggestions.recentSearches,
        historyItems = dedupedHistory,
        bookmarkMatches = bookmarkMatches,
        clipboardLink = suggestions.clipboardLink,
        searchSuggestions = suggestions.searchSuggestions,
        bangSuggestions = if (userData.bangsEnabled && effectiveActiveBang == null) {
            suggestions.bangSuggestions
        } else {
            emptyList()
        },
        activeBang = effectiveActiveBang,
        urlAutocomplete = suggestions.urlAutocomplete,
        directNavigationUrl = directUrl,
        searchEngineName = userData.searchEngineId.displayName(),
        searchEngineFaviconUrl = SearchEngineCatalog.faviconUrlFor(
            searchEngineId = userData.searchEngineId,
            customSearchUrl = userData.customSearchEngineUrl,
        ),
    )
}

internal fun mapToBrowserUiState(
    session: ActiveTabNavigationState,
    tabsSnapshot: BrowserTabsSnapshot,
    activeInteraction: BrowserInteractionRequest?,
    userData: UserData,
    getPartitionedTabs: GetPartitionedTabsUseCase,
    isBookmarked: Boolean = false,
    searchSheet: SearchSheetState? = null,
    isPageOptionsOpen: Boolean = false,
): BrowserUiState.Active {
    val partitioned = getPartitionedTabs(
        snapshot = tabsSnapshot,
        autoArchiveDuration = userData.autoArchiveDuration,
    )
    val visibleIds = buildSet {
        partitioned.activeTabs.forEach { add(it.id) }
        partitioned.privateTabs.forEach { add(it.id) }
    }
    val allOpenTabs = tabsSnapshot.tabs.filter { it.id in visibleIds }
    val hasOpenTabs = allOpenTabs.isNotEmpty()
    val stackedPreviewSlots = selectBottomBarPreviews(
        tabs = allOpenTabs,
        selectedTabId = partitioned.selectedTabId,
        isPrivateMode = session.isPrivate,
    )
    val tabsById = allOpenTabs.associateBy { it.id }
    val tabPreviews = listOfNotNull(
        stackedPreviewSlots.back.tabId?.let(tabsById::get),
        stackedPreviewSlots.front.tabId?.let(tabsById::get),
    )
    val selectedTab = allOpenTabs
        .firstOrNull { it.id == partitioned.selectedTabId }
        ?.takeIf { it.url == session.url }
    val currentUrl = session.url
    val parsedSearch = if (hasOpenTabs && currentUrl.isNotBlank()) {
        SearchEngineCatalog.parseSearchUrl(
            url = currentUrl,
            searchEngineId = userData.searchEngineId,
            customSearchUrl = userData.customSearchEngineUrl,
        )
    } else {
        null
    }
    val addressBarDisplayText = when {
        !hasOpenTabs || currentUrl.isBlank() -> ""
        parsedSearch != null -> parsedSearch.query
        else -> OopsUrlUtils.extractDisplayHost(currentUrl)
    }
    val addressBarFaviconUrl = when {
        !hasOpenTabs || currentUrl.isBlank() -> null
        parsedSearch != null -> selectedTab?.faviconUrl?.takeIf { it.isNotBlank() } ?: parsedSearch.faviconUrl
        else -> selectedTab?.faviconUrl?.takeIf { it.isNotBlank() } ?: OopsUrlUtils.deriveDefaultFaviconUrl(currentUrl)
    }
    return BrowserUiState.Active(
        session = session,
        selectedTabId = tabsSnapshot.selectedTabId,
        activeInteraction = activeInteraction,
        hasOpenTabs = hasOpenTabs,
        activeTabCount = allOpenTabs.size,
        tabPreviews = tabPreviews,
        stackedPreviewSlots = stackedPreviewSlots,
        isCurrentPageBookmarked = isBookmarked,
        searchSheet = searchSheet,
        isPageOptionsOpen = isPageOptionsOpen,
        hasActivePage = hasOpenTabs && session.url.isNotBlank(),
        pullToRefreshEnabled = userData.pullToRefreshEnabled,
        scrollToHideToolbarEnabled = userData.scrollToHideToolbarEnabled,
        swipeAddressBarToSwitchTabsEnabled = userData.swipeAddressBarToSwitchTabsEnabled,
        openLinksInAppsMode = userData.openLinksInAppsMode,
        addressBarDisplayText = addressBarDisplayText,
        addressBarFaviconUrl = addressBarFaviconUrl,
        addressBarSearchEngineId = parsedSearch?.searchEngineId,
        isAddressBarSearchQuery = parsedSearch != null,
    )
}

internal fun executeSearchDraftNavigation(
    navigationController: BrowserNavigationController,
    tabController: BrowserTabController,
    draft: SearchDraft,
    resolvedUrl: String,
) {
    val activeIsPrivate = navigationController.activeNavigationState.value.isPrivate
    when (draft.target) {
        SearchSheetTarget.NEW_TAB -> {
            tabController.openNewTab(
                url = resolvedUrl,
                parentTabId = null,
                select = true,
                isPrivate = draft.isPrivate,
            )
        }

        SearchSheetTarget.EDIT_CURRENT_TAB -> {
            tabController.clearSpeculativeSession()
            if (draft.isPrivate != activeIsPrivate) {
                tabController.openNewTab(
                    url = resolvedUrl,
                    parentTabId = null,
                    select = true,
                    isPrivate = draft.isPrivate,
                )
            } else {
                navigationController.navigate(resolvedUrl, com.common.oops.core.model.browser.NavigationTrigger.SearchCommit)
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun buildSearchSuggestionsFlow(
    searchDraft: Flow<SearchDraft?>,
    userDataRepository: UserDataRepository,
    latestUserDataProvider: () -> UserData,
    getAddressBarSuggestions: GetAddressBarSuggestionsUseCase,
): Flow<Pair<SearchDraft?, AddressBarSuggestionsResult>> {
    val retainedNonBlankSuggestions = AtomicReference(AddressBarSuggestionsResult())
    return combine(
        searchDraft,
        userDataRepository.userData.onStart { emit(latestUserDataProvider()) },
    ) { draft, userData ->
        draft to userData
    }.flatMapLatest { (draft, userData) ->
        when {
            draft == null -> {
                retainedNonBlankSuggestions.set(AddressBarSuggestionsResult())
                flowOf(null to AddressBarSuggestionsResult())
            }

            draft.query.isBlank() && draft.activeBang == null -> {
                // Blank query never carries remote suggestions (data-model.md §6): clear retained
                // non-blank results before emitting local-only results, and defensively strip any
                // remote entries that could arrive from an in-flight prior request.
                retainedNonBlankSuggestions.set(AddressBarSuggestionsResult())
                val effectiveUserData = if (draft.allowClipboardLookup) {
                    userData
                } else {
                    userData.copy(showClipboardSuggestions = false)
                }
                getAddressBarSuggestions(
                    query = draft.query,
                    userData = effectiveUserData,
                    previousQuery = draft.previousQuery,
                    activeBang = null,
                ).map { suggestions ->
                    draft to if (suggestions.searchSuggestions.isEmpty()) {
                        suggestions
                    } else {
                        suggestions.copy(searchSuggestions = emptyList())
                    }
                }
                    .distinctUntilChanged()
            }

            else -> {
                val trimmedBlank = draft.query.isBlank()
                val priorSuggestions = if (trimmedBlank) {
                    retainedNonBlankSuggestions.set(AddressBarSuggestionsResult())
                    AddressBarSuggestionsResult()
                } else {
                    retainedNonBlankSuggestions.get()
                }
                val canReusePriorRemote = !trimmedBlank &&
                    draft.activeBang == null &&
                    draft.previousQuery.isNotBlank() &&
                    (
                        draft.query.startsWith(draft.previousQuery, ignoreCase = true) ||
                            draft.previousQuery.startsWith(draft.query, ignoreCase = true)
                        )
                getAddressBarSuggestions(
                    query = draft.query,
                    userData = userData,
                    previousQuery = draft.previousQuery,
                    initialSearchSuggestions = if (canReusePriorRemote) {
                        priorSuggestions.searchSuggestions
                    } else {
                        emptyList()
                    },
                    activeBang = draft.activeBang,
                )
                    .onEach { suggestions ->
                        if (!trimmedBlank) {
                            retainedNonBlankSuggestions.set(suggestions)
                        }
                    }
                    .map { suggestions ->
                        draft to if (trimmedBlank) {
                            suggestions.copy(searchSuggestions = emptyList())
                        } else {
                            suggestions
                        }
                    }
                    .distinctUntilChanged()
            }
        }
    }.distinctUntilChanged()
}

internal fun resolveSearchSubmissionUrl(
    rawInput: String,
    userData: UserData,
    resolveNavigationInput: ResolveNavigationInputUseCase,
    activeBang: ActiveBangSelection? = null,
    bangCatalog: BangCatalogSnapshot = BangCatalogSnapshot.EmptyDisabled,
): Pair<String, String?>? {
    val effectiveCatalog = if (userData.bangsEnabled) bangCatalog else BangCatalogSnapshot.EmptyDisabled
    val effectiveActiveBang = if (userData.bangsEnabled) activeBang else null
    val resolved = resolveNavigationInput(
        rawInput = rawInput,
        searchEngineId = userData.searchEngineId,
        customSearchUrl = userData.customSearchEngineUrl,
        activeBang = effectiveActiveBang,
        bangCatalog = effectiveCatalog,
    )
    return when (resolved) {
        is NavigationInput.Bang -> resolved.resolvedUrl to null
        is NavigationInput.Url -> resolved.normalizedUrl to null
        is NavigationInput.Search -> resolved.searchUrl to resolved.query
        NavigationInput.Empty -> null
    }
}
