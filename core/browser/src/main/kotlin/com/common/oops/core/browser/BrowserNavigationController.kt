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

import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.model.browser.NavigationTrigger
import kotlinx.coroutines.flow.StateFlow

/**
 * Engine-agnostic navigation and active-tab viewport control contract.
 */
interface BrowserNavigationController {
    val activeProgressState: StateFlow<ActiveTabProgressState>
    val activeNavigationState: StateFlow<ActiveTabNavigationState>

    fun loadUrl(url: String)

    /**
     * Commits a navigation with an explicit trigger so activation feedback can be published
     * synchronously in the input handler (e.g. search commit vs typed URL).
     */
    fun navigate(url: String, trigger: NavigationTrigger) {
        openUrlInActiveOrNewTab(url)
    }

    /** Signals that the first display frame after an activation has been presented. */
    fun onNavigationFrameRendered() = Unit

    fun reload()

    fun stopLoading()

    fun goBack()

    fun goForward()

    fun exitFullscreen()

    fun setDesktopMode(enabled: Boolean)

    fun setZoomPercent(zoomPercent: Int) = Unit

    /**
     * Asks the underlying engine session whether the webpage consumes back navigation.
     */
    suspend fun processBackPressed(): Boolean

    /**
     * Opens [url] in the currently active tab (preserving Private mode), or creates a new normal
     * tab when no active tab is selected.
     */
    fun openUrlInActiveOrNewTab(url: String)
}
