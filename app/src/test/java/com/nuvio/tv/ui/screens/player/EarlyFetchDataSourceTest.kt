package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class EarlyFetchDataSourceTest {
    private val film = ByteArray(1_000_000) { (it * 31 + 7).toByte() }
    private val head = 262_144
    private val tailStart = 900_000
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val logged = CopyOnWriteArrayList<String>()
    private val uris = HashMap<String, Uri>()

    /** What each address sends; an Int is a refusal with that code. */
    @Volatile private var served: Any = film
    @Volatile private var linkLeadsTo = "/files/secret-address"
    @Volatile private var fresh: Any = film

    private fun uriOf(url: String): Uri = synchronized(uris) {
        uris.getOrPut(url) {
            mockk(relaxed = true) {
                every { this@mockk.toString() } returns url
                every { scheme } returns "http"
                every { path } returns "/" + url.substringAfter("://").substringAfter('/', "")
            }
        }
    }

    @Before fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { uriOf(firstArg()) }
        mockkStatic(Log::class)
        every { Log.i(any(), any()) } answers { logged += secondArg<String>(); 0 }
        every { Log.w(any(), any<String>()) } answers { logged += secondArg<String>(); 0 }
        every { Log.w(any(), any<String>(), any()) } answers { logged += secondArg<String>(); 0 }
        mockkObject(PlayerPlaybackNetworking)
        every { PlayerPlaybackNetworking.canReusePrewarmFor(any(), any()) } returns true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += "$path ${request.getHeader("Range") ?: "all"}"
                if (path == "/play") return MockResponse().setResponseCode(302).setHeader("Location", linkLeadsTo)
                val body = if (path == "/files/fresh") fresh else served
                if (body is Int) return MockResponse().setResponseCode(body)
                body as ByteArray
                val from = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                val to = request.getHeader("Range")?.substringAfter('-')?.toIntOrNull() ?: (body.size - 1)
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $from-$to/${body.size}")
                    .setBody(Buffer().write(body, from, to - from + 1))
            }
        }
        server.start()
        PrefetchWindowStore.clear()
    }

    @After fun tearDown() {
        PrefetchWindowStore.clear()
        server.shutdown()
        unmockkAll()
    }

    private val link get() = server.url("/play").toString()
    private val found get() = server.url("/files/secret-address").toString()

    private fun keep(start: Int, end: Int, headers: Map<String, String> = emptyMap(), data: ByteArray = film) {
        val entry = ParallelRangeDataSource.BootstrapCacheEntry(
            requestUri = uriOf(link), startPosition = start.toLong(), resolvedUri = uriOf(found),
            openLength = (data.size - start).toLong(), totalFileLength = data.size.toLong(),
            bootstrapData = data.copyOfRange(start, end), bootstrapSize = end - start, createdAtUptimeMs = 0L,
            prewarmIdentity = PlaybackPrewarmIdentity.from(link, headers)
        )
        if (start == 0) PrefetchWindowStore.putHead(entry) else PrefetchWindowStore.putTail(entry)
    }

    private fun factory(headers: Map<String, String> = emptyMap(), refusals: RefusalWatch = RefusalWatch { true }, join: ((PlaybackPrewarmIdentity, Boolean) -> Unit)? = null, onServerOpened: (Long) -> Unit = {}): DataSource.Factory {
        val http = LoggingDataSourceFactory(OkHttpDataSource.Factory(OkHttpClient()), LoggingDataSource.HTTP_SITE)
        val pinning = RedirectPinningDataSource.Factory(RangeContinuationDataSource.Factory(http), link, headers, askOnceWhenLimited = true)
        return EarlyFetchDataSource.Factory(pinning, headers, { held ->
            held.servedFrom?.let(pinning::startAt)
            EarlyFetchDataSource.noteEarlyAnswer(held, refusals)
        }, onServerOpened, join)
    }

    private fun spec(position: Int, length: Long = C.LENGTH_UNSET.toLong()) =
        DataSpec.Builder().setUri(uriOf(link)).setPosition(position.toLong()).setLength(length).build()

    private fun DataSource.readAll(limit: Int = Int.MAX_VALUE): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(50_000)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun DataSource.Factory.read(position: Int, limit: Int = Int.MAX_VALUE): ByteArray {
        val source = createDataSource()
        try {
            assertEquals((film.size - position).toLong(), source.open(spec(position)))
            return source.readAll(limit)
        } finally {
            source.close()
        }
    }

    @Test fun `a start, the index at the end and the way back ask for nothing that is held`() {
        keep(0, head)
        keep(tailStart, film.size)
        val factory = factory()
        assertArrayEquals(film.copyOf(100_000), factory.read(0, 100_000))
        assertArrayEquals(film.copyOfRange(950_000, film.size), factory.read(950_000))
        assertEquals(emptyList<String>(), asked)
        assertArrayEquals(film.copyOfRange(75_000, film.size), factory.read(75_000))
        assertEquals(listOf("/files/secret-address bytes=$head-"), asked)
    }

    @Test fun `buffer reads give the same bytes across the change to the server`() {
        keep(0, head)
        val source = factory().createDataSource() as EarlyFetchDataSource
        source.open(spec(0))
        val out = ByteBuffer.allocate(film.size)
        while (source.read(out, 40_000) != C.RESULT_END_OF_INPUT) Unit
        source.close()
        assertArrayEquals(film, out.array())
    }

    @Test fun `a place in between, a request with an end and other headers go straight on`() {
        keep(0, head, headers = mapOf("Cookie" to "one"))
        keep(tailStart, film.size, headers = mapOf("Cookie" to "one"))
        factory(mapOf("Cookie" to "two")).read(0, 10)
        assertEquals(listOf("/play all", "/files/secret-address all"), asked)
        asked.clear()
        val same = factory(mapOf("Cookie" to "one"))
        same.read(500_000, 10)
        val bounded = same.createDataSource()
        assertEquals(100L, bounded.open(spec(0, length = 100L)))
        bounded.close()
        assertEquals("the second open knows the address already", 3, asked.size)
    }

    @Test fun `the end of a file whose length isn't known is not served`() {
        keep(tailStart, film.size)
        factory().read(950_000)
        assertEquals("/play bytes=950000-", asked.first())
    }

    @Test fun `a file shorter than the start that was fetched never asks the server`() {
        val small = film.copyOf(5_000)
        keep(0, small.size, data = small)
        val source = factory().createDataSource()
        assertEquals(5_000L, source.open(spec(0)))
        assertArrayEquals(small, source.readAll())
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(10), 0, 10))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun `a refusal after the bytes from memory comes out with its code, and the next try can go on`() {
        keep(0, head)
        served = 403
        val factory = factory()
        val source = factory.createDataSource()
        source.open(spec(0))
        try {
            source.readAll()
            fail()
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            assertEquals(403, e.responseCode)
        }
        source.close()
        assertEquals("the address, then the link afresh", listOf(
            "/files/secret-address bytes=$head-", "/play bytes=$head-", "/files/secret-address bytes=$head-"
        ), asked)
        served = film
        assertArrayEquals(film.copyOfRange(head, film.size), factory.read(head))
    }

    @Test fun `an expired address is replaced by a fresh one of the same file`() {
        keep(0, head)
        served = 410
        linkLeadsTo = "/files/fresh"
        assertArrayEquals(film, factory().read(0))
    }

    @Test fun `another file behind the link is never put after the old start, not on a later try either`() {
        keep(0, head)
        served = 410
        linkLeadsTo = "/files/fresh"
        fresh = ByteArray(800_000)
        val factory = factory()
        val source = factory.createDataSource()
        source.open(spec(0))
        try {
            source.readAll()
            fail()
        } catch (_: EarlyFetchFileChanged) {
        }
        source.close()
        val again = factory()
        val from0 = again.createDataSource()
        assertEquals("nothing held is left", 800_000L, from0.open(spec(0)))
        from0.close()
    }

    @Test fun `a refusal first and another file on the next try is noticed as well`() {
        keep(0, head)
        served = 403
        val factory = factory()
        val source = factory.createDataSource()
        source.open(spec(0))
        runCatching { source.readAll() }
        source.close()
        linkLeadsTo = "/files/fresh"
        fresh = ByteArray(800_000)
        val next = factory.createDataSource()
        try {
            next.open(spec(head))
            fail()
        } catch (_: EarlyFetchFileChanged) {
        }
        next.close()
    }

    @Test fun `another file through the same source may have any length`() {
        keep(0, head)
        val factory = factory()
        factory.read(0, 10)
        fresh = ByteArray(1_234)
        val source = factory.createDataSource()
        val other = DataSpec.Builder().setUri(uriOf(server.url("/files/fresh").toString())).build()
        assertEquals(1_234L, source.open(other))
        assertEquals(1_234, source.readAll().size)
        source.close()
        assertArrayEquals("and the film goes on", film, factory.read(0))
    }

    @Test fun `a server that says too many requests is asked once`() {
        keep(0, head)
        served = 429
        val source = factory().createDataSource()
        source.open(spec(0))
        runCatching { source.readAll() }
        source.close()
        assertEquals(1, asked.size)
    }

    @Test fun `the address the early fetch found stays out of the log and the messages`() {
        keep(0, head)
        keep(tailStart, film.size)
        LoggingDataSource.clear()
        val factory = factory()
        factory.read(0)
        factory.read(950_000)
        served = 403
        val source = factory.createDataSource()
        source.open(spec(0))
        val error = runCatching { source.readAll() }.exceptionOrNull()
        source.close()
        val texts = logged + LoggingDataSource.recentEvents() + listOf(error?.message.orEmpty(), EarlyFetchFileChanged().message.orEmpty())
        // The link was opened once more after the refusal: that line names it as it always did.
        assertEquals(emptyList<String>(), texts.filter { "secret-address" in it })
    }

    @Test fun `Automatic neither times nor counts the bytes from memory`() {
        keep(0, head)
        keep(tailStart, film.size)
        val times = ArrayList<Long>()
        val received = AtomicLong()
        val auto = AutoSpeedupDataSource.Factory(
            single = factory(onServerOpened = { times += it }),
            multi = { error("one connection only") },
            pieceBytes = { 1_000_000L },
            downloads = { 1 },
            received = received,
            onFirstByte = { times += it }
        )
        auto.read(950_000)
        auto.read(0, head)
        assertEquals(emptyList<Long>(), times)
        assertEquals(0L, received.get())
        auto.read(0)
        assertEquals(1, times.size)
        assertEquals((film.size - head).toLong(), received.get())
    }

    @Test fun `bytes from memory are reported, but not as traffic`() {
        keep(0, head)
        var network = 0L
        var memory = 0L
        val source = factory().createDataSource()
        source.addTransferListener(object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                if (isNetwork) network += bytesTransferred else memory += bytesTransferred
            }
        })
        source.open(spec(0))
        source.readAll()
        source.close()
        assertEquals(head.toLong(), memory)
        assertEquals((film.size - head).toLong(), network)
    }

    @Test fun `the length a refused link is compared with is the film's, and a refusal while it plays is asked again`() {
        keep(0, head)
        val session = PlaybackByteCounter.beginSource(link, PlaybackTransferCoverage.PROGRESSIVE)
        val refusals = RefusalWatch { true }
        val source = CountingDataSourceFactory(factory(refusals = refusals), session).createDataSource()
        source.open(spec(0))
        assertEquals(film.size.toLong(), PlaybackByteCounter.contentLengthFor(link))
        served = 403
        val code = (runCatching { source.readAll() }.exceptionOrNull() as HttpDataSource.InvalidResponseCodeException).responseCode
        source.close()
        PlaybackByteCounter.reset()
        assertTrue(RefusedLinkRetry.applies(code, refusals.evidence(0L), firstPictureShown = true, wholeFile = true, ownOrGrowing = false))
    }

    @Test fun `with a sign-in header the address on another host is not used`() {
        val other = uriOf("http://elsewhere.example/film")
        val pinning = RedirectPinningDataSource.Factory(
            LoggingDataSourceFactory(OkHttpDataSource.Factory(OkHttpClient()), LoggingDataSource.HTTP_SITE), link, mapOf("Authorization" to "x")
        )
        pinning.startAt(other)
        val source = pinning.createDataSource()
        source.open(spec(0))
        source.close()
        assertEquals("/play all", asked.first())
    }

    @Test fun `a fetch still running is waited for, piece by piece, and nothing is asked twice`() {
        val waited = ArrayList<Boolean>()
        val factory = factory(join = { _, isHead ->
            waited += isHead
            if (isHead) keep(0, head) else keep(tailStart, film.size)
        })
        assertArrayEquals(film.copyOf(1_000), factory.read(0, 1_000))
        assertArrayEquals(film.copyOfRange(950_000, film.size), factory.read(950_000))
        assertEquals(listOf(true, false), waited)
        assertEquals(emptyList<String>(), asked)
        assertArrayEquals(film.copyOfRange(75_000, film.size), factory.read(75_000))
        assertEquals("the end was there before the server was asked again", listOf(true, false, false), waited)
        assertEquals(1, asked.size)
    }

    @Test fun `a fetch that failed or took too long leaves the player asking as today`() {
        assertArrayEquals(film, factory(join = { _, _ -> }).read(0))
        assertEquals(listOf("/play all", "/files/secret-address all"), asked)
    }

    @Test fun `a wait in vain is not taken for a slow server`() {
        mockkStatic(android.os.SystemClock::class)
        var now = 0L
        every { android.os.SystemClock.elapsedRealtime() } answers { now }
        val times = ArrayList<Long>()
        val auto = AutoSpeedupDataSource.Factory(
            single = factory(join = { _, _ -> now += 4_000L }, onServerOpened = { times += it }),
            multi = { error("one connection only") },
            pieceBytes = { 1_000_000L }, downloads = { 1 }, received = AtomicLong(), onFirstByte = { error("timed twice") }
        )
        auto.read(0, 1_000)
        assertEquals(listOf(0L), times)
    }

    @Test fun `the windows go once the film shows its picture`() {
        keep(0, head)
        keep(tailStart, film.size)
        PrefetchWindowStore.release(server.url("/other").toString())
        factory().read(0, 10)
        assertEquals(0, asked.size)
        PrefetchWindowStore.release(link)
        factory().read(0, 10)
        assertEquals("/play all", asked.first())
    }

    @Test fun `loading may start without the windows going, only the picture ends them`() {
        keep(0, head)
        val sources = PlayerMediaSourceFactory(mockk(relaxed = true))
        sources.earlyFetchUrl = link
        sources.unlockStartupPrefetch()
        factory().read(0, 10)
        assertEquals(emptyList<String>(), asked)
        sources.releaseEarlyFetch()
        factory().read(0, 10)
        assertEquals("/play all", asked.first())
    }

    @Test fun `what the player asks with is what the early fetch asked with`() {
        val headers = mapOf("Referer" to "http://example.test/", "User-Agent" to "Own/1.0")
        for (given in listOf(emptyMap(), headers)) {
            val early = checkNotNull(PlayerPlaybackNetworking.prewarmRequest(link, given))
            assertEquals(
                PlaybackPrewarmIdentity.from(early.url.toString(), early.headers.toMap()),
                PlaybackPrewarmIdentity.from(link, PlayerMediaSourceFactory.sanitizeHeaders(given), mapOf("Icy-MetaData" to "1"))
            )
        }
    }

    @Test fun `only links the early fetch asks for get the reader, and only with the switch on`() {
        fun applies(on: Boolean = true, loopback: Boolean = false, server: Boolean = false, slow: Boolean = false, list: Boolean = false) =
            EarlyFetchDataSource.applies(on, loopback, server, slow, list)
        assertTrue(applies())
        assertFalse(applies(on = false))
        assertFalse(applies(loopback = true))
        assertFalse(applies(server = true))
        assertFalse("Usenet and a NAS", applies(slow = true))
        assertFalse(applies(list = true))
        assertEquals("off until measured", 0, EarlyFetchDataSource.LEVEL)
        assertFalse(EarlyFetchDataSource.isOn())
        assertFalse(EarlyFetchDataSource.joins())
        assertFalse(EarlyFetchDataSource.warmsOnNext())
    }
}
