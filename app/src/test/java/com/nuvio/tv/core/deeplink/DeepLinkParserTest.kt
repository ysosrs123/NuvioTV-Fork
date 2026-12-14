package com.nuvio.tv.core.deeplink

import com.nuvio.tv.domain.deeplink.AppDeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {
    @Test
    fun parsesMetaQueryDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://meta?type=series&id=tt0944947")
        )
    }

    @Test
    fun parsesAddonInstallDeepLink() {
        assertEquals(
            AppDeepLink.AddonInstall("https://addon.example.com/catalog/i/demo/manifest.json"),
            DeepLinkParser.parse("nuvio://addon.example.com/catalog/i/demo/manifest.json")
        )
    }

    @Test
    fun parsesStremioAddonInstallDeepLink() {
        assertEquals(
            AppDeepLink.AddonInstall("https://addon.example.com/catalog/i/demo/manifest.json"),
            DeepLinkParser.parse("stremio://addon.example.com/catalog/i/demo/manifest.json")
        )
    }

    @Test
    fun parsesDirectImdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://series/tt0944947")
        )
    }

    @Test
    fun parsesProviderImdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://imdb/series/tt0944947")
        )
    }

    @Test
    fun parsesProviderTmdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tmdb:1399"),
            DeepLinkParser.parse("nuvio://tmdb/tv/1399")
        )
    }

    @Test
    fun doesNotTreatAuthLinkAsAddonInstall() {
        assertNull(DeepLinkParser.parse("nuvio://auth/trakt?code=abc"))
    }

    @Test
    fun aiKeysLinkOpensTheKeyPage() {
        assertEquals(AppDeepLink.AiKeys, DeepLinkParser.parse("nuvio://ai-keys"))
    }

    @Test
    fun searchLinkOpensSearchWithoutQuery() {
        assertEquals(AppDeepLink.Search(null), DeepLinkParser.parse("nuvio://search"))
        assertEquals(AppDeepLink.Search(null), DeepLinkParser.parse("nuvio://search/"))
    }

    @Test
    fun searchLinkCarriesQuery() {
        assertEquals(AppDeepLink.Search("batman"), DeepLinkParser.parse("nuvio://search?q=batman"))
    }

    @Test
    fun searchLinkDecodesQuery() {
        assertEquals(AppDeepLink.Search("the dark knight"), DeepLinkParser.parse("nuvio://search?q=the+dark+knight"))
        assertEquals(AppDeepLink.Search("am\u00e9lie & co"), DeepLinkParser.parse("nuvio://search?q=am%C3%A9lie%20%26%20co"))
    }

    @Test
    fun searchLinkWithBlankQueryJustOpensSearch() {
        assertEquals(AppDeepLink.Search(null), DeepLinkParser.parse("nuvio://search?q="))
        assertEquals(AppDeepLink.Search(null), DeepLinkParser.parse("nuvio://search?q=%20%20"))
        assertEquals(AppDeepLink.Search(null), DeepLinkParser.parse("nuvio://search?q=+"))
    }

    @Test
    fun searchLinkTrimsVeryLongQuery() {
        val parsed = DeepLinkParser.parse("nuvio://search?q=" + "a".repeat(5000)) as AppDeepLink.Search
        assertEquals(200, parsed.query?.length)
    }

    @Test
    fun existingHostsAreUnchangedBySearchLink() {
        assertEquals(AppDeepLink.AiKeys, DeepLinkParser.parse("nuvio://ai-keys"))
        assertEquals(
            AppDeepLink.Meta(type = "movie", id = "tt0111161"),
            DeepLinkParser.parse("nuvio://movie/tt0111161")
        )
        assertNull(DeepLinkParser.parse("nuvio://auth/trakt?code=abc"))
    }

    @Test
    fun doesNotTreatNonHostStremioLinkAsAddonInstall() {
        assertNull(DeepLinkParser.parse("stremio://detail/series/tt0944947"))
    }
}
