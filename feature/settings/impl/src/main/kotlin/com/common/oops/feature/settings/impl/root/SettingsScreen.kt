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

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsBackground
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.feature.settings.api.AboutSettingsNavKey
import com.common.oops.feature.settings.api.AddressBarSettingsNavKey
import com.common.oops.feature.settings.api.AppearanceSettingsNavKey
import com.common.oops.feature.settings.api.GlobalSiteSettingsNavKey
import com.common.oops.feature.settings.api.PrivacySettingsNavKey
import com.common.oops.feature.settings.api.SearchSettingsNavKey
import com.common.oops.feature.settings.api.SecureConnectionsSettingsNavKey
import com.common.oops.feature.settings.api.TabsAndLinksSettingsNavKey
import com.common.oops.feature.settings.impl.R
import com.common.oops.feature.settings.impl.SettingsBadgeSeeds
import com.common.oops.feature.settings.impl.components.SettingsIconBadge
import com.common.oops.feature.settings.impl.components.SettingsSegmentedContentPadding
import com.common.oops.feature.settings.impl.components.SettingsSubPageScaffold
import com.common.oops.feature.settings.impl.components.settingsLazyListContentPadding
import com.common.oops.feature.settings.impl.components.settingsPrimarySegmentedColors
import com.common.oops.feature.settings.impl.components.settingsSegmentedColors
import kotlinx.coroutines.launch

private data class RootDestinationSpec(
    val titleRes: Int,
    val subtitleRes: Int,
    val iconRes: Int,
    val seedColor: Color,
    val navKey: NavKey,
)

private val EVERYDAY_SETTINGS_DESTINATIONS = listOf(
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_search_title,
        subtitleRes = R.string.feature_settings_impl_root_search_subtitle,
        iconRes = OopsIcons.ManageSearchFilled,
        seedColor = SettingsBadgeSeeds.Search,
        navKey = SearchSettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_address_bar_title,
        subtitleRes = R.string.feature_settings_impl_root_address_bar_subtitle,
        iconRes = OopsIcons.InputSearchFilled,
        seedColor = SettingsBadgeSeeds.AddressBar,
        navKey = AddressBarSettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_appearance_title,
        subtitleRes = R.string.feature_settings_impl_root_appearance_subtitle,
        iconRes = OopsIcons.PaletteFilled,
        seedColor = SettingsBadgeSeeds.Appearance,
        navKey = AppearanceSettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_privacy_title,
        subtitleRes = R.string.feature_settings_impl_root_privacy_subtitle,
        iconRes = OopsIcons.ShieldFilled,
        seedColor = SettingsBadgeSeeds.Privacy,
        navKey = PrivacySettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_global_site_settings_title,
        subtitleRes = R.string.feature_settings_impl_root_global_site_settings_subtitle,
        iconRes = OopsIcons.Tune,
        seedColor = SettingsBadgeSeeds.Websites,
        navKey = GlobalSiteSettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_connections_title,
        subtitleRes = R.string.feature_settings_impl_root_connections_subtitle,
        iconRes = OopsIcons.LockFilled,
        seedColor = SettingsBadgeSeeds.SecureConnections,
        navKey = SecureConnectionsSettingsNavKey,
    ),
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_root_tabs_title,
        subtitleRes = R.string.feature_settings_impl_root_tabs_subtitle,
        iconRes = OopsIcons.TabFilled,
        seedColor = SettingsBadgeSeeds.TabsAndLinks,
        navKey = TabsAndLinksSettingsNavKey,
    ),
)

private val UTILITY_SETTINGS_DESTINATIONS = listOf(
    RootDestinationSpec(
        titleRes = R.string.feature_settings_impl_help_and_settings,
        subtitleRes = R.string.feature_settings_impl_help_and_settings_subtitle,
        iconRes = OopsIcons.HelpFilled,
        seedColor = SettingsBadgeSeeds.About,
        navKey = AboutSettingsNavKey,
    ),
)

@Composable
internal fun SettingsRoute(
    onNavigateTo: (NavKey) -> Unit,
    onNavigateBack: () -> Unit,
    onShowSnackbar: suspend (String, String?) -> Boolean = { _, _ -> false },
    modifier: Modifier = Modifier,
    viewModel: SettingsRootViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val defaultBrowserUnavailableMessage = stringResource(
        R.string.feature_settings_impl_default_browser_unavailable,
    )

    LifecycleResumeEffect(viewModel) {
        viewModel.onRefreshDefaultBrowserStatus()
        onPauseOrDispose {}
    }

    val defaultBrowserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.onRefreshDefaultBrowserStatus()
    }

    SettingsScreen(
        uiState = uiState,
        onNavigateTo = onNavigateTo,
        onNavigateBack = onNavigateBack,
        onRequestDefaultBrowser = {
            scope.launch {
                runCatching {
                    val intent = viewModel.createDefaultBrowserIntent()
                    defaultBrowserLauncher.launch(intent)
                }.onFailure {
                    onShowSnackbar(defaultBrowserUnavailableMessage, null)
                }
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsScreen(
    uiState: SettingsRootUiState,
    onNavigateTo: (NavKey) -> Unit,
    onNavigateBack: () -> Unit,
    onRequestDefaultBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.feature_settings_impl_title),
        onNavigateBack = onNavigateBack,
        isRoot = true,
        modifier = modifier,
    ) { padding ->
        val itemColors = settingsSegmentedColors()
        val defaultBrowserColors = settingsPrimarySegmentedColors()

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = settingsLazyListContentPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "item-settings-search", contentType = "search_bar") {
                SettingsSearchBarWithOverlay(
                    supportsDynamicColor = uiState.supportsDynamicColor,
                    onSearchAction = { action ->
                        when (action) {
                            is SettingsSearchAction.Navigate -> onNavigateTo(action.navKey)
                            SettingsSearchAction.RequestDefaultBrowser -> onRequestDefaultBrowser()
                        }
                    },
                )
            }

            if (!uiState.isDefaultBrowser) {
                item(key = "item-default-browser", contentType = "default_browser") {
                    SegmentedListItem(
                        onClick = onRequestDefaultBrowser,
                        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                        colors = defaultBrowserColors,
                        contentPadding = SettingsSegmentedContentPadding,
                        leadingContent = {
                            SettingsIconBadge(
                                iconRes = OopsIcons.LanguageFilled,
                                seedColor = SettingsBadgeSeeds.DefaultBrowser,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = stringResource(
                                    R.string.feature_settings_impl_default_browser_not_default_subtitle,
                                ),
                            )
                        },
                    ) {
                        Text(
                            text = stringResource(
                                R.string.feature_settings_impl_default_browser_not_default,
                            ),
                        )
                    }
                }
            }

            item(key = "group-everyday-settings", contentType = "destination_group") {
                RootDestinationGroup(
                    destinations = EVERYDAY_SETTINGS_DESTINATIONS,
                    onNavigateTo = onNavigateTo,
                )
            }

            item(key = "group-advanced-about", contentType = "destination_group") {
                RootDestinationGroup(
                    destinations = UTILITY_SETTINGS_DESTINATIONS,
                    onNavigateTo = onNavigateTo,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RootDestinationGroup(
    destinations: List<RootDestinationSpec>,
    onNavigateTo: (NavKey) -> Unit,
) {
    val itemColors = settingsSegmentedColors()
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        destinations.forEachIndexed { index, spec ->
            SegmentedListItem(
                onClick = { onNavigateTo(spec.navKey) },
                shapes = ListItemDefaults.segmentedShapes(index = index, count = destinations.size),
                colors = itemColors,
                contentPadding = SettingsSegmentedContentPadding,
                leadingContent = {
                    SettingsIconBadge(
                        iconRes = spec.iconRes,
                        seedColor = spec.seedColor,
                    )
                },
                supportingContent = {
                    Text(text = stringResource(spec.subtitleRes))
                },
            ) {
                Text(text = stringResource(spec.titleRes))
            }
        }
    }
}

@ThemePreviews
@Composable
private fun SettingsScreenNotDefaultPreview() {
    OopsTheme {
        OopsBackground {
            SettingsScreen(
                uiState = SettingsRootUiState(
                    isDefaultBrowser = false,
                    supportsDynamicColor = true,
                ),
                onNavigateTo = {},
                onNavigateBack = {},
                onRequestDefaultBrowser = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun SettingsScreenIsDefaultPreview() {
    OopsTheme {
        OopsBackground {
            SettingsScreen(
                uiState = SettingsRootUiState(
                    isDefaultBrowser = true,
                    supportsDynamicColor = true,
                ),
                onNavigateTo = {},
                onNavigateBack = {},
                onRequestDefaultBrowser = {},
            )
        }
    }
}
