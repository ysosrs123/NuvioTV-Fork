package com.nuvio.tv.core.share

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.runtime.WorkAfterLeaving
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmShareTest {
    private val pick = MutableStateFlow(1L)
    private val active = MutableStateFlow(2)
    private val unpicked = MutableStateFlow(false)
    private val listed = MutableStateFlow(listOf(profile(1), profile(2)))
    private val limits = MutableStateFlow<Map<Int, RatingLimit>>(emptyMap())
    private val started = AtomicInteger()
    @Volatile private var home: String? = "127.0.0.1"
    @Volatile private var now = 1_000_000L

    private val shares = FilmShare(
        mockk<ProfileManager> {
            every { profileSelectionRevision } returns pick
            every { activeProfileId } returns active
            every { activeProfileUnpicked } returns unpicked
            every { profiles } returns listed
        },
        mockk<AuthManager> { every { authState } returns MutableStateFlow<AuthState>(AuthState.SignedOut) },
        mockk<RatingLimitGate> {
            every { limitFor(any()) } answers { this@FilmShareTest.limits.value[firstArg()] }
            every { limits } returns this@FilmShareTest.limits
        },
        FilmShare.Box({ home }, { started.incrementAndGet() }, { now }, { true }, firstPort = 18360)
    )

    private fun profile(id: Int) = UserProfile(id = id, name = "P$id", avatarColorHex = "#FFFFFF")

    private val file = SharedFile("tt1", null, null, "film.mkv", 100)
    private fun at(url: String, of: SharedFile = file) = NowPlaying(of, ShareSource(url, emptyMap()))
    private val debrid = at("https://example.com/film.mkv")
    private fun player(playing: NowPlaying? = debrid, profile: Int = 2) = SharePlayer(profile) { playing }

    private fun begin(player: SharePlayer = player(), playing: NowPlaying = debrid, film: SharedFilm = testFilm()): FilmShareLink? =
        runBlocking { shares.start(film, playing, testLook, player) }

    private fun assertOver() = waitUntil("the share is over") { shares.share.value == null && !WorkAfterLeaving.now() }

    @After fun tearDown() {
        shares.stop()
        assertOver()
        shares.close()
    }

    @Test fun `the same film takes the running share up again and asks for the service again`() {
        val player = player()
        val first = requireNotNull(begin(player))
        assertTrue(WorkAfterLeaving.now())
        val again = requireNotNull(begin(player, film = testFilm(startSeconds = 5000)))
        assertEquals(first.pageUrl, again.pageUrl)
        assertEquals(first.shortAddress, again.shortAddress)
        assertEquals(5000L, shares.share.value?.film?.startSeconds)
        assertEquals("also when its first start failed", 2, started.get())
    }

    @Test fun `it goes on without the player until the profile has to be picked again`() {
        val player = player()
        val link = requireNotNull(begin(player))
        shares.playerLeft(player, debrid)
        Thread.sleep(200)
        assertEquals(link.pageUrl, shares.share.value?.pageUrl)
        unpicked.value = true
        assertOver()
    }

    @Test fun `another file, another profile or another place on the network starts a new one`() {
        val first = requireNotNull(begin())
        val other = requireNotNull(begin(playing = at("https://example.com/b.mkv", file.copy(name = "b.mkv"))))
        assertNotEquals(first.pageUrl, other.pageUrl)
        val inside = at("http://127.0.0.1:5000/b.mkv", file.copy(name = "b.mkv"))
        val usenet = requireNotNull(begin(player(inside), inside, testFilm(insideBox = true)))
        assertNotEquals(other.pageUrl, usenet.pageUrl)
        assertTrue(WorkAfterLeaving.now())
    }

    @Test fun `a share with too little time left for the film is not taken up again`() {
        val film = testFilm(startSeconds = null)
        val first = requireNotNull(begin(film = film))
        now += 14 * 60_000L
        assertEquals(first.pageUrl, begin(film = film)?.pageUrl)
        repeat(4) {
            now += 14 * 60_000L
            begin(film = testFilm(startSeconds = 6900))
        }
        assertEquals("the end of the film still fits", first.pageUrl, shares.share.value?.pageUrl)
        assertNotEquals("the whole film doesn't", first.pageUrl, begin(film = film)?.pageUrl)
    }

    private fun watch(link: FilmShareLink) {
        val list = okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url("http://" + link.shortAddress).header("Connection", "close").build()).execute().use { requireNotNull(it.body).string() }
        val film = okhttp3.Request.Builder().url(list.lines().first { it.startsWith("http") }).header("Range", "bytes=0-999").build()
        okhttp3.OkHttpClient().newCall(film).execute().use {
            assertEquals(200, it.code)
            requireNotNull(it.body).bytes()
        }
    }

    @Test fun `opening the panel never cuts a phone off, with a rating limit neither`() {
        limits.value = mapOf(2 to RatingLimit.PG)
        val source = okhttp3.mockwebserver.MockWebServer()
        source.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                okhttp3.mockwebserver.MockResponse().setBody(okio.Buffer().write(ByteArray(2000)))
        }
        source.start()
        try {
            val playing = at(source.url("/film.mkv").toString())
            val player = player(playing)
            val film = testFilm(startSeconds = null)
            val first = requireNotNull(begin(player, playing, film))
            repeat(20) {
                now += 14 * 60_000L
                watch(first)
                assertEquals(first.pageUrl, begin(player, playing, film)?.pageUrl)
            }
            repeat(5) {
                now += 14 * 60_000L
                watch(first)
                assertEquals("kept to the last", first.pageUrl, begin(player, playing, film)?.pageUrl)
            }
            now += 14 * 60_000L
            assertNotEquals("six hours are over", first.pageUrl, begin(player, playing, film)?.pageUrl)
        } finally {
            source.shutdown()
        }
    }

    @Test fun `a picked copy stays when the panel opens again and when the player leaves`() = runBlocking {
        val source = okhttp3.mockwebserver.MockWebServer()
        source.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                if (request.path == "/gone.mkv") okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                else okhttp3.mockwebserver.MockResponse().setBody(okio.Buffer().write(ByteArray(2000)))
        }
        source.start()
        try {
            val player = player()
            val film = testFilm().copy(tracks = ShareTracks(ShareSubtitle.Track(3, "de")))
            val first = requireNotNull(begin(player, film = film))
            val pick = SharePick("small", "1080p, 6.2 GB", "2016 · 6.2 GB", 6, "mp4")
            assertFalse("a copy that can't be read", shares.offer(film, testLook, SharePick("gone", "", "", 1, null), ShareSource(source.url("/gone.mkv").toString(), emptyMap())))
            assertNull(shares.share.value?.pick)
            assertTrue(shares.offer(film, testLook, pick, ShareSource(source.url("/small.mkv").toString(), emptyMap())))
            assertTrue(shares.hasOffered("small") && !shares.hasOffered("gone"))
            val again = requireNotNull(begin(player, film = film.copy(startSeconds = 5000)))
            assertEquals(first.pageUrl, again.pageUrl)
            assertEquals("small", again.pick?.key)
            assertEquals(5000L, again.film.startSeconds)
            assertEquals("2016 · 6.2 GB", again.film.details)
            assertEquals("mp4", again.film.extension)
            assertEquals("by language, not by number", ShareSubtitle.Language("de"), again.film.tracks.subtitle)
            assertTrue(shares.offer(film, testLook, null, null))
            assertNull(shares.share.value?.pick)
            assertEquals(film.details, shares.share.value?.film?.details)
            assertTrue("without asking again", shares.offer(film, testLook, pick, null))
            shares.playerLeft(player, debrid)
            Thread.sleep(200)
            assertEquals("small", shares.share.value?.pick?.key)
        } finally {
            source.shutdown()
        }
    }

    @Test fun `a subtitle that comes later is told to the running share and starts none`() = runBlocking {
        val player = player()
        val link = requireNotNull(begin(player))
        val text = testFilm().copy(tracks = ShareTracks(ShareSubtitle.Text("1", "srt")))
        shares.retell(text, testLook, player)
        assertEquals(text, shares.share.value?.film)
        assertEquals(link.pageUrl, shares.share.value?.pageUrl)
        shares.stop()
        assertOver()
        shares.retell(text, testLook, player)
        assertNull(shares.share.value)
    }

    @Test fun `without a home network there is no share`() {
        home = null
        assertNull(begin())
        assertFalse(WorkAfterLeaving.now())
        assertEquals(0, started.get())
    }

    @Test fun `stop and any profile pick end it`() {
        assertNotNull(begin())
        shares.stop()
        assertOver()
        assertNotNull(begin())
        pick.value = 2
        assertOver()
    }

    @Test fun `a changed limit ends it, for the profile that shares only`() {
        assertNotNull(begin())
        limits.value = mapOf(1 to RatingLimit.PG)
        Thread.sleep(200)
        assertNotNull(shares.share.value)
        limits.value = mapOf(2 to RatingLimit.PG)
        assertOver()
    }

    @Test fun `it goes on without the player, but not a film inside the box`() {
        val leaving = player()
        assertNotNull(begin(leaving))
        shares.playerLeft(leaving, debrid)
        Thread.sleep(200)
        assertNotNull(shares.share.value)
        shares.stop()
        assertOver()
        val inside = at("http://127.0.0.1:5000/film.mkv")
        val local = player(inside)
        assertNotNull(begin(local, inside, testFilm(insideBox = true)))
        shares.playerLeft(local, inside)
        assertOver()
    }

    @Test fun `a player that has left can't start one`() {
        val gone = player()
        shares.playerLeft(gone, null)
        assertNull(begin(gone))
    }

    @Test fun `the box is held awake while someone reads and let go at the end`() = runBlocking {
        val shared = MutableStateFlow<Any?>("film")
        var reading = true
        var held = false
        val job = launch(Dispatchers.Default) { awakeWhileShared(shared, { reading }, { held = true }, { held = false }, 20) }
        delay(200)
        assertTrue(held)
        reading = false
        delay(200)
        assertFalse(held)
        reading = true
        delay(200)
        assertTrue(held)
        shared.value = null
        job.join()
        assertFalse(held)
        shared.value = "film"
        val cut = launch(Dispatchers.Default) { awakeWhileShared(shared, { true }, { held = true }, { held = false }, 60_000) }
        delay(200)
        assertTrue(held)
        cut.cancel()
        cut.join()
        assertFalse("also when the service is destroyed", held)
    }
}
