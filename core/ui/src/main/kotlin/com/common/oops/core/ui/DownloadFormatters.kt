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
package com.common.oops.core.ui

import android.content.Context
import android.text.format.Formatter
import com.common.oops.core.model.browser.DownloadStatus
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun formatDownloadSize(
    context: Context,
    status: DownloadStatus,
    bytesDownloaded: Long,
    totalBytes: Long?,
): String? {
    if (status == DownloadStatus.COMPLETED) {
        val total = totalBytes?.takeIf { it > 0L } ?: bytesDownloaded.takeIf { it > 0L }
        return total?.let { formatDownloadFileSize(context, it) }
    }
    val downloadedStr = formatDownloadFileSize(context, bytesDownloaded)
    return if (totalBytes != null && totalBytes > 0L) {
        "$downloadedStr / ${formatDownloadFileSize(context, totalBytes)}"
    } else if (bytesDownloaded > 0L) {
        downloadedStr
    } else {
        null
    }
}

fun formatDownloadFileSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes).replace("kB", "KB")

private class DownloadFormatterThreadCache {
    val date = Date()
    var lastLocale: Locale? = null
    var timeFormat: SimpleDateFormat? = null
    var sameYearFormat: SimpleDateFormat? = null
    var fullYearFormat: SimpleDateFormat? = null
    var calendar: Calendar? = null

    fun ensureLocale(locale: Locale) {
        if (lastLocale != locale) {
            lastLocale = locale
            timeFormat = SimpleDateFormat("h:mm a", locale)
            sameYearFormat = SimpleDateFormat("MMM d", locale)
            fullYearFormat = SimpleDateFormat("MMM d, yyyy", locale)
            calendar = Calendar.getInstance(locale)
        }
    }
}

private val threadLocalFormatterCache = object : ThreadLocal<DownloadFormatterThreadCache>() {
    override fun initialValue(): DownloadFormatterThreadCache = DownloadFormatterThreadCache()
}

fun formatDownloadTime(
    timestampMs: Long,
    locale: Locale = Locale.getDefault(),
): String? {
    if (timestampMs <= 0L) return null
    val cache = threadLocalFormatterCache.get()!!
    cache.ensureLocale(locale)
    cache.date.time = timestampMs
    return cache.timeFormat!!.format(cache.date)
}

fun formatDownloadDateLabel(
    timestampMs: Long,
    calendarProvider: () -> Calendar = { Calendar.getInstance() },
    locale: Locale = Locale.getDefault(),
): String {
    val currentYear = calendarProvider().get(Calendar.YEAR)
    val cache = threadLocalFormatterCache.get()!!
    cache.ensureLocale(locale)
    val cal = cache.calendar!!
    cal.timeInMillis = timestampMs
    cache.date.time = timestampMs
    val formatter = if (cal.get(Calendar.YEAR) == currentYear) {
        cache.sameYearFormat!!
    } else {
        cache.fullYearFormat!!
    }
    return formatter.format(cache.date)
}
