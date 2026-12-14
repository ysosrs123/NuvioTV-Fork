package com.nuvio.tv.data.repository

import com.nuvio.tv.core.report.RECORDER_EVENT_DETAIL_CHARS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentReportLinesTest {

    private val fullHash = "0123456789abcdef0123456789abcdef01234567"
    private val log = listOf(
        "11-20 10:00:00.123 I/NuvioP2PDiag( 4321): start phase=accepted hash=0123456789ab fileIndex=3 filenameHint=true requestTrackers=2",
        "11-20 10:00:01.000 I/NuvioP2PDiag( 4321): start phase=add_magnet complete elapsedMs=900 torrent=0123456789ab cached=false",
        "11-20 10:00:01.200 I/NuvioP2PDiag( 4321): start phase=prepare_stream complete elapsedMs=950 stream=s9f8e7d6c5b4 selectedFile=3 fileBytes=2147483648",
        "11-20 10:00:09.000 I/NuvioP2PDiag( 4321): event type=TorrentError requestId=7 torrent=0123456789ab stream=s9f8e7d6c5b4 " +
            "message=file error: /data/user/0/com.nuvio.tv.test/cache/nuvio-engine/$fullHash/Some.Movie.2020.1080p.mkv No space left on device",
        "11-20 10:00:09.100 E/PlayerTorrent( 4321): Torrent error: could not open \"Some Movie (2020)\" action=NextSource",
        "11-20 10:00:09.200 W/PlayerTorrent( 4321): TORRENT_RECOVER hash=01234567 positionMs=0 error=Show.Name.S01E02.mkv; removing the torrent and adding it again",
        "11-20 10:00:09.300 I/NuvioP2PDiag( 4321): event type=Info requestId=8 torrent=none stream=none message=urn:btih:ABCDEFGHIJKLMNOPQRSTUVWX23456723 seen",
        "11-20 10:00:09.400 E/NuvioP2PDiag( 4321): start phase=prepare_stream failed elapsedMs=10 error=java.io.IOException: torrent not found"
    )

    @Test fun `no info-hash, id or name survives and the same torrent keeps one label`() {
        val scrubbed = TorrentLogScrub.apply(log)
        val joined = scrubbed.joinToString("\n")
        for (secret in listOf("0123456789ab", "01234567", fullHash, "s9f8e7d6c5b4", "Some", "Movie", "Show.Name", "S01E02", "ABCDEFGHIJ", "/data/user")) {
            assertFalse("$secret survived", secret in joined)
        }
        assertTrue(scrubbed[0].endsWith("start phase=accepted hash=torrent-1 fileIndex=3 filenameHint=true requestTrackers=2"))
        assertTrue(scrubbed[1].endsWith("torrent=torrent-1 cached=false"))
        assertTrue(scrubbed[2].endsWith("stream=stream-1 selectedFile=3 fileBytes=2147483648"))
        assertTrue(scrubbed[3].endsWith("torrent=torrent-1 stream=stream-1 message=file error: file-1 No space left on device"))
        assertTrue(scrubbed[4].endsWith("Torrent error: could not open file-2 action=NextSource"))
        assertTrue(scrubbed[5].endsWith("TORRENT_RECOVER hash=torrent-1 positionMs=0 error=file-3; removing the torrent and adding it again"))
        assertTrue(scrubbed[6].endsWith("torrent=none stream=none message=urn:btih:torrent-2 seen"))
        assertTrue(scrubbed[7].endsWith("error=java.io.IOException: torrent not found"))
        assertTrue(scrubbed.all { it.startsWith("11-20 10:00:") })
    }

    @Test fun `an unquoted engine message loses its file name and peer addresses`() {
        val lines = listOf(
            "11-20 10:00:09.000 E/NuvioP2PDiag( 4321): event type=TorrentError requestId=9 torrent=none stream=none " +
                "message=No video file in Some.Film.2024.1080p.WEB.mkv, peer 203.0.113.7:6881 refused, tracker [2001:db8::1f]:6969 timed out",
            "11-20 10:00:09.100 W/PlayerTorrent( 4321): retry peer=203.0.113.7:51413 again, other 198.51.100.20:6881, local 127.0.0.1:8090"
        )
        val scrubbed = TorrentLogScrub.apply(lines)
        val joined = scrubbed.joinToString("\n")
        for (secret in listOf("Some", "Film", "2024", "203.0.113.7", "6881", "2001:db8", "198.51.100.20")) {
            assertFalse("$secret survived", secret in joined)
        }
        assertTrue(scrubbed[0].endsWith("message=No video file in file-1, peer host-1 refused, tracker host-2 timed out"))
        assertTrue(scrubbed[1].endsWith("retry peer=host-1 again, other host-3, local 127.0.0.1:8090"))
        assertEquals(scrubbed, TorrentLogScrub.apply(scrubbed))
    }

    @Test fun `other lines keep their text and lose only a hash prefix`() {
        val labels = TorrentLogScrub.Labels()
        val plain = "11-20 10:00:00.000 I/SomeScreen( 4321): opened home row 3 of 12"
        assertEquals(plain, TorrentLogScrub.scrub(plain, labels))
        val debrid = "11-20 10:00:00.000 D/TorboxDirect( 4321): resolve: createTorrent hash=0123456789ab..."
        assertEquals("11-20 10:00:00.000 D/TorboxDirect( 4321): resolve: createTorrent hash=torrent-1", TorrentLogScrub.scrub(debrid, labels))
    }

    @Test fun `scrubbing twice changes nothing`() {
        val once = TorrentLogScrub.apply(log)
        assertEquals(once, TorrentLogScrub.apply(once))
    }

    @Test fun `torrent state line has counts and sizes only`() {
        val mb = 1L shl 20
        assertEquals(
            "torrent_state files=12 selected=3 (middle) fileMb=2048 verifiedMb=512 deliveredMb=498 readyMb=40 " +
                "cacheMb=1800 protectedMb=300 limitMb=2048 evictions=4 overBudget=no freeMb=950",
            torrentStateLine(12, 3, 2048 * mb, 512 * mb, 498 * mb, 40 * mb, 1800 * mb, 300 * mb, 2048 * mb, 4, false, 950 * mb)
        )
        assertEquals(
            "torrent_state files=? selected=0 (?) fileMb=? verifiedMb=? deliveredMb=? readyMb=? " +
                "cacheMb=? protectedMb=? limitMb=? evictions=? overBudget=? freeMb=?",
            torrentStateLine(null, 0, null, null, null, null, null, null, null, null, null, null)
        )
        assertTrue(torrentStateLine(1, 0, 1, 1, 1, 1, 1, 1, 1, 0, true, 1).contains("selected=0 (only)"))
        assertTrue(torrentStateLine(1, 0, 1, 1, 1, 1, 1, 1, 1, 0, true, 1, cacheFolder = false).endsWith("freeMb=0 cacheFolder=no"))
        assertTrue(torrentStateLine(5, 4, 1, 1, 1, 1, 1, 1, 1, 0, true, 1).contains("selected=4 (last) "))
        val tb = 1L shl 40
        val longest = torrentStateLine(99_999, 49_999, tb, tb, tb, tb, tb, tb, tb, 99_999, true, tb)
        assertTrue("${longest.length} chars", longest.length <= RECORDER_EVENT_DETAIL_CHARS)
    }

    @Test fun `playback report keeps the newest torrent steps and samples whole`() {
        val sample = "11-20 10:00:05.000 I/NuvioP2PDiag( 4321): sample stream=stream-1 http=2 pendingReads=0 peers=25 seeds=10 " +
            "known=200 downloading=8 downBps=5000000 upBps=0 payloadDown=1234567890 activeTorrents=1 activeStreams=1 " +
            "diskUsed=1234567890 diskProtected=123456789 contiguous=12345678 verified=1234567890 delivered=1234567890 " +
            "demands=1 scheduledPieces=20 blockingPieces=1"
        val lines = buildList {
            add("11-20 10:00:00.000 I/nuvio.tv.test( 4321): Background concurrent copying GC freed 1200(27MB) LOS objects, paused 8ms total 1.2s")
            repeat(PlaybackReportLog.TORRENT_STEP_LINES + 5) { add("11-20 10:00:01.000 I/NuvioP2PDiag( 4321): start phase=step$it complete elapsedMs=$it") }
            repeat(PlaybackReportLog.TORRENT_SAMPLE_LINES + 5) { add(sample) }
            add("11-20 10:00:09.000 W/NuvioP2PDiag( 4321): torrent_state files=12 selected=3 (middle) fileMb=2048")
        }
        val kept = PlaybackReportLog.keep(lines)
        assertEquals(1 + PlaybackReportLog.TORRENT_STEP_LINES + PlaybackReportLog.TORRENT_SAMPLE_LINES, kept.size)
        assertTrue(" GC freed " in kept.first())
        assertTrue(kept.last().endsWith("torrent_state files=12 selected=3 (middle) fileMb=2048"))
        assertTrue(kept[kept.size - 2].endsWith("blockingPieces=1"))
        assertEquals(PlaybackReportLog.TORRENT_SAMPLE_LINES, kept.count { "): sample " in it })
        assertFalse(kept.any { "phase=step0 " in it })
    }

    @Test fun `a burst of engine errors for one torrent gives one state line`() {
        val gate = TorrentStateLineGate()
        assertTrue(gate.take("t1", 1_000L))
        assertEquals(0, (1..490).count { gate.take("t1", 1_000L + it) })
        assertTrue(gate.take("t1", 1_000L + TorrentStateLineGate.QUIET_MS))
    }

    @Test fun `another torrent or a start failure without one still gets its line`() {
        val gate = TorrentStateLineGate()
        assertTrue(gate.take("t1", 1_000L))
        assertTrue(gate.take("t2", 1_001L))
        assertTrue(gate.take(null, 1_002L))
        assertFalse(gate.take(null, 1_003L))
    }

    @Test fun `two sources that fail to start within ten seconds each get their line`() {
        val gate = TorrentStateLineGate()
        assertTrue(gate.take(torrentStateGateKey(null, "AAAA1111"), 1_000L))
        assertTrue(gate.take(torrentStateGateKey(null, "bbbb2222"), 1_500L))
        assertFalse(gate.take(torrentStateGateKey(null, " BBBB2222"), 2_000L))
        assertEquals("t1", torrentStateGateKey("t1", "aaaa1111"))
    }

    @Test fun `a clock that goes back does not hold the next line for good`() {
        val gate = TorrentStateLineGate()
        assertTrue(gate.take("t1", 50_000L))
        assertTrue(gate.take("t1", 10_000L))
    }
}
