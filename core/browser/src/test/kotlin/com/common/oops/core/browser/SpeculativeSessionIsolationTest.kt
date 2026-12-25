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
package com.common.oops.core.browser

import com.common.oops.core.browser.internal.engine.SpeculativeSessionHolder
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeculativeSessionIsolationTest {

    private class FakeSession(val isPrivate: Boolean, val isDesktop: Boolean) {
        var preparedWithUrl: String? = null
        var closed = false
        var opened = false
    }

    @Test
    fun `speculative preparation never carries query content or crosses private mode`() {
        val created = mutableListOf<FakeSession>()
        val holder = SpeculativeSessionHolder(
            createSession = { isPrivate, isDesktop ->
                FakeSession(isPrivate, isDesktop).also { created += it }
            },
            openSession = { it.opened = true },
            closeSession = { it.closed = true },
        )

        // Preparation for a normal draft sends no URL/query content into the session.
        assertTrue(holder.prepare(isPrivate = false))
        assertEquals(1, created.size)
        assertNull(created[0].preparedWithUrl)
        assertTrue(created[0].opened)

        // Private committed tab must not consume a normal speculative session.
        assertNull(holder.consumeIfMatches(isPrivate = true, isDesktopMode = false))
        assertTrue(holder.hasSession(isPrivate = false, isDesktopMode = false))

        // Switching sheet draft to private replaces the speculative session with a private one.
        assertTrue(holder.prepare(isPrivate = true))
        assertEquals(2, created.size)
        assertTrue(created[0].closed)
        assertTrue(created[1].isPrivate)
        assertNull(holder.consumeIfMatches(isPrivate = false, isDesktopMode = false))
        assertTrue(holder.hasSession(isPrivate = true, isDesktopMode = false))

        // Private session can never be consumed by normal mode and clears on discard.
        holder.clear()
        assertTrue(created[1].closed)
        assertFalse(holder.hasSession())
        assertNull(created[1].preparedWithUrl)
    }

    @Test
    fun `desktop mismatch leaves speculation reusable only for matching mode`() {
        val created = mutableListOf<FakeSession>()
        val holder = SpeculativeSessionHolder(
            createSession = { isPrivate, isDesktop ->
                FakeSession(isPrivate, isDesktop).also { created += it }
            },
            openSession = { it.opened = true },
            closeSession = { it.closed = true },
        )
        assertTrue(holder.prepare(isPrivate = false, isDesktopMode = true))
        assertNull(holder.consumeIfMatches(isPrivate = false, isDesktopMode = false))
        assertTrue(holder.hasSession(isPrivate = false, isDesktopMode = true))
        assertTrue(holder.prepare(isPrivate = false, isDesktopMode = true))
        assertEquals(1, created.size)
        val consumed = holder.consumeIfMatches(isPrivate = false, isDesktopMode = true)
        assertTrue(consumed != null && consumed.isDesktop && consumed.opened)
        assertNull(holder.consumeIfMatches(isPrivate = false, isDesktopMode = true))
    }
}
