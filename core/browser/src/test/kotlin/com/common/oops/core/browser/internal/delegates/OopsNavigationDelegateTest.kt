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

import com.common.oops.core.browser.internal.delegates.OopsNavigationDelegate
import com.common.oops.core.model.browser.BrowserError
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.NavigationTrigger
import org.junit.Test
import org.mozilla.geckoview.WebRequestError
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OopsNavigationDelegateTest {

    @Test
    fun `blocked schemes file resource javascript are denied everywhere`() {
        for (scheme in listOf("file:///etc/passwd", "RESOURCE://gre/res/icon.png", "javascript:alert(1)")) {
            assertEquals(
                OopsNavigationDelegate.RequestDecision.BLOCKED_SCHEME,
                OopsNavigationDelegate.evaluateLoadRequest(
                    uri = scheme,
                    isSubframe = false,
                    isPrivate = false,
                    isRedirect = false,
                    hasUserGesture = true,
                ),
            )
            assertEquals(
                OopsNavigationDelegate.RequestDecision.BLOCKED_SCHEME,
                OopsNavigationDelegate.evaluateLoadRequest(
                    uri = scheme,
                    isSubframe = true,
                    isPrivate = true,
                    isRedirect = true,
                    hasUserGesture = true,
                ),
            )
        }
    }

    @Test
    fun `subframe non-browser schemes require user gesture`() {
        assertEquals(
            OopsNavigationDelegate.RequestDecision.BLOCKED_SCHEME,
            OopsNavigationDelegate.evaluateLoadRequest(
                uri = "intent://scan/#Intent;scheme=zxing;end",
                isSubframe = true,
                isPrivate = false,
                isRedirect = false,
                hasUserGesture = false,
            ),
        )
        assertEquals(
            OopsNavigationDelegate.RequestDecision.EXTERNAL_APP,
            OopsNavigationDelegate.evaluateLoadRequest(
                uri = "mailto:hello@example.com",
                isSubframe = true,
                isPrivate = false,
                isRedirect = false,
                hasUserGesture = true,
            ),
        )
        assertEquals(
            OopsNavigationDelegate.RequestDecision.EXTERNAL_APP,
            OopsNavigationDelegate.evaluateLoadRequest(
                uri = "tel:+15551234",
                isSubframe = false,
                isPrivate = false,
                isRedirect = false,
                hasUserGesture = false,
            ),
        )
        assertEquals(
            OopsNavigationDelegate.RequestDecision.BLOCKED_SCHEME,
            OopsNavigationDelegate.evaluateLoadRequest(
                uri = "tel:+15551234",
                isSubframe = false,
                isPrivate = true,
                isRedirect = false,
                hasUserGesture = false,
            ),
        )
        assertEquals(
            OopsNavigationDelegate.RequestDecision.EXTERNAL_APP,
            OopsNavigationDelegate.evaluateLoadRequest(
                uri = "tel:+15551234",
                isSubframe = false,
                isPrivate = true,
                isRedirect = true,
                hasUserGesture = false,
            ),
        )
    }

    @Test
    fun `supported browser schemes and extension URL detection`() {
        for (url in listOf(
            "https://example.org",
            "http://localhost:8080",
            "about:blank",
            "data:text/html,hi",
            "blob:https://example.org/123",
            "view-source:https://example.org",
            "moz-extension://uuid/popup.html",
        )) {
            assertEquals(
                OopsNavigationDelegate.RequestDecision.ALLOW,
                OopsNavigationDelegate.evaluateLoadRequest(
                    uri = url,
                    isSubframe = false,
                    isPrivate = false,
                    isRedirect = false,
                    hasUserGesture = false,
                ),
            )
        }
        assertTrue(OopsNavigationDelegate.isExtensionUrl("moz-extension://1234/page.html"))
        assertFalse(OopsNavigationDelegate.isExtensionUrl("https://example.org"))
    }

    @Test
    fun `initial about blank location changes are ignored until a real location arrives`() {
        assertTrue(OopsNavigationDelegate.shouldIgnoreInitialLocationChange(isInitialLoad = true, url = "about:blank"))
        assertFalse(OopsNavigationDelegate.shouldIgnoreInitialLocationChange(isInitialLoad = false, url = "about:blank"))
        assertFalse(
            OopsNavigationDelegate.shouldIgnoreInitialLocationChange(
                isInitialLoad = true,
                url = "https://www.theverge.com/",
            ),
        )
    }

    @Test
    fun `all 28 WebRequestError constants map exhaustively to semantic BrowserErrorType`() {
        val codes = listOf(
            WebRequestError.ERROR_OFFLINE to BrowserErrorType.OFFLINE,
            WebRequestError.ERROR_UNKNOWN_HOST to BrowserErrorType.UNKNOWN_HOST,
            WebRequestError.ERROR_UNKNOWN_PROXY_HOST to BrowserErrorType.UNKNOWN_HOST,
            WebRequestError.ERROR_NET_TIMEOUT to BrowserErrorType.TIMEOUT,
            WebRequestError.ERROR_NET_INTERRUPT to BrowserErrorType.TIMEOUT,
            WebRequestError.ERROR_NET_RESET to BrowserErrorType.TIMEOUT,
            WebRequestError.ERROR_REDIRECT_LOOP to BrowserErrorType.TIMEOUT,
            WebRequestError.ERROR_CONNECTION_REFUSED to BrowserErrorType.CONNECTION_REFUSED,
            WebRequestError.ERROR_PROXY_CONNECTION_REFUSED to BrowserErrorType.CONNECTION_REFUSED,
            WebRequestError.ERROR_PORT_BLOCKED to BrowserErrorType.CONNECTION_REFUSED,
            WebRequestError.ERROR_UNKNOWN_SOCKET_TYPE to BrowserErrorType.CONNECTION_REFUSED,
            WebRequestError.ERROR_HTTPS_ONLY to BrowserErrorType.HTTPS_ONLY,
            WebRequestError.ERROR_SECURITY_SSL to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_SECURITY_BAD_CERT to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_BAD_HSTS_CERT to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_UNSAFE_CONTENT_TYPE to BrowserErrorType.SECURITY,
            WebRequestError.ERROR_MALFORMED_URI to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_FILE_NOT_FOUND to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_FILE_ACCESS_DENIED to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_CORRUPTED_CONTENT to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_INVALID_CONTENT_ENCODING to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_CONTENT_CRASHED to BrowserErrorType.MALFORMED_URI,
            WebRequestError.ERROR_UNKNOWN_PROTOCOL to BrowserErrorType.UNSUPPORTED_PROTOCOL,
            WebRequestError.ERROR_UNKNOWN to BrowserErrorType.UNKNOWN,
        )
        assertEquals(28, codes.size)
        for ((code, expected) in codes) {
            assertEquals(expected, WebRequestErrorMapper.mapErrorType(code))
        }
        assertEquals(
            BrowserErrorType.entries.toSet(),
            codes.map { (code, _) -> WebRequestErrorMapper.mapErrorType(code) }.toSet(),
        )
        assertEquals(BrowserErrorType.UNKNOWN, WebRequestErrorMapper.mapErrorType(Int.MAX_VALUE))
        assertEquals(BrowserErrorType.UNKNOWN, WebRequestErrorMapper.mapErrorType(-1))
    }

    @Test
    fun `BrowserError carries only failing url and type with no raw detail or code field`() {
        val fieldNames = BrowserError::class.java.declaredFields.map { it.name }.toSet()
        assertTrue(fieldNames.containsAll(setOf("failingUrl", "type")))
        assertFalse(fieldNames.any { it.contains("detail", ignoreCase = true) })
        assertFalse(fieldNames.any { it.contains("code", ignoreCase = true) })

        val error = BrowserError(
            failingUrl = "https://example.org/missing",
            type = BrowserErrorType.UNKNOWN_HOST,
        )
        assertEquals("https://example.org/missing", error.failingUrl)
        assertEquals(BrowserErrorType.UNKNOWN_HOST, error.type)
    }

    @Test
    fun `same document fragment links classify as InPageFragment across section top and encoded fragments`() {
        val base = "https://example.org/article?lang=en"
        for (dest in listOf("$base#section-2", "$base#top", "$base#", "$base#caf%C3%A9")) {
            assertEquals(
                NavigationTrigger.InPageFragment,
                OopsNavigationDelegate.classifyNavigationTrigger(
                    sourceUrl = base,
                    destinationUrl = dest,
                    hasUserGesture = true,
                ),
                dest,
            )
        }
        assertEquals(
            NavigationTrigger.LinkTap,
            OopsNavigationDelegate.classifyNavigationTrigger(
                sourceUrl = base,
                destinationUrl = "https://example.org/other",
                hasUserGesture = true,
            ),
        )
        assertEquals(
            NavigationTrigger.LinkTap,
            OopsNavigationDelegate.classifyNavigationTrigger(
                sourceUrl = base,
                destinationUrl = "$base?lang=fr",
                hasUserGesture = true,
            ),
        )
    }

    @Test
    fun `non page actions target blank download external scheme and script interception bypass feedback`() {
        val base = "https://example.org/article"
        val cases = listOf(
            OopsNavigationDelegate.classifyNavigationTrigger(base, "https://example.org/next", targetWindowNew = true),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "https://example.org/file.bin", opensDownload = true),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "mailto:test@example.org", opensExternalScheme = true),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "tel:+15551234"),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "https://example.org/third", interceptedByScript = true),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "javascript:void(0)"),
            OopsNavigationDelegate.classifyNavigationTrigger(base, "intent://scan/#Intent;scheme=zxing;end"),
        )
        for (trigger in cases) {
            assertEquals(NavigationTrigger.NonPageAction, trigger)
        }
    }
}
