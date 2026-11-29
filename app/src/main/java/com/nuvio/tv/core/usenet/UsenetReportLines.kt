package com.nuvio.tv.core.usenet

import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.roundToInt

/** The engine's memory target for a profile, as the bootstrap sends it. */
internal fun engineMemoryMiB(profile: String): Int = when (profile) {
    "low-memory" -> 96
    "throughput" -> 224
    else -> 144
}

/** Counts a few known failure markers in the engine's stderr. Only the counts are kept, never the text. */
internal class EngineStderrMarks {
    private val counts = AtomicIntegerArray(MARKERS.size)

    fun scan(line: CharSequence) {
        for (i in MARKERS.indices) if (line.contains(MARKERS[i].first)) counts.incrementAndGet(i)
    }

    fun text(): String = MARKERS.indices.joinToString(",") { "${MARKERS[it].second}:${counts.get(it)}" }

    companion object {
        val MARKERS = listOf(
            "panic:" to "panic",
            "fatal error:" to "fatal_error",
            "out of memory" to "out_of_memory",
            "runtime: out of memory" to "runtime_oom",
            "signal " to "signal"
        )
    }
}

internal data class EngineExit(
    val code: Int,
    val ranMs: Long,
    val profile: String,
    val playing: Boolean,
    val session: Boolean,
    val stderrMarks: String
)

/** Engine starts and the exits Arc did not ask for, in this app session. Memory only. */
internal object UsenetEngineRuns {
    const val LOG_MARK = "USENET_ENGINE_EXIT"
    private val starts = AtomicInteger()
    private val unexpected = AtomicInteger()
    @Volatile private var last: EngineExit? = null

    fun started() {
        starts.incrementAndGet()
    }

    /** Remembers an exit Arc did not ask for and returns its log line. */
    fun exited(exit: EngineExit): String {
        unexpected.incrementAndGet()
        last = exit
        return "$LOG_MARK " + exitText(exit, starts.get(), unexpected.get())
    }

    /** The report fact: only once the engine ended on its own in this session. */
    fun fact(): String? = last?.let { exitText(it, starts.get(), unexpected.get()) }

    /** For the once-a-minute record; nothing until the engine has run. */
    fun line(): String? = heartbeatLine(starts.get(), unexpected.get(), last)

    fun exitText(exit: EngineExit, starts: Int, unexpected: Int): String =
        "code=${exit.code} ran=${exit.ranMs.coerceAtLeast(0) / 1000}s profile=${exit.profile} " +
            "memoryMiB=${engineMemoryMiB(exit.profile)} playing=${yesNo(exit.playing)} session=${yesNo(exit.session)} " +
            "starts=$starts unexpected=$unexpected stderr=${exit.stderrMarks}"

    fun heartbeatLine(starts: Int, unexpected: Int, last: EngineExit?): String? {
        if (starts <= 0) return null
        return "Usenet engine: starts $starts, unexpected exits $unexpected" +
            (last?.let { "; last " + exitText(it, starts, unexpected) } ?: "")
    }
}

/** The live numbers line. Providers are named by their place in the session's list, never by host. */
internal object UsenetLiveLines {
    const val LOG_MARK = "USENET_LIVE"
    private val KIND = Regex("[A-Za-z0-9_.-]{1,40}")

    /** An engine kind such as hole-limit as it is; anything else is not repeated. */
    fun kind(value: String?): String = when {
        value.isNullOrBlank() -> "-"
        KIND.matches(value.trim()) -> value.trim()
        else -> "other"
    }

    fun text(stats: UsenetLiveStats, playerFailure: String?): String =
        "player_failure=${kind(playerFailure)} engine_failure=${kind(stats.failure)} filled=${stats.filledArticles} providers=[" +
            stats.providers.sortedBy { it.server }.joinToString("; ") { provider ->
                val label = if (provider.server >= 0) "provider ${provider.server + 1}" else "provider ?"
                val completion = provider.completion?.let { String.format(Locale.ROOT, "%.1f%%", it) } ?: "-"
                val ttfb = provider.ttfbMs?.roundToInt()?.let { "$it ms" } ?: "-"
                "$label $completion missing ${provider.missing} errors ${provider.errors} ttfb $ttfb"
            } + "]"

    fun line(at: String, stats: UsenetLiveStats, playerFailure: String?): String =
        "$LOG_MARK at=$at " + text(stats, playerFailure)
}

/** When the last provider test ran, by the provider's id; memory only. */
internal data class ProviderTestRecord(val providerId: String, val result: ProviderTestResult, val atMs: Long)

/** The "Usenet" report fact: counts, kinds and states only. */
internal object UsenetSetupText {
    fun indexerState(status: IndexerStatus, nowMs: Long): String = when {
        status.pausedUntil > nowMs -> "rate-limited"
        status.problem == IndexerProblem.AUTH -> "login-failing"
        status.problem == IndexerProblem.UNREACHABLE -> "unreachable"
        status.problem == IndexerProblem.RESPONSE -> "failing"
        else -> "ok"
    }

    fun text(
        config: UsenetSourceConfiguration,
        profile: String,
        indexerStatus: (UsenetIndexer) -> IndexerStatus,
        lastTest: ProviderTestRecord?,
        nowMs: Long
    ): String {
        val providers = config.providers.filter { it.enabled }
        val main = providers.minOfOrNull { it.priority }
        val providersOff = config.providers.size - providers.size
        val indexers = config.indexers.filter { it.enabled }
        val indexersOff = config.indexers.size - indexers.size
        return buildString {
            append(if (config.enabled) "on" else "off")
            append(", profile $profile ${engineMemoryMiB(profile)} MiB")
            append("; ${providers.size} providers")
            if (providersOff > 0) append(" ($providersOff off)")
            if (providers.isNotEmpty()) append(": ")
            append(providers.withIndex().joinToString(", ") { (i, p) ->
                "provider ${i + 1} ${p.connections} conn ${if (p.tls) "TLS" else "plain"} ${if (p.priority == main) "main" else "fill"}"
            })
            lastTest?.let { test ->
                val place = providers.indexOfFirst { it.id == test.providerId }
                val who = if (place >= 0) "provider ${place + 1}" else "a provider not in use"
                val minutes = ((nowMs - test.atMs).coerceAtLeast(0) / 60_000)
                append("; last test $who ${test.result.name.lowercase(Locale.ROOT)} $minutes min ago")
            }
            append("; ${indexers.size} indexers")
            if (indexersOff > 0) append(" ($indexersOff off)")
            if (indexers.isNotEmpty()) append(": ")
            append(indexers.withIndex().joinToString(", ") { (i, indexer) ->
                "indexer ${i + 1} ${indexerState(indexerStatus(indexer), nowMs)}"
            })
        }
    }
}

/** Where a Usenet preparation stopped and how long each step took. */
internal object UsenetPrepareSteps {
    const val LOG_MARK = "USENET_PREPARE"
    const val SEARCH = "search"
    const val ENGINE_START = "engine_start"
    const val NZB_FETCH = "nzb_fetch"
    const val OPEN_STREAM = "open_stream"
    /** The engine fetches the NZB inside the open; a refused open does not say how long each part took. */
    const val NZB_AND_OPEN = "nzb_fetch+open_stream"
    const val FIRST_BYTES = "first_bytes"
    private const val SEARCH_KEPT_MS = 30L * 60 * 1000
    private val ARTICLE_KINDS = setOf(
        "missing-article", "hole-limit", "invalid-article", "blank-content", "provider-authentication", "provider-quota"
    )

    @Volatile private var lastSearchMs = -1L
    @Volatile private var lastSearchAtMs = 0L

    fun noteSearch(durationMs: Long, nowMs: Long = System.currentTimeMillis()) {
        lastSearchMs = durationMs
        lastSearchAtMs = nowMs
    }

    fun recentSearchMs(nowMs: Long = System.currentTimeMillis()): Long? =
        lastSearchMs.takeIf { it >= 0 && nowMs - lastSearchAtMs in 0..SEARCH_KEPT_MS }

    class Result(val step: String, val steps: List<Pair<String, Long>>)

    /** An open that failed: [marks] are the sidecar trace marks, [failedAtMs] on the same clock. */
    fun open(
        marks: Map<String, Long>,
        failedAtMs: Long,
        searchMs: Long?,
        kind: String?,
        providersReported: Boolean
    ): Result {
        val steps = ArrayList<Pair<String, Long>>()
        searchMs?.let { steps += SEARCH to it }
        engineStep(marks, failedAtMs)?.let { steps += it }
        val starting = marks["sidecar_starting"]
        if (starting != null && marks["sidecar_ready"] == null) return Result(ENGINE_START, steps)
        val request = marks["session_request"] ?: return Result(ENGINE_START, steps)
        val response = marks["session_response"]
        steps += NZB_AND_OPEN to ((response ?: failedAtMs) - request).coerceAtLeast(0)
        val step = when {
            response != null -> OPEN_STREAM
            providersReported || kind in ARTICLE_KINDS -> OPEN_STREAM
            else -> NZB_FETCH
        }
        return Result(step, steps)
    }

    /** The open succeeded but the player failed before its first frame. */
    fun firstBytes(marks: Map<String, Long>, engineMarks: Map<String, Long>, failedAtMs: Long, searchMs: Long?): Result {
        val steps = ArrayList<Pair<String, Long>>()
        searchMs?.let { steps += SEARCH to it }
        engineStep(marks, failedAtMs)?.let { steps += it }
        val request = marks["session_request"]
        val response = marks["session_response"]
        if (request != null && response != null) {
            val total = (response - request).coerceAtLeast(0)
            val nzb = engineMarks["nzb_cache_bound"] ?: engineMarks["nzb_index_finished"]
            if (nzb != null && nzb in 0..total) {
                steps += NZB_FETCH to nzb
                steps += OPEN_STREAM to total - nzb
            } else {
                steps += NZB_AND_OPEN to total
            }
        }
        val opened = marks["resolved"] ?: response ?: marks["prepared_session_reused"] ?: 0L
        steps += FIRST_BYTES to (failedAtMs - opened).coerceAtLeast(0)
        return Result(FIRST_BYTES, steps)
    }

    private fun engineStep(marks: Map<String, Long>, failedAtMs: Long): Pair<String, Long>? {
        val starting = marks["sidecar_starting"]
        return when {
            starting != null -> ENGINE_START to ((marks["sidecar_ready"] ?: failedAtMs) - starting).coerceAtLeast(0)
            "sidecar_reused" in marks -> ENGINE_START to 0L
            else -> null
        }
    }

    fun line(scope: UsenetPreparationException.Scope, result: Result, prefetch: Boolean = false): String =
        "$LOG_MARK outcome=failed scope=${scope.name} step=${result.step} steps=[" +
            result.steps.joinToString(", ") { "${it.first} ${it.second}" } + "]" +
            if (prefetch) " prefetch=yes" else ""

    /** The scope of a player failure on an engine stream, from the engine's verdict header. */
    fun playerScope(kind: String?): UsenetPreparationException.Scope = when {
        kind == null -> UsenetPreparationException.Scope.ENGINE
        kind.startsWith("provider") -> UsenetPreparationException.Scope.PROVIDER
        else -> UsenetPreparationException.Scope.SOURCE
    }
}

private fun yesNo(value: Boolean) = if (value) "yes" else "no"
