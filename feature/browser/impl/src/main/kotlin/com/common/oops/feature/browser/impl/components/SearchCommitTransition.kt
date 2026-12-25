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

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import com.common.oops.core.designsystem.theme.OopsTheme
import com.common.oops.core.designsystem.theme.ThemePreviews
import com.common.oops.core.model.browser.ActiveTabNavigationState
import com.common.oops.core.model.browser.ActiveTabProgressState
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Determines the exit choreography of [DockedBrowserModalSheet].
 */
internal enum class SheetExitMode {
    CANCEL,
    COMMIT,
}

/**
 * Coordinates the search-sheet commit exit, clean viewport transition veil, and unified
 * webpage + bottom-bar fade-in across all search-commit entry points.
 */
@Immutable
internal sealed interface SearchCommitTransitionState {
    data object Idle : SearchCommitTransitionState

    @Immutable
    data class Committing(
        val targetTabId: String?,
        val previousSelectedTabId: String?,
        val isNewTabCommit: Boolean,
        val paintSeqBaseline: Int,
        val isPrivate: Boolean,
        val sheetExitCompleted: Boolean = false,
        val pageReady: Boolean = false,
    ) : SearchCommitTransitionState

    @Immutable
    data class Revealing(
        val isPrivate: Boolean,
    ) : SearchCommitTransitionState
}

@Stable
internal class SearchCommitTransitionCoordinator {
    var state: SearchCommitTransitionState by mutableStateOf(SearchCommitTransitionState.Idle)
        private set

    val isVeilActive: Boolean
        get() = state !is SearchCommitTransitionState.Idle

    fun beginCommit(
        isNewTabCommit: Boolean,
        currentSelectedTabId: String?,
        currentPaintSequence: Int,
        isPrivate: Boolean,
    ) {
        state = SearchCommitTransitionState.Committing(
            targetTabId = if (isNewTabCommit) null else currentSelectedTabId,
            previousSelectedTabId = currentSelectedTabId,
            isNewTabCommit = isNewTabCommit,
            paintSeqBaseline = if (isNewTabCommit || currentSelectedTabId == null) 0 else currentPaintSequence,
            isPrivate = isPrivate,
            sheetExitCompleted = false,
            pageReady = false,
        )
    }

    fun markSheetExitCompleted() {
        val current = state as? SearchCommitTransitionState.Committing ?: return
        state = if (current.pageReady) {
            SearchCommitTransitionState.Revealing(isPrivate = current.isPrivate)
        } else {
            current.copy(sheetExitCompleted = true)
        }
    }

    fun onSessionUpdated(
        selectedTabId: String?,
        session: ActiveTabNavigationState,
        progressState: ActiveTabProgressState,
    ) {
        val current = state as? SearchCommitTransitionState.Committing ?: return
        val effectivePrivate = session.isPrivate
        val updated = if (current.isPrivate != effectivePrivate) {
            current.copy(isPrivate = effectivePrivate)
        } else {
            current
        }
        if (updated !== current) {
            state = updated
        }

        val ready = if (updated.isNewTabCommit) {
            val switchedToCreatedTab = selectedTabId != null && selectedTabId != updated.previousSelectedTabId
            switchedToCreatedTab && (progressState.pagePaintSequence > 0 || session.error != null)
        } else {
            val sameOrCreated = updated.targetTabId == null || selectedTabId == updated.targetTabId
            sameOrCreated && (progressState.pagePaintSequence > updated.paintSeqBaseline || session.error != null)
        }
        if (ready) {
            markPageReady()
        }
    }

    fun markPageReady() {
        val current = state as? SearchCommitTransitionState.Committing ?: return
        state = if (current.sheetExitCompleted) {
            SearchCommitTransitionState.Revealing(isPrivate = current.isPrivate)
        } else {
            current.copy(pageReady = true)
        }
    }

    fun markRevealFinished() {
        if (state is SearchCommitTransitionState.Revealing) {
            state = SearchCommitTransitionState.Idle
        }
    }

    fun reset() {
        state = SearchCommitTransitionState.Idle
    }
}

internal val LocalSearchCommitTransitionCoordinator =
    compositionLocalOf<SearchCommitTransitionCoordinator?> { null }

@Composable
internal fun rememberSearchCommitTransitionCoordinator(): SearchCommitTransitionCoordinator = remember { SearchCommitTransitionCoordinator() }

/**
 * Retains a closing sheet's latest snapshot long enough for [SheetExitMode.COMMIT] to collapse
 * downward into the active browsing search pill after the ViewModel clears the active sheet state
 * on commit.
 */
@Stable
internal class CommittedSheetExitState<T> {
    var retainedValue by mutableStateOf<T?>(null)
        private set

    var exitMode by mutableStateOf<SheetExitMode?>(null)
        private set

    private var internallyDismissed by mutableStateOf(false)

    fun currentDisplayed(currentValue: T?): T? {
        if (exitMode == SheetExitMode.COMMIT) {
            return retainedValue
        }
        if (currentValue != null) {
            return currentValue
        }
        if (exitMode != null) {
            return retainedValue
        }
        if (!internallyDismissed && retainedValue != null) {
            return retainedValue
        }
        return null
    }

    fun effectiveExitMode(currentValue: T?): SheetExitMode? {
        if (exitMode != null) return exitMode
        if (currentValue == null && !internallyDismissed && retainedValue != null) {
            return SheetExitMode.CANCEL
        }
        return null
    }

    fun syncWith(currentValue: T?) {
        if (exitMode == SheetExitMode.COMMIT) return
        if (currentValue != null) {
            if (internallyDismissed) internallyDismissed = false
            if (retainedValue != currentValue) retainedValue = currentValue
            if (exitMode != null) exitMode = null
            return
        }
        if (exitMode != null) return
        if (!internallyDismissed && retainedValue != null) {
            exitMode = SheetExitMode.CANCEL
            return
        }
        if (internallyDismissed) {
            internallyDismissed = false
        }
    }

    fun markInternalDismiss() {
        internallyDismissed = true
        exitMode = null
        retainedValue = null
    }

    fun triggerCommitExit(snapshot: T) {
        internallyDismissed = false
        retainedValue = snapshot
        exitMode = SheetExitMode.COMMIT
    }

    fun finishCommitExit() {
        exitMode = null
        retainedValue = null
        internallyDismissed = false
    }
}

@Composable
internal fun <T> rememberCommittedSheetExitState(): CommittedSheetExitState<T> = remember { CommittedSheetExitState() }

/**
 * Observes [session] paint readiness and safety fallback timeouts while [coordinator] is in
 * [SearchCommitTransitionState.Committing].
 */
@Composable
internal fun SearchCommitTransitionEffect(
    coordinator: SearchCommitTransitionCoordinator,
    selectedTabId: String?,
    session: ActiveTabNavigationState,
    progressStateFlow: StateFlow<ActiveTabProgressState>,
) {
    val state = coordinator.state
    val isCommitting = state is SearchCommitTransitionState.Committing

    LaunchedEffect(isCommitting, selectedTabId, session.error, session.isPrivate, progressStateFlow) {
        if (!isCommitting) return@LaunchedEffect
        progressStateFlow.collect { progressState ->
            coordinator.onSessionUpdated(
                selectedTabId = selectedTabId,
                session = session,
                progressState = progressState,
            )
        }
    }

    LaunchedEffect(isCommitting) {
        if (isCommitting) {
            delay(COMMIT_PAGE_READY_FALLBACK_TIMEOUT_MS)
            coordinator.markPageReady()
            delay(COMMIT_SHEET_EXIT_SAFETY_MARGIN_MS)
            coordinator.markSheetExitCompleted()
        }
    }
}

/**
 * Clean theme-matched webpage transition surface displayed beneath [PersistentBrowserBottomChrome]
 * and the collapsing floating sheet, revealing the loaded page from top to bottom like a soft
 * curtain once both the sheet exit and page paint (or fallback timeout) settle.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SearchCommitTransitionVeil(
    coordinator: SearchCommitTransitionCoordinator,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAreAnimationsEnabled()
    val state = coordinator.state
    if (state is SearchCommitTransitionState.Idle) return

    val isPrivate = when (state) {
        is SearchCommitTransitionState.Committing -> state.isPrivate
        is SearchCommitTransitionState.Revealing -> state.isPrivate
        SearchCommitTransitionState.Idle -> false
    }

    val revealProgress = remember { Animatable(0f) }
    val revealEffectsSpec = OopsMotion.expressive.slowEffectsSpec<Float>()
    LaunchedEffect(state, animationsEnabled) {
        when (state) {
            is SearchCommitTransitionState.Committing -> {
                revealProgress.snapTo(0f)
            }

            is SearchCommitTransitionState.Revealing -> {
                if (!animationsEnabled) {
                    revealProgress.snapTo(1f)
                } else {
                    revealProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = revealEffectsSpec,
                    )
                }
                coordinator.markRevealFinished()
            }

            SearchCommitTransitionState.Idle -> Unit
        }
    }

    SearchCommitTransitionVeilContent(
        isPrivate = isPrivate,
        revealProgressProvider = { revealProgress.value },
        blockTouch = state is SearchCommitTransitionState.Committing,
        modifier = modifier,
    )
}

@Composable
internal fun SearchCommitTransitionVeilContent(
    isPrivate: Boolean,
    revealProgressProvider: () -> Float,
    blockTouch: Boolean,
    modifier: Modifier = Modifier,
) {
    val veilColor = if (isPrivate) {
        MaterialTheme.colorScheme.surfaceDim
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val width = size.width
                val height = size.height
                val featherPx = (height * CURTAIN_FEATHER_FRACTION).coerceAtLeast(1f)
                val veilArgb = veilColor.toArgb()
                val transparentArgb = veilColor.copy(alpha = 0f).toArgb()
                val colors = intArrayOf(
                    transparentArgb,
                    veilColor.copy(alpha = 0.16f).toArgb(),
                    veilColor.copy(alpha = 0.50f).toArgb(),
                    veilColor.copy(alpha = 0.84f).toArgb(),
                    veilArgb,
                )
                val positions = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
                val gradient = LinearGradient(
                    0f,
                    0f,
                    0f,
                    featherPx,
                    colors,
                    positions,
                    Shader.TileMode.CLAMP,
                )
                val shaderMatrix = Matrix()
                val curtainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = gradient
                }

                onDrawBehind {
                    val progress = revealProgressProvider().coerceIn(0f, 1f)
                    if (progress >= 0.999f || width <= 0f || height <= 0f) return@onDrawBehind
                    if (progress <= 0.001f) {
                        drawRect(color = veilColor)
                        return@onDrawBehind
                    }
                    // Translate the feather band from [-featherPx, 0] to [height, height + featherPx]
                    // so the top of the webpage fades in first and the curtain sweeps downward.
                    val topEdgePx = progress * (height + featherPx) - featherPx
                    shaderMatrix.setTranslate(0f, topEdgePx)
                    gradient.setLocalMatrix(shaderMatrix)
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRect(0f, 0f, width, height, curtainPaint)
                    }
                }
            }
            .then(
                if (blockTouch) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    )
}

internal const val COMMIT_PAGE_READY_FALLBACK_TIMEOUT_MS = 5_000L
private const val COMMIT_SHEET_EXIT_SAFETY_MARGIN_MS = 220L
private const val CURTAIN_FEATHER_FRACTION = 0.38f

@ThemePreviews
@Composable
private fun SearchCommitTransitionVeilStandardPreview() {
    OopsTheme {
        SearchCommitTransitionVeilContent(
            isPrivate = false,
            revealProgressProvider = { 0.45f },
            blockTouch = false,
        )
    }
}

@ThemePreviews
@Composable
private fun SearchCommitTransitionVeilPrivatePreview() {
    OopsTheme {
        SearchCommitTransitionVeilContent(
            isPrivate = true,
            revealProgressProvider = { 0.45f },
            blockTouch = false,
        )
    }
}
