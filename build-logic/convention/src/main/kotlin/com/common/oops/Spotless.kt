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

import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

internal fun Project.configureSpotlessForAndroid() {
    configureSpotlessCommon()
    extensions.configure<SpotlessExtension> {
        format("xml") {
            target("src/**/*.xml")
            targetExclude("**/build/**/*.xml", "**/assets/**/*.xml")
            licenseHeaderFile(
                isolated.rootProject.projectDirectory.file("spotless/copyright.xml"),
                "(<[^!?])",
            )
        }
    }
}

internal fun Project.configureSpotlessForJvm() {
    configureSpotlessCommon()
}

internal fun Project.configureSpotlessForRootProject() {
    applySpotlessPlugin()
    extensions.configure<SpotlessExtension> {
        format("kts") {
            target("*.gradle.kts")
            licenseHeaderFile(
                isolated.rootProject.projectDirectory.file("spotless/copyright.kts"),
                "(^(?![\\/ ]\\*).*$)",
            )
        }
    }
}

private fun Project.configureSpotlessCommon() {
    applySpotlessPlugin()
    val ktlintVersion = libs.findVersion("ktlint").get().toString()
    extensions.configure<SpotlessExtension> {
        kotlin {
            target("src/**/*.kt")
            targetExclude("**/build/**/*.kt")
            ktlint(ktlintVersion).editorConfigOverride(
                mapOf(
                    "indent_size" to "4",
                    "continuation_indent_size" to "4",
                    "ktlint_standard_function-naming" to "disabled",
                ),
            )
            licenseHeaderFile(isolated.rootProject.projectDirectory.file("spotless/copyright.kt"))
        }
        format("kts") {
            target("*.gradle.kts")
            licenseHeaderFile(
                isolated.rootProject.projectDirectory.file("spotless/copyright.kts"),
                "(^(?![\\/ ]\\*).*$)",
            )
        }
    }
}

private fun Project.applySpotlessPlugin() {
    pluginManager.apply("com.diffplug.spotless")
}
