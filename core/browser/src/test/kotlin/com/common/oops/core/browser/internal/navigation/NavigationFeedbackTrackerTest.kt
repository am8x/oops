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

import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationFeedbackTrackerTest {

    private fun activate(
        tracker: NavigationFeedbackTracker,
        tabId: String = "tab-1",
        trigger: NavigationTrigger = NavigationTrigger.LinkTap,
        hasLiveSurface: Boolean = true,
        barHiddenMode: BarHiddenMode = BarHiddenMode.Visible,
    ) = tracker.activate(
        tabId = tabId,
        trigger = trigger,
        hasLiveRenderedSurface = hasLiveSurface,
        hasEngineProgress = false,
        barHiddenMode = barHiddenMode,
        isPrivate = false,
    )

    @Test
    fun `eventId strictly increases per activation and superseding navigation resets lifecycle`() {
        val tracker = NavigationFeedbackTracker()
        val first = activate(tracker)
        val second = activate(tracker, trigger = NavigationTrigger.SearchCommit)
        assertEquals(1L, first.eventId)
        assertEquals(2L, second.eventId)
        assertEquals(NavigationTrigger.SearchCommit, second.trigger)
        assertEquals(NavigationPhase.Activated, second.phase)
        assertTrue(second.showLoadingIndicator)

        // Stale callbacks carrying eventId 1 are dropped after eventId 2 superseded it.
        assertNull(tracker.onEngineLoading("tab-1", progressStart = 25, eventId = 1L))
        assertNull(tracker.onProgress("tab-1", progress = 50, eventId = 1L))
        assertNull(tracker.onCompletion("tab-1", success = true, progressStop = 100, eventId = 1L))
        val current = tracker.onEngineLoading("tab-1", progressStart = 25, eventId = 2L)
        assertNotNull(current)
        assertEquals(2L, current.eventId)
        assertEquals(NavigationPhase.EngineLoading, current.phase)
        assertEquals(25, current.progress)
    }

    @Test
    fun `activation merges with engine progress then completion settles to idle`() {
        val tracker = NavigationFeedbackTracker()
        val active = activate(tracker, barHiddenMode = BarHiddenMode.ScrollHidden)
        assertTrue(active.revealBottomBar)
        val loading = tracker.onEngineLoading("tab-1", progressStart = 25)
        assertNotNull(loading)
        assertEquals(NavigationPhase.EngineLoading, loading.phase)
        assertTrue(loading.showLoadingIndicator)
        assertTrue(loading.revealBottomBar)
        assertEquals(25, loading.progress)

        val progressed = tracker.onProgress("tab-1", progress = 140)
        assertNotNull(progressed)
        assertEquals(100, progressed.progress)

        tracker.onFrameRendered("tab-1")
        val completing = tracker.onCompletion("tab-1", success = true, progressStop = 100)
        assertNotNull(completing)
        assertEquals(NavigationPhase.Completing, completing.phase)
        assertFalse(completing.showLoadingIndicator)
        assertFalse(completing.revealBottomBar)
        assertFalse(completing.suppressIndicatorForSubFrame)
        assertEquals(100, completing.progress)

        val settled = tracker.settle("tab-1")
        assertNotNull(settled)
        assertEquals(NavigationPhase.Idle, settled.phase)
        assertFalse(settled.showLoadingIndicator)
        assertEquals(1L, settled.eventId)
    }

    @Test
    fun `completion before first rendered frame suppresses indicator`() {
        val tracker = NavigationFeedbackTracker()
        activate(tracker)
        val completing = tracker.onCompletion("tab-1", success = true, progressStop = 100)
        assertNotNull(completing)
        assertTrue(completing.suppressIndicatorForSubFrame)
        assertFalse(completing.showLoadingIndicator)
        assertFalse(completing.allowColdStartCover)
        assertFalse(completing.revealBottomBar)

        // Observation after activation prevents sub-frame suppression.
        activate(tracker)
        tracker.onFrameRendered("tab-1", eventId = 2L)
        val shown = tracker.onCompletion("tab-1", success = true, progressStop = 100)
        assertNotNull(shown)
        assertFalse(shown.suppressIndicatorForSubFrame)
    }

    @Test
    fun `error and cancel complete cleanly and never leave indicator stuck`() {
        for (success in listOf(false, true)) {
            val tracker = NavigationFeedbackTracker()
            activate(tracker)
            tracker.onEngineLoading("tab-1", progressStart = 25)
            tracker.onProgress("tab-1", progress = 70)
            tracker.onFrameRendered("tab-1")
            val completing = tracker.onCompletion(
                tabId = "tab-1",
                success = success,
                progressStop = 100,
                completedBeforeFirstRenderedFrame = false,
            )
            assertNotNull(completing)
            assertEquals(NavigationPhase.Completing, completing.phase)
            assertFalse(completing.showLoadingIndicator)
            assertFalse(completing.allowColdStartCover)
            assertFalse(completing.revealBottomBar)
            val settled = tracker.settle("tab-1")
            assertNotNull(settled)
            assertEquals(NavigationPhase.Idle, settled.phase)
            assertFalse(settled.showLoadingIndicator)
        }
    }

    @Test
    fun `active state is scoped to selected tab and background tabs keep their own record`() {
        val tracker = NavigationFeedbackTracker()
        activate(tracker, tabId = "tab-active", trigger = NavigationTrigger.SearchCommit)
        activate(tracker, tabId = "tab-bg", trigger = NavigationTrigger.NewTabOpen, hasLiveSurface = false)
        tracker.onEngineLoading("tab-bg", progressStart = 25)

        val activeState = tracker.activeStateFor("tab-active")
        assertEquals(NavigationTrigger.SearchCommit, activeState.trigger)
        assertEquals(0, activeState.progress)
        assertEquals(NavigationTrigger.NewTabOpen, tracker.currentState("tab-bg")?.trigger)
        assertEquals(25, tracker.currentState("tab-bg")?.progress)
        // Background progress never overwrites the selected tab's isolation.
        assertEquals(NavigationPhase.Idle, tracker.activeStateFor("missing").phase)
        assertEquals(NavigationPhase.Idle, tracker.activeStateFor(null).phase)
    }

    @Test
    fun `non page action bypasses feedback and unknown tab completion is ignored`() {
        val tracker = NavigationFeedbackTracker()
        val nonPage = activate(tracker, trigger = NavigationTrigger.NonPageAction)
        assertEquals(NavigationPhase.Idle, nonPage.phase)
        assertFalse(nonPage.showLoadingIndicator)
        assertFalse(nonPage.allowColdStartCover)
        assertEquals(0L, tracker.currentEventId("tab-1"))
        assertNull(tracker.onCompletion("unknown", success = true, progressStop = 100))
        assertNull(tracker.settle("unknown"))
        assertNull(tracker.onProgress("unknown", 50))
    }

    @Test
    fun `removeTab clears lifecycle and clearAll resets ownership`() {
        val tracker = NavigationFeedbackTracker()
        activate(tracker, tabId = "a")
        activate(tracker, tabId = "b")
        tracker.removeTab("a")
        assertEquals(NavigationPhase.Idle, tracker.activeStateFor("a").phase)
        assertEquals(0L, tracker.currentEventId("a"))
        tracker.clearAll()
        assertEquals(NavigationPhase.Idle, tracker.activeStateFor("b").phase)
    }
}
