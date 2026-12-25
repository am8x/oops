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
package com.common.oops.feature.settings.impl.root

import androidx.annotation.StringRes
import com.common.oops.feature.settings.api.AboutSettingsNavKey
import com.common.oops.feature.settings.api.AddressBarSettingsNavKey
import com.common.oops.feature.settings.api.AppearanceSettingsNavKey
import com.common.oops.feature.settings.api.ClearBrowsingDataSettingsNavKey
import com.common.oops.feature.settings.api.CookieBannerSettingsNavKey
import com.common.oops.feature.settings.api.GlobalSiteSettingsNavKey
import com.common.oops.feature.settings.api.HttpsOnlySettingsNavKey
import com.common.oops.feature.settings.api.OpenLinksInAppsSettingsNavKey
import com.common.oops.feature.settings.api.OpenSourceLicensesNavKey
import com.common.oops.feature.settings.api.PrivacySettingsNavKey
import com.common.oops.feature.settings.api.SearchEngineSettingsNavKey
import com.common.oops.feature.settings.api.SearchSettingsNavKey
import com.common.oops.feature.settings.api.SecureConnectionsSettingsNavKey
import com.common.oops.feature.settings.api.SettingsDestinationNavKey
import com.common.oops.feature.settings.api.TabsAndLinksSettingsNavKey
import com.common.oops.feature.settings.api.TrackingProtectionSettingsNavKey
import com.common.oops.feature.settings.impl.R
import java.util.Locale

internal enum class SettingsRootSection(
    @StringRes val titleRes: Int,
) {
    DEFAULT_BROWSER(R.string.feature_settings_impl_default_browser),
    SEARCH(R.string.feature_settings_impl_root_search_title),
    ADDRESS_BAR(R.string.feature_settings_impl_root_address_bar_title),
    APPEARANCE_BEHAVIOR(R.string.feature_settings_impl_root_appearance_title),
    PRIVACY(R.string.feature_settings_impl_root_privacy_title),
    GLOBAL_SITE_SETTINGS(R.string.feature_settings_impl_root_global_site_settings_title),
    SECURE_CONNECTIONS(R.string.feature_settings_impl_root_connections_title),
    TABS_LINKS(R.string.feature_settings_impl_root_tabs_title),
    ABOUT_SUPPORT(R.string.feature_settings_impl_help_and_settings),
}

internal sealed interface SettingsSearchAction {
    data class Navigate(val navKey: SettingsDestinationNavKey) : SettingsSearchAction
    data object RequestDefaultBrowser : SettingsSearchAction
}

internal data class SettingsAvailabilityContext(
    val supportsDynamicColor: Boolean,
)

internal data class SettingsSearchEntry(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int? = null,
    val section: SettingsRootSection,
    @StringRes val breadcrumbRes: List<Int>,
    val keywords: List<String> = emptyList(),
    val action: SettingsSearchAction,
    val isAvailable: (SettingsAvailabilityContext) -> Boolean = { true },
)

internal data class SettingsSearchResultGroup(
    val section: SettingsRootSection,
    @StringRes val sectionTitleRes: Int,
    val items: List<SettingsSearchEntry>,
)

internal data class PreparedSettingsSearchEntry(
    val entry: SettingsSearchEntry,
    val searchHaystack: String,
)

internal class PreparedSettingsSearchIndex(
    val entries: List<PreparedSettingsSearchEntry>,
)

internal sealed interface SettingsSearchUiState {
    data object EmptyPrompt : SettingsSearchUiState
    data object NoResults : SettingsSearchUiState
    data class Results(val groups: List<SettingsSearchResultGroup>) : SettingsSearchUiState
}

internal object SettingsSearchIndex {

    private val SEARCH = R.string.feature_settings_impl_root_search_title
    private val ADDRESS_BAR = R.string.feature_settings_impl_root_address_bar_title
    private val APPEARANCE = R.string.feature_settings_impl_root_appearance_title
    private val PRIVACY = R.string.feature_settings_impl_root_privacy_title
    private val GLOBAL_SITE_SETTINGS = R.string.feature_settings_impl_root_global_site_settings_title
    private val SECURE_CONNECTIONS = R.string.feature_settings_impl_root_connections_title
    private val TABS_LINKS = R.string.feature_settings_impl_root_tabs_title
    private val ABOUT = R.string.feature_settings_impl_help_and_settings

    private val SEARCH_ENGINE_GROUP = R.string.feature_settings_impl_search_subsection_engine
    private val SEARCH_SUGGESTIONS_GROUP = R.string.feature_settings_impl_search_subsection_suggestions
    private val SEARCH_SHORTCUTS_GROUP = R.string.feature_settings_impl_search_subsection_shortcuts
    private val ADDRESS_SUGGESTIONS_GROUP = R.string.feature_settings_impl_address_bar_subsection_suggestions
    private val ADDRESS_TYPING_GROUP = R.string.feature_settings_impl_address_bar_subsection_typing
    private val ADDRESS_STARTUP_GROUP = R.string.feature_settings_impl_address_bar_subsection_startup
    private val GESTURES_GROUP = R.string.feature_settings_impl_appearance_subsection_gestures
    private val PRIVACY_TRACKING_GROUP = R.string.feature_settings_impl_privacy_subsection_tracking
    private val PRIVACY_PREFERENCES_GROUP = R.string.feature_settings_impl_privacy_subsection_preferences
    private val PRIVACY_PRIVATE_GROUP = R.string.feature_settings_impl_privacy_subsection_private_browsing
    private val PRIVACY_DATA_GROUP = R.string.feature_settings_impl_privacy_subsection_data
    private val TABS_LINKS_OPEN_GROUP = R.string.feature_settings_impl_tabs_subsection_open_links
    private val ABOUT_SUPPORT_GROUP = R.string.feature_settings_impl_about_support_section
    private val ABOUT_LEGAL_GROUP = R.string.feature_settings_impl_about_legal_section
    private val ABOUT_APP_INFO_GROUP = R.string.feature_settings_impl_about_app_info_section

    val entries: List<SettingsSearchEntry> = buildList {
        add(
            SettingsSearchEntry(
                id = "default_browser",
                titleRes = R.string.feature_settings_impl_default_browser_not_default,
                subtitleRes = R.string.feature_settings_impl_default_browser_not_default_subtitle,
                section = SettingsRootSection.DEFAULT_BROWSER,
                breadcrumbRes = listOf(R.string.feature_settings_impl_default_browser),
                keywords = listOf(
                    "default",
                    "browser",
                    "links",
                    "system",
                    "make default",
                    "set default",
                    "main browser",
                ),
                action = SettingsSearchAction.RequestDefaultBrowser,
            ),
        )

        // Search
        add(
            SettingsSearchEntry(
                id = "search.root",
                titleRes = R.string.feature_settings_impl_root_search_title,
                subtitleRes = R.string.feature_settings_impl_root_search_subtitle,
                section = SettingsRootSection.SEARCH,
                breadcrumbRes = listOf(SEARCH),
                keywords = listOf(
                    "search",
                    "settings",
                    "engine",
                    "suggestions",
                    "bangs",
                    "search & address bar",
                    "address bar",
                    "omnibox",
                ),
                action = SettingsSearchAction.Navigate(SearchSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "search.default_engine",
                titleRes = R.string.feature_settings_impl_default_search_engine,
                subtitleRes = R.string.feature_settings_impl_search_subsection_engine,
                section = SettingsRootSection.SEARCH,
                breadcrumbRes = listOf(SEARCH, SEARCH_ENGINE_GROUP),
                keywords = listOf(
                    "google",
                    "duckduckgo",
                    "kagi",
                    "brave",
                    "perplexity",
                    "change search",
                    "search provider",
                    "custom search",
                    "add search engine",
                    "custom",
                    "url",
                    "template",
                    "%s",
                ),
                action = SettingsSearchAction.Navigate(SearchEngineSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "search.suggestions",
                titleRes = R.string.feature_settings_impl_show_search_suggestions,
                subtitleRes = R.string.feature_settings_impl_show_search_suggestions_subtitle,
                section = SettingsRootSection.SEARCH,
                breadcrumbRes = listOf(SEARCH, SEARCH_SUGGESTIONS_GROUP),
                keywords = listOf(
                    "search",
                    "suggestions",
                    "query",
                    "autocomplete",
                    "predictions",
                    "ideas",
                    "suggest",
                    "autocomplete search",
                ),
                action = SettingsSearchAction.Navigate(SearchSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "search.recent_searches",
                titleRes = R.string.feature_settings_impl_show_recent_searches,
                subtitleRes = R.string.feature_settings_impl_show_recent_searches_subtitle,
                section = SettingsRootSection.SEARCH,
                breadcrumbRes = listOf(SEARCH, SEARCH_SUGGESTIONS_GROUP),
                keywords = listOf(
                    "recent",
                    "searches",
                    "history",
                    "previous searches",
                    "last searches",
                    "search history",
                ),
                action = SettingsSearchAction.Navigate(SearchSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "search.bangs",
                titleRes = R.string.feature_settings_impl_enable_bangs,
                subtitleRes = R.string.feature_settings_impl_enable_bangs_subtitle,
                section = SettingsRootSection.SEARCH,
                breadcrumbRes = listOf(SEARCH, SEARCH_SHORTCUTS_GROUP),
                keywords = listOf(
                    "bangs",
                    "!bangs",
                    "!w",
                    "!yt",
                    "shortcuts",
                    "shortcut",
                    "bang",
                    "wikipedia",
                    "youtube",
                    "ai",
                    "duckduckgo",
                    "search shortcuts",
                    "search shortcuts (!bangs)",
                    "old name enable !bangs",
                ),
                action = SettingsSearchAction.Navigate(SearchSettingsNavKey),
            ),
        )

        // Address bar
        add(
            SettingsSearchEntry(
                id = "address_bar.root",
                titleRes = R.string.feature_settings_impl_root_address_bar_title,
                subtitleRes = R.string.feature_settings_impl_root_address_bar_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR),
                keywords = listOf(
                    "address",
                    "bar",
                    "url",
                    "omnibox",
                    "suggestions",
                    "search & address bar",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "address_bar.history",
                titleRes = R.string.feature_settings_impl_search_browsing_history,
                subtitleRes = R.string.feature_settings_impl_search_browsing_history_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR, ADDRESS_SUGGESTIONS_GROUP),
                keywords = listOf(
                    "browsing",
                    "history",
                    "visited",
                    "pages",
                    "history suggestions",
                    "visited sites",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "address_bar.bookmarks",
                titleRes = R.string.feature_settings_impl_search_bookmarks,
                subtitleRes = R.string.feature_settings_impl_search_bookmarks_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR, ADDRESS_SUGGESTIONS_GROUP),
                keywords = listOf(
                    "bookmarks",
                    "saved",
                    "favorites",
                    "saved sites",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "address_bar.clipboard",
                titleRes = R.string.feature_settings_impl_show_clipboard_suggestions,
                subtitleRes = R.string.feature_settings_impl_show_clipboard_suggestions_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR, ADDRESS_SUGGESTIONS_GROUP),
                keywords = listOf(
                    "clipboard",
                    "copied",
                    "copied links",
                    "paste",
                    "link",
                    "old name show clipboard suggestions",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "address_bar.autocomplete",
                titleRes = R.string.feature_settings_impl_autocomplete_urls,
                subtitleRes = R.string.feature_settings_impl_autocomplete_urls_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR, ADDRESS_TYPING_GROUP),
                keywords = listOf(
                    "autocomplete",
                    "urls",
                    "domain",
                    "typing",
                    "autofill",
                    "url",
                    "complete address",
                    "autocomplete web addresses",
                    "old name autocomplete urls",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "address_bar.auto_open_keyboard",
                titleRes = R.string.feature_settings_impl_auto_open_keyboard,
                subtitleRes = R.string.feature_settings_impl_auto_open_keyboard_subtitle,
                section = SettingsRootSection.ADDRESS_BAR,
                breadcrumbRes = listOf(ADDRESS_BAR, ADDRESS_STARTUP_GROUP),
                keywords = listOf(
                    "keyboard",
                    "startup",
                    "launch",
                    "focus",
                    "start with keyboard open",
                    "old name auto-open keyboard",
                ),
                action = SettingsSearchAction.Navigate(AddressBarSettingsNavKey),
            ),
        )

        // Appearance & behavior
        add(
            SettingsSearchEntry(
                id = "appearance.root",
                titleRes = R.string.feature_settings_impl_root_appearance_title,
                subtitleRes = R.string.feature_settings_impl_root_appearance_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE),
                keywords = listOf(
                    "appearance",
                    "behavior",
                    "theme",
                    "gestures",
                    "toolbar",
                    "links",
                ),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.theme",
                titleRes = R.string.feature_settings_impl_theme_mode,
                subtitleRes = R.string.feature_settings_impl_theme_system_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE, R.string.feature_settings_impl_theme_mode),
                keywords = listOf("theme", "dark", "light", "system", "night", "black", "appearance"),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.dynamic_color",
                titleRes = R.string.feature_settings_impl_dynamic_color,
                subtitleRes = R.string.feature_settings_impl_dynamic_color_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE, R.string.feature_settings_impl_dynamic_color),
                keywords = listOf("dynamic", "colors", "wallpaper", "material you", "accent colors"),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
                isAvailable = { it.supportsDynamicColor },
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.pull_to_refresh",
                titleRes = R.string.feature_settings_impl_pull_to_refresh,
                subtitleRes = R.string.feature_settings_impl_pull_to_refresh_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE, GESTURES_GROUP),
                keywords = listOf("pull", "refresh", "reload", "gesture", "swipe down", "pull to refresh"),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.scroll_hide_toolbar",
                titleRes = R.string.feature_settings_impl_scroll_to_hide_toolbar,
                subtitleRes = R.string.feature_settings_impl_scroll_to_hide_toolbar_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE, GESTURES_GROUP),
                keywords = listOf(
                    "scroll",
                    "hide",
                    "toolbar",
                    "bottom",
                    "bar",
                    "full screen",
                    "bottom bar",
                    "hide bar",
                    "hide toolbar when scrolling",
                    "old name scroll to hide toolbar",
                ),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.swipe_address_bar",
                titleRes = R.string.feature_settings_impl_swipe_address_bar,
                subtitleRes = R.string.feature_settings_impl_swipe_address_bar_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(APPEARANCE, GESTURES_GROUP),
                keywords = listOf(
                    "swipe",
                    "address",
                    "bar",
                    "switch",
                    "tabs",
                    "gesture",
                    "switch tabs",
                    "left right",
                    "swipe address bar to switch tabs",
                ),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "appearance.delete_downloads",
                titleRes = R.string.feature_settings_impl_delete_downloads_title,
                subtitleRes = R.string.feature_settings_impl_delete_downloads_subtitle,
                section = SettingsRootSection.APPEARANCE_BEHAVIOR,
                breadcrumbRes = listOf(
                    APPEARANCE,
                    R.string.feature_settings_impl_appearance_subsection_downloads,
                ),
                keywords = listOf(
                    "download",
                    "downloads",
                    "delete",
                    "remove",
                    "storage",
                    "file",
                    "files",
                    "device",
                    "history",
                ),
                action = SettingsSearchAction.Navigate(AppearanceSettingsNavKey),
            ),
        )

        // Privacy
        add(
            SettingsSearchEntry(
                id = "privacy.root",
                titleRes = R.string.feature_settings_impl_root_privacy_title,
                subtitleRes = R.string.feature_settings_impl_root_privacy_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY),
                keywords = listOf(
                    "privacy",
                    "security",
                    "privacy & security",
                    "tracking",
                    "protection",
                    "cookies",
                    "https",
                    "browsing",
                    "data",
                ),
                action = SettingsSearchAction.Navigate(PrivacySettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "privacy.tracking_protection",
                titleRes = R.string.feature_settings_impl_tracking_protection,
                subtitleRes = R.string.feature_settings_impl_tracking_protection_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY, PRIVACY_TRACKING_GROUP),
                keywords = listOf(
                    "etp",
                    "tracking",
                    "protection",
                    "standard",
                    "strict",
                    "strong",
                    "trackers",
                    "fingerprint",
                    "fingerprinters",
                    "cryptominer",
                    "cryptominers",
                    "social",
                    "social media trackers",
                    "cross-site cookies",
                    "redirect trackers",
                ),
                action = SettingsSearchAction.Navigate(TrackingProtectionSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "privacy.gpc",
                titleRes = R.string.feature_settings_impl_gpc_title,
                subtitleRes = R.string.feature_settings_impl_gpc_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY, PRIVACY_PREFERENCES_GROUP),
                keywords = listOf(
                    "gpc",
                    "global",
                    "privacy",
                    "control",
                    "sell",
                    "share",
                    "do not sell",
                    "do not track",
                    "global privacy control",
                ),
                action = SettingsSearchAction.Navigate(PrivacySettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "privacy.cookie_banner",
                titleRes = R.string.feature_settings_impl_cookie_banner_title,
                subtitleRes = R.string.feature_settings_impl_cookie_banner_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY, PRIVACY_PREFERENCES_GROUP),
                keywords = listOf(
                    "cookie",
                    "banner",
                    "banners",
                    "consent",
                    "reject",
                    "popup",
                    "pop-up",
                    "gdpr",
                    "cookie notice",
                    "reject cookies",
                    "accept cookies",
                    "cookie banner handling",
                    "cookie banners",
                    "old name cookie banner handling",
                ),
                action = SettingsSearchAction.Navigate(CookieBannerSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "privacy.private_screenshots",
                titleRes = R.string.feature_settings_impl_block_private_screenshots,
                subtitleRes = R.string.feature_settings_impl_block_private_screenshots_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY, PRIVACY_PRIVATE_GROUP),
                keywords = listOf(
                    "screenshots",
                    "screenshot",
                    "screen",
                    "recording",
                    "screen recording",
                    "private",
                    "incognito",
                    "app switcher",
                    "recents",
                    "hide private tabs",
                ),
                action = SettingsSearchAction.Navigate(PrivacySettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "privacy.clear_browsing_data",
                titleRes = R.string.feature_settings_impl_clear_browsing_data,
                subtitleRes = R.string.feature_settings_impl_clear_browsing_data_subtitle,
                section = SettingsRootSection.PRIVACY,
                breadcrumbRes = listOf(PRIVACY, PRIVACY_DATA_GROUP),
                keywords = listOf(
                    "clear",
                    "delete",
                    "erase",
                    "wipe",
                    "clean",
                    "browsing",
                    "data",
                    "cache",
                    "cookies",
                    "history",
                    "open tabs",
                    "permissions",
                    "browsing data",
                ),
                action = SettingsSearchAction.Navigate(ClearBrowsingDataSettingsNavKey),
            ),
        )

        // Global Site Settings
        add(
            SettingsSearchEntry(
                id = "global_site_settings.root",
                titleRes = R.string.feature_settings_impl_root_global_site_settings_title,
                subtitleRes = R.string.feature_settings_impl_root_global_site_settings_subtitle,
                section = SettingsRootSection.GLOBAL_SITE_SETTINGS,
                breadcrumbRes = listOf(GLOBAL_SITE_SETTINGS),
                keywords = listOf(
                    "site",
                    "settings",
                    "ads",
                    "ublock",
                    "dark",
                    "theme",
                    "websites",
                    "global site settings",
                ),
                action = SettingsSearchAction.Navigate(GlobalSiteSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "global_site_settings.block_ads",
                titleRes = R.string.feature_settings_impl_global_site_settings_block_ads_title,
                subtitleRes = R.string.feature_settings_impl_global_site_settings_block_ads_subtitle,
                section = SettingsRootSection.GLOBAL_SITE_SETTINGS,
                breadcrumbRes = listOf(GLOBAL_SITE_SETTINGS),
                keywords = listOf(
                    "block",
                    "ads",
                    "adblock",
                    "ad blocker",
                    "popups",
                    "popup",
                    "trackers",
                    "ublock",
                    "ublock origin",
                    "origin",
                    "old section global site settings",
                ),
                action = SettingsSearchAction.Navigate(GlobalSiteSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "global_site_settings.force_dark_theme",
                titleRes = R.string.feature_settings_impl_global_site_settings_force_dark_title,
                subtitleRes = R.string.feature_settings_impl_global_site_settings_force_dark_subtitle,
                section = SettingsRootSection.GLOBAL_SITE_SETTINGS,
                breadcrumbRes = listOf(GLOBAL_SITE_SETTINGS),
                keywords = listOf(
                    "force",
                    "dark",
                    "theme",
                    "websites",
                    "night",
                    "night mode",
                    "black",
                    "force dark theme",
                    "dark mode for websites",
                    "dark pages",
                    "old name force dark theme",
                    "old section global site settings",
                ),
                action = SettingsSearchAction.Navigate(GlobalSiteSettingsNavKey),
            ),
        )

        // Secure connections
        add(
            SettingsSearchEntry(
                id = "connections.root",
                titleRes = R.string.feature_settings_impl_root_connections_title,
                subtitleRes = R.string.feature_settings_impl_root_connections_subtitle,
                section = SettingsRootSection.SECURE_CONNECTIONS,
                breadcrumbRes = listOf(SECURE_CONNECTIONS),
                keywords = listOf("secure", "connections", "https", "secure connections"),
                action = SettingsSearchAction.Navigate(SecureConnectionsSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "connections.https_only",
                titleRes = R.string.feature_settings_impl_https_only_mode,
                subtitleRes = R.string.feature_settings_impl_https_only_mode_subtitle,
                section = SettingsRootSection.SECURE_CONNECTIONS,
                breadcrumbRes = listOf(SECURE_CONNECTIONS, R.string.feature_settings_impl_https_only_mode),
                keywords = listOf(
                    "https",
                    "only",
                    "https-only mode",
                    "secure",
                    "padlock",
                    "encrypted",
                    "insecure site",
                    "http",
                    "ssl",
                    "tls",
                    "old section secure connections",
                ),
                action = SettingsSearchAction.Navigate(HttpsOnlySettingsNavKey),
            ),
        )

        // Tabs & links
        add(
            SettingsSearchEntry(
                id = "tabs_links.root",
                titleRes = R.string.feature_settings_impl_root_tabs_title,
                subtitleRes = R.string.feature_settings_impl_root_tabs_subtitle,
                section = SettingsRootSection.TABS_LINKS,
                breadcrumbRes = listOf(TABS_LINKS),
                keywords = listOf("tabs", "links", "apps", "tabs & links"),
                action = SettingsSearchAction.Navigate(TabsAndLinksSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "tabs_links.open_links_in_apps",
                titleRes = R.string.feature_settings_impl_open_links_in_apps,
                subtitleRes = R.string.feature_settings_impl_open_links_subtitle,
                section = SettingsRootSection.TABS_LINKS,
                breadcrumbRes = listOf(TABS_LINKS),
                keywords = listOf(
                    "open",
                    "links",
                    "apps",
                    "external",
                    "external app",
                    "deep link",
                    "open in app",
                    "old section tabs & links",
                ),
                action = SettingsSearchAction.Navigate(OpenLinksInAppsSettingsNavKey),
            ),
        )

        // About & support
        add(
            SettingsSearchEntry(
                id = "about.root",
                titleRes = R.string.feature_settings_impl_help_and_settings,
                subtitleRes = R.string.feature_settings_impl_help_and_settings_subtitle,
                section = SettingsRootSection.ABOUT_SUPPORT,
                breadcrumbRes = listOf(ABOUT),
                keywords = listOf("about", "support", "help", "feedback", "version"),
                action = SettingsSearchAction.Navigate(AboutSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "about.send_feedback",
                titleRes = R.string.feature_settings_impl_help_contact_team,
                subtitleRes = R.string.feature_settings_impl_help_contact_team_subtitle,
                section = SettingsRootSection.ABOUT_SUPPORT,
                breadcrumbRes = listOf(ABOUT, ABOUT_SUPPORT_GROUP),
                keywords = listOf("feedback", "bug", "report", "problem", "email", "contact", "diagnostics"),
                action = SettingsSearchAction.Navigate(AboutSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "about.terms_privacy",
                titleRes = R.string.feature_settings_impl_help_terms_privacy,
                subtitleRes = R.string.feature_settings_impl_help_terms_privacy_subtitle,
                section = SettingsRootSection.ABOUT_SUPPORT,
                breadcrumbRes = listOf(ABOUT, ABOUT_LEGAL_GROUP),
                keywords = listOf("terms", "privacy", "policy", "legal", "privacy policy"),
                action = SettingsSearchAction.Navigate(AboutSettingsNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "about.open_source_licenses",
                titleRes = R.string.feature_settings_impl_help_open_source_licenses,
                subtitleRes = R.string.feature_settings_impl_help_open_source_licenses_subtitle,
                section = SettingsRootSection.ABOUT_SUPPORT,
                breadcrumbRes = listOf(ABOUT, ABOUT_LEGAL_GROUP),
                keywords = listOf("open", "source", "licenses", "libraries", "third-party", "credits"),
                action = SettingsSearchAction.Navigate(OpenSourceLicensesNavKey),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "about.app_info",
                titleRes = R.string.feature_settings_impl_help_app_info,
                section = SettingsRootSection.ABOUT_SUPPORT,
                breadcrumbRes = listOf(ABOUT, ABOUT_APP_INFO_GROUP),
                keywords = listOf(
                    "app",
                    "info",
                    "version",
                    "build",
                    "code",
                    "update",
                    "app info",
                    "about oops",
                    "old name app info",
                ),
                action = SettingsSearchAction.Navigate(AboutSettingsNavKey),
            ),
        )
    }

    fun prepare(
        availability: SettingsAvailabilityContext,
        resolveString: (Int) -> String,
    ): PreparedSettingsSearchIndex {
        val preparedEntries = entries.mapNotNull { entry ->
            if (!entry.isAvailable(availability)) return@mapNotNull null
            val title = resolveString(entry.titleRes).lowercase(Locale.ROOT)
            val subtitle = entry.subtitleRes?.let { resolveString(it).lowercase(Locale.ROOT) }.orEmpty()
            val section = resolveString(entry.section.titleRes).lowercase(Locale.ROOT)
            val breadcrumbs = entry.breadcrumbRes
                .joinToString(separator = " ") { resolveString(it) }
                .lowercase(Locale.ROOT)
            val haystack = buildString {
                append(title)
                append(' ')
                append(subtitle)
                append(' ')
                append(section)
                append(' ')
                append(breadcrumbs)
                for (keyword in entry.keywords) {
                    append(' ')
                    append(keyword.lowercase(Locale.ROOT))
                }
            }
            PreparedSettingsSearchEntry(
                entry = entry,
                searchHaystack = haystack,
            )
        }
        return PreparedSettingsSearchIndex(preparedEntries)
    }

    fun search(
        query: String,
        preparedIndex: PreparedSettingsSearchIndex,
    ): SettingsSearchUiState {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return SettingsSearchUiState.EmptyPrompt

        val tokens = trimmed.lowercase(Locale.ROOT)
            .split(WHITESPACE_REGEX)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return SettingsSearchUiState.EmptyPrompt

        val matched = preparedIndex.entries.mapNotNull { prepared ->
            if (tokens.all { token -> prepared.searchHaystack.contains(token) }) {
                prepared.entry
            } else {
                null
            }
        }

        if (matched.isEmpty()) return SettingsSearchUiState.NoResults

        val grouped = matched.groupBy { it.section }
        val orderedGroups = SettingsRootSection.entries.mapNotNull { section ->
            val items = grouped[section] ?: return@mapNotNull null
            SettingsSearchResultGroup(
                section = section,
                sectionTitleRes = section.titleRes,
                items = items,
            )
        }
        return SettingsSearchUiState.Results(orderedGroups)
    }

    fun search(
        query: String,
        availability: SettingsAvailabilityContext,
        resolveString: (Int) -> String,
    ): SettingsSearchUiState = search(
        query = query,
        preparedIndex = prepare(availability = availability, resolveString = resolveString),
    )

    private val WHITESPACE_REGEX = Regex("\\s+")
}
