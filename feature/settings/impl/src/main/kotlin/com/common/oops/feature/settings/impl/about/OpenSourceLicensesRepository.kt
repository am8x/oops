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
package com.common.oops.feature.settings.impl.about

import android.content.Context
import androidx.annotation.RawRes
import androidx.compose.runtime.Immutable
import com.common.oops.core.common.network.Dispatcher
import com.common.oops.core.common.network.OopsDispatchers
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.Library
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
internal data class LicenseLibraryItem(
    val uniqueId: String,
    val name: String,
    val subtitle: String,
)

@Immutable
internal data class OpenSourceLicenseDetail(
    val uniqueId: String,
    val name: String,
    val licenseText: String,
    val description: String = "",
    val website: String = "",
)

internal data class CachedLicensesBundle(
    val items: List<LicenseLibraryItem>,
    val detailsById: Map<String, OpenSourceLicenseDetail>,
)

@Singleton
internal class OpenSourceLicensesRepository internal constructor(
    private val readRawJson: (Int) -> String,
    private val parseBundle: (String) -> CachedLicensesBundle = { json ->
        Libs.Builder().withJson(json).build().toCachedLicensesBundle()
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(OopsDispatchers.IO) ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        @Dispatcher(OopsDispatchers.Default) defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        readRawJson = { resId ->
            context.resources
                .openRawResource(resId)
                .bufferedReader()
                .use { it.readText() }
        },
        ioDispatcher = ioDispatcher,
        defaultDispatcher = defaultDispatcher,
    )

    private val cacheMutex = Mutex()
    private val cacheByResId = ConcurrentHashMap<Int, CachedLicensesBundle>()

    suspend fun getLicenses(@RawRes aboutLibrariesResId: Int): CachedLicensesBundle {
        if (aboutLibrariesResId == 0) {
            return CachedLicensesBundle(items = emptyList(), detailsById = emptyMap())
        }
        cacheByResId[aboutLibrariesResId]?.let { return it }

        return cacheMutex.withLock {
            cacheByResId[aboutLibrariesResId]?.let { return it }
            val json = withContext(ioDispatcher) { readRawJson(aboutLibrariesResId) }
            val bundle = withContext(defaultDispatcher) { parseBundle(json) }
            cacheByResId[aboutLibrariesResId] = bundle
            bundle
        }
    }

    suspend fun getLicenseDetail(
        @RawRes aboutLibrariesResId: Int,
        uniqueId: String,
    ): OpenSourceLicenseDetail? {
        if (aboutLibrariesResId == 0 || uniqueId.isBlank()) return null
        return getLicenses(aboutLibrariesResId).detailsById[uniqueId]
    }
}

internal fun Libs.toCachedLicensesBundle(): CachedLicensesBundle {
    val items = ArrayList<LicenseLibraryItem>(libraries.size)
    val details = HashMap<String, OpenSourceLicenseDetail>(libraries.size)
    for (library in libraries) {
        items += library.toLicenseLibraryItem()
        details[library.uniqueId] = OpenSourceLicenseDetail(
            uniqueId = library.uniqueId,
            name = library.name,
            licenseText = library.resolveFullLicenseText(),
            description = library.description.orEmpty().trim(),
            website = library.website.orEmpty().trim(),
        )
    }
    return CachedLicensesBundle(items = items, detailsById = details)
}

private fun Library.toLicenseLibraryItem(): LicenseLibraryItem {
    val licenseNames = licenses
        .map { it.name.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(", ")
    val version = artifactVersion.orEmpty().trim()
    val subtitle = listOf(licenseNames, version)
        .filter { it.isNotEmpty() }
        .joinToString(", ")
    return LicenseLibraryItem(
        uniqueId = uniqueId,
        name = name,
        subtitle = subtitle,
    )
}

private fun Library.resolveFullLicenseText(): String {
    val licenseTexts = licenses
        .mapNotNull { license ->
            license.licenseContent?.trim()?.takeIf { it.isNotEmpty() }
        }
        .distinct()
    if (licenseTexts.isNotEmpty()) {
        return licenseTexts.joinToString("\n\n---\n\n")
    }
    val fallbackParts = buildList {
        licenses.forEach { license ->
            if (license.name.isNotBlank()) add(license.name.trim())
            license.url?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        }
        website?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    }.distinct()
    return fallbackParts.joinToString("\n")
}
