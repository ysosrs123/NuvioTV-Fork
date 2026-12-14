package com.nuvio.tv.ui.screens.player

import android.content.Context
import com.nuvio.tv.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One reading of the torrent engine: seeds and peers connected, and the download rate in bytes a second. */
internal data class SwarmSample(val atMs: Long, val seeds: Int, val peers: Int, val bytesPerSecond: Long)

/** The torrent engine's readings over the last minute, plus the one before it that was still in force. */
internal class SwarmWindow {
    private var link: String? = null
    private val samples = ArrayDeque<SwarmSample>()

    @Synchronized
    fun add(link: String, sample: SwarmSample) {
        if (link != this.link) {
            this.link = link
            samples.clear()
        }
        samples.addLast(sample)
        while (samples.size >= 2 && samples[1].atMs <= sample.atMs - TorrentSwarmCheck.WINDOW_MS) samples.removeFirst()
    }

    @Synchronized
    fun recent(): List<SwarmSample> = samples.toList()

    @Synchronized
    fun clear() {
        link = null
        samples.clear()
    }
}

internal data class ThinSwarm(val seeds: Int, val peers: Int, val bitsPerSecond: Long)

/**
 * A torrent that has had at most [MAX_SEEDS] seeds for the whole last minute and sent less than half of what the
 * film needs, while the player had little ahead. A finished download, a short look or an unknown film rate say
 * nothing, so they never count.
 */
internal object TorrentSwarmCheck {
    const val WINDOW_MS = 60_000L
    const val MIN_COVERED_MS = 45_000L
    const val SLOW_COVERED_MS = 30_000L
    const val DEAD_COVERED_MS = 20_000L
    const val MAX_SEEDS = 2
    const val AHEAD_ENOUGH_MS = 30_000L
    private const val DONE_PROGRESS = 0.99f

    fun thin(
        samples: List<SwarmSample>,
        nowMs: Long,
        filmBitsPerSecond: Long?,
        totalProgress: Float,
        bufferedAheadMs: Long,
    ): ThinSwarm? {
        if (filmBitsPerSecond == null || filmBitsPerSecond <= 0L) return null
        if (totalProgress >= DONE_PROGRESS || bufferedAheadMs >= AHEAD_ENOUGH_MS) return null
        val inForce = inForce(samples, nowMs, MIN_COVERED_MS) ?: return null
        val seeds = inForce.maxOf { it.seeds }
        if (seeds > MAX_SEEDS) return null
        val bits = averageBits(inForce, nowMs) ?: return null
        if (bits * 2 >= filmBitsPerSecond) return null
        return ThinSwarm(seeds, inForce.maxOf { it.peers }, bits)
    }

    /**
     * Any number of seeds, but for [SLOW_COVERED_MS] the torrent sent half of what the film needs or less: a swarm
     * that looks healthy and is simply slow.
     */
    fun slow(
        samples: List<SwarmSample>,
        nowMs: Long,
        filmBitsPerSecond: Long?,
        totalProgress: Float,
        bufferedAheadMs: Long,
    ): ThinSwarm? {
        if (totalProgress >= DONE_PROGRESS || bufferedAheadMs >= AHEAD_ENOUGH_MS) return null
        val inForce = inForce(samples, nowMs, SLOW_COVERED_MS) ?: return null
        val bits = averageBits(inForce, nowMs) ?: return null
        if (!PlayerErrorCauses.provenSlow(bits, filmBitsPerSecond)) return null
        return ThinSwarm(inForce.maxOf { it.seeds }, inForce.maxOf { it.peers }, bits)
    }

    /**
     * For [DEAD_COVERED_MS] or more, no peer connected at all, or not one byte arrived: no film rate is needed to
     * know that will not play.
     */
    fun dead(samples: List<SwarmSample>, nowMs: Long, totalProgress: Float, bufferedAheadMs: Long): DeadSwarm? {
        if (totalProgress >= DONE_PROGRESS || bufferedAheadMs >= AHEAD_ENOUGH_MS) return null
        val inForce = inForce(samples, nowMs, DEAD_COVERED_MS) ?: return null
        val noPeers = inForce.all { it.seeds <= 0 && it.peers <= 0 }
        val nothingSent = inForce.all { it.bytesPerSecond <= 0L }
        if (!noPeers && !nothingSent) return null
        val covered = nowMs - maxOf(inForce.first().atMs, nowMs - WINDOW_MS)
        return DeadSwarm(inForce.maxOf { it.seeds }, inForce.maxOf { it.peers }, covered, nothingSent)
    }

    private fun inForce(samples: List<SwarmSample>, nowMs: Long, minCoveredMs: Long): List<SwarmSample>? {
        val start = nowMs - WINDOW_MS
        val inForce = listOfNotNull(samples.lastOrNull { it.atMs <= start }) +
            samples.filter { it.atMs in (start + 1)..nowMs }
        return inForce.takeIf { it.isNotEmpty() && it.first().atMs <= nowMs - minCoveredMs }
    }

    private fun averageBits(inForce: List<SwarmSample>, nowMs: Long): Long? {
        val start = nowMs - WINDOW_MS
        var bytes = 0.0
        var spanMs = 0L
        inForce.forEachIndexed { i, sample ->
            val from = maxOf(sample.atMs, start)
            val to = inForce.getOrNull(i + 1)?.atMs ?: nowMs
            val ms = (to - from).coerceAtLeast(0L)
            bytes += sample.bytesPerSecond.coerceAtLeast(0L) * ms / 1_000.0
            spanMs += ms
        }
        if (spanMs <= 0L) return null
        return (bytes * 8_000.0 / spanMs).toLong()
    }

    /** The film's average rate from its size and length; the title's running time when the player has no length yet. */
    fun filmBitsPerSecond(sizeBytes: Long?, durationMs: Long?, runtimeMinutes: Int?): Long? {
        if (sizeBytes != null && sizeBytes > 0L && durationMs != null && durationMs >= MIN_DURATION_MS) {
            return sizeBytes * 8L * 1_000L / durationMs
        }
        return PlayerErrorCauses.filmBitsPerSecond(sizeBytes, runtimeMinutes)
    }

    private const val MIN_DURATION_MS = 20L * 60L * 1_000L
}

internal enum class Judder { Once, Twice, Often }

internal data class RateFinding(
    val filmFps: Float,
    val width: Int,
    val height: Int,
    val screenHz: Float,
    val ratesHere: List<Float>,
    val judder: Judder,
    val suggested: List<Int>,
    val resolutionMatchingHelps: Boolean,
)

/**
 * The screen offers no rate at this resolution that shows the film's frames evenly (its own rate or a whole multiple),
 * so frame rate matching has nothing to switch to and the screen itself sets the rhythm.
 */
internal object ScreenRateCheck {
    private const val TOLERANCE = 0.01f
    private const val MAX_MULTIPLE = 5

    fun suits(hz: Float, fps: Float): Boolean {
        if (hz <= 0f || fps <= 0f) return false
        val ratio = hz / fps
        val whole = ratio.roundToInt()
        return whole in 1..MAX_MULTIPLE && abs(ratio - whole) / whole <= TOLERANCE
    }

    fun find(
        filmFps: Float?,
        width: Int?,
        height: Int?,
        screenHz: Float?,
        ratesHere: List<Float>,
        ratesOtherSizes: List<Float>,
        resolutionMatching: Boolean,
        resolutionSwitching: Boolean,
    ): RateFinding? {
        val fps = filmFps?.takeIf { it >= MIN_FPS } ?: return null
        val hz = screenHz?.takeIf { it >= MIN_FPS } ?: return null
        if (width == null || height == null || width <= 0 || height <= 0 || ratesHere.isEmpty()) return null
        if (suits(hz, fps) || ratesHere.any { suits(it, fps) }) return null
        val suggested = suggestions(fps, ratesHere).takeIf { it.isNotEmpty() } ?: return null
        return RateFinding(
            filmFps = fps,
            width = width,
            height = height,
            screenHz = hz,
            ratesHere = ratesHere.distinct().sorted(),
            judder = judder(hz, fps),
            suggested = suggested,
            resolutionMatchingHelps = resolutionSwitching && !resolutionMatching && ratesOtherSizes.any { suits(it, fps) },
        )
    }

    /** How often a frame stays up longer than the others: the beat between the screen and the nearest whole multiple. */
    fun judder(hz: Float, fps: Float): Judder {
        val whole = (hz / fps).roundToInt().coerceAtLeast(1)
        val beats = abs(hz - whole * fps)
        return when {
            beats < 1.5f -> Judder.Once
            beats < 2.5f -> Judder.Twice
            else -> Judder.Often
        }
    }

    /** The film's own rate and its double, as box display settings name them, minus those the screen already offers here. */
    fun suggestions(fps: Float, ratesHere: List<Float>): List<Int> {
        val own = when {
            fps in 23.5f..24.1f -> 24
            fps in 29.5f..30.1f -> 30
            else -> fps.roundToInt()
        }
        return listOf(own, own * 2)
            .filter { it <= MAX_SUGGESTED_HZ && suits(it.toFloat(), fps) }
            .filter { rate -> ratesHere.none { abs(it - rate) < 0.6f } }
    }

    /** "23.976", "50", "59.94". */
    fun rateText(value: Float): String {
        val rounded = (value * 1000f).roundToInt() / 1000.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString()
        else String.format(Locale.ROOT, "%.3f", rounded).trimEnd('0').trimEnd('.')
    }

    private const val MIN_FPS = 5f
    private const val MAX_SUGGESTED_HZ = 60
}

internal fun thinSwarmCard(context: Context, swarm: ThinSwarm): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.TorrentFewSeeds,
        context.getString(R.string.report_found_torrent_title),
        context.getString(
            when (swarm.seeds) {
                0 -> R.string.report_found_torrent_none
                1 -> R.string.report_found_torrent_one
                else -> R.string.report_found_torrent_two
            }
        ),
        PlayerErrorCauses.factsLine(
            "Torrent",
            context.getString(R.string.player_torrent_peer_info, swarm.seeds, swarm.peers),
            PlayerErrorCauses.rateText(swarm.bitsPerSecond)
        )
    )

internal fun screenRateCard(context: Context, finding: RateFinding): PlayerErrorCard {
    val fps = ScreenRateCheck.rateText(finding.filmFps)
    val here = finding.ratesHere.joinToString(", ") { ScreenRateCheck.rateText(it) }
    val judder = context.getString(
        when (finding.judder) {
            Judder.Once -> R.string.report_found_judder_once
            Judder.Twice -> R.string.report_found_judder_twice
            Judder.Often -> R.string.report_found_judder_often
        }
    )
    val choice = finding.suggested.map { it.toString() }.let { rates ->
        if (rates.size >= 2) context.getString(R.string.report_found_rate_either, rates[0], rates[1])
        else context.getString(R.string.report_found_rate_hz, rates[0])
    }
    val message = context.getString(
        if (finding.resolutionMatchingHelps) R.string.report_found_rate_res else R.string.report_found_rate_box,
        fps, here, judder, choice
    )
    return PlayerErrorCard(
        PlayerErrorCause.ScreenRate,
        context.getString(R.string.report_found_rate_title),
        message,
        PlayerErrorCauses.factsLine(
            "$fps fps",
            context.getString(
                R.string.report_found_rate_mode,
                "${finding.width}x${finding.height}",
                ScreenRateCheck.rateText(finding.screenHz)
            ),
            context.getString(R.string.report_found_rate_no_other).takeIf { finding.ratesHere.size == 1 }
        ),
        videoSettingsHelp = finding.resolutionMatchingHelps
    )
}
