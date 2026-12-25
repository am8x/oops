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

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates an ART Baseline Profile exercising Oops startup, onboarding/home chrome, search sheet
 * typing, tab switcher, settings, downloads, and archive journeys.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateBaselineProfile() = baselineProfileRule.collect(
        packageName = TARGET_PACKAGE,
        includeInStartupProfile = true,
        stableIterations = 2,
        maxIterations = 5,
    ) {
        seedBenchmarkStressDatasetIfAvailable()
        pressHome()
        startActivityAndWait()
        dismissOnboardingIfPresent()

        openSearchSheet()
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), UI_TIMEOUT_MS)
            ?.apply { text = "about:blank" }
        device.pressEnter()
        device.wait(Until.hasObject(By.desc("Page options")), UI_TIMEOUT_MS)
        device.waitForIdle()

        // Exercise Page Options & Find in Page so CommonDecorationBox/InteractiveListItem/ScaffoldLayout AOT compile.
        device.findObject(By.desc("Page options"))?.let { pageOpts ->
            runCatching {
                pageOpts.click()
                device.waitForIdle()
                val findBtn = device.wait(Until.findObject(By.text("Find")), UI_TIMEOUT_MS)
                if (findBtn != null) {
                    findBtn.click()
                    device.waitForIdle()
                    device.wait(Until.findObject(By.clazz("android.widget.EditText")), UI_TIMEOUT_MS)
                        ?.text = "a"
                    device.waitForIdle()
                    device.pressBack()
                } else {
                    device.pressBack()
                }
            }
            device.wait(Until.hasObject(By.desc("Page options")), UI_TIMEOUT_MS)
        }

        openTabSwitcher()
        scrollVisibleListDown(steps = 2)
        val archiveButton = device.wait(Until.findObject(By.desc("Archived tabs")), UI_TIMEOUT_MS)
            ?: device.findObject(By.text("Archived tabs"))
        archiveButton?.let {
            it.click()
            device.wait(Until.hasObject(By.text("Archived tabs")), UI_TIMEOUT_MS)
            scrollVisibleListDown(steps = 2)
            device.pressBack()
            device.wait(Until.hasObject(By.desc("Archived tabs")), UI_TIMEOUT_MS)
        }
        if (device.findObject(By.desc("Page options")) == null) {
            device.pressBack()
            device.wait(Until.hasObject(By.desc("Page options")), UI_TIMEOUT_MS)
        }

        openDownloadsScreen()
        // Seeded stress data produces a populated list; exercise its rows before backing out.
        scrollVisibleListDown(steps = 2)
        device.pressBack()
        device.wait(Until.hasObject(By.desc("Page options")), UI_TIMEOUT_MS)
        device.waitForIdle()

        openSettingsRoot()
        if (device.findObject(By.pkg(TARGET_PACKAGE).text("Search settings")) != null ||
            device.findObject(By.pkg(TARGET_PACKAGE).text("Privacy")) != null
        ) {
            // Exercise Settings Search to AOT-compile search bar, breadcrumbs, and InteractiveListItem.
            device.findObject(By.pkg(TARGET_PACKAGE).text("Search settings"))?.let { searchBar ->
                runCatching {
                    searchBar.click()
                    device.waitForIdle()
                    Thread.sleep(300)
                    device.wait(Until.findObject(By.clazz("android.widget.EditText")), UI_TIMEOUT_MS)
                        ?.text = "dns"
                    device.waitForIdle()
                    scrollVisibleListDown(steps = 1)
                    device.pressBack()
                    device.waitForIdle()
                    device.pressBack()
                }
                device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).text("Search settings")), UI_TIMEOUT_MS)
            }
            for (category in listOf(
                "Search",
                "Address bar",
                "Appearance & behavior",
                "Privacy",
                "Secure connections",
                "Global Site Settings",
                "Tabs & links",
                "About",
            )) {
                if (scrollToAndClickText(category)) {
                    device.waitForIdle()
                    device.pressBack()
                    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).text("Search settings")), UI_TIMEOUT_MS)
                }
            }
            device.pressBack()
        }
    }
}
