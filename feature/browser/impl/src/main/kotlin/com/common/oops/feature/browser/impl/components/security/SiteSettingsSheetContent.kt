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
package com.common.oops.feature.browser.impl.components.security

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.model.browser.ConnectionSecurityState
import com.common.oops.core.model.browser.CookieBannerPageStatus
import com.common.oops.core.ui.search.browserSheetItemContainerColor
import com.common.oops.feature.browser.impl.R

/**
 * In-place Site Settings sheet content transitioned from Page Options.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SiteSettingsSheetContent(
    uiState: SiteSettingsUiState,
    onToggleTrackingProtection: (exempt: Boolean) -> Unit,
    onToggleCookieBannerException: (exempt: Boolean) -> Unit,
    onToggleBlockAds: (enabled: Boolean) -> Unit,
    onToggleForceDarkTheme: (enabled: Boolean) -> Unit,
    onClearSiteData: () -> Unit,
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    val itemColors = ListItemDefaults.segmentedColors(
        containerColor = browserSheetItemContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        leadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val securityInfo = uiState.securityInfo
    val isWebSite = securityInfo.securityState != ConnectionSecurityState.INTERNAL &&
        securityInfo.origin.isNotBlank()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WebsiteIdentityCard(
            pageTitle = uiState.pageTitle,
            pageUrl = uiState.pageUrl,
            hostFallback = securityInfo.host,
            securityState = securityInfo.securityState,
            itemColors = itemColors,
        )

        if (isWebSite) {
            val protectionsEnabled = !securityInfo.isTrackingProtectionException
            val cookieBannerEnabled = securityInfo.cookieBannerStatus != CookieBannerPageStatus.SITE_EXEMPTED

            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                SiteSettingsSwitchRow(
                    title = stringResource(R.string.feature_browser_impl_security_etp_title),
                    subtitle = stringResource(
                        if (protectionsEnabled) {
                            R.string.feature_browser_impl_security_etp_on
                        } else {
                            R.string.feature_browser_impl_security_etp_off
                        },
                    ),
                    iconRes = OopsIcons.VerifiedUser,
                    checked = protectionsEnabled,
                    index = 0,
                    count = 4,
                    colors = itemColors,
                    onCheckedChange = { enabled -> onToggleTrackingProtection(!enabled) },
                )

                SiteSettingsSwitchRow(
                    title = stringResource(R.string.feature_browser_impl_security_cookie_banner_title),
                    subtitle = stringResource(cookieBannerStatusRes(securityInfo.cookieBannerStatus)),
                    iconRes = OopsIcons.Cookie,
                    checked = cookieBannerEnabled,
                    index = 1,
                    count = 4,
                    colors = itemColors,
                    onCheckedChange = { enabled -> onToggleCookieBannerException(!enabled) },
                )

                val blockAdsSubtitle = when {
                    uiState.isBlockAdsEnabled ->
                        stringResource(R.string.feature_browser_impl_site_settings_block_ads_on)

                    !uiState.isGlobalAdBlockEnabled ->
                        stringResource(R.string.feature_browser_impl_site_settings_block_ads_paused_global)

                    else ->
                        stringResource(R.string.feature_browser_impl_site_settings_block_ads_off)
                }
                SiteSettingsSwitchRow(
                    title = stringResource(R.string.feature_browser_impl_site_settings_block_ads_title),
                    subtitle = blockAdsSubtitle,
                    iconRes = OopsIcons.Block,
                    checked = uiState.isBlockAdsEnabled,
                    index = 2,
                    count = 4,
                    colors = itemColors,
                    onCheckedChange = onToggleBlockAds,
                )

                SiteSettingsSwitchRow(
                    title = stringResource(R.string.feature_browser_impl_site_settings_force_dark_title),
                    subtitle = stringResource(
                        if (uiState.isForceDarkThemeEnabled) {
                            R.string.feature_browser_impl_site_settings_force_dark_on
                        } else {
                            R.string.feature_browser_impl_site_settings_force_dark_off
                        },
                    ),
                    iconRes = OopsIcons.DarkMode,
                    checked = uiState.isForceDarkThemeEnabled,
                    index = 3,
                    count = 4,
                    colors = itemColors,
                    onCheckedChange = onToggleForceDarkTheme,
                )
            }

            if (securityInfo.baseDomain.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SegmentedListItem(
                        onClick = { showClearConfirmDialog = true },
                        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            leadingContentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        leadingContent = {
                            Icon(
                                painter = painterResource(OopsIcons.Delete),
                                contentDescription = null,
                            )
                        },
                    ) {
                        Text(text = stringResource(R.string.feature_browser_impl_security_clear_site_data))
                    }
                    SegmentedListItem(
                        onClick = onOpenSettings,
                        shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                        colors = itemColors,
                        leadingContent = {
                            Icon(
                                painter = painterResource(OopsIcons.SettingsFilled),
                                contentDescription = null,
                            )
                        },
                    ) {
                        Text(text = stringResource(R.string.feature_browser_impl_security_open_settings))
                    }
                }
            }
        }
    }

    if (showClearConfirmDialog) {
        val domainLabel = securityInfo.baseDomain.ifBlank { securityInfo.host }
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            icon = {
                Surface(
                    modifier = Modifier.size(52.dp),
                    shape = MaterialShapes.Bun.toShape(),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(OopsIcons.Delete),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            },
            title = {
                Text(text = stringResource(R.string.feature_browser_impl_security_clear_dialog_title))
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.feature_browser_impl_security_clear_dialog_body,
                        domainLabel,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearSiteData()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(text = stringResource(R.string.feature_browser_impl_security_clear_confirm))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showClearConfirmDialog = false }) {
                    Text(text = stringResource(R.string.feature_browser_impl_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WebsiteIdentityCard(
    pageTitle: String,
    pageUrl: String,
    hostFallback: String,
    securityState: ConnectionSecurityState,
    itemColors: ListItemColors,
) {
    val resolvedTitle = pageTitle.trim()
        .ifEmpty { hostFallback.trim() }
        .ifEmpty { stringResource(R.string.feature_browser_impl_untitled_page) }
    val resolvedUrl = pageUrl.trim()
        .ifEmpty { stringResource(R.string.feature_browser_impl_page_options_empty_url) }
    val leadingIconRes = when (securityState) {
        ConnectionSecurityState.SECURE_VERIFIED,
        ConnectionSecurityState.SECURE_IDENTIFIED,
        -> OopsIcons.Lock

        ConnectionSecurityState.INSECURE,
        ConnectionSecurityState.WARNING_MIXED_OR_EXCEPTION,
        -> OopsIcons.LockOpenRight

        ConnectionSecurityState.INTERNAL -> OopsIcons.Info
    }

    SegmentedListItem(
        onClick = {},
        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
        colors = itemColors,
        leadingContent = {
            Icon(
                painter = painterResource(leadingIconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        },
        supportingContent = {
            Text(
                text = resolvedUrl,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        Text(
            text = resolvedTitle,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SiteSettingsSwitchRow(
    title: String,
    subtitle: String,
    iconRes: Int,
    checked: Boolean,
    index: Int,
    count: Int,
    colors: ListItemColors,
    onCheckedChange: (Boolean) -> Unit,
) {
    SegmentedListItem(
        onClick = { onCheckedChange(!checked) },
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = colors,
        leadingContent = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
            )
        },
        supportingContent = {
            Text(text = subtitle)
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        },
    ) {
        Text(text = title)
    }
}

@StringRes
private fun cookieBannerStatusRes(status: CookieBannerPageStatus): Int = when (status) {
    CookieBannerPageStatus.NONE -> R.string.feature_browser_impl_security_cookie_banner_active
    CookieBannerPageStatus.DETECTED -> R.string.feature_browser_impl_security_cookie_banner_detected
    CookieBannerPageStatus.HANDLED -> R.string.feature_browser_impl_security_cookie_banner_handled
    CookieBannerPageStatus.SITE_EXEMPTED -> R.string.feature_browser_impl_security_cookie_banner_exempted
}
