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
import com.common.oops.core.browser.internal.extensions.AdBlockerExtensionTransport
import com.common.oops.core.browser.internal.extensions.AdBlockerNativePort
import com.common.oops.core.browser.internal.extensions.ForceDarkExtensionHandle
import com.common.oops.core.browser.internal.extensions.ForceDarkExtensionTransport
import com.common.oops.core.browser.internal.extensions.GeckoAdBlockerExtensionBridge
import com.common.oops.core.browser.internal.extensions.GeckoForceDarkExtensionBridge
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.model.data.HttpsOnlyMode
import dagger.Lazy
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ContentBlockingController
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class GeckoPrivacyPolicyCoordinatorTest {

    @Test
    fun `allowHttpsOnlyBypassAndReload keeps bypass active across async load and restores on navigation or tab switch`() {
        val appliedModes = mutableListOf<HttpsOnlyMode>()
        val dispatchedLoads = mutableListOf<String>()
        val coordinator = createCoordinator(
            appliedModes = appliedModes,
            dispatchedLoads = dispatchedLoads,
        )
        coordinator.setHttpsOnlyMode(HttpsOnlyMode.ALL_TABS)
        appliedModes.clear()

        val session = GeckoSession()
        coordinator.allowHttpsOnlyBypassAndReload(
            tabId = "tab-1",
            failingUrl = "https://http-only.example/login",
            session = session,
        )

        // Global HTTPS-Only must remain OFF until location changes away or tab switches.
        assertEquals(listOf("http://http-only.example/login"), dispatchedLoads)
        assertEquals(listOf(HttpsOnlyMode.OFF), appliedModes)
        assertTrue(coordinator.hasHttpsOnlyBypassForHost("tab-1", "http-only.example"))

        // Committing the exempted HTTP location keeps the bypass intact for same-host navigation.
        coordinator.onLocationUpdated("tab-1", "http://http-only.example/dashboard")
        assertEquals(listOf(HttpsOnlyMode.OFF), appliedModes)

        // Switching to a non-exempt tab immediately restores ALL_TABS.
        coordinator.onTabSelected("tab-2", "secure.example")
        assertEquals(listOf(HttpsOnlyMode.OFF, HttpsOnlyMode.ALL_TABS), appliedModes)

        // Switching back to tab-1 on the exempted host re-enables the scoped bypass.
        coordinator.onTabSelected("tab-1", "http-only.example")
        assertEquals(HttpsOnlyMode.OFF, appliedModes.last())

        // Navigating to a different host in tab-1 restores ALL_TABS.
        coordinator.onLocationUpdated("tab-1", "https://other.example/")
        assertEquals(HttpsOnlyMode.ALL_TABS, appliedModes.last())

        // Closing the bypassed tab clears its exception entry and restores runtime mode.
        coordinator.allowHttpsOnlyBypassAndReload("tab-1", "https://http-only.example/", session)
        assertEquals(HttpsOnlyMode.OFF, appliedModes.last())
        coordinator.onTabClosed("tab-1")
        assertFalse(coordinator.hasHttpsOnlyBypassForHost("tab-1", "http-only.example"))
        assertEquals(HttpsOnlyMode.ALL_TABS, appliedModes.last())
    }

    private fun createCoordinator(
        appliedModes: MutableList<HttpsOnlyMode>,
        dispatchedLoads: MutableList<String>,
    ): GeckoPrivacyPolicyCoordinator {
        val scope = TestScope()
        val dispatcher = object : MainThreadDispatcher {
            override fun run(block: () -> Unit) = block()

            override fun post(block: () -> Unit) = block()
        }
        val permissionStore = SessionPermissionStore()
        val storageGateway = object : EngineStorageGateway {
            override suspend fun getPermissions(origin: String, isPrivate: Boolean): List<ContentPermission> = emptyList()
            override suspend fun getAllPermissions(): List<ContentPermission> = emptyList()
            override suspend fun setPermission(permission: ContentPermission, value: Int, isPrivate: Boolean) = Unit
            override suspend fun setPermissionByType(origin: String, permissionType: Int, value: Int, isPrivate: Boolean) = Unit
            override suspend fun clearData(flags: Long): Result<Unit> = Result.success(Unit)
            override suspend fun clearDataFromHostOrBaseDomain(domain: String, flags: Long): Result<Unit> = Result.success(Unit)
            override suspend fun getCookieBannerModeForDomain(domain: String, isPrivate: Boolean): Int? = null
            override suspend fun setCookieBannerModeForDomain(domain: String, mode: Int, isPrivate: Boolean) = Unit
            override suspend fun removeCookieBannerModeForDomain(domain: String, isPrivate: Boolean) = Unit
            override suspend fun getContentBlockingLog(session: EngineSessionAdapter): List<ContentBlockingController.LogEntry> = emptyList()
        }
        val adBlockerBridge = GeckoAdBlockerExtensionBridge(
            runOnMainThread = dispatcher::run,
            transport = object : AdBlockerExtensionTransport {
                override fun ensureInstalled(
                    onPortConnected: (AdBlockerNativePort) -> Unit,
                    onPortDisconnected: (AdBlockerNativePort) -> Unit,
                    onBlockedCount: (url: String, count: Int) -> Unit,
                    onInstallFailed: () -> Unit,
                ) = Unit
            },
        )
        val forceDarkBridge = GeckoForceDarkExtensionBridge(
            runOnMainThread = dispatcher::run,
            transport = object : ForceDarkExtensionTransport {
                override fun ensureBuiltIn(onResult: (ForceDarkExtensionHandle?) -> Unit) = Unit
                override fun findInstalled(onResult: (ForceDarkExtensionHandle?) -> Unit) = Unit
                override fun enable(handle: ForceDarkExtensionHandle) = Unit
                override fun disable(handle: ForceDarkExtensionHandle) = Unit
                override fun allowInPrivateBrowsing(handle: ForceDarkExtensionHandle) = Unit
            },
        )
        return GeckoPrivacyPolicyCoordinator(
            runtime = Lazy<GeckoRuntime> { error("Runtime should not be accessed directly when seams are overridden") },
            mainThreadDispatcher = dispatcher,
            sessionPermissionStore = permissionStore,
            siteSecurityController = GeckoSiteSecurityController(storageGateway, permissionStore, scope) { null },
            adBlockerBridge = adBlockerBridge,
            forceDarkBridge = forceDarkBridge,
            applyRuntimeHttpsOnlyMode = { mode -> appliedModes += mode },
            dispatchBypassLoad = { _, url -> dispatchedLoads += url },
        )
    }
}
