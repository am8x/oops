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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmblemPhysicsMathTest {

    @Test
    fun computeEccentricSpinDeltaDeg_returnsZeroInsidePivotPinRadius() {
        val delta = computeEccentricSpinDeltaDeg(
            posX = 110f,
            posY = 105f,
            deltaX = 12f,
            deltaY = 8f,
            pivotX = 100f,
            pivotY = 100f,
            minArmRadiusPx = 26f,
        )
        assertEquals(0f, delta, 0f)
    }

    @Test
    fun computeEccentricSpinDeltaDeg_impartsClockwiseTorqueWhenSwipingDownOnRightLobe() {
        // Right lobe sits at +X relative to large-lobe pivot; downward swipe (+Y) yields positive (CW) torque.
        val delta = computeEccentricSpinDeltaDeg(
            posX = 200f,
            posY = 100f,
            deltaX = 0f,
            deltaY = 20f,
            pivotX = 100f,
            pivotY = 100f,
            minArmRadiusPx = 26f,
        )
        assertTrue("Expected positive CW rotation delta, got $delta", delta > 0f)
        assertTrue("Expected clamped angle within 45 deg, got $delta", delta <= 45f)
    }

    @Test
    fun computeEccentricSpinDeltaDeg_impartsCounterClockwiseTorqueWhenSwipingUpOnRightLobe() {
        val delta = computeEccentricSpinDeltaDeg(
            posX = 200f,
            posY = 100f,
            deltaX = 0f,
            deltaY = -20f,
            pivotX = 100f,
            pivotY = 100f,
            minArmRadiusPx = 26f,
        )
        assertTrue("Expected negative CCW rotation delta, got $delta", delta < 0f)
    }

    @Test
    fun nearestCongruentAngleDeg_picksShortestSettleWithoutUnwindingFullTurns() {
        assertEquals(0f, nearestCongruentAngleDeg(14f, REST_STICKER_TILT_DEG), 0.001f)
        assertEquals(360f, nearestCongruentAngleDeg(340f, REST_STICKER_TILT_DEG), 0.001f)
        assertEquals(720f, nearestCongruentAngleDeg(730f, REST_STICKER_TILT_DEG), 0.001f)
        assertEquals(-360f, nearestCongruentAngleDeg(-350f, REST_STICKER_TILT_DEG), 0.001f)
    }

    @Test
    fun computeDetentTicksCrossed_emitsExpectedFifteenDegreeSteps() {
        val (ticks, updated) = computeDetentTicksCrossed(
            previousDetentAngle = 0f,
            currentAngle = 34f,
        )
        assertEquals(2, ticks)
        assertEquals(30f, updated, 0.001f)
    }

    @Test
    fun computeNextDetentAngleIfCrossed_matchesStepWithoutAllocation() {
        assertEquals(0f, computeNextDetentAngleIfCrossed(0f, 14f), 0.001f)
        assertEquals(30f, computeNextDetentAngleIfCrossed(0f, 34f), 0.001f)
        assertEquals(-15f, computeNextDetentAngleIfCrossed(0f, -16f), 0.001f)
    }

    @Test
    fun clampSpinVelocityDegPerSec_clampsExtremeSpeedsAndNonFiniteValues() {
        assertEquals(0f, clampSpinVelocityDegPerSec(Float.NaN), 0f)
        assertEquals(MAX_SPIN_SPEED_DEG_PER_SEC, clampSpinVelocityDegPerSec(9000f), 0f)
        assertEquals(-MAX_SPIN_SPEED_DEG_PER_SEC, clampSpinVelocityDegPerSec(-9000f), 0f)
    }
}
