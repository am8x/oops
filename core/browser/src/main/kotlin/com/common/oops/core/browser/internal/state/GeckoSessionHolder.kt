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
package com.common.oops.core.browser.internal.state

import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Mutable per-tab GeckoView session binding and transient navigation bookkeeping.
 */
internal class GeckoSessionHolder(
    var session: GeckoSession? = null,
    var isInitialLoad: Boolean = true,
    var pageLoadingUrl: String? = null,
    var awaitingExternalOpen: Boolean = false,
    var zoomPort: WebExtension.Port? = null,
    initialLastKnownSessionState: String? = null,
    @Volatile var persistedSessionStateSignature: Long? = null,
) {
    @Volatile
    var lastKnownSessionState: String? = initialLastKnownSessionState
        set(value) {
            field = value
            lastKnownSessionStateSignature = value?.let(::sessionStateSignature)
        }

    @Volatile
    var lastKnownSessionStateSignature: Long? =
        initialLastKnownSessionState?.let(::sessionStateSignature)
}

internal fun sessionStateSignature(serializedState: String): Long = (serializedState.length.toLong() shl 32) or (serializedState.hashCode().toLong() and 0xffffffffL)
