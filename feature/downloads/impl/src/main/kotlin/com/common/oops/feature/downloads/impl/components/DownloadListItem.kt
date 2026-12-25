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
package com.common.oops.feature.downloads.impl.components

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import com.common.oops.core.common.url.OopsUrlUtils
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.domain.downloads.GetOrganizedDownloadsUseCase
import com.common.oops.core.model.browser.DownloadFailureReason
import com.common.oops.core.model.browser.DownloadProgress
import com.common.oops.core.model.browser.DownloadRecord
import com.common.oops.core.model.browser.DownloadStatus
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.collectSliceWithLifecycle
import com.common.oops.core.ui.formatDownloadSize
import com.common.oops.core.ui.formatDownloadTime
import com.common.oops.feature.downloads.impl.DownloadFilterCategory
import com.common.oops.feature.downloads.impl.R
import com.common.oops.feature.downloads.impl.filterCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val EmptyDownloadItemProgressFlow: StateFlow<Map<String, DownloadProgress>> =
    MutableStateFlow(emptyMap())

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun DownloadListItem(
    record: DownloadRecord,
    index: Int,
    count: Int,
    context: Context,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    longClickLabel: String? = null,
    progressFlow: StateFlow<Map<String, DownloadProgress>> = EmptyDownloadItemProgressFlow,
    progressProvider: (() -> DownloadProgress?)? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenuClick: () -> Unit,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
    segmentedShapes: ListItemShapes = ListItemDefaults.segmentedShapes(index = index, count = count),
    closePainter: Painter? = null,
    moreVertPainter: Painter? = null,
) {
    val isLiveTransfer = record.status == DownloadStatus.DOWNLOADING ||
        record.status == DownloadStatus.QUEUED
    val resolvedProgressProvider: () -> DownloadProgress? = when {
        progressProvider != null -> progressProvider

        isLiveTransfer -> {
            val slicedProgressState = progressFlow.collectSliceWithLifecycle(key = record.id) { it[record.id] }
            remember(slicedProgressState) { { slicedProgressState.value } }
        }

        else -> {
            { null }
        }
    }
    val host = remember(record.url) { OopsUrlUtils.extractDisplayHost(record.url) }
    val timeLabel = remember(record.status, record.updatedAtEpochMs, record.createdAtEpochMs) {
        formatDownloadTime(GetOrganizedDownloadsUseCase.effectiveDownloadTimestampMs(record))
    }
    val statusText = if (record.status != DownloadStatus.COMPLETED) {
        stringResource(record.status.labelRes())
    } else {
        null
    }

    val itemShape = if (isSelected) segmentedShapes.selectedShape else segmentedShapes.shape
    val colorScheme = MaterialTheme.colorScheme
    val unselectedContainerColor = colorScheme.surfaceContainerHigh
    val selectedContainerColor = colorScheme.secondaryContainer
    val contentColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val supportingColor = if (isSelected) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val resolvedLongClickLabel = longClickLabel ?: stringResource(R.string.feature_downloads_impl_select_item_hint)
    val rowModifier = if (!isSelectionMode) {
        modifier
            .fillMaxWidth()
            .clip(itemShape)
            .background(color = unselectedContainerColor, shape = itemShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = resolvedLongClickLabel,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    } else {
        val animatedContainerColor = animateColorAsState(
            targetValue = if (isSelected) selectedContainerColor else unselectedContainerColor,
            animationSpec = OopsMotion.standard.fastEffectsSpec(),
            label = "DownloadItemContainerColor",
        )
        modifier
            .fillMaxWidth()
            .clip(itemShape)
            .drawBehind {
                drawRect(animatedContainerColor.value)
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = resolvedLongClickLabel,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    }

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Column(
            modifier = rowModifier,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!isSelected &&
                    (
                        record.status == DownloadStatus.DOWNLOADING ||
                            record.status == DownloadStatus.PAUSED ||
                            record.status == DownloadStatus.QUEUED
                        )
                ) {
                    val isActiveTransfer =
                        record.status == DownloadStatus.DOWNLOADING ||
                            record.status == DownloadStatus.QUEUED
                    FilledTonalIconToggleButton(
                        checked = isActiveTransfer,
                        onCheckedChange = { shouldResume ->
                            if (shouldResume) {
                                onResume()
                            } else {
                                onPause()
                            }
                        },
                        enabled = !isSelectionMode,
                        shapes = IconButtonDefaults.toggleableShapes(),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isActiveTransfer) OopsIcons.PauseFilled else OopsIcons.PlayArrowFilled,
                            ),
                            contentDescription = stringResource(
                                if (isActiveTransfer) {
                                    R.string.feature_downloads_impl_pause
                                } else {
                                    R.string.feature_downloads_impl_resume
                                },
                            ),
                        )
                    }
                } else {
                    DownloadFileIconBadge(
                        record = record,
                        isSelected = isSelected,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = record.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DownloadItemSubtitle(
                        context = context,
                        record = record,
                        statusText = statusText,
                        host = host,
                        timeLabel = timeLabel,
                        supportingColor = supportingColor,
                        progressProvider = resolvedProgressProvider,
                    )
                }
                if (!isSelectionMode) {
                    DownloadItemTrailingActions(
                        status = record.status,
                        closePainter = closePainter,
                        moreVertPainter = moreVertPainter,
                        onCancel = onCancel,
                        onMenuClick = onMenuClick,
                    )
                }
            }

            if (record.status == DownloadStatus.DOWNLOADING ||
                record.status == DownloadStatus.PAUSED ||
                record.status == DownloadStatus.QUEUED
            ) {
                DownloadItemProgressBar(
                    status = record.status,
                    fallbackBytesDownloaded = record.bytesDownloaded,
                    fallbackTotalBytes = record.totalBytes,
                    progressProvider = resolvedProgressProvider,
                )
            }
        }
    }
}

@Composable
private fun DownloadItemSubtitle(
    context: Context,
    record: DownloadRecord,
    statusText: String?,
    host: String,
    timeLabel: String?,
    supportingColor: Color,
    progressProvider: () -> DownloadProgress?,
) {
    val progress = progressProvider()
    val bytesDownloaded = progress?.bytesDownloaded ?: record.bytesDownloaded
    val totalBytes = progress?.totalBytes ?: record.totalBytes
    val sizeText = remember(context, record.status, bytesDownloaded, totalBytes) {
        formatDownloadSize(
            context = context,
            status = record.status,
            bytesDownloaded = bytesDownloaded,
            totalBytes = totalBytes,
        )
    }
    val subtitle = remember(statusText, sizeText, host, timeLabel) {
        listOfNotNull(
            statusText,
            sizeText,
            host.takeIf { it.isNotBlank() },
            timeLabel,
        ).joinToString(" · ")
    }
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = supportingColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadItemProgressBar(
    status: DownloadStatus,
    fallbackBytesDownloaded: Long,
    fallbackTotalBytes: Long?,
    progressProvider: () -> DownloadProgress?,
) {
    val isActiveTransfer = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED
    val progress = progressProvider()
    val targetProgress = if (progress != null) {
        val total = progress.totalBytes
        if (total != null && total > 0L) progress.fraction else Float.NaN
    } else if (fallbackTotalBytes != null && fallbackTotalBytes > 0L) {
        (fallbackBytesDownloaded.toFloat() / fallbackTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        Float.NaN
    }
    val animatedProgress by animateFloatAsState(
        targetValue = if (targetProgress.isNaN()) 0f else targetProgress,
        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "download_progress",
    )
    LinearWavyProgressIndicator(
        progress = {
            when {
                !isActiveTransfer && targetProgress.isNaN() -> 0f
                targetProgress.isNaN() -> Float.NaN
                else -> animatedProgress
            }
        },
        modifier = Modifier.fillMaxWidth(),
        amplitude = if (isActiveTransfer) {
            WavyProgressIndicatorDefaults.indicatorAmplitude
        } else {
            { 0f }
        },
        waveSpeed = if (isActiveTransfer) {
            WavyProgressIndicatorDefaults.LinearDeterminateWavelength
        } else {
            0.dp
        },
        gapSize = 0.dp,
        stopSize = 0.dp,
    )
}

@Composable
private fun DownloadItemTrailingActions(
    status: DownloadStatus,
    closePainter: Painter?,
    moreVertPainter: Painter?,
    onCancel: () -> Unit,
    onMenuClick: () -> Unit,
) {
    when (status) {
        DownloadStatus.DOWNLOADING,
        DownloadStatus.PAUSED,
        DownloadStatus.QUEUED,
        -> {
            IconButton(onClick = onCancel) {
                Icon(
                    painter = closePainter ?: painterResource(OopsIcons.Close),
                    contentDescription = stringResource(R.string.feature_downloads_impl_cancel),
                )
            }
        }

        DownloadStatus.COMPLETED,
        DownloadStatus.FAILED,
        DownloadStatus.CANCELLED,
        -> {
            IconButton(onClick = onMenuClick) {
                Icon(
                    painter = moreVertPainter ?: painterResource(OopsIcons.MoreVert),
                    contentDescription = stringResource(R.string.feature_downloads_impl_more_options),
                )
            }
        }
    }
}

private fun DownloadStatus.labelRes(): Int = when (this) {
    DownloadStatus.QUEUED -> R.string.feature_downloads_impl_status_queued
    DownloadStatus.DOWNLOADING -> R.string.feature_downloads_impl_status_downloading
    DownloadStatus.PAUSED -> R.string.feature_downloads_impl_status_paused
    DownloadStatus.COMPLETED -> R.string.feature_downloads_impl_status_completed
    DownloadStatus.FAILED -> R.string.feature_downloads_impl_status_failed
    DownloadStatus.CANCELLED -> R.string.feature_downloads_impl_status_cancelled
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@ThemePreviews
@Composable
private fun DownloadListItemActiveStatesPreview() {
    OopsTheme {
        val previewContext = LocalContext.current
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            DownloadListItem(
                record = DownloadRecord(
                    id = "1",
                    fileName = "ambient-focus-mix.mp3",
                    url = "https://soundcloud.com/ambient-focus-mix.mp3",
                    mimeType = "audio/mpeg",
                    bytesDownloaded = 450_000L,
                    totalBytes = 1_000_000L,
                    status = DownloadStatus.DOWNLOADING,
                    createdAtEpochMs = 1_700_000_000_000L,
                ),
                index = 0,
                count = 3,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
            DownloadListItem(
                record = DownloadRecord(
                    id = "2",
                    fileName = "product-demo-1080p.mp4",
                    url = "https://cdn.example.org/product-demo-1080p.mp4",
                    mimeType = "video/mp4",
                    bytesDownloaded = 0L,
                    totalBytes = null,
                    status = DownloadStatus.QUEUED,
                    createdAtEpochMs = 1_700_000_000_000L,
                ),
                index = 1,
                count = 3,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
            DownloadListItem(
                record = DownloadRecord(
                    id = "3",
                    fileName = "design-tokens-2026.zip",
                    url = "https://cdn.example.org/design-tokens-2026.zip",
                    mimeType = "application/zip",
                    bytesDownloaded = 48_200_000L,
                    totalBytes = 120_000_000L,
                    status = DownloadStatus.PAUSED,
                    createdAtEpochMs = 1_700_000_000_000L,
                ),
                index = 2,
                count = 3,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@ThemePreviews
@Composable
private fun DownloadListItemCompletedAndTerminalStatesPreview() {
    OopsTheme {
        val previewContext = LocalContext.current
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            DownloadListItem(
                record = DownloadRecord(
                    id = "4",
                    fileName = "Q4-Product-Roadmap.pdf",
                    url = "https://arc.net/Q4-Product-Roadmap.pdf",
                    mimeType = "application/pdf",
                    destinationUri = "content://downloads/4",
                    bytesDownloaded = 2_400_000L,
                    totalBytes = 2_400_000L,
                    status = DownloadStatus.COMPLETED,
                    createdAtEpochMs = 1_700_000_000_000L,
                    updatedAtEpochMs = 1_700_000_000_000L,
                ),
                index = 0,
                count = 4,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
            DownloadListItem(
                record = DownloadRecord(
                    id = "5",
                    fileName = "IMG_8492_sunset.png",
                    url = "https://unsplash.com/IMG_8492_sunset.png",
                    mimeType = "image/png",
                    destinationUri = "content://downloads/5",
                    bytesDownloaded = 8_100_000L,
                    totalBytes = 8_100_000L,
                    status = DownloadStatus.COMPLETED,
                    createdAtEpochMs = 1_700_000_000_000L,
                    updatedAtEpochMs = 1_700_000_000_000L,
                ),
                index = 1,
                count = 4,
                context = previewContext,
                isSelected = true,
                isSelectionMode = true,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
            DownloadListItem(
                record = DownloadRecord(
                    id = "6",
                    fileName = "oops-browser-release.apk",
                    url = "https://github.com/oops-browser-release.apk",
                    mimeType = "application/vnd.android.package-archive",
                    bytesDownloaded = 12_000_000L,
                    totalBytes = 42_000_000L,
                    status = DownloadStatus.FAILED,
                    failureReason = DownloadFailureReason.NETWORK_ERROR,
                    createdAtEpochMs = 1_700_000_000_000L,
                ),
                index = 2,
                count = 4,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
            DownloadListItem(
                record = DownloadRecord(
                    id = "7",
                    fileName = "wallpaper-4k.webp",
                    url = "https://unsplash.com/wallpaper-4k.webp",
                    mimeType = "image/webp",
                    bytesDownloaded = 1_200_000L,
                    totalBytes = 5_400_000L,
                    status = DownloadStatus.CANCELLED,
                    createdAtEpochMs = 1_700_000_000_000L,
                ),
                index = 3,
                count = 4,
                context = previewContext,
                isSelected = false,
                isSelectionMode = false,
                onClick = {},
                onLongClick = {},
                onMenuClick = {},
            )
        }
    }
}
