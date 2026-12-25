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
package com.common.oops.feature.browser.impl

import com.common.oops.core.browser.testing.FakeBrowserController
import com.common.oops.core.data.repository.DomainAutocompleteRepository
import com.common.oops.core.data.test.repository.FakeBangRepository
import com.common.oops.core.data.test.repository.TestBookmarkRepository
import com.common.oops.core.data.test.repository.TestHistoryRepository
import com.common.oops.core.data.test.repository.TestRecentSearchRepository
import com.common.oops.core.data.test.repository.TestUserDataRepository
import com.common.oops.core.domain.GetAddressBarSuggestionsUseCase
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.ResolveNavigationInputUseCase
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.BrowserError
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.browser.NavigationFeedbackState
import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.testing.util.TestDispatcherRule
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserViewModelTest {

    @get:Rule
    val dispatcherRule = TestDispatcherRule()

    private lateinit var controller: FakeBrowserController
    private lateinit var bookmarkRepository: TestBookmarkRepository
    private lateinit var historyRepository: TestHistoryRepository
    private lateinit var recentSearchRepository: TestRecentSearchRepository
    private lateinit var userDataRepository: TestUserDataRepository
    private lateinit var bangRepository: FakeBangRepository
    private lateinit var viewModel: BrowserViewModel

    @Before
    fun setup() {
        controller = FakeBrowserController()
        bookmarkRepository = TestBookmarkRepository()
        historyRepository = TestHistoryRepository()
        recentSearchRepository = TestRecentSearchRepository()
        userDataRepository = TestUserDataRepository()
        bangRepository = FakeBangRepository()
        viewModel = BrowserViewModel(
            controller = controller,
            resolveNavigationInput = ResolveNavigationInputUseCase(),
            getPartitionedTabs = GetPartitionedTabsUseCase(),
            getAddressBarSuggestions = GetAddressBarSuggestionsUseCase(
                recentSearchRepository = recentSearchRepository,
                historyRepository = historyRepository,
                domainAutocompleteRepository = DomainAutocompleteRepository(),
                bookmarkRepository = bookmarkRepository,
                bangRepository = bangRepository,
            ),
            bookmarkRepository = bookmarkRepository,
            historyRepository = historyRepository,
            recentSearchRepository = recentSearchRepository,
            userDataRepository = userDataRepository,
            bangRepository = bangRepository,
        )
    }

    @Test
    fun `initial state has no open tabs with zero active tabs and closed sheets`() = runTest {
        val active = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertFalse(active.hasOpenTabs)
        assertFalse(active.hasActivePage)
        assertEquals(0, active.activeTabCount)
        assertTrue(active.tabPreviews.isEmpty())
        assertNull(active.searchSheet)
        assertFalse(active.isPageOptionsOpen)
    }

    @Test
    fun `initial state seeds hasOpenTabs synchronously when controller already holds restored tabs`() = runTest {
        val now = System.currentTimeMillis()
        val preRestoredController = FakeBrowserController().apply {
            mutableTabsState.value = BrowserTabsSnapshot(
                tabs = listOf(
                    TabSummary(
                        id = "restored-1",
                        url = "https://example.org",
                        title = "Example",
                        createdAtEpochMs = now,
                        lastAccessedAtEpochMs = now,
                    ),
                ),
                selectedTabId = "restored-1",
            )
            mutableActiveNavigationState.value = ActiveTabNavigationState(
                url = "https://example.org",
                title = "Example",
            )
            mutableActiveProgressState.value = ActiveTabProgressState(hasPaintedFirstFrame = false)
        }
        val preRestoredVm = BrowserViewModel(
            controller = preRestoredController,
            resolveNavigationInput = ResolveNavigationInputUseCase(),
            getPartitionedTabs = GetPartitionedTabsUseCase(),
            getAddressBarSuggestions = GetAddressBarSuggestionsUseCase(
                recentSearchRepository = recentSearchRepository,
                historyRepository = historyRepository,
                domainAutocompleteRepository = DomainAutocompleteRepository(),
                bookmarkRepository = bookmarkRepository,
            ),
            bookmarkRepository = bookmarkRepository,
            historyRepository = historyRepository,
            recentSearchRepository = recentSearchRepository,
            userDataRepository = userDataRepository,
        )

        val frameOneState = assertIs<BrowserUiState.Active>(preRestoredVm.uiState.value)
        assertTrue(frameOneState.hasOpenTabs)
        assertTrue(frameOneState.hasActivePage)
        assertEquals("restored-1", frameOneState.selectedTabId)
        assertEquals(1, frameOneState.activeTabCount)
        assertFalse(preRestoredVm.activeProgressState.value.hasPaintedFirstFrame)
    }

    @Test
    fun `prepareColdLaunchSearchSheetIfNeeded opens search sheet once and respects shouldAutoOpen`() = runTest {
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(url = "https://priv.test", isPrivate = true)

        viewModel.prepareColdLaunchSearchSheetIfNeeded(shouldAutoOpen = true)

        val opened = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals(SearchSheetTarget.NEW_TAB, opened.target)
        assertTrue(opened.isPrivate)

        // Dismissing and calling prepareColdLaunchSearchSheetIfNeeded again (warm resume) is a no-op
        viewModel.onDismissSearchSheet()
        assertNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)

        viewModel.prepareColdLaunchSearchSheetIfNeeded(shouldAutoOpen = true)
        assertNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
    }

    @Test
    fun `activeTabCount counts active tabs and excludes archived tabs`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "active-1",
                    url = "https://one.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "active-2",
                    url = "https://two.test",
                    createdAtEpochMs = now - 60_000L,
                    lastAccessedAtEpochMs = now - 60_000L,
                ),
                TabSummary(
                    id = "archived-1",
                    url = "https://old.test",
                    createdAtEpochMs = now - 200_000_000L,
                    lastAccessedAtEpochMs = now - 200_000_000L,
                ),
            ),
            selectedTabId = "active-1",
        )
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(url = "https://one.test")

        val active = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals(2, active.activeTabCount)
        assertEquals(listOf("active-2", "active-1"), active.tabPreviews.map { it.id })
        assertTrue(active.hasOpenTabs)
        assertTrue(active.hasActivePage)

        // Closing the last unarchived tab returns cleanly to hasOpenTabs = false
        controller.mutableTabsState.value = BrowserTabsSnapshot(tabs = emptyList(), selectedTabId = null)
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState()
        val zeroTabsState = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertFalse(zeroTabsState.hasOpenTabs)
        assertFalse(zeroTabsState.hasActivePage)
        assertEquals(0, zeroTabsState.activeTabCount)
    }

    @Test
    fun `tabPreviews orders most recent background tab behind selected tab across normal and private tabs`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "n1",
                    url = "https://one.test",
                    createdAtEpochMs = now - 120_000L,
                    lastAccessedAtEpochMs = now - 120_000L,
                ),
                TabSummary(
                    id = "n2",
                    url = "https://two.test",
                    createdAtEpochMs = now - 60_000L,
                    lastAccessedAtEpochMs = now - 60_000L,
                ),
                TabSummary(
                    id = "n3",
                    url = "https://three.test",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
                TabSummary(
                    id = "p1",
                    url = "https://priv.test",
                    createdAtEpochMs = now - 30_000L,
                    lastAccessedAtEpochMs = now - 30_000L,
                    isPrivate = true,
                ),
            ),
            selectedTabId = "n1",
        )
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(url = "https://one.test", isPrivate = false)

        val normalState = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals(listOf("n3", "n1"), normalState.tabPreviews.map { it.id })
        assertEquals(4, normalState.activeTabCount)

        controller.mutableTabsState.value = controller.mutableTabsState.value.copy(selectedTabId = "p1")
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(url = "https://priv.test", isPrivate = true)

        val privateState = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals(listOf("p1"), privateState.tabPreviews.map { it.id })
        assertEquals(4, privateState.activeTabCount)
    }

    @Test
    fun `onOpenNewTabSearch from normal tab defaults isPrivate false and shows deduplicated recent history`() = runTest {
        userDataRepository.setSearchBrowsingHistory(true)
        historyRepository.sendHistory(
            listOf(
                HistoryEntry("h1", "https://kotlinlang.org", "Kotlin", 20_000L, 2_000L),
                HistoryEntry("h2", "https://kotlinlang.org", "Kotlin Older", 19_999L, 1_000L),
                HistoryEntry("h3", "https://example.org", "Example", 20_000L, 1_500L),
            ),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()

        val sheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals(SearchSheetTarget.NEW_TAB, sheet.target)
        assertEquals("", sheet.query)
        assertFalse(sheet.isPrivate)
        assertTrue(sheet.canTogglePrivate)
        assertEquals(listOf("https://kotlinlang.org", "https://example.org"), sheet.historyItems.map { it.url })
    }

    @Test
    fun `onOpenNewTabSearch from private tab defaults isPrivate true and shows history suggestions like normal mode`() = runTest {
        userDataRepository.setSearchBrowsingHistory(true)
        historyRepository.sendHistory(
            listOf(
                HistoryEntry("h1", "https://kotlinlang.org", "Kotlin", 20_000L, 2_000L),
                HistoryEntry("h2", "https://example.org", "Example", 20_000L, 1_000L),
            ),
        )
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(url = "https://duckduckgo.com", isPrivate = true)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()

        val emptyPrivateSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertTrue(emptyPrivateSheet.isPrivate)
        assertEquals(2, emptyPrivateSheet.historyItems.size)

        viewModel.onSearchQueryChanged("kot")
        val typedPrivateSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals(listOf("https://kotlinlang.org"), typedPrivateSheet.historyItems.map { it.url })

        viewModel.onClearSearchQuery()
        val clearedPrivateSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals(2, clearedPrivateSheet.historyItems.size)

        viewModel.onToggleSearchPrivateMode()
        val toggledNormalSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertFalse(toggledNormalSheet.isPrivate)
        assertEquals(2, toggledNormalSheet.historyItems.size)
    }

    @Test
    fun `submitting query or tapping history or bookmark in NEW_TAB opens new normal or private tab`() = runTest {
        val historyItem = HistoryEntry("h1", "https://example.org", "Example", 20_000L, 2_000L)
        val bookmark = BookmarkItem("b1", "https://kotlinlang.org", "Kotlin", 1_000L)
        historyRepository.sendHistory(listOf(historyItem))
        bookmarkRepository.sendBookmarks(listOf(bookmark))
        userDataRepository.setSearchEngine(SearchEngineId.DUCKDUCKGO)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Submit URL with Private OFF -> new normal tab
        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("developer.android.com")
        viewModel.onSubmitSearchInput()
        assertEquals(
            listOf("https://developer.android.com" to false),
            controller.openedTabs.map { it.url to it.isPrivate },
        )
        assertNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)

        // Tap history item with Private ON -> new private tab
        viewModel.onOpenNewTabSearch()
        viewModel.onToggleSearchPrivateMode()
        viewModel.onOpenHistoryItemFromSheet(historyItem)
        assertEquals(
            "https://example.org" to true,
            controller.openedTabs.last().let { it.url to it.isPrivate },
        )
        assertNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)

        // Submit search query with configured engine after toggling back to Normal -> DuckDuckGo search
        viewModel.onOpenNewTabSearch()
        viewModel.onToggleSearchPrivateMode()
        viewModel.onSearchQueryChanged("privacy browser")
        val searchState = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals("DuckDuckGo", searchState.searchEngineName)
        assertEquals("https://duckduckgo.com/favicon.ico", searchState.searchEngineFaviconUrl)
        viewModel.onSubmitSearchInput()
        assertEquals(
            "https://duckduckgo.com/?q=privacy%20browser" to false,
            controller.openedTabs.last().let { it.url to it.isPrivate },
        )

        // Tap matching bookmark from sheet with Private ON -> opens in new private tab
        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("kot")
        val bookmarkSearchState = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals(listOf("b1"), bookmarkSearchState.bookmarkMatches.map { it.id })
        viewModel.onToggleSearchPrivateMode()
        viewModel.onOpenBookmarkFromSheet(bookmark)
        assertEquals(
            "https://kotlinlang.org" to true,
            controller.openedTabs.last().let { it.url to it.isPrivate },
        )
    }

    @Test
    fun `submitting blank or whitespace query in search sheet is a no-op`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("   ")
        viewModel.onSubmitSearchInput()

        assertTrue(controller.openedTabs.isEmpty())
        assertTrue(controller.openedUrls.isEmpty())
        assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
    }

    @Test
    fun `onDeleteHistoryItemFromSheet deletes immediately without resetting query`() = runTest {
        userDataRepository.setSearchBrowsingHistory(true)
        val h1 = HistoryEntry("h1", "https://kotlinlang.org", "Kotlin", 20_000L, 2_000L)
        val h2 = HistoryEntry("h2", "https://kotlin.guide", "Kotlin Guide", 20_000L, 1_000L)
        historyRepository.sendHistory(listOf(h1, h2))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("kotlin")
        viewModel.onDeleteHistoryItemFromSheet(h1)

        val sheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals("kotlin", sheet.query)
        assertEquals(listOf("h2"), sheet.historyItems.map { it.id })
        assertEquals(listOf("h2"), historyRepository.observeHistory("").first().map { it.id })
    }

    @Test
    fun `onOpenPageOptions and onEditCurrentUrl prefill url with enabled private toggle and navigate active tab`() = runTest {
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "t1",
                    url = "https://example.org",
                    createdAtEpochMs = 1L,
                    lastAccessedAtEpochMs = 1L,
                    isPrivate = true,
                ),
            ),
            selectedTabId = "t1",
        )
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            url = "https://example.org",
            isPrivate = true,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenPageOptions()
        assertTrue(assertIs<BrowserUiState.Active>(viewModel.uiState.value).isPageOptionsOpen)

        viewModel.onEditCurrentUrl()
        val activeAfterEdit = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertFalse(activeAfterEdit.isPageOptionsOpen)
        val editSheet = assertNotNull(activeAfterEdit.searchSheet)
        assertEquals(SearchSheetTarget.EDIT_CURRENT_TAB, editSheet.target)
        assertEquals("https://example.org", editSheet.query)
        assertTrue(editSheet.isPrivate)
        assertTrue(editSheet.canTogglePrivate)

        // Private toggle is enabled in EDIT_CURRENT_TAB mode
        viewModel.onToggleSearchPrivateMode()
        assertFalse(assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet).isPrivate)
        viewModel.onToggleSearchPrivateMode()
        assertTrue(assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet).isPrivate)

        viewModel.onSearchQueryChanged("oops.app")
        viewModel.onSubmitSearchInput()
        assertEquals(listOf("https://oops.app"), controller.openedUrls)
        assertEquals(
            listOf("https://oops.app" to NavigationTrigger.SearchCommit),
            controller.navigationTriggers,
        )
        assertTrue(controller.openedTabs.isEmpty())
        assertNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
    }

    @Test
    fun `search results url keeps query in resting address bar and seeds edit with full page url`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "tab-search",
                    title = "hg full form - Google Search",
                    url = "https://www.google.com/search?q=hg+full+form",
                    faviconUrl = "https://www.google.com/favicon.ico",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
            ),
            selectedTabId = "tab-search",
        )
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            tabId = "tab-search",
            url = "https://www.google.com/search?q=hg+full+form",
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val active = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals("hg full form", active.addressBarDisplayText)
        assertEquals("https://www.google.com/favicon.ico", active.addressBarFaviconUrl)
        assertEquals(SearchEngineId.GOOGLE, active.addressBarSearchEngineId)
        assertTrue(active.isAddressBarSearchQuery)

        viewModel.onEditCurrentUrl()
        val editSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals("https://www.google.com/search?q=hg+full+form", editSheet.query)

        // Inline Page Options URL edit also seeds the actual page URL, not the parsed query.
        viewModel.onOpenPageOptions()
        viewModel.onStartPageOptionsUrlEdit()
        val inlineEditSheet = assertNotNull(assertIs<BrowserUiState.Active>(viewModel.uiState.value).searchSheet)
        assertEquals("https://www.google.com/search?q=hg+full+form", inlineEditSheet.query)

        // Resting address-bar display still shows the parsed query.
        viewModel.onDismissPageOptions()
        val resting = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals("hg full form", resting.addressBarDisplayText)
        assertTrue(resting.isAddressBarSearchQuery)
        assertEquals(SearchEngineId.GOOGLE, resting.addressBarSearchEngineId)
    }

    @Test
    fun `onStartPageOptionsUrlEdit keeps page options open for inline morph and clears on dismiss or submit`() = runTest {
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            url = "https://example.org",
            isPrivate = false,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenPageOptions()
        viewModel.onStartPageOptionsUrlEdit()
        val morphed = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertTrue(morphed.isPageOptionsOpen)
        val editSheet = assertNotNull(morphed.searchSheet)
        assertEquals(SearchSheetTarget.EDIT_CURRENT_TAB, editSheet.target)
        assertEquals("https://example.org", editSheet.query)

        viewModel.onDismissPageOptions()
        val dismissed = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertFalse(dismissed.isPageOptionsOpen)
        assertNull(dismissed.searchSheet)

        viewModel.onOpenPageOptions()
        viewModel.onStartPageOptionsUrlEdit()
        viewModel.onSearchQueryChanged("kotlinlang.org")
        viewModel.onSubmitSearchInput()
        val submitted = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertFalse(submitted.isPageOptionsOpen)
        assertNull(submitted.searchSheet)
        assertEquals(listOf("https://kotlinlang.org"), controller.openedUrls)
    }

    @Test
    fun `onToggleDesktopMode toggles desktop site on controller and closes page options`() = runTest {
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            url = "https://example.org",
            isDesktopMode = false,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenPageOptions()
        assertTrue(assertIs<BrowserUiState.Active>(viewModel.uiState.value).isPageOptionsOpen)

        viewModel.onToggleDesktopMode()
        assertEquals(listOf(true), controller.desktopModeCalls)
        assertFalse(assertIs<BrowserUiState.Active>(viewModel.uiState.value).isPageOptionsOpen)
        assertTrue(assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.isDesktopMode)

        viewModel.onToggleDesktopMode()
        assertEquals(listOf(true, false), controller.desktopModeCalls)
        assertFalse(assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.isDesktopMode)
    }

    @Test
    fun `page actions reload, back, forward, bookmark, find in page, and new private tab delegate cleanly`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            url = "https://example.org",
            title = "Example",
        )
        controller.mutableActiveProgressState.value = ActiveTabProgressState(isLoading = true)
        viewModel.onReloadOrStop()
        assertEquals(1, controller.stopCount)

        controller.mutableActiveProgressState.value = ActiveTabProgressState(isLoading = false)
        controller.mutableActiveNavigationState.value = ActiveTabNavigationState(
            url = "https://example.org",
            title = "Example",
            error = BrowserError("https://example.org", BrowserErrorType.OFFLINE),
        )
        viewModel.onReloadOrStop()
        viewModel.onRetryLoad()
        viewModel.onGoBack()
        viewModel.onGoForward()
        assertEquals(2, controller.reloadCount)
        assertEquals(1, controller.goBackCount)
        assertEquals(1, controller.goForwardCount)

        viewModel.onToggleBookmark()
        assertTrue(assertIs<BrowserUiState.Active>(viewModel.uiState.value).isCurrentPageBookmarked)

        viewModel.onStartFindInPage()
        viewModel.onFindInPageQueryChanged("compose")
        viewModel.onFindNextInPage(true)
        viewModel.onFindNextInPage(false)
        viewModel.onClearFindInPage()
        assertEquals(1, controller.findStartCount)
        assertEquals(listOf("compose"), controller.findQueries)
        assertEquals(listOf(true, false), controller.findNextDirections)
        assertEquals(1, controller.findClearCount)

        viewModel.onNewPrivateTab()
        assertEquals(
            null to true,
            controller.openedTabs.last().let { it.url to it.isPrivate },
        )
    }

    @Test
    fun `zoom in, zoom out, and reset zoom update session zoomPercent within bounds`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        assertEquals(100, assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.zoomLevel)

        viewModel.onZoomIn()
        assertEquals(110, assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.zoomLevel)

        viewModel.onZoomOut()
        viewModel.onZoomOut()
        assertEquals(90, assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.zoomLevel)

        viewModel.onResetZoom()
        assertEquals(100, assertIs<BrowserUiState.Active>(viewModel.uiState.value).session.zoomLevel)
    }

    @Test
    fun `search sheet open and private toggle warm speculative session and dismiss clears it`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()
        assertEquals(listOf(false), controller.speculativePrepareCalls.map { it.first })
        assertEquals(0, controller.speculativeClearCount)

        viewModel.onToggleSearchPrivateMode()
        assertEquals(listOf(false, true), controller.speculativePrepareCalls.map { it.first })

        viewModel.onDismissSearchSheet()
        assertEquals(1, controller.speculativeClearCount)

        // Submitting a search in NEW_TAB dispatches openNewTab without clearing the warmed session
        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("kotlin")
        viewModel.onSubmitSearchInput()
        assertEquals(1, controller.speculativeClearCount)
        assertEquals(1, controller.openedTabs.size)

        // Editing an existing tab clears unused speculative session and loads in active tab
        viewModel.onOpenNewTabSearch()
        viewModel.onEditCurrentUrl()
        viewModel.onSearchQueryChanged("example.org")
        viewModel.onSubmitSearchInput()
        assertEquals(2, controller.speculativeClearCount)
        assertEquals(listOf("https://example.org"), controller.openedUrls)
    }

    @Test
    fun `progress ticks update activeProgressState without re-emitting uiState`() = runTest {
        val now = System.currentTimeMillis()
        controller.mutableTabsState.value = BrowserTabsSnapshot(
            tabs = listOf(
                TabSummary(
                    id = "tab-1",
                    title = "Example",
                    url = "https://example.org",
                    createdAtEpochMs = now,
                    lastAccessedAtEpochMs = now,
                ),
            ),
            selectedTabId = "tab-1",
        )
        val uiStates = mutableListOf<Any>()
        val progressValues = mutableListOf<Int>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val uiJob = backgroundScope.launch(dispatcher) {
            viewModel.uiState.collect { uiStates.add(it) }
        }
        val progressJob = backgroundScope.launch(dispatcher) {
            viewModel.activeProgressState.collect { progressValues.add(it.progress) }
        }
        testScheduler.advanceUntilIdle()
        val baselineUiEmissions = uiStates.size
        progressValues.clear()

        for (tick in 1..100) {
            controller.mutableActiveProgressState.value = ActiveTabProgressState(
                progress = tick,
                isLoading = tick < 100,
                pagePaintSequence = tick,
            )
            testScheduler.runCurrent()
        }
        testScheduler.advanceUntilIdle()

        assertEquals(baselineUiEmissions, uiStates.size)
        assertEquals((1..100).toList(), progressValues)
        uiJob.cancel()
        progressJob.cancel()
    }

    @Test
    fun `navigation frame rendered fires once per feedback event across progress ticks`() = runTest {
        val feedback = NavigationFeedbackState(
            eventId = 1L,
            trigger = NavigationTrigger.LinkTap,
            phase = NavigationPhase.Activated,
            showLoadingIndicator = true,
            progress = 10,
        )
        controller.mutableActiveProgressState.value = ActiveTabProgressState(
            isLoading = true,
            progress = 10,
            feedback = feedback,
        )
        testScheduler.advanceUntilIdle()
        assertEquals(1, controller.navigationFrameRenderedCount)

        // Later progress/phase ticks for the same event must not re-trigger frame feedback.
        controller.mutableActiveProgressState.value = ActiveTabProgressState(
            isLoading = true,
            progress = 55,
            feedback = feedback.copy(phase = NavigationPhase.EngineLoading, progress = 55),
        )
        testScheduler.advanceUntilIdle()
        assertEquals(1, controller.navigationFrameRenderedCount)

        controller.mutableActiveProgressState.value = ActiveTabProgressState(
            isLoading = true,
            progress = 5,
            feedback = feedback.copy(eventId = 2L, phase = NavigationPhase.EngineLoading, progress = 5),
        )
        testScheduler.advanceUntilIdle()
        assertEquals(2, controller.navigationFrameRenderedCount)
    }

    @Test
    fun `bang space activates inline chip, clear restores input, and bang submit skips recent searches`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onOpenNewTabSearch()
        viewModel.onSearchQueryChanged("!w")
        testScheduler.advanceUntilIdle()
        val withSuggestions = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertTrue(withSuggestions.searchSheet?.bangSuggestions?.any { it.shortcut.trigger == "w" } == true)

        // Trailing space activates inline chip atomically
        viewModel.onSearchQueryChanged("!w ")
        testScheduler.advanceUntilIdle()
        val chipActive = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertEquals("w", chipActive.searchSheet?.activeBang?.trigger)
        assertEquals("", chipActive.searchSheet?.query)

        // Clearing active bang returns to standard search input
        viewModel.onClearActiveBang()
        testScheduler.advanceUntilIdle()
        val chipCleared = assertIs<BrowserUiState.Active>(viewModel.uiState.value)
        assertNull(chipCleared.searchSheet?.activeBang)

        // Selecting AI bang suggestion activates chip and submits directly without recent search write
        val claudeShortcut = bangRepository.catalog.value.byTrigger.getValue("claude")
        viewModel.onSearchQueryChanged("!cla")
        viewModel.onSelectBangSuggestion(claudeShortcut)
        viewModel.onSearchQueryChanged("kotlin")
        viewModel.onSubmitSearchInput("kotlin")
        testScheduler.advanceUntilIdle()

        assertEquals("https://claude.ai/new?q=kotlin", controller.openedTabs.last().url)
        assertTrue(recentSearchRepository.observeRecentSearches().first().isEmpty())
    }
}
