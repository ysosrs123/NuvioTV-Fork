package com.nuvio.tv.core.logging

import com.nuvio.tv.data.repository.ReportText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvLinkShapesTest {
    private val host = "http://tv.example.org:8080"

    @Test
    fun `the login in a panel's path is masked, host and file type stay`() {
        mapOf(
            "$host/live/fakeuser/fakepass/12.ts" to "$host/live/REDACTED/REDACTED/12.ts",
            "$host/live/fakeuser/fakepass/12" to "$host/live/REDACTED/REDACTED/12",
            "$host/LIVE/fakeuser/fakepass/12.m3u8" to "$host/LIVE/REDACTED/REDACTED/12.m3u8",
            "$host/movie/fakeuser/fakepass/7.mkv" to "$host/movie/REDACTED/REDACTED/7.mkv",
            "$host/series/fakeuser/fakepass/8.mp4" to "$host/series/REDACTED/REDACTED/8.mp4",
            "$host/timeshift/fakeuser/fakepass/60/2026-12-24:20-00/12.ts" to "$host/timeshift/REDACTED/REDACTED/60/2026-12-24:20-00/12.ts",
            "$host/fakeuser/fakepass/12.ts" to "$host/REDACTED/REDACTED/12.ts",
            "$host/fakeuser/123456/12.m3u8" to "$host/REDACTED/REDACTED/12.m3u8"
        ).forEach { (link, expected) -> assertEquals(expected, link.redactedUrlForLog()) }
    }

    @Test
    fun `user name, password and MAC in a query are masked`() {
        mapOf(
            "$host/get.php?username=fakeuser&password=fakepass&type=m3u_plus&output=ts" to
                "$host/get.php?username=REDACTED&password=REDACTED&type=m3u_plus&output=ts",
            "$host/player_api.php?username=fakeuser&password=fakepass&action=get_live_streams" to
                "$host/player_api.php?username=REDACTED&password=REDACTED&action=get_live_streams",
            "$host/play/live.php?mac=00:1A:79:12:34:56&stream=12&extension=ts&play_token=ab12" to
                "$host/play/live.php?mac=REDACTED&stream=12&extension=ts&play_token=REDACTED",
            "$host/portal.php?type=itv&mac=00%3A1A%3A79%3A12%3A34%3A56" to "$host/portal.php?type=itv&mac=REDACTED",
            "$host/c/00:1A:79:12:34:56/index.html" to "$host/c/REDACTED/index.html"
        ).forEach { (link, expected) -> assertEquals(expected, link.redactedUrlForLog()) }
    }

    @Test
    fun `ordinary links of add-ons and services stay readable`() {
        listOf(
            "https://v3-cinemeta.strem.io/meta/series/tt0944947:1:2.json",
            "https://addon.example.com/catalog/movie/top/skip=20.json",
            "https://addon.example.com/stream/movie/tt0111161.json",
            "https://addon.example.com/play/series/tt0944947/1/2.mkv",
            "https://addon.example.com/series/kitsu%3A48239/1/2",
            "https://addon.example.com/play/series/1399/1/2.mkv",
            "https://addon.example.com/series/breaking-bad/1/2",
            "https://addon.example.com/series/tvdb/121361/1.json",
            "https://addon.example.com/movie/27205/en/1.json",
            "https://files.example.com/movie/2020/12/34.mkv",
            "https://cdn.example.com/live/channel/index.m3u8",
            "http://192.168.1.10:32400/library/metadata/123",
            "http://plex.example.org:32400/library/metadata/123",
            "http://jelly.example.org:8096/videos/abc/42",
            "http://addon.example.org:7000/v1/items/42",
            "http://cdn.example.org/dl/abc/42",
            "http://127.0.0.1:8090/show/abc/1",
            "http://localhost:8090/show/abc/1",
            "http://nas:8090/abc/def/1",
            "http://192.168.1.10:8080/abc/def/1",
            "https://api.example.com/find?q=Some%20Film%20%26%20More&next=https%3A%2F%2Ffiles.example.com%2Fa%2Fb.mkv",
            "https://files.example.com/movie/Film.2160p.mkv",
            "https://files.example.com/movie/Some.Film.2020.1080p/CD1/film.mkv",
            "https://api.themoviedb.org/3/movie/550/credits",
            "https://api.example.com/v1/items/42",
            "https://download.example.com/dld/file/12345678",
            "https://cdn.example.com/d/42/1999",
            "https://cdn.example.com/dl/42/1234.mkv",
            "https://cdn.example.com/hls/720p/12.ts",
            "https://cdn.example.com/video/1080/3.ts",
            "https://cdn.example.com/hls/master.m3u8",
            "http://127.0.0.1:11470/a1b2c3d4/0"
        ).forEach { assertEquals(it, it.redactedUrlForLog()) }
    }

    @Test
    fun `a masked link inside a line is masked again without a change`() {
        val line = "failed $host/live/fakeuser/fakepass/12.ts (then https://api.example.com/v1/items/42)."
        val once = line.redactLinksForLog()
        assertEquals("failed $host/live/REDACTED/REDACTED/12.ts (then https://api.example.com/v1/items/42).", once)
        assertEquals(once, once.redactLinksForLog())
    }

    @Test
    fun `the short form without an ending is masked for a server that can be a provider's`() {
        assertEquals("$host/REDACTED/REDACTED/12", "$host/fakeuser/fakepass/12".redactedUrlForLog())
        assertEquals("http://tv.example.org/REDACTED/REDACTED/12", "http://tv.example.org/fakeuser/fakepass/12".redactedUrlForLog())
        assertEquals("https://tv.example.org:8443/REDACTED/REDACTED/12", "https://tv.example.org:8443/fakeuser/fakepass/12".redactedUrlForLog())
        assertEquals("http://203.0.113.7:8080/REDACTED/REDACTED/12", "http://203.0.113.7:8080/fakeuser/fakepass/12".redactedUrlForLog())
    }

    @Test
    fun `a link inside another link is masked, percent-encoded or not`() {
        assertEquals(
            "http://127.0.0.1:8888/proxy/hls?d=http://tv.example.org/live/REDACTED/REDACTED/12.ts&h=1",
            "http://127.0.0.1:8888/proxy/hls?d=http://tv.example.org/live/fakeuser/fakepass/12.ts&h=1".redactedUrlForLog()
        )
        assertEquals(
            "http://127.0.0.1:8888/http://tv.example.org/REDACTED/REDACTED/12.ts",
            "http://127.0.0.1:8888/http://tv.example.org/fakeuser/fakepass/12.ts".redactedUrlForLog()
        )
        assertEquals(
            "http://127.0.0.1:8888/p?d=http%3A%2F%2Ftv.example.org%2Flive%2FREDACTED%2FREDACTED%2F12.ts",
            "http://127.0.0.1:8888/p?d=http%3A%2F%2Ftv.example.org%2Flive%2Ffakeuser%2Ffakepass%2F12.ts".redactedUrlForLog()
        )
        listOf(
            "http://127.0.0.1:8888/p?d=http%3a%2f%2ftv.example.org%2fget.php%3fusername%3dfakeuser%26password%3dfakepass",
            "http://127.0.0.1:8888/p?d=get.php%3Fusername%3Dfakeuser%26password%3Dfakepass",
            "http://127.0.0.1:8888/p?d=username%3Dfakeuser%26password%3Dfakepass",
            "http://127.0.0.1:8888/p?d=http%253A%252F%252Ftv.example.org%252Flive%252Ffakeuser%252Ffakepass%252F12.ts",
            "http://127.0.0.1:8888/p/http%3A%2F%2Ftv.example.org%2Flive%2Ffakeuser%2Ffakepass%2F12.ts/x",
            "http://127.0.0.1:8888/p?d=http%3A%2F%2Ftv.example.org%2Flive%2Ffakeuser%2Ffakepass%2F12.ts%2"
        ).forEach { link ->
            val shown = link.redactedUrlForLog()
            assertFalse(shown, "fakeuser" in shown || "fakepass" in shown)
            assertEquals(shown, shown.redactedUrlForLog())
        }
    }

    @Test
    fun `a user name that looks like a title id is still masked on a channel`() {
        assertEquals("$host/live/REDACTED/REDACTED/12.ts", "$host/live/tt0944947/fakepass/12.ts".redactedUrlForLog())
        assertEquals("$host/movie/REDACTED/REDACTED/7.mkv", "$host/movie/tt12fake/fakepass/7.mkv".redactedUrlForLog())
    }

    @Test
    fun `a portal's MAC is masked wherever a link has it`() {
        mapOf(
            "$host/x?stb_mac=00:1A:79:12:34:56&n=1" to "$host/x?stb_mac=REDACTED&n=1",
            "$host/c/00:1A:79:12:34:56.ts" to "$host/c/REDACTED.ts",
            "$host/c/00%3A1A%3A79%3A12%3A34%3A56.ts" to "$host/c/REDACTED.ts",
            "$host/c/00-1A-79-12-34-56/" to "$host/c/REDACTED/"
        ).forEach { (link, expected) -> assertEquals(expected, link.redactedUrlForLog()) }
        val metrics = "$host/x?metrics=%7B%22mac%22%3A%2200%3A1A%3A79%3A12%3A34%3A56%22%2C%22sn%22%3A%22FAKESERIAL%22%7D&n=1".redactedUrlForLog()
        assertFalse(metrics, "79" in metrics || "FAKESERIAL" in metrics)
        assertTrue(metrics, metrics.endsWith("&n=1"))
    }

    @Test
    fun `small variations of a login link are masked`() {
        mapOf(
            "$host//live//fakeuser/fakepass/12.ts" to "$host//live//REDACTED/REDACTED/12.ts",
            "$host/fakeuser/fakepass/12.ts/" to "$host/REDACTED/REDACTED/12.ts/",
            "$host/fakeuser/fakepass/12.ts|User-Agent=Player/5.0" to "$host/REDACTED/REDACTED/12.ts|User-Agent=Player/5.0",
            "$host/movie/fakeuser/fakepass/7.mkv|User-Agent=Player" to "$host/movie/REDACTED/REDACTED/7.mkv|User-Agent=Player",
            "$host/live/fakeuser/fakepass" to "$host/live/REDACTED/REDACTED",
            "$host/live/fakeuser/fakepass/" to "$host/live/REDACTED/REDACTED/"
        ).forEach { (link, expected) -> assertEquals(expected, link.redactedUrlForLog()) }
    }

    @Test
    fun `a link in JSON with escaped slashes is masked`() {
        assertEquals(
            """{"url":"http:\/\/tv.example.org\/live\/REDACTED\/REDACTED\/12.ts","n":1}""",
            """{"url":"http:\/\/tv.example.org\/live\/fakeuser\/fakepass\/12.ts","n":1}""".redactLinksForLog()
        )
    }

    @Test
    fun `a report hides every login the log hides`() {
        val links = listOf(
            "/live/fakeuser/fakepass/12.ts", "/movie/fakeuser/fakepass/7.mkv", "/series/fakeuser/fakepass/8.mp4",
            "/timeshift/fakeuser/fakepass/60/2026-12-24:20-00/12.ts", "/fakeuser/fakepass/12.ts",
            "/get.php?username=fakeuser&password=fakepass", "/play/live.php?user=fakeuser&pass=fakepass&play_token=fakepass"
        )
        links.forEach { path ->
            listOf((host + path).redactLinksForLog(), ReportText.redact(host + path), ReportText.redact("open $path failed")).forEach { shown ->
                assertFalse(shown, "fakeuser" in shown || "fakepass" in shown)
            }
        }
    }

    @Test
    fun `very long lines stay fast`() {
        val lines = listOf(
            "$host/live/" + "a".repeat(400_000) + "/b/12.ts",
            "$host" + "/live".repeat(80_000),
            "$host" + "/movie/tt1".repeat(40_000),
            "$host/" + "12.".repeat(130_000),
            "$host/x?" + "username=".repeat(45_000),
            "$host/x?" + "&user".repeat(80_000),
            "$host/live/fakeuser/fakepass/12.ts ".repeat(8_000),
            "$host/" + "00:1A:79:".repeat(45_000),
            "$host/live/tt" + "1".repeat(200_000) + "\u0085/b/12.ts",
            "$host/x" + "?d=http://a.example/x".repeat(20_000),
            "$host/x" + "/http://a.example".repeat(20_000),
            "$host/x?d=" + "%2Flive%2Fa%2Fb".repeat(25_000),
            "$host/x?d=" + "%25".repeat(130_000) + "3A",
            "$host/" + "/".repeat(400_000),
            "http:\\/\\/a.example" + "\\/live".repeat(60_000)
        )
        lines.forEach { line ->
            val start = System.nanoTime()
            line.redactLinksForLog()
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("${line.take(40)} took $ms ms", ms < 1_000)
        }
    }
}
