package com.nuvio.tv.ui.screens.player.iec

/**
 * What the TrueHD keep-alive writes while playback holds: TrueHD silence in the film's own rate and layout, so the
 * receiver keeps decoding a real stream. Atmos on IEC bursts gets 7.1 silence too: receivers report pause bursts as
 * no signal and drop out of Atmos until they lock again ([atmosPauseBursts] brings the pause bursts back). Atmos on a
 * Dolby MAT output, a rate family the carrier does not run, or an unknown layout keep the empty MAT frames, which
 * never change the receiver's mode.
 *
 * Not thread safe: the sink uses it under its write lock.
 */
internal class TrueHdKeepAliveFiller(
    private val iecBursts: Boolean,
    private val carrierSampleRate: Int,
    private val carrierFrameBytes: Int,
    private val atmosPauseBursts: Boolean = false
) {
    enum class Kind(val label: String) { EMPTY("empty_mat"), SILENCE("silence"), PAUSE("atmos_pause") }

    var kind: Kind = Kind.EMPTY
        private set
    private var ratebits = NOT_MATCHED
    private var substreams = NOT_MATCHED
    private var atmos = false
    private var feeder: TrueHdSilenceFeeder? = null
    private var layout: TrueHdSilence.Layout? = null
    private var staticFrame: ByteArray? = null
    private var empty: ByteArray? = null
    private var lastSilenceFrame: ByteArray? = null

    val label: String
        get() = "kind=${kind.label} ratebits=$ratebits substreams=$substreams atmos=$atmos"

    fun matches(ratebits: Int, substreams: Int, atmos: Boolean): Boolean =
        ratebits == this.ratebits && substreams == this.substreams && atmos == this.atmos

    /** Follows the film's last major sync. True when the stream changed. */
    fun match(ratebits: Int, substreams: Int, atmos: Boolean): Boolean {
        if (matches(ratebits, substreams, atmos)) return false
        this.ratebits = ratebits
        this.substreams = substreams
        this.atmos = atmos
        val layout = TrueHdSilence.layoutForSubstreams(substreams)
        kind = when {
            atmos && iecBursts && atmosPauseBursts -> Kind.PAUSE
            atmos && !iecBursts -> Kind.EMPTY
            layout == null || !carrierRuns(ratebits) -> Kind.EMPTY
            else -> Kind.SILENCE
        }
        this.layout = if (kind == Kind.SILENCE) layout else null
        feeder = if (kind == Kind.SILENCE) TrueHdSilenceFeeder(ratebits, layout!!) else null
        lastSilenceFrame = null
        staticFrame = when (kind) {
            Kind.PAUSE -> Iec61937Packer.packTrueHdPauseFrame(carrierFrameBytes, carrierSampleRate, encodedRate(ratebits))
            Kind.EMPTY -> emptyFrame()
            Kind.SILENCE -> null
        }
        return true
    }

    /** The film stopped: the next silence frame starts with the zero guard and a major sync. */
    fun startHold() {
        feeder?.resetToMajorSync()
    }

    /** The next whole frame to write. A silence frame stays valid until the next call. */
    fun nextFrame(): ByteArray {
        val source = feeder ?: return staticFrame ?: emptyFrame()
        lastSilenceFrame?.let { source.recycleFrame(it) }
        val mat = source.nextFrame()
        val frame = if (iecBursts) Iec61937Packer.packTrueHdInPlace(mat) else mat
        lastSilenceFrame = frame
        return frame
    }

    /**
     * Frames the caller keeps, for the lead-in after a seek. Silence comes from a feeder of its own, so it starts with
     * the guard and a major sync and the hold's own silence carries on undisturbed while the lead-in waits.
     */
    fun leadInFrames(count: Int): List<ByteArray> {
        val shape = layout
        if (feeder == null || shape == null) return List(count) { (staticFrame ?: emptyFrame()).copyOf() }
        val lead = TrueHdSilenceFeeder(ratebits, shape)
        return List(count) {
            val mat = lead.nextFrame()
            if (iecBursts) Iec61937Packer.packTrueHdInPlace(mat) else mat
        }
    }

    /** The empty MAT frame, for a short gap while the film plays: it costs the receiver nothing to step over. */
    fun emptyFrame(): ByteArray = empty ?: run {
        val frame = TrueHdMatPacker.paddingOnlyFrame()
        (if (iecBursts) Iec61937Packer.packTrueHdInPlace(frame) else frame).also { empty = it }
    }

    private fun carrierRuns(ratebits: Int): Boolean {
        val streamIs44k = (ratebits and 8) != 0
        val carrierIs44k = carrierSampleRate % 44_100 == 0
        return streamIs44k == carrierIs44k
    }

    private companion object {
        const val NOT_MATCHED = -1

        fun encodedRate(ratebits: Int): Int =
            (if ((ratebits and 8) != 0) 44_100 else 48_000) shl (ratebits and 7).coerceAtMost(2)
    }
}
