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
package com.common.oops.core.browser.internal.navigation

import com.common.oops.core.model.browser.NavigationTrigger
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavigationLoadFeedbackPolicyTest {

    private data class Row(
        val trigger: NavigationTrigger,
        val hasLiveSurface: Boolean,
        val hasEngineProgress: Boolean,
        val barHiddenMode: BarHiddenMode,
        val expectedShow: Boolean,
        val expectedCover: Boolean,
        val expectedReveal: Boolean,
    )

    @Test
    fun `trigger table controls indicator cover and reveal decisions`() {
        val rows = listOf(
            Row(NavigationTrigger.NewTabOpen, false, false, BarHiddenMode.Visible, true, true, false),
            Row(NavigationTrigger.NewTabOpen, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.NewTabOpen, false, false, BarHiddenMode.ScrollHidden, true, true, true),
            Row(NavigationTrigger.NewTabOpen, false, false, BarHiddenMode.FullscreenHidden, true, true, true),
            Row(NavigationTrigger.NewTabOpen, false, false, BarHiddenMode.TransientHidden, true, true, true),
            Row(NavigationTrigger.TabRestore, false, false, BarHiddenMode.Visible, true, true, false),
            Row(NavigationTrigger.CrashRecovery, false, false, BarHiddenMode.ScrollHidden, true, true, true),
            Row(NavigationTrigger.TabRestore, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.SearchCommit, false, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.SearchCommit, false, false, BarHiddenMode.ScrollHidden, true, false, true),
            Row(NavigationTrigger.LinkTap, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.LinkTap, true, false, BarHiddenMode.ScrollHidden, true, false, true),
            Row(NavigationTrigger.LinkTap, true, false, BarHiddenMode.FullscreenHidden, true, false, true),
            Row(NavigationTrigger.InPageFragment, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.InPageFragment, true, true, BarHiddenMode.ScrollHidden, true, false, true),
            Row(NavigationTrigger.AddressBarCommit, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.Reload, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.BackForward, true, false, BarHiddenMode.TransientHidden, true, false, true),
            Row(NavigationTrigger.RetryLoad, true, false, BarHiddenMode.Visible, true, false, false),
            Row(NavigationTrigger.NonPageAction, false, false, BarHiddenMode.Visible, false, false, false),
            Row(NavigationTrigger.NonPageAction, false, true, BarHiddenMode.FullscreenHidden, false, false, false),
        )
        for (row in rows) {
            for (isPrivate in listOf(false, true)) {
                val decision = NavigationLoadFeedbackPolicy.decideOnActivation(
                    trigger = row.trigger,
                    hasLiveRenderedSurface = row.hasLiveSurface,
                    hasEngineProgress = row.hasEngineProgress,
                    barHiddenMode = row.barHiddenMode,
                    isPrivate = isPrivate,
                )
                val ctx = "trigger=${row.trigger} live=${row.hasLiveSurface} bar=${row.barHiddenMode} private=$isPrivate"
                assertTrue(decision.showLoadingIndicator == row.expectedShow, "show: $ctx")
                assertTrue(decision.allowColdStartCover == row.expectedCover, "cover: $ctx")
                assertTrue(decision.revealBottomBar == row.expectedReveal, "reveal: $ctx")
                assertFalse(decision.suppressIndicatorForSubFrame, "activation never suppresses: $ctx")
            }
        }
    }

    @Test
    fun `completion before first rendered frame suppresses indicator and cover`() {
        for (trigger in NavigationTrigger.entries) {
            val event = NavigationEvent(tabId = "t1", eventId = 1L, trigger = trigger)
            val subFrame = NavigationLoadFeedbackPolicy.decideOnCompletion(event, completedBeforeFirstRenderedFrame = true)
            assertFalse(subFrame.showLoadingIndicator)
            assertFalse(subFrame.allowColdStartCover)
            assertFalse(subFrame.revealBottomBar)
            assertTrue(subFrame.suppressIndicatorForSubFrame == (trigger != NavigationTrigger.NonPageAction))
            val shown = NavigationLoadFeedbackPolicy.decideOnCompletion(event, completedBeforeFirstRenderedFrame = false)
            assertFalse(shown.showLoadingIndicator)
            assertFalse(shown.allowColdStartCover)
            assertFalse(shown.revealBottomBar)
            assertFalse(shown.suppressIndicatorForSubFrame)
        }
    }

    @Test
    fun `activated state respects idle and non page invariants`() {
        val state = NavigationLoadFeedbackPolicy.activatedState(
            eventId = 7L,
            trigger = NavigationTrigger.NewTabOpen,
            hasLiveRenderedSurface = false,
            hasEngineProgress = false,
            barHiddenMode = BarHiddenMode.Visible,
            isPrivate = true,
        )
        assertTrue(state.showLoadingIndicator)
        assertTrue(state.allowColdStartCover)
        assertTrue(state.revealBottomBar.not())

        val nonPage = NavigationLoadFeedbackPolicy.activatedState(
            eventId = 8L,
            trigger = NavigationTrigger.NonPageAction,
            hasLiveRenderedSurface = false,
            hasEngineProgress = false,
            barHiddenMode = BarHiddenMode.ScrollHidden,
            isPrivate = false,
        )
        assertFalse(nonPage.showLoadingIndicator)
        assertFalse(nonPage.allowColdStartCover)
        assertFalse(nonPage.revealBottomBar)
    }
}
