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
package com.common.oops.core.browser.internal.security

import com.common.oops.core.browser.SiteSecurityController
import com.common.oops.core.browser.internal.engine.EngineSessionAdapter
import com.common.oops.core.browser.internal.engine.EngineStorageGateway
import com.common.oops.core.model.browser.SitePermissionEntry
import com.common.oops.core.model.browser.SitePermissionScope
import com.common.oops.core.model.browser.SitePermissionState
import com.common.oops.core.model.browser.SiteSecurityInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import java.util.concurrent.ConcurrentHashMap

/**
 * Facade coordinating per-tab [SiteSecurityInfo] tracking and persistent site permissions /
 * tracking / cookie banner exceptions via [SiteSecurityStateTracker] and [GeckoSitePermissionsStorage].
 */
internal class GeckoSiteSecurityController(
    storageGateway: EngineStorageGateway,
    sessionPermissionStore: SessionPermissionStore,
    private val appScope: CoroutineScope,
    private val getSelectedTabId: () -> String?,
) : SiteSecurityController {
    private val stateTracker = SiteSecurityStateTracker(getSelectedTabId = getSelectedTabId)
    private val permissionsStorage = GeckoSitePermissionsStorage(
        storageGateway = storageGateway,
        sessionPermissionStore = sessionPermissionStore,
    )
    private val blockingGateway = storageGateway
    private val pendingLogJobs = ConcurrentHashMap<String, Job>()
    private val pendingLogSessions = ConcurrentHashMap<String, EngineSessionAdapter>()

    override val activeSiteSecurityState: StateFlow<SiteSecurityInfo?> = stateTracker.activeSiteSecurityState

    fun onActiveTabChanged(tabId: String?) = stateTracker.onActiveTabChanged(tabId)

    fun onTabClosed(tabId: String) {
        pendingLogJobs.remove(tabId)?.cancel()
        pendingLogSessions.remove(tabId)
        stateTracker.onTabClosed(tabId)
    }

    fun recordHttpsOnlyException(tabId: String, host: String) = stateTracker.recordHttpsOnlyException(tabId, host)

    fun isHttpsOnlyExempt(tabId: String, host: String): Boolean = stateTracker.isHttpsOnlyExempt(tabId, host)

    fun onLocationChange(
        tabId: String,
        url: String,
        perms: List<ContentPermission>,
        isPrivate: Boolean,
    ) {
        pendingLogJobs.remove(tabId)?.cancel()
        pendingLogSessions.remove(tabId)
        val baseDomain = stateTracker.onLocationChange(tabId, url, perms, isPrivate)
        if (baseDomain.isNotBlank()) {
            appScope.launch {
                val exempt = permissionsStorage.isCookieBannerSiteExempt(baseDomain, isPrivate)
                if (exempt) {
                    stateTracker.markCookieBannerSiteExempt(tabId, baseDomain, exempt = true)
                }
            }
        }
    }

    fun onSecurityChange(
        tabId: String,
        url: String,
        isPrivate: Boolean,
        securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
    ) = stateTracker.onSecurityChange(tabId, url, isPrivate, securityInfo)

    fun onContentBlocked(
        tabId: String,
        event: ContentBlocking.BlockEvent,
        session: EngineSessionAdapter? = null,
    ) {
        stateTracker.onContentBlocked(tabId, event)
        if (session != null) {
            scheduleContentBlockingLogRefresh(tabId, session)
        }
    }

    fun onUblockBlockedCount(url: String, count: Int) {
        stateTracker.onUblockBlockedCount(url, count)
    }

    fun scheduleContentBlockingLogRefresh(tabId: String, session: EngineSessionAdapter) {
        pendingLogSessions[tabId] = session
        pendingLogJobs.remove(tabId)?.cancel()
        pendingLogJobs[tabId] = appScope.launch {
            delay(CONTENT_BLOCKING_LOG_DEBOUNCE_MS)
            val targetSession = pendingLogSessions.remove(tabId) ?: session
            refreshContentBlockingLog(tabId, targetSession)
        }
    }

    fun flushContentBlockingLog(tabId: String) {
        val pendingJob = pendingLogJobs.remove(tabId)
        val pendingSession = pendingLogSessions.remove(tabId)
        pendingJob?.cancel()
        if (pendingSession != null) {
            refreshContentBlockingLog(tabId, pendingSession)
        }
    }

    fun refreshContentBlockingLog(tabId: String, session: EngineSessionAdapter) {
        appScope.launch {
            val entries = runCatching { blockingGateway.getContentBlockingLog(session) }.getOrNull() ?: return@launch
            if (entries.isNotEmpty()) {
                stateTracker.applyContentBlockingLog(tabId, entries)
            }
        }
    }

    fun onCookieBannerDetected(tabId: String) = stateTracker.onCookieBannerDetected(tabId)

    fun onCookieBannerHandled(tabId: String) = stateTracker.onCookieBannerHandled(tabId)

    override suspend fun getSitePermissions(origin: String, isPrivate: Boolean): List<SitePermissionEntry> = permissionsStorage.getSitePermissions(origin, isPrivate)

    override suspend fun setSitePermission(
        origin: String,
        scope: SitePermissionScope,
        decision: SitePermissionState,
        isPrivate: Boolean,
    ) = permissionsStorage.setSitePermission(origin, scope, decision, isPrivate)

    override suspend fun setTrackingProtectionException(
        origin: String,
        exempt: Boolean,
        isPrivate: Boolean,
    ) = setTrackingProtectionException(getSelectedTabId(), origin, exempt, isPrivate)

    override suspend fun setCookieBannerException(
        domain: String,
        exempt: Boolean,
        isPrivate: Boolean,
    ) = setCookieBannerException(getSelectedTabId(), domain, exempt, isPrivate)

    suspend fun setTrackingProtectionException(
        tabId: String?,
        origin: String,
        exempt: Boolean,
        isPrivate: Boolean,
    ) {
        permissionsStorage.setTrackingProtectionException(
            origin = origin,
            exempt = exempt,
            isPrivate = isPrivate,
            cachedPermissions = stateTracker.getLocationPermissions(tabId),
        )
        if (tabId != null) {
            stateTracker.updateTrackingProtectionException(tabId, exempt)
        }
    }

    suspend fun setCookieBannerException(
        tabId: String?,
        domain: String,
        exempt: Boolean,
        isPrivate: Boolean,
    ) {
        val updated = permissionsStorage.setCookieBannerException(domain, exempt, isPrivate)
        if (updated && tabId != null) {
            stateTracker.markCookieBannerSiteExempt(
                tabId = tabId,
                baseDomain = SiteSecurityMapper.extractBaseDomain(domain),
                exempt = exempt,
            )
        }
    }

    override suspend fun clearSiteData(domain: String): Result<Unit> = permissionsStorage.clearSiteData(domain)

    internal companion object {
        const val CONTENT_BLOCKING_LOG_DEBOUNCE_MS = 300L
    }
}
