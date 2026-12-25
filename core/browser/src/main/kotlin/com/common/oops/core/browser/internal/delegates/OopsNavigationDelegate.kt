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

import android.net.Uri
import com.common.oops.core.browser.internal.controller.GeckoBrowserController
import com.common.oops.core.browser.internal.finder.FindInPageMapper
import com.common.oops.core.browser.internal.security.SessionPermissionStore
import com.common.oops.core.model.browser.BrowserExternalUriEvent
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.model.browser.isSameDocumentFragmentNavigation
import kotlinx.coroutines.flow.MutableSharedFlow
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebRequestError
import java.util.Locale

internal class OopsNavigationDelegate(
    private val tabId: String,
    private val controller: GeckoBrowserController,
    private val externalUriEvents: MutableSharedFlow<BrowserExternalUriEvent>,
) : GeckoSession.NavigationDelegate {

    @Volatile
    private var lastLoadRequestUri: String = ""

    @Volatile
    var appRedirectUrl: String = ""
        private set

    override fun onLocationChange(
        session: GeckoSession,
        url: String?,
        perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
        hasUserGesture: Boolean,
    ) {
        if (url == null) return
        if (shouldIgnoreInitialLocationChange(controller.isInitialLoad(tabId), url)) return

        val pendingRedirect = appRedirectUrl
        if (pendingRedirect.isNotEmpty() && url == pendingRedirect) {
            appRedirectUrl = ""
            session.goBack()
            return
        }

        controller.markNonInitialLoad(tabId)
        val previousSnapshotUrl = controller.currentUrlForTab(tabId)
        val isSameDocumentFragment = isSameDocumentFragmentNavigation(previousSnapshotUrl, url)
        // Replace any stale initial about:blank loading marker once a real location arrives
        // (notably after restoring a persisted session state). Same-document fragment changes
        // keep the existing document load state intact.
        if (!isSameDocumentFragment) {
            controller.setPageLoadingUrl(tabId, url)
        }
        val defaultFavicon = deriveDefaultFaviconUrl(url)
        val newHost = Uri.parse(url).host
        val previousSnapshotHost = previousSnapshotUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it).host }
        var urlChanged = false
        controller.updateTabRecord(tabId) { record ->
            val previousUrl = record.sessionState.currentUrl
            urlChanged = previousUrl != url
            val currentHost = if (previousUrl == previousSnapshotUrl) {
                previousSnapshotHost
            } else {
                null
            }
            val nextFavicon = if (currentHost != null && currentHost == newHost && !record.faviconUrl.isNullOrBlank()) {
                record.faviconUrl
            } else {
                defaultFavicon
            }
            record.copy(
                faviconUrl = nextFavicon,
                sessionState = record.sessionState.copy(
                    currentUrl = url,
                    title = if (urlChanged && !isSameDocumentFragment) "" else record.sessionState.title,
                    error = if (isSameDocumentFragment) record.sessionState.error else null,
                    findInPage = if (urlChanged && !isSameDocumentFragment) {
                        FindInPageMapper.cleared()
                    } else {
                        record.sessionState.findInPage
                    },
                ),
            )
        }
        if (urlChanged && !isSameDocumentFragment) {
            val origin = SessionPermissionStore.extractOrigin(url)
            controller.onCrossOriginNavigation(tabId, origin)
            controller.clearFinderForTab(tabId)
            controller.emitVisitedPageIfNormal(tabId, url, "")
        }
        controller.onLocationSecurityUpdated(tabId, url, perms)
    }

    override fun onLoadRequest(
        session: GeckoSession,
        request: GeckoSession.NavigationDelegate.LoadRequest,
    ): GeckoResult<AllowOrDeny> {
        val currentUrl = controller.currentUrlForTab(tabId)
        if (isExtensionUrl(currentUrl) != isExtensionUrl(request.uri)) {
            controller.resetInitialLoad(tabId)
        }
        if (request.hasUserGesture) {
            lastLoadRequestUri = ""
        }

        val decision = evaluateLoadRequest(
            uri = request.uri,
            isSubframe = false,
            isPrivate = controller.isTabPrivate(tabId),
            isRedirect = request.isRedirect,
            hasUserGesture = request.hasUserGesture,
        )
        if (decision == RequestDecision.ALLOW) {
            appRedirectUrl = ""
            val targetNewWindow = request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
            val trigger = classifyNavigationTrigger(
                sourceUrl = currentUrl,
                destinationUrl = request.uri,
                targetWindowNew = targetNewWindow,
                isRedirect = request.isRedirect,
                hasUserGesture = request.hasUserGesture,
                opensExternalScheme = false,
            )
            if (trigger == NavigationTrigger.NonPageAction) {
                controller.onNonPageAction(tabId)
            } else if (!request.isRedirect) {
                controller.onNavigationRequested(tabId, trigger)
            }
            lastLoadRequestUri = request.uri
            return GeckoResult.allow()
        }
        controller.onNonPageAction(tabId)
        if (decision == RequestDecision.EXTERNAL_APP) {
            appRedirectUrl = lastLoadRequestUri
            externalUriEvents.tryEmit(
                BrowserExternalUriEvent(
                    uri = request.uri,
                    isPrivate = controller.isTabPrivate(tabId),
                    hasUserGesture = request.hasUserGesture,
                ),
            )
        } else {
            appRedirectUrl = ""
        }
        lastLoadRequestUri = request.uri
        return GeckoResult.deny()
    }

    override fun onSubframeLoadRequest(
        session: GeckoSession,
        request: GeckoSession.NavigationDelegate.LoadRequest,
    ): GeckoResult<AllowOrDeny> {
        if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
            return GeckoResult.allow()
        }
        val decision = evaluateLoadRequest(
            uri = request.uri,
            isSubframe = true,
            isPrivate = controller.isTabPrivate(tabId),
            isRedirect = request.isRedirect,
            hasUserGesture = request.hasUserGesture,
        )
        return if (decision == RequestDecision.ALLOW) {
            GeckoResult.allow()
        } else {
            GeckoResult.deny()
        }
    }

    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
        controller.updateTabSessionState(tabId) { it.copy(canGoBack = canGoBack) }
    }

    override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
        controller.updateTabSessionState(tabId) { it.copy(canGoForward = canGoForward) }
    }

    override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
        if (uri.isNotBlank()) {
            val scheme = Uri.parse(uri).scheme?.lowercase(Locale.ROOT)
            if (scheme != null && scheme in BLOCKED_SCHEMES) {
                return GeckoResult.fromValue(null)
            }
            if (scheme != null && scheme !in BROWSER_SCHEMES) {
                externalUriEvents.tryEmit(
                    BrowserExternalUriEvent(
                        uri = uri,
                        isPrivate = controller.isTabPrivate(tabId),
                    ),
                )
                return GeckoResult.fromValue(null)
            }
        }
        val childSession = controller.openChildTabFromNewSession(
            parentTabId = tabId,
            initialUrl = uri,
        )
        return GeckoResult.fromValue(childSession)
    }

    override fun onLoadError(
        session: GeckoSession,
        uri: String?,
        error: WebRequestError,
    ): GeckoResult<String> {
        val errorType = WebRequestErrorMapper.mapErrorType(error.code)
        controller.onLoadError(tabId, uri, errorType)
        return GeckoResult.fromValue(null)
    }

    private fun deriveDefaultFaviconUrl(url: String): String? = Companion.deriveDefaultFaviconUrl(url)

    internal enum class RequestDecision {
        ALLOW,
        BLOCKED_SCHEME,
        EXTERNAL_APP,
    }

    internal companion object {
        const val ABOUT_BLANK = "about:blank"
        const val MOZ_EXTENSION_SCHEME = "moz-extension://"

        // Matches Firefox `GeckoEngineSession.BLOCKED_SCHEMES` (Bug 1684761 & 1684947).
        val BLOCKED_SCHEMES = setOf("file", "resource", "javascript")

        val BROWSER_SCHEMES = setOf(
            "http",
            "https",
            "about",
            "data",
            "blob",
            "view-source",
            "moz-extension",
        )

        fun isExtensionUrl(url: String?): Boolean = url?.startsWith(MOZ_EXTENSION_SCHEME, ignoreCase = true) == true

        /**
         * Matches Firefox `GeckoEngineSession.initialLoad`: a freshly opened Gecko session emits an
         * initial `about:blank` location change that must be ignored so it cannot overwrite the
         * URL, title, or favicon of restored tabs while their session state is being restored.
         */
        fun shouldIgnoreInitialLocationChange(isInitialLoad: Boolean, url: String): Boolean = isInitialLoad && url == ABOUT_BLANK

        fun deriveDefaultFaviconUrl(url: String): String? {
            val parsed = Uri.parse(url)
            val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val authority = parsed.encodedAuthority ?: return null
            return "$scheme://$authority/favicon.ico"
        }

        fun evaluateLoadRequest(
            uri: String,
            isSubframe: Boolean,
            isPrivate: Boolean,
            isRedirect: Boolean,
            hasUserGesture: Boolean,
        ): RequestDecision {
            val scheme = extractScheme(uri)
            if (scheme != null && scheme in BLOCKED_SCHEMES) {
                return RequestDecision.BLOCKED_SCHEME
            }
            if (scheme != null && scheme !in BROWSER_SCHEMES) {
                return if (isSubframe && !hasUserGesture) {
                    RequestDecision.BLOCKED_SCHEME
                } else if (isPrivate && !hasUserGesture && !isRedirect) {
                    RequestDecision.BLOCKED_SCHEME
                } else {
                    RequestDecision.EXTERNAL_APP
                }
            }
            return RequestDecision.ALLOW
        }

        /**
         * Classifies a main-frame load request into the typed navigation trigger. Non-page
         * actions (`target=_blank`, external schemes, downloads, script-intercepted) bypass
         * feedback entirely; same-document fragment changes map to [NavigationTrigger.InPageFragment].
         */
        fun classifyNavigationTrigger(
            sourceUrl: String?,
            destinationUrl: String,
            targetWindowNew: Boolean = false,
            isRedirect: Boolean = false,
            hasUserGesture: Boolean = false,
            opensExternalScheme: Boolean = false,
            opensDownload: Boolean = false,
            interceptedByScript: Boolean = false,
        ): NavigationTrigger {
            if (targetWindowNew || opensExternalScheme || opensDownload || interceptedByScript) {
                return NavigationTrigger.NonPageAction
            }
            val scheme = extractScheme(destinationUrl)
            if (scheme != null && scheme !in BROWSER_SCHEMES) {
                return NavigationTrigger.NonPageAction
            }
            if (!sourceUrl.isNullOrBlank() && isSameDocumentFragmentNavigation(sourceUrl, destinationUrl)) {
                return NavigationTrigger.InPageFragment
            }
            if (isRedirect || hasUserGesture) return NavigationTrigger.LinkTap
            return NavigationTrigger.LinkTap
        }

        internal fun extractScheme(uri: String): String? {
            val colonIdx = uri.indexOf(':')
            if (colonIdx <= 0) return null
            val candidate = uri.substring(0, colonIdx).trim()
            if (candidate.any { !it.isLetterOrDigit() && it != '+' && it != '-' && it != '.' }) {
                return null
            }
            return candidate.lowercase(Locale.ROOT)
        }
    }
}
