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
package com.common.oops.core.browser.internal.engine

/**
 * Guards persisted Gecko [org.mozilla.geckoview.GeckoSession.SessionState] blobs against the
 * transient initial `about:blank` snapshot every freshly opened session emits. Saving that
 * snapshot over a restored document leaves the next launch restoring a blank page.
 */
internal object GeckoSessionStatePolicy {
    private const val ABOUT_BLANK = "about:blank"
    private const val URL_FIELD = "\"url\":\""

    fun hasRestorableContent(serializedState: String?): Boolean = !serializedState.isNullOrBlank() && !isBlankOnlyHistory(serializedState)

    fun isBlankOnlyHistory(serializedState: String): Boolean {
        val firstUrlIndex = serializedState.indexOf(URL_FIELD)
        if (firstUrlIndex < 0) return false
        var index = firstUrlIndex
        var foundEntry = false
        while (index >= 0) {
            val start = index + URL_FIELD.length
            val end = serializedState.indexOf('"', start)
            if (end < 0) return false
            val url = serializedState.substring(start, end)
            if (url != ABOUT_BLANK) return false
            foundEntry = true
            index = serializedState.indexOf(URL_FIELD, end + 1)
        }
        return foundEntry
    }

    fun shouldIgnoreSessionStateUpdate(
        serializedState: String,
        currentTabUrl: String,
        isInitialLoad: Boolean,
    ): Boolean {
        if (serializedState.isBlank()) return true
        if (!isBlankOnlyHistory(serializedState)) return false
        val hasRealTabUrl = currentTabUrl.isNotBlank() && currentTabUrl != ABOUT_BLANK
        return isInitialLoad || hasRealTabUrl
    }
}
