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
package com.common.oops

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.MainActivityUiState.Loading
import com.common.oops.MainActivityUiState.Success
import com.common.oops.core.browser.BrowserController
import com.common.oops.core.data.browser.TabSessionSynchronizer
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.model.data.DarkThemeConfig
import com.common.oops.core.model.data.ThemeBrand
import com.common.oops.core.model.data.UserData
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

private const val KEY_PENDING_EXTERNAL_URL = "pending_external_url"

@HiltViewModel
class MainActivityViewModel @Inject constructor(
    userDataRepository: UserDataRepository,
    tabSessionSynchronizer: TabSessionSynchronizer,
    browserController: BrowserController? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val isPrivateSurfaceRouteVisible = MutableStateFlow(false)
    val pendingExternalUrl: StateFlow<String?> =
        savedStateHandle.getStateFlow(KEY_PENDING_EXTERNAL_URL, null)

    val uiState: StateFlow<MainActivityUiState> = combine(
        userDataRepository.userData,
        tabSessionSynchronizer.isRestored,
    ) { userData, isRestored ->
        if (isRestored) Success(userData) else Loading
    }
        .stateIn(
            scope = viewModelScope,
            initialValue = Loading,
            started = SharingStarted.Eagerly,
        )

    val isPrivateScreenshotBlockingActive: StateFlow<Boolean> = combine(
        userDataRepository.userData.map { it.blockPrivateScreenshotsEnabled }.distinctUntilChanged(),
        browserController?.activeNavigationState?.map { it.isPrivate }?.distinctUntilChanged() ?: flowOf(false),
        isPrivateSurfaceRouteVisible,
    ) { blockEnabled, isPrivateTab, isPrivateRouteVisible ->
        shouldBlockPrivateScreenshots(
            blockEnabled = blockEnabled,
            isPrivateTabActive = isPrivateTab,
            isPrivateRouteVisible = isPrivateRouteVisible,
        )
    }.stateIn(
        scope = viewModelScope,
        initialValue = false,
        started = SharingStarted.WhileSubscribed(5_000),
    )

    fun setPrivateSurfaceRouteVisible(visible: Boolean) {
        isPrivateSurfaceRouteVisible.value = visible
    }

    fun setPendingExternalUrl(url: String) {
        savedStateHandle[KEY_PENDING_EXTERNAL_URL] = url
    }

    fun consumePendingExternalUrl(): String? {
        val url = savedStateHandle.get<String>(KEY_PENDING_EXTERNAL_URL) ?: return null
        savedStateHandle[KEY_PENDING_EXTERNAL_URL] = null
        return url
    }

    companion object {
        fun shouldBlockPrivateScreenshots(
            blockEnabled: Boolean,
            isPrivateTabActive: Boolean,
            isPrivateRouteVisible: Boolean,
        ): Boolean = blockEnabled && (isPrivateTabActive || isPrivateRouteVisible)
    }
}

sealed interface MainActivityUiState {
    data object Loading : MainActivityUiState

    data class Success(val userData: UserData) : MainActivityUiState {
        override val shouldDisableDynamicTheming: Boolean
            get() = !userData.useDynamicColor

        override val shouldUseAndroidTheme: Boolean
            get() = when (userData.themeBrand) {
                ThemeBrand.DEFAULT -> false
                ThemeBrand.ANDROID -> true
            }

        override fun shouldUseDarkTheme(isSystemDarkTheme: Boolean): Boolean = when (userData.darkThemeConfig) {
            DarkThemeConfig.FOLLOW_SYSTEM -> isSystemDarkTheme
            DarkThemeConfig.LIGHT -> false
            DarkThemeConfig.DARK -> true
        }
    }

    /**
     * Returns `true` if the state wasn't loaded yet and the splash screen should remain visible.
     */
    fun shouldKeepSplashScreen(): Boolean = this is Loading

    /**
     * Returns `true` if dynamic theming should be disabled.
     */
    val shouldDisableDynamicTheming: Boolean
        get() = true

    /**
     * Returns `true` if the Android theme palette should be used.
     */
    val shouldUseAndroidTheme: Boolean
        get() = false

    /**
     * Returns `true` if dark theme should be used.
     */
    fun shouldUseDarkTheme(isSystemDarkTheme: Boolean): Boolean = isSystemDarkTheme
}
