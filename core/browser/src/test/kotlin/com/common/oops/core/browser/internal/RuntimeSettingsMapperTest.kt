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
package com.common.oops.core.browser.internal

import com.common.oops.core.browser.internal.engine.RuntimeSettingsMapper
import com.common.oops.core.model.data.CookieBannerMode
import com.common.oops.core.model.data.DohProtectionLevel
import com.common.oops.core.model.data.UserData
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RuntimeSettingsMapperTest {

    @Test
    fun `mapCookieBannerMode maps all modes to GeckoView CookieBannerMode`() {
        assertThat(RuntimeSettingsMapper.mapCookieBannerMode(CookieBannerMode.DISABLED))
            .isEqualTo(ContentBlocking.CookieBannerMode.COOKIE_BANNER_MODE_DISABLED)
        assertThat(RuntimeSettingsMapper.mapCookieBannerMode(CookieBannerMode.REJECT_ALL))
            .isEqualTo(ContentBlocking.CookieBannerMode.COOKIE_BANNER_MODE_REJECT)
        assertThat(RuntimeSettingsMapper.mapCookieBannerMode(CookieBannerMode.REJECT_OR_ACCEPT))
            .isEqualTo(ContentBlocking.CookieBannerMode.COOKIE_BANNER_MODE_REJECT_OR_ACCEPT)
    }

    @Test
    fun `UserData defaults to REJECT_ALL cookie banner modes and private screenshot blocking disabled`() {
        val defaults = UserData()
        assertThat(defaults.cookieBannerModeNormal).isEqualTo(CookieBannerMode.REJECT_ALL)
        assertThat(defaults.cookieBannerModePrivate).isEqualTo(CookieBannerMode.REJECT_ALL)
        assertThat(defaults.blockPrivateScreenshotsEnabled).isFalse()
    }

    @Test
    fun `mapDohMode maps all levels and applyDohSettings clears TRR uri when OFF or DEFAULT`() {
        assertThat(RuntimeSettingsMapper.mapDohMode(DohProtectionLevel.DEFAULT))
            .isEqualTo(GeckoRuntimeSettings.TRR_MODE_OFF)
        assertThat(RuntimeSettingsMapper.mapDohMode(DohProtectionLevel.INCREASED))
            .isEqualTo(GeckoRuntimeSettings.TRR_MODE_FIRST)
        assertThat(RuntimeSettingsMapper.mapDohMode(DohProtectionLevel.MAX))
            .isEqualTo(GeckoRuntimeSettings.TRR_MODE_ONLY)
        assertThat(RuntimeSettingsMapper.mapDohMode(DohProtectionLevel.OFF))
            .isEqualTo(GeckoRuntimeSettings.TRR_MODE_DISABLED)

        val settings = GeckoRuntimeSettings.Builder().build()

        RuntimeSettingsMapper.applyDohSettings(
            level = DohProtectionLevel.MAX,
            providerUri = "https://dns.example.com/dns-query",
            settings = settings,
        )
        assertThat(settings.trustedRecursiveResolverUri).isEqualTo("https://dns.example.com/dns-query")

        RuntimeSettingsMapper.applyDohSettings(
            level = DohProtectionLevel.OFF,
            providerUri = "https://dns.example.com/dns-query",
            settings = settings,
        )
        assertThat(settings.trustedRecursiveResolverUri).isEmpty()

        RuntimeSettingsMapper.applyDohSettings(
            level = DohProtectionLevel.INCREASED,
            providerUri = "https://dns.example.com/dns-query",
            settings = settings,
        )
        RuntimeSettingsMapper.applyDohSettings(
            level = DohProtectionLevel.DEFAULT,
            providerUri = "https://dns.example.com/dns-query",
            settings = settings,
        )
        assertThat(settings.trustedRecursiveResolverUri).isEmpty()
    }
}
