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

import com.common.oops.core.data.repository.DomainAutocompleteRepository
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.browser.UrlAutocompleteResult
import com.common.oops.core.model.data.UserData

/**
 * Pure domain matcher coordinating backspace suppression and Firefox `DomainMatcher.kt`-aligned
 * cached domain + `host:port/path` segment autocompletion.
 */
internal object DomainAutocompleteMatcher {

    fun isBackspacing(previousQuery: String, query: String): Boolean = previousQuery.isNotEmpty() &&
        previousQuery.startsWith(query) &&
        previousQuery.length == query.length + 1

    fun match(
        query: String,
        previousQuery: String,
        userData: UserData,
        dedupedHistory: List<HistoryEntry>,
        domainAutocompleteRepository: DomainAutocompleteRepository,
    ): UrlAutocompleteResult? {
        if (!userData.autocompleteUrls || query.isBlank() || isBackspacing(previousQuery, query)) {
            return null
        }
        val allowHistoryDomains = userData.searchBrowsingHistory
        return domainAutocompleteRepository.autocomplete(
            input = query,
            historyUrls = if (allowHistoryDomains) dedupedHistory.map { it.url } else emptyList(),
            useHistoryDomains = allowHistoryDomains,
        )
    }
}
