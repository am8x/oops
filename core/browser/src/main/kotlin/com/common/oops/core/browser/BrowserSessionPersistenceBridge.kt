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

import com.common.oops.core.model.browser.BrowserDownloadEvent
import com.common.oops.core.model.browser.PersistedTab
import com.common.oops.core.model.browser.VisitedPageEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Engine-agnostic bridge for session snapshot persistence, history events, downloads, memory trim,
 * and runtime warm-up consumed by `:core:data` and `:app`.
 */
interface BrowserSessionPersistenceBridge {
    val persistedSnapshot: Flow<List<PersistedTab>>
    val visitedPages: Flow<VisitedPageEvent>
    val downloadEvents: Flow<BrowserDownloadEvent>
        get() = emptyFlow()
    val privateSessionEndedEvents: Flow<Unit>
        get() = emptyFlow()

    fun restorePersistedSnapshot(tabs: List<PersistedTab>)

    fun currentPersistedSnapshot(): List<PersistedTab>

    fun flushActiveSessionState()

    /** Notifies the engine that the host activity returned to the foreground. */
    fun onAppForegrounded() = Unit

    /** Notifies the engine that the host activity moved to the background. */
    fun onAppStopped() = Unit

    fun trimMemory(level: Int)

    fun warmUp() = Unit

    fun setSessionStateLoader(loader: (suspend (String) -> String?)?) = Unit

    fun markSessionStatesPersisted(signaturesByTabId: Map<String, Long>) = Unit
}
