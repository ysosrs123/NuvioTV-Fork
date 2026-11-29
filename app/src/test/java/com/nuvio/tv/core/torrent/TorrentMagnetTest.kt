package com.nuvio.tv.core.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentMagnetTest {
    @Test
    fun `v1 hash and trackers are canonical encoded and deduplicated`() {
        val hash = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val tracker = "udp://tracker.example:80/announce?key=hello world"
        val magnet = buildMagnetUri(hash, listOf("", tracker, " ", tracker))

        assertTrue(magnet.startsWith("magnet:?xt=urn:btih:${hash.lowercase()}"))
        assertEquals(1, magnet.windowed("&tr=".length).count { it == "&tr=" })
        assertTrue(magnet.endsWith("udp%3A%2F%2Ftracker.example%3A80%2Fannounce%3Fkey%3Dhello%20world"))
    }

    @Test
    fun `v2 hash uses multihash topic`() {
        val hash = "a".repeat(64)
        assertTrue(buildMagnetUri(hash, emptyList()).contains("xt=urn:btmh:1220$hash"))
    }

    @Test
    fun `invalid hash is rejected before native work`() {
        assertThrows(IllegalArgumentException::class.java) {
            buildMagnetUri("not-a-hash", emptyList())
        }
    }

    @Test
    fun `base32 hash is converted to hex`() {
        assertEquals(
            "0123456789abcdef0123456789abcdef01234567",
            canonicalInfoHash("AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH")
        )
        assertEquals(
            "c9e15763f722f23e98a29decdfae341b98d53056",
            canonicalInfoHash(" zhqvoy7xelzd5gfctxwn7lrudomnkmcw ")
        )
        assertEquals("0".repeat(40), canonicalInfoHash("A".repeat(32)))
        assertEquals("f".repeat(40), canonicalInfoHash("7".repeat(32)))
        assertTrue(
            buildMagnetUri("AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH", emptyList())
                .startsWith("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567")
        )
    }

    @Test
    fun `hash is taken out of a magnet link or urn`() {
        val v1 = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(v1, canonicalInfoHash("magnet:?xt=urn:btih:${v1.uppercase()}&dn=Some+Film&tr=udp%3A%2F%2Ft.example%3A80"))
        assertEquals(v1, canonicalInfoHash("magnet:?dn=x&xt=urn:btih:AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH"))
        assertEquals(v1, canonicalInfoHash("urn:btih:$v1"))
        assertEquals("b".repeat(64), canonicalInfoHash("magnet:?xt=urn:btmh:1220${"b".repeat(64)}&dn=x"))
    }

    @Test
    fun `the log names the shape of a refused hash, the screen does not`() {
        fun refusal(value: String) =
            assertThrows(IllegalArgumentException::class.java) { canonicalInfoHash(value) }.message.orEmpty()

        assertEquals("none", infoHashShape(""))
        assertEquals("none", infoHashShape("   "))
        assertEquals("9", infoHashShape("abc123def"))
        assertEquals("9 in a link", infoHashShape("magnet:?xt=urn:btih:abc123def&dn=secret-name"))
        assertEquals("a link without one", infoHashShape("magnet:?dn=secret-name&tr=udp://t.example"))
        val refused = listOf("", "abc123def", "magnet:?xt=urn:btih:abc123def&dn=secret-name", "magnet:?dn=secret-name&tr=udp://t.example")
        refused.forEach { value ->
            assertEquals("Torrent info hash must be 40 or 64 hexadecimal characters", refusal(value))
        }
    }

    @Test
    fun `32 characters outside base32 are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            canonicalInfoHash("0123456789abcdef0123456789abcdef")
        }
        assertThrows(IllegalArgumentException::class.java) {
            canonicalInfoHash("AERUKZ4JVPG66AJDIVTYTK6N54ASGRL=")
        }
    }
}
