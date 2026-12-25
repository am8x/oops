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

import com.common.oops.core.browser.internal.navigation.BarHiddenMode
import com.common.oops.core.browser.internal.state.MultiTabStateStore
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ActiveTabProgressPublisherTest {

    @Test
    fun `progress ticks update activeProgressState without mutating tabsState or navigationState`() {
        val store = MultiTabStateStore(clock = { 1_000L })
        val tab1 = store.openNewTab(url = "https://example.com", select = true)
        val initialTabs = store.toTabsSnapshot()
        val initialNav = store.toActiveNavigationState()
        val initialPersisted = store.toPersistedSnapshot()

        val publisher = ActiveTabProgressPublisher()
        publisher.onTabSelected(tab1.id, defaultHasPaintedFirstFrame = false)

        val emissions = mutableListOf<ActiveTabProgressState>()
        emissions += publisher.activeProgressState.value

        publisher.onPageStart(tab1.id, progressStart = 25) { store.selectedTabId == tab1.id }
        emissions += publisher.activeProgressState.value

        for (tick in listOf(35, 60, 85, 99)) {
            publisher.onProgressChange(tab1.id, progress = tick) { store.selectedTabId == tab1.id }
            emissions += publisher.activeProgressState.value
        }

        publisher.onPageStop(
            tabId = tab1.id,
            success = true,
            hasRealPage = true,
            progressStop = 100,
        ) { store.selectedTabId == tab1.id }
        emissions += publisher.activeProgressState.value

        assertEquals(listOf(0, 25, 35, 60, 85, 99, 100), emissions.map { it.progress })
        assertTrue(emissions[1].isLoading)
        assertFalse(emissions.last().isLoading)
        assertTrue(emissions.last().hasPaintedFirstFrame)

        // Verify MultiTabStateStore snapshots and TabSummary references remain untouched.
        val afterTabs = store.toTabsSnapshot()
        assertEquals(initialTabs, afterTabs)
        assertSame(initialTabs.tabs.single(), afterTabs.tabs.single())
        assertEquals(initialNav, store.toActiveNavigationState())
        assertEquals(initialPersisted, store.toPersistedSnapshot())
    }

    @Test
    fun `background tab progress ticks do not overwrite active tab stream`() {
        val publisher = ActiveTabProgressPublisher()
        val activeId = "tab-active"
        val backgroundId = "tab-bg"
        var selected = activeId

        publisher.onTabSelected(activeId, defaultHasPaintedFirstFrame = true)
        publisher.onPageStart(backgroundId, progressStart = 25) { selected == backgroundId }
        publisher.onProgressChange(backgroundId, progress = 70) { selected == backgroundId }

        assertEquals(activeId, publisher.activeProgressState.value.tabId)
        assertEquals(0, publisher.activeProgressState.value.progress)
        assertFalse(publisher.activeProgressState.value.isLoading)

        selected = backgroundId
        publisher.onTabSelected(backgroundId, defaultHasPaintedFirstFrame = false)

        assertEquals(backgroundId, publisher.activeProgressState.value.tabId)
        assertEquals(70, publisher.activeProgressState.value.progress)
        assertTrue(publisher.activeProgressState.value.isLoading)
    }

    @Test
    fun `page start clears painted state so navigation keeps the cover until new paint`() {
        val publisher = ActiveTabProgressPublisher()
        val tabId = "tab-nav"
        publisher.onTabSelected(tabId, defaultHasPaintedFirstFrame = true)
        assertTrue(publisher.activeProgressState.value.hasPaintedFirstFrame)

        publisher.onPageStart(tabId, progressStart = 25) { true }
        assertFalse(publisher.activeProgressState.value.hasPaintedFirstFrame)
        assertTrue(publisher.activeProgressState.value.isLoading)

        publisher.onFirstFramePainted(tabId) { true }
        assertTrue(publisher.activeProgressState.value.hasPaintedFirstFrame)

        publisher.onPageStart(tabId, progressStart = 25) { true }
        assertFalse(publisher.activeProgressState.value.hasPaintedFirstFrame)
        publisher.onPageStop(
            tabId = tabId,
            success = true,
            hasRealPage = true,
            progressStop = 100,
        ) { true }
        assertTrue(publisher.activeProgressState.value.hasPaintedFirstFrame)
        assertFalse(publisher.activeProgressState.value.isLoading)
    }

    @Test
    fun `MultiTabStateStore reuses cached TabSummary references for unchanged tabs`() {
        val store = MultiTabStateStore(clock = { 2_000L })
        val tab1 = store.openNewTab(url = "https://one.test", select = true)
        val tab2 = store.openNewTab(url = "https://two.test", select = false)
        val before = store.toTabsSnapshot()

        store.updateTab(tab1.id) { it.copy(serializedSessionState = "state-v1") }
        val after = store.toTabsSnapshot()

        assertSame(before.tabs[0], after.tabs[0])
        assertSame(before.tabs[1], after.tabs[1])

        store.updateTab(tab2.id) {
            it.copy(sessionState = it.sessionState.copy(title = "Updated Two"))
        }
        val afterTitle = store.toTabsSnapshot()
        assertSame(before.tabs[0], afterTitle.tabs[0])
        assertEquals("Updated Two", afterTitle.tabs[1].title)
    }

    @Test
    fun `optimistic activation merges into engine progress without hide or re-show`() {
        val publisher = ActiveTabProgressPublisher()
        val tabId = "tab-opt"
        publisher.onTabSelected(tabId, defaultHasPaintedFirstFrame = false)

        val activated = publisher.onNavigationActivated(
            tabId = tabId,
            trigger = NavigationTrigger.NewTabOpen,
            hasLiveRenderedSurface = false,
            barHiddenMode = BarHiddenMode.ScrollHidden,
            isPrivate = false,
            isSelectedTab = { true },
        )
        assertEquals(1L, activated.eventId)
        assertEquals(NavigationPhase.Activated, activated.phase)
        val afterActivation = publisher.activeProgressState.value
        assertTrue(afterActivation.isLoading)
        assertTrue(afterActivation.feedback.showLoadingIndicator)
        assertTrue(afterActivation.feedback.allowColdStartCover)
        assertTrue(afterActivation.feedback.revealBottomBar)
        assertEquals(0, afterActivation.feedback.progress)

        // Engine page start merges into the same event without hiding the indicator.
        publisher.onPageStart(tabId, progressStart = 25) { true }
        val loading = publisher.activeProgressState.value
        assertTrue(loading.isLoading)
        assertTrue(loading.feedback.showLoadingIndicator)
        assertEquals(NavigationPhase.EngineLoading, loading.feedback.phase)
        assertEquals(1L, loading.feedback.eventId)
        assertEquals(25, loading.feedback.progress)
        assertTrue(loading.feedback.revealBottomBar)

        publisher.onProgressChange(tabId, progress = 70) { true }
        assertEquals(70, publisher.activeProgressState.value.feedback.progress)
        publisher.onProgressChange(tabId, progress = 180) { true }
        assertEquals(100, publisher.activeProgressState.value.feedback.progress)
        publisher.onProgressChange(tabId, progress = -5) { true }
        assertEquals(0, publisher.activeProgressState.value.feedback.progress)

        publisher.onNavigationFrameRendered(tabId)
        publisher.onPageStop(
            tabId = tabId,
            success = true,
            hasRealPage = true,
            progressStop = 100,
        ) { true }
        val stopped = publisher.activeProgressState.value
        assertFalse(stopped.isLoading)
        assertFalse(stopped.feedback.showLoadingIndicator)
        assertFalse(stopped.feedback.revealBottomBar)
        assertEquals(NavigationPhase.Completing, stopped.feedback.phase)
        assertEquals(100, stopped.feedback.progress)

        publisher.settleNavigationFeedback(tabId) { true }
        assertEquals(NavigationPhase.Idle, publisher.activeProgressState.value.feedback.phase)
        assertEquals(1L, publisher.activeProgressState.value.feedback.eventId)
    }

    @Test
    fun `sub-frame completion and errors suppress indicator and clean up`() {
        val publisher = ActiveTabProgressPublisher()
        val tabId = "tab-sub"
        publisher.onTabSelected(tabId, defaultHasPaintedFirstFrame = false)
        publisher.onNavigationActivated(
            tabId = tabId,
            trigger = NavigationTrigger.InPageFragment,
            hasLiveRenderedSurface = true,
            isSelectedTab = { true },
        )
        publisher.onPageStop(
            tabId = tabId,
            success = true,
            hasRealPage = true,
            progressStop = 100,
            isSelectedTab = { true },
            completedBeforeFirstRenderedFrame = true,
        )
        val sub = publisher.activeProgressState.value
        assertFalse(sub.isLoading)
        assertTrue(sub.feedback.suppressIndicatorForSubFrame)
        assertFalse(sub.feedback.showLoadingIndicator)
        assertFalse(sub.feedback.allowColdStartCover)

        publisher.onNavigationActivated(
            tabId = tabId,
            trigger = NavigationTrigger.LinkTap,
            hasLiveRenderedSurface = true,
            isSelectedTab = { true },
        )
        publisher.onLoadError(tabId) { true }
        val errored = publisher.activeProgressState.value
        assertFalse(errored.isLoading)
        assertFalse(errored.feedback.showLoadingIndicator)
        assertEquals(NavigationPhase.Completing, errored.feedback.phase)
        assertTrue(errored.hasPaintedFirstFrame)
    }

    @Test
    fun `stale callbacks are dropped and background activation does not overwrite active tab`() {
        val publisher = ActiveTabProgressPublisher()
        var selected = "active"
        publisher.onTabSelected("active", defaultHasPaintedFirstFrame = true)
        publisher.onNavigationActivated(
            tabId = "active",
            trigger = NavigationTrigger.LinkTap,
            hasLiveRenderedSurface = true,
            isSelectedTab = { selected == "active" },
        )
        val firstEventId = publisher.activeProgressState.value.feedback.eventId
        publisher.onNavigationActivated(
            tabId = "active",
            trigger = NavigationTrigger.SearchCommit,
            hasLiveRenderedSurface = true,
            isSelectedTab = { selected == "active" },
        )
        val secondEventId = publisher.activeProgressState.value.feedback.eventId
        assertEquals(firstEventId + 1, secondEventId)

        // Stale progress/completion for first event must be ignored.
        publisher.onProgressChange("active", 90) { true }
        publisher.onProgressChange("active", 55, eventId = firstEventId) { true }
        assertEquals(90, publisher.activeProgressState.value.progress)
        publisher.onPageStop(
            tabId = "active",
            success = true,
            hasRealPage = true,
            progressStop = 100,
            isSelectedTab = { true },
            eventId = firstEventId,
        )
        assertTrue(publisher.activeProgressState.value.isLoading)
        assertEquals(NavigationTrigger.SearchCommit, publisher.activeProgressState.value.feedback.trigger)

        // Background activation updates only its own snapshot.
        publisher.onNavigationActivated(
            tabId = "bg",
            trigger = NavigationTrigger.NewTabOpen,
            hasLiveRenderedSurface = false,
            isPrivate = true,
            isSelectedTab = { selected == "bg" },
        )
        assertEquals("active", publisher.activeProgressState.value.tabId)
        assertEquals(NavigationTrigger.SearchCommit, publisher.activeProgressState.value.feedback.trigger)
        assertTrue(publisher.feedbackFor("bg").showLoadingIndicator)
        assertEquals(NavigationTrigger.NewTabOpen, publisher.feedbackFor("bg").trigger)
    }

    @Test
    fun `removing tabs cleans feedback lifecycle`() {
        val publisher = ActiveTabProgressPublisher()
        publisher.onTabSelected("t1", defaultHasPaintedFirstFrame = false)
        publisher.onNavigationActivated(
            tabId = "t1",
            trigger = NavigationTrigger.NewTabOpen,
            hasLiveRenderedSurface = false,
            isSelectedTab = { true },
        )
        publisher.removeTabs(listOf("t1"), nextSelectedTabId = null)
        assertTrue(publisher.activeProgressState.value.tabId == null)
        assertFalse(publisher.activeProgressState.value.isLoading)
        assertEquals(NavigationPhase.Idle, publisher.feedbackFor("t1").phase)
    }
}
