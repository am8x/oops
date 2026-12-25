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
package com.common.oops.core.model.browser

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationFeedbackModelsTest {

    @Test
    fun `defaults are idle with no indicator cover or reveal`() {
        val state = NavigationFeedbackState()
        assertEquals(0L, state.eventId)
        assertNull(state.trigger)
        assertEquals(NavigationPhase.Idle, state.phase)
        assertFalse(state.showLoadingIndicator)
        assertEquals(0, state.progress)
        assertFalse(state.allowColdStartCover)
        assertFalse(state.revealBottomBar)
        assertFalse(state.suppressIndicatorForSubFrame)
    }

    @Test
    fun `factory clamps progress and enforces trigger phase combinations`() {
        val clampedHigh = NavigationFeedbackState.of(
            eventId = 3L,
            trigger = NavigationTrigger.LinkTap,
            phase = NavigationPhase.Activated,
            showLoadingIndicator = true,
            progress = 240,
        )
        assertEquals(100, clampedHigh.progress)
        assertTrue(clampedHigh.showLoadingIndicator)
        assertFalse(clampedHigh.allowColdStartCover)

        val clampedLow = NavigationFeedbackState.of(
            eventId = 3L,
            trigger = NavigationTrigger.LinkTap,
            phase = NavigationPhase.Activated,
            showLoadingIndicator = true,
            progress = -10,
        )
        assertEquals(0, clampedLow.progress)
        assertEquals(0, clampedLow.normalized().progress)

        val nonPage = NavigationFeedbackState.of(
            eventId = 4L,
            trigger = NavigationTrigger.NonPageAction,
            phase = NavigationPhase.Activated,
            showLoadingIndicator = true,
            progress = 50,
            allowColdStartCover = true,
        )
        assertFalse(nonPage.showLoadingIndicator)
        assertFalse(nonPage.allowColdStartCover)
        assertEquals(NavigationPhase.Idle, nonPage.normalized().phase)

        val idle = NavigationFeedbackState.of(
            eventId = 5L,
            trigger = NavigationTrigger.LinkTap,
            phase = NavigationPhase.Idle,
            showLoadingIndicator = true,
            progress = 0,
        )
        assertFalse(idle.showLoadingIndicator)
    }

    @Test
    fun `cover is only permitted for new tab restore and crash recovery`() {
        val allowed = setOf(
            NavigationTrigger.NewTabOpen,
            NavigationTrigger.TabRestore,
            NavigationTrigger.CrashRecovery,
        )
        for (trigger in NavigationTrigger.entries) {
            val state = NavigationFeedbackState.of(
                eventId = 1L,
                trigger = trigger,
                phase = NavigationPhase.Activated,
                showLoadingIndicator = trigger != NavigationTrigger.NonPageAction,
                progress = 0,
                allowColdStartCover = true,
                revealBottomBar = true,
            )
            assertEquals(trigger in allowed, state.allowColdStartCover, "cover for $trigger")
            if (trigger == NavigationTrigger.NonPageAction) {
                assertFalse(state.showLoadingIndicator)
                assertFalse(state.revealBottomBar)
            }
        }
    }

    @Test
    fun `invalid progress and idle indicator combinations are rejected at construction`() {
        assertFailsWith<IllegalArgumentException> {
            NavigationFeedbackState(progress = 101)
        }
        assertFailsWith<IllegalArgumentException> {
            NavigationFeedbackState(progress = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            NavigationFeedbackState(phase = NavigationPhase.Idle, showLoadingIndicator = true)
        }
        assertFailsWith<IllegalArgumentException> {
            NavigationFeedbackState(
                trigger = NavigationTrigger.NonPageAction,
                phase = NavigationPhase.Activated,
                showLoadingIndicator = true,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            NavigationFeedbackState(
                trigger = NavigationTrigger.LinkTap,
                phase = NavigationPhase.Activated,
                allowColdStartCover = true,
            )
        }
    }

    @Test
    fun `same document fragment classification handles section top empty and encoded fragments`() {
        val base = "https://example.org/page?x=1"
        assertTrue(isSameDocumentFragmentNavigation(base, "$base#section-2"))
        assertTrue(isSameDocumentFragmentNavigation(base, "$base#top"))
        assertTrue(isSameDocumentFragmentNavigation(base, "$base#"))
        assertTrue(isSameDocumentFragmentNavigation("$base#section-1", "$base#section-2"))
        assertTrue(isSameDocumentFragmentNavigation(base, "$base#caf%C3%A9"))
        assertFalse(isSameDocumentFragmentNavigation(base, base))
        assertFalse(isSameDocumentFragmentNavigation(base, "https://example.org/other#section-2"))
        assertFalse(isSameDocumentFragmentNavigation(base, "https://example.org/page?x=2#section-2"))
        assertFalse(isSameDocumentFragmentNavigation(base, "https://other.org/page?x=1#section-2"))
        assertFalse(isSameDocumentFragmentNavigation("", "$base#section-2"))
        assertEquals(
            NavigationTrigger.InPageFragment,
            classifySameDocumentFragment(base, "$base#section-2"),
        )
        assertNull(classifySameDocumentFragment(base, "https://example.org/other"))
    }

    @Test
    fun `ActiveTabProgressState gains feedback default preserving existing fields`() {
        val legacy = ActiveTabProgressState(
            tabId = "tab-1",
            isLoading = true,
            progress = 40,
            hasPaintedFirstFrame = false,
            pagePaintSequence = 2,
        )
        assertEquals(NavigationFeedbackState(), legacy.feedback)
        val feedback = NavigationFeedbackState.of(
            eventId = 2L,
            trigger = NavigationTrigger.SearchCommit,
            phase = NavigationPhase.EngineLoading,
            showLoadingIndicator = true,
            progress = 40,
            revealBottomBar = true,
        )
        val extended = legacy.copy(feedback = feedback)
        assertEquals("tab-1", extended.tabId)
        assertTrue(extended.isLoading)
        assertEquals(40, extended.progress)
        assertFalse(extended.hasPaintedFirstFrame)
        assertEquals(2, extended.pagePaintSequence)
        assertEquals(feedback, extended.feedback)
    }
}
