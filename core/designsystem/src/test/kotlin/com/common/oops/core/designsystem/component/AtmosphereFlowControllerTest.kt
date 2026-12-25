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
package com.common.oops.core.designsystem.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AtmosphereFlowControllerTest {

    @Test
    fun addImpulse_advancesFlowAndDecaysToRest() {
        val controller = AtmosphereFlowController()
        controller.addImpulse(
            deltaX = 80f,
            deltaY = -40f,
            viewportWidthPx = 400f,
            viewportHeightPx = 800f,
        )
        assertTrue(controller.flowEnergy > 0f)

        controller.step(0.016f)
        assertTrue(controller.flowOffsetX > 0f)
        assertTrue(controller.flowOffsetY < 0f)

        repeat(300) {
            controller.step(0.016f)
        }
        assertEquals(0f, controller.flowOffsetX, 0.001f)
        assertEquals(0f, controller.flowOffsetY, 0.001f)
        assertEquals(0f, controller.flowEnergy, 0.001f)
    }

    @Test
    fun setActiveFalse_resetsFlowStateImmediately() {
        val controller = AtmosphereFlowController()
        controller.addImpulse(
            deltaX = 120f,
            deltaY = 60f,
            viewportWidthPx = 400f,
            viewportHeightPx = 800f,
        )
        controller.step(0.016f)

        controller.setActive(false)
        assertEquals(false, controller.isActive)
        assertEquals(0f, controller.flowOffsetX, 0f)
        assertEquals(0f, controller.flowOffsetY, 0f)
        assertEquals(0f, controller.flowEnergy, 0f)
    }
}
