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
package com.common.oops.core.browser

import com.common.oops.core.model.browser.BrowserTabsSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * Engine-agnostic multi-tab lifecycle, undo close, speculative warming, and thumbnail capture
 * contract.
 */
interface BrowserTabController {
    val tabsState: StateFlow<BrowserTabsSnapshot>

    fun openNewTab(
        url: String? = null,
        parentTabId: String? = null,
        select: Boolean = true,
        isPrivate: Boolean = false,
    ): String

    fun selectTab(tabId: String)

    /**
     * Selects [tabId] when the caller has already awaited a fresh thumbnail capture of the
     * previous active tab, avoiding a second racing capture after the view switches sessions.
     */
    fun selectTabWithoutThumbnailCapture(tabId: String) = selectTab(tabId)

    fun closeTab(tabId: String, selectParentIfExists: Boolean = true): Boolean

    fun closeTabs(tabIds: Set<String>): Int

    fun archiveTab(tabId: String, selectParentIfExists: Boolean = true): Boolean = closeTab(tabId, selectParentIfExists)

    fun archiveTabs(tabIds: Set<String>): Int = closeTabs(tabIds)

    fun undoCloseTabs(): Boolean

    fun clearUndoSnapshot() = Unit

    fun purgeExpiredTabs(tabIds: Set<String>)

    fun prepareSpeculativeSession(isPrivate: Boolean = false, speculativeUrl: String? = null) = Unit

    fun clearSpeculativeSession() = Unit

    fun captureActiveThumbnail()

    /**
     * Captures the active tab's live pixels into [BrowserThumbnailCache] before navigating into
     * the tab switcher, waiting at most [timeoutMs] so the shrink transition starts with a live frame.
     */
    suspend fun captureActiveThumbnailBeforeTransition(timeoutMs: Long = 55L) {
        captureActiveThumbnail()
    }
}
