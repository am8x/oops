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
package com.common.oops.feature.settings.impl.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.common.oops.core.designsystem.icon.OopsIcons
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.data.BrowsingDataCategory
import com.common.oops.feature.settings.impl.R
import com.common.oops.feature.settings.impl.privacy.ClearBrowsingDataConfirmation
import com.common.oops.feature.settings.impl.privacy.rememberClearBrowsingDataConfirmation

/**
 * Confirmation dialog for clearing the selected browsing data categories.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ClearBrowsingDataDialog(
    confirmation: ClearBrowsingDataConfirmation,
    isClearing: Boolean,
    onConfirmClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasSelection = confirmation.items.isNotEmpty()
    AlertDialog(
        onDismissRequest = { if (!isClearing) onDismiss() },
        icon = {
            Surface(
                modifier = Modifier.size(52.dp),
                shape = MaterialShapes.Bun.toShape(),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(OopsIcons.Mop),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        title = {
            Text(text = stringResource(R.string.feature_settings_impl_clear_dialog_title))
        },
        text = {
            Text(
                text = stringResource(
                    if (hasSelection) {
                        R.string.feature_settings_impl_clear_dialog_summary_header
                    } else {
                        R.string.feature_settings_impl_clear_dialog_empty_selection
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmClear,
                enabled = !isClearing && hasSelection,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                if (isClearing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(text = stringResource(R.string.feature_settings_impl_clear_action))
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isClearing,
            ) {
                Text(text = stringResource(R.string.feature_settings_impl_cancel_action))
            }
        },
    )
}

@ThemePreviews
@Composable
private fun ClearBrowsingDataDialogPreview() {
    OopsTheme {
        ClearBrowsingDataDialog(
            confirmation = rememberClearBrowsingDataConfirmation(
                selectedCategories = setOf(
                    BrowsingDataCategory.OPEN_TABS,
                    BrowsingDataCategory.HISTORY,
                ),
                openTabCount = 4,
                historyCount = 28,
            ),
            isClearing = false,
            onConfirmClear = {},
            onDismiss = {},
        )
    }
}

@ThemePreviews
@Composable
private fun ClearBrowsingDataDialogClearingPreview() {
    OopsTheme {
        ClearBrowsingDataDialog(
            confirmation = rememberClearBrowsingDataConfirmation(
                selectedCategories = BrowsingDataCategory.entries.toSet(),
                openTabCount = 4,
                historyCount = 28,
            ),
            isClearing = true,
            onConfirmClear = {},
            onDismiss = {},
        )
    }
}
