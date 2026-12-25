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

import androidx.compose.runtime.Composable
import com.common.oops.core.model.browser.DownloadRecord

@Composable
internal fun DownloadsDialogHost(
    downloads: List<DownloadRecord>,
    sheetRecord: DownloadRecord?,
    deleteDialogIds: Set<String>?,
    renameTarget: DownloadRecord?,
    deleteFilesOnRemove: Boolean,
    onDismissSheet: () -> Unit,
    onDismissDeleteDialog: () -> Unit,
    onDismissRenameDialog: () -> Unit,
    onRequestDelete: (Set<String>) -> Unit,
    onRequestRename: (DownloadRecord) -> Unit,
    onOpenFile: (DownloadRecord) -> Unit,
    onShareFiles: (List<DownloadRecord>) -> Unit,
    onCopyLinks: (List<String>) -> Unit,
    onOpenSourcePage: (String) -> Unit,
    onOpenDownloadsFolder: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onConfirmDelete: (Set<String>, Boolean) -> Unit,
    onConfirmRename: (String, String) -> Unit,
) {
    sheetRecord?.let { target ->
        val activeRecord = downloads.find { it.id == target.id } ?: target
        DownloadDetailsBottomSheet(
            record = activeRecord,
            onDismiss = onDismissSheet,
            onOpen = {
                onDismissSheet()
                onOpenFile(activeRecord)
            },
            onShare = {
                onDismissSheet()
                onShareFiles(listOf(activeRecord))
            },
            onDelete = {
                onDismissSheet()
                onRequestDelete(setOf(activeRecord.id))
            },
            onCopyLink = {
                onDismissSheet()
                onCopyLinks(listOf(activeRecord.url))
            },
            onRename = {
                onDismissSheet()
                onRequestRename(activeRecord)
            },
            onOpenSourcePage = {
                onDismissSheet()
                onOpenSourcePage(activeRecord.url)
            },
            onShowFileLocation = {
                onDismissSheet()
                onOpenDownloadsFolder()
            },
            onPause = { onPause(activeRecord.id) },
            onResume = { onResume(activeRecord.id) },
            onCancel = { onCancel(activeRecord.id) },
            onRetry = { onRetry(activeRecord.id) },
        )
    }

    deleteDialogIds?.let { ids ->
        val singleName = if (ids.size == 1) {
            downloads.find { it.id == ids.first() }?.fileName
        } else {
            null
        }
        DeleteDownloadsDialog(
            targetCount = ids.size,
            singleFileName = singleName,
            onConfirmDelete = {
                onDismissDeleteDialog()
                onConfirmDelete(ids, deleteFilesOnRemove)
            },
            onDismiss = onDismissDeleteDialog,
        )
    }

    renameTarget?.let { target ->
        RenameDownloadDialog(
            initialFileName = target.fileName,
            onConfirmRename = { newName ->
                onDismissRenameDialog()
                onConfirmRename(target.id, newName)
            },
            onDismiss = onDismissRenameDialog,
        )
    }
}
