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

data class BrowserSessionState(
    val currentUrl: String = "",
    val title: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isSecure: Boolean = false,
    val isFullscreen: Boolean = false,
    val error: BrowserError? = null,
    val isPrivate: Boolean = false,
    val isDesktopMode: Boolean = false,
    val zoomPercent: Int = 100,
    val findInPage: FindInPageState = FindInPageState(),
    val isCrashed: Boolean = false,
    val hasPaintedFirstFrame: Boolean = true,
    val pagePaintSequence: Int = 0,
)

data class ActiveTabProgressState(
    val tabId: String? = null,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val hasPaintedFirstFrame: Boolean = true,
    val pagePaintSequence: Int = 0,
    val feedback: NavigationFeedbackState = NavigationFeedbackState(),
)

data class ActiveTabNavigationState(
    val tabId: String? = null,
    val url: String = "",
    val title: String = "",
    val isPrivate: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isSecure: Boolean = false,
    val isDesktopMode: Boolean = false,
    val zoomLevel: Int = 100,
    val isFullscreen: Boolean = false,
    val findInPage: FindInPageState = FindInPageState(),
    val isCrashed: Boolean = false,
    val error: BrowserError? = null,
)
