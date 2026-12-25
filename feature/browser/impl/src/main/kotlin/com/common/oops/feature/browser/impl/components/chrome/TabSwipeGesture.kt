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
package com.common.oops.feature.browser.impl.components.chrome

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import com.common.oops.core.model.browser.TabSummary
import com.common.oops.core.ui.OopsMotion
import com.common.oops.core.ui.rememberAreAnimationsEnabled
import kotlin.math.abs

/**
 * Remembers a [TabSwipeController] wired to the current expressive spatial spring and
 * reduced-motion state.
 */
@Composable
internal fun rememberTabSwipeController(
    resolveAdjacentTab: (Boolean) -> TabSummary?,
    onCommitTab: (String) -> Unit,
): TabSwipeController {
    val scope = rememberCoroutineScope()
    val animationsEnabled by rememberUpdatedState(rememberAreAnimationsEnabled())
    val resolution by rememberUpdatedState(resolveAdjacentTab)
    val commit by rememberUpdatedState(onCommitTab)
    val motionScheme = OopsMotion.expressive
    val spatialSpec: AnimationSpec<Float> = remember(motionScheme) {
        motionScheme.fastSpatialSpec<Float>()
    }
    return remember(scope, spatialSpec) {
        TabSwipeController(
            scope = scope,
            animationsEnabledProvider = { animationsEnabled },
            settleAnimationSpecProvider = { spatialSpec },
            resolveAdjacentTab = { next -> resolution(next) },
            onCommitTab = { tabId -> commit(tabId) },
        )
    }
}

/**
 * Intercepts horizontal drags anywhere on the bottom bar once touch slop is crossed with a
 * horizontal axis, so taps and vertical upward gestures (page options) still reach the buttons.
 * Horizontal drags follow the finger 1:1 through [controller] and are consumed so the bar's
 * buttons never interpret a swipe as a click.
 */
internal fun Modifier.tabSwipeToSwitchTabs(
    controller: TabSwipeController?,
    enabled: Boolean,
): Modifier {
    if (controller == null || !enabled) return this
    return this.pointerInput(controller, enabled) {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            val pointerId = down.id
            val startX = down.position.x
            val startY = down.position.y
            val velocityTracker = VelocityTracker()
            velocityTracker.addPointerInputChange(down)
            var swipeDecided = false
            var abandoned = false
            var totalDx = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null) {
                    if (swipeDecided && controller.isDragging) {
                        controller.endDrag(
                            velocityXpxPerSec = 0f,
                            minimumFlingVelocityPxPerSec = viewConfiguration.minimumFlingVelocity,
                        )
                    }
                    break
                }
                velocityTracker.addPointerInputChange(change)
                if (!change.pressed) {
                    if (swipeDecided) {
                        controller.endDrag(
                            velocityXpxPerSec = velocityTracker.calculateVelocity().x,
                            minimumFlingVelocityPxPerSec = viewConfiguration.minimumFlingVelocity,
                        )
                        change.consume()
                    }
                    break
                }
                val dx = change.position.x - startX
                val dy = change.position.y - startY
                if (!swipeDecided) {
                    val absX = abs(dx)
                    val absY = abs(dy)
                    val touchSlop = viewConfiguration.touchSlop
                    if (absX > touchSlop && absX > absY) {
                        if (!controller.beginDrag(next = dx < 0f, totalDxPx = dx)) {
                            abandoned = true
                            break
                        }
                        swipeDecided = true
                        change.consume()
                    } else if (absY > touchSlop && absY > absX) {
                        abandoned = true
                        break
                    }
                } else {
                    totalDx = dx
                    controller.updateDrag(totalDxPx = totalDx)
                    change.consume()
                }
            }
            if (swipeDecided && !abandoned && controller.isDragging) {
                controller.endDrag(
                    velocityXpxPerSec = 0f,
                    minimumFlingVelocityPxPerSec = viewConfiguration.minimumFlingVelocity,
                )
            }
        }
    }
}
