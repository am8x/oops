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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.core.browser.BrowserController
import com.common.oops.core.browser.BrowserInteractionController
import com.common.oops.core.browser.BrowserNavigationController
import com.common.oops.core.browser.BrowserPrivacyController
import com.common.oops.core.browser.BrowserSurfaceHost
import com.common.oops.core.browser.BrowserTabController
import com.common.oops.core.browser.FindInPageController
import com.common.oops.core.browser.SiteSecurityController
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.common.oops.core.data.repository.BangRepository
import com.common.oops.core.data.repository.BookmarkRepository
import com.common.oops.core.data.repository.ClipboardRepository
import com.common.oops.core.data.repository.HistoryRepository
import com.common.oops.core.data.repository.RecentSearchRepository
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.domain.CleanLinkUrlUseCase
import com.common.oops.core.domain.GetAddressBarSuggestionsUseCase
import com.common.oops.core.domain.GetPartitionedTabsUseCase
import com.common.oops.core.domain.ResolveNavigationInputUseCase
import com.common.oops.core.domain.SearchEngineCatalog
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BookmarkItem
import com.common.oops.core.model.browser.BrowserExternalUriEvent
import com.common.oops.core.model.browser.BrowserTabsSnapshot
import com.common.oops.core.model.browser.HistoryEntry
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.model.data.BangCatalogSnapshot
import com.common.oops.core.model.data.BangShortcut
import com.common.oops.core.model.data.UserData
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BrowserViewModel private constructor(
    private val navigationController: BrowserNavigationController,
    private val tabController: BrowserTabController,
    private val privacyController: BrowserPrivacyController,
    private val siteSecurityController: SiteSecurityController,
    private val findInPageController: FindInPageController,
    private val interactionController: BrowserInteractionController,
    val surfaceHost: BrowserSurfaceHost,
    private val resolveNavigationInput: ResolveNavigationInputUseCase,
    private val getPartitionedTabs: GetPartitionedTabsUseCase,
    private val getAddressBarSuggestions: GetAddressBarSuggestionsUseCase,
    private val bookmarkRepository: BookmarkRepository,
    private val historyRepository: HistoryRepository,
    private val recentSearchRepository: RecentSearchRepository,
    userDataRepository: UserDataRepository,
    private val clipboardRepository: ClipboardRepository?,
    private val cleanLinkUrlUseCase: CleanLinkUrlUseCase,
    private val bangRepository: BangRepository?,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    @Suppress("UNUSED_PARAMETER") diMarker: Boolean,
) : ViewModel() {

    @Inject
    constructor(
        navigationController: BrowserNavigationController,
        tabController: BrowserTabController,
        privacyController: BrowserPrivacyController,
        siteSecurityController: SiteSecurityController,
        findInPageController: FindInPageController,
        interactionController: BrowserInteractionController,
        surfaceHost: BrowserSurfaceHost,
        resolveNavigationInput: ResolveNavigationInputUseCase,
        getPartitionedTabs: GetPartitionedTabsUseCase,
        getAddressBarSuggestions: GetAddressBarSuggestionsUseCase,
        bookmarkRepository: BookmarkRepository,
        historyRepository: HistoryRepository,
        recentSearchRepository: RecentSearchRepository,
        userDataRepository: UserDataRepository,
        clipboardRepository: ClipboardRepository,
        cleanLinkUrlUseCase: CleanLinkUrlUseCase,
        bangRepository: BangRepository,
        @Dispatcher(OopsDispatchers.Default) defaultDispatcher: CoroutineDispatcher,
    ) : this(
        navigationController = navigationController,
        tabController = tabController,
        privacyController = privacyController,
        siteSecurityController = siteSecurityController,
        findInPageController = findInPageController,
        interactionController = interactionController,
        surfaceHost = surfaceHost,
        resolveNavigationInput = resolveNavigationInput,
        getPartitionedTabs = getPartitionedTabs,
        getAddressBarSuggestions = getAddressBarSuggestions,
        bookmarkRepository = bookmarkRepository,
        historyRepository = historyRepository,
        recentSearchRepository = recentSearchRepository,
        userDataRepository = userDataRepository,
        clipboardRepository = clipboardRepository,
        cleanLinkUrlUseCase = cleanLinkUrlUseCase,
        bangRepository = bangRepository,
        defaultDispatcher = defaultDispatcher,
        diMarker = true,
    )

    constructor(
        controller: BrowserController,
        resolveNavigationInput: ResolveNavigationInputUseCase,
        getPartitionedTabs: GetPartitionedTabsUseCase,
        getAddressBarSuggestions: GetAddressBarSuggestionsUseCase,
        bookmarkRepository: BookmarkRepository,
        historyRepository: HistoryRepository,
        recentSearchRepository: RecentSearchRepository,
        userDataRepository: UserDataRepository,
        bangRepository: BangRepository? = null,
    ) : this(
        navigationController = controller,
        tabController = controller,
        privacyController = controller,
        siteSecurityController = controller,
        findInPageController = controller,
        interactionController = controller,
        surfaceHost = controller.surfaceHost,
        resolveNavigationInput = resolveNavigationInput,
        getPartitionedTabs = getPartitionedTabs,
        getAddressBarSuggestions = getAddressBarSuggestions,
        bookmarkRepository = bookmarkRepository,
        historyRepository = historyRepository,
        recentSearchRepository = recentSearchRepository,
        userDataRepository = userDataRepository,
        clipboardRepository = null,
        cleanLinkUrlUseCase = CleanLinkUrlUseCase(),
        bangRepository = bangRepository,
        defaultDispatcher = Dispatchers.Unconfined,
        diMarker = false,
    )

    private val searchDraft = MutableStateFlow<SearchDraft?>(null)
    private val isPageOptionsOpen = MutableStateFlow(false)
    private var latestUserData = UserData()
    private var latestBangCatalog = bangRepository?.catalog?.value ?: BangCatalogSnapshot.EmptyDisabled
    private var coldLaunchHandled = false
    private var lastNavigationFrameRenderedEventId = 0L

    init {
        viewModelScope.launch {
            navigationController.activeProgressState
                .map { it.feedback }
                .filter { feedback ->
                    feedback.eventId > 0L &&
                        (
                            feedback.phase == com.common.oops.core.model.browser.NavigationPhase.Activated ||
                                feedback.phase == com.common.oops.core.model.browser.NavigationPhase.EngineLoading
                            )
                }
                .distinctUntilChangedBy { it.eventId }
                .collect { feedback ->
                    if (feedback.eventId > lastNavigationFrameRenderedEventId) {
                        lastNavigationFrameRenderedEventId = feedback.eventId
                        navigationController.onNavigationFrameRendered()
                    }
                }
        }
    }

    val tabsState: StateFlow<BrowserTabsSnapshot> = tabController.tabsState
    val activeProgressState: StateFlow<ActiveTabProgressState> = navigationController.activeProgressState
    val externalUriEvents: Flow<BrowserExternalUriEvent> = interactionController.externalUriEvents
    val userMessages: Flow<String> = interactionController.userMessages
    internal val siteSecurityCoordinator = SiteSecurityActionCoordinator(
        controller = siteSecurityController,
        navigationController = navigationController,
        privacyController = privacyController,
        tabController = tabController,
        userDataRepository = userDataRepository,
        scope = viewModelScope,
        onDismissPageOptions = { onDismissPageOptions() },
    )
    internal val contextMenuCoordinator = ContextMenuActionCoordinator(
        tabController = tabController,
        interactionController = interactionController,
        clipboardRepository = clipboardRepository,
        cleanLinkUrlUseCase = cleanLinkUrlUseCase,
        scope = viewModelScope,
    )

    private val isCurrentPageBookmarkedFlow = navigationController.activeNavigationState
        .map { it.url }
        .distinctUntilChanged()
        .flatMapLatest { url -> bookmarkRepository.isBookmarked(url) }
        .onStart { emit(false) }

    private val sheetSuggestionsFlow = buildSearchSuggestionsFlow(
        searchDraft = searchDraft,
        userDataRepository = userDataRepository,
        latestUserDataProvider = { latestUserData },
        getAddressBarSuggestions = getAddressBarSuggestions,
    )

    private val bangCatalogFlow: Flow<BangCatalogSnapshot> =
        bangRepository?.catalog ?: flowOf(BangCatalogSnapshot.EmptyDisabled)

    private val coreInputsFlow = combine(
        navigationController.activeNavigationState,
        tabController.tabsState,
        interactionController.interactionRequest,
        userDataRepository.userData.onStart { emit(latestUserData) },
        bangCatalogFlow,
    ) { session, tabsSnapshot, interaction, userData, bangCatalog ->
        latestUserData = userData
        latestBangCatalog = bangCatalog
        BrowserCoreInputs(
            session = session,
            tabsSnapshot = tabsSnapshot,
            interaction = interaction,
            userData = userData,
            bangCatalog = bangCatalog,
        )
    }

    private val overlayInputsFlow = combine(
        sheetSuggestionsFlow,
        isPageOptionsOpen,
        isCurrentPageBookmarkedFlow,
    ) { (draft, suggestions), pageOptionsOpen, isBookmarked ->
        BrowserOverlayInputs(draft, pageOptionsOpen, isBookmarked, suggestions)
    }

    val overlayUiState: StateFlow<BrowserOverlayUiState> = combine(
        searchDraft.map { it != null }.distinctUntilChanged(),
        isPageOptionsOpen,
        siteSecurityCoordinator.isSiteSettingsOpen,
        navigationController.activeNavigationState
            .map { !it.isFullscreen && it.findInPage.isActive }
            .distinctUntilChanged(),
    ) { isSearchOpen, pageOptionsOpen, siteSettingsOpen, findInPageVisible ->
        BrowserOverlayUiState(
            isSearchSheetOpen = isSearchOpen,
            isPageOptionsOpen = pageOptionsOpen,
            isSiteSettingsOpen = siteSettingsOpen,
            activeDialog = null,
            isFindInPageVisible = findInPageVisible,
        )
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = BrowserOverlayUiState(
                isSearchSheetOpen = searchDraft.value != null,
                isPageOptionsOpen = isPageOptionsOpen.value,
                isSiteSettingsOpen = siteSecurityCoordinator.isSiteSettingsOpen.value,
                isFindInPageVisible = navigationController.activeNavigationState.value.let {
                    !it.isFullscreen && it.findInPage.isActive
                },
            ),
        )

    private data class MappedBrowserCore(
        val state: BrowserUiState.Active,
        val userData: UserData,
        val bangCatalog: BangCatalogSnapshot,
    )

    private val initialMappedCore = MappedBrowserCore(
        state = mapToBrowserUiState(
            session = navigationController.activeNavigationState.value,
            tabsSnapshot = tabController.tabsState.value,
            activeInteraction = interactionController.interactionRequest.value,
            userData = latestUserData,
            getPartitionedTabs = getPartitionedTabs,
        ),
        userData = latestUserData,
        bangCatalog = latestBangCatalog,
    )

    private val mappedCoreUiState: StateFlow<MappedBrowserCore> = coreInputsFlow
        .map { core ->
            MappedBrowserCore(
                state = mapToBrowserUiState(
                    session = core.session,
                    tabsSnapshot = core.tabsSnapshot,
                    activeInteraction = core.interaction,
                    userData = core.userData,
                    getPartitionedTabs = getPartitionedTabs,
                ),
                userData = core.userData,
                bangCatalog = core.bangCatalog,
            )
        }
        .distinctUntilChanged()
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialMappedCore,
        )

    val coreUiState: StateFlow<BrowserUiState.Active> = mappedCoreUiState
        .map { it.state }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialMappedCore.state,
        )

    val uiState: StateFlow<BrowserUiState> = combine(
        mappedCoreUiState,
        overlayInputsFlow,
    ) { mappedCore, overlay ->
        applyBrowserOverlayState(
            coreState = mappedCore.state,
            overlay = overlay,
            userData = mappedCore.userData,
            bangCatalog = mappedCore.bangCatalog,
            resolveNavigationInput = resolveNavigationInput,
        )
    }
        .distinctUntilChanged()
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialMappedCore.state,
        )

    fun prepareColdLaunchSearchSheetIfNeeded(shouldAutoOpen: Boolean) {
        if (coldLaunchHandled) return
        coldLaunchHandled = true
        if (shouldAutoOpen && searchDraft.value == null) {
            // Cold launch auto-opens the search sheet without a direct user gesture; avoid
            // reading the clipboard until the user interacts so Android 13+ doesn't show a
            // system clipboard toast on app launch.
            onOpenNewTabSearch(allowClipboardLookup = false)
        }
    }

    fun onOpenNewTabSearch(allowClipboardLookup: Boolean = true) {
        // Refresh the active tab's thumbnail while the user types so leaving this tab into the
        // new tab keeps future swipe previews in sync with its current scroll position.
        tabController.captureActiveThumbnail()
        val isPrivate = navigationController.activeNavigationState.value.isPrivate
        isPageOptionsOpen.value = false
        siteSecurityCoordinator.closeSiteSettings()
        searchDraft.value = SearchDraft(
            target = SearchSheetTarget.NEW_TAB,
            query = "",
            isPrivate = isPrivate,
            allowClipboardLookup = allowClipboardLookup,
        )
        tabController.prepareSpeculativeSession(isPrivate = isPrivate)
    }

    fun onEditCurrentUrl() {
        val session = navigationController.activeNavigationState.value
        isPageOptionsOpen.value = false
        siteSecurityCoordinator.closeSiteSettings()
        searchDraft.value = SearchDraft(
            target = SearchSheetTarget.EDIT_CURRENT_TAB,
            query = session.url,
            isPrivate = session.isPrivate,
        )
    }

    fun onStartPageOptionsUrlEdit() {
        val session = navigationController.activeNavigationState.value
        searchDraft.value = SearchDraft(
            target = SearchSheetTarget.EDIT_CURRENT_TAB,
            query = session.url,
            isPrivate = session.isPrivate,
        )
    }

    fun onDismissSearchSheet() {
        searchDraft.value = null
        tabController.clearSpeculativeSession()
    }

    fun onSearchQueryChanged(query: String) {
        val catalog = effectiveBangCatalog()
        val bangsEnabled = latestUserData.bangsEnabled
        searchDraft.update { current ->
            current?.let { applySearchQueryChange(it, query, bangsEnabled, catalog) }
        }
    }

    fun onClearSearchQuery() {
        searchDraft.update { current ->
            current?.copy(
                previousQuery = current.query,
                query = "",
                activeBang = null,
                allowClipboardLookup = true,
            )
        }
    }

    fun onSelectBangSuggestion(shortcut: BangShortcut) {
        if (!latestUserData.bangsEnabled) return
        searchDraft.update { current ->
            current?.let { applyBangSelection(it, shortcut) }
        }
    }

    fun onClearActiveBang() {
        searchDraft.update { current ->
            current?.copy(activeBang = null, allowClipboardLookup = true)
        }
    }

    fun onToggleSearchPrivateMode() {
        var nextPrivate: Boolean? = null
        searchDraft.update { current ->
            if (current == null) {
                current
            } else {
                val toggled = !current.isPrivate
                nextPrivate = toggled
                current.copy(isPrivate = toggled, allowClipboardLookup = true)
            }
        }
        nextPrivate?.let { isPrivate ->
            tabController.prepareSpeculativeSession(isPrivate = isPrivate)
        }
    }

    fun onSubmitSearchInput(rawInput: String = searchDraft.value?.query.orEmpty()) {
        val draft = searchDraft.value ?: return
        val trimmed = rawInput.trim()
        val catalog = effectiveBangCatalog()
        if (draft.activeBang == null &&
            latestUserData.bangsEnabled &&
            trimmed.startsWith('!') &&
            trimmed.length > 1 &&
            trimmed.none { it.isWhitespace() }
        ) {
            val trigger = trimmed.substring(1).lowercase()
            val standaloneBang = catalog.byTrigger[trigger]
            if (standaloneBang != null) {
                onSelectBangSuggestion(standaloneBang)
                return
            }
        }
        val (resolvedUrl, searchQuery) = resolveSearchSubmissionUrl(
            rawInput = rawInput,
            userData = latestUserData,
            resolveNavigationInput = resolveNavigationInput,
            activeBang = draft.activeBang,
            bangCatalog = catalog,
        ) ?: return
        navigateFromSheet(draft = draft, resolvedUrl = resolvedUrl)
        if (searchQuery != null) {
            val engineId = latestUserData.searchEngineId
            val engineFaviconUrl = SearchEngineCatalog.faviconUrlFor(
                searchEngineId = engineId,
                customSearchUrl = latestUserData.customSearchEngineUrl,
            )
            viewModelScope.launch {
                recentSearchRepository.recordSearch(
                    query = searchQuery,
                    isPrivate = draft.isPrivate,
                    searchEngineId = engineId,
                    faviconUrl = engineFaviconUrl,
                )
            }
        }
    }

    private fun effectiveBangCatalog(): BangCatalogSnapshot = if (latestUserData.bangsEnabled) {
        bangRepository?.catalog?.value ?: latestBangCatalog
    } else {
        BangCatalogSnapshot.EmptyDisabled
    }

    fun onSelectSearchSuggestion(query: String) {
        onSubmitSearchInput(query)
    }

    fun onDeleteRecentSearch(query: String) {
        viewModelScope.launch {
            recentSearchRepository.deleteRecentSearch(query)
        }
    }

    fun onOpenHistoryItemFromSheet(entry: HistoryEntry) {
        val draft = searchDraft.value ?: return
        navigateFromSheet(draft = draft, resolvedUrl = entry.url)
    }

    fun onOpenBookmarkFromSheet(bookmark: BookmarkItem) {
        val draft = searchDraft.value ?: return
        navigateFromSheet(draft = draft, resolvedUrl = bookmark.url)
    }

    fun onOpenClipboardLink(url: String) {
        val draft = searchDraft.value ?: return
        navigateFromSheet(draft = draft, resolvedUrl = url)
    }

    fun onDeleteHistoryItemFromSheet(entry: HistoryEntry) {
        viewModelScope.launch {
            historyRepository.deleteEntry(entry.id)
        }
    }

    fun onOpenPageOptions() {
        if (searchDraft.value != null) {
            tabController.clearSpeculativeSession()
        }
        searchDraft.value = null
        siteSecurityCoordinator.closeSiteSettings()
        isPageOptionsOpen.value = true
    }

    fun onDismissPageOptions() {
        isPageOptionsOpen.value = false
        siteSecurityCoordinator.closeSiteSettings()
        if (searchDraft.value != null) {
            tabController.clearSpeculativeSession()
        }
        searchDraft.value = null
    }

    fun onCopyCurrentUrl(): Boolean {
        val url = navigationController.activeNavigationState.value.url.trim()
        isPageOptionsOpen.value = false
        if (url.isEmpty()) return false
        viewModelScope.launch {
            clipboardRepository?.copyText("URL", url)
        }
        return true
    }

    fun onToggleDesktopMode() {
        val currentDesktop = navigationController.activeNavigationState.value.isDesktopMode
        isPageOptionsOpen.value = false
        navigationController.setDesktopMode(!currentDesktop)
    }

    fun onToggleBookmark() {
        val session = navigationController.activeNavigationState.value
        val url = session.url.trim()
        if (url.isEmpty()) return
        viewModelScope.launch {
            bookmarkRepository.toggleBookmark(
                url = url,
                title = session.title.ifBlank { url },
            )
        }
    }

    fun onZoomIn() {
        val current = navigationController.activeNavigationState.value.zoomLevel
        navigationController.setZoomPercent((current + ZOOM_STEP_PERCENT).coerceAtMost(MAX_ZOOM_PERCENT))
    }

    fun onZoomOut() {
        val current = navigationController.activeNavigationState.value.zoomLevel
        navigationController.setZoomPercent((current - ZOOM_STEP_PERCENT).coerceAtLeast(MIN_ZOOM_PERCENT))
    }

    fun onResetZoom() {
        navigationController.setZoomPercent(DEFAULT_ZOOM_PERCENT)
    }

    fun onNewPrivateTab() {
        isPageOptionsOpen.value = false
        tabController.openNewTab(url = null, parentTabId = null, select = true, isPrivate = true)
    }

    fun onStartFindInPage() {
        isPageOptionsOpen.value = false
        findInPageController.startFindInPage()
    }

    fun onFindInPageQueryChanged(query: String) {
        findInPageController.findInPage(query)
    }

    fun onFindNextInPage(forward: Boolean) {
        findInPageController.findNextInPage(forward)
    }

    fun onClearFindInPage() {
        findInPageController.clearFindInPage()
    }

    fun onOpenTabsRequested() {
        if (searchDraft.value != null) {
            tabController.clearSpeculativeSession()
        }
        searchDraft.value = null
        isPageOptionsOpen.value = false
        tabController.captureActiveThumbnail()
    }

    suspend fun prepareTabsTransition() {
        if (searchDraft.value != null) {
            tabController.clearSpeculativeSession()
        }
        searchDraft.value = null
        isPageOptionsOpen.value = false
        tabController.captureActiveThumbnailBeforeTransition()
    }

    fun onGoBack() {
        isPageOptionsOpen.value = false
        navigationController.goBack()
    }

    fun onGoForward() {
        isPageOptionsOpen.value = false
        navigationController.goForward()
    }

    fun onReloadOrStop() {
        isPageOptionsOpen.value = false
        if (navigationController.activeProgressState.value.isLoading) {
            navigationController.stopLoading()
        } else {
            navigationController.reload()
        }
    }

    fun onRetryLoad() = navigationController.reload()

    fun resolveAdjacentTabForSwipe(next: Boolean): TabSummary? = resolveAdjacentTab(
        snapshot = tabController.tabsState.value,
        autoArchiveDuration = latestUserData.autoArchiveDuration,
        currentIsPrivate = navigationController.activeNavigationState.value.isPrivate,
        next = next,
        getPartitionedTabs = getPartitionedTabs,
    )

    fun onSwitchToAdjacentTab(next: Boolean) {
        resolveAdjacentTabForSwipe(next)?.let { onSelectTabForSwipe(it.id) }
    }

    fun onSelectTabForSwipe(tabId: String) {
        viewModelScope.launch {
            // Capture the current tab's scrolled content before switching sessions so returning
            // to this tab later shows an in-sync preview instead of a stale load-time thumbnail.
            tabController.captureActiveThumbnailBeforeTransition(
                timeoutMs = SWIPE_THUMBNAIL_CAPTURE_TIMEOUT_MS,
            )
            tabController.selectTabWithoutThumbnailCapture(tabId)
        }
    }

    fun onExitFullscreen() = navigationController.exitFullscreen()
    suspend fun processBackPressed(): Boolean = navigationController.processBackPressed()
    fun onDismissScriptAlert(requestId: String) = interactionController.dismissScriptPrompt(requestId)
    fun onConfirmScriptDialog(requestId: String, accepted: Boolean) = interactionController.confirmScriptDialog(requestId, accepted)
    fun onSubmitScriptPrompt(requestId: String, value: String?) = interactionController.submitScriptPrompt(requestId, value)
    fun onResolveChoicePrompt(requestId: String, selectedIds: List<String>?) = interactionController.resolveChoicePrompt(requestId, selectedIds)
    fun onResolveDateTimePrompt(requestId: String, value: String?) = interactionController.resolveDateTimePrompt(requestId, value)
    fun onResolveColorPrompt(requestId: String, color: String?) = interactionController.resolveColorPrompt(requestId, color)
    fun onResolveAuthPrompt(requestId: String, username: String?, password: String?) = interactionController.resolveAuthPrompt(requestId, username, password)
    fun onResolveFileUpload(requestId: String, uriStrings: List<String>) = interactionController.resolveFileUpload(requestId, uriStrings)
    fun onResolveOsPermission(requestId: String, grants: Map<String, Boolean>) = interactionController.resolveOsPermission(requestId, grants)
    fun onResolveSitePermission(requestId: String, allow: Boolean) = interactionController.resolveSitePermission(requestId, allow)
    fun onResolveDownload(requestId: String, confirmed: Boolean) = interactionController.resolveDownload(requestId, confirmed)
    fun dismissActiveInteraction() = interactionController.dismissActiveInteractionRequest()

    private fun navigateFromSheet(draft: SearchDraft, resolvedUrl: String) {
        searchDraft.value = null
        isPageOptionsOpen.value = false
        executeSearchDraftNavigation(
            navigationController = navigationController,
            tabController = tabController,
            draft = draft,
            resolvedUrl = resolvedUrl,
        )
    }
}

/** Maximum time to await the outgoing tab's fresh thumbnail capture before switching. */
private const val SWIPE_THUMBNAIL_CAPTURE_TIMEOUT_MS = 120L
