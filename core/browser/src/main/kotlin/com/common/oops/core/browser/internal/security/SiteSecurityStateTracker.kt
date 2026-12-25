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

import com.common.oops.core.model.browser.ConnectionSecurityState
import com.common.oops.core.model.browser.CookieBannerPageStatus
import com.common.oops.core.model.browser.SiteSecurityInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ContentBlockingController
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.PERMISSION_TRACKING
import java.util.concurrent.ConcurrentHashMap

/**
 * Maintains per-tab [SiteSecurityInfo] state, resetting TLS identity/certificate fields on every
 * navigation and aggregating tracker blocking statistics.
 */
internal class SiteSecurityStateTracker(
    private val getSelectedTabId: () -> String?,
) {
    private val securityByTabId = ConcurrentHashMap<String, SiteSecurityInfo>()
    private val locationUrlByTabId = ConcurrentHashMap<String, String>()
    private val geckoBlockedByTabId = ConcurrentHashMap<String, Int>()
    private val ublockBlockedByTabId = ConcurrentHashMap<String, Int>()
    private val locationPermsByTabId = ConcurrentHashMap<String, List<ContentPermission>>()
    private val httpsOnlyExceptionsByTabId = ConcurrentHashMap<String, MutableSet<String>>()

    private val _activeSiteSecurityState = MutableStateFlow<SiteSecurityInfo?>(null)
    val activeSiteSecurityState: StateFlow<SiteSecurityInfo?> = _activeSiteSecurityState.asStateFlow()

    fun getLocationPermissions(tabId: String?): List<ContentPermission> = tabId?.let { locationPermsByTabId[it] }.orEmpty()

    fun onActiveTabChanged(tabId: String?) {
        _activeSiteSecurityState.value = tabId?.let { securityByTabId[it] }
    }

    fun onTabClosed(tabId: String) {
        securityByTabId.remove(tabId)
        locationUrlByTabId.remove(tabId)
        geckoBlockedByTabId.remove(tabId)
        ublockBlockedByTabId.remove(tabId)
        locationPermsByTabId.remove(tabId)
        httpsOnlyExceptionsByTabId.remove(tabId)
        if (getSelectedTabId() == null) {
            _activeSiteSecurityState.value = null
        }
    }

    fun recordHttpsOnlyException(tabId: String, host: String) {
        val normalizedHost = host.trim().lowercase()
        if (normalizedHost.isEmpty()) return
        httpsOnlyExceptionsByTabId.computeIfAbsent(tabId) { ConcurrentHashMap.newKeySet() }.add(normalizedHost)
        updateTabSecurity(tabId) { info ->
            if (info.host.equals(normalizedHost, ignoreCase = true)) {
                info.copy(isHttpsOnlyException = true)
            } else {
                info
            }
        }
    }

    fun isHttpsOnlyExempt(tabId: String, host: String): Boolean {
        val normalizedHost = host.trim().lowercase()
        return normalizedHost.isNotEmpty() &&
            httpsOnlyExceptionsByTabId[tabId]?.contains(normalizedHost) == true
    }

    fun onLocationChange(
        tabId: String,
        url: String,
        perms: List<ContentPermission>,
        isPrivate: Boolean,
    ): String {
        locationPermsByTabId[tabId] = perms
        locationUrlByTabId[tabId] = url
        geckoBlockedByTabId[tabId] = 0
        ublockBlockedByTabId[tabId] = 0
        val host = SiteSecurityMapper.extractHost(url)
        val isInternal = SiteSecurityMapper.isInternalUrl(url)
        val origin = if (isInternal) "" else SessionPermissionStore.extractOrigin(url)
        val baseDomain = if (isInternal) "" else SiteSecurityMapper.extractBaseDomain(host)
        val isTrackingExempt = perms.any {
            it.permission == PERMISSION_TRACKING && it.value == ContentPermission.VALUE_ALLOW
        }

        // Security invariant: always reset TLS securityState, certificateIssuer, certificateSubject,
        // and tracker/cookie counts on navigation so previous-page cert details never leak forward.
        val resetInfo = SiteSecurityInfo(
            origin = origin,
            host = if (isInternal) "" else host,
            baseDomain = baseDomain,
            securityState = if (isInternal) ConnectionSecurityState.INTERNAL else ConnectionSecurityState.INSECURE,
            certificateIssuer = null,
            certificateSubject = null,
            isTrackingProtectionException = isTrackingExempt,
            blockedTrackerCount = 0,
            loadedTrackerCount = 0,
            replacedTrackerCount = 0,
            cookieBannerStatus = CookieBannerPageStatus.NONE,
            isCookieBannerException = false,
            isHttpsOnlyException = !isInternal && isHttpsOnlyExempt(tabId, host),
            isPrivate = isPrivate,
        )
        putAndPublish(tabId, resetInfo)
        return baseDomain
    }

    fun onSecurityChange(
        tabId: String,
        url: String,
        isPrivate: Boolean,
        securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
    ) {
        val mapped = SiteSecurityMapper.mapSecurityInformation(
            url = url,
            isPrivate = isPrivate,
            securityInfo = securityInfo,
            existing = securityByTabId[tabId],
        )
        putAndPublish(tabId, mapped)
    }

    fun onContentBlocked(tabId: String, event: ContentBlocking.BlockEvent) {
        if (event.isBlocking) {
            val nextGecko = (geckoBlockedByTabId[tabId] ?: 0) + 1
            geckoBlockedByTabId[tabId] = nextGecko
            val ublock = ublockBlockedByTabId[tabId] ?: 0
            updateTabSecurity(tabId) { info ->
                info.copy(blockedTrackerCount = nextGecko + ublock)
            }
        } else {
            updateTabSecurity(tabId) { info ->
                info.copy(loadedTrackerCount = info.loadedTrackerCount + 1)
            }
        }
    }

    fun applyContentBlockingLog(
        tabId: String,
        entries: List<ContentBlockingController.LogEntry>,
    ) {
        val summary = SiteSecurityMapper.summarizeContentBlockingLogs(entries)
        val nextGecko = maxOf(geckoBlockedByTabId[tabId] ?: 0, summary.blockedCount)
        geckoBlockedByTabId[tabId] = nextGecko
        val ublock = ublockBlockedByTabId[tabId] ?: 0
        updateTabSecurity(tabId) { info ->
            info.copy(
                blockedTrackerCount = nextGecko + ublock,
                loadedTrackerCount = maxOf(info.loadedTrackerCount, summary.loadedCount),
                replacedTrackerCount = maxOf(info.replacedTrackerCount, summary.replacedCount),
            )
        }
    }

    fun onUblockBlockedCount(url: String, count: Int) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || count < 0) return
        val normalizedTarget = cleanUrl.substringBefore('#')
        val matchingTabs = locationUrlByTabId.entries.filter { (_, tabUrl) ->
            tabUrl.substringBefore('#') == normalizedTarget
        }.map { it.key }
        for (tabId in matchingTabs) {
            ublockBlockedByTabId[tabId] = count
            val gecko = geckoBlockedByTabId[tabId] ?: 0
            updateTabSecurity(tabId) { info ->
                info.copy(blockedTrackerCount = gecko + count)
            }
        }
    }

    fun onCookieBannerDetected(tabId: String) {
        updateTabSecurity(tabId) { info ->
            if (info.cookieBannerStatus == CookieBannerPageStatus.SITE_EXEMPTED ||
                info.cookieBannerStatus == CookieBannerPageStatus.HANDLED
            ) {
                info
            } else {
                info.copy(cookieBannerStatus = CookieBannerPageStatus.DETECTED)
            }
        }
    }

    fun onCookieBannerHandled(tabId: String) {
        updateTabSecurity(tabId) { info ->
            if (info.cookieBannerStatus == CookieBannerPageStatus.SITE_EXEMPTED) {
                info
            } else {
                info.copy(cookieBannerStatus = CookieBannerPageStatus.HANDLED)
            }
        }
    }

    fun markCookieBannerSiteExempt(tabId: String, baseDomain: String, exempt: Boolean) {
        updateTabSecurity(tabId) { info ->
            if (info.baseDomain.equals(baseDomain, ignoreCase = true) || baseDomain.isBlank()) {
                info.copy(
                    isCookieBannerException = exempt,
                    cookieBannerStatus = if (exempt) CookieBannerPageStatus.SITE_EXEMPTED else CookieBannerPageStatus.NONE,
                )
            } else {
                info
            }
        }
    }

    fun updateTrackingProtectionException(tabId: String, exempt: Boolean) {
        updateTabSecurity(tabId) { it.copy(isTrackingProtectionException = exempt) }
    }

    fun snapshotForTab(tabId: String): SiteSecurityInfo? = securityByTabId[tabId]

    private fun putAndPublish(tabId: String, info: SiteSecurityInfo) {
        securityByTabId[tabId] = info
        if (getSelectedTabId() == tabId) {
            _activeSiteSecurityState.value = info
        }
    }

    private fun updateTabSecurity(
        tabId: String,
        transform: (SiteSecurityInfo) -> SiteSecurityInfo,
    ) {
        val current = securityByTabId[tabId] ?: return
        putAndPublish(tabId, transform(current))
    }
}
