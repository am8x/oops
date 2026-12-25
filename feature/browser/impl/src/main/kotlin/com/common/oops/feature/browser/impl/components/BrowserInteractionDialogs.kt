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
package com.common.oops.feature.browser.impl.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.BrowserInteractionRequest
import com.common.oops.core.model.browser.SitePermissionType
import com.common.oops.core.ui.formatDownloadFileSize
import com.common.oops.feature.browser.impl.BrowserInteractionPreviewParameterProvider
import com.common.oops.feature.browser.impl.R

/**
 * Renders modal Compose dialogs for active script, site-permission, and download requests.
 */
@Composable
internal fun BrowserInteractionDialogs(
    request: BrowserInteractionRequest?,
    onDismissAlert: (String) -> Unit,
    onConfirmDialog: (String, Boolean) -> Unit,
    onSubmitPrompt: (String, String?) -> Unit,
    onResolveSitePermission: (String, Boolean) -> Unit,
    onConfirmDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onResolveChoicePrompt: (String, List<String>?) -> Unit = { _, _ -> },
    onResolveDateTimePrompt: (String, String?) -> Unit = { _, _ -> },
    onResolveColorPrompt: (String, String?) -> Unit = { _, _ -> },
    onResolveAuthPrompt: (String, String?, String?) -> Unit = { _, _, _ -> },
) {
    when (request) {
        is BrowserInteractionRequest.ScriptAlert -> {
            AlertDialog(
                onDismissRequest = { onDismissAlert(request.requestId) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = { Text(text = request.message) },
                confirmButton = {
                    Button(onClick = { onDismissAlert(request.requestId) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
            )
        }

        is BrowserInteractionRequest.ScriptConfirm -> {
            AlertDialog(
                onDismissRequest = { onConfirmDialog(request.requestId, false) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = { Text(text = request.message) },
                confirmButton = {
                    Button(onClick = { onConfirmDialog(request.requestId, true) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onConfirmDialog(request.requestId, false) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.ScriptPrompt -> {
            var value by remember(request.requestId) { mutableStateOf(request.defaultValue) }
            AlertDialog(
                onDismissRequest = { onSubmitPrompt(request.requestId, null) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = {
                    Column {
                        if (request.message.isNotBlank()) {
                            Text(text = request.message)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        OutlinedTextField(
                            value = value,
                            onValueChange = { value = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { onSubmitPrompt(request.requestId, value) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onSubmitPrompt(request.requestId, null) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.SitePermission -> {
            val permissionLabels = request.permissions.map { type ->
                when (type) {
                    SitePermissionType.LOCATION ->
                        stringResource(R.string.feature_browser_impl_permission_location)

                    SitePermissionType.CAMERA ->
                        stringResource(R.string.feature_browser_impl_permission_camera)

                    SitePermissionType.MICROPHONE ->
                        stringResource(R.string.feature_browser_impl_permission_microphone)

                    SitePermissionType.NOTIFICATIONS ->
                        stringResource(R.string.feature_browser_impl_permission_notifications)

                    SitePermissionType.PERSISTENT_STORAGE ->
                        stringResource(R.string.feature_browser_impl_permission_persistent_storage)

                    SitePermissionType.CROSS_SITE_COOKIES ->
                        stringResource(R.string.feature_browser_impl_permission_cross_site_cookies)

                    SitePermissionType.LOCAL_NETWORK_DEVICES ->
                        stringResource(R.string.feature_browser_impl_permission_local_network_devices)
                }
            }.joinToString(", ")
            AlertDialog(
                onDismissRequest = { onResolveSitePermission(request.requestId, false) },
                title = { Text(text = stringResource(R.string.feature_browser_impl_site_permission_title)) },
                text = {
                    Text(
                        text = stringResource(
                            R.string.feature_browser_impl_site_permission_body,
                            request.origin,
                            permissionLabels,
                        ),
                    )
                },
                confirmButton = {
                    Button(onClick = { onResolveSitePermission(request.requestId, true) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_allow))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onResolveSitePermission(request.requestId, false) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_deny))
                    }
                },
            )
        }

        is BrowserInteractionRequest.DownloadConfirmation -> {
            DownloadConfirmationDialog(
                request = request,
                onConfirm = { onConfirmDownload(request.requestId) },
                onCancel = { onCancelDownload(request.requestId) },
            )
        }

        is BrowserInteractionRequest.ChoicePrompt -> {
            val flattened = remember(request.requestId) {
                request.choices.flatMap { option ->
                    if (option.children.isNotEmpty()) option.children else listOf(option)
                }.filterNot { it.isSeparator }
            }
            var selectedIds by remember(request.requestId) {
                mutableStateOf(flattened.filter { it.selected }.map { it.id }.toSet())
            }
            AlertDialog(
                onDismissRequest = { onResolveChoicePrompt(request.requestId, null) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        flattened.forEach { option ->
                            val isSelected = option.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !option.disabled) {
                                        if (request.allowMultiple) {
                                            selectedIds = if (isSelected) {
                                                selectedIds - option.id
                                            } else {
                                                selectedIds + option.id
                                            }
                                        } else {
                                            onResolveChoicePrompt(request.requestId, listOf(option.id))
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (request.allowMultiple) {
                                    Checkbox(checked = isSelected, onCheckedChange = null, enabled = !option.disabled)
                                } else {
                                    RadioButton(selected = isSelected, onClick = null, enabled = !option.disabled)
                                }
                                Text(text = option.label, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                },
                confirmButton = {
                    if (request.allowMultiple) {
                        Button(onClick = { onResolveChoicePrompt(request.requestId, selectedIds.toList()) }) {
                            Text(text = stringResource(R.string.feature_browser_impl_ok))
                        }
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onResolveChoicePrompt(request.requestId, null) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.DateTimePrompt -> {
            var value by remember(request.requestId) { mutableStateOf(request.defaultValue) }
            AlertDialog(
                onDismissRequest = { onResolveDateTimePrompt(request.requestId, null) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(onClick = { onResolveDateTimePrompt(request.requestId, value) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onResolveDateTimePrompt(request.requestId, null) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.ColorPrompt -> {
            var value by remember(request.requestId) { mutableStateOf(request.defaultValue) }
            AlertDialog(
                onDismissRequest = { onResolveColorPrompt(request.requestId, null) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(onClick = { onResolveColorPrompt(request.requestId, value) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onResolveColorPrompt(request.requestId, null) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.AuthPrompt -> {
            var username by remember(request.requestId) { mutableStateOf(request.defaultUsername) }
            var password by remember(request.requestId) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { onResolveAuthPrompt(request.requestId, null, null) },
                title = request.title.takeIf { it.isNotBlank() }?.let { { Text(text = it) } },
                text = {
                    Column {
                        if (request.message.isNotBlank()) {
                            Text(text = request.message)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        if (!request.onlyPassword) {
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { onResolveAuthPrompt(request.requestId, username, password) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_ok))
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { onResolveAuthPrompt(request.requestId, null, null) }) {
                        Text(text = stringResource(R.string.feature_browser_impl_cancel))
                    }
                },
            )
        }

        is BrowserInteractionRequest.FileUpload,
        is BrowserInteractionRequest.OsPermission,
        null,
        -> Unit
    }
}

@Composable
private fun DownloadConfirmationDialog(
    request: BrowserInteractionRequest.DownloadConfirmation,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val sizeText = request.contentLengthBytes
        ?.takeIf { it >= 0L }
        ?.let { bytes ->
            stringResource(
                R.string.feature_browser_impl_download_size,
                formatDownloadFileSize(context, bytes),
            )
        }
        ?: stringResource(R.string.feature_browser_impl_download_unknown_size)

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(text = stringResource(R.string.feature_browser_impl_download_title)) },
        text = {
            Column {
                Text(text = request.fileName)
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = sizeText)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(text = stringResource(R.string.feature_browser_impl_download))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onCancel) {
                Text(text = stringResource(R.string.feature_browser_impl_cancel))
            }
        },
    )
}

@ThemePreviews
@Composable
private fun BrowserInteractionDialogsPreview(
    @PreviewParameter(BrowserInteractionPreviewParameterProvider::class)
    request: BrowserInteractionRequest,
) {
    OopsTheme {
        BrowserInteractionDialogs(
            request = request,
            onDismissAlert = {},
            onConfirmDialog = { _, _ -> },
            onSubmitPrompt = { _, _ -> },
            onResolveSitePermission = { _, _ -> },
            onConfirmDownload = {},
            onCancelDownload = {},
        )
    }
}
