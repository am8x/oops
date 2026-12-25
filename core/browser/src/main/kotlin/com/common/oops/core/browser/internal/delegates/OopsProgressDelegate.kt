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
package com.common.oops.core.browser.internal.delegates

import com.common.oops.core.browser.internal.controller.GeckoBrowserController
import com.common.oops.core.browser.internal.engine.GeckoSessionStatePolicy
import com.common.oops.core.browser.internal.security.SiteSecurityMapper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class OopsProgressDelegate(
    private val tabId: String,
    private val controller: GeckoBrowserController,
    private val appScope: CoroutineScope? = null,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : GeckoSession.ProgressDelegate {

    private val pendingSessionState =
        AtomicReference<GeckoSession.SessionState?>(null)
    private val sessionStateDrainScheduled = AtomicBoolean(false)

    override fun onPageStart(session: GeckoSession, url: String) {
        controller.setPageLoadingUrl(tabId, url)
        if (shouldIgnorePageStart(url)) return
        controller.clearFindInPageForTab(tabId)
        controller.onPageStarted(tabId, PROGRESS_START)
    }

    override fun onProgressChange(session: GeckoSession, progress: Int) {
        if (shouldIgnoreProgressChange(controller.pageLoadingUrl(tabId))) return
        controller.onProgressChanged(tabId, progress.coerceIn(0, PROGRESS_STOP))
    }

    override fun onPageStop(session: GeckoSession, success: Boolean) {
        val pageUrl = controller.pageLoadingUrl(tabId)
        if (shouldIgnorePageStop(isInitialLoad = controller.isInitialLoad(tabId), pageLoadingUrl = pageUrl)) {
            return
        }
        val currentUrl = controller.currentUrlForTab(tabId)
        val hasRealPage = !shouldIgnorePageStart(pageUrl) || !shouldIgnorePageStart(currentUrl)

        controller.onPageStopped(
            tabId = tabId,
            success = success,
            hasRealPage = hasRealPage,
            progressStop = PROGRESS_STOP,
        )
        val canRecordCompletion = shouldRecordCompletedPage(
            pageLoadingUrl = pageUrl,
            currentTabUrl = currentUrl,
            success = success,
        )
        if (!shouldMarkFirstFramePainted(
                pageLoadingUrl = pageUrl,
                currentTabUrl = currentUrl,
                success = success,
                isInitialLoad = controller.isInitialLoad(tabId),
            )
        ) {
            return
        }
        controller.markFirstFramePainted(tabId)
        if (canRecordCompletion) {
            val currentTitle = controller.currentTitleForTab(tabId)
            controller.emitVisitedPageIfNormal(tabId, currentUrl, currentTitle)
            controller.captureThumbnailIfSelected(tabId)
        }
    }

    override fun onSecurityChange(
        session: GeckoSession,
        securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
    ) {
        if (controller.isInitialLoad(tabId) && securityInfo.origin?.startsWith(MOZ_NULL_PRINCIPAL) == true) {
            return
        }

        val currentUrl = controller.currentUrlForTab(tabId)
        val isSecure = SiteSecurityMapper.isSecureForNavigationState(currentUrl, securityInfo)
        controller.updateTabSessionState(tabId) { state ->
            state.copy(isSecure = isSecure)
        }
        controller.onSecurityChanged(tabId, securityInfo)
    }

    override fun onSessionStateChange(
        session: GeckoSession,
        sessionState: GeckoSession.SessionState,
    ) {
        if (appScope != null) {
            scheduleSerializedSessionState(appScope, sessionState)
        } else {
            val serialized = sessionState.toString()
            if (GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                    serializedState = serialized,
                    currentTabUrl = controller.currentUrlForTab(tabId),
                    isInitialLoad = controller.isInitialLoad(tabId),
                )
            ) {
                return
            }
            controller.updateSerializedSessionState(tabId, serialized)
        }
    }

    /**
     * Coalesces bursts of session-state snapshots into a single latest-state serialization pass
     * so rapid title/scroll/progress callbacks do not allocate a coroutine and stringify every
     * intermediate state off the main thread.
     */
    private fun scheduleSerializedSessionState(
        scope: CoroutineScope,
        sessionState: GeckoSession.SessionState,
    ) {
        pendingSessionState.set(sessionState)
        if (!sessionStateDrainScheduled.compareAndSet(false, true)) return
        scope.launch(defaultDispatcher) {
            while (true) {
                val next = pendingSessionState.getAndSet(null)
                if (next == null) {
                    sessionStateDrainScheduled.set(false)
                    if (pendingSessionState.get() == null ||
                        !sessionStateDrainScheduled.compareAndSet(false, true)
                    ) {
                        return@launch
                    }
                    continue
                }
                val serialized = next.toString()
                if (GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                        serializedState = serialized,
                        currentTabUrl = controller.currentUrlForTab(tabId),
                        isInitialLoad = controller.isInitialLoad(tabId),
                    )
                ) {
                    continue
                }
                controller.updateSerializedSessionState(tabId, serialized)
            }
        }
    }

    internal companion object {
        const val ABOUT_BLANK = "about:blank"
        const val MOZ_NULL_PRINCIPAL = "moz-nullprincipal:"
        const val PROGRESS_START = 25
        const val PROGRESS_STOP = 100

        fun shouldIgnorePageStart(url: String?): Boolean = url.isNullOrBlank() || url == ABOUT_BLANK

        fun shouldIgnorePageStop(isInitialLoad: Boolean, pageLoadingUrl: String?): Boolean = isInitialLoad && pageLoadingUrl == ABOUT_BLANK

        fun shouldIgnoreProgressChange(pageLoadingUrl: String?): Boolean = pageLoadingUrl.isNullOrBlank() || pageLoadingUrl == ABOUT_BLANK

        /**
         * Resolves the document URL that actually owns the first contentful paint. A restored
         * session can leave the initial `about:blank` page-start URL behind until the restored
         * location arrives, so ignore ignored sentinel URLs and fall back to the tab's real URL.
         */
        fun resolveFirstPaintPageUrl(pageLoadingUrl: String?, currentTabUrl: String?): String? {
            val loading = pageLoadingUrl?.takeIf { !shouldIgnorePageStart(it) }
            if (loading != null) return loading
            return currentTabUrl?.takeIf { !shouldIgnorePageStart(it) }
        }

        fun shouldMarkFirstFramePainted(
            pageLoadingUrl: String?,
            currentTabUrl: String?,
            success: Boolean,
            isInitialLoad: Boolean,
        ): Boolean {
            if (!success) return false
            if (resolveFirstPaintPageUrl(pageLoadingUrl, currentTabUrl) == null) return false
            val loadingIsReal = !shouldIgnorePageStart(pageLoadingUrl)
            val currentIsReal = !shouldIgnorePageStart(currentTabUrl)
            return loadingIsReal || (currentIsReal && !isInitialLoad)
        }

        fun shouldRecordCompletedPage(
            pageLoadingUrl: String?,
            currentTabUrl: String?,
            success: Boolean,
        ): Boolean = success &&
            !shouldIgnorePageStart(pageLoadingUrl) &&
            !shouldIgnorePageStart(currentTabUrl)
    }
}
