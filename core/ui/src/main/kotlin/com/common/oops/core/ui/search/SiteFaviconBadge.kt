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

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews

/**
 * Displays a site favicon directly (no surrounding container), clipping opaque square favicons
 * to a circle and falling back to the site's initial letter while loading or when no favicon is
 * available.
 *
 * Checks Coil's memory cache synchronously via [FaviconImageRequests.getCachedBitmap] (matching
 * Firefox's `BrowserIcons.loadIconMemoryOnly`) so tab previews and archive rows display cached
 * favicons instantaneously on frame 0.
 */
@Composable
fun SiteFaviconBadge(
    faviconUrl: String?,
    host: String,
    isPrivate: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current,
    density: Density = LocalDensity.current,
) {
    val cs = MaterialTheme.colorScheme
    val letter = remember(host, isPrivate) {
        host.firstOrNull()?.let { it.uppercaseChar().toString() } ?: if (isPrivate) "P" else "•"
    }
    val letterColor = if (isPrivate) cs.tertiary else cs.primary

    if (!faviconUrl.isNullOrBlank()) {
        val cachedBitmap = remember(context, faviconUrl) {
            FaviconImageRequests.getCachedBitmap(context, faviconUrl)
        }
        if (cachedBitmap != null) {
            Image(
                bitmap = cachedBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = modifier.size(size),
            )
            return
        }
        val textSizePx = with(density) { (size.value * 0.42f).sp.toPx() }
        val letterArgb = letterColor.toArgb()
        val request = remember(context, faviconUrl) {
            FaviconImageRequests.buildRequest(context, faviconUrl)
        }
        val placeholderPainter = remember(letter, textSizePx, letterArgb) {
            FaviconInitialPainter(
                letter = letter,
                textSizePx = textSizePx,
                colorArgb = letterArgb,
            )
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            placeholder = placeholderPainter,
            error = placeholderPainter,
            modifier = modifier.size(size),
        )
    } else {
        Box(
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            SiteFaviconInitialText(letter = letter, size = size, color = letterColor)
        }
    }
}

private class FaviconInitialPainter(
    private val letter: String,
    textSizePx: Float,
    colorArgb: Int,
) : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        textSize = textSizePx
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun DrawScope.onDraw() {
        val baselineY = size.height * 0.5f - (paint.descent() + paint.ascent()) * 0.5f
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawText(letter, size.width * 0.5f, baselineY, paint)
        }
    }
}

@Composable
private fun SiteFaviconInitialText(
    letter: String,
    size: Dp,
    color: Color,
) {
    Text(
        text = letter,
        color = color,
        fontWeight = FontWeight.Bold,
        fontSize = (size.value * 0.42f).sp,
    )
}

@ThemePreviews
@Composable
private fun SiteFaviconBadgePreview() {
    OopsTheme {
        SiteFaviconBadge(
            faviconUrl = null,
            host = "kotlinlang.org",
            isPrivate = false,
            size = 22.dp,
        )
    }
}
