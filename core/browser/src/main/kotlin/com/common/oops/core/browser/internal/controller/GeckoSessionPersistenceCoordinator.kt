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
package com.common.oops.core.browser.internal.controller

import com.common.oops.core.browser.BrowserSessionPersistenceBridge
import com.common.oops.core.browser.internal.downloads.DownloadHandoffHandler
import com.common.oops.core.browser.internal.engine.GeckoSessionFactory
import com.common.oops.core.model.browser.BrowserDownloadEvent
import com.common.oops.core.model.browser.PersistedTab
import com.common.oops.core.model.browser.VisitedPageEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Direct [BrowserSessionPersistenceBridge] coordinator bridging persistence snapshots,
 * history/download events, memory trim, and runtime warm-up to engine internals.
 */
internal class GeckoSessionPersistenceCoordinator(
    private val stateHolder: GeckoTabStateHolder,
    private val sessionFactory: GeckoSessionFactory,
    private val tabOperationsCoordinator: GeckoTabOperationsCoordinator,
    downloadHandoffHandler: DownloadHandoffHandler,
    private val onLowMemoryTrim: (Int) -> Unit = {},
) : BrowserSessionPersistenceBridge {

    override val persistedSnapshot: Flow<List<PersistedTab>> =
        stateHolder.persistedSnapshotFlow.asSharedFlow()
    override val visitedPages: Flow<VisitedPageEvent> = stateHolder.visitedPagesFlow.asSharedFlow()
    override val downloadEvents: Flow<BrowserDownloadEvent> = downloadHandoffHandler.downloadEvents
    override val privateSessionEndedEvents: Flow<Unit> =
        stateHolder.privateSessionEndedEventsFlow.asSharedFlow()

    override fun restorePersistedSnapshot(tabs: List<PersistedTab>) = tabOperationsCoordinator.restorePersistedSnapshot(tabs)

    override fun currentPersistedSnapshot(): List<PersistedTab> = tabOperationsCoordinator.currentPersistedSnapshot()

    override fun flushActiveSessionState() = tabOperationsCoordinator.flushActiveSessionState()

    override fun onAppForegrounded() = tabOperationsCoordinator.onAppForegrounded()

    override fun onAppStopped() = tabOperationsCoordinator.onAppStopped()

    override fun trimMemory(level: Int) {
        onLowMemoryTrim(level)
        tabOperationsCoordinator.trimMemory(level)
    }

    override fun warmUp() = sessionFactory.warmUp()

    override fun setSessionStateLoader(loader: (suspend (String) -> String?)?) {
        sessionFactory.setSessionStateLoader(loader)
    }

    override fun markSessionStatesPersisted(signaturesByTabId: Map<String, Long>) {
        stateHolder.markSessionStatesPersisted(
            signaturesByTabId = signaturesByTabId,
            clearSuspendedInMemoryCopy = sessionFactory.hasSessionStateLoader(),
        )
    }
}
