package com.nuvio.tv.ui.screens.player

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotArcGuardsTest {
    private val timeout = listOf("java.io.IOException", "java.net.SocketTimeoutException")

    @Test
    fun aTimeOutWhileConnectingIsUnreachableNotSilent() {
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forLoadFailure(timeout, 0L, connectFailed = true))
        assertEquals(PlayerErrorCause.ServerSilent, PlayerErrorCauses.forLoadFailure(timeout, 0L, connectFailed = false))
        assertEquals(PlayerErrorCause.ServerSilent, PlayerErrorCauses.forLoadFailure(timeout, 25_000L, connectFailed = true))
        assertNull(PlayerErrorCauses.forLoadFailure(timeout, 300_000L, connectFailed = true))
    }

    @Test
    fun connectFailuresAreReadFromTheMessageOfATimeOut() {
        val st = "java.net.SocketTimeoutException"
        assertTrue(PlayerErrorCauses.isConnectFailure(st, "failed to connect to /104.21.1.1 (port 443) from /192.168.1.5 (port 40122) after 6000ms"))
        assertTrue(PlayerErrorCauses.isConnectFailure(st, "Connect timed out"))
        assertTrue(PlayerErrorCauses.isConnectFailure(st, "SSL handshake timed out"))
        assertFalse(PlayerErrorCauses.isConnectFailure(st, "timeout"))
        assertFalse(PlayerErrorCauses.isConnectFailure(st, "Read timed out"))
        assertFalse(PlayerErrorCauses.isConnectFailure(st, null))
        assertTrue(PlayerErrorCauses.isConnectFailure("java.net.ConnectException", "Failed to connect to host/1.2.3.4:443"))
        assertTrue(PlayerErrorCauses.isConnectFailure("java.net.NoRouteToHostException", null))
        assertFalse(PlayerErrorCauses.isConnectFailure("java.net.UnknownHostException", "host"))
        assertFalse(PlayerErrorCauses.isConnectFailure("java.io.EOFException", "failed to connect"))
    }

    @Test
    fun aWrappedConnectFailureIsFound() {
        val wrapped = IOException("load", SocketTimeoutException("failed to connect to /1.2.3.4 (port 443) after 15000ms"))
        assertTrue(PlayerErrorCauses.isConnectFailure(wrapped))
        assertTrue(PlayerErrorCauses.isConnectFailure(IOException(ConnectException("refused"))))
        assertFalse(PlayerErrorCauses.isConnectFailure(IOException(SocketTimeoutException("timeout"))))
    }

    @Test
    fun uncachedIsReadFromTheStreamNameOrDescription() {
        assertTrue(PlayerErrorCauses.isUncachedStream("Cauldron • dmm_hashlist • 1080p • ⏳ Uncached", null))
        assertTrue(PlayerErrorCauses.isUncachedStream("Torrentio", "[RD download] UNCACHED"))
        assertFalse(PlayerErrorCauses.isUncachedStream("Cached - Library", "1080p"))
        assertFalse(PlayerErrorCauses.isUncachedStream("Precached pack", null))
        assertFalse(PlayerErrorCauses.isUncachedStream(null, null))
    }

    @Test
    fun archiveAndProgramFilesAreNotVideo() {
        assertTrue(PlayerErrorCauses.isNotVideoFileName("Club Kid 2026 1080p WEB H264 - CAKES.zipx"))
        assertTrue(PlayerErrorCauses.isNotVideoFileName("Film.2024.1080p.RAR"))
        assertTrue(PlayerErrorCauses.isNotVideoFileName("setup.exe"))
        assertTrue(PlayerErrorCauses.isNotVideoFileName("pack.7z?token=1"))
        assertFalse(PlayerErrorCauses.isNotVideoFileName("Film.2024.1080p.mkv"))
        assertFalse(PlayerErrorCauses.isNotVideoFileName("Disc.iso"))
        assertFalse(PlayerErrorCauses.isNotVideoFileName("noextension"))
        assertFalse(PlayerErrorCauses.isNotVideoFileName(null))
    }

    @Test
    fun theSharperCauseOnlyReplacesTheCardsItCanProve() {
        val c = PlayerErrorCauses
        assertEquals(PlayerErrorCause.DebridUncached, c.sharperCause(PlayerErrorCause.ServerSilent, null, uncached = true, notVideoFile = false))
        assertEquals(PlayerErrorCause.DebridUncached, c.sharperCause(PlayerErrorCause.ServerRefused, 502, uncached = true, notVideoFile = false))
        assertNull(c.sharperCause(PlayerErrorCause.ServerRefused, 404, uncached = true, notVideoFile = false))
        assertNull(c.sharperCause(PlayerErrorCause.ServerUnreachable, null, uncached = true, notVideoFile = false))
        assertNull(c.sharperCause(PlayerErrorCause.ServerSilent, null, uncached = false, notVideoFile = false))
        assertNull(c.sharperCause(null, null, uncached = true, notVideoFile = false))
        assertEquals(PlayerErrorCause.NotVideoFile, c.sharperCause(null, null, uncached = false, notVideoFile = true))
        assertEquals(PlayerErrorCause.NotVideoFile, c.sharperCause(PlayerErrorCause.NotVideo, null, uncached = false, notVideoFile = true))
        assertNull(c.sharperCause(PlayerErrorCause.ServerRefused, 403, uncached = false, notVideoFile = true))
    }

    @Test
    fun theNewCausesBlockSend() {
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.DebridUncached, 502))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.DebridUncached))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.NotVideoFile))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerSilent))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.NotVideo))
        assertEquals("debrid_uncached", PlayerErrorCause.DebridUncached.key)
        assertEquals("not_video_file", PlayerErrorCause.NotVideoFile.key)
    }

    @Test
    fun aHostThatFailsTwiceInARowWithNoDataSinceIsUnreachable() {
        val watch = ConnectWatch()
        watch.onConnectFailed("cdn.example")
        assertFalse(watch.unreachableSince(1_000L))
        watch.onConnectFailed("cdn.example")
        assertTrue(watch.unreachableSince(1_000L))
        watch.onConnected("cdn.example")
        assertFalse(watch.unreachableSince(1_000L))
    }

    @Test
    fun anotherRouteThatConnectsClearsTheHost() {
        val watch = ConnectWatch()
        repeat(3) {
            watch.onConnectFailed("cdn.example")
            watch.onConnected("cdn.example")
        }
        assertFalse(watch.unreachableSince(1_000L))
    }

    @Test
    fun dataAfterTheStallMeansTheServerIsWorking() {
        val watch = ConnectWatch()
        watch.onConnectFailed("cdn.example")
        watch.onConnectFailed("cdn.example")
        watch.onAnswer(307, 5_000L)
        assertTrue(watch.unreachableSince(1_000L))
        watch.onAnswer(206, 5_000L)
        assertFalse(watch.unreachableSince(1_000L))
        assertTrue(watch.unreachableSince(6_000L))
        watch.reset()
        assertFalse(watch.unreachableSince(6_000L))
    }

    @Test
    fun theStallCheckWaitsTenSeconds() {
        val c = PlayerErrorCauses
        assertTrue(c.stallIsUnreachable(waiting = true, sinceMs = 1_000L, nowMs = 11_000L, unreachableSince = true))
        assertFalse(c.stallIsUnreachable(waiting = true, sinceMs = 1_000L, nowMs = 10_999L, unreachableSince = true))
        assertFalse(c.stallIsUnreachable(waiting = false, sinceMs = 1_000L, nowMs = 60_000L, unreachableSince = true))
        assertFalse(c.stallIsUnreachable(waiting = true, sinceMs = 0L, nowMs = 60_000L, unreachableSince = true))
        assertFalse(c.stallIsUnreachable(waiting = true, sinceMs = 1_000L, nowMs = 60_000L, unreachableSince = false))
    }
}
