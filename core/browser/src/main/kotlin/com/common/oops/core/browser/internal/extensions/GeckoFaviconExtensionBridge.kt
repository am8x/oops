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
package com.common.oops.core.browser.internal.extensions

import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import dagger.Lazy
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Installs and manages Oops's built-in `oops_favicon` WebExtension, validating page origins
 * before emitting discovered icon URLs to tab state.
 */
internal class GeckoFaviconExtensionBridge(
    private val runtime: Lazy<GeckoRuntime>,
    private val mainThreadDispatcher: MainThreadDispatcher,
) {
    private var faviconExtension: WebExtension? = null
    private var faviconExtensionRequested = false
    private val pendingAttachments = mutableListOf<(WebExtension) -> Unit>()

    fun prewarm() {
        mainThreadDispatcher.run {
            ensureExtensionRequested()
        }
    }

    private fun ensureExtensionRequested() {
        if (faviconExtension != null || faviconExtensionRequested) return
        faviconExtensionRequested = true
        runtime.get().webExtensionController
            .ensureBuiltIn(FAVICON_EXTENSION_LOCATION, FAVICON_EXTENSION_ID)
            .accept(
                { ext ->
                    if (ext != null) {
                        faviconExtension = ext
                        pendingAttachments.forEach { it(ext) }
                        pendingAttachments.clear()
                    } else {
                        faviconExtensionRequested = false
                        pendingAttachments.clear()
                    }
                },
                {
                    faviconExtensionRequested = false
                    pendingAttachments.clear()
                },
            )
    }

    fun attachFaviconExtension(
        session: GeckoSession,
        onFaviconFound: (url: String, pageOrigin: String) -> Unit,
    ) {
        mainThreadDispatcher.run {
            val attach: (WebExtension) -> Unit = { ext ->
                session.webExtensionController.setMessageDelegate(
                    ext,
                    object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            port.setDelegate(
                                object : WebExtension.PortDelegate {
                                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                        val json = message as? JSONObject ?: return
                                        if (json.optString("type") != "oops_favicon") return
                                        val url = json.optString("url").trim()
                                        val pageOrigin = json.optString("pageOrigin").trim()
                                        if (url.isNotEmpty() && pageOrigin.isNotBlank()) {
                                            onFaviconFound(url, pageOrigin)
                                        }
                                    }

                                    override fun onDisconnect(disconnectedPort: WebExtension.Port) = Unit
                                },
                            )
                        }
                    },
                    FAVICON_EXTENSION_NATIVE_APP,
                )
            }
            val existing = faviconExtension
            if (existing != null) {
                attach(existing)
            } else {
                pendingAttachments += attach
                ensureExtensionRequested()
            }
        }
    }

    private companion object {
        const val FAVICON_EXTENSION_LOCATION = "resource://android/assets/oops_favicon/"
        const val FAVICON_EXTENSION_ID = "oops-favicon@common.oops"
        const val FAVICON_EXTENSION_NATIVE_APP = "oopsFavicon"
    }
}
