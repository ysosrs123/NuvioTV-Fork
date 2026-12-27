package com.nuvio.tv.core.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSharePageTest {
    private val film = "http://192.168.1.60:8160/f/aa/film.mkv?e=1&t=2"
    private val list = "http://192.168.1.60:8160/f/aa/play.m3u?e=1&t=2"
    private val filmEncoded = "http%3A%2F%2F192.168.1.60%3A8160%2Ff%2Faa%2Ffilm.mkv%3Fe%3D1%26t%3D2"

    private fun page(shared: SharedFilm = testFilm()) = FilmSharePage.html(shared, testLook, film, list, "abc")
    private fun group(page: String, device: String) = page.substringAfter("data-device=\"$device\"").substringBefore("</section>")
    private fun links(group: String) = Regex("href=\"([^\"]*)\">([^<]*)").findAll(group).map { it.groupValues[2] to it.groupValues[1].replace("&amp;", "&") }.toList()

    @Test fun `iPhone and iPad`() {
        assertEquals(
            listOf(
                "Continue in VLC" to "vlc-x-callback://x-callback-url/stream?url=" + filmEncoded.replace("film.mkv", "play.m3u"),
                "Continue in Infuse" to "infuse://x-callback-url/play?url=$filmEncoded&position=4320&filename=Arrival.mkv",
                "From the beginning in VLC" to "vlc-x-callback://x-callback-url/stream?url=$filmEncoded"
            ), links(group(page(), "ios"))
        )
    }

    @Test fun android() {
        val store = "S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Dorg.videolan.vlc;"
        val address = "intent://192.168.1.60:8160/f/aa/film.mkv?e=1&t=2#Intent;scheme=http;"
        assertEquals(
            listOf(
                "Continue in VLC" to "${address}package=org.videolan.vlc;type=video/*;i.position=4320000;S.title=Arrival;${store}end",
                "From the beginning in VLC" to "${address}package=org.videolan.vlc;type=video/*;b.from_start=true;S.title=Arrival;${store}end",
                "Open in another player" to "${address}type=video/*;i.position=4320000;S.title=Arrival;end"
            ), links(group(page(), "android"))
        )
    }

    @Test fun computer() {
        assertEquals(listOf("Continue in VLC" to "vlc://$list", "From the beginning in VLC" to "vlc://$film"), links(group(page(), "computer")))
    }

    @Test fun `in the first minute there is one VLC button`() {
        assertNull(SharedFilm.startSeconds(59_999))
        assertEquals(60L, SharedFilm.startSeconds(60_000))
        val page = page(testFilm(startSeconds = null))
        listOf("ios", "android", "computer").forEach { device ->
            val names = links(group(page, device)).map { it.first }
            assertEquals(device, 1, names.count { it.contains("VLC") })
            assertEquals("Open in VLC", names.first())
        }
        assertFalse(page.contains("position="))
    }

    @Test fun `the place on the TV is always there, and without a script so is every button`() {
        assertTrue(page().contains("On the TV at 1h 12m"))
        assertFalse(page().contains("<section hidden") || page().contains("display:none\""))
        assertFalse(page().contains("prompt("))
    }

    @Test fun `a title with quotes, ampersand and Arabic stays text`() {
        val title = "\"><script>alert(1)</script>' & وصول;end"
        val page = page(testFilm(title))
        assertFalse(page.contains("<script>alert"))
        assertTrue(page.contains("&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;&#39; &amp; وصول;end</h1>"))
        val android = links(group(page, "android")).first().second
        assertEquals("one end to the link", 1, Regex(";end").findAll(android).count())
        assertTrue(android.contains("%D9%88%D8%B5%D9%88%D9%84%3Bend"))
        assertTrue(links(group(page, "ios"))[1].second.endsWith("%D9%88%D8%B5%D9%88%D9%84%3Bend.mkv"))
    }

    @Test fun `the page takes language and direction from the TV`() {
        val arabic = testLook.copy(words = testWords.copy(htmlAttributes = "lang=\"ar\" dir=\"rtl\"", copied = "\" onclick=\"x"))
        val page = FilmSharePage.html(testFilm(), arabic, film, list, "abc")
        assertTrue(page.startsWith("<!doctype html><html lang=\"ar\" dir=\"rtl\">"))
        assertTrue(page.contains("data-done=\"&quot; onclick=&quot;x\""))
    }

    @Test fun `only pictures from public picture sites are shown`() {
        val open = "https://image.tmdb.org/t/p/w1280/a.jpg"
        assertTrue(page(testFilm().copy(artworkUrl = open)).contains("src=\"$open\""))
        listOf(null, "http://192.168.1.5:8096/Items/1/Images?api_key=k", "https://api.ratingposterdb.com/key/tmdb/a.jpg",
            "https://image.tmdb.org/a.jpg?token=1", "https://user@image.tmdb.org/a.jpg", "not a link").forEach {
            assertNull(it, SharedFilm.publicArtwork(it))
        }
    }

    @Test fun `file endings`() {
        assertEquals("mkv", SharedFilm.extensionOf("Arrival.2016.MKV"))
        assertNull(SharedFilm.extensionOf("Arrival.2016"))
        assertNull(SharedFilm.extensionOf(null))
    }
}
