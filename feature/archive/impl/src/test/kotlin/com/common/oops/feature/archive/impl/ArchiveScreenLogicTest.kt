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
package com.common.oops.feature.archive.impl

import com.common.oops.core.model.browser.TabSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ArchiveScreenLogicTest {

    @Test
    fun `archived favicon urls prefer explicit favicon and fall back to derived default`() {
        val tabs = listOf(
            TabSummary(
                id = "explicit",
                url = "https://explicit.example/page",
                title = "Explicit",
                createdAtEpochMs = 1L,
                lastAccessedAtEpochMs = 2L,
                faviconUrl = "https://explicit.example/custom.ico",
            ),
            TabSummary(
                id = "derived",
                url = "https://derived.example/path?query=1",
                title = "Derived",
                createdAtEpochMs = 3L,
                lastAccessedAtEpochMs = 4L,
                faviconUrl = "   ",
            ),
            TabSummary(
                id = "no-favicon-scheme",
                url = "about:blank",
                title = "Blank",
                createdAtEpochMs = 5L,
                lastAccessedAtEpochMs = 6L,
            ),
        )

        assertThat(archivedFaviconUrls(listOf(ArchiveTimeGroupSection(ArchiveTimeGroup.TODAY, tabs))))
            .containsExactly(
                "https://explicit.example/custom.ico",
                "https://derived.example/favicon.ico",
            )
            .inOrder()
    }
}
