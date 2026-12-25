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
package com.common.oops.feature.settings.impl.about

import androidx.annotation.RawRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.common.oops.core.designsystem.theme.OopsBackground
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.feature.settings.impl.R
import com.common.oops.feature.settings.impl.components.SettingsSegmentedContentPadding
import com.common.oops.feature.settings.impl.components.SettingsSubPageScaffold
import com.common.oops.feature.settings.impl.components.settingsLazyListContentPadding
import com.common.oops.feature.settings.impl.components.settingsSegmentedColors

@Composable
internal fun OpenSourceLicensesRoute(
    @RawRes aboutLibrariesResId: Int,
    onNavigateBack: () -> Unit,
    onOpenLibrary: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: OpenSourceLicensesViewModel = hiltViewModel(),
) {
    SideEffect(aboutLibrariesResId, viewModel) {
        viewModel.load(aboutLibrariesResId)
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    OpenSourceLicensesScreen(
        libraries = if (uiState.isLoading) null else uiState.libraries,
        hasLibraryMetadata = aboutLibrariesResId != 0 && uiState.hasLibraryMetadata,
        onNavigateBack = onNavigateBack,
        onOpenLibrary = onOpenLibrary,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OpenSourceLicensesScreen(
    libraries: List<LicenseLibraryItem>?,
    hasLibraryMetadata: Boolean,
    onNavigateBack: () -> Unit,
    onOpenLibrary: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.feature_settings_impl_help_open_source_licenses),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    ) { padding ->
        when {
            !hasLibraryMetadata -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.feature_settings_impl_help_open_source_licenses_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            libraries == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            else -> {
                val itemColors = settingsSegmentedColors()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = settingsLazyListContentPadding(),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    itemsIndexed(
                        items = libraries,
                        key = { _, item -> item.uniqueId },
                        contentType = { _, _ -> "license_item" },
                    ) { index, item ->
                        SegmentedListItem(
                            onClick = { onOpenLibrary(item.uniqueId) },
                            shapes = ListItemDefaults.segmentedShapes(
                                index = index,
                                count = libraries.size,
                            ),
                            colors = itemColors,
                            contentPadding = SettingsSegmentedContentPadding,
                            supportingContent = item.subtitle.takeIf { it.isNotEmpty() }?.let { sub ->
                                { Text(text = sub) }
                            },
                        ) {
                            Text(text = item.name)
                        }
                    }
                }
            }
        }
    }
}

private sealed interface LicenseDetailState {
    data object Loading : LicenseDetailState
    data class Loaded(val detail: OpenSourceLicenseDetail?) : LicenseDetailState
}

@Composable
internal fun OpenSourceLicenseDetailRoute(
    @RawRes aboutLibrariesResId: Int,
    libraryUniqueId: String,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: OpenSourceLicensesViewModel = hiltViewModel(),
) {
    val detailState by produceState<LicenseDetailState>(
        initialValue = LicenseDetailState.Loading,
        key1 = aboutLibrariesResId,
        key2 = libraryUniqueId,
        key3 = viewModel,
    ) {
        value = LicenseDetailState.Loaded(
            viewModel.getDetail(aboutLibrariesResId, libraryUniqueId),
        )
    }

    val loaded = detailState as? LicenseDetailState.Loaded
    OpenSourceLicenseDetailScreen(
        libraryName = loaded?.detail?.name,
        licenseText = loaded?.detail?.licenseText.orEmpty(),
        description = loaded?.detail?.description.orEmpty(),
        website = loaded?.detail?.website.orEmpty(),
        isLoading = detailState is LicenseDetailState.Loading,
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@Composable
internal fun OpenSourceLicenseDetailScreen(
    libraryName: String?,
    licenseText: String,
    isLoading: Boolean,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    description: String = "",
    website: String = "",
) {
    SettingsSubPageScaffold(
        title = libraryName?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.feature_settings_impl_help_open_source_licenses),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    ) { padding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val textToShow = licenseText.ifBlank {
                stringResource(R.string.feature_settings_impl_help_open_source_license_unavailable)
            }
            val uriHandler = LocalUriHandler.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = 16.dp,
                        top = 12.dp,
                        end = 16.dp,
                        bottom = 32.dp + navBarBottom,
                    ),
            ) {
                SelectionContainer {
                    Column {
                        if (description.isNotEmpty()) {
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        if (website.isNotEmpty()) {
                            val linkColor = MaterialTheme.colorScheme.primary
                            Text(
                                text = buildAnnotatedString {
                                    withLink(
                                        LinkAnnotation.Url(
                                            url = website,
                                            styles = TextLinkStyles(
                                                style = SpanStyle(
                                                    color = linkColor,
                                                    textDecoration = TextDecoration.Underline,
                                                ),
                                            ),
                                            linkInteractionListener = { link ->
                                                val url = (link as? LinkAnnotation.Url)?.url ?: website
                                                runCatching { uriHandler.openUri(url) }
                                            },
                                        ),
                                    ) {
                                        append(website)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                        } else if (description.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        Text(
                            text = textToShow,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@ThemePreviews
@Composable
private fun OpenSourceLicensesScreenPreview() {
    OopsTheme {
        OopsBackground {
            OpenSourceLicensesScreen(
                libraries = listOf(
                    LicenseLibraryItem(
                        uniqueId = "androidx.core:core-ktx",
                        name = "AndroidX Core KTX",
                        subtitle = "The Apache Software License, Version 2.0, 1.19.1",
                    ),
                    LicenseLibraryItem(
                        uniqueId = "org.jetbrains.kotlinx:kotlinx-coroutines-core",
                        name = "kotlinx.coroutines",
                        subtitle = "The Apache Software License, Version 2.0, 1.11.0",
                    ),
                    LicenseLibraryItem(
                        uniqueId = "com.mikepenz:aboutlibraries-compose-m3",
                        name = "AboutLibraries Compose M3",
                        subtitle = "The Apache Software License, Version 2.0, 15.3.0",
                    ),
                ),
                hasLibraryMetadata = true,
                onNavigateBack = {},
                onOpenLibrary = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun OpenSourceLicenseDetailScreenPreview() {
    OopsTheme {
        OopsBackground {
            OpenSourceLicenseDetailScreen(
                libraryName = "uBlock Origin (modified)",
                description = "Modified copy of uBlock Origin 1.76.2 bundled as a GeckoView WebExtension under GPL-3.0-only.",
                website = "https://github.com/Gemoed/oops/tree/main/core/browser/src/main/assets/ublock_origin",
                licenseText = """
                    GNU GENERAL PUBLIC LICENSE
                    Version 3, 29 June 2007
                """.trimIndent(),
                isLoading = false,
                onNavigateBack = {},
            )
        }
    }
}
