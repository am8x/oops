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
package com.common.oops.feature.browser.impl.components.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.TabSummary

private fun previewTab(id: String, private: Boolean = false, withPreview: Boolean = true) = TabSummary(
    id = id,
    url = "https://$id.example",
    title = id,
    createdAtEpochMs = 1_700_000_000_000L,
    lastAccessedAtEpochMs = 1_700_000_001_000L,
    isPrivate = private,
    thumbnailPath = if (withPreview) "/tmp/$id.jpg" else null,
)

@Composable
private fun PreviewButtonFrame(content: @Composable () -> Unit) {
    Box(modifier = Modifier.size(72.dp)) {
        content()
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042ZeroTabsPreview() {
    OopsTheme(darkTheme = false) {
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = emptyList(),
                totalCount = 0,
                isPrivate = false,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042OneTabLoadingPreview() {
    OopsTheme(darkTheme = false) {
        val tab = previewTab("loading", withPreview = false)
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = listOf(tab),
                stackedPreviewSlots = buildStackedPreviewSlots(
                    tabs = listOf(tab),
                    selectedTabId = tab.id,
                    previewContinuity = { null },
                    isPrivateMode = false,
                ),
                totalCount = 1,
                isPrivate = false,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042OneTabLoadedPreview() {
    OopsTheme(darkTheme = false) {
        val tab = previewTab("loaded")
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = listOf(tab),
                stackedPreviewSlots = buildStackedPreviewSlots(
                    tabs = listOf(tab),
                    selectedTabId = tab.id,
                    previewContinuity = { null },
                    isPrivateMode = false,
                ),
                totalCount = 1,
                isPrivate = false,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042TwoTabsPreview() {
    OopsTheme(darkTheme = false) {
        val tabs = listOf(previewTab("first"), previewTab("second"))
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = tabs,
                stackedPreviewSlots = buildStackedPreviewSlots(
                    tabs = tabs,
                    selectedTabId = "second",
                    previewContinuity = { null },
                    isPrivateMode = false,
                ),
                totalCount = 2,
                isPrivate = false,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042PrivateModePreview() {
    OopsTheme(darkTheme = false) {
        val tab = previewTab("private-loaded", private = true)
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = listOf(tab),
                stackedPreviewSlots = buildStackedPreviewSlots(
                    tabs = listOf(tab),
                    selectedTabId = tab.id,
                    previewContinuity = { null },
                    isPrivateMode = true,
                ),
                totalCount = 1,
                isPrivate = true,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042DarkThemePreview() {
    OopsTheme(darkTheme = true) {
        val tabs = listOf(previewTab("dark-first"), previewTab("dark-second"))
        PreviewButtonFrame {
            StackedTabPreviewsButton(
                tabPreviews = tabs,
                stackedPreviewSlots = buildStackedPreviewSlots(
                    tabs = tabs,
                    selectedTabId = "dark-second",
                    previewContinuity = { null },
                    isPrivateMode = false,
                ),
                totalCount = 2,
                isPrivate = false,
                onClick = {},
            )
        }
    }
}

@ThemePreviews
@Composable
private fun StackedTabPreviewsButton042EnlargedFontPreview() {
    OopsTheme(darkTheme = false) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.8f)) {
            val tab = previewTab("font-scale", withPreview = false)
            PreviewButtonFrame {
                StackedTabPreviewsButton(
                    tabPreviews = listOf(tab),
                    stackedPreviewSlots = buildStackedPreviewSlots(
                        tabs = listOf(tab),
                        selectedTabId = tab.id,
                        previewContinuity = { null },
                        isPrivateMode = false,
                    ),
                    totalCount = 1,
                    isPrivate = false,
                    onClick = {},
                )
            }
        }
    }
}
