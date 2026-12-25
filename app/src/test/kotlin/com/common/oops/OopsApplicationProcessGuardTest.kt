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
package com.common.oops

import org.junit.Test
import javax.inject.Inject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OopsApplicationProcessGuardTest {

    @Test
    fun `OopsApplication declares zero eager Inject fields so child processes never resolve singletons`() {
        val eagerInjectFields = OopsApplication::class.java.declaredFields.filter { field ->
            field.isAnnotationPresent(Inject::class.java) &&
                field.type != dagger.Lazy::class.java
        }
        assertTrue(
            eagerInjectFields.isEmpty(),
            "Expected zero eager @Inject fields on OopsApplication, found: ${eagerInjectFields.map { it.name }}",
        )
    }

    @Test
    fun `main process startup warms engine synchronously before deferred visual work`() {
        val application = OopsApplication()
        val order = mutableListOf<String>()
        application.runMainProcessStartup(
            warmUpEngine = { order += "warm_up" },
            startSessionObserving = { order += "observe_sessions" },
            scheduleDeferredVisualWork = { order += "deferred_visual_queue" },
        )
        assertEquals(listOf("warm_up", "observe_sessions", "deferred_visual_queue"), order)
        // Warm-up executes inline (not posted behind onboarding/session-restore/visual queues).
        assertEquals("warm_up", order.first())
    }

    @Test
    fun `isMainProcessName rejects GeckoView child process suffixes and blank names`() {
        assertTrue(OopsApplication.isMainProcessName("com.common.oops"))
        assertTrue(OopsApplication.isMainProcessName("com.common.oops.debug"))
        assertFalse(OopsApplication.isMainProcessName("com.common.oops:tab0"))
        assertFalse(OopsApplication.isMainProcessName("com.common.oops:gpu"))
        assertFalse(OopsApplication.isMainProcessName("com.common.oops:crashhelper"))
        assertFalse(OopsApplication.isMainProcessName(""))
        assertFalse(OopsApplication.isMainProcessName(null))
    }
}
