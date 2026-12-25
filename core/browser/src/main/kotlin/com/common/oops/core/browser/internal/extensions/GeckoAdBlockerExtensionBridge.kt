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
import com.common.oops.core.model.data.AdBlockerPolicy
import dagger.Lazy
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

internal interface AdBlockerNativePort {
    fun postMessage(message: JSONObject)
}

internal interface AdBlockerExtensionTransport {
    fun ensureInstalled(
        onPortConnected: (AdBlockerNativePort) -> Unit,
        onPortDisconnected: (AdBlockerNativePort) -> Unit,
        onBlockedCount: (url: String, count: Int) -> Unit = { _, _ -> },
        onInstallFailed: () -> Unit = {},
    )
}

/**
 * Installs and manages Oops's bundled uBlock Origin built-in WebExtension, pushes
 * [AdBlockerPolicy] updates over the `oopsUblockBridge` native messaging port, and forwards
 * per-page blocked request counts back to site security tracking.
 */
internal class GeckoAdBlockerExtensionBridge internal constructor(
    private val runOnMainThread: (() -> Unit) -> Unit,
    private val transport: AdBlockerExtensionTransport,
    private val onBlockedCount: (url: String, count: Int) -> Unit = { _, _ -> },
) {
    constructor(
        runtime: Lazy<GeckoRuntime>,
        mainThreadDispatcher: MainThreadDispatcher,
        onBlockedCount: (url: String, count: Int) -> Unit = { _, _ -> },
    ) : this(
        runOnMainThread = mainThreadDispatcher::run,
        transport = GeckoWebExtensionAdBlockerTransport(runtime),
        onBlockedCount = onBlockedCount,
    )

    @Volatile
    private var latestPolicy: AdBlockerPolicy = AdBlockerPolicy()

    private var installRequested = false
    private var activePort: AdBlockerNativePort? = null

    fun setPolicy(policy: AdBlockerPolicy) {
        latestPolicy = policy
        runOnMainThread {
            if (!installRequested) {
                installRequested = true
                transport.ensureInstalled(
                    onPortConnected = { port ->
                        activePort = port
                        port.postMessage(toPolicyPayload(latestPolicy))
                    },
                    onPortDisconnected = { port ->
                        if (activePort === port) {
                            activePort = null
                        }
                    },
                    onBlockedCount = onBlockedCount,
                    onInstallFailed = {
                        installRequested = false
                    },
                )
            }
            activePort?.postMessage(toPolicyPayload(latestPolicy))
        }
    }

    internal companion object {
        const val UBLOCK_EXTENSION_LOCATION = "resource://android/assets/ublock_origin/"
        const val UBLOCK_EXTENSION_ID = "uBlock0@raymondhill.net"
        const val UBLOCK_NATIVE_APP = "oopsUblockBridge"

        fun toPolicyPayload(policy: AdBlockerPolicy): JSONObject = JSONObject()
            .put("type", "setPolicy")
            .put("globalEnabled", policy.globalEnabled)
            .put("allowlistedHosts", JSONArray(policy.allowlistedHosts.sorted()))
            .put("enabledOverrideHosts", JSONArray(policy.enabledOverrideHosts.sorted()))
    }
}

private class GeckoWebExtensionAdBlockerTransport(
    private val runtime: Lazy<GeckoRuntime>,
) : AdBlockerExtensionTransport {
    override fun ensureInstalled(
        onPortConnected: (AdBlockerNativePort) -> Unit,
        onPortDisconnected: (AdBlockerNativePort) -> Unit,
        onBlockedCount: (url: String, count: Int) -> Unit,
        onInstallFailed: () -> Unit,
    ) {
        val controller = runtime.get().webExtensionController
        controller.ensureBuiltIn(
            GeckoAdBlockerExtensionBridge.UBLOCK_EXTENSION_LOCATION,
            GeckoAdBlockerExtensionBridge.UBLOCK_EXTENSION_ID,
        ).accept(
            { ext ->
                if (ext == null) {
                    onInstallFailed()
                    return@accept
                }
                if (!ext.metaData.enabled) {
                    controller.enable(ext, WebExtensionController.EnableSource.USER)
                }
                if (!ext.metaData.allowedInPrivateBrowsing) {
                    controller.setAllowedInPrivateBrowsing(ext, true)
                }
                ext.setMessageDelegate(
                    object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            val nativePort = object : AdBlockerNativePort {
                                override fun postMessage(message: JSONObject) {
                                    port.postMessage(message)
                                }
                            }
                            port.setDelegate(
                                object : WebExtension.PortDelegate {
                                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                        val json = message as? JSONObject ?: return
                                        if (json.optString("type") != "blockedCount") return
                                        val url = json.optString("url").trim()
                                        val count = json.optInt("count", -1)
                                        if (url.isNotEmpty() && count >= 0) {
                                            onBlockedCount(url, count)
                                        }
                                    }

                                    override fun onDisconnect(disconnectedPort: WebExtension.Port) {
                                        onPortDisconnected(nativePort)
                                    }
                                },
                            )
                            onPortConnected(nativePort)
                        }
                    },
                    GeckoAdBlockerExtensionBridge.UBLOCK_NATIVE_APP,
                )
            },
            {
                onInstallFailed()
            },
        )
    }
}
