package com.nuvio.tv.data.trailer

import com.nuvio.tv.data.remote.api.TmdbVideoResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailerRegionsTest {
    private fun video(key: String, lang: String, region: String?, type: String = "Trailer", official: Boolean = true) =
        TmdbVideoResult(iso6391 = lang, iso31661 = region, key = key, site = "YouTube", type = type, official = official)

    private fun ranked(language: String, vararg videos: TmdbVideoResult) =
        rankTmdbVideoCandidates(videos.toList(), language).map { it.key }

    @Test
    fun `the viewer's region is asked first and the other one with it`() {
        assertEquals("es-ES,es-MX", TrailerRegions.asked("es"))
        assertEquals("es-MX,es-ES", TrailerRegions.asked("es-MX"))
        assertEquals("pt-BR,pt-PT", TrailerRegions.asked("pt-BR"))
        assertEquals("zh-TW,zh-CN", TrailerRegions.asked("zh-TW"))
    }

    @Test
    fun `languages with one region and English are asked for as before`() {
        listOf("de", "hi", "en-US", "en-GB").forEach { assertNull(it, TrailerRegions.asked(it)) }
    }

    @Test
    fun `the own region plays first, also as a teaser, and the other region comes before English`() {
        assertEquals(
            listOf("spain", "spainTeaser", "mexico", "english"),
            ranked(
                "es",
                video("english", "en", "US"),
                video("mexico", "es", "MX"),
                video("spainTeaser", "es", "ES", type = "Teaser"),
                video("spain", "es", "ES", official = false)
            )
        )
    }

    @Test
    fun `a title without a trailer for the region gets one from the other`() {
        assertEquals(listOf("mexico"), ranked("es", video("clip", "es", "ES", type = "Clip"), video("mexico", "es", "MX")))
        assertEquals(listOf("spain"), ranked("es-MX", video("spain", "es", "ES")))
    }

    @Test
    fun `the page's list keeps to the own region when that has something to show`() {
        val spain = video("spain", "es", "ES")
        val clip = video("clip", "es", "ES", type = "Clip")
        val mexico = video("mexico", "es", "MX")
        assertEquals(listOf(spain, clip), TrailerRegions.forList(listOf(mexico, spain, clip), "es"))
        assertEquals(listOf(mexico, clip), TrailerRegions.forList(listOf(mexico, clip), "es"))
        assertEquals(listOf(mexico, clip), TrailerRegions.forList(listOf(mexico, clip), "de"))
    }
}
