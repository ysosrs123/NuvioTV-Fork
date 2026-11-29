package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.InternalPlayerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearKeyMpvPolicyTest {

    private val keys = "${"a".repeat(32)}:${"b".repeat(32)}"

    @Test
    fun `MPV decrypts DASH and MP4 only`() {
        assertTrue(ClearKeyMpvPolicy.mpvCanDecrypt("application/dash+xml"))
        assertTrue(ClearKeyMpvPolicy.mpvCanDecrypt("video/mp4"))
        assertTrue(ClearKeyMpvPolicy.mpvCanDecrypt("Video/MP4; codecs=avc1"))
        assertTrue(ClearKeyMpvPolicy.mpvCanDecrypt("audio/mp4"))
        assertFalse(ClearKeyMpvPolicy.mpvCanDecrypt("application/x-mpegURL"))
        assertFalse(ClearKeyMpvPolicy.mpvCanDecrypt("video/x-matroska"))
        assertFalse(ClearKeyMpvPolicy.mpvCanDecrypt("video/mp2t"))
        assertFalse(ClearKeyMpvPolicy.mpvCanDecrypt(null))
    }

    @Test
    fun `a stream without keys keeps the requested engine`() {
        InternalPlayerEngine.values().forEach { engine ->
            assertEquals(engine, ClearKeyMpvPolicy.startEngine(engine, null, "application/x-mpegURL"))
        }
    }

    @Test
    fun `ClearKey starts on ExoPlayer unless MPV is asked for and can decrypt`() {
        val dash = "application/dash+xml"
        assertEquals(
            InternalPlayerEngine.EXOPLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.AUTO, keys, dash)
        )
        assertEquals(
            InternalPlayerEngine.EXOPLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.EXOPLAYER, keys, dash)
        )
        assertEquals(
            InternalPlayerEngine.MVP_PLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.MVP_PLAYER, keys, dash)
        )
        assertEquals(
            InternalPlayerEngine.MVP_PLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.MVP_PLAYER, keys, "video/mp4")
        )
        assertEquals(
            InternalPlayerEngine.EXOPLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.MVP_PLAYER, keys, "application/x-mpegURL")
        )
        assertEquals(
            InternalPlayerEngine.EXOPLAYER,
            ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.MVP_PLAYER, keys, null)
        )
    }

    @Test
    fun `keys MPV cannot be given keep ClearKey on ExoPlayer`() {
        val dash = "application/dash+xml"
        listOf("", "not-a-key", "eyJrdHkiOiJvY3QifQ:abc", "0123456789abcdef0123456789abcde:0123456789abcdef0123456789abcdef").forEach { bad ->
            assertFalse(ClearKeyMpvPolicy.mpvCanPlay(bad, dash))
            assertEquals(InternalPlayerEngine.EXOPLAYER, ClearKeyMpvPolicy.startEngine(InternalPlayerEngine.MVP_PLAYER, bad, dash))
        }
        assertTrue(ClearKeyMpvPolicy.mpvCanPlay(keys, dash))
        assertFalse(ClearKeyMpvPolicy.mpvCanPlay(keys, "application/x-mpegURL"))
    }
}
