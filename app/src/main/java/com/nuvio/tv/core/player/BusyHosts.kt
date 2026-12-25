package com.nuvio.tv.core.player

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.player.thumbnail.RateLimitedHosts
import com.nuvio.tv.core.player.thumbnail.RequestBudget
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.domain.model.Stream
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Hosts that turned a film away with "too many requests" until Arc left it, so its own next pick goes elsewhere.
 * One refusal is not enough: extra downloads are refused on hosts that play fine. A host is busy once a source on it
 * is given up while its last answer was a refusal, and stops being busy with its next good answer.
 */
internal class BusyHosts(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val note: (String) -> Unit = { PlaybackRecorder.event(RecorderEvent.NETWORK, it) }
) {
    private class Refusal(val host: String, val atMs: Long, val waitMs: Long)

    private val refusals = ConcurrentHashMap<String, Refusal>()
    private val busyUntilMs = ConcurrentHashMap<String, Long>()

    fun onAnswer(host: String, code: Int, retryAfterMs: Long?) {
        if (code == 429 || code == 503 && retryAfterMs != null) {
            if (refusals.size >= MAX_HOSTS) refusals.clear()
            refusals[keyOf(host)] = Refusal(host, nowMs(), (retryAfterMs ?: 0L).coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
        } else if (code in 200..399 && (refusals.isNotEmpty() || busyUntilMs.isNotEmpty())) {
            val key = keyOf(host)
            refusals.remove(key)
            busyUntilMs.remove(key)
        }
    }

    /** Playback gave up on its source. */
    fun onSourceLeft() {
        if (refusals.isEmpty()) return
        val now = nowMs()
        for ((key, refusal) in refusals) {
            if (now - refusal.atMs <= RECENT_MS) {
                val until = refusal.atMs + refusal.waitMs
                busyUntilMs[key] = until
                note("host_busy server=${com.nuvio.tv.core.logging.ReportHosts.label(refusal.host)} forS=${(until - now).coerceAtLeast(0L) / 1_000L}")
            }
            refusals.remove(key, refusal)
        }
    }

    fun isBusy(stream: Stream): Boolean {
        if (busyUntilMs.isEmpty() || stream.serverTarget != null) return false
        val now = nowMs()
        busyUntilMs.entries.removeAll { it.value <= now }
        if (busyUntilMs.isEmpty()) return false
        val host = stream.getStreamUrl()?.let(::hostOf)
        if (host != null) return busyUntilMs.containsKey(keyOf(host))
        // Its link is made when it is opened, and TorBox's then comes from its store servers.
        return stream.isDirectDebrid() && stream.clientResolve?.service.equals(DebridProviders.TORBOX_ID, ignoreCase = true) &&
            busyUntilMs.keys.any { it.startsWith(STORE) }
    }

    fun busyIn(streams: List<Stream>): Set<Stream> {
        if (busyUntilMs.isEmpty()) return emptySet()
        val busy = Collections.newSetFromMap(IdentityHashMap<Stream, Boolean>())
        streams.filterTo(busy, ::isBusy)
        return busy
    }

    /** A match found ahead of the full selection: played at once, or kept for when that selection finds nothing. */
    class EarlyMatch(val now: Stream?, val lastResort: Stream?)

    fun early(match: Stream?): EarlyMatch =
        if (match != null && isBusy(match)) EarlyMatch(null, match) else EarlyMatch(match, null)

    /** [pick] from the streams on other hosts, or from all of them when that finds nothing ready to play. */
    fun freeFirst(streams: List<Stream>, pick: (List<Stream>) -> Stream?): Stream? {
        val busy = busyIn(streams)
        if (busy.isEmpty()) return pick(streams)
        val free = pick(streams.filter { it !in busy })
        if (free != null && startsAtOnce(free)) return free
        val any = pick(streams)
        return if (free == null || any != null && startsAtOnce(any)) any else free
    }

    private fun startsAtOnce(stream: Stream): Boolean =
        StreamAutoPlaySelector.isPlayable(stream) && !StreamChoice.needsDownload(stream)

    companion object {
        val app = BusyHosts()

        /** Arc has asked again for a while before it leaves a source, so a shorter wait is not worth trusting. */
        const val MIN_WAIT_MS = 60_000L
        const val MAX_WAIT_MS = 30 * 60_000L
        const val RECENT_MS = 30_000L
        private const val MAX_HOSTS = 64
        private const val STORE = "store."

        private fun keyOf(host: String): String =
            if (RequestBudget.isStoreHost(host)) STORE + RequestBudget.domainOf(host.lowercase()) else host.lowercase()

        private fun hostOf(url: String): String? = RateLimitedHosts.hostOf(url)?.substringBefore(':')
    }
}
