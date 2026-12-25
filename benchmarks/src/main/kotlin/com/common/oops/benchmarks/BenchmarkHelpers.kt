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

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import java.security.MessageDigest

internal const val TARGET_PACKAGE = "com.common.oops"
internal const val UI_TIMEOUT_MS = 5_000L
internal const val FIXTURE_PORT = 8765
internal const val FIXTURE_BASE_URL = "http://127.0.0.1:$FIXTURE_PORT"
internal const val BENCHMARK_TIMING_TAG = "OopsBenchmarkTiming"
internal const val CAPTURE_VALIDITY_TAG = "OopsCaptureValidity"

internal data class BenchmarkDeviceMetadata(
    val manufacturer: String = Build.MANUFACTURER,
    val model: String = Build.MODEL,
    val sdkInt: Int = Build.VERSION.SDK_INT,
    val buildLabel: String = Build.DISPLAY,
)

internal fun fixtureUrl(path: String): String {
    val normalized = if (path.startsWith("/")) path else "/$path"
    return "$FIXTURE_BASE_URL$normalized"
}

internal fun recordBenchmarkStep(flow: String, step: String, startedNs: Long, endedNs: Long) {
    val durationNs = (endedNs - startedNs).coerceAtLeast(0L)
    Log.i(
        BENCHMARK_TIMING_TAG,
        "{\"flow\":\"$flow\",\"step\":\"$step\",\"duration_ns\":$durationNs," +
            "\"device\":\"${Build.MANUFACTURER} ${Build.MODEL}\",\"sdk\":${Build.VERSION.SDK_INT}}" +
            "}",
    )
}

internal inline fun <T> MacrobenchmarkScope.measureStep(flow: String, step: String, block: () -> T): T {
    val startNs = SystemClock.elapsedRealtimeNanos()
    return try {
        block()
    } finally {
        recordBenchmarkStep(flow, step, startNs, SystemClock.elapsedRealtimeNanos())
    }
}

/**
 * Benchmark-only capture-validity metadata recorded before a measured step.
 * Mirrors the `CaptureValidityRecord` fields emitted by the real-device pack.
 */
internal data class BenchmarkCaptureValidity(
    val captureId: String,
    val flow: String,
    val phase: String,
    val expectedForegroundPackage: String,
    val observedForegroundPackage: String,
    val requiredMarkers: List<String>,
    val missingMarkers: List<String>,
    val layoutFingerprintSha256: String,
    val result: String,
    val startedAtEpochMs: Long,
    val evidenceRefs: List<String>,
)

private fun sha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

private fun jsonEscape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

private fun captureValidityJson(validity: BenchmarkCaptureValidity): String {
    val markers = validity.requiredMarkers.joinToString(",") { "\"${jsonEscape(it)}\"" }
    val refs = validity.evidenceRefs.joinToString(",") { "\"${jsonEscape(it)}\"" }
    return "{\"capture_id\":\"${jsonEscape(validity.captureId)}\"," +
        "\"flow\":\"${jsonEscape(validity.flow)}\",\"phase\":\"${jsonEscape(validity.phase)}\"," +
        "\"expected_foreground_package\":\"${jsonEscape(validity.expectedForegroundPackage)}\"," +
        "\"observed_foreground_package\":\"${jsonEscape(validity.observedForegroundPackage)}\"," +
        "\"required_markers\":[$markers],\"layout_fingerprint_sha256\":\"${validity.layoutFingerprintSha256}\"," +
        "\"result\":\"${jsonEscape(validity.result)}\",\"started_at_epoch_ms\":${validity.startedAtEpochMs}," +
        "\"evidence_refs\":[$refs]}"
}

/**
 * Verifies the target app is foregrounded on the exact expected screen/state
 * before a measured benchmark step. Throws (no timing claim recorded) on any
 * mismatch; a valid result logs a capture-validity record with evidence refs.
 */
internal fun MacrobenchmarkScope.verifyCaptureValidity(
    flow: String,
    phase: String,
    requiredMarkers: List<String>,
    expectedPackage: String = TARGET_PACKAGE,
): BenchmarkCaptureValidity {
    val observedPackage = runCatching { device.currentPackageName }.getOrNull().orEmpty()
    val missing = requiredMarkers.filter { marker ->
        device.findObject(By.pkg(expectedPackage).text(marker)) == null &&
            device.findObject(By.pkg(expectedPackage).desc(marker)) == null &&
            device.findObject(By.pkg(expectedPackage).textContains(marker)) == null &&
            device.findObject(By.pkg(expectedPackage).descContains(marker)) == null
    }
    val result = when {
        observedPackage != expectedPackage -> "not_foreground"
        missing.isNotEmpty() -> "wrong_screen"
        else -> "valid"
    }
    val markerState = requiredMarkers.joinToString("|") { "$it=${it !in missing}" }
    val fingerprintSource = "$expectedPackage|$observedPackage|$markerState|" +
        "${device.displayWidth}x${device.displayHeight}"
    val fingerprint = sha256Hex(fingerprintSource)
    val stamp = System.currentTimeMillis()
    val safeFlow = flow.uppercase().replace(Regex("[^A-Z0-9]+"), "-").trim('-')
    val captureId = "BENCH-$safeFlow-${phase.uppercase()}-$stamp"
    val validity = BenchmarkCaptureValidity(
        captureId = captureId,
        flow = flow,
        phase = phase,
        expectedForegroundPackage = expectedPackage,
        observedForegroundPackage = observedPackage,
        requiredMarkers = requiredMarkers.toList(),
        missingMarkers = missing,
        layoutFingerprintSha256 = fingerprint,
        result = result,
        startedAtEpochMs = stamp,
        evidenceRefs = listOf(
            "$CAPTURE_VALIDITY_TAG/$captureId/logcat",
            "layout://$fingerprint",
            "benchmark://$flow/$phase",
        ),
    )
    Log.i(CAPTURE_VALIDITY_TAG, captureValidityJson(validity))
    if (result != "valid") {
        throw AssertionError(
            "Capture validity failed for $flow ($phase): $result; observed=$observedPackage " +
                "expected=$expectedPackage missingMarkers=$missing",
        )
    }
    return validity
}

internal inline fun <T> MacrobenchmarkScope.measureGuardedStep(
    flow: String,
    step: String,
    requiredMarkers: List<String>,
    phase: String = "baseline",
    block: () -> T,
): T {
    verifyCaptureValidity(flow, phase, requiredMarkers)
    return measureStep(flow, step, block)
}

internal fun MacrobenchmarkScope.submitSearchQuery(query: String) {
    val editText = device.wait(
        Until.findObject(By.pkg(TARGET_PACKAGE).clazz("android.widget.EditText")),
        UI_TIMEOUT_MS,
    ) ?: device.wait(Until.findObject(By.clazz("android.widget.EditText")), UI_TIMEOUT_MS)
    if (editText == null) {
        throw AssertionError("Search input EditText was not visible for query commit: $query")
    }
    editText.text = query
    device.pressEnter()
}

internal fun MacrobenchmarkScope.typeUrlAndCommit(url: String) {
    val editText = device.wait(
        Until.findObject(By.pkg(TARGET_PACKAGE).clazz("android.widget.EditText")),
        UI_TIMEOUT_MS,
    ) ?: device.wait(Until.findObject(By.clazz("android.widget.EditText")), UI_TIMEOUT_MS)
    if (editText == null) {
        throw AssertionError("Address input EditText was not visible for URL commit: $url")
    }
    editText.text = url
    device.pressEnter()
    if (!device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("Page options")), 12_000L)) {
        throw AssertionError("URL commit did not reach browser page chrome: $url")
    }
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.openFixturePage(path: String) {
    dismissOnboardingIfPresent()
    openSearchSheet()
    val expectedTitle = when (path) {
        "/page/basic" -> "Oops Fixture basic"
        "/long-scroll-anchors" -> "Long Scroll Anchors"
        "/cross-page-link" -> "Cross Page Link Destination"
        else -> null
    }
    typeUrlAndCommit(fixtureUrl(path))
    if (expectedTitle != null && !waitForFixtureText(expectedTitle, 15_000L)) {
        throw AssertionError("Fixture page did not render expected title '$expectedTitle' for $path")
    }
}

internal fun MacrobenchmarkScope.waitForFixtureText(text: String, timeoutMs: Long = 12_000L): Boolean {
    val found = device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).text(text)), timeoutMs)
    if (found) {
        device.waitForIdle()
    }
    return found
}

internal fun MacrobenchmarkScope.tapFixtureAnchor(text: String) {
    val anchor = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).text(text)), UI_TIMEOUT_MS)
    if (anchor == null) {
        throw AssertionError("Fixture link/anchor was not visible: $text")
    }
    anchor.click()
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.scrollPageDownForFixture() {
    repeat(2) {
        val scrollable = device.findObject(By.pkg(TARGET_PACKAGE).scrollable(true)) ?: return@repeat
        scrollable.setGestureMargin(device.displayWidth / 5)
        scrollable.scroll(Direction.DOWN, 0.8f)
        device.waitForIdle()
    }
}

internal fun MacrobenchmarkScope.pressBackNavigation() {
    device.pressBack()
    device.waitForIdle()
}

/**
 * Broadcasts the benchmark-only stress seeder when this benchmark APK exposes it.
 * Safe no-op for builds without the benchmark-only receiver (e.g. other variants).
 */
internal fun MacrobenchmarkScope.seedBenchmarkStressDatasetIfAvailable() {
    val command = "am broadcast " +
        "-a com.common.oops.benchmark.ACTION_SEED_STRESS_DATASET " +
        "-n $TARGET_PACKAGE/com.common.oops.benchmark.BenchmarkDatasetSeederReceiver " +
        "--ei open_tabs 50 --ei history_entries 1000 --ei archive_items 100 " +
        "--ei downloads 50 --ei port 8765 --es seed oops-stress-50-1000-100-50"
    val output = runCatching { device.executeShellCommand(command) }.getOrNull().orEmpty()
    if (output.contains("Broadcast completed")) {
        Thread.sleep(2_500L)
    }
}

internal fun MacrobenchmarkScope.scrollVisibleListDown(steps: Int = 2) {
    repeat(steps) {
        val scrollable = device.findObject(By.pkg(TARGET_PACKAGE).scrollable(true)) ?: return@repeat
        scrollable.setGestureMargin(device.displayWidth / 5)
        scrollable.scroll(Direction.DOWN, 0.8f)
        device.waitForIdle()
    }
}

internal fun MacrobenchmarkScope.dismissOnboardingIfPresent() {
    val homeMarkers = arrayOf(
        "Settings",
        "Search or enter an address",
        "New tab or search",
    )
    fun findByTextOrDesc(label: String) = device.findObject(By.pkg(TARGET_PACKAGE).text(label))
        ?: device.findObject(By.pkg(TARGET_PACKAGE).desc(label))
    repeat(12) {
        if (homeMarkers.any { marker ->
                device.findObject(By.pkg(TARGET_PACKAGE).desc(marker)) != null ||
                    device.findObject(By.pkg(TARGET_PACKAGE).text(marker)) != null
            } ||
            device.findObject(By.pkg(TARGET_PACKAGE).descContains("Open tabs")) != null
        ) {
            return
        }
        val skipOrLater = findByTextOrDesc("Not now")
            ?: findByTextOrDesc("Maybe later")
            ?: findByTextOrDesc("Skip")
        if (skipOrLater != null) {
            skipOrLater.click()
            device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("New tab or search")), 2_000L)
            device.waitForIdle()
            return
        }
        val advance = findByTextOrDesc("Let me in")
            ?: findByTextOrDesc("Go on")
            ?: findByTextOrDesc("Onward")
            ?: findByTextOrDesc("Get in")
            ?: findByTextOrDesc("Show me")
            ?: findByTextOrDesc("Keep going")
            ?: findByTextOrDesc("Let's go")
            ?: findByTextOrDesc("Next")
        if (advance != null) {
            advance.click()
            device.waitForIdle()
            return@repeat
        }
        device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).text("Let me in")), 500L)?.click()
        device.waitForIdle()
    }
}

internal fun MacrobenchmarkScope.openSearchSheet() {
    dismissOnboardingIfPresent()
    var trigger = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).desc("New tab or search")), 10_000L)
        ?: device.findObject(By.pkg(TARGET_PACKAGE).text("Search or enter an address"))
    if (trigger == null) {
        device.pressBack()
        device.waitForIdle()
        trigger = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).desc("New tab or search")), 5_000L)
            ?: device.findObject(By.pkg(TARGET_PACKAGE).text("Search or enter an address"))
    }
    if (trigger == null) {
        throw AssertionError("Search sheet trigger was not visible")
    }
    trigger.click()
    if (device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).clazz("android.widget.EditText")), UI_TIMEOUT_MS) == null) {
        throw AssertionError("Search sheet EditText did not appear")
    }
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.ensureActiveTab() {
    dismissOnboardingIfPresent()
    if (device.findObject(By.pkg(TARGET_PACKAGE).desc("Page options")) != null ||
        device.findObject(By.pkg(TARGET_PACKAGE).descContains("Open tabs")) != null
    ) {
        return
    }
    openSearchSheet()
    val editText = device.wait(
        Until.findObject(By.pkg(TARGET_PACKAGE).clazz("android.widget.EditText")),
        UI_TIMEOUT_MS,
    )
    editText?.text = "about:blank"
    device.pressEnter()
    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("Page options")), UI_TIMEOUT_MS)
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.openTabSwitcher() {
    dismissOnboardingIfPresent()
    if (device.findObject(By.pkg(TARGET_PACKAGE).desc("Archived tabs")) != null) {
        return
    }
    var tabsButton = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).descContains("Open tabs")), 1_500L)
    if (tabsButton == null && device.findObject(By.pkg(TARGET_PACKAGE).desc("Archived tabs")) == null) {
        device.pressBack()
        tabsButton = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).descContains("Open tabs")), UI_TIMEOUT_MS)
    }
    tabsButton?.click()
    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).desc("Archived tabs")), UI_TIMEOUT_MS)
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.openSettingsRoot() {
    val isSettingsRootVisible = {
        device.findObject(By.pkg(TARGET_PACKAGE).text("Search settings")) != null ||
            device.findObject(By.pkg(TARGET_PACKAGE).text("Privacy")) != null ||
            device.findObject(By.pkg(TARGET_PACKAGE).text("General")) != null ||
            device.findObject(By.pkg(TARGET_PACKAGE).text("About & support")) != null
    }
    if (isSettingsRootVisible()) return

    dismissOnboardingIfPresent()
    repeat(4) {
        if (isSettingsRootVisible() ||
            device.findObject(By.pkg(TARGET_PACKAGE).desc("Settings")) != null ||
            device.findObject(By.pkg(TARGET_PACKAGE).descContains("Open tabs")) != null
        ) {
            return@repeat
        }
        device.pressBack()
        device.waitForIdle()
    }
    if (isSettingsRootVisible()) return

    if (device.findObject(By.pkg(TARGET_PACKAGE).desc("Settings")) == null) {
        openTabSwitcher()
    }
    device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).desc("Settings")), UI_TIMEOUT_MS)?.click()
    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).text("Search settings")), UI_TIMEOUT_MS)
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.scrollUntilTextVisible(text: String, maxSwipes: Int = 6): Boolean {
    var target = device.findObject(By.pkg(TARGET_PACKAGE).text(text))
    var attempts = 0
    while (target == null && attempts < maxSwipes) {
        val width = device.displayWidth
        val height = device.displayHeight
        device.swipe(width / 2, (height * 0.74).toInt(), width / 2, (height * 0.26).toInt(), 20)
        device.waitForIdle()
        target = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).text(text)), 1_200L)
        attempts++
    }
    return target != null
}

internal fun MacrobenchmarkScope.scrollToAndClickText(text: String): Boolean {
    val target = device.findObject(By.pkg(TARGET_PACKAGE).text(text))
        ?: if (scrollUntilTextVisible(text)) {
            device.findObject(By.pkg(TARGET_PACKAGE).text(text))
        } else {
            null
        }
    target?.click()
    device.waitForIdle()
    return target != null
}

internal fun MacrobenchmarkScope.openDownloadsScreen() {
    ensureActiveTab()
    var pageOptions = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).desc("Page options")), 1_500L)
        ?: device.findObject(By.pkg(TARGET_PACKAGE).descContains("Options"))
    if (pageOptions == null) {
        device.pressBack()
        pageOptions = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).desc("Page options")), UI_TIMEOUT_MS)
            ?: device.findObject(By.pkg(TARGET_PACKAGE).descContains("Options"))
    }
    pageOptions?.click()
    val downloadsItem = device.wait(Until.findObject(By.pkg(TARGET_PACKAGE).text("Downloads")), UI_TIMEOUT_MS)
    downloadsItem?.click()
    // Wait for the menu to dismiss and Downloads screen content (Today / No downloads) to appear.
    device.wait(Until.gone(By.pkg(TARGET_PACKAGE).desc("Page options")), UI_TIMEOUT_MS)
    device.waitForIdle()
}
