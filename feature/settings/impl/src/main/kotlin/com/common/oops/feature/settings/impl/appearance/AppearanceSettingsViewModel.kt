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
package com.common.oops.feature.settings.impl.appearance

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.common.oops.core.data.platform.DefaultBrowserStatusChecker
import com.common.oops.core.data.repository.UserDataRepository
import com.common.oops.core.model.data.DarkThemeConfig
import com.common.oops.core.model.data.UserData
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
internal data class AppearanceSlice(
    val darkThemeConfig: DarkThemeConfig = DarkThemeConfig.FOLLOW_SYSTEM,
    val useDynamicColor: Boolean = false,
    val pullToRefreshEnabled: Boolean = true,
    val scrollToHideToolbarEnabled: Boolean = true,
    val swipeAddressBarToSwitchTabsEnabled: Boolean = true,
    val deleteDownloadedFilesFromDevice: Boolean = false,
    val supportsDynamicColor: Boolean = false,
)

@HiltViewModel
internal class AppearanceSettingsViewModel @Inject constructor(
    private val userDataRepository: UserDataRepository,
    defaultBrowserChecker: DefaultBrowserStatusChecker,
) : ViewModel() {

    private val supportsDynamicColor: Boolean = defaultBrowserChecker.supportsDynamicColor()

    val uiState: StateFlow<AppearanceSlice> = userDataRepository.userData
        .map { it.toSlice() }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = (userDataRepository.cachedUserData ?: UserData()).toSlice(),
        )

    fun onSelectDarkThemeConfig(config: DarkThemeConfig) {
        viewModelScope.launch { userDataRepository.setDarkThemeConfig(config) }
    }

    fun onToggleDynamicColor(enabled: Boolean) {
        viewModelScope.launch { userDataRepository.setDynamicColorPreference(enabled) }
    }

    fun onTogglePullToRefresh(enabled: Boolean) {
        viewModelScope.launch { userDataRepository.setPullToRefreshEnabled(enabled) }
    }

    fun onToggleScrollToHideToolbar(enabled: Boolean) {
        viewModelScope.launch { userDataRepository.setScrollToHideToolbarEnabled(enabled) }
    }

    fun onToggleSwipeAddressBarToSwitchTabs(enabled: Boolean) {
        viewModelScope.launch { userDataRepository.setSwipeAddressBarToSwitchTabsEnabled(enabled) }
    }

    fun onToggleDeleteDownloadedFilesFromDevice(enabled: Boolean) {
        viewModelScope.launch { userDataRepository.setDeleteDownloadedFilesFromDevice(enabled) }
    }

    private fun UserData.toSlice(): AppearanceSlice = AppearanceSlice(
        darkThemeConfig = darkThemeConfig,
        useDynamicColor = useDynamicColor,
        pullToRefreshEnabled = pullToRefreshEnabled,
        scrollToHideToolbarEnabled = scrollToHideToolbarEnabled,
        swipeAddressBarToSwitchTabsEnabled = swipeAddressBarToSwitchTabsEnabled,
        deleteDownloadedFilesFromDevice = deleteDownloadedFilesFromDevice,
        supportsDynamicColor = supportsDynamicColor,
    )
}
