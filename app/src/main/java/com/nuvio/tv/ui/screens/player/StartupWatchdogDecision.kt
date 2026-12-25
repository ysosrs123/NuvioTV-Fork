package com.nuvio.tv.ui.screens.player

/** What the start-up watchdog does at one check when no first frame has rendered yet. */
internal object StartupWatchdogDecision {
    sealed interface Step {
        /** A slow server is still delivering its first data: keep waiting up to its ceiling. */
        data object WaitForData : Step
        /** Buffered data keeps growing: wait one more interval. */
        data object Extend : Step
        /** The server took the request and its read wait has not run out yet: wait one more interval, once. */
        data object WaitForRead : Step
        /** The sound plays but no picture came: restart the video output in place once. */
        data object RestartVideo : Step
        data class Fire(val reason: String) : Step
    }

    /** Playback moved on this far since the last check without a picture: the sound is playing alone. */
    const val PLAYING_WITHOUT_PICTURE_MS = 2_000L

    /** The box's decoder did not come back after a release timed out; not a loading problem. */
    const val DECODER_STUCK = "decoder_stuck"

    /** The box's decoder took the film and never gave a picture back. */
    const val NEVER_DECODED = "video_never_decoded"

    /** Read timeout of the playback HTTP client. */
    const val READ_WAIT_MS = 15_000L

    /** Buffered this far ahead with an open decoder and still no picture: the decoder is fed but cannot show it. */
    const val WELL_AHEAD_MS = 10_000L

    /** With the player's loading stopped, this much counts as fed too: a small box's buffer can be full at 5 s. */
    const val FULL_BUFFER_MIN_MS = 2_000L

    /** Bytes read since the last check that count as the stream still arriving, though nothing is buffered yet. */
    const val MIN_PROGRESS_BYTES = 1L shl 20

    /**
     * Counted this far ahead while the player stopped loading, real data takes far more than [HOLLOW_MAX_BYTES]
     * (ten minutes at under 1 Mbps). Less than that means a load ended without media, often a refused read.
     */
    const val HOLLOW_AHEAD_MS = 600_000L
    const val HOLLOW_MAX_BYTES = 64L shl 20

    fun next(
        elapsedMs: Long,
        intervalMs: Long,
        ceilingMs: Long,
        slowStart: Boolean,
        bufferedAheadMs: Long,
        lastBufferedAheadMs: Long,
        ready: Boolean,
        playing: Boolean,
        positionMs: Long,
        lastPositionMs: Long,
        videoRestarted: Boolean,
        tracksRead: Boolean,
        hasVideoTrack: Boolean,
        videoSelected: Boolean,
        playbackThreadAnswers: Boolean = true,
        videoFileWithUnreadPicture: Boolean = false,
        videoDecoderOpened: Boolean = false,
        openRequestAgeMs: Long? = null,
        loadErrorSeen: Boolean = false,
        readWaitGiven: Boolean = false,
        bytesSinceLastCheck: Long = 0L,
        /** The stream's first bytes came in since the last check: a slow link that has just started answering. */
        firstDataSinceLastCheck: Boolean = false,
        decoderOpenedSinceLastCheck: Boolean = false,
        torrentProgressRose: Boolean = false,
        /** Torrent data that came in since the last check, whether or not a whole piece was finished. */
        torrentBytesSinceLastCheck: Long = 0L,
        /** An earlier player's release timed out, so a silent playback thread is a stuck decoder, not a slow server. */
        releaseTimedOutBefore: Boolean = false,
        /** Buffered this far ahead, the player has what it asked for; see [torrentFeedCutoffMs]. */
        torrentCutoffMs: Long = WELL_AHEAD_MS,
        /** The player is still asking for data (its loader runs). */
        playerLoading: Boolean = true,
        /** Bytes read since the watchdog started, null when unknown. */
        bytesSinceStart: Long? = null,
    ): Step {
        if (releaseTimedOutBefore && !playbackThreadAnswers && !ready) return Step.Fire(DECODER_STUCK)
        // No decoder on the box took the picture, so more data only feeds the sound.
        if (tracksRead && hasVideoTrack && !videoSelected) return Step.Fire("video_track_unsupported")
        val anotherIntervalFits = anotherIntervalFits(elapsedMs, intervalMs, ceilingMs)
        if (slowStart && bufferedAheadMs == 0L && !ready && anotherIntervalFits) return Step.WaitForData
        if (ready && playing && hasVideoTrack && videoSelected && !videoRestarted &&
            positionMs - lastPositionMs >= PLAYING_WITHOUT_PICTURE_MS
        ) return Step.RestartVideo
        // The restart did not help and the buffer is counted without the bytes behind it: the source sent no film.
        if (ready && videoRestarted && hasVideoTrack && !playerLoading && bufferedAheadMs >= HOLLOW_AHEAD_MS &&
            bytesSinceStart != null && bytesSinceStart < HOLLOW_MAX_BYTES
        ) return Step.Fire("no_data_buffered")
        // A torrent keeps loading pieces after the player has all it asked for, so its progress only counts while
        // the player is still short of data and still asking for it (a small box's buffer can stop under the cut-off).
        val torrentFeedsPlayer = playerLoading && bufferedAheadMs < torrentCutoffMs &&
            (torrentProgressRose || torrentBytesSinceLastCheck >= MIN_PROGRESS_BYTES)
        val dataFlowing = bufferedAheadMs > lastBufferedAheadMs || (playbackThreadAnswers &&
            (bytesSinceLastCheck >= MIN_PROGRESS_BYTES || firstDataSinceLastCheck || decoderOpenedSinceLastCheck ||
                torrentFeedsPlayer))
        // A viewer's long start buffer is waited for first, as for a torrent.
        val decoderFed = bufferedAheadMs >= maxOf(WELL_AHEAD_MS, torrentCutoffMs) || (!playerLoading && bufferedAheadMs >= FULL_BUFFER_MIN_MS)
        val decoderSilent = tracksRead && hasVideoTrack && videoDecoderOpened && playbackThreadAnswers && !ready && decoderFed
        // Open for a whole interval with plenty to decode and still no picture: more data will not change that.
        if (decoderSilent && !decoderOpenedSinceLastCheck) return Step.Fire(NEVER_DECODED)
        if (dataFlowing && anotherIntervalFits) return Step.Extend
        if (bufferedAheadMs == 0L && !ready && playbackThreadAnswers && !loadErrorSeen && !readWaitGiven &&
            openRequestAgeMs != null && openRequestAgeMs < READ_WAIT_MS && anotherIntervalFits
        ) return Step.WaitForRead
        return Step.Fire(
            when {
                !tracksRead -> "tracks_not_read"
                hasVideoTrack && !videoSelected -> "video_track_unsupported"
                !hasVideoTrack && videoFileWithUnreadPicture -> "video_track_unreadable"
                !hasVideoTrack -> "no_video_track"
                bufferedAheadMs == 0L && !ready && playbackThreadAnswers -> "no_data_buffered"
                decoderSilent -> NEVER_DECODED
                videoDecoderOpened && playbackThreadAnswers && ready && playing && videoRestarted &&
                    bufferedAheadMs >= WELL_AHEAD_MS && positionMs - lastPositionMs >= PLAYING_WITHOUT_PICTURE_MS ->
                    NEVER_DECODED
                else -> "decoder_unresponsive"
            }
        )
    }

    /** Above the start buffer the viewer set, a start that is still not playing is not waiting for data. */
    fun torrentFeedCutoffMs(startBufferMs: Int?): Long =
        maxOf(WELL_AHEAD_MS, (startBufferMs ?: 0).coerceAtLeast(0) + START_BUFFER_MARGIN_MS)

    private const val START_BUFFER_MARGIN_MS = 2_000L

    /**
     * Latest start-up check. A torrent only gets past the normal limit while it keeps feeding the player (see
     * `torrentFeedsPlayer` in [next]), so a large file whose index sits at the far end still starts on a slow swarm.
     */
    fun ceilingMs(slowStart: Boolean, torrent: Boolean): Long = when {
        slowStart || torrent -> SlowStartServer.STARTUP_CEILING_MS
        else -> PlayerRuntimeController.STARTUP_WATCHDOG_CEILING_MS
    }

    /** Counted in whole checks: a check that lands a few milliseconds late still gets the wait that fits. */
    internal fun anotherIntervalFits(elapsedMs: Long, intervalMs: Long, ceilingMs: Long): Boolean {
        if (intervalMs <= 0L) return false
        val checksDone = (elapsedMs + intervalMs / 2) / intervalMs
        return (checksDone + 1) * intervalMs <= ceilingMs
    }

    /**
     * MP4 and QuickTime files whose picture is in a format the reader does not know (Apple ProRes and other editing
     * formats) come back with their sound tracks only, so the tracks show no video at all.
     */
    fun isVideoFileWithUnreadPicture(fileName: String?, streamMimeType: String?): Boolean {
        val mime = streamMimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (mime in MP4_FAMILY_VIDEO_MIMES) return true
        if (mime.startsWith("audio/")) return false
        val name = fileName?.substringBefore('?')?.substringBefore('#')?.lowercase() ?: return false
        return MP4_FAMILY_VIDEO_EXTENSIONS.any { name.endsWith(it) }
    }

    private val MP4_FAMILY_VIDEO_MIMES = setOf("video/quicktime", "video/mp4", "video/x-m4v")
    private val MP4_FAMILY_VIDEO_EXTENSIONS = listOf(".mov", ".qt", ".mp4", ".m4v")
}
