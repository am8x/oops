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
package com.common.oops.core.model.data

/**
 * Class summarizing user preference data exposed reactively across the app.
 */
data class UserData(
    val themeBrand: ThemeBrand = ThemeBrand.DEFAULT,
    val darkThemeConfig: DarkThemeConfig = DarkThemeConfig.FOLLOW_SYSTEM,
    val useDynamicColor: Boolean = false,
    val trackingProtectionLevel: TrackingProtectionLevel = TrackingProtectionLevel.STRICT,
    val searchEngineId: SearchEngineId = SearchEngineId.GOOGLE,
    val customSearchEngines: List<CustomSearchEngine> = emptyList(),
    val selectedCustomSearchEngineId: String? = null,
    val autoArchiveDuration: AutoArchiveDuration = AutoArchiveDuration.HOURS_24,
    val showSearchSuggestions: Boolean = true,
    val showRecentSearches: Boolean = true,
    val searchBrowsingHistory: Boolean = false,
    val searchBookmarks: Boolean = true,
    val showClipboardSuggestions: Boolean = true,
    val autocompleteUrls: Boolean = true,
    val autoOpenKeyboardOnLaunch: Boolean = true,
    val appIcon: AppIconVariant = AppIconVariant.DEFAULT,
    val pullToRefreshEnabled: Boolean = true,
    val scrollToHideToolbarEnabled: Boolean = true,
    val swipeAddressBarToSwitchTabsEnabled: Boolean = true,
    val httpsOnlyMode: HttpsOnlyMode = HttpsOnlyMode.ALL_TABS,
    val dohProtectionLevel: DohProtectionLevel = DohProtectionLevel.DEFAULT,
    val dohProviderId: DohProviderId = DohProviderId.CLOUDFLARE,
    val dohCustomProviderUrl: String = "",
    val globalPrivacyControlEnabled: Boolean = true,
    val openLinksInAppsMode: OpenLinksInAppsMode = OpenLinksInAppsMode.ASK_BEFORE_OPENING,
    val sitePermissions: SitePermissionSettings = SitePermissionSettings(),
    val blockPrivateScreenshotsEnabled: Boolean = false,
    val cookieBannerModeNormal: CookieBannerMode = CookieBannerMode.REJECT_ALL,
    val cookieBannerModePrivate: CookieBannerMode = CookieBannerMode.REJECT_ALL,
    val bangsEnabled: Boolean = true,
    val hasCompletedOnboarding: Boolean = false,
    val defaultBrowserPromptAttempts: Int = 0,
    val adBlockEnabled: Boolean = true,
    val forceDarkThemeEnabled: Boolean = false,
    val adBlockAllowlistedHosts: Set<String> = emptySet(),
    val adBlockEnabledHosts: Set<String> = emptySet(),
    val deleteDownloadedFilesFromDevice: Boolean = false,
) {
    /**
     * Selected custom search engine when [selectedCustomSearchEngineId] resolves to an entry.
     * Falls back to the first valid custom engine only while [searchEngineId] is CUSTOM.
     */
    val selectedCustomSearchEngine: CustomSearchEngine?
        get() = selectedCustomSearchEngineId
            ?.let { id -> customSearchEngines.firstOrNull { it.id == id } }
            ?: if (searchEngineId == SearchEngineId.CUSTOM) customSearchEngines.firstOrNull() else null

    /**
     * Compatibility accessor resolving the selected custom engine URL template, or empty.
     */
    val customSearchEngineUrl: String
        get() = selectedCustomSearchEngine?.urlTemplate.orEmpty()

    /**
     * Compatibility accessor resolving the selected custom engine name, or empty.
     */
    val customSearchEngineName: String
        get() = selectedCustomSearchEngine?.name.orEmpty()

    val adBlockerPolicy: AdBlockerPolicy
        get() = AdBlockerPolicy(
            globalEnabled = adBlockEnabled,
            allowlistedHosts = adBlockAllowlistedHosts,
            enabledOverrideHosts = adBlockEnabledHosts,
        )
}
