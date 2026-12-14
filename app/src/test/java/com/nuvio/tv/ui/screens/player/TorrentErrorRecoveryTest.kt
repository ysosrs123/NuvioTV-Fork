package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.player.TorrentErrorRecovery.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class TorrentErrorRecoveryTest {

    @Test
    fun `first error after the first frame adds the torrent again`() {
        assertEquals(
            Action.Recover,
            TorrentErrorRecovery.decide(firstFrameRendered = true, recoveryUsed = false, canRecover = true)
        )
    }

    @Test
    fun `second error moves on to the next source`() {
        assertEquals(
            Action.NextSource,
            TorrentErrorRecovery.decide(firstFrameRendered = true, recoveryUsed = true, canRecover = true)
        )
        assertEquals(
            Action.NextSource,
            TorrentErrorRecovery.decide(firstFrameRendered = false, recoveryUsed = true, canRecover = true)
        )
    }

    @Test
    fun `error before the first frame keeps the error card`() {
        assertEquals(
            Action.ShowError,
            TorrentErrorRecovery.decide(firstFrameRendered = false, recoveryUsed = false, canRecover = true)
        )
        assertEquals(
            Action.ShowError,
            TorrentErrorRecovery.decide(firstFrameRendered = false, recoveryUsed = false, canRecover = false)
        )
    }

    @Test
    fun `moves on when the torrent cannot be added again`() {
        assertEquals(
            Action.NextSource,
            TorrentErrorRecovery.decide(firstFrameRendered = true, recoveryUsed = false, canRecover = false)
        )
    }

    @Test
    fun `missing or short file before the first frame adds the torrent again once`() {
        for (message in listOf("No such file or directory", "file too short")) {
            assertEquals(
                Action.Recover,
                TorrentErrorRecovery.decide(
                    firstFrameRendered = false,
                    recoveryUsed = false,
                    canRecover = true,
                    fileError = TorrentErrorRecovery.isFileError(message)
                )
            )
        }
    }

    @Test
    fun `a first start refused with Try again is tried once more`() {
        assertEquals(true, TorrentErrorRecovery.retriesFailedStart("Try again", false, false))
        assertEquals(true, TorrentErrorRecovery.retriesFailedStart("No such file or directory", false, false))
    }

    @Test
    fun `a refused start is not tried again after a retry or the first frame`() {
        assertEquals(false, TorrentErrorRecovery.retriesFailedStart("Try again", false, true))
        assertEquals(false, TorrentErrorRecovery.retriesFailedStart("Try again", true, false))
        assertEquals(false, TorrentErrorRecovery.retriesFailedStart("No space left on device", false, false))
        assertEquals(false, TorrentErrorRecovery.retriesFailedStart(null, false, false))
    }

    @Test
    fun `second error before the first frame shows the error card`() {
        assertEquals(
            Action.ShowError,
            TorrentErrorRecovery.decide(
                firstFrameRendered = false,
                recoveryUsed = true,
                canRecover = true,
                fileError = true,
                recoveredBeforeFirstFrame = true
            )
        )
    }

    @Test
    fun `error while playing after a start retry moves on to the next source`() {
        assertEquals(
            Action.NextSource,
            TorrentErrorRecovery.decide(
                firstFrameRendered = true,
                recoveryUsed = true,
                canRecover = true,
                fileError = true,
                recoveredBeforeFirstFrame = true
            )
        )
    }

    @Test
    fun `other errors before the first frame keep the error card`() {
        for (message in listOf("Stream stopped", "No space left on device", "torrent not found", "", null)) {
            assertEquals(
                Action.ShowError,
                TorrentErrorRecovery.decide(
                    firstFrameRendered = false,
                    recoveryUsed = false,
                    canRecover = true,
                    fileError = TorrentErrorRecovery.isFileError(message)
                )
            )
        }
    }

    @Test
    fun `file error without a torrent to add again keeps the error card`() {
        assertEquals(
            Action.ShowError,
            TorrentErrorRecovery.decide(
                firstFrameRendered = false,
                recoveryUsed = false,
                canRecover = false,
                fileError = true
            )
        )
    }

    @Test
    fun `file errors are found inside a longer engine message`() {
        assertEquals(true, TorrentErrorRecovery.isFileError("file_read: No such file or directory"))
        assertEquals(true, TorrentErrorRecovery.isFileError("File Too Short"))
        assertEquals(true, TorrentErrorRecovery.isFileError("mismatching file size"))
        assertEquals(true, TorrentErrorRecovery.isFileError("Input/output error"))
        assertEquals(false, TorrentErrorRecovery.isFileError("Connection timed out"))
    }

    @Test
    fun `the engine's try again before the first frame adds the torrent again once`() {
        for (message in listOf("Try again", "try again (os error 11)", "Resource temporarily unavailable")) {
            assertEquals(
                Action.Recover,
                TorrentErrorRecovery.decide(
                    firstFrameRendered = false,
                    recoveryUsed = false,
                    canRecover = true,
                    fileError = TorrentErrorRecovery.isFileError(message)
                )
            )
        }
        assertEquals(
            Action.ShowError,
            TorrentErrorRecovery.decide(
                firstFrameRendered = false,
                recoveryUsed = true,
                canRecover = true,
                fileError = TorrentErrorRecovery.isFileError("Try again"),
                recoveredBeforeFirstFrame = true
            )
        )
    }

    @Test
    fun `a sentence that only mentions trying again is not the engine's try again`() {
        assertEquals(false, TorrentErrorRecovery.isFileError("Host not found (non-authoritative), try again later"))
        assertEquals(false, TorrentErrorRecovery.isFileError("Please try again"))
    }

    @Test
    fun `another file of the same torrent gets its own recovery`() {
        val episode1 = TorrentRetryTarget("abc", 17)
        assertEquals(episode1, TorrentErrorRecovery.keyForStart(episode1, TorrentRetryTarget("abc", 17)))
        assertEquals(null, TorrentErrorRecovery.keyForStart(episode1, TorrentRetryTarget("abc", 18)))
        assertEquals(null, TorrentErrorRecovery.keyForStart(episode1, TorrentRetryTarget("def", 17)))
        assertEquals(null, TorrentErrorRecovery.keyForStart(null, TorrentRetryTarget("abc", 17)))
        assertEquals(
            TorrentRetryTarget("abc", null),
            TorrentErrorRecovery.keyForStart(TorrentRetryTarget("abc", null), TorrentRetryTarget("abc", null))
        )
    }

    @Test
    fun `no space is found in the room check and in the engine's own message`() {
        assertEquals(true, TorrentErrorRecovery.isNoSpace(com.nuvio.tv.core.torrent.TorrentNoRoomMessage))
        assertEquals(true, TorrentErrorRecovery.isNoSpace("file_write: No space left on device"))
        assertEquals(false, TorrentErrorRecovery.isNoSpace("No such file or directory"))
        assertEquals(false, TorrentErrorRecovery.isNoSpace(null))
    }

    @Test
    fun `a first start that runs out of room gets the no space text`() {
        assertEquals(
            R.string.player_error_torrent_no_space,
            torrentStartFailureTextRes("file_write: No space left on device")
        )
        assertEquals(
            R.string.player_error_torrent_no_space,
            torrentStartFailureTextRes(com.nuvio.tv.core.torrent.TorrentNoRoomMessage)
        )
        assertEquals(R.string.player_error_failed_start_torrent, torrentStartFailureTextRes("timed out"))
        assertEquals(R.string.player_error_failed_start_torrent, torrentStartFailureTextRes(null))
        assertEquals(R.string.player_error_torrent, torrentCardTextRes(R.string.player_error_torrent, "timed out"))
    }
}
