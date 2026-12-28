package com.nuvio.tv.core.share

import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.domain.model.AuthState
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FilmShareServerTest {
    private val source = MockWebServer()
    private val origin = CountedOrigin()
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false).readTimeout(10, TimeUnit.SECONDS).build()
    private val logged = CopyOnWriteArrayList<String>()
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    private val file = ByteArray(100_000) { (it % 251).toByte() }
    private val home = SharedFile("tt1", null, null, "film.mkv", null)

    /** What the source does with a path, instead of handing out [file]. */
    private val special = ConcurrentHashMap<String, () -> MockResponse>()
    @Volatile private var now = 5_000_000L
    @Volatile private var atHome = true
    @Volatile private var playing: NowPlaying? = null
    private var server: FilmShareServer? = null
    private val ends = AtomicInteger()

    @Before fun setUp() {
        source.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                special[request.path]?.let { return it() }
                val range = request.getHeader("Range")?.removePrefix("bytes=")
                    ?: return MockResponse().setBody(Buffer().write(file)).addHeader("Accept-Ranges", "bytes")
                val first = range.substringBefore('-').toInt()
                if (first >= file.size) return MockResponse().setResponseCode(416).addHeader("Content-Range", "bytes */${file.size}")
                val last = range.substringAfter('-').toIntOrNull() ?: (file.size - 1)
                return MockResponse().setResponseCode(206).setBody(Buffer().write(file, first, last - first + 1))
                    .addHeader("Content-Range", "bytes $first-$last/${file.size}").addHeader("Accept-Ranges", "bytes")
            }
        }
        source.start()
        play("/secret/film.mkv")
    }

    @After fun tearDown() {
        server?.stop()
        source.shutdown()
    }

    private fun play(path: String, of: SharedFile = home) {
        playing = NowPlaying(of, ShareSource(source.url(path).toString(), mapOf("X-Token" to "its-token", "range" to "bytes=5-6")))
    }

    private fun start(
        film: SharedFilm = testFilm(), life: Long = FilmShareServer.lifeMillis(film.durationMillis, false), stallCheck: Long = 15_000
    ): FilmShareServer {
        val address = FollowedFilm(requireNotNull(playing), film.insideBox) { playing }
        client.connectionPool.evictAll()
        return requireNotNull(
            FilmShareServer.start("127.0.0.1", film, testLook, address, origin, life, { now }, { logged += it }, firstPort = 18260, onHomeNetwork = { atHome }, stallCheckMillis = stallCheck)
        ).also { server = it; it.onEnd = { ends.incrementAndGet() } }
    }

    private fun get(url: String, range: String? = null, accept: String = "*/*", method: String = "GET"): Response =
        client.newCall(Request.Builder().url(url).header("Accept", accept).method(method, null).apply { range?.let { header("Range", it) } }.build()).execute()

    private fun browse(url: String): Response = get(url, accept = "text/html,application/xhtml+xml")
    private fun Response.text(): String = use { requireNotNull(it.body).string() }
    private fun code(response: Response): Int = response.use { it.code }
    private fun filmLink(share: FilmShareServer): String = get("http://" + share.shortAddress).text().lines().first { it.startsWith("http") }

    /** Endless film data that comes slowly, so a reader stays open. */
    private fun slow() = MockResponse().setBody(Buffer().write(ByteArray(4_000_000))).throttleBody(20_000, 50, TimeUnit.MILLISECONDS)

    private fun reader(link: String): Response = get(link).also { requireNotNull(it.body).source().readByte() }

    private fun assertNothingHeld(share: FilmShareServer) {
        waitUntil("all transfers given back") { share.openTransfers == 0 && origin.opened.get() == origin.closed.get() }
    }

    @Test fun `a range is passed on with the film's headers and nothing else`() {
        val share = start()
        get(filmLink(share), "bytes=10-14").use {
            assertEquals(206, it.code)
            assertEquals("bytes 10-14/100000", it.header("Content-Range"))
            assertEquals("5", it.header("Content-Length"))
            assertTrue(file.copyOfRange(10, 15).contentEquals(requireNotNull(it.body).bytes()))
        }
        assertEquals("bytes=10-14", seen.last().getHeader("Range"))
        assertEquals("its-token", seen.last().getHeader("X-Token"))
        assertEquals("identity", seen.last().getHeader("Accept-Encoding"))
        assertNothingHeld(share)
    }

    @Test fun `an open range runs to the end and no range is the whole film`() {
        val link = filmLink(start())
        get(link, "bytes=99990-").use { assertEquals(206, it.code); assertEquals(10, requireNotNull(it.body).bytes().size) }
        get(link).use { assertEquals(200, it.code); assertTrue(file.contentEquals(requireNotNull(it.body).bytes())) }
        assertNull("the film's own Range is dropped", seen.last().getHeader("Range"))
    }

    @Test fun `head says the length and sends nothing`() {
        val share = start()
        get(filmLink(share), method = "HEAD").use {
            assertEquals(200, it.code)
            assertEquals("100000", it.header("Content-Length"))
            assertEquals(0, requireNotNull(it.body).bytes().size)
        }
        assertNothingHeld(share)
        assertEquals(405, code(client.newCall(Request.Builder().url(filmLink(share)).delete().build()).execute()))
    }

    @Test fun `past the end is 416 with the size`() {
        val share = start()
        get(filmLink(share), "bytes=100000-").use {
            assertEquals(416, it.code)
            assertEquals("bytes */100000", it.header("Content-Range"))
        }
        assertNothingHeld(share)
    }

    private val playlist = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6,\nhttps://secret.example/part1.ts?token=abc\n".toByteArray()

    private fun partOf(body: ByteArray, range: String?, type: String): MockResponse {
        val asked = range?.removePrefix("bytes=") ?: return MockResponse().setBody(Buffer().write(body)).addHeader("Content-Type", type)
        val first = asked.substringBefore('-').toInt()
        val last = minOf(asked.substringAfter('-').toIntOrNull() ?: (body.size - 1), body.size - 1)
        return MockResponse().setResponseCode(206).setBody(Buffer().write(body, first, last - first + 1))
            .addHeader("Content-Type", type).addHeader("Content-Range", "bytes $first-$last/${body.size}")
    }

    @Test fun `a playlist under a film's name and type never gets out`() {
        val pages = listOf(playlist, "\uFEFF \n#extm3u".toByteArray(), "<?xml version=\"1.0\"?><MPD>https://secret.example</MPD>".toByteArray(),
            "<SmoothStreamingMedia>secret</SmoothStreamingMedia>".toByteArray(), "{\"url\":\"https://secret.example\"}".toByteArray())
        for (body in pages) for (range in listOf(null, "bytes=0-", "bytes=0-1", "bytes=10-20")) {
            server?.stop()
            special["/secret/film.mkv"] = { partOf(body, seen.last().getHeader("Range"), "video/x-matroska") }
            val share = start()
            get(filmLink(share), range).use {
                assertEquals("$range", 503, it.code)
                val text = requireNotNull(it.body).string()
                assertFalse(text.contains("secret") || text.contains("EXT"))
            }
            assertFalse(share.use.value.refused)
            assertNothingHeld(share)
        }
    }

    @Test fun `a playlist's own type or a packed answer is refused too`() {
        val share = start()
        val link = filmLink(share)
        for (type in listOf("application/vnd.apple.mpegurl", "audio/x-mpegURL", "application/dash+xml", "application/vnd.ms-sstr+xml", "text/html; charset=utf-8")) {
            special["/secret/film.mkv"] = { MockResponse().setBody(Buffer().write(file)).addHeader("Content-Type", type) }
            assertEquals(type, 503, code(get(link)))
        }
        special["/secret/film.mkv"] = { MockResponse().setBody(Buffer().write(file)).addHeader("Content-Encoding", "gzip") }
        assertEquals(503, code(get(link)))
        special.clear()
        assertEquals(206, code(get(link, "bytes=0-9")))
    }

    @Test fun `a Blu-ray stream file that starts like text is still a film`() {
        for (first in listOf("<", "{", "[", "\n<", "#EXT")) {
            server?.stop()
            val film = file.copyOf().also { first.toByteArray().copyInto(it) }
            special["/secret/film.mkv"] = { partOf(film, seen.last().getHeader("Range"), "video/mp2t") }
            val link = filmLink(start())
            get(link, "bytes=0-").use { assertEquals(first, 206, it.code); assertTrue(film.contentEquals(requireNotNull(it.body).bytes())) }
        }
    }

    @Test fun `an odd encoding that packs nothing is let through`() {
        val link = filmLink(start())
        for ((encoding, code) in listOf("binary" to 200, "none" to 200, "identity" to 200, "" to 200, "GZIP" to 503, "br" to 503, "identity, zstd" to 503)) {
            special["/secret/film.mkv"] = { MockResponse().setBody(Buffer().write(file)).addHeader("Content-Encoding", encoding) }
            assertEquals(encoding, code, code(get(link)))
        }
    }

    @Test fun `a refusal of the look at the start is shown too`() {
        special["/secret/film.mkv"] = {
            if (seen.last().getHeader("Range") == "bytes=0-1023") MockResponse().setResponseCode(429)
            else partOf(file, seen.last().getHeader("Range"), "video/x-matroska")
        }
        val share = start()
        assertEquals(503, code(get(filmLink(share), "bytes=5000-5009")))
        assertTrue(share.use.value.refused)
        assertNothingHeld(share)
    }

    @Test fun `moving the end keeps the links and stops at six hours`() {
        val hour = 3_600_000L
        val share = start(life = hour)
        val link = filmLink(share)
        assertFalse(share.inUse())
        assertEquals(206, code(get(link, "bytes=0-999")))
        assertTrue(share.inUse())
        share.lastAtLeast(hour / 2)
        assertTrue("never earlier", share.lastsFor(hour))
        share.lastAtLeast(9 * hour)
        assertTrue(share.lastsFor(6 * hour))
        assertFalse(share.lastsFor(6 * hour + 1))
        repeat(35) {
            now += 10 * 60_000L
            assertEquals(206, code(get(link, "bytes=0-999")))
        }
        now += 10 * 60_000L
        assertEquals(403, code(get(link)))
        assertTrue(share.ended)
        assertFalse(share.inUse())
    }

    @Test fun `the start is looked at once, also when a device begins in the middle`() {
        val share = start()
        val link = filmLink(share)
        get(link, "bytes=5000-5009").use { assertTrue(file.copyOfRange(5000, 5010).contentEquals(requireNotNull(it.body).bytes())) }
        assertEquals(listOf("bytes=5000-5009", "bytes=0-1023", "bytes=5000-5009"), seen.map { it.getHeader("Range") })
        seen.clear()
        assertEquals(206, code(get(link, "bytes=7000-7009")))
        assertEquals(listOf("bytes=7000-7009"), seen.map { it.getHeader("Range") })
        assertNothingHeld(share)
    }

    @Test fun `a phone that stops reading loses its transfer after two minutes`() {
        special["/secret/film.mkv"] = { MockResponse().setBody(Buffer().write(ByteArray(40_000_000))) }
        val share = start(stallCheck = 50)
        val open = reader(filmLink(share))
        Thread.sleep(500)
        assertEquals(1, share.openTransfers)
        now += FilmShareServer.STALLED_MILLIS + 1
        assertNothingHeld(share)
        assertFalse("the share itself goes on", share.ended)
        assertTrue(runCatching { requireNotNull(open.body).bytes() }.isFailure)
        assertEquals(200, code(browse(share.pageUrl)))
    }

    @Test fun `a request under another host name is refused and costs no try`() {
        val share = start()
        repeat(6) {
            val request = Request.Builder().url("http://" + share.shortAddress.substringBefore("/w/") + "/w/AAAAA1").header("Host", "evil.example").build()
            assertEquals(403, code(client.newCall(request).execute()))
        }
        assertEquals(200, code(get("http://" + share.shortAddress)))
        val bare = Request.Builder().url("http://" + share.shortAddress).header("Host", "127.0.0.1").build()
        assertEquals("some players leave the port out", 200, code(client.newCall(bare).execute()))
    }

    @Test fun `a source without a length still plays`() {
        special["/secret/film.mkv"] = { MockResponse().setChunkedBody(Buffer().write(file), 1000) }
        val share = start()
        get(filmLink(share)).use {
            assertNull(it.header("Content-Length"))
            assertTrue(file.contentEquals(requireNotNull(it.body).bytes()))
        }
        assertEquals(405, code(get(filmLink(share), method = "HEAD")))
        assertNothingHeld(share)
    }

    @Test fun `two readers get the film at once`() {
        special["/secret/film.mkv"] = ::slow
        val link = filmLink(start())
        val share = requireNotNull(server)
        val first = reader(link)
        val second = reader(link)
        assertEquals(2, share.openTransfers)
        assertEquals("one device with two transfers", 1, share.use.value.watching)
        first.close()
        second.close()
        assertNothingHeld(share)
    }

    @Test fun `with four readers the page still opens and a fifth is told to wait`() {
        special["/secret/film.mkv"] = ::slow
        val share = start()
        val link = filmLink(share)
        val readers = List(4) { reader(link) }
        assertEquals(200, code(browse(share.pageUrl)))
        get(link).use {
            assertEquals(503, it.code)
            assertEquals("15", it.header("Retry-After"))
        }
        assertEquals(4, share.openTransfers)
        assertTrue(logged.any { it == "transfers at once 4" })
        assertTrue(logged.any { it.startsWith("transfer turned away, 1 ") })
        readers.first().close()
        waitUntil("a free place") { share.openTransfers == 3 }
        reader(link).close()
        readers.forEach { it.close() }
        assertNothingHeld(share)
    }

    @Test fun `a renewed link is taken after 403`() {
        val share = start()
        val link = filmLink(share)
        special["/secret/film.mkv"] = { play("/secret/new/film.mkv"); MockResponse().setResponseCode(403).setBody("run out") }
        get(link, "bytes=0-999").use { assertEquals(206, it.code); assertEquals(1000, requireNotNull(it.body).bytes().size) }
        assertEquals(listOf("/secret/film.mkv", "/secret/new/film.mkv"), seen.map { it.path })
        assertNothingHeld(share)
    }

    @Test fun `a link that stays run out is asked for once and hidden from the device`() {
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(403).setBody("secret server page") }
        val share = start()
        get(filmLink(share)).use {
            assertEquals(503, it.code)
            assertFalse(requireNotNull(it.body).string().contains("secret"))
        }
        assertEquals(1, seen.size)
        assertFalse(share.ended)
        assertNothingHeld(share)
    }

    @Test fun `a source that is gone is a plain refusal`() {
        val share = start()
        val link = filmLink(share)
        source.shutdown()
        assertEquals(503, code(get(link)))
        assertFalse(share.ended)
        assertNothingHeld(share)
    }

    @Test fun `a source that breaks off never looks finished`() {
        special["/secret/film.mkv"] = { MockResponse().setBody(Buffer().write(file)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
        val share = start()
        val read = runCatching { get(filmLink(share)).use { requireNotNull(it.body).bytes() } }
        assertTrue(read.exceptionOrNull() is IOException)
        assertNothingHeld(share)
    }

    @Test fun `the next episode or another file is never handed to the phone`() {
        val episode = home.copy(titleId = "tt1:1:1", season = 1, episode = 1)
        play("/secret/film.mkv", episode)
        val link = filmLink(start())
        play("/secret/next.mkv", episode.copy(titleId = "tt1:1:2", episode = 2))
        assertEquals(206, code(get(link, "bytes=0-9")))
        play("/secret/other.mkv", episode.copy(name = "other.mkv"))
        assertEquals(206, code(get(link, "bytes=0-9")))
        assertEquals(setOf("/secret/film.mkv"), seen.map { it.path }.toSet())
    }

    @Test fun `a new address with another total size is dropped for the old one`() {
        val share = start()
        val link = filmLink(share)
        assertEquals(206, code(get(link, "bytes=0-9")))
        special["/secret/new/film.mkv"] = {
            MockResponse().setResponseCode(206).setBody("0123456789").addHeader("Content-Range", "bytes 0-9/777")
        }
        play("/secret/new/film.mkv")
        get(link, "bytes=0-9").use {
            assertEquals("bytes 0-9/100000", it.header("Content-Range"))
            assertTrue(file.copyOf(10).contentEquals(requireNotNull(it.body).bytes()))
        }
        assertEquals("/secret/film.mkv", seen.last().path)
        seen.clear()
        assertEquals(206, code(get(link, "bytes=0-9")))
        assertEquals("not tried again", listOf("/secret/film.mkv"), seen.map { it.path })
        assertNothingHeld(share)
    }

    @Test fun `a film inside the box ends when the player goes on to something else`() {
        special["/secret/film.mkv"] = ::slow
        val share = start(testFilm(insideBox = true))
        val link = filmLink(share)
        val open = reader(link)
        share.recheckFilm()
        assertFalse(share.ended)
        play("/secret/next.mkv", home.copy(titleId = "tt2"))
        share.recheckFilm()
        assertTrue(share.ended)
        assertTrue(runCatching { requireNotNull(open.body).bytes() }.isFailure)
        assertEquals(403, code(get(link)))
        assertNothingHeld(share)
    }

    @Test fun `every transfer is counted once, moved with a redirect and refused on 429`() {
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(302).addHeader("Location", "/moved/film.mkv") }
        val share = start()
        val link = filmLink(share)
        assertEquals(206, code(get(link, "bytes=0-999")))
        assertEquals(1, origin.opened.get())
        assertTrue(origin.moves.single().endsWith("/moved/film.mkv"))
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(429) }
        assertEquals(503, code(get(link)))
        assertEquals(1, origin.refused.get())
        assertTrue(share.use.value.refused)
        special.clear()
        assertEquals(206, code(get(link, "bytes=0-9")))
        assertFalse(share.use.value.refused)
        assertNothingHeld(share)
    }

    @Test fun `a server fault isn't called a second connection`() {
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(503) }
        val share = start()
        val link = filmLink(share)
        assertEquals(503, code(get(link)))
        assertFalse(share.use.value.refused)
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(503).addHeader("Retry-After", "5") }
        assertEquals(503, code(get(link)))
        assertTrue(share.use.value.refused)
        assertNothingHeld(share)
    }

    @Test fun `head for the page or the playlist closes its connection`() {
        val share = start()
        listOf(share.pageUrl, "http://" + share.shortAddress).forEach { address ->
            get(address, method = "HEAD").use {
                assertEquals(200, it.code)
                assertEquals("close", it.header("Connection"))
            }
            assertEquals(200, code(get(address)))
        }
    }

    @Test fun `the short address leads a browser to the page and a player to the film`() {
        val share = start()
        browse("http://" + share.shortAddress).use {
            assertEquals(303, it.code)
            assertEquals(share.pageUrl, it.header("Location"))
        }
        val playlist = get("http://" + share.shortAddress.replace(Regex("[A-Z0-9]{6}$")) { it.value.lowercase() }).text()
        assertTrue(playlist.startsWith("#EXTM3U\n#EXTINF:-1,Arrival\n#EXTVLCOPT:start-time=4320\nhttp://127.0.0.1:"))
        assertFalse(playlist.contains("secret"))
    }

    @Test fun `a title can't add lines to the playlist`() {
        val share = start(testFilm("One\r\n#EXTVLCOPT:sout=file\nTwo", startSeconds = null))
        val lines = get("http://" + share.shortAddress).text().trim().lines()
        assertEquals(3, lines.size)
        assertFalse(lines.any { it.startsWith("#EXTVLCOPT") })
    }

    private fun picked(path: String, renew: () -> ShareSource? = { null }) = PickedCopy(ShareSource(source.url(path).toString(), emptyMap()), renew = renew)

    /** Answers any range out of [bytes], as the source does with [file]. */
    private fun answerWith(bytes: ByteArray): () -> MockResponse = {
        val range = seen.last().getHeader("Range")?.removePrefix("bytes=") ?: "0-"
        val first = range.substringBefore('-').toInt()
        val last = minOf(range.substringAfter('-').toIntOrNull() ?: Int.MAX_VALUE, bytes.size - 1)
        MockResponse().setResponseCode(206).setBody(Buffer().write(bytes, first, last - first + 1)).addHeader("Content-Range", "bytes $first-$last/${bytes.size}")
    }

    @Test fun `a smaller copy goes out under the same addresses, and a device on the old one keeps it`() {
        val small = ByteArray(5_000) { (it % 13).toByte() }
        special["/small.mkv"] = answerWith(small)
        val share = start()
        val short = share.shortAddress
        val page = share.pageUrl
        val old = filmLink(share)
        assertTrue(share.offer(testFilm().copy(extension = "mp4"), testLook, picked("/small.mkv")))
        assertEquals(short, share.shortAddress)
        assertEquals(page, share.pageUrl)
        val new = filmLink(share)
        assertTrue(new, new.contains("/film1.mp4?"))
        get(new).use { assertTrue(small.contentEquals(requireNotNull(it.body).bytes())) }
        get(old, "bytes=100-199").use { assertTrue(file.copyOfRange(100, 200).contentEquals(requireNotNull(it.body).bytes())) }
        assertEquals("one copy's signature is no use for another", 403, code(get(new.replace("film1.mp4", "film.mkv"))))
        assertEquals(404, code(get(new.replace("film1", "film2"))))
        assertNothingHeld(share)
    }

    @Test fun `the TV's own file can be taken back`() {
        special["/small.mkv"] = answerWith(ByteArray(5_000))
        val tv = FollowedFilm(requireNotNull(playing), false) { playing }
        val share = requireNotNull(FilmShareServer.start("127.0.0.1", testFilm(), testLook, tv, origin, 3_600_000, { now }, { logged += it }, firstPort = 18260, onHomeNetwork = { true })).also { server = it }
        val first = filmLink(share)
        val small = picked("/small.mkv")
        assertTrue(share.offer(testFilm(), testLook, small))
        val second = filmLink(share)
        assertTrue(share.offer(testFilm(), testLook, tv))
        assertEquals(first, filmLink(share))
        assertTrue(share.offer(testFilm(), testLook, small))
        assertEquals("the same copy keeps its link", second, filmLink(share))
    }

    @Test fun `a copy that can't be read changes nothing`() {
        special["/gone.mkv"] = { MockResponse().setResponseCode(404) }
        special["/page.mkv"] = { MockResponse().setBody("<html>sorry</html>").addHeader("Content-Type", "text/html") }
        val share = start()
        val before = filmLink(share)
        assertFalse(share.offer(testFilm(), testLook, picked("/gone.mkv")))
        assertFalse(share.offer(testFilm(), testLook, picked("/page.mkv")))
        assertEquals(before, filmLink(share))
        assertFalse(share.ended)
        assertNothingHeld(share)
    }

    @Test fun `a smaller copy's link is renewed when it runs out`() {
        special["/small.mkv"] = answerWith(ByteArray(5_000))
        special["/again.mkv"] = answerWith(ByteArray(5_000))
        val asked = AtomicInteger()
        val share = start()
        assertTrue(share.offer(testFilm(), testLook, picked("/small.mkv") { asked.incrementAndGet(); ShareSource(source.url("/again.mkv").toString(), emptyMap()) }))
        val link = filmLink(share)
        assertEquals("not before it is needed", 0, asked.get())
        special["/small.mkv"] = { MockResponse().setResponseCode(410) }
        repeat(2) { assertEquals(206, code(get(link, "bytes=0-9"))) }
        assertEquals(1, asked.get())
    }

    @Test fun `a slow renewal holds up neither the TV's file nor the check on the player`() {
        special["/small.mkv"] = answerWith(ByteArray(5_000))
        val share = start()
        val old = filmLink(share)
        val answer = java.util.concurrent.CountDownLatch(1)
        val begun = java.util.concurrent.CountDownLatch(1)
        assertTrue(share.offer(testFilm(), testLook, picked("/small.mkv") { begun.countDown(); answer.await(8, TimeUnit.SECONDS); null }))
        val new = filmLink(share)
        special["/small.mkv"] = { MockResponse().setResponseCode(410) }
        val waiting = AtomicInteger()
        val reader = Thread { waiting.set(code(get(new, "bytes=0-9"))) }.apply { start() }
        try {
            assertTrue(begun.await(5, TimeUnit.SECONDS))
            val from = System.nanoTime()
            share.recheckFilm()
            assertEquals(206, code(get(old, "bytes=0-9")))
            assertTrue((System.nanoTime() - from) / 1_000_000 < 3_000)
        } finally {
            answer.countDown()
            reader.join(10_000)
        }
        assertEquals(503, waiting.get())
        assertFalse(share.ended)
        assertNothingHeld(share)
    }

    @Test fun `a copy that arrives as the share ends leaves no address behind`() {
        special["/small.mkv"] = answerWith(ByteArray(5_000))
        lateinit var share: FilmShareServer
        // The copy has been read and gives its connection back; the end comes right then, before it is in the list.
        val ending = object : ShareOrigin {
            override fun client(source: ShareSource) = origin.client(source)
            override fun slot(url: String) = object : ShareSlot {
                override fun moveTo(url: String) = Unit
                override fun refused() = Unit
                override fun close() = share.end(FilmShareServer.End.STOPPED)
            }
        }
        val tv = FollowedFilm(requireNotNull(playing), false) { playing }
        share = requireNotNull(FilmShareServer.start("127.0.0.1", testFilm(), testLook, tv, ending, 3_600_000, { now }, { logged += it }, firstPort = 18260, onHomeNetwork = { true })).also { server = it }
        assertEquals(1, share.heldAddresses)
        assertFalse(share.offer(testFilm(), testLook, picked("/small.mkv")))
        assertTrue(share.ended)
        assertEquals("the copy was read", listOf("/small.mkv"), seen.map { it.path })
        assertEquals(0, share.heldAddresses)
    }

    @Test fun `a smaller copy goes on when the film inside the box is gone`() {
        special["/small.mkv"] = answerWith(ByteArray(5_000))
        val share = start(testFilm(insideBox = true))
        val old = filmLink(share)
        assertTrue(share.offer(testFilm(), testLook, picked("/small.mkv")))
        val new = filmLink(share)
        play("/secret/next.mkv", home.copy(titleId = "tt2"))
        share.recheckFilm()
        assertEquals(503, code(get(old, "bytes=0-9")))
        assertFalse(share.ended)
        assertEquals(206, code(get(new, "bytes=0-9")))
    }

    @Test fun `the playlists carry subtitles and sound, one of them from the start`() {
        val share = start(testFilm().copy(tracks = ShareTracks(ShareSubtitle.Track(2, "de"), "en-GB")))
        val here = get("http://" + share.shortAddress).text().lines()
        assertEquals(listOf("#EXTVLCOPT:start-time=4320", "#EXTVLCOPT:sub-track=2", "#EXTVLCOPT:audio-language=en"), here.filter { it.startsWith("#EXTVLCOPT") })
        val start = Regex("vlc://(http[^\"]*start\\.m3u[^\"]*)").find(browse(share.pageUrl).text())!!.groupValues[1].replace("&amp;", "&")
        assertEquals(here - "#EXTVLCOPT:start-time=4320", get(start).text().lines())
        assertEquals(403, code(get(start.substringBefore('?'))))
    }

    @Test fun `an add-on's subtitles go out as a file, only while they are on`() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nGrüße, مرحبا\n"
        val share = start(testFilm().copy(tracks = ShareTracks(ShareSubtitle.Text(text, "srt"))))
        assertFalse(get("http://" + share.shortAddress).text().contains("sub-"))
        val link = java.net.URLDecoder.decode(Regex("sub=([^&\"]*)").find(browse(share.pageUrl).text())!!.groupValues[1], "UTF-8")
        assertTrue(link, link.contains("/subtitles.srt?"))
        get(link).use { assertEquals(text, String(requireNotNull(it.body).bytes())) }
        assertEquals(403, code(get(link.substringBefore('?'))))
        share.show(testFilm(), testLook)
        assertEquals(404, code(get(link)))
    }

    @Test fun `wrong codes are limited, the page link still works`() {
        val share = start()
        val wrong = "http://" + share.shortAddress.substringBefore("/w/") + "/w/AAAAA1"
        repeat(5) { assertEquals(404, code(get(wrong))) }
        assertEquals(429, code(get(wrong)))
        assertEquals("the right code is no use after that", 429, code(get("http://" + share.shortAddress)))
        assertEquals(200, code(browse(share.pageUrl)))
    }

    @Test fun `links without a signature or token are refused`() {
        val share = start()
        val link = filmLink(share)
        assertEquals(403, code(get(link.substringBefore('?'))))
        assertEquals(403, code(get(link.dropLast(1) + if (link.last() == '0') '1' else '0')))
        assertEquals(403, code(get(link.replace(Regex("e=\\d+"), "e=99999999"))))
        assertEquals(403, code(get(share.pageUrl.replace(Regex("[0-9a-f]{24}"), "0".repeat(24)))))
        assertEquals(404, code(get(share.pageUrl + "else")))
        assertTrue(seen.isEmpty())
    }

    @Test fun `a device outside the home network gets nothing`() {
        val share = start()
        val link = filmLink(share)
        atHome = false
        listOf(link, share.pageUrl, "http://" + share.shortAddress).forEach { assertEquals(403, code(get(it))) }
        assertTrue(seen.isEmpty())
        val address = FollowedFilm(requireNotNull(playing), false) { null }
        assertNull(FilmShareServer.start("8.8.8.8", testFilm(), testLook, address, origin, 1000, { now }, {}))
    }

    @Test fun `it ends at its time, also in the middle of a transfer`() {
        special["/secret/film.mkv"] = ::slow
        val share = start(life = 10 * 60_000L)
        val link = filmLink(share)
        val open = reader(link)
        now += 10 * 60_000L - 1
        assertTrue(share.check())
        now += 1
        assertEquals(403, code(get(link)))
        assertTrue(share.ended)
        assertTrue(runCatching { requireNotNull(open.body).bytes() }.isFailure)
        assertEquals(1, ends.get())
        assertNothingHeld(share)
    }

    @Test fun `fifteen unused minutes end it, a page visit or a transfer keeps it, wrong addresses don't`() {
        val share = start()
        val link = filmLink(share)
        now += 14 * 60_000L
        assertEquals(200, code(browse(share.pageUrl)))
        now += 14 * 60_000L
        assertEquals(206, code(get(link, "bytes=0-9")))
        now += 14 * 60_000L
        assertTrue(share.check())
        assertTrue(share.readWithin(15 * 60_000L))
        assertTrue(share.inUse())
        assertEquals(403, code(get(share.pageUrl.replace(Regex("[0-9a-f]{24}"), "0".repeat(24)))))
        now += 60_000L
        assertFalse(share.check())
        assertEquals(1, ends.get())
    }

    @Test fun `stop cuts a reader at once and every address says so`() {
        special["/secret/film.mkv"] = ::slow
        val share = start()
        val link = filmLink(share)
        val open = reader(link)
        share.end(FilmShareServer.End.STOPPED)
        assertTrue(runCatching { requireNotNull(open.body).bytes() }.isFailure)
        assertNothingHeld(share)
        listOf(link, share.pageUrl, "http://" + share.shortAddress).forEach { address ->
            browse(address).use {
                assertEquals(403, it.code)
                assertTrue(requireNotNull(it.body).string().contains("This link has ended"))
            }
            get(address).use {
                assertEquals(403, it.code)
                assertTrue(requireNotNull(it.header("Content-Type")).startsWith("text/plain"))
            }
        }
    }

    @Test fun `closing leaves no connection, no thread and no port behind`() {
        special["/secret/film.mkv"] = ::slow
        val share = start()
        val open = reader(filmLink(share))
        share.stop()
        share.stop()
        open.close()
        waitUntil("connections closed") { share.openConnections == 0 }
        waitUntil("threads ended") { Thread.getAllStackTraces().keys.none { it.name.startsWith("FilmShare") && it.isAlive } }
        assertTrue(runCatching { get(share.pageUrl) }.isFailure)
        assertNothingHeld(share)
        assertEquals(share.pageUrl.substringBefore("/f/"), start().pageUrl.substringBefore("/f/"))
    }

    @Test fun `picking any profile ends it, the same one too`() {
        val pick = MutableStateFlow(7L)
        endsWhen("same profile picked again", pick) { pick.value = 8L }
    }

    @Test fun `a profile that has to be picked again ends it before anyone picks`() {
        val unpicked = MutableStateFlow(false)
        endsWhen("profile page came up", unpicked = unpicked) { unpicked.value = true }
    }

    @Test fun `another profile, a removed one, a changed limit and signing out end it`() {
        val active = MutableStateFlow(2)
        endsWhen("another profile", active = active) { active.value = 1 }
        val listed = MutableStateFlow(setOf(1, 2))
        endsWhen("removed", listed = listed) { listed.value = setOf(1) }
        val limits = MutableStateFlow<RatingLimit?>(RatingLimit.PG)
        endsWhen("limit changed", limit = RatingLimit.PG, limits = limits) { limits.value = RatingLimit.TEEN }
        val account = MutableStateFlow<AuthState>(AuthState.Loading)
        endsWhen("signed out", account = account) {
            account.value = AuthState.FullAccount("a", "a@example.com")
            Thread.sleep(100)
            assertFalse(requireNotNull(server).ended)
            account.value = AuthState.SignedOut
        }
    }

    private fun endsWhen(
        what: String,
        pick: MutableStateFlow<Long> = MutableStateFlow(7L),
        active: MutableStateFlow<Int> = MutableStateFlow(2),
        listed: MutableStateFlow<Set<Int>> = MutableStateFlow(setOf(1, 2)),
        account: MutableStateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut),
        limit: RatingLimit? = null,
        limits: MutableStateFlow<RatingLimit?> = MutableStateFlow(limit),
        unpicked: MutableStateFlow<Boolean> = MutableStateFlow(false),
        change: () -> Unit
    ) {
        server?.stop()
        val share = start()
        val link = filmLink(share)
        val job = Job()
        CoroutineScope(Dispatchers.Default + job).launch {
            shareOwnerGone(2, 7L, limit, pick, active, listed, account, limits, unpicked)
            share.end(FilmShareServer.End.OWNER)
        }
        Thread.sleep(100)
        assertFalse(what, share.ended)
        change()
        waitUntil(what) { share.ended }
        assertEquals(403, code(get(link)))
        job.cancel()
    }

    @Test fun `it lasts the film and an hour, six at most, and the film and a pause with a rating limit`() {
        val hour = 3_600_000L
        assertEquals(3 * hour, FilmShareServer.lifeMillis(2 * hour, false))
        assertEquals(2 * hour + hour / 4, FilmShareServer.lifeMillis(2 * hour, true))
        assertEquals(hour, FilmShareServer.neededMillis(2 * hour, 3600))
        assertEquals(2 * hour, FilmShareServer.neededMillis(2 * hour, null))
        assertEquals(6 * hour, FilmShareServer.neededMillis(9 * hour, null))
        assertEquals(6 * hour, FilmShareServer.lifeMillis(9 * hour, false))
        assertEquals(6 * hour, FilmShareServer.lifeMillis(9 * hour, true))
    }

    @Test fun `opening the panel again shows the new place under the same address`() {
        val share = start()
        val before = share.pageUrl to share.shortAddress
        share.show(testFilm(startSeconds = 5000), testLook)
        assertEquals(before, share.pageUrl to share.shortAddress)
        assertTrue(get("http://" + share.shortAddress).text().contains("start-time=5000"))
    }

    @Test fun `the address never shows, not on the page, in the log or in a name`() {
        val share = start()
        val page = browse(share.pageUrl).use {
            assertTrue(requireNotNull(it.header("Content-Security-Policy")).contains("default-src 'none'"))
            requireNotNull(it.body).string()
        }
        assertFalse(page.contains("secret") || page.contains("its-token") || page.contains(":${source.port}"))
        special["/secret/film.mkv"] = { MockResponse().setResponseCode(500) }
        get(filmLink(share)).close()
        share.end(FilmShareServer.End.STOPPED)
        assertTrue(logged.isNotEmpty())
        assertFalse(logged.any { it.contains("http") || it.contains("secret") || it.contains("127.0.0.1") })
        assertFalse(playing.toString().contains("secret"))
        assertFalse(requireNotNull(playing).source.toString().contains("secret"))
        assertNotEquals(share.pageUrl, start().also { share.stop() }.pageUrl)
    }
}
