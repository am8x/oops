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
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures search/URL submit-to-feedback and submit-to-navigation-start app-owned frame work for
 * empty-start, warm, active-page, suggestion/history/bookmark commit, and typed URL flows.
 */
@RunWith(AndroidJUnit4::class)
class SearchSubmitBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun emptyStartFirstSearchSubmit() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            pressHome()
        },
    ) {
        pressHome()
        startActivityAndWait()
        openSearchSheet()
        measureGuardedStep(
            "empty_start_first_search",
            "submit_to_feedback",
            listOf("Search or enter an address"),
        ) {
            submitSearchQuery("oops browser benchmark")
            device.waitForIdle()
        }
    }

    @Test
    fun warmSearchSubmitFromEmptyState() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
        },
    ) {
        openSearchSheet()
        measureStep("warm_search", "submit_to_feedback") {
            submitSearchQuery("oops browser warm query")
            device.waitForIdle()
        }
        pressBackNavigation()
    }

    @Test
    fun searchFromActivePageSubmit() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
            openFixturePage("/page/basic")
        },
    ) {
        openSearchSheet()
        measureStep("search_from_active_page", "submit_to_feedback") {
            submitSearchQuery("oops active page query")
            device.waitForIdle()
        }
        pressBackNavigation()
    }

    @Test
    fun suggestionRecentHistoryCommit() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
        },
    ) {
        openSearchSheet()
        submitSearchQuery("oops suggestion benchmark query")
        if (!device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("Page options")), 25_000L)) {
            throw AssertionError("History seed search did not reach browser page chrome")
        }
        if (!device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("New tab or search")), 10_000L)) {
            throw AssertionError("History seed search did not expose the new-tab search trigger")
        }
        device.waitForIdle()
        openSearchSheet()
        measureStep("suggestion_history_bookmark", "commit_to_feedback") {
            submitSearchQuery("oops suggestion benchmark query")
            device.waitForIdle()
        }
        pressBackNavigation()
    }

    @Test
    fun typedUrlCommit() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            startActivityAndWait()
            dismissOnboardingIfPresent()
        },
    ) {
        openSearchSheet()
        measureStep("typed_url", "commit_to_navigation_started") {
            typeUrlAndCommit(fixtureUrl("/page/basic"))
        }
        pressBackNavigation()
    }
}
