package com.nuvio.tv.core.player

/**
 * Rejects a "stream" that is really a provider error card: debrid services and
 * scrapers sometimes answer with HTTP 200 and a small playable MP4 whose
 * content is an error message, so the only tell is the shape of the file.
 *
 * An absolute size floor is used rather than a ratio against the advertised
 * size, because a season pack that serves one episode is a legitimate small
 * ratio, and some sources declare no size at all. The advertised size is used
 * only before the running time is known, and only together with the floor.
 *
 * The floor only applies when the title's metadata says it should be long, so
 * clips and extras are never judged. With no runtime known, only a file whose
 * size cannot fit its decoded length is rejected.
 *
 * Upstream: NuvioMedia/NuvioTV. Licensed under GPL-3.0.
 */
object PlaceholderStreamPolicy {

    /**
     * Files at or below this are not video anyone asked for. The largest placeholder
     * observed is a 7.7 MB debrid "not ready" clip served for a 3 GB episode; 16 MB leaves
     * twice that as headroom. Only judged for titles of 20 minutes or more (or, with no running
     * time, against the size the add-on listed), where 16 MB would be about 100 kbit/s.
     */
    const val MIN_PLAUSIBLE_BYTES = 16L * 1024L * 1024L

    /**
     * With no running time, a film or episode is judged only when the add-on listed its size and
     * the server sent less than this share of it: a short real file listed at its own size plays.
     */
    const val MAX_SHARE_OF_LISTED_PERCENT = 1L

    /**
     * A first answer smaller than this is a playlist, a redirect page or an error text, not a notice clip (those run
     * 5 to 8 MB). The size rule leaves it to the player, which opens a playlist as HLS and names anything else;
     * a notice clip this small would still be caught once the player reaches READY.
     */
    const val MIN_NOTICE_CLIP_BYTES = 256L * 1024L

    /** Add-ons round the size they list, so a file this close to it is the listed one. */
    const val LISTED_SIZE_TOLERANCE_PERCENT = 5L

    /**
     * The runtime guard. Only titles the metadata says run longer than this are
     * subject to the floor, so clips and extras are never judged.
     */
    const val MIN_GUARDED_RUNTIME_MS = 20L * 60L * 1000L

    /**
     * A file shorter than this, for a title whose metadata says it is feature length,
     * is an error card rather than the feature. Deliberately far below any real
     * content so a mis-scraped runtime cannot cause a rejection on its own.
     */
    const val MIN_PLAUSIBLE_DURATION_MS = 3L * 60L * 1000L

    /**
     * Fraction of the expected runtime below which a file is not the title, used only
     * alongside [MIN_PLAUSIBLE_DURATION_MS]; both must agree before a duration verdict
     * is returned.
     */
    const val MAX_IMPLAUSIBLE_DURATION_RATIO = 0.33

    /**
     * Average bitrate above which a short decoded length cannot be the file that was
     * sized: a UHD Blu-ray remux peaks near 128 Mbit/s, so 1 Gbit/s is ~8x above any
     * real stream. Only judged for lengths under [MIN_PLAUSIBLE_DURATION_MS]; needs no
     * runtime, so an error card read against a film's size (19.7 GB in 8 s) is caught.
     */
    const val MAX_PLAUSIBLE_BITS_PER_SECOND = 1_000_000_000L

    /**
     * An episode file this many times the expected runtime, and at least [MIN_EXTRA_LONG_DURATION_MS] longer, is
     * likely another title served in its place. Only the report check uses it: the runtime can be the show's usual
     * length, so a long finale looks the same and must still play.
     */
    const val MIN_IMPLAUSIBLE_LONG_RATIO = 1.6
    const val MIN_EXTRA_LONG_DURATION_MS = 25L * 60L * 1000L

    /** A double episode lands near twice the runtime; lengths within this share of that are left alone. */
    const val DOUBLE_EPISODE_TOLERANCE = 0.05

    fun isFarLongerThanEpisode(durationMs: Long, expectedRuntimeMs: Long): Boolean {
        if (expectedRuntimeMs < MIN_RUNTIME_FOR_LONG_CHECK_MS) return false
        if (durationMs < expectedRuntimeMs * MIN_IMPLAUSIBLE_LONG_RATIO) return false
        if (durationMs - expectedRuntimeMs < MIN_EXTRA_LONG_DURATION_MS) return false
        val double = expectedRuntimeMs * 2.0
        return kotlin.math.abs(durationMs - double) > double * DOUBLE_EPISODE_TOLERANCE
    }

    private const val MIN_RUNTIME_FOR_LONG_CHECK_MS = 20L * 60L * 1000L

    sealed interface Verdict {
        /** Nothing suspicious, or not enough information to judge. Play it. */
        data object Accept : Verdict

        /** [reason] is logged and shown; a silent rejection would be worse than none. */
        data class Reject(val reason: Reason, val detail: String) : Verdict
    }

    enum class Reason {
        /** Content-Length is implausibly small for a feature-length title. */
        ImplausibleSize,

        /** Decoded duration is a small fraction of the expected runtime. */
        ImplausibleDuration,

        /** Content-Length is far too large for the short decoded duration. */
        ImplausibleBitrate
    }

    /**
     * Whether a verdict at the first READY stops playback. The duration reject waits for the progress
     * tick; a bitrate reject only stops a film or episode (a TS recording with a reset clock or a broken
     * header length elsewhere is only logged).
     */
    fun stopsAtReady(verdict: Verdict, filmOrEpisode: Boolean): Boolean = when {
        verdict !is Verdict.Reject -> false
        verdict.reason == Reason.ImplausibleDuration -> false
        verdict.reason == Reason.ImplausibleBitrate -> filmOrEpisode
        else -> true
    }

    /**
     * The size rule alone, for the moment the first response gives the real total length, so a notice
     * clip is caught before the start times out. Null when it does not apply or was already decided.
     * Before the running time is known, a film or numbered episode is judged against the size its
     * add-on listed instead (see [MAX_SHARE_OF_LISTED_PERCENT]).
     */
    fun rejectOnFirstLength(
        contentLengthBytes: Long?,
        expectedRuntimeMs: Long?,
        alreadyDecided: Boolean,
        filmOrEpisode: Boolean = false,
        listedBytes: Long? = null
    ): Verdict.Reject? {
        if (alreadyDecided) return null
        if (contentLengthBytes != null && contentLengthBytes in 1L until MIN_NOTICE_CLIP_BYTES) return null
        if (expectedRuntimeMs == null) {
            if (!filmOrEpisode || listedBytes == null || contentLengthBytes == null) return null
            if (contentLengthBytes !in 1L..MIN_PLAUSIBLE_BYTES) return null
            if (contentLengthBytes * 100L >= listedBytes * MAX_SHARE_OF_LISTED_PERCENT) return null
            return Verdict.Reject(
                Reason.ImplausibleSize,
                "${contentLengthBytes / 1024L} KB served, ${listedBytes / (1024L * 1024L)} MB listed"
            )
        }
        val verdict = evaluate(contentLengthBytes, durationMs = null, expectedRuntimeMs = expectedRuntimeMs)
        return (verdict as? Verdict.Reject)?.takeIf { it.reason == Reason.ImplausibleSize }
    }

    /**
     * Whether the server sent the very file the add-on listed, such as a film's trailer. A provider puts its notice
     * in place of the listed file, so the notice never has that size; a listing as small as a notice proves nothing.
     */
    fun isFileAsListed(contentLengthBytes: Long?, listedBytes: Long?): Boolean {
        if (contentLengthBytes == null || listedBytes == null) return false
        if (contentLengthBytes <= MIN_PLAUSIBLE_BYTES || listedBytes <= MIN_PLAUSIBLE_BYTES) return false
        return kotlin.math.abs(contentLengthBytes - listedBytes) <= listedBytes / 100L * LISTED_SIZE_TOLERANCE_PERCENT
    }

    /**
     * @param contentLengthBytes actual bytes the server declared for the file being
     *   played, or null when unknown. NOT the advertised/label size.
     * @param durationMs decoded duration once known, or null before prepare.
     * @param expectedRuntimeMs runtime from the title's metadata, or null when unknown.
     */
    fun evaluate(
        contentLengthBytes: Long?,
        durationMs: Long?,
        expectedRuntimeMs: Long?
    ): Verdict {
        if (contentLengthBytes != null && contentLengthBytes > 0L &&
            durationMs != null && durationMs in 1L until MIN_PLAUSIBLE_DURATION_MS &&
            contentLengthBytes * 8_000L / durationMs > MAX_PLAUSIBLE_BITS_PER_SECOND
        ) {
            return Verdict.Reject(
                reason = Reason.ImplausibleBitrate,
                detail = "${contentLengthBytes / (1024L * 1024L)} MB in ${durationMs / 1000L}s"
            )
        }

        // Otherwise no runtime, no verdict: without it we cannot tell a clip from an error card.
        if (expectedRuntimeMs == null || expectedRuntimeMs < MIN_GUARDED_RUNTIME_MS) {
            return Verdict.Accept
        }

        if (contentLengthBytes != null &&
            contentLengthBytes > 0L &&
            contentLengthBytes <= MIN_PLAUSIBLE_BYTES
        ) {
            return Verdict.Reject(
                reason = Reason.ImplausibleSize,
                detail = "${contentLengthBytes / 1024L} KB for a " +
                    "${expectedRuntimeMs / 60000L} min title"
            )
        }

        if (durationMs != null && durationMs > 0L) {
            val tooShortAbsolute = durationMs < MIN_PLAUSIBLE_DURATION_MS
            val tooShortRelative = durationMs < expectedRuntimeMs * MAX_IMPLAUSIBLE_DURATION_RATIO
            if (tooShortAbsolute && tooShortRelative) {
                return Verdict.Reject(
                    reason = Reason.ImplausibleDuration,
                    detail = "${durationMs / 1000L}s of a " +
                        "${expectedRuntimeMs / 60000L} min title"
                )
            }
        }

        return Verdict.Accept
    }
}
