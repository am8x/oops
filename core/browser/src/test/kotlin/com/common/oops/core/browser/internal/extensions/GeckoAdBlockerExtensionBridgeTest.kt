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

import com.common.oops.core.model.data.AdBlockerPolicy
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class GeckoAdBlockerExtensionBridgeTest {

    @Test
    fun `buffers latest policy until native port connects and installs once`() {
        val transport = FakeAdBlockerTransport()
        val bridge = GeckoAdBlockerExtensionBridge(
            runOnMainThread = { it() },
            transport = transport,
        )

        bridge.setPolicy(AdBlockerPolicy(globalEnabled = true, allowlistedHosts = setOf("a.com")))
        bridge.setPolicy(
            AdBlockerPolicy(
                globalEnabled = false,
                enabledOverrideHosts = setOf("b.com", "a.com"),
            ),
        )

        assertEquals(1, transport.installCalls)
        assertTrue(transport.sentMessages.isEmpty())

        transport.connectPort()

        assertEquals(1, transport.sentMessages.size)
        val payload = transport.sentMessages.single()
        assertEquals("setPolicy", payload.getString("type"))
        assertFalse(payload.getBoolean("globalEnabled"))
        assertEquals(
            listOf("a.com", "b.com"),
            payload.getJSONArray("enabledOverrideHosts").let { arr ->
                List(arr.length()) { arr.getString(it) }
            },
        )
    }

    @Test
    fun `pushes immediately when port is already connected and stops on disconnect`() {
        val transport = FakeAdBlockerTransport()
        val bridge = GeckoAdBlockerExtensionBridge(
            runOnMainThread = { it() },
            transport = transport,
        )

        bridge.setPolicy(AdBlockerPolicy(globalEnabled = true))
        transport.connectPort()
        assertEquals(1, transport.sentMessages.size)

        bridge.setPolicy(AdBlockerPolicy(globalEnabled = true, allowlistedHosts = setOf("site.org")))
        assertEquals(2, transport.sentMessages.size)
        assertEquals("site.org", transport.sentMessages.last().getJSONArray("allowlistedHosts").getString(0))

        transport.disconnectCurrentPort()
        bridge.setPolicy(AdBlockerPolicy(globalEnabled = false))
        assertEquals(2, transport.sentMessages.size)
    }

    private class FakeAdBlockerTransport : AdBlockerExtensionTransport {
        var installCalls = 0
        val sentMessages = mutableListOf<JSONObject>()
        private var onConnected: ((AdBlockerNativePort) -> Unit)? = null
        private var onDisconnected: ((AdBlockerNativePort) -> Unit)? = null
        private var onInstallFailed: (() -> Unit)? = null
        private var currentPort: AdBlockerNativePort? = null

        override fun ensureInstalled(
            onPortConnected: (AdBlockerNativePort) -> Unit,
            onPortDisconnected: (AdBlockerNativePort) -> Unit,
            onBlockedCount: (url: String, count: Int) -> Unit,
            onInstallFailed: () -> Unit,
        ) {
            installCalls++
            onConnected = onPortConnected
            onDisconnected = onPortDisconnected
            this.onInstallFailed = onInstallFailed
        }

        fun connectPort() {
            val port = object : AdBlockerNativePort {
                override fun postMessage(message: JSONObject) {
                    sentMessages += message
                }
            }
            currentPort = port
            onConnected?.invoke(port)
        }

        fun disconnectCurrentPort() {
            currentPort?.let { onDisconnected?.invoke(it) }
            currentPort = null
        }
    }
}
