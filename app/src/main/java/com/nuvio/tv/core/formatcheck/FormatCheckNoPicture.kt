package com.nuvio.tv.core.formatcheck

/** What the player held when a clip reached its time limit without a first picture and without an error. */
data class NoPictureFacts(
    val state: String,
    val playWhenReady: Boolean,
    val loading: Boolean,
    val bufferedMs: Long,
    val tunnelled: Boolean,
    val hasAudio: Boolean,
    val decoder: String?,
    val mime: String?,
    val codecs: String?,
    val framesIn: Int,
    val framesShown: Int,
    val framesSkipped: Int,
    val framesDropped: Int
)

object FormatCheckNoPicture {
    enum class Kind(val label: String) {
        /** No video decoder was opened. */
        NO_DECODER("no_decoder"),
        /** The decoder was opened and given nothing. */
        NOT_FED("not_fed"),
        /** The decoder took frames and gave none back. */
        DECODER_SILENT("decoder_silent"),
        /** The decoder gave frames back and none reached the screen. */
        NOT_SHOWN("not_shown")
    }

    fun kind(facts: NoPictureFacts): Kind = when {
        facts.decoder.isNullOrBlank() -> Kind.NO_DECODER
        facts.framesIn <= 0 -> Kind.NOT_FED
        facts.framesShown + facts.framesSkipped + facts.framesDropped <= 0 -> Kind.DECODER_SILENT
        else -> Kind.NOT_SHOWN
    }

    /** A Dolby Vision clip whose own decoder opened, took frames and stayed silent says nothing about real films. */
    fun cannotJudge(clip: FormatClip, facts: NoPictureFacts): Boolean =
        clip.dolbyVision && kind(facts) == Kind.DECODER_SILENT

    fun line(clipId: String, facts: NoPictureFacts): String =
        "fc_no_picture clip=${clipId.token()} kind=${kind(facts).label} decoder=${facts.decoder.token()} " +
            "in=${facts.framesIn} shown=${facts.framesShown} skip=${facts.framesSkipped} drop=${facts.framesDropped} " +
            "state=${facts.state.token()} play=${facts.playWhenReady} load=${facts.loading} bufMs=${facts.bufferedMs} " +
            "tunnel=${facts.tunnelled} audio=${facts.hasAudio} mime=${facts.mime.token()} codecs=${facts.codecs.token()}"

    private fun String?.token(): String =
        this?.filter { it.isLetterOrDigit() || it in "._-/+" }?.take(48)?.ifEmpty { null } ?: "none"
}
