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
package com.common.oops.core.datastore

import com.common.oops.core.domain.CustomSearchValidationResult
import com.common.oops.core.domain.SearchEngineValidator
import com.common.oops.core.model.data.AdBlockerPolicy
import com.common.oops.core.model.data.AppIconVariant
import com.common.oops.core.model.data.AutoArchiveDuration
import com.common.oops.core.model.data.AutoplayPolicy
import com.common.oops.core.model.data.CookieBannerMode
import com.common.oops.core.model.data.CustomSearchEngine
import com.common.oops.core.model.data.DarkThemeConfig
import com.common.oops.core.model.data.DohProtectionLevel
import com.common.oops.core.model.data.DohProviderId
import com.common.oops.core.model.data.GlobalPermissionPolicy
import com.common.oops.core.model.data.HttpsOnlyMode
import com.common.oops.core.model.data.OpenLinksInAppsMode
import com.common.oops.core.model.data.SearchEngineId
import com.common.oops.core.model.data.SitePermissionSettings
import com.common.oops.core.model.data.ThemeBrand
import com.common.oops.core.model.data.TrackingProtectionLevel
import com.common.oops.core.model.data.UserData

internal fun UserPreferences.toUserData(): UserData {
    val rawSearchEngineId = when (searchEngineId) {
        null,
        SearchEngineIdProto.SEARCH_ENGINE_ID_UNSPECIFIED,
        SearchEngineIdProto.UNRECOGNIZED,
        SearchEngineIdProto.SEARCH_ENGINE_ID_GOOGLE,
        -> SearchEngineId.GOOGLE

        SearchEngineIdProto.SEARCH_ENGINE_ID_DUCKDUCKGO -> SearchEngineId.DUCKDUCKGO

        SearchEngineIdProto.SEARCH_ENGINE_ID_KAGI -> SearchEngineId.KAGI

        SearchEngineIdProto.SEARCH_ENGINE_ID_BRAVE -> SearchEngineId.BRAVE

        SearchEngineIdProto.SEARCH_ENGINE_ID_PERPLEXITY -> SearchEngineId.PERPLEXITY

        SearchEngineIdProto.SEARCH_ENGINE_ID_CUSTOM -> SearchEngineId.CUSTOM
    }
    val existingEngines = customSearchEnginesList.mapNotNull { proto ->
        val id = proto.id.trim()
        if (id.isEmpty()) {
            null
        } else {
            CustomSearchEngine(
                id = id,
                name = proto.name.trim(),
                urlTemplate = proto.urlTemplate.trim(),
            )
        }
    }
    val migratedEngines = if (existingEngines.isNotEmpty()) {
        existingEngines
    } else {
        val legacyName = customSearchEngineName.orEmpty().trim()
        val legacyUrl = customSearchEngineUrl.orEmpty().trim()
        val legacyValidation = if (legacyUrl.isNotEmpty()) {
            SearchEngineValidator.validateCustomTemplate(legacyUrl)
        } else {
            null
        }
        if (legacyValidation is CustomSearchValidationResult.Valid) {
            listOf(
                CustomSearchEngine(
                    id = LEGACY_CUSTOM_SEARCH_ENGINE_ID,
                    name = legacyName.ifBlank { "Custom" },
                    urlTemplate = legacyValidation.normalizedTemplate,
                ),
            )
        } else {
            emptyList()
        }
    }
    val persistedSelectedId = if (hasSelectedCustomSearchEngineId()) {
        selectedCustomSearchEngineId.trim().takeIf { it.isNotEmpty() }
    } else {
        null
    }
    val resolvedSelectedId: String?
    val effectiveSearchEngineId: SearchEngineId
    if (rawSearchEngineId == SearchEngineId.CUSTOM) {
        resolvedSelectedId = persistedSelectedId
            ?.takeIf { id -> migratedEngines.any { it.id == id } }
            ?: migratedEngines.firstOrNull()?.id
        if (resolvedSelectedId != null) {
            effectiveSearchEngineId = SearchEngineId.CUSTOM
        } else {
            effectiveSearchEngineId = SearchEngineId.GOOGLE
        }
    } else {
        resolvedSelectedId = persistedSelectedId?.takeIf { id -> migratedEngines.any { it.id == id } }
        effectiveSearchEngineId = rawSearchEngineId
    }

    return UserData(
        themeBrand = when (this.themeBrand) {
            null,
            ThemeBrandProto.THEME_BRAND_UNSPECIFIED,
            ThemeBrandProto.UNRECOGNIZED,
            ThemeBrandProto.THEME_BRAND_DEFAULT,
            -> ThemeBrand.DEFAULT

            ThemeBrandProto.THEME_BRAND_ANDROID -> ThemeBrand.ANDROID
        },
        darkThemeConfig = when (this.darkThemeConfig) {
            null,
            DarkThemeConfigProto.DARK_THEME_CONFIG_UNSPECIFIED,
            DarkThemeConfigProto.UNRECOGNIZED,
            DarkThemeConfigProto.DARK_THEME_CONFIG_FOLLOW_SYSTEM,
            -> DarkThemeConfig.FOLLOW_SYSTEM

            DarkThemeConfigProto.DARK_THEME_CONFIG_LIGHT -> DarkThemeConfig.LIGHT

            DarkThemeConfigProto.DARK_THEME_CONFIG_DARK -> DarkThemeConfig.DARK
        },
        useDynamicColor = this.useDynamicColor,
        trackingProtectionLevel = when (this.trackingProtectionLevel) {
            null,
            TrackingProtectionLevelProto.TRACKING_PROTECTION_LEVEL_UNSPECIFIED,
            TrackingProtectionLevelProto.UNRECOGNIZED,
            TrackingProtectionLevelProto.TRACKING_PROTECTION_LEVEL_STRICT,
            -> TrackingProtectionLevel.STRICT

            TrackingProtectionLevelProto.TRACKING_PROTECTION_LEVEL_STANDARD -> TrackingProtectionLevel.STANDARD

            TrackingProtectionLevelProto.TRACKING_PROTECTION_LEVEL_OFF -> TrackingProtectionLevel.OFF
        },
        searchEngineId = effectiveSearchEngineId,
        customSearchEngines = migratedEngines,
        selectedCustomSearchEngineId = resolvedSelectedId,
        autoArchiveDuration = when (this.autoArchiveDuration) {
            null,
            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_UNSPECIFIED,
            AutoArchiveDurationProto.UNRECOGNIZED,
            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_HOURS_24,
            -> AutoArchiveDuration.HOURS_24

            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_HOURS_12 -> AutoArchiveDuration.HOURS_12

            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_DAYS_7 -> AutoArchiveDuration.DAYS_7

            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_DAYS_30 -> AutoArchiveDuration.DAYS_30

            AutoArchiveDurationProto.AUTO_ARCHIVE_DURATION_NEVER -> AutoArchiveDuration.NEVER
        },
        showSearchSuggestions = if (this.hasShowSearchSuggestions()) this.showSearchSuggestions else true,
        showRecentSearches = if (this.hasShowRecentSearches()) this.showRecentSearches else true,
        searchBrowsingHistory = if (this.hasSearchBrowsingHistory()) this.searchBrowsingHistory else false,
        searchBookmarks = if (this.hasSearchBookmarks()) this.searchBookmarks else true,
        showClipboardSuggestions = if (this.hasShowClipboardSuggestions()) this.showClipboardSuggestions else true,
        autocompleteUrls = if (this.hasAutocompleteUrls()) this.autocompleteUrls else true,
        autoOpenKeyboardOnLaunch = if (this.hasAutoOpenKeyboardOnLaunch()) this.autoOpenKeyboardOnLaunch else true,
        appIcon = when (this.appIcon) {
            null,
            AppIconProto.APP_ICON_UNSPECIFIED,
            AppIconProto.UNRECOGNIZED,
            AppIconProto.APP_ICON_DEFAULT,
            -> AppIconVariant.DEFAULT

            AppIconProto.APP_ICON_LIGHT -> AppIconVariant.LIGHT

            AppIconProto.APP_ICON_DARK -> AppIconVariant.DARK

            AppIconProto.APP_ICON_MONOCHROME -> AppIconVariant.MONOCHROME
        },
        pullToRefreshEnabled = if (this.hasPullToRefreshEnabled()) this.pullToRefreshEnabled else true,
        scrollToHideToolbarEnabled = if (this.hasScrollToHideToolbarEnabled()) this.scrollToHideToolbarEnabled else true,
        swipeAddressBarToSwitchTabsEnabled = if (this.hasSwipeAddressBarToSwitchTabsEnabled()) this.swipeAddressBarToSwitchTabsEnabled else true,
        httpsOnlyMode = when (this.httpsOnlyMode) {
            null,
            HttpsOnlyModeProto.HTTPS_ONLY_UNSPECIFIED,
            HttpsOnlyModeProto.UNRECOGNIZED,
            HttpsOnlyModeProto.HTTPS_ONLY_ALL_TABS,
            -> HttpsOnlyMode.ALL_TABS

            HttpsOnlyModeProto.HTTPS_ONLY_OFF -> HttpsOnlyMode.OFF

            HttpsOnlyModeProto.HTTPS_ONLY_PRIVATE_TABS -> HttpsOnlyMode.PRIVATE_TABS
        },
        dohProtectionLevel = when (this.dohProtectionLevel) {
            null,
            DohProtectionLevelProto.DOH_PROTECTION_LEVEL_UNSPECIFIED,
            DohProtectionLevelProto.UNRECOGNIZED,
            DohProtectionLevelProto.DOH_DEFAULT,
            -> DohProtectionLevel.DEFAULT

            DohProtectionLevelProto.DOH_INCREASED -> DohProtectionLevel.INCREASED

            DohProtectionLevelProto.DOH_MAX -> DohProtectionLevel.MAX

            DohProtectionLevelProto.DOH_OFF -> DohProtectionLevel.OFF
        },
        dohProviderId = when (this.dohProviderId) {
            null,
            DohProviderIdProto.DOH_PROVIDER_UNSPECIFIED,
            DohProviderIdProto.UNRECOGNIZED,
            DohProviderIdProto.DOH_PROVIDER_CLOUDFLARE,
            -> DohProviderId.CLOUDFLARE

            DohProviderIdProto.DOH_PROVIDER_NEXTDNS -> DohProviderId.NEXTDNS

            DohProviderIdProto.DOH_PROVIDER_CUSTOM -> DohProviderId.CUSTOM
        },
        dohCustomProviderUrl = this.dohCustomProviderUrl.orEmpty(),
        globalPrivacyControlEnabled = if (this.hasGlobalPrivacyControlEnabled()) this.globalPrivacyControlEnabled else true,
        openLinksInAppsMode = when (this.openLinksInAppsMode) {
            null,
            OpenLinksInAppsModeProto.OPEN_LINKS_UNSPECIFIED,
            OpenLinksInAppsModeProto.UNRECOGNIZED,
            OpenLinksInAppsModeProto.OPEN_LINKS_ASK,
            -> OpenLinksInAppsMode.ASK_BEFORE_OPENING

            OpenLinksInAppsModeProto.OPEN_LINKS_ALWAYS -> OpenLinksInAppsMode.ALWAYS

            OpenLinksInAppsModeProto.OPEN_LINKS_NEVER -> OpenLinksInAppsMode.NEVER
        },
        sitePermissions = SitePermissionSettings(
            autoplay = when (this.siteAutoplayPolicy) {
                null,
                AutoplayPolicyProto.AUTOPLAY_UNSPECIFIED,
                AutoplayPolicyProto.UNRECOGNIZED,
                AutoplayPolicyProto.AUTOPLAY_BLOCK_ON_CELLULAR,
                -> AutoplayPolicy.BLOCK_ON_CELLULAR

                AutoplayPolicyProto.AUTOPLAY_ALLOW_AUDIO_AND_VIDEO -> AutoplayPolicy.ALLOW_AUDIO_AND_VIDEO

                AutoplayPolicyProto.AUTOPLAY_ALLOW_AUDIO_ONLY -> AutoplayPolicy.ALLOW_AUDIO_ONLY

                AutoplayPolicyProto.AUTOPLAY_BLOCK_AUDIO_AND_VIDEO -> AutoplayPolicy.BLOCK_AUDIO_AND_VIDEO
            },
            camera = this.siteCameraPolicy.toDomain(),
            crossSiteCookies = this.siteCrossSiteCookiesPolicy.toDomain(),
            localNetworkDevices = this.siteLocalNetworkDevicesPolicy.toDomain(),
            location = this.siteLocationPolicy.toDomain(),
            microphone = this.siteMicrophonePolicy.toDomain(),
            notifications = this.siteNotificationsPolicy.toDomain(),
            persistentStorage = this.sitePersistentStoragePolicy.toDomain(),
            drmContent = this.siteDrmPolicy.toDomain(),
        ),
        blockPrivateScreenshotsEnabled = if (this.hasBlockPrivateScreenshotsEnabled()) {
            this.blockPrivateScreenshotsEnabled
        } else {
            false
        },
        cookieBannerModeNormal = this.cookieBannerModeNormal.toDomain(),
        cookieBannerModePrivate = this.cookieBannerModePrivate.toDomain(),
        bangsEnabled = if (this.hasBangsEnabled()) {
            this.bangsEnabled
        } else {
            true
        },
        hasCompletedOnboarding = if (this.hasHasCompletedOnboarding()) {
            this.hasCompletedOnboarding
        } else {
            false
        },
        defaultBrowserPromptAttempts = this.defaultBrowserPromptAttempts,
        adBlockEnabled = if (this.hasAdBlockEnabled()) this.adBlockEnabled else true,
        forceDarkThemeEnabled = if (this.hasForceDarkThemeEnabled()) this.forceDarkThemeEnabled else false,
        adBlockAllowlistedHosts = this.adBlockAllowlistedHostsList
            .asSequence()
            .map(AdBlockerPolicy::normalizeHost)
            .filter { it.isNotBlank() }
            .toSet(),
        adBlockEnabledHosts = this.adBlockEnabledHostsList
            .asSequence()
            .map(AdBlockerPolicy::normalizeHost)
            .filter { it.isNotBlank() }
            .toSet(),
        deleteDownloadedFilesFromDevice = if (this.hasDeleteDownloadedFilesFromDevice()) {
            this.deleteDownloadedFilesFromDevice
        } else {
            false
        },
    )
}

internal const val LEGACY_CUSTOM_SEARCH_ENGINE_ID = "legacy-custom"

internal fun CustomSearchEngine.toProto(): CustomSearchEngineProto = CustomSearchEngineProto.newBuilder()
    .setId(id)
    .setName(name)
    .setUrlTemplate(urlTemplate)
    .build()

internal fun CookieBannerModeProto?.toDomain(): CookieBannerMode = when (this) {
    null,
    CookieBannerModeProto.COOKIE_BANNER_MODE_UNSPECIFIED,
    CookieBannerModeProto.UNRECOGNIZED,
    CookieBannerModeProto.COOKIE_BANNER_MODE_REJECT_ALL,
    -> CookieBannerMode.REJECT_ALL

    CookieBannerModeProto.COOKIE_BANNER_MODE_DISABLED -> CookieBannerMode.DISABLED

    CookieBannerModeProto.COOKIE_BANNER_MODE_REJECT_OR_ACCEPT -> CookieBannerMode.REJECT_OR_ACCEPT
}

internal fun CookieBannerMode.toProto(): CookieBannerModeProto = when (this) {
    CookieBannerMode.DISABLED -> CookieBannerModeProto.COOKIE_BANNER_MODE_DISABLED
    CookieBannerMode.REJECT_ALL -> CookieBannerModeProto.COOKIE_BANNER_MODE_REJECT_ALL
    CookieBannerMode.REJECT_OR_ACCEPT -> CookieBannerModeProto.COOKIE_BANNER_MODE_REJECT_OR_ACCEPT
}

internal fun GlobalPermissionPolicyProto?.toDomain(): GlobalPermissionPolicy = when (this) {
    null,
    GlobalPermissionPolicyProto.GLOBAL_PERMISSION_UNSPECIFIED,
    GlobalPermissionPolicyProto.UNRECOGNIZED,
    GlobalPermissionPolicyProto.GLOBAL_PERMISSION_ASK,
    -> GlobalPermissionPolicy.ASK_TO_ALLOW

    GlobalPermissionPolicyProto.GLOBAL_PERMISSION_BLOCKED -> GlobalPermissionPolicy.BLOCKED

    GlobalPermissionPolicyProto.GLOBAL_PERMISSION_ALLOWED -> GlobalPermissionPolicy.ALLOWED
}

internal fun GlobalPermissionPolicy.toProto(): GlobalPermissionPolicyProto = when (this) {
    GlobalPermissionPolicy.ASK_TO_ALLOW -> GlobalPermissionPolicyProto.GLOBAL_PERMISSION_ASK
    GlobalPermissionPolicy.BLOCKED -> GlobalPermissionPolicyProto.GLOBAL_PERMISSION_BLOCKED
    GlobalPermissionPolicy.ALLOWED -> GlobalPermissionPolicyProto.GLOBAL_PERMISSION_ALLOWED
}
