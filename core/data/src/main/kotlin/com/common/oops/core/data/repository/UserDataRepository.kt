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
package com.common.oops.core.data.repository

import com.common.oops.core.model.data.AppIconVariant
import com.common.oops.core.model.data.AutoArchiveDuration
import com.common.oops.core.model.data.AutoplayPolicy
import com.common.oops.core.model.data.ConfigurableSitePermission
import com.common.oops.core.model.data.CookieBannerMode
import com.common.oops.core.model.data.CustomSearchEngineOperationResult
import com.common.oops.core.model.data.DarkThemeConfig
import com.common.oops.core.model.data.DohProtectionLevel
import com.common.oops.core.model.data.DohProviderId
import com.common.oops.core.model.data.GlobalPermissionPolicy
import com.common.oops.core.model.data.HttpsOnlyMode
import com.common.oops.core.model.data.OpenLinksInAppsMode
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.model.data.ThemeBrand
import com.common.oops.core.model.data.TrackingProtectionLevel
import com.common.oops.core.model.data.UserData
import kotlinx.coroutines.flow.Flow

interface UserDataRepository {
    /**
     * Stream of [UserData].
     */
    val userData: Flow<UserData>

    /**
     * Latest cached [UserData] snapshot in memory once loaded, or `null` if not yet initialized.
     * Allows UI state holders to seed initial state synchronously without a loading flash.
     */
    val cachedUserData: UserData?
        get() = null

    /**
     * Sets the desired theme brand.
     */
    suspend fun setThemeBrand(themeBrand: ThemeBrand)

    /**
     * Sets the desired dark theme config.
     */
    suspend fun setDarkThemeConfig(darkThemeConfig: DarkThemeConfig)

    /**
     * Sets the preferred dynamic color config.
     */
    suspend fun setDynamicColorPreference(useDynamicColor: Boolean)

    /**
     * Sets the preferred Enhanced Tracking Protection level.
     */
    suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel)

    /**
     * Sets the active search engine and optionally updates the custom URL template and name.
     */
    suspend fun setSearchEngine(
        searchEngineId: SearchEngineId,
        customUrlTemplate: String? = null,
        customName: String? = null,
    )

    /**
     * Selects a built-in search engine, or a custom engine when [searchEngineId] is
     * [SearchEngineId.CUSTOM]. Selecting a built-in engine clears the selected custom ID and legacy
     * custom fields without modifying the custom engine list.
     */
    suspend fun selectSearchEngine(
        searchEngineId: SearchEngineId,
        selectedCustomEngineId: String? = null,
    ) {
        setSearchEngine(searchEngineId)
    }

    /**
     * Validates and appends a new custom search engine, then selects it atomically without
     * overwriting existing entries.
     */
    suspend fun addCustomSearchEngine(
        name: String,
        urlTemplate: String,
    ): CustomSearchEngineOperationResult

    /**
     * Validates and replaces the custom search engine with [id] while preserving selection.
     */
    suspend fun updateCustomSearchEngine(
        id: String,
        name: String,
        urlTemplate: String,
    ): CustomSearchEngineOperationResult

    /**
     * Removes the custom search engine with [id]. Deleting the active custom engine falls back to
     * the Google built-in engine atomically.
     */
    suspend fun deleteCustomSearchEngine(id: String)

    /**
     * Sets the inactivity threshold for tab auto-archiving.
     */
    suspend fun setAutoArchiveDuration(duration: AutoArchiveDuration)

    suspend fun setShowSearchSuggestions(enabled: Boolean)

    suspend fun setShowRecentSearches(enabled: Boolean)

    suspend fun setSearchBrowsingHistory(enabled: Boolean)

    suspend fun setSearchBookmarks(enabled: Boolean)

    suspend fun setShowClipboardSuggestions(enabled: Boolean)

    suspend fun setAutocompleteUrls(enabled: Boolean)

    suspend fun setAutoOpenKeyboardOnLaunch(enabled: Boolean)

    suspend fun setAppIcon(variant: AppIconVariant)

    suspend fun setPullToRefreshEnabled(enabled: Boolean)

    suspend fun setScrollToHideToolbarEnabled(enabled: Boolean)

    suspend fun setSwipeAddressBarToSwitchTabsEnabled(enabled: Boolean)

    suspend fun setHttpsOnlyMode(mode: HttpsOnlyMode)

    suspend fun setDohProtectionLevel(level: DohProtectionLevel)

    suspend fun setDohProvider(providerId: DohProviderId, customUrl: String = "")

    suspend fun setGlobalPrivacyControlEnabled(enabled: Boolean)

    suspend fun setOpenLinksInAppsMode(mode: OpenLinksInAppsMode)

    suspend fun setAutoplayPolicy(policy: AutoplayPolicy)

    suspend fun setSitePermissionPolicy(
        permission: ConfigurableSitePermission,
        policy: GlobalPermissionPolicy,
    )

    suspend fun setBlockPrivateScreenshotsEnabled(enabled: Boolean)

    suspend fun setCookieBannerModes(
        normalMode: CookieBannerMode,
        privateMode: CookieBannerMode,
    )

    suspend fun setBangsEnabled(enabled: Boolean)

    suspend fun setHasCompletedOnboarding(completed: Boolean)

    suspend fun incrementDefaultBrowserPromptAttempts()

    suspend fun setAdBlockEnabled(enabled: Boolean)

    suspend fun setForceDarkThemeEnabled(enabled: Boolean)

    suspend fun setAdBlockSiteEnabled(host: String, enabled: Boolean)

    /**
     * Controls whether removing a download from the Downloads list also deletes the saved file
     * from device storage. Off by default so removals only clear the browser history entry.
     */
    suspend fun setDeleteDownloadedFilesFromDevice(enabled: Boolean) {}
}
