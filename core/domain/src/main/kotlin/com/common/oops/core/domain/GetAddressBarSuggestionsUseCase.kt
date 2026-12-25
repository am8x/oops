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
package com.common.oops.core.domain

import com.common.oops.core.data.repository.BangRepository
import com.common.oops.core.data.repository.BookmarkRepository
import com.common.oops.core.data.repository.ClipboardRepository
import com.common.oops.core.data.repository.DomainAutocompleteRepository
import com.common.oops.core.data.repository.HistoryRepository
import com.common.oops.core.data.repository.RecentSearchRepository
import com.common.oops.core.data.repository.SearchSuggestionsRepository
import com.common.oops.core.model.browser.AddressBarSuggestion
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.browser.UrlAutocompleteResult
import com.common.oops.core.model.data.ActiveBangSelection
import com.common.oops.core.model.data.BangCatalogSnapshot
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.model.data.UserData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

/**
 * Aggregated address-bar suggestion state combining recent searches, history, bookmarks,
 * clipboard link, inline URL autocompletion, `!bang` shortcuts, and remote search suggestions.
 */
data class AddressBarSuggestionsResult(
    val typedInput: AddressBarSuggestion.TypedInput? = null,
    val pinnedSites: List<BookmarkItem> = emptyList(),
    val recentSearches: List<AddressBarSuggestion.RecentSearch> = emptyList(),
    val historyMatches: List<AddressBarSuggestion.HistoryMatch> = emptyList(),
    val bookmarkMatches: List<BookmarkItem> = emptyList(),
    val clipboardLink: AddressBarSuggestion.ClipboardLink? = null,
    val searchSuggestions: List<AddressBarSuggestion.SearchSuggestion> = emptyList(),
    val urlAutocomplete: UrlAutocompleteResult? = null,
    val bangSuggestions: List<AddressBarSuggestion.BangSuggestion> = emptyList(),
)

/**
 * Combines local recent searches, browsing history, bookmarks, clipboard URL, domain autocomplete,
 * local `!bang` suggestions, and debounced remote search suggestions according to the user's
 * Search settings. Remote OpenSearch requests are suppressed whenever a `!bang` query or active
 * bang chip is present.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GetAddressBarSuggestionsUseCase private constructor(
    private val recentSearchRepository: RecentSearchRepository,
    private val historyRepository: HistoryRepository,
    private val bookmarkRepository: BookmarkRepository?,
    private val clipboardRepository: ClipboardRepository?,
    private val domainAutocompleteRepository: DomainAutocompleteRepository,
    private val bangRepository: BangRepository?,
    private val remoteFetcher: RemoteSuggestionFetcher,
) {
    private fun interface RemoteSuggestionFetcher {
        suspend fun fetch(query: String, engineId: SearchEngineId): List<String>
    }

    @Inject
    constructor(
        recentSearchRepository: RecentSearchRepository,
        historyRepository: HistoryRepository,
        bookmarkRepository: BookmarkRepository,
        clipboardRepository: ClipboardRepository,
        domainAutocompleteRepository: DomainAutocompleteRepository,
        searchSuggestionsRepository: SearchSuggestionsRepository,
        bangRepository: BangRepository,
    ) : this(
        recentSearchRepository = recentSearchRepository,
        historyRepository = historyRepository,
        bookmarkRepository = bookmarkRepository,
        clipboardRepository = clipboardRepository,
        domainAutocompleteRepository = domainAutocompleteRepository,
        bangRepository = bangRepository,
        remoteFetcher = RemoteSuggestionFetcher { query, engineId ->
            searchSuggestionsRepository.fetchSuggestions(
                query = query,
                searchEngineId = engineId,
            )
        },
    )

    constructor(
        recentSearchRepository: RecentSearchRepository,
        historyRepository: HistoryRepository,
        domainAutocompleteRepository: DomainAutocompleteRepository,
        bookmarkRepository: BookmarkRepository? = null,
        clipboardRepository: ClipboardRepository? = null,
        bangRepository: BangRepository? = null,
        fetchRemoteSuggestions: suspend (String, SearchEngineId) -> List<String> = { _, _ -> emptyList() },
    ) : this(
        recentSearchRepository = recentSearchRepository,
        historyRepository = historyRepository,
        bookmarkRepository = bookmarkRepository,
        clipboardRepository = clipboardRepository,
        domainAutocompleteRepository = domainAutocompleteRepository,
        bangRepository = bangRepository,
        remoteFetcher = RemoteSuggestionFetcher { query, engineId ->
            fetchRemoteSuggestions(query, engineId)
        },
    )

    operator fun invoke(
        query: String,
        userData: UserData,
        previousQuery: String = "",
        initialSearchSuggestions: List<AddressBarSuggestion.SearchSuggestion> = emptyList(),
        activeBang: ActiveBangSelection? = null,
    ): Flow<AddressBarSuggestionsResult> {
        val trimmed = query.trim()

        val recentFlow = if (userData.showRecentSearches) {
            recentSearchRepository.observeRecentSearches()
        } else {
            flowOf(emptyList())
        }

        val historyFlow = if (userData.searchBrowsingHistory) {
            historyRepository.observeHistory(trimmed, limit = SUGGESTION_HISTORY_LIMIT)
        } else {
            flowOf(emptyList())
        }

        val bookmarksFlow = if (userData.searchBookmarks && trimmed.isNotEmpty() && bookmarkRepository != null) {
            bookmarkRepository.searchBookmarks(trimmed, limit = SUGGESTION_BOOKMARK_LIMIT)
        } else {
            flowOf(emptyList())
        }

        val clipboardFlow: Flow<AddressBarSuggestion.ClipboardLink?> =
            if (userData.showClipboardSuggestions && trimmed.isEmpty() && activeBang == null && clipboardRepository != null) {
                flow {
                    emit(null)
                    emit(clipboardRepository.getCopiedUrl()?.let { AddressBarSuggestion.ClipboardLink(it) })
                }
            } else {
                flowOf(null)
            }

        val bangCatalogFlow: Flow<BangCatalogSnapshot> = if (userData.bangsEnabled && bangRepository != null) {
            bangRepository.catalog
        } else {
            flowOf(BangCatalogSnapshot.EmptyDisabled)
        }

        val remoteFlow: Flow<List<AddressBarSuggestion.SearchSuggestion>> =
            if (userData.showSearchSuggestions && trimmed.isNotEmpty() && activeBang == null) {
                bangCatalogFlow
                    .map { catalog ->
                        userData.bangsEnabled && BangQueryResolver.shouldSuppressOpenSearch(
                            rawQuery = query,
                            activeBang = null,
                            catalog = catalog,
                        )
                    }
                    .distinctUntilChanged()
                    .flatMapLatest { suppressOpenSearch ->
                        if (suppressOpenSearch) {
                            flowOf(emptyList())
                        } else {
                            flow {
                                emit(initialSearchSuggestions)
                                delay(SUGGESTION_DEBOUNCE_MS)
                                val remote = supervisorScope {
                                    async {
                                        try {
                                            remoteFetcher.fetch(trimmed, userData.searchEngineId)
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (_: Throwable) {
                                            emptyList()
                                        }
                                    }.await()
                                }
                                val filteredRemote = remote
                                    .asSequence()
                                    .filterNot { it.equals(trimmed, ignoreCase = true) }
                                    .map { AddressBarSuggestion.SearchSuggestion(it) }
                                    .toList()
                                emit(filteredRemote)
                            }
                        }
                    }
            } else {
                flowOf(emptyList())
            }

        val localAndRemoteFlow = combine(
            recentFlow,
            historyFlow,
            bookmarksFlow,
            clipboardFlow,
            remoteFlow,
        ) { recent, history, bookmarks, clipboardLink, remote ->
            LocalAndRemoteSuggestions(
                recent = recent,
                history = history,
                bookmarks = bookmarks,
                clipboardLink = clipboardLink,
                remote = remote,
            )
        }

        val pinnedSitesFlow: Flow<List<BookmarkItem>> =
            if (trimmed.isEmpty() && activeBang == null && bookmarkRepository != null) {
                bookmarkRepository.observePinnedBookmarks(limit = SUGGESTION_PINNED_SITES_LIMIT)
            } else {
                flowOf(emptyList())
            }

        return combine(
            localAndRemoteFlow,
            pinnedSitesFlow,
            bangCatalogFlow,
        ) { combined, pinnedSites, bangCatalog ->
            val dedupedHistory = deduplicateHistory(combined.history)
            val dedupedBookmarks = combined.bookmarks.distinctBy { it.url }.take(SUGGESTION_BOOKMARK_LIMIT)
            val (finalRecent, finalHistory) = if (trimmed.isEmpty()) {
                capBlankQueryLocalSuggestions(
                    recentSearches = combined.recent,
                    historyEntries = dedupedHistory,
                )
            } else {
                val lowered = trimmed.lowercase()
                val matchingRecent = combined.recent
                    .filter { it.query.lowercase().contains(lowered) }
                    .take(TYPED_RECENT_SEARCH_SUGGESTION_LIMIT)
                matchingRecent to dedupedHistory.take(TYPED_HISTORY_SUGGESTION_LIMIT)
            }
            val bangMatches = if (userData.bangsEnabled && activeBang == null) {
                BangQueryResolver.suggestBangs(query, bangCatalog).map { shortcut ->
                    AddressBarSuggestion.BangSuggestion(shortcut)
                }
            } else {
                emptyList()
            }
            val suppressAutocomplete = activeBang != null ||
                (userData.bangsEnabled && BangQueryResolver.shouldSuppressOpenSearch(query, activeBang, bangCatalog))
            val autocomplete = if (suppressAutocomplete) {
                null
            } else {
                DomainAutocompleteMatcher.match(
                    query = query,
                    previousQuery = previousQuery,
                    userData = userData,
                    dedupedHistory = dedupedHistory,
                    domainAutocompleteRepository = domainAutocompleteRepository,
                )
            }
            AddressBarSuggestionsResult(
                typedInput = if (trimmed.isNotEmpty()) AddressBarSuggestion.TypedInput(trimmed) else null,
                pinnedSites = pinnedSites,
                recentSearches = finalRecent,
                historyMatches = finalHistory.map { AddressBarSuggestion.HistoryMatch(it) },
                bookmarkMatches = dedupedBookmarks,
                clipboardLink = combined.clipboardLink,
                searchSuggestions = combined.remote,
                urlAutocomplete = autocomplete,
                bangSuggestions = bangMatches,
            )
        }
    }

    private data class LocalAndRemoteSuggestions(
        val recent: List<AddressBarSuggestion.RecentSearch>,
        val history: List<HistoryEntry>,
        val bookmarks: List<BookmarkItem>,
        val clipboardLink: AddressBarSuggestion.ClipboardLink?,
        val remote: List<AddressBarSuggestion.SearchSuggestion>,
    )

    private fun deduplicateHistory(entries: List<HistoryEntry>): List<HistoryEntry> {
        val seenUrls = HashSet<String>()
        return entries
            .asSequence()
            .sortedByDescending { it.lastVisitedEpochMs }
            .filter { seenUrls.add(it.url) }
            .toList()
    }

    /**
     * Ports Firefox Fenix's `RecentVisitsFeature.getCombinedHistory` cap (`MAX_RESULTS_TOTAL = 9`):
     * evenly splits available slots between history items and recent searches, giving the extra
     * slot to history when the combined total is odd.
     */
    private fun capBlankQueryLocalSuggestions(
        recentSearches: List<AddressBarSuggestion.RecentSearch>,
        historyEntries: List<HistoryEntry>,
        maxTotal: Int = BLANK_RECENT_TOTAL_LIMIT,
    ): Pair<List<AddressBarSuggestion.RecentSearch>, List<HistoryEntry>> {
        if (historyEntries.size + recentSearches.size <= maxTotal) {
            return recentSearches to historyEntries
        }
        var historyCount = 0
        var recentCount = 0
        while (historyCount + recentCount < maxTotal) {
            if (historyCount < historyEntries.size) {
                historyCount++
            }
            if (historyCount + recentCount < maxTotal && recentCount < recentSearches.size) {
                recentCount++
            }
        }
        return recentSearches.take(recentCount) to historyEntries.take(historyCount)
    }

    private companion object {
        const val SUGGESTION_DEBOUNCE_MS = 150L
        const val SUGGESTION_HISTORY_LIMIT = 50
        const val SUGGESTION_BOOKMARK_LIMIT = 20
        const val SUGGESTION_PINNED_SITES_LIMIT = 10

        // Firefox Fenix `RecentVisitsFeature.MAX_RESULTS_TOTAL`
        const val BLANK_RECENT_TOTAL_LIMIT = 9

        // Firefox Fenix `AwesomeBarView.METADATA_SUGGESTION_LIMIT`
        const val TYPED_HISTORY_SUGGESTION_LIMIT = 3

        // Firefox `SearchTermSuggestionsProvider.DEFAULT_SUGGESTION_LIMIT`
        const val TYPED_RECENT_SEARCH_SUGGESTION_LIMIT = 2
    }
}
