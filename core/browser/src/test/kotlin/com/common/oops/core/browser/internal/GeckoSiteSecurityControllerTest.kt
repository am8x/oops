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
package com.common.oops.core.browser.internal

import com.common.oops.core.browser.internal.engine.EngineSessionAdapter
import com.common.oops.core.browser.internal.engine.EngineStorageGateway
import com.common.oops.core.browser.internal.engine.GeckoSessionAdapter
import com.common.oops.core.browser.internal.security.GeckoSiteSecurityController
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.browser.internal.security.SiteSecurityMapper
import com.common.oops.core.model.browser.ConnectionSecurityState
import com.common.oops.core.model.browser.CookieBannerPageStatus
import com.common.oops.core.model.browser.PermissionDecision
import com.common.oops.core.model.browser.SitePermissionScope
import com.common.oops.core.model.browser.SitePermissionState
import com.common.oops.core.model.browser.SitePermissionType
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ContentBlockingController
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GeckoSiteSecurityControllerTest {

    @Test
    fun `distinguishedNameOrganization extracts O then OU then CN`() {
        assertThat(
            SiteSecurityMapper.distinguishedNameOrganization("C=US,O=Let's Encrypt,CN=R13"),
        ).isEqualTo("Let's Encrypt")
        assertThat(
            SiteSecurityMapper.distinguishedNameOrganization("OU=Security Org,CN=Example"),
        ).isEqualTo("Security Org")
        assertThat(
            SiteSecurityMapper.distinguishedNameOrganization("CN=Root CA"),
        ).isEqualTo("Root CA")
    }

    @Test
    fun `extractBaseDomain preserves public suffix plus one and guards IPs`() {
        assertThat(SiteSecurityMapper.extractBaseDomain("www.news.bbc.co.uk")).isEqualTo("bbc.co.uk")
        assertThat(SiteSecurityMapper.extractBaseDomain("docs.kotlinlang.org")).isEqualTo("kotlinlang.org")
        assertThat(SiteSecurityMapper.extractBaseDomain("192.168.1.1")).isEqualTo("192.168.1.1")
        assertThat(SiteSecurityMapper.extractBaseDomain("localhost.")).isEqualTo("localhost")
    }

    @Test
    fun `mapSecurityInformation classifies internal, exception, mixed-content, verified, and insecure states`() {
        val dummyInfo = object : GeckoSession.ProgressDelegate.SecurityInformation() {}

        val internal = SiteSecurityMapper.mapSecurityInformation(
            url = "about:config",
            isPrivate = false,
            securityInfo = dummyInfo,
            existing = null,
        )
        assertThat(internal.securityState).isEqualTo(ConnectionSecurityState.INTERNAL)

        val insecure = SiteSecurityMapper.mapSecurityInformation(
            url = "http://example.com/page",
            isPrivate = false,
            securityInfo = dummyInfo,
            existing = null,
        )
        assertThat(insecure.securityState).isEqualTo(ConnectionSecurityState.INSECURE)
        assertThat(insecure.host).isEqualTo("example.com")
        assertThat(insecure.baseDomain).isEqualTo("example.com")

        val exceptionInfo = securityInfo(isSecure = true, isException = true)
        assertThat(SiteSecurityMapper.isSecureForNavigationState("https://example.com", exceptionInfo)).isFalse()
        assertThat(
            SiteSecurityMapper.mapSecurityInformation("https://example.com", false, exceptionInfo, null).securityState,
        ).isEqualTo(ConnectionSecurityState.WARNING_MIXED_OR_EXCEPTION)

        val mixedInfo = securityInfo(
            isSecure = true,
            mixedModePassive = GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED,
        )
        assertThat(SiteSecurityMapper.isSecureForNavigationState("https://example.com", mixedInfo)).isFalse()

        val verifiedInfo = securityInfo(
            isSecure = true,
            securityMode = GeckoSession.ProgressDelegate.SecurityInformation.SECURITY_MODE_VERIFIED,
        )
        assertThat(SiteSecurityMapper.isSecureForNavigationState("https://example.com", verifiedInfo)).isTrue()
    }

    @Test
    fun `permission mapping round-trips values and scopes`() {
        assertThat(
            SiteSecurityMapper.mapGeckoValueToState(ContentPermission.VALUE_ALLOW),
        ).isEqualTo(SitePermissionState.ALLOW)
        assertThat(
            SiteSecurityMapper.mapGeckoValueToState(ContentPermission.VALUE_DENY),
        ).isEqualTo(SitePermissionState.DENY)
        assertThat(
            SiteSecurityMapper.mapGeckoValueToState(ContentPermission.VALUE_PROMPT),
        ).isEqualTo(SitePermissionState.DEFAULT)

        assertThat(
            SiteSecurityMapper.mapStateToGeckoValue(SitePermissionState.ALLOW),
        ).isEqualTo(ContentPermission.VALUE_ALLOW)
        assertThat(
            SiteSecurityMapper.mapPermissionToScope(
                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION,
            ),
        ).isEqualTo(SitePermissionScope.LOCATION)
    }

    @Test
    fun `navigation resets TLS security fields, tracks HTTPS-Only bypass per tab, and aggregates blocking stats`() = runTest {
        val store = SessionPermissionStore()
        store.setDecisions("https://example.com", setOf(SitePermissionType.CAMERA), PermissionDecision.ALLOW)
        val fakeGateway = FakeEngineStorageGateway()
        val scope = TestScope(testScheduler)
        val controller = GeckoSiteSecurityController(
            storageGateway = fakeGateway,
            sessionPermissionStore = store,
            appScope = scope,
            getSelectedTabId = { "tab-1" },
        )

        controller.onLocationChange("tab-1", "https://sub.example.com/path", emptyList(), isPrivate = false)
        controller.onSecurityChange(
            tabId = "tab-1",
            url = "https://sub.example.com/path",
            isPrivate = false,
            securityInfo = securityInfo(
                isSecure = true,
                securityMode = GeckoSession.ProgressDelegate.SecurityInformation.SECURITY_MODE_VERIFIED,
            ),
        )
        assertThat(controller.activeSiteSecurityState.value?.securityState).isEqualTo(ConnectionSecurityState.SECURE_VERIFIED)

        // Navigating to HTTP resets prior verified state cleanly before new TLS state arrives.
        controller.onLocationChange("tab-1", "http://sub.example.com/login", emptyList(), isPrivate = false)
        assertThat(controller.activeSiteSecurityState.value?.securityState).isEqualTo(ConnectionSecurityState.INSECURE)
        assertThat(controller.activeSiteSecurityState.value?.certificateIssuer).isNull()
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(0)

        // HTTPS-Only exception is scoped per tab.
        controller.recordHttpsOnlyException("tab-1", "sub.example.com")
        assertThat(controller.isHttpsOnlyExempt("tab-1", "sub.example.com")).isTrue()
        assertThat(controller.isHttpsOnlyExempt("tab-2", "sub.example.com")).isFalse()

        controller.onContentBlocked(
            "tab-1",
            ContentBlocking.BlockEvent("https://tracker.test/a.js", ContentBlocking.AntiTracking.AD, 0, 0, true),
        )
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(1)

        controller.onCookieBannerDetected("tab-1")
        assertThat(controller.activeSiteSecurityState.value?.cookieBannerStatus)
            .isEqualTo(CookieBannerPageStatus.DETECTED)

        controller.onCookieBannerHandled("tab-1")
        assertThat(controller.activeSiteSecurityState.value?.cookieBannerStatus)
            .isEqualTo(CookieBannerPageStatus.HANDLED)

        // setSitePermission and setTrackingProtectionException write via setPermissionByType even with empty initial storage.
        controller.setSitePermission("https://example.com", SitePermissionScope.NOTIFICATIONS, SitePermissionState.ALLOW, false)
        controller.setTrackingProtectionException("tab-1", "https://example.com", exempt = true, isPrivate = false)
        assertThat(fakeGateway.writtenPermissionsByType).hasSize(2)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `onContentBlocked coalesces burst log fetches and flushContentBlockingLog runs immediately`() = runTest {
        val store = SessionPermissionStore()
        val fakeGateway = FakeEngineStorageGateway()
        val controller = GeckoSiteSecurityController(
            storageGateway = fakeGateway,
            sessionPermissionStore = store,
            appScope = this,
            getSelectedTabId = { "tab-1" },
        )
        val adapter = GeckoSessionAdapter(GeckoSession(), dagger.Lazy { error("runtime unused") })
        controller.onLocationChange("tab-1", "https://example.com", emptyList(), isPrivate = false)

        repeat(5) {
            controller.onContentBlocked(
                tabId = "tab-1",
                event = ContentBlocking.BlockEvent("https://tracker.test/$it.js", ContentBlocking.AntiTracking.AD, 0, 0, true),
                session = adapter,
            )
        }
        assertThat(fakeGateway.contentBlockingLogCalls).isEqualTo(0)

        advanceTimeBy(250L)
        assertThat(fakeGateway.contentBlockingLogCalls).isEqualTo(0)

        advanceTimeBy(100L)
        advanceUntilIdle()
        assertThat(fakeGateway.contentBlockingLogCalls).isEqualTo(1)

        // Burst followed by page-stop flush triggers immediately without waiting 300ms.
        repeat(3) {
            controller.onContentBlocked(
                tabId = "tab-1",
                event = ContentBlocking.BlockEvent("https://tracker.test/next$it.js", ContentBlocking.AntiTracking.AD, 0, 0, true),
                session = adapter,
            )
        }
        controller.flushContentBlockingLog("tab-1")
        advanceUntilIdle()
        assertThat(fakeGateway.contentBlockingLogCalls).isEqualTo(2)
    }

    @Test
    fun `onUblockBlockedCount combines accurately with Gecko blocked count and resets on navigation`() = runTest {
        val store = SessionPermissionStore()
        val controller = GeckoSiteSecurityController(
            storageGateway = FakeEngineStorageGateway(),
            sessionPermissionStore = store,
            appScope = this,
            getSelectedTabId = { "tab-1" },
        )
        controller.onLocationChange("tab-1", "https://example.com/page#section", emptyList(), isPrivate = false)
        controller.onContentBlocked(
            tabId = "tab-1",
            event = ContentBlocking.BlockEvent("https://tracker.test/a.js", ContentBlocking.AntiTracking.AD, 0, 0, true),
        )
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(1)

        controller.onUblockBlockedCount("https://example.com/page", 7)
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(8)

        controller.onUblockBlockedCount("https://example.com/page", 12)
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(13)

        controller.onUblockBlockedCount("https://other.example/", 99)
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(13)

        controller.onLocationChange("tab-1", "https://example.org/", emptyList(), isPrivate = false)
        assertThat(controller.activeSiteSecurityState.value?.blockedTrackerCount).isEqualTo(0)
    }

    private fun securityInfo(
        isSecure: Boolean,
        isException: Boolean = false,
        securityMode: Int = GeckoSession.ProgressDelegate.SecurityInformation.SECURITY_MODE_UNKNOWN,
        mixedModeActive: Int = 0,
        mixedModePassive: Int = 0,
    ): GeckoSession.ProgressDelegate.SecurityInformation {
        val info = object : GeckoSession.ProgressDelegate.SecurityInformation() {}
        GeckoSession.ProgressDelegate.SecurityInformation::class.java.apply {
            getDeclaredField("isSecure").apply {
                isAccessible = true
                setBoolean(info, isSecure)
            }
            getDeclaredField("isException").apply {
                isAccessible = true
                setBoolean(info, isException)
            }
            getDeclaredField("securityMode").apply {
                isAccessible = true
                setInt(info, securityMode)
            }
            getDeclaredField("mixedModeActive").apply {
                isAccessible = true
                setInt(info, mixedModeActive)
            }
            getDeclaredField("mixedModePassive").apply {
                isAccessible = true
                setInt(info, mixedModePassive)
            }
        }
        return info
    }

    private class FakeEngineStorageGateway : EngineStorageGateway {
        data class WrittenPerm(val origin: String, val type: Int, val value: Int, val isPrivate: Boolean)
        val writtenPermissionsByType = mutableListOf<WrittenPerm>()
        var contentBlockingLogCalls = 0

        override suspend fun getPermissions(origin: String, isPrivate: Boolean): List<ContentPermission> = emptyList()
        override suspend fun getAllPermissions(): List<ContentPermission> = emptyList()
        override suspend fun setPermission(permission: ContentPermission, value: Int, isPrivate: Boolean) = Unit
        override suspend fun setPermissionByType(origin: String, permissionType: Int, value: Int, isPrivate: Boolean) {
            writtenPermissionsByType += WrittenPerm(origin, permissionType, value, isPrivate)
        }
        override suspend fun clearData(flags: Long): Result<Unit> = Result.success(Unit)
        override suspend fun clearDataFromHostOrBaseDomain(domain: String, flags: Long): Result<Unit> = Result.success(Unit)
        override suspend fun getCookieBannerModeForDomain(domain: String, isPrivate: Boolean): Int? = null
        override suspend fun setCookieBannerModeForDomain(domain: String, mode: Int, isPrivate: Boolean) = Unit
        override suspend fun removeCookieBannerModeForDomain(domain: String, isPrivate: Boolean) = Unit
        override suspend fun getContentBlockingLog(session: EngineSessionAdapter): List<ContentBlockingController.LogEntry> {
            contentBlockingLogCalls++
            return emptyList()
        }
    }
}
