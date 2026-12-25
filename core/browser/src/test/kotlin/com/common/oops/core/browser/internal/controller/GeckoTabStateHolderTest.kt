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

import com.common.oops.core.browser.internal.engine.EngineSessionAdapter
import com.common.oops.core.browser.internal.engine.EngineStorageGateway
import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.browser.internal.state.ActiveTabProgressPublisher
import com.common.oops.core.browser.internal.state.GeckoSessionHolder
import com.common.oops.core.browser.internal.state.MultiTabStateStore
import com.common.oops.core.browser.internal.state.TabScopedInteractionQueue
import com.common.oops.core.browser.internal.state.sessionStateSignature
import com.common.oops.core.model.browser.PersistedTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mozilla.geckoview.ContentBlockingController
import org.mozilla.geckoview.GeckoSession
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GeckoTabStateHolderTest {

    private object ImmediateDispatcher : MainThreadDispatcher {
        override fun run(block: () -> Unit) = block()
        override fun post(block: () -> Unit) = block()
    }

    private class NoOpStorageGateway : EngineStorageGateway {
        override suspend fun getPermissions(
            origin: String,
            isPrivate: Boolean,
        ): List<GeckoSession.PermissionDelegate.ContentPermission> = emptyList()

        override suspend fun getAllPermissions(): List<GeckoSession.PermissionDelegate.ContentPermission> = emptyList()

        override suspend fun setPermission(
            permission: GeckoSession.PermissionDelegate.ContentPermission,
            value: Int,
            isPrivate: Boolean,
        ) = Unit

        override suspend fun setPermissionByType(origin: String, permissionType: Int, value: Int, isPrivate: Boolean) = Unit
        override suspend fun clearData(flags: Long): Result<Unit> = Result.success(Unit)
        override suspend fun clearDataFromHostOrBaseDomain(domain: String, flags: Long): Result<Unit> = Result.success(Unit)
        override suspend fun getCookieBannerModeForDomain(domain: String, isPrivate: Boolean): Int? = null
        override suspend fun setCookieBannerModeForDomain(domain: String, mode: Int, isPrivate: Boolean) = Unit
        override suspend fun removeCookieBannerModeForDomain(domain: String, isPrivate: Boolean) = Unit
        override suspend fun getContentBlockingLog(session: EngineSessionAdapter): List<ContentBlockingController.LogEntry> = emptyList()
    }

    private fun createHolder(scope: CoroutineScope): GeckoTabStateHolder {
        val permissionStore = SessionPermissionStore()
        val queue = TabScopedInteractionQueue()
        val progressPublisher = ActiveTabProgressPublisher()
        val lifecycle = GeckoTabLifecycleCoordinator(ImmediateDispatcher, scope)
        val siteSecurity = GeckoSiteSecurityController(
            storageGateway = NoOpStorageGateway(),
            sessionPermissionStore = permissionStore,
            appScope = scope,
            getSelectedTabId = { null },
        )
        return GeckoTabStateHolder(
            sessionPermissionStore = permissionStore,
            interactionQueue = queue,
            progressPublisher = progressPublisher,
            lifecycleCoordinator = lifecycle,
            siteSecurityController = siteSecurity,
            runOnMainThread = { it() },
        )
    }

    @Test
    fun `transient session updates publish navigation state without rebuilding tabs snapshot or persistence`() = runTest {
        val holder = createHolder(backgroundScope)
        val tab = holder.stateStore.openNewTab(url = "https://example.org", select = true)
        holder.publishSnapshotEmission(holder.prepareSnapshotEmissionLocked())
        val initialTabs = holder.tabsState.value
        val initialPersisted = holder.persistedSnapshotFlow.replayCache.lastOrNull()
            ?: emptyList<PersistedTab>()

        val persistedEmissions = mutableListOf<List<PersistedTab>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            holder.persistedSnapshotFlow.collect { persistedEmissions += it }
        }
        testScheduler.advanceUntilIdle()
        persistedEmissions.clear()

        holder.updateTabSessionState(tab.id) {
            it.copy(isSecure = true, canGoBack = true, zoomPercent = 125)
        }
        testScheduler.advanceUntilIdle()

        assertSame(initialTabs, holder.tabsState.value)
        assertTrue(holder.activeNavigationState.value.isSecure)
        assertTrue(holder.activeNavigationState.value.canGoBack)
        assertEquals(125, holder.activeNavigationState.value.zoomLevel)
        assertTrue(persistedEmissions.isEmpty(), "transient updates must not rebuild persisted snapshots")
        assertEquals(initialPersisted, holder.buildPersistedSnapshotLocked())

        // Structural/persisted change emits once; repeated identical value is coalesced.
        holder.updateTabSessionState(tab.id) { it.copy(title = "Example") }
        testScheduler.advanceUntilIdle()
        assertEquals(1, persistedEmissions.size)
        assertEquals("Example", holder.tabsState.value.tabs.single().title)

        holder.updateTabSessionState(tab.id) { it.copy(title = "Example") }
        testScheduler.advanceUntilIdle()
        assertEquals(1, persistedEmissions.size)

        holder.updateTabRecord(tab.id) { it.copy(thumbnailPath = "/tmp/tab.jpg") }
        testScheduler.advanceUntilIdle()
        assertEquals(2, persistedEmissions.size)
        assertEquals("/tmp/tab.jpg", persistedEmissions.last().single().thumbnailPath)
        job.cancel()
    }

    @Test
    fun `session state signature cache tracks latest state and clears on reset`() {
        val holder = GeckoSessionHolder()
        assertNull(holder.lastKnownSessionStateSignature)

        holder.lastKnownSessionState = "state-alpha"
        assertEquals("state-alpha", holder.lastKnownSessionState)
        assertEquals(sessionStateSignature("state-alpha"), holder.lastKnownSessionStateSignature)

        holder.lastKnownSessionState = "state-beta"
        assertEquals(sessionStateSignature("state-beta"), holder.lastKnownSessionStateSignature)

        holder.lastKnownSessionState = null
        assertNull(holder.lastKnownSessionState)
        assertNull(holder.lastKnownSessionStateSignature)
    }
}
