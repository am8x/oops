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

import androidx.compose.animation.core.tween
import com.common.oops.core.model.browser.TabSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TabSwipeGesturePolicyTest {

    @Test
    fun `progress tracks drag toward the resolved direction and clamps`() {
        assertEquals(0.4f, TabSwipeGesturePolicy.progress(next = true, totalDxPx = -400f, containerWidthPx = 1000f), 0.001f)
        assertEquals(0.4f, TabSwipeGesturePolicy.progress(next = false, totalDxPx = 400f, containerWidthPx = 1000f), 0.001f)
        assertEquals(0f, TabSwipeGesturePolicy.progress(next = true, totalDxPx = 400f, containerWidthPx = 1000f), 0.001f)
        assertEquals(1f, TabSwipeGesturePolicy.progress(next = true, totalDxPx = -1400f, containerWidthPx = 1000f), 0.001f)
        assertEquals(0f, TabSwipeGesturePolicy.progress(next = true, totalDxPx = -400f, containerWidthPx = 0f), 0.001f)
    }

    @Test
    fun `incoming card enters from the right for next tab and from the left for previous tab`() {
        assertEquals(1000f, TabSwipeGesturePolicy.cardTranslationX(next = true, progress = 0f, containerWidthPx = 1000f), 0.001f)
        assertEquals(600f, TabSwipeGesturePolicy.cardTranslationX(next = true, progress = 0.4f, containerWidthPx = 1000f), 0.001f)
        assertEquals(0f, TabSwipeGesturePolicy.cardTranslationX(next = true, progress = 1f, containerWidthPx = 1000f), 0.001f)
        assertEquals(-1000f, TabSwipeGesturePolicy.cardTranslationX(next = false, progress = 0f, containerWidthPx = 1000f), 0.001f)
        assertEquals(-600f, TabSwipeGesturePolicy.cardTranslationX(next = false, progress = 0.4f, containerWidthPx = 1000f), 0.001f)
        assertEquals(0f, TabSwipeGesturePolicy.cardTranslationX(next = false, progress = 1f, containerWidthPx = 1000f), 0.001f)
    }

    @Test
    fun `commit requires a quarter of screen width or a matching fling in the swipe direction`() {
        assertFalse(TabSwipeGesturePolicy.decideCommit(next = true, progress = 0.24f, velocityXpxPerSec = 0f, minimumFlingVelocityPxPerSec = 100f))
        assertTrue(TabSwipeGesturePolicy.decideCommit(next = true, progress = 0.25f, velocityXpxPerSec = 0f, minimumFlingVelocityPxPerSec = 100f))
        assertTrue(TabSwipeGesturePolicy.decideCommit(next = true, progress = 0.05f, velocityXpxPerSec = -250f, minimumFlingVelocityPxPerSec = 100f))
        assertTrue(TabSwipeGesturePolicy.decideCommit(next = false, progress = 0.05f, velocityXpxPerSec = 250f, minimumFlingVelocityPxPerSec = 100f))
        assertFalse(TabSwipeGesturePolicy.decideCommit(next = true, progress = 0.05f, velocityXpxPerSec = 250f, minimumFlingVelocityPxPerSec = 100f))
    }

    @Test
    fun `reverse fling cancels even past the distance threshold`() {
        assertFalse(
            TabSwipeGesturePolicy.decideCommit(
                next = true,
                progress = 0.6f,
                velocityXpxPerSec = 180f,
                minimumFlingVelocityPxPerSec = 100f,
            ),
        )
        assertFalse(
            TabSwipeGesturePolicy.decideCommit(
                next = false,
                progress = 0.6f,
                velocityXpxPerSec = -180f,
                minimumFlingVelocityPxPerSec = 100f,
            ),
        )
        assertTrue(
            TabSwipeGesturePolicy.decideCommit(
                next = true,
                progress = 0.6f,
                velocityXpxPerSec = 40f,
                minimumFlingVelocityPxPerSec = 100f,
            ),
        )
    }

    @Test
    fun `card stays scaled at ninety-five percent during the drag and expands with flattening corners as it settles`() {
        assertEquals(0.95f, TabSwipeGesturePolicy.scaleForProgress(0f), 0.001f)
        assertEquals(0.95f, TabSwipeGesturePolicy.scaleForProgress(0.45f), 0.001f)
        assertTrue(TabSwipeGesturePolicy.scaleForProgress(0.70f) in 0.951f..0.99f)
        assertEquals(1f, TabSwipeGesturePolicy.scaleForProgress(1f), 0.001f)
        assertEquals(1f, TabSwipeGesturePolicy.cornerRadiusFactor(0f), 0.001f)
        assertEquals(1f, TabSwipeGesturePolicy.cornerRadiusFactor(0.90f), 0.001f)
        assertTrue(TabSwipeGesturePolicy.cornerRadiusFactor(0.95f) in 0.01f..0.99f)
        assertEquals(0f, TabSwipeGesturePolicy.cornerRadiusFactor(1f), 0.001f)
    }

    @Test
    fun `stack preview active card recedes while previous card expands into front pose`() {
        assertEquals(4.5f, TabSwipeStackMotion.activeCardOffsetXDp(0f), 0.001f)
        assertEquals(-4f, TabSwipeStackMotion.activeCardOffsetYDp(0f), 0.001f)
        assertEquals(11f, TabSwipeStackMotion.activeCardRotationZ(0f), 0.001f)
        assertEquals(1f, TabSwipeStackMotion.activeCardScale(0f), 0.001f)
        assertEquals(-4.5f, TabSwipeStackMotion.previousCardOffsetXDp(0f), 0.001f)
        assertEquals(4f, TabSwipeStackMotion.previousCardOffsetYDp(0f), 0.001f)
        assertEquals(-13f, TabSwipeStackMotion.previousCardRotationZ(0f), 0.001f)
        assertEquals(0.88f, TabSwipeStackMotion.previousCardScale(0f), 0.001f)

        assertEquals(0f, TabSwipeStackMotion.activeCardOffsetXDp(0.5f), 0.001f)
        assertEquals(0f, TabSwipeStackMotion.activeCardOffsetYDp(0.5f), 0.001f)
        assertEquals(-1f, TabSwipeStackMotion.activeCardRotationZ(0.5f), 0.001f)
        assertEquals(0.94f, TabSwipeStackMotion.activeCardScale(0.5f), 0.001f)
        assertEquals(0f, TabSwipeStackMotion.previousCardOffsetXDp(0.5f), 0.001f)
        assertEquals(0f, TabSwipeStackMotion.previousCardOffsetYDp(0.5f), 0.001f)
        assertEquals(-1f, TabSwipeStackMotion.previousCardRotationZ(0.5f), 0.001f)
        assertEquals(0.94f, TabSwipeStackMotion.previousCardScale(0.5f), 0.001f)
        assertFalse(TabSwipeStackMotion.previousCardOnTop(0.49f))
        assertTrue(TabSwipeStackMotion.previousCardOnTop(0.5f))

        assertEquals(-4.5f, TabSwipeStackMotion.activeCardOffsetXDp(1f), 0.001f)
        assertEquals(4f, TabSwipeStackMotion.activeCardOffsetYDp(1f), 0.001f)
        assertEquals(-13f, TabSwipeStackMotion.activeCardRotationZ(1f), 0.001f)
        assertEquals(0.88f, TabSwipeStackMotion.activeCardScale(1f), 0.001f)
        assertEquals(4.5f, TabSwipeStackMotion.previousCardOffsetXDp(1f), 0.001f)
        assertEquals(-4f, TabSwipeStackMotion.previousCardOffsetYDp(1f), 0.001f)
        assertEquals(11f, TabSwipeStackMotion.previousCardRotationZ(1f), 0.001f)
        assertEquals(1f, TabSwipeStackMotion.previousCardScale(1f), 0.001f)
    }
}

class TabSwipeControllerTest {

    private val nextTab = TabSummary(
        id = "next",
        url = "https://next.test",
        createdAtEpochMs = 1L,
        lastAccessedAtEpochMs = 1L,
    )
    private val previousTab = TabSummary(
        id = "previous",
        url = "https://previous.test",
        createdAtEpochMs = 1L,
        lastAccessedAtEpochMs = 1L,
    )

    private fun TestScopeFactory.newController(
        animationsEnabled: Boolean = false,
        resolve: (Boolean) -> TabSummary? = { next -> if (next) nextTab else previousTab },
        onCommit: (String) -> Unit = {},
    ): TabSwipeController = TabSwipeController(
        scope = scope,
        animationsEnabledProvider = { animationsEnabled },
        settleAnimationSpecProvider = { tween(durationMillis = 1) },
        resolveAdjacentTab = resolve,
        onCommitTab = onCommit,
    )

    private class TestScopeFactory(val scope: CoroutineScope)

    @Test
    fun `dragging resolves adjacent tab and moves incoming card over the current page`() = runTest {
        val controller = with(TestScopeFactory(this)) {
            newController()
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)

        assertTrue(controller.beginDrag(next = true, totalDxPx = -400f))
        assertEquals(nextTab, controller.targetTab)
        assertTrue(controller.isActive)
        assertTrue(controller.isDragging)
        assertEquals(0.4f, controller.currentProgress(), 0.001f)
        assertEquals(600f, controller.currentTranslationX(), 0.001f)
        assertEquals(0.95f, controller.currentScale(), 0.001f)
        assertEquals(1f, controller.currentCornerRadiusFactor(), 0.001f)
        assertEquals(0.4f, controller.currentStackSwapProgress(), 0.001f)

        controller.updateDrag(totalDxPx = -950f)
        assertEquals(0.95f, controller.currentProgress(), 0.001f)
        assertEquals(50f, controller.currentTranslationX(), 0.001f)
        assertTrue(controller.currentScale() in 0.951f..0.999f)
        assertEquals(0.5f, controller.currentCornerRadiusFactor(), 0.001f)
    }

    @Test
    fun `direction and target stay frozen for the duration of a drag`() = runTest {
        val controller = with(TestScopeFactory(this)) {
            newController()
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)
        controller.beginDrag(next = false, totalDxPx = 300f)
        assertEquals(previousTab, controller.targetTab)
        assertEquals(0.3f, controller.currentProgress(), 0.001f)
        assertEquals(-700f, controller.currentTranslationX(), 0.001f)

        // Dragging back past the origin returns the card to its off-screen entry edge.
        controller.updateDrag(totalDxPx = -200f)
        assertEquals(0f, controller.currentProgress(), 0.001f)
        assertEquals(-1000f, controller.currentTranslationX(), 0.001f)
    }

    @Test
    fun `release past threshold commits and waits to hand off to the selected tab`() = runTest {
        val committed = mutableListOf<String>()
        val controller = with(TestScopeFactory(this)) {
            newController(onCommit = { committed += it })
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)
        controller.beginDrag(next = true, totalDxPx = -500f)

        controller.endDrag(velocityXpxPerSec = 0f, minimumFlingVelocityPxPerSec = 100f)

        assertEquals(listOf("next"), committed)
        assertEquals("next", controller.awaitingSelectionTabId)
        assertTrue(controller.isActive)
        assertEquals(1f, controller.currentProgress(), 0.001f)
        assertEquals(0f, controller.currentTranslationX(), 0.001f)
        assertEquals(1f, controller.currentScale(), 0.001f)
        assertEquals(0f, controller.currentCornerRadiusFactor(), 0.001f)
        assertEquals(1f, controller.currentStackSwapProgress(), 0.001f)

        controller.notifySelectedTab("unrelated")
        assertTrue(controller.isActive)

        controller.notifySelectedTab("next")
        assertNull(controller.awaitingSelectionTabId)
        assertNull(controller.targetTab)
        assertFalse(controller.isActive)
    }

    @Test
    fun `release below threshold and velocity cancels without committing`() = runTest {
        val committed = mutableListOf<String>()
        val controller = with(TestScopeFactory(this)) {
            newController(onCommit = { committed += it })
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)
        controller.beginDrag(next = true, totalDxPx = -150f)

        controller.endDrag(velocityXpxPerSec = -20f, minimumFlingVelocityPxPerSec = 100f)

        assertTrue(committed.isEmpty())
        assertFalse(controller.isActive)
        assertNull(controller.targetTab)
    }

    @Test
    fun `fast fling commits below distance threshold and reverse fling cancels`() = runTest {
        val committed = mutableListOf<String>()
        val controller = with(TestScopeFactory(this)) {
            newController(onCommit = { committed += it })
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)

        controller.beginDrag(next = false, totalDxPx = 80f)
        controller.endDrag(velocityXpxPerSec = 400f, minimumFlingVelocityPxPerSec = 100f)
        assertEquals(listOf("previous"), committed)
        controller.notifySelectedTab("previous")

        controller.beginDrag(next = true, totalDxPx = -600f)
        controller.endDrag(velocityXpxPerSec = 600f, minimumFlingVelocityPxPerSec = 100f)
        assertEquals(listOf("previous"), committed)
        assertFalse(controller.isActive)
    }

    @Test
    fun `swiping at the end of the tab list stays inert and never commits`() = runTest {
        val committed = mutableListOf<String>()
        val controller = with(TestScopeFactory(this)) {
            newController(
                resolve = { null },
                onCommit = { committed += it },
            )
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)

        assertTrue(controller.beginDrag(next = true, totalDxPx = -500f))
        assertNull(controller.targetTab)
        controller.endDrag(velocityXpxPerSec = -800f, minimumFlingVelocityPxPerSec = 100f)

        assertTrue(committed.isEmpty())
        assertFalse(controller.isActive)
        assertNull(controller.targetTab)
    }

    @Test
    fun `new drags are ignored while a previous switch is settling or awaiting selection`() = runTest {
        val committed = mutableListOf<String>()
        val controller = with(TestScopeFactory(this)) {
            newController(onCommit = { committed += it })
        }
        controller.updateViewportSize(widthPx = 1000, heightPx = 2000)
        controller.beginDrag(next = true, totalDxPx = -500f)
        controller.endDrag(velocityXpxPerSec = 0f, minimumFlingVelocityPxPerSec = 100f)

        assertFalse(controller.beginDrag(next = false, totalDxPx = 300f))
        assertEquals("next", controller.awaitingSelectionTabId)
        assertEquals(listOf("next"), committed)
    }
}
