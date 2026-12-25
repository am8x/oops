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
package com.common.oops.core.browser.internal.engine

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeckoSessionStatePolicyTest {

    @Test
    fun `blank-only about blank history is not restorable state`() {
        val blankState = """{"history":{"entries":[{"url":"about:blank","triggeringPrincipal_base64":"eyIzIjp7fX0="}],"requestedIndex":0,"fromIdx":-1,"index":1}}"""
        assertTrue(GeckoSessionStatePolicy.isBlankOnlyHistory(blankState))
        assertFalse(GeckoSessionStatePolicy.hasRestorableContent(blankState))
        assertFalse(GeckoSessionStatePolicy.hasRestorableContent(null))
        assertFalse(GeckoSessionStatePolicy.hasRestorableContent(""))
    }

    @Test
    fun `real page history with or without about blank entry stays restorable`() {
        val realState = """{"history":{"entries":[{"url":"about:blank"},{"url":"https://www.theverge.com/"}],"requestedIndex":1}}"""
        assertFalse(GeckoSessionStatePolicy.isBlankOnlyHistory(realState))
        assertTrue(GeckoSessionStatePolicy.hasRestorableContent(realState))
        assertTrue(GeckoSessionStatePolicy.hasRestorableContent("""{"history":{"entries":[{"url":"https://example.org"}],"index":1}}"""))
    }

    @Test
    fun `transient initial blank snapshot never overwrites restored tab state`() {
        val blankState = """{"history":{"entries":[{"url":"about:blank"}],"index":1}}"""
        assertTrue(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = blankState,
                currentTabUrl = "https://www.theverge.com/",
                isInitialLoad = true,
            ),
        )
        assertTrue(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = blankState,
                currentTabUrl = "https://www.theverge.com/",
                isInitialLoad = false,
            ),
        )
        assertFalse(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = """{"history":{"entries":[{"url":"https://www.theverge.com/"}],"index":1}}""",
                currentTabUrl = "https://www.theverge.com/",
                isInitialLoad = true,
            ),
        )
    }

    @Test
    fun `multiple about blank history entries remain blank only and non restorable`() {
        val state = """{"history":{"entries":[{"url":"about:blank"},{"url":"about:blank"}],"index":1}}"""
        assertTrue(GeckoSessionStatePolicy.isBlankOnlyHistory(state))
        assertFalse(GeckoSessionStatePolicy.hasRestorableContent(state))
    }

    @Test
    fun `initial blank state is ignored even before a real tab URL exists`() {
        val blankState = """{"history":{"entries":[{"url":"about:blank"}],"index":1}}"""
        assertTrue(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = blankState,
                currentTabUrl = "",
                isInitialLoad = true,
            ),
        )
        assertFalse(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = blankState,
                currentTabUrl = "",
                isInitialLoad = false,
            ),
        )
    }

    @Test
    fun `real history entry after about blank is not treated as blank only`() {
        val state = """{"history":{"entries":[{"url":"about:blank"},{"url":"https://example.org/private-page"}],"index":1}}"""
        assertFalse(GeckoSessionStatePolicy.isBlankOnlyHistory(state))
        assertTrue(GeckoSessionStatePolicy.hasRestorableContent(state))
        assertFalse(
            GeckoSessionStatePolicy.shouldIgnoreSessionStateUpdate(
                serializedState = state,
                currentTabUrl = "about:blank",
                isInitialLoad = true,
            ),
        )
    }
}
