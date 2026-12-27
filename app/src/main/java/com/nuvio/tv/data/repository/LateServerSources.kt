package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Links from servers that answered after the source search stopped waiting for them, by title.
 * The search itself ends as before; an open source list adds these when they arrive.
 */
internal class LateServerSources(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val keepMs: Long = 15 * 60 * 1_000L,
    private val maxTitles: Int = 12
) {
    private data class Held(val atMs: Long, val groups: List<AddonStreams>)

    private val held = MutableStateFlow<Map<String, Held>>(emptyMap())
    private val waiting = HashMap<String, MutableList<Job>>()

    /** A new search asks the servers again: what an earlier one still waits for or found is dropped. */
    fun begin(title: String) {
        synchronized(waiting) { waiting.remove(title) }?.forEach { it.cancel() }
        held.update { it - title }
    }

    /** Runs [load] for up to [limitMs] more and keeps what it finds; null or no links leaves nothing. */
    fun expect(title: String, limitMs: Long, load: suspend () -> AddonStreams?) {
        val job = scope.launch {
            val group = withTimeoutOrNull(limitMs) { load() }?.takeIf { it.streams.isNotEmpty() } ?: return@launch
            keep(title, group)
        }
        synchronized(waiting) { waiting.getOrPut(title) { mutableListOf() } += job }
        job.invokeOnCompletion {
            synchronized(waiting) {
                val jobs = waiting[title] ?: return@synchronized
                jobs -= job
                if (jobs.isEmpty()) waiting -= title
            }
        }
    }

    fun of(title: String): Flow<List<AddonStreams>> = held
        .map { all -> all[title]?.takeIf { nowMs() - it.atMs < keepMs }?.groups.orEmpty() }
        .distinctUntilChanged()
        .filter { it.isNotEmpty() }

    private fun keep(title: String, group: AddonStreams) {
        val now = nowMs()
        held.update { all ->
            val fresh = all.filterValues { now - it.atMs < keepMs }
            val groups = fresh[title]?.groups.orEmpty().filter { it.addonName != group.addonName } + group
            val next = fresh + (title to Held(now, groups))
            if (next.size <= maxTitles) next else next - next.minBy { it.value.atMs }.key
        }
    }
}

/** The groups of [late] whose server the list does not show yet. */
internal fun lateGroupsMissingFrom(listed: Set<String>, late: List<AddonStreams>): List<AddonStreams> =
    late.filter { it.addonName !in listed && it.streams.isNotEmpty() }

/** Puts late server links where a source list shows servers: a preferred one first, any other behind the servers already there. */
internal fun List<Stream>.withLateServers(late: List<AddonStreams>, preferredNames: Set<String>): List<Stream> {
    val missing = lateGroupsMissingFrom(mapTo(HashSet()) { it.addonGroupName }, late)
    if (missing.isEmpty()) return this
    val (preferred, others) = missing.partition { it.addonName in preferredNames }
    val servers = takeWhile { it.serverTarget != null }
    return preferred.flatMap { it.streams } + servers + others.flatMap { it.streams } + drop(servers.size)
}
