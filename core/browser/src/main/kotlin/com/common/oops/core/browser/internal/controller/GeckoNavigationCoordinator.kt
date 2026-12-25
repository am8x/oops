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
package com.common.oops.core.browser.internal.controller

import android.net.Uri
import com.common.oops.core.browser.BrowserNavigationController
import com.common.oops.core.browser.internal.engine.GeckoSessionBridge
import com.common.oops.core.browser.internal.engine.GeckoSessionFactory
import com.common.oops.core.browser.internal.engine.GeckoSessionStatePolicy
import com.common.oops.core.browser.internal.engine.GeckoTabSessionCoordinator
import com.common.oops.core.browser.internal.engine.MainThreadDispatcher
import com.common.oops.core.browser.internal.extensions.GeckoZoomExtensionBridge
import com.common.oops.core.browser.internal.navigation.BarHiddenMode
import com.common.oops.core.browser.internal.state.GeckoSessionHolder
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.BrowserError
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.NavigationPhase
import com.common.oops.core.model.browser.NavigationTrigger
import com.common.oops.core.model.browser.isSameDocumentFragmentNavigation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.mozilla.geckoview.GeckoSession
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Coordinates active-tab URL loading, reload/crash recovery, history traversal, desktop mode,
 * zoom, progress state transitions, and cross-origin cleanup.
 */
internal class GeckoNavigationCoordinator(
    private val stateHolder: GeckoTabStateHolder,
    private val sessionFactory: GeckoSessionFactory,
    private val sessionBridge: GeckoSessionBridge,
    private val sessionCoordinator: GeckoTabSessionCoordinator,
    private val zoomExtensionBridge: GeckoZoomExtensionBridge,
    private val privacyCoordinator: GeckoPrivacyPolicyCoordinator,
    private val mainThreadDispatcher: MainThreadDispatcher,
    private val appScope: CoroutineScope,
    private val captureNavigationPreview: (String) -> Unit = {},
    private val onOpenNewTabUrl: (String) -> Unit = {},
) : BrowserNavigationController {
    private val activationWatchdogs = ConcurrentHashMap<String, Job>()

    override val activeProgressState: StateFlow<ActiveTabProgressState> =
        stateHolder.progressPublisher.activeProgressState

    override val activeNavigationState: StateFlow<ActiveTabNavigationState> =
        stateHolder.activeNavigationState

    override fun openUrlInActiveOrNewTab(url: String) {
        if (url.isBlank()) return
        if (stateHolder.selectedTabId() != null) {
            loadUrl(url)
        } else {
            onOpenNewTabUrl(url)
        }
    }

    override fun loadUrl(url: String) {
        loadUrlInternal(url, triggerHint = null)
    }

    override fun navigate(url: String, trigger: NavigationTrigger) {
        loadUrlInternal(url, triggerHint = trigger)
    }

    private fun loadUrlInternal(url: String, triggerHint: NavigationTrigger?) {
        if (url.isBlank()) return
        val (targetId, resolvedTrigger) = synchronized(stateHolder.stateLock) {
            val previousId = stateHolder.stateStore.selectedTabId
            val previousUrl = previousId?.let { stateHolder.stateStore.getTab(it)?.sessionState?.currentUrl }.orEmpty()
            val isNewTab = previousId == null
            val id = previousId
                ?: stateHolder.stateStore.openNewTab(url = url, select = true).id
            stateHolder.sessionHolders.getOrPut(id) { GeckoSessionHolder() }
            val tabRecord = stateHolder.stateStore.getTab(id)
            val hadError = tabRecord?.sessionState?.error != null
            val wasCrashed = tabRecord?.isCrashed == true
            val resolvedTrigger = when {
                isNewTab -> NavigationTrigger.NewTabOpen

                previousUrl.isNotBlank() && isSameDocumentFragmentNavigation(previousUrl, url) -> {
                    NavigationTrigger.InPageFragment
                }

                triggerHint != null -> triggerHint

                hadError || wasCrashed -> NavigationTrigger.RetryLoad

                else -> NavigationTrigger.AddressBarCommit
            }
            if (hadError || wasCrashed) {
                stateHolder.stateStore.updateTab(id) { record ->
                    record.copy(
                        isCrashed = false,
                        sessionState = record.sessionState.copy(error = null),
                    )
                }
            }
            if (wasCrashed) {
                stateHolder.lifecycleCoordinator.clearCrashState(id)
            }
            if (isNewTab) {
                stateHolder.progressPublisher.onTabSelected(id, defaultHasPaintedFirstFrame = false)
            }
            val emission = if (isNewTab || hadError || wasCrashed) {
                stateHolder.prepareSnapshotEmissionLocked()
            } else {
                null
            }
            Triple(id, resolvedTrigger, emission)
        }.let { (id, trigger, emission) ->
            emission?.let(stateHolder::publishSnapshotEmission)
            id to trigger
        }
        onNavigationRequested(targetId, resolvedTrigger)
        val session = sessionFactory.acquireOrCreateSession(targetId, skipFallbackLoad = true) ?: return
        mainThreadDispatcher.run { session.loadUri(url) }
    }

    fun onNavigationRequested(tabId: String, trigger: NavigationTrigger) {
        val snapshot = stateHolder.progressPublisher.snapshotFor(tabId)
        val hasLiveRenderedSurface = snapshot.hasPaintedFirstFrame && stateHolder.getSession(tabId) != null
        val hasEngineProgress = snapshot.feedback.phase == NavigationPhase.EngineLoading || snapshot.isLoading
        if (hasLiveRenderedSurface && shouldPreservePreviousPageDuring(trigger)) {
            captureNavigationPreview(tabId)
        }
        val feedback = stateHolder.progressPublisher.onNavigationActivated(
            tabId = tabId,
            trigger = trigger,
            hasLiveRenderedSurface = hasLiveRenderedSurface,
            hasEngineProgress = hasEngineProgress,
            barHiddenMode = BarHiddenMode.ScrollHidden,
            isPrivate = stateHolder.isTabPrivate(tabId),
            isSelectedTab = {
                synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
            },
        )
        if (trigger == NavigationTrigger.NonPageAction) {
            cancelActivationWatchdog(tabId)
        } else {
            scheduleActivationWatchdog(tabId, feedback.eventId)
        }
    }

    /**
     * Clears an optimistic-only activation indicator when the engine never reports a page load
     * (for example a script-handled/SPA action that still produced a load-request callback), so
     * the bottom bar never shows an indefinite loading indicator. Real engine loads keep driving
     * progress from `onPageStarted` onward.
     */
    private fun scheduleActivationWatchdog(tabId: String, eventId: Long) {
        cancelActivationWatchdog(tabId)
        if (eventId <= 0L) return
        activationWatchdogs[tabId] = appScope.launch {
            delay(OPTIMISTIC_ACTIVATION_WATCHDOG_MS)
            val snapshot = stateHolder.progressPublisher.snapshotFor(tabId)
            if (snapshot.feedback.phase == NavigationPhase.Activated &&
                snapshot.feedback.eventId == eventId
            ) {
                stateHolder.progressPublisher.settleNavigationFeedback(tabId, eventId) {
                    synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
                }
            }
        }
    }

    private fun cancelActivationWatchdog(tabId: String) {
        activationWatchdogs.remove(tabId)?.cancel()
    }

    internal fun shouldPreservePreviousPageDuring(trigger: NavigationTrigger): Boolean = when (trigger) {
        NavigationTrigger.LinkTap,
        NavigationTrigger.AddressBarCommit,
        NavigationTrigger.Reload,
        NavigationTrigger.BackForward,
        NavigationTrigger.RetryLoad,
        -> true

        else -> false
    }

    fun onNonPageAction(tabId: String) {
        stateHolder.progressPublisher.onNavigationActivated(
            tabId = tabId,
            trigger = NavigationTrigger.NonPageAction,
            hasLiveRenderedSurface = true,
            isSelectedTab = {
                synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
            },
        )
    }

    override fun onNavigationFrameRendered() {
        stateHolder.selectedTabId()?.let { tabId ->
            stateHolder.progressPublisher.onNavigationFrameRendered(tabId)
        }
    }

    override fun reload() {
        var emission: GeckoTabStateHolder.SnapshotEmission? = null
        val (targetId, failingUrl, wasCrashed, currentUrl) = synchronized(stateHolder.stateLock) {
            val id = stateHolder.stateStore.selectedTabId ?: return
            val tabRecord = stateHolder.stateStore.getTab(id)
            val errUrl = tabRecord?.sessionState?.error?.failingUrl
            val crashed = tabRecord?.isCrashed == true
            val url = tabRecord?.sessionState?.currentUrl.orEmpty()
            if ((errUrl.isNullOrBlank() && tabRecord?.sessionState?.error != null) || crashed) {
                stateHolder.stateStore.updateTab(id) {
                    it.copy(
                        isCrashed = false,
                        sessionState = it.sessionState.copy(
                            isCrashed = false,
                            error = null,
                        ),
                    )
                }
                emission = stateHolder.prepareSnapshotEmissionLocked()
            }
            if (crashed) {
                stateHolder.lifecycleCoordinator.clearCrashState(id)
            }
            ReloadTarget(tabId = id, failingUrl = errUrl, wasCrashed = crashed, currentUrl = url)
        }
        emission?.let(stateHolder::publishSnapshotEmission)
        if (!failingUrl.isNullOrBlank()) {
            onNavigationRequested(targetId, NavigationTrigger.RetryLoad)
            loadUrl(failingUrl)
            return
        }
        onNavigationRequested(
            targetId,
            when {
                wasCrashed -> NavigationTrigger.CrashRecovery

                stateHolder.currentUrlForTab(targetId).isNotBlank() && failingUrl.isNullOrBlank() &&
                    stateHolder.progressPublisher.snapshotFor(targetId).feedback.trigger == null -> NavigationTrigger.RetryLoad

                else -> NavigationTrigger.Reload
            },
        )
        if (wasCrashed) {
            stateHolder.progressPublisher.setHasPaintedFirstFrame(targetId, false) {
                stateHolder.selectedTabId() == targetId
            }
        }
        val session = sessionFactory.acquireOrCreateSession(
            tabId = targetId,
            skipFallbackLoad = wasCrashed,
            restoreSavedState = !wasCrashed,
        ) ?: return
        if (wasCrashed) {
            sessionCoordinator.syncAttachedView(targetId)
            if (currentUrl.isNotBlank()) {
                mainThreadDispatcher.run {
                    if (session.isOpen) {
                        session.loadUri(currentUrl)
                    }
                }
            }
            return
        }
        mainThreadDispatcher.run { session.reload() }
    }

    override fun stopLoading() {
        val session = stateHolder.activeLiveSession() ?: return
        mainThreadDispatcher.run { session.stop() }
    }

    override fun goBack() {
        val tabId = stateHolder.selectedTabId() ?: return
        val session = stateHolder.activeLiveSession() ?: return
        onNavigationRequested(tabId, NavigationTrigger.BackForward)
        mainThreadDispatcher.run { session.goBack() }
    }

    override fun goForward() {
        val tabId = stateHolder.selectedTabId() ?: return
        val session = stateHolder.activeLiveSession() ?: return
        onNavigationRequested(tabId, NavigationTrigger.BackForward)
        mainThreadDispatcher.run { session.goForward() }
    }

    override fun exitFullscreen() {
        val session = stateHolder.activeLiveSession() ?: return
        mainThreadDispatcher.run { session.exitFullScreen() }
    }

    override fun setDesktopMode(enabled: Boolean) {
        val (targetId, failingUrl, overrideUrl, emission) = synchronized(stateHolder.stateLock) {
            val id = stateHolder.stateStore.selectedTabId ?: return
            val tabRecord = stateHolder.stateStore.getTab(id)
            val previousErrorUrl = tabRecord?.sessionState?.error?.failingUrl
            val candidateUrl = previousErrorUrl ?: tabRecord?.sessionState?.currentUrl
            val desktopOverrideUrl = if (enabled) {
                candidateUrl?.let(::stripMobileSubdomain)
            } else {
                null
            }
            stateHolder.stateStore.updateTab(id) { record ->
                record.copy(
                    sessionState = record.sessionState.copy(
                        isDesktopMode = enabled,
                        error = null,
                    ),
                )
            }
            Quadruple(id, previousErrorUrl, desktopOverrideUrl, stateHolder.prepareSnapshotEmissionLocked())
        }
        stateHolder.publishSnapshotEmission(emission)
        val session = sessionFactory.acquireOrCreateSession(
            tabId = targetId,
            skipFallbackLoad = !failingUrl.isNullOrBlank() || overrideUrl != null,
        ) ?: return
        mainThreadDispatcher.run {
            sessionBridge.applyDesktopModeSettings(session, enabled)
            when {
                overrideUrl != null -> session.load(
                    GeckoSession.Loader()
                        .uri(overrideUrl)
                        .flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY),
                )

                !failingUrl.isNullOrBlank() -> session.loadUri(failingUrl)

                else -> session.reload()
            }
        }
    }

    override fun setZoomPercent(zoomPercent: Int) {
        val clamped = zoomPercent.coerceIn(30, 300)
        val (tabId, emission) = synchronized(stateHolder.stateLock) {
            val targetId = stateHolder.stateStore.selectedTabId ?: return
            stateHolder.stateStore.updateTab(targetId) { record ->
                record.copy(sessionState = record.sessionState.copy(zoomPercent = clamped))
            }
            targetId to stateHolder.prepareSnapshotEmissionLocked()
        }
        stateHolder.publishSnapshotEmission(emission)
        zoomExtensionBridge.setZoomPercent(tabId, clamped)
    }

    override suspend fun processBackPressed(): Boolean {
        val session = stateHolder.activeLiveSession() ?: return false
        return suspendCancellableCoroutine { continuation ->
            session.processBackPressed().accept(
                { handled -> if (continuation.isActive) continuation.resume(handled == true) },
                { if (continuation.isActive) continuation.resume(false) },
            )
        }
    }

    fun onCrossOriginNavigation(tabId: String, newOrigin: String) {
        stateHolder.interactionQueue.cancelForNavigation(tabId, newOrigin)
        stateHolder.sessionPermissionStore.clearTemporaryPermissions(isPrivate = stateHolder.isTabPrivate(tabId))
    }

    fun onLocationSecurityUpdated(
        tabId: String,
        url: String,
        perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
    ) {
        privacyCoordinator.onLocationUpdated(tabId, url)
        val isPrivate = stateHolder.isTabPrivate(tabId)
        stateHolder.siteSecurityController.onLocationChange(tabId, url, perms, isPrivate)
    }

    fun onSecurityChanged(
        tabId: String,
        securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
    ) {
        val (url, isPrivate) = synchronized(stateHolder.stateLock) {
            val tab = stateHolder.stateStore.getTab(tabId)
            (tab?.sessionState?.currentUrl.orEmpty()) to (tab?.isPrivate ?: false)
        }
        stateHolder.siteSecurityController.onSecurityChange(tabId, url, isPrivate, securityInfo)
    }

    fun onPageStarted(tabId: String, progressStart: Int) {
        cancelActivationWatchdog(tabId)
        stateHolder.progressPublisher.onPageStart(tabId, progressStart) {
            synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
        }
        val hadError = synchronized(stateHolder.stateLock) {
            stateHolder.stateStore.getTab(tabId)?.sessionState?.error != null
        }
        if (hadError) {
            stateHolder.updateTabSessionState(tabId) { it.copy(error = null) }
        }
    }

    fun onProgressChanged(tabId: String, progress: Int) {
        stateHolder.progressPublisher.onProgressChange(tabId, progress) {
            synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
        }
    }

    fun onPageStopped(
        tabId: String,
        success: Boolean,
        hasRealPage: Boolean,
        progressStop: Int,
    ) {
        cancelActivationWatchdog(tabId)
        stateHolder.progressPublisher.onPageStop(
            tabId = tabId,
            success = success,
            hasRealPage = hasRealPage,
            progressStop = progressStop,
        ) {
            synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
        }
        stateHolder.siteSecurityController.flushContentBlockingLog(tabId)
    }

    fun onLoadError(
        tabId: String,
        uri: String?,
        errorType: BrowserErrorType,
    ) {
        cancelActivationWatchdog(tabId)
        stateHolder.progressPublisher.onLoadError(tabId) {
            synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
        }
        stateHolder.updateTabSessionState(tabId) { state ->
            val failingUrl = uri ?: state.currentUrl
            state.copy(
                error = BrowserError(
                    failingUrl = failingUrl,
                    type = errorType,
                ),
            )
        }
    }

    fun markFirstFramePainted(tabId: String) {
        stateHolder.progressPublisher.onFirstFramePainted(tabId) {
            synchronized(stateHolder.stateLock) { stateHolder.stateStore.selectedTabId == tabId }
        }
    }

    fun updateSerializedSessionState(tabId: String, serializedState: String) {
        if (!GeckoSessionStatePolicy.hasRestorableContent(serializedState)) return
        val shouldEmit = synchronized(stateHolder.stateLock) {
            val record = stateHolder.stateStore.getTab(tabId) ?: return@synchronized false
            val holder = stateHolder.sessionHolders[tabId]
            val changed = holder?.lastKnownSessionState != serializedState
            if (holder != null && changed) {
                holder.lastKnownSessionState = serializedState
            }
            val lifecycleEntry = stateHolder.lifecycleCoordinator.getEntry(tabId)
            if (lifecycleEntry != null && lifecycleEntry.lastKnownSessionState != serializedState) {
                stateHolder.lifecycleCoordinator.updateLastKnownState(tabId, serializedState)
            } else if (holder == null && lifecycleEntry == null) {
                // Preserve lifecycle notification when no live holder/entry exists yet.
                stateHolder.lifecycleCoordinator.updateLastKnownState(tabId, serializedState)
            }
            changed && !record.isPrivate
        }
        if (shouldEmit) {
            val snapshot = synchronized(stateHolder.stateLock) {
                stateHolder.buildPersistedSnapshotLocked()
            }
            stateHolder.persistedSnapshotFlow.tryEmit(snapshot)
        }
    }

    private data class ReloadTarget(
        val tabId: String,
        val failingUrl: String?,
        val wasCrashed: Boolean,
        val currentUrl: String,
    )

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    internal companion object {
        private const val MOBILE_PREFIX_M = "m."
        private const val MOBILE_PREFIX_MOBILE = "mobile."
        private const val OPTIMISTIC_ACTIVATION_WATCHDOG_MS = 1_500L

        /**
         * Matches Firefox `GeckoEngineSession.checkForMobileSite(url)` by stripping leading
         * `m.` or `mobile.` subdomains when switching into desktop mode.
         */
        internal fun stripMobileSubdomain(url: String): String? {
            val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return null
            val authority = parsed.authority?.lowercase(Locale.ROOT) ?: return null
            val prefix = when {
                authority.startsWith(MOBILE_PREFIX_M) -> MOBILE_PREFIX_M
                authority.startsWith(MOBILE_PREFIX_MOBILE) -> MOBILE_PREFIX_MOBILE
                else -> return null
            }
            return parsed.buildUpon()
                .authority(authority.substring(prefix.length))
                .toString()
        }
    }
}
