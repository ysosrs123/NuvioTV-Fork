package com.nuvio.tv.core.share

import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareRulesTest {
    @Test fun `only private addresses are home`() {
        listOf("192.168.1.2", "10.0.0.1", "172.16.0.1", "172.31.255.1", "169.254.1.1", "::ffff:192.168.1.2").forEach { assertTrue(it, HomeNetwork.isHomeAddress(it)) }
        listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "100.64.0.1", "127.0.0.1", "192.168.1", "192.168.1.256", "192.168.01.2", "fe80::1", "", null)
            .forEach { assertFalse("$it", HomeNetwork.isHomeAddress(it)) }
    }

    @Test fun `cable first, never a VPN`() {
        assertEquals("192.168.1.9", HomeNetwork.preferred(listOf("tun0" to "10.8.0.2", "wlan0" to "192.168.1.8", "eth0" to "192.168.1.9")))
        assertNull(HomeNetwork.preferred(listOf("wg0" to "10.8.0.2", "eth0" to "100.64.0.4")))
    }

    @Test fun `capacity warns where the line may not carry it`() {
        val twoHours = 7_200_000L
        val large = 63_000_000_000L
        assertEquals(70_000_000L, ShareCapacity.bitrate(large, twoHours))
        assertTrue(ShareCapacity.strained(large, twoHours, ShareConnection.WIFI_5))
        assertTrue(ShareCapacity.strained(large, twoHours, ShareConnection.WIFI_6))
        assertFalse(ShareCapacity.strained(large, twoHours, ShareConnection.ETHERNET))
        assertFalse(ShareCapacity.strained(9_000_000_000L, twoHours, ShareConnection.WIFI_5))
        assertFalse(ShareCapacity.strained(null, twoHours, ShareConnection.WIFI_WEAK))
        assertFalse(ShareCapacity.strained(large, 0, ShareConnection.WIFI_WEAK))
        assertEquals(ShareConnection.WIFI_WEAK, ShareCapacity.classify(false, 400, 2437))
        assertEquals(ShareConnection.WIFI_6, ShareCapacity.classify(false, 866, 5180))
    }

    @Test fun `connections are counted per device and in all`() {
        val limiter = ShareConnectionLimiter(limit = 3, perAddress = 2)
        assertTrue(limiter.admit("a")); assertTrue(limiter.admit("a")); assertFalse(limiter.admit("a"))
        assertTrue(limiter.admit("b")); assertFalse(limiter.admit("c"))
        limiter.release("a"); assertTrue(limiter.admit("c"))
        limiter.release("unknown"); assertFalse(limiter.admit("b"))
    }

    @Test fun `a signature covers the end time and runs out`() {
        val signer = ShareLinkSigner(SecureRandom())
        val (end, signature) = signer.query("film", 100).split("&").map { it.substringAfter('=') }
        assertTrue(signer.verify("film", end, signature, 99))
        assertFalse(signer.verify("film", end, signature, 100))
        assertFalse(signer.verify("film", "200", signature, 99))
        assertFalse(signer.verify("other", end, signature, 99))
        assertFalse(signer.verify("film", null, signature, 99))
        assertFalse(ShareLinkSigner(SecureRandom()).verify("film", end, signature, 99))
    }

    @Test fun `the code dies after thirty wrong tries from many devices`() {
        val short = ShareShortAddress(SecureRandom())
        repeat(30) { assertEquals(ShareShortAddress.Result.WRONG, short.check("nope", "device$it")) }
        assertEquals(ShareShortAddress.Result.BLOCKED, short.check(short.code, "new"))
    }

    private val file = SharedFile("tt1:1:1", 1, 1, "a.mkv", 100)
    private fun at(url: String, of: SharedFile = file) = NowPlaying(of, ShareSource(url, emptyMap()))

    @Test fun `the same file is the same title, episode, name and size`() {
        assertTrue(file.isSame(file.copy(sizeBytes = null)))
        assertTrue(file.isSame(file.copy(name = null)))
        assertFalse(file.isSame(file.copy(sizeBytes = 101)))
        assertFalse(file.isSame(file.copy(name = "b.mkv")))
        assertFalse(file.isSame(file.copy(episode = 2)))
        assertFalse(file.isSame(file.copy(titleId = "tt2")))
        assertFalse(file.isSame(file.copy(name = null, sizeBytes = null)))
    }

    @Test fun `the address follows the player only for the same file`() {
        var playing: NowPlaying? = at("one")
        val film = FollowedFilm(at("one"), insideBox = false) { playing }
        playing = at("two")
        assertEquals("two", film.current()?.url)
        playing = at("next", file.copy(episode = 2))
        assertEquals("two", film.current()?.url)
        playing = at("three")
        assertEquals("three", film.current()?.url)
        film.refuse(ShareSource("three", emptyMap()))
        assertEquals("two", film.current()?.url)
        film.leave(at("four"))
        playing = at("five")
        assertEquals("four", film.current()?.url)
    }

    @Test fun `without a name and size the address tells the film`() {
        val bare = file.copy(name = null, sizeBytes = null)
        var playing: NowPlaying? = at("one", bare)
        val film = FollowedFilm(at("one", bare), insideBox = true) { playing }
        assertEquals("one", film.current()?.url)
        assertTrue(film.isOn(at("one", bare)))
        assertFalse(film.isOn(at("one", bare.copy(episode = 2))))
        assertFalse(film.isOn(at("two", bare)))
        playing = at("one", bare.copy(episode = 2))
        assertNull(film.current())
    }

    @Test fun `an address inside the box never takes the place of one outside`() {
        val outside = "https://example.com/a.mkv"
        val inside = "http://127.0.0.1:5000/a.mkv"
        var playing: NowPlaying? = at(inside)
        val debrid = FollowedFilm(at(outside), insideBox = false) { playing }
        assertEquals(outside, debrid.current()?.url)
        assertFalse(debrid.isOn(at(inside)))
        debrid.leave(at(inside))
        assertEquals(outside, debrid.current()?.url)
        playing = at(outside)
        val usenet = FollowedFilm(at(inside), insideBox = true) { playing }
        assertNull("it is gone once the player reads from elsewhere", usenet.current())
    }

    @Test fun `a player that can't answer changes nothing`() {
        val film = FollowedFilm(at("one"), insideBox = true) { error("busy") }
        assertEquals("one", film.current()?.url)
    }

    @Test fun `inside the box it ends with the player or its next film`() {
        val left = FollowedFilm(at("one"), insideBox = true) { at("one") }
        assertEquals("one", left.current()?.url)
        left.leave(at("one"))
        assertNull(left.current())
        var playing: NowPlaying? = at("one")
        val moved = FollowedFilm(at("one"), insideBox = true) { playing }
        playing = null
        assertNull(moved.current())
        playing = at("one")
        assertNull("over stays over", moved.current())
    }
}
