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
package com.common.oops.benchmarks

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures frame work and feedback timing for mid-page link taps, in-page anchors, slow/redirect/
 * cached loads, Back/Forward restore, and hidden bottom-bar navigation scenarios.
 */
@RunWith(AndroidJUnit4::class)
class NavigationFeedbackBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun midPageLinkTapWithHiddenBottomBar() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            openFixturePage("/long-scroll-anchors")
            if (!scrollUntilTextVisible("Mid-page cross link")) {
                throw AssertionError("Mid-page fixture link was not reachable")
            }
        },
    ) {
        measureStep("mid_page_link_tap", "activation_to_first_visible_feedback") {
            tapFixtureAnchor("Mid-page cross link")
            device.waitForIdle()
        }
        pressBackNavigation()
    }

    @Test
    fun inPageAnchorNavigation() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            openFixturePage("/long-scroll-anchors")
        },
    ) {
        measureStep("in_page_anchor", "activation_to_target_scroll") {
            tapFixtureAnchor("Jump to section 2")
            device.waitForIdle()
        }
    }

    @Test
    fun slowRedirectAndCachedLoads() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            openFixturePage("/cross-page-link")
        },
    ) {
        measureStep("slow_link", "activation_to_complete") {
            tapFixtureAnchor("Slow target")
            device.waitForIdle()
        }
        if (!waitForFixtureText("Oops Fixture slow", 10_000L)) {
            throw AssertionError("Slow fixture destination did not load")
        }
        pressBackNavigation()
        measureStep("redirect_link", "activation_to_complete") {
            tapFixtureAnchor("Redirect target")
            device.waitForIdle()
        }
        if (!waitForFixtureText("Oops Fixture second", 10_000L)) {
            throw AssertionError("Redirect fixture destination did not load")
        }
        pressBackNavigation()
        measureStep("cached_link", "activation_to_complete") {
            tapFixtureAnchor("Cacheable target")
            device.waitForIdle()
        }
        if (!waitForFixtureText("Cacheable Fixture", 10_000L)) {
            throw AssertionError("Cacheable fixture destination did not load")
        }
        pressBackNavigation()
    }

    @Test
    fun backAndForwardRestore() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            openFixturePage("/long-scroll-anchors")
            if (!scrollToAndClickText("Mid-page cross link")) {
                throw AssertionError("Mid-page fixture link was not reachable for back restore")
            }
            if (!waitForFixtureText("Cross Page Link Destination", 15_000L)) {
                throw AssertionError("Cross page destination did not load for back restore")
            }
        },
    ) {
        measureStep("back_restore", "activation_to_feedback") {
            pressBackNavigation()
        }
    }
}
