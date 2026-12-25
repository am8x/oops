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

import com.common.oops.core.common.network.di.ApplicationScope
import com.common.oops.core.datastore.OopsPreferencesDataSource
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class OfflineFirstUserDataRepository @Inject constructor(
    private val oopsPreferencesDataSource: OopsPreferencesDataSource,
    @ApplicationScope appScope: CoroutineScope,
) : UserDataRepository {
    constructor(oopsPreferencesDataSource: OopsPreferencesDataSource) : this(
        oopsPreferencesDataSource = oopsPreferencesDataSource,
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    private val warmUserData: StateFlow<UserData?> = oopsPreferencesDataSource.userData
        .stateIn(
            scope = appScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    override val cachedUserData: UserData?
        get() = warmUserData.value

    override val userData: Flow<UserData> = warmUserData.filterNotNull()

    override suspend fun setThemeBrand(themeBrand: ThemeBrand) {
        oopsPreferencesDataSource.setThemeBrand(themeBrand)
    }

    override suspend fun setDarkThemeConfig(darkThemeConfig: DarkThemeConfig) {
        oopsPreferencesDataSource.setDarkThemeConfig(darkThemeConfig)
    }

    override suspend fun setDynamicColorPreference(useDynamicColor: Boolean) {
        oopsPreferencesDataSource.setDynamicColorPreference(useDynamicColor)
    }

    override suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        oopsPreferencesDataSource.setTrackingProtectionLevel(level)
    }

    override suspend fun setSearchEngine(
        searchEngineId: SearchEngineId,
        customUrlTemplate: String?,
        customName: String?,
    ) {
        oopsPreferencesDataSource.setSearchEngine(searchEngineId, customUrlTemplate, customName)
    }

    override suspend fun selectSearchEngine(
        searchEngineId: SearchEngineId,
        selectedCustomEngineId: String?,
    ) {
        oopsPreferencesDataSource.selectSearchEngine(searchEngineId, selectedCustomEngineId)
    }

    override suspend fun addCustomSearchEngine(
        name: String,
        urlTemplate: String,
    ): CustomSearchEngineOperationResult = oopsPreferencesDataSource.addCustomSearchEngine(name, urlTemplate)

    override suspend fun updateCustomSearchEngine(
        id: String,
        name: String,
        urlTemplate: String,
    ): CustomSearchEngineOperationResult = oopsPreferencesDataSource.updateCustomSearchEngine(id, name, urlTemplate)

    override suspend fun deleteCustomSearchEngine(id: String) {
        oopsPreferencesDataSource.deleteCustomSearchEngine(id)
    }

    override suspend fun setAutoArchiveDuration(duration: AutoArchiveDuration) {
        oopsPreferencesDataSource.setAutoArchiveDuration(duration)
    }

    override suspend fun setShowSearchSuggestions(enabled: Boolean) {
        oopsPreferencesDataSource.setShowSearchSuggestions(enabled)
    }

    override suspend fun setShowRecentSearches(enabled: Boolean) {
        oopsPreferencesDataSource.setShowRecentSearches(enabled)
    }

    override suspend fun setSearchBrowsingHistory(enabled: Boolean) {
        oopsPreferencesDataSource.setSearchBrowsingHistory(enabled)
    }

    override suspend fun setSearchBookmarks(enabled: Boolean) {
        oopsPreferencesDataSource.setSearchBookmarks(enabled)
    }

    override suspend fun setShowClipboardSuggestions(enabled: Boolean) {
        oopsPreferencesDataSource.setShowClipboardSuggestions(enabled)
    }

    override suspend fun setAutocompleteUrls(enabled: Boolean) {
        oopsPreferencesDataSource.setAutocompleteUrls(enabled)
    }

    override suspend fun setAutoOpenKeyboardOnLaunch(enabled: Boolean) {
        oopsPreferencesDataSource.setAutoOpenKeyboardOnLaunch(enabled)
    }

    override suspend fun setAppIcon(variant: AppIconVariant) {
        oopsPreferencesDataSource.setAppIcon(variant)
    }

    override suspend fun setPullToRefreshEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setPullToRefreshEnabled(enabled)
    }

    override suspend fun setScrollToHideToolbarEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setScrollToHideToolbarEnabled(enabled)
    }

    override suspend fun setSwipeAddressBarToSwitchTabsEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setSwipeAddressBarToSwitchTabsEnabled(enabled)
    }

    override suspend fun setHttpsOnlyMode(mode: HttpsOnlyMode) {
        oopsPreferencesDataSource.setHttpsOnlyMode(mode)
    }

    override suspend fun setDohProtectionLevel(level: DohProtectionLevel) {
        oopsPreferencesDataSource.setDohProtectionLevel(level)
    }

    override suspend fun setDohProvider(providerId: DohProviderId, customUrl: String) {
        oopsPreferencesDataSource.setDohProvider(providerId, customUrl)
    }

    override suspend fun setGlobalPrivacyControlEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setGlobalPrivacyControlEnabled(enabled)
    }

    override suspend fun setOpenLinksInAppsMode(mode: OpenLinksInAppsMode) {
        oopsPreferencesDataSource.setOpenLinksInAppsMode(mode)
    }

    override suspend fun setAutoplayPolicy(policy: AutoplayPolicy) {
        oopsPreferencesDataSource.setAutoplayPolicy(policy)
    }

    override suspend fun setSitePermissionPolicy(
        permission: ConfigurableSitePermission,
        policy: GlobalPermissionPolicy,
    ) {
        oopsPreferencesDataSource.setSitePermissionPolicy(permission, policy)
    }

    override suspend fun setBlockPrivateScreenshotsEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setBlockPrivateScreenshotsEnabled(enabled)
    }

    override suspend fun setCookieBannerModes(
        normalMode: CookieBannerMode,
        privateMode: CookieBannerMode,
    ) {
        oopsPreferencesDataSource.setCookieBannerModes(normalMode, privateMode)
    }

    override suspend fun setBangsEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setBangsEnabled(enabled)
    }

    override suspend fun setHasCompletedOnboarding(completed: Boolean) {
        oopsPreferencesDataSource.setHasCompletedOnboarding(completed)
    }

    override suspend fun incrementDefaultBrowserPromptAttempts() {
        oopsPreferencesDataSource.incrementDefaultBrowserPromptAttempts()
    }

    override suspend fun setAdBlockEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setAdBlockEnabled(enabled)
    }

    override suspend fun setForceDarkThemeEnabled(enabled: Boolean) {
        oopsPreferencesDataSource.setForceDarkThemeEnabled(enabled)
    }

    override suspend fun setAdBlockSiteEnabled(host: String, enabled: Boolean) {
        oopsPreferencesDataSource.setAdBlockSiteEnabled(host, enabled)
    }

    override suspend fun setDeleteDownloadedFilesFromDevice(enabled: Boolean) {
        oopsPreferencesDataSource.setDeleteDownloadedFilesFromDevice(enabled)
    }
}
