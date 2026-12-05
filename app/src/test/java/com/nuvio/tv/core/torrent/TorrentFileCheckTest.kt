package com.nuvio.tv.core.torrent

import com.nuvio.engine.NuvioTorrentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileCheckTest {
    private fun file(index: Int, path: String, size: Long) = NuvioTorrentFile(index, 0L, size, path, false)

    @Test
    fun `a video pick is kept`() {
        val files = listOf(file(0, "Film/Film.mkv", 4_000L), file(1, "Film/Film.nfo", 1L))
        assertEquals(TorrentFileCheck.Keep, checkTorrentFile(files, 0, null))
    }

    @Test
    fun `an archive alone stops the start`() {
        val files = listOf(file(0, "Club Kid 2026 1080p WEB H264 - CAKES.zipx", 2_000L))
        assertEquals(
            TorrentFileCheck.NoVideo("Club Kid 2026 1080p WEB H264 - CAKES.zipx"),
            checkTorrentFile(files, 0, null)
        )
    }

    @Test
    fun `an archive pick moves to the largest video`() {
        val files = listOf(
            file(0, "Pack/Pack.rar", 9_000L),
            file(1, "Pack/Sample/sample.mkv", 50L),
            file(2, "Pack/Film.mp4", 3_000L)
        )
        assertEquals(TorrentFileCheck.Switch(2, "Pack/Film.mp4"), checkTorrentFile(files, 0, null))
    }

    @Test
    fun `the hinted video wins over a larger one`() {
        val files = listOf(
            file(0, "Show/readme.txt", 1L),
            file(1, "Show/S01E01.mkv", 3_000L),
            file(2, "Show/S01E02.mkv", 4_000L)
        )
        assertEquals(TorrentFileCheck.Switch(1, "Show/S01E01.mkv"), checkTorrentFile(files, 0, "s01e01.mkv"))
    }

    @Test
    fun `unknown or missing extensions are left alone`() {
        val files = listOf(file(0, "Film/Film", 4_000L), file(1, "Film/Film.iso", 5_000L))
        assertEquals(TorrentFileCheck.Keep, checkTorrentFile(files, 0, null))
        assertEquals(TorrentFileCheck.Keep, checkTorrentFile(files, 1, null))
        assertEquals(TorrentFileCheck.Keep, checkTorrentFile(files, 7, null))
    }

    @Test
    fun `split archive parts and programs are not video`() {
        assertTrue(isNonVideoTorrentPath("a/b.r01"))
        assertTrue(isNonVideoTorrentPath("a/b.001"))
        assertTrue(isNonVideoTorrentPath("a/b.EXE"))
        assertTrue(isNonVideoTorrentPath("a/b.mkv.lnk"))
        assertFalse(isNonVideoTorrentPath("a/b.mkv"))
        assertFalse(isNonVideoTorrentPath("a/b.m2ts"))
    }

    @Test
    fun `the message carries the file name for the card`() {
        val message = torrentNoVideoMessage("Folder/Club Kid.zipx")
        assertTrue(isTorrentNoVideoMessage(message))
        assertEquals("Club Kid.zipx", torrentNoVideoFileName(message))
        assertNull(torrentNoVideoFileName(TorrentNoVideoMessage))
        assertFalse(isTorrentNoVideoMessage("No such file or directory"))
    }
    @Test
    fun `an episode in a season pack is matched by its number, never guessed`() {
        val pack = listOf(
            file(0, "Show S01/Show.S01.nfo", 1L),
            file(1, "Show S01/Show.S01E01.mkv", 3_000L),
            file(2, "Show S01/Show.S01E02.mkv", 4_000L),
            file(3, "Show S01/Show.1x03.mkv", 3_500L)
        )
        assertEquals(TorrentFileCheck.Switch(1, "Show S01/Show.S01E01.mkv"), checkTorrentFile(pack, 0, null, 1, 1))
        assertEquals(TorrentFileCheck.Switch(3, "Show S01/Show.1x03.mkv"), checkTorrentFile(pack, 0, null, 1, 3))
        assertEquals(TorrentFileCheck.NoVideo("Show S01/Show.S01.nfo"), checkTorrentFile(pack, 0, null, 1, 9))
        assertEquals(TorrentFileCheck.NoVideo("Show S01/Show.S01.nfo"), checkTorrentFile(pack, 0, null, 1, 10))
    }

    @Test
    fun `an episode torrent with one video plays it whatever its name`() {
        val files = listOf(file(0, "Ep/readme.txt", 1L), file(1, "Ep/episode.mkv", 3_000L))
        assertEquals(TorrentFileCheck.Switch(1, "Ep/episode.mkv"), checkTorrentFile(files, 0, null, 2, 5))
    }
}
