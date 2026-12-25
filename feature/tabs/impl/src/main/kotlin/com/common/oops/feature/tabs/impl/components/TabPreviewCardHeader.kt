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
package com.common.oops.feature.tabs.impl.components

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.component.rememberIsDarkThemeSurface
import com.common.oops.core.designsystem.theme.CandyLandSkyColors
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.BrowserErrorType
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.search.SiteFaviconBadge
import com.common.oops.feature.tabs.impl.R

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TabPreviewCardHeader(
    tab: TabSummary,
    host: String,
    navVisibilityScope: AnimatedVisibilityScope?,
    alphaProvider: () -> Float,
    modifier: Modifier = Modifier,
    useDarkBackdrop: Boolean = rememberIsDarkThemeSurface(),
    context: Context = LocalContext.current,
    density: Density = LocalDensity.current,
    motionScheme: MotionScheme = OopsMotion.expressive,
) {
    val headerSlideModifier = if (navVisibilityScope != null) {
        val enterSpec = remember(motionScheme) {
            slideInVertically(
                animationSpec = motionScheme.fastSpatialSpec(),
            ) { -it / 2 } + fadeIn(
                animationSpec = motionScheme.fastEffectsSpec(),
            )
        }
        val exitSpec = remember(motionScheme) {
            fadeOut(
                animationSpec = motionScheme.fastEffectsSpec(),
            )
        }
        with(navVisibilityScope) {
            Modifier.animateEnterExit(
                enter = enterSpec,
                exit = exitSpec,
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(headerSlideModifier)
            .graphicsLayer { alpha = alphaProvider() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val headerForeground = if (useDarkBackdrop) {
                Color.White.copy(alpha = 0.92f)
            } else {
                CandyLandSkyColors.InkOceanNavy.copy(alpha = 0.92f)
            }
            val errorPlaceholderColor = if (useDarkBackdrop) {
                Color.White.copy(alpha = 0.62f)
            } else {
                CandyLandSkyColors.InkOceanNavy.copy(alpha = 0.36f)
            }
            val errorType = tab.errorType
            if (errorType != null) {
                TabErrorPlaceholder(
                    size = 22.dp,
                    color = errorPlaceholderColor,
                )
            } else {
                val resolvedFaviconUrl = remember(tab.faviconUrl, tab.url) {
                    tab.faviconUrl?.takeIf { it.isNotBlank() }
                        ?: OopsUrlUtils.deriveDefaultFaviconUrl(tab.url)
                }
                TabFaviconBadge(
                    faviconUrl = resolvedFaviconUrl,
                    host = host,
                    isPrivate = tab.isPrivate,
                    size = 22.dp,
                    context = context,
                    density = density,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (errorType != null) {
                    stringResource(tabErrorTitleRes(errorType))
                } else {
                    tab.displayTitleOrNull()
                        ?: stringResource(R.string.feature_tabs_impl_untitled_tab)
                },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = headerForeground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
internal fun TabErrorPlaceholder(
    size: Dp,
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = 0.62f),
) {
    Box(
        modifier = modifier
            .size(size)
            .background(
                color = color,
                shape = CircleShape,
            ),
    )
}

@StringRes
internal fun tabErrorTitleRes(type: BrowserErrorType): Int = when (type) {
    BrowserErrorType.OFFLINE -> R.string.feature_tabs_impl_error_offline_title
    BrowserErrorType.UNKNOWN_HOST -> R.string.feature_tabs_impl_error_unknown_host_title
    BrowserErrorType.TIMEOUT -> R.string.feature_tabs_impl_error_timeout_title
    BrowserErrorType.CONNECTION_REFUSED -> R.string.feature_tabs_impl_error_connection_refused_title
    BrowserErrorType.SECURITY -> R.string.feature_tabs_impl_error_security_title
    BrowserErrorType.HTTPS_ONLY -> R.string.feature_tabs_impl_error_https_only_title
    BrowserErrorType.MALFORMED_URI -> R.string.feature_tabs_impl_error_malformed_uri_title
    BrowserErrorType.UNSUPPORTED_PROTOCOL -> R.string.feature_tabs_impl_error_unsupported_protocol_title
    BrowserErrorType.UNKNOWN -> R.string.feature_tabs_impl_error_title
}

@Composable
internal fun TabFaviconBadge(
    faviconUrl: String?,
    host: String,
    isPrivate: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current,
    density: Density = LocalDensity.current,
) {
    SiteFaviconBadge(
        faviconUrl = faviconUrl,
        host = host,
        isPrivate = isPrivate,
        size = size,
        modifier = modifier,
        context = context,
        density = density,
    )
}

@ThemePreviews
@Composable
private fun TabPreviewCardHeaderPreview() {
    OopsTheme {
        Box(modifier = Modifier.background(Color.Black).padding(12.dp)) {
            TabPreviewCardHeader(
                tab = TabSummary(
                    id = "1",
                    url = "https://kotlinlang.org",
                    title = "Kotlin Programming Language",
                    createdAtEpochMs = 1L,
                    lastAccessedAtEpochMs = 1L,
                ),
                host = "kotlinlang.org",
                navVisibilityScope = null,
                alphaProvider = { 1f },
            )
        }
    }
}
