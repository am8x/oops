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
package com.common.oops.core.browser.internal.thumbnails

import android.os.Looper
import android.view.View
import com.common.oops.core.browser.internal.state.TabRecord
import com.common.oops.core.browser.internal.view.OopsGeckoView
import org.mozilla.geckoview.GeckoSession

internal class GeckoTabThumbnailHelper(
    private val thumbnailStore: TabThumbnailStore,
    private val getAttachedView: () -> OopsGeckoView?,
    private val isTabEligible: (tabId: String, view: OopsGeckoView, requireIdle: Boolean) -> Boolean,
    private val onThumbnailSaved: (tabId: String, path: String) -> Unit,
    private val shouldPersistToDisk: (tabId: String) -> Boolean = { true },
) {
    fun capture(
        tabId: String,
        requireIdle: Boolean = true,
        onCapturedInMemory: (() -> Unit)? = null,
    ) {
        val view = eligibleCaptureView(tabId, requireIdle)
        if (view == null) {
            onCapturedInMemory?.invoke()
            return
        }
        thumbnailStore.captureThumbnail(
            view = view,
            tabId = tabId,
            persistToDisk = shouldPersistToDisk(tabId),
            isPrivate = !shouldPersistToDisk(tabId),
            onCapturedInMemory = onCapturedInMemory,
        ) { path ->
            if (path != null) {
                onThumbnailSaved(tabId, path)
            }
        }
    }

    /**
     * Captures the current viewport into the in-memory preview cache only (no disk write) right
     * before an in-place navigation starts, so the shell can keep showing the current page
     * instead of a blank canvas until the destination has painted.
     */
    fun captureTransientPreview(tabId: String) {
        val view = eligibleCaptureView(tabId, requireIdle = false) ?: return
        thumbnailStore.captureThumbnail(
            view = view,
            tabId = tabId,
            persistToDisk = false,
            isPrivate = !shouldPersistToDisk(tabId),
            onCapturedInMemory = null,
        ) {}
    }

    private fun eligibleCaptureView(tabId: String, requireIdle: Boolean): OopsGeckoView? {
        if (thumbnailStore.isLowMemory() || Looper.myLooper() != Looper.getMainLooper()) return null
        val view = getAttachedView() ?: return null
        if (!view.isAttachedToWindow ||
            !view.isShown ||
            view.windowVisibility != View.VISIBLE ||
            view.width <= 0 ||
            view.height <= 0
        ) {
            return null
        }
        return if (isTabEligible(tabId, view, requireIdle)) view else null
    }

    companion object {
        fun isRecordEligible(
            record: TabRecord?,
            session: GeckoSession?,
            view: OopsGeckoView,
            requireIdle: Boolean,
            hasPaintedFirstFrame: Boolean = record?.sessionState?.hasPaintedFirstFrame ?: false,
            isLoading: Boolean = record?.sessionState?.isLoading ?: false,
        ): Boolean = session != null &&
            view.session === session &&
            record != null &&
            hasPaintedFirstFrame &&
            record.sessionState.error == null &&
            record.sessionState.currentUrl.isNotBlank() &&
            (!requireIdle || !isLoading)
    }
}
