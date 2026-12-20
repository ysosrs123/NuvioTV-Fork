package com.nuvio.tv.core.torrent

import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentEngineConfigTest {
    @Test
    fun `app owned routes disable automatic inactivity expiry`() {
        val stateDirectory = File("state")
        val cacheDirectory = File("cache")

        val uploading = buildTorrentEngineConfig(
            stateDirectory = stateDirectory,
            cacheDirectory = cacheDirectory,
            uploadEnabled = true,
            torrentProfile = TorrentProfile.FAST,
            cacheSize = TorrentCacheSize.GB_5,
            memoryStorageCapacityBytes = MinTorrentMemoryStorageBytes
        )
        val downloadOnly = buildTorrentEngineConfig(
            stateDirectory = stateDirectory,
            cacheDirectory = cacheDirectory,
            uploadEnabled = false,
            torrentProfile = TorrentProfile.SOFT,
            cacheSize = TorrentCacheSize.NONE,
            memoryStorageCapacityBytes = MinTorrentMemoryStorageBytes
        )

        assertEquals(0, uploading.streamInactivityTimeoutMilliseconds)
        assertEquals(NuvioUploadMode.Unlimited, uploading.uploadMode)
        assertEquals(NuvioTorrentProfile.Fast, uploading.torrentProfile)
        assertEquals(TorrentCacheSize.GB_5.bytes, uploading.diskCacheCapacityBytes)
        assertEquals(0, downloadOnly.streamInactivityTimeoutMilliseconds)
        assertEquals(NuvioUploadMode.Disabled, downloadOnly.uploadMode)
        assertEquals(NuvioTorrentProfile.Soft, downloadOnly.torrentProfile)
        assertEquals(0L, downloadOnly.diskCacheCapacityBytes)
        assertEquals(NuvioStorageMode.Disk, uploading.storageMode)
        assertEquals(NuvioStorageMode.Disk, downloadOnly.storageMode)
    }

    @Test
    fun `memory only cache selects engine memory storage`() {
        val config = buildTorrentEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = TorrentProfile.BALANCED,
            cacheSize = TorrentCacheSize.MEMORY_ONLY,
            memoryStorageCapacityBytes = 256L * 1024L * 1024L
        )

        assertEquals(NuvioStorageMode.Memory, config.storageMode)
        assertEquals(256L * 1024L * 1024L, config.memoryStorageCapacityBytes)
        assertEquals(0L, config.diskCacheCapacityBytes)
    }

    @Test
    fun `memory only is offered from 1_5 GB on boxes not low on memory`() {
        val mib = 1024L * 1024L
        assertEquals(false, torrentMemoryOnlyAllowed(1_535L * mib, lowRamDevice = false))
        assertEquals(true, torrentMemoryOnlyAllowed(1_936L * mib, lowRamDevice = false))
        assertEquals(false, torrentMemoryOnlyAllowed(1_936L * mib, lowRamDevice = true))
        assertEquals(true, torrentMemoryOnlyAllowed(3_779L * mib, lowRamDevice = false))
    }

    @Test
    fun `memory storage capacity follows device memory within bounds`() {
        val gib = 1024L * 1024L * 1024L
        assertEquals(MinTorrentMemoryStorageBytes, torrentMemoryStorageCapacityBytes(2L * gib, lowRamDevice = false))
        assertEquals(320L * 1024L * 1024L, torrentMemoryStorageCapacityBytes(2_560L * 1024L * 1024L, lowRamDevice = false))
        assertEquals(MinTorrentMemoryStorageBytes, torrentMemoryStorageCapacityBytes(512L * 1024L * 1024L, lowRamDevice = false))
        assertEquals(MaxTorrentMemoryStorageBytes, torrentMemoryStorageCapacityBytes(8L * gib, lowRamDevice = false))
        assertEquals(MinTorrentMemoryStorageBytes, torrentMemoryStorageCapacityBytes(8L * gib, lowRamDevice = true))
    }

    @Test
    fun `matching unsolicited stop becomes terminal error`() {
        assertEquals(
            TorrentState.Error("stream expired after inactivity"),
            unexpectedStreamStopError(
                requestId = 0L,
                eventStreamId = "stream",
                currentStreamId = "stream",
                message = "stream expired after inactivity",
                fallbackMessage = "unknown"
            )
        )
    }

    @Test
    fun `explicit and stale stops are ignored`() {
        assertNull(unexpectedStreamStopError(7L, "stream", "stream", "stopped", "unknown"))
        assertNull(unexpectedStreamStopError(0L, "old-stream", "stream", "stopped", "unknown"))
    }

    @Test
    fun `blank stop message uses fallback`() {
        assertEquals(
            TorrentState.Error("unknown"),
            unexpectedStreamStopError(0L, "stream", "stream", "  ", "unknown")
        )
    }

    @Test
    fun `global cache pressure does not become terminal error`() {
        assertNull(
            unexpectedTorrentError(
                eventTorrentId = null,
                currentTorrentId = "torrent",
                message = "disk cache budget is exceeded by protected torrent data",
                fallbackMessage = "unknown"
            )
        )
    }

    @Test
    fun `matching unsolicited torrent failure becomes terminal error`() {
        assertEquals(
            TorrentState.Error("file write failed"),
            unexpectedTorrentError("torrent", "torrent", "file write failed", "unknown")
        )
    }

    @Test
    fun `stale torrent failures are ignored`() {
        assertNull(unexpectedTorrentError("old-torrent", "torrent", "failed", "unknown"))
        assertNull(unexpectedTorrentError("torrent", null, "failed", "unknown"))
    }

    @Test
    fun `initial loading progress blends engine bytes and player buffer`() {
        assertEquals(0f, torrentInitialLoadingProgress(0L, 0L, 0L), 0f)
        val engineOnly = torrentInitialLoadingProgress(
            bufferedAheadMs = 0L,
            downloadedBytes = TorrentInitialByteProgressMidpoint,
            deliveredBytes = TorrentInitialByteProgressMidpoint
        )
        assertEquals(0.375f, engineOnly, 0.0001f)
        assertEquals(0.95f, torrentInitialLoadingProgress(60_000L, 0L, 0L), 0.0001f)
    }

    @Test
    fun `payload measurement sums stored bytes of every payload file`() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            File(cacheDirectory, "payload/$TORRENT_ID/season").apply { mkdirs() }
            File(cacheDirectory, "payload/$TORRENT_ID/video.mkv").writeText("12345")
            File(cacheDirectory, "payload/$TORRENT_ID/season/episode.mkv").writeText("123")
            File(cacheDirectory, "state.bin").writeText("ignored")

            assertEquals(8L, measureTorrentPayloadBytes(cacheDirectory) { it.length() })
            assertEquals(0L, measureTorrentPayloadBytes(File(cacheDirectory, "missing")) { it.length() })
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun `nested payload moves to the engine payload directory`() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            val legacy = File(cacheDirectory, "payload/payload/$TORRENT_ID").apply { mkdirs() }
            File(legacy, "video.mkv").writeText("cached")

            migrateNestedPayloadDirectory(cacheDirectory)

            assertEquals("cached", File(cacheDirectory, "payload/$TORRENT_ID/video.mkv").readText())
            assertFalse(File(cacheDirectory, "payload/payload").exists())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun `nested payload never replaces current payload`() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            val current = File(cacheDirectory, "payload/$TORRENT_ID").apply { mkdirs() }
            File(current, "video.mkv").writeText("current")
            val legacy = File(cacheDirectory, "payload/payload/$TORRENT_ID").apply { mkdirs() }
            File(legacy, "video.mkv").writeText("stale")

            migrateNestedPayloadDirectory(cacheDirectory)

            assertEquals("current", File(current, "video.mkv").readText())
            assertFalse(File(cacheDirectory, "payload/payload").exists())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun `missing nested payload leaves cache untouched`() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            migrateNestedPayloadDirectory(cacheDirectory)

            assertTrue(cacheDirectory.listFiles().isNullOrEmpty())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    private companion object {
        const val TORRENT_ID = "0123456789abcdef0123456789abcdef01234567"
    }

    @Test
    fun `start has room on the boxes from the reports`() {
        val mb = 1_000_000L
        val mib = 1024L * 1024L
        assertTrue(torrentStartHasRoom(fileBytes = 567_841_634L, usableBytes = 379 * mb, freeableCacheBytes = 0L))
        assertTrue(torrentStartHasRoom(fileBytes = 1_171 * mib, usableBytes = 1_560 * mb, freeableCacheBytes = 0L))
        assertTrue(torrentStartHasRoom(fileBytes = 9_800 * mb, usableBytes = 200 * mb, freeableCacheBytes = 0L))
    }

    @Test
    fun `start has no room only when the first part cannot be stored`() {
        val mib = 1024L * 1024L
        assertFalse(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 10 * mib, freeableCacheBytes = 0L))
        assertFalse(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 0L, freeableCacheBytes = 63 * mib))
        assertTrue(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 64 * mib, freeableCacheBytes = 0L))
        assertTrue(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 0L, freeableCacheBytes = 900 * mib))
        assertTrue(torrentStartHasRoom(fileBytes = 5 * mib, usableBytes = 6 * mib, freeableCacheBytes = 0L))
        assertFalse(torrentStartHasRoom(fileBytes = 5 * mib, usableBytes = 4 * mib, freeableCacheBytes = 0L))
    }

    @Test
    fun `pieces the engine protects are not counted as room`() {
        val mib = 1024L * 1024L
        assertEquals(0L, freeableCacheBytes(usedBytes = 900 * mib, protectedBytes = 900 * mib))
        assertEquals(100 * mib, freeableCacheBytes(usedBytes = 900 * mib, protectedBytes = 800 * mib))
        assertEquals(0L, freeableCacheBytes(usedBytes = 10 * mib, protectedBytes = 40 * mib))
        assertEquals(0L, freeableCacheBytes(usedBytes = -1L, protectedBytes = -1L))
        assertFalse(
            torrentStartHasRoom(
                fileBytes = 500 * mib,
                usableBytes = 10 * mib,
                freeableCacheBytes = freeableCacheBytes(usedBytes = 900 * mib, protectedBytes = 880 * mib)
            )
        )
    }

    @Test
    fun `a cache figure the engine has not reported yet never blocks a start`() {
        val mib = 1024L * 1024L
        val unreported = startRoomFreeableCacheBytes(statsReported = false, usedBytes = 0L, protectedBytes = 0L)
        assertNull(unreported)
        assertTrue(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 10 * mib, freeableCacheBytes = unreported))
        assertTrue(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 0L, freeableCacheBytes = unreported))
    }

    @Test
    fun `a reported cache figure that is too small still stops a start`() {
        val mib = 1024L * 1024L
        val reported = startRoomFreeableCacheBytes(statsReported = true, usedBytes = 900 * mib, protectedBytes = 880 * mib)
        assertEquals(20 * mib, reported)
        assertFalse(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 10 * mib, freeableCacheBytes = reported))
        val empty = startRoomFreeableCacheBytes(statsReported = true, usedBytes = 0L, protectedBytes = 0L)
        assertEquals(0L, empty)
        assertFalse(torrentStartHasRoom(fileBytes = 500 * mib, usableBytes = 10 * mib, freeableCacheBytes = empty))
    }

    @Test
    fun `unknown sizes never block a start`() {
        assertTrue(torrentStartHasRoom(fileBytes = 0L, usableBytes = 0L, freeableCacheBytes = 0L))
        assertTrue(torrentStartHasRoom(fileBytes = -1L, usableBytes = 0L, freeableCacheBytes = 0L))
        assertTrue(torrentStartHasRoom(fileBytes = 500L * 1024L * 1024L, usableBytes = -1L, freeableCacheBytes = 0L))
    }
    @Test
    fun `cache limit keeps a reserve free only when storage is short`() {
        val mb = 1024L * 1024L
        val gb2 = TorrentCacheSize.GB_2.bytes
        assertEquals(gb2, torrentDiskCacheBytes(gb2, usableBytes = 20_000L * mb, heldBytes = 0L))
        assertEquals(gb2, torrentDiskCacheBytes(gb2, usableBytes = 3_072L * mb, heldBytes = 0L))
        assertEquals(1_591L * mb, torrentDiskCacheBytes(gb2, usableBytes = 2_615L * mb, heldBytes = 0L))
        assertEquals(gb2, torrentDiskCacheBytes(gb2, usableBytes = 2_615L * mb, heldBytes = 1_500L * mb))
        assertEquals(451L * mb, torrentDiskCacheBytes(gb2, usableBytes = 1_475L * mb, heldBytes = 0L))
        assertEquals(0L, torrentDiskCacheBytes(gb2, usableBytes = 600L * mb, heldBytes = 0L))
        assertEquals(gb2, torrentDiskCacheBytes(gb2, usableBytes = -1L, heldBytes = 0L))
        assertEquals(0L, torrentDiskCacheBytes(TorrentCacheSize.NONE.bytes, usableBytes = 100L * mb, heldBytes = 0L))
        assertTrue(torrentCacheSettingFits(gb2, 3_072L * mb))
        assertFalse(torrentCacheSettingFits(gb2, 3_071L * mb))
    }

    @Test
    fun `engine config takes the capped cache size`() {
        val config = buildTorrentEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = TorrentProfile.BALANCED,
            cacheSize = TorrentCacheSize.GB_2,
            memoryStorageCapacityBytes = MinTorrentMemoryStorageBytes,
            diskCacheCapacityBytes = 700L
        )
        assertEquals(700L, config.diskCacheCapacityBytes)
        assertEquals(NuvioStorageMode.Disk, config.storageMode)
    }
    @Test
    fun `the engine starts again for a missing folder or a file error only`() {
        assertNull(engineRestartReason(cacheFolderThere = true, fileErrorSinceStart = false))
        assertEquals("cache folder missing", engineRestartReason(cacheFolderThere = false, fileErrorSinceStart = false))
        assertEquals("file error", engineRestartReason(cacheFolderThere = true, fileErrorSinceStart = true))
        assertTrue(isTorrentFileErrorMessage("Torrent error: No such file or directory"))
        assertTrue(isTorrentFileErrorMessage("file too short"))
        assertFalse(isTorrentFileErrorMessage("No space left on device"))
        assertFalse(isTorrentFileErrorMessage(null))
    }

    @Test
    fun `the engine's try again starts the engine again before the next start`() {
        assertTrue(isTorrentBusyMessage("Try again"))
        assertTrue(isTorrentBusyMessage(" try again (os error 11) "))
        assertTrue(isTorrentBusyMessage("Resource temporarily unavailable"))
        assertTrue(isTorrentFileErrorMessage("Try again"))
        assertFalse(isTorrentBusyMessage("Host not found (non-authoritative), try again later"))
        assertFalse(isTorrentBusyMessage(null))
    }
}
