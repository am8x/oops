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
package com.common.oops.core.ui.search

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

private val FaviconCornerShape = RoundedCornerShape(6.dp)

@Composable
fun FaviconLeadingIcon(
    faviconUrl: String?,
    @DrawableRes fallbackIcon: Int,
    fallbackTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    iconSize: Dp = 24.dp,
) {
    if (faviconUrl.isNullOrBlank()) {
        LeadingDrawableIcon(icon = fallbackIcon, tint = fallbackTint, iconSize = iconSize)
        return
    }
    val context = LocalContext.current
    val cachedBitmap = remember(context, faviconUrl) {
        FaviconImageRequests.getCachedBitmap(context, faviconUrl)
    }
    if (cachedBitmap != null) {
        Image(
            bitmap = cachedBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(iconSize)
                .clip(FaviconCornerShape),
        )
        return
    }
    val request = remember(context, faviconUrl) {
        FaviconImageRequests.buildRequest(context, faviconUrl)
    }
    val rawFallbackPainter = painterResource(fallbackIcon)
    val tintedFallbackPainter = remember(rawFallbackPainter, fallbackTint) {
        TintedPainter(delegate = rawFallbackPainter, tint = fallbackTint)
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        placeholder = tintedFallbackPainter,
        error = tintedFallbackPainter,
        fallback = tintedFallbackPainter,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .size(iconSize)
            .clip(FaviconCornerShape),
    )
}

private class TintedPainter(
    private val delegate: Painter,
    private val tint: Color,
) : Painter() {
    override val intrinsicSize get() = delegate.intrinsicSize

    override fun DrawScope.onDraw() {
        with(delegate) {
            draw(size = size, colorFilter = ColorFilter.tint(tint))
        }
    }
}

@Composable
fun LeadingDrawableIcon(
    @DrawableRes icon: Int,
    tint: Color,
    iconSize: Dp = 24.dp,
) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(iconSize),
    )
}

@ThemePreviews
@Composable
private fun FaviconLeadingIconPreview() {
    OopsTheme {
        FaviconLeadingIcon(
            faviconUrl = null,
            fallbackIcon = OopsIcons.History,
        )
    }
}
