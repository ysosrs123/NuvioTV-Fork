package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.StreamFallbackMessages
import com.nuvio.tv.core.usenet.UsenetLiveStats
import java.net.URI
import java.util.Locale

internal const val USENET_ARTICLES_LABEL = "Articles"
internal const val USENET_FIRST_BYTE_LABEL = "First byte"
internal const val USENET_ERRORS_LABEL = "NNTP errors"

internal const val USENET_SLOW_FIRST_BYTE_MS = 300.0

/** Rows that describe the link to the engine on this device, not the Usenet providers behind it. */
internal val USENET_LOOPBACK_LABELS = setOf(
    "Server", "Source host", "Connections", "Requests", "Server latency", "Rate limit", "Hedge"
)

/** The engine's counters for the playing release, with the reading before it and the providers' names. */
internal data class UsenetStatsReading(
    val url: String,
    val live: UsenetLiveStats,
    val previous: UsenetLiveStats? = null,
    val names: Map<String, String> = emptyMap()
)

private val usenetFailureReasons = StreamFallbackMessages().reasons

/**
 * The panel's rows for a built-in Usenet stream: the loopback rows go, Provider names the NNTP
 * providers that served articles, and the engine's counters join the network rows. [waiting] is
 * the player buffering with play requested; the Buffer row then says what it waits for.
 */
internal fun usenetStatsRows(rows: List<StatsRow>, reading: UsenetStatsReading?, waiting: Boolean): List<StatsRow> {
    val kept = rows.filterNot { it.label in USENET_LOOPBACK_LABELS || (it.label == "Provider" && reading != null) }
        .toMutableList()
    val live = reading?.live ?: return kept.withWaitReason("waiting on the Usenet provider".takeIf { waiting })

    usenetProviderRow(live, reading.names)?.let { kept.add(kept.indexOfFirst { it.label == "Add-on" } + 1, it) }
    val network = listOfNotNull(usenetArticlesRow(live), usenetFirstByteRow(live), usenetErrorsRow(live, reading.names))
    val speed = kept.indexOfFirst { it.label == "Speed" }
    kept.addAll(if (speed >= 0) speed + 1 else kept.size, network)
    return kept.withWaitReason(if (waiting) usenetWaitReason(live, reading.previous) else null)
}

private fun List<StatsRow>.withWaitReason(reason: String?): List<StatsRow> =
    if (reason == null) this
    else map { if (it.label == "Buffer") it.copy(value = "${it.value} · $reason", marquee = true) else it }

internal fun usenetWaitReason(live: UsenetLiveStats, previous: UsenetLiveStats?): String = when {
    live.failure != null -> usenetFailureReasons[live.failure] ?: live.failure
    previous != null && live.missing > previous.missing -> "missing articles"
    previous != null && live.errors > previous.errors -> "provider errors"
    else -> "waiting on the Usenet provider"
}

private fun providerLabel(server: String, names: Map<String, String>): String =
    names[server]
        ?: runCatching { URI(server).host }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: "?"

internal fun usenetProviderRow(live: UsenetLiveStats, names: Map<String, String>): StatsRow? {
    val asked = live.providers.filter { it.articles + it.missing > 0 }.sortedByDescending { it.bytes }
    val showCompletion = asked.size > 1 && asked.any { it.missing > 0 }
    val labels = asked.mapNotNull { provider ->
        live.server(provider)?.let { server ->
            val requested = provider.articles + provider.missing
            val completion = if (!showCompletion) ""
                else " (${if (provider.missing == 0L) 100 else provider.articles * 100 / requested}%)"
            providerLabel(server, names) + completion
        }
    }.ifEmpty { live.servers.map { providerLabel(it, names) }.distinct() }
    if (labels.isEmpty()) return null
    return StatsRow("Provider", labels.joinToString(" · "), marquee = labels.size > 1)
}

internal fun usenetArticlesRow(live: UsenetLiveStats): StatsRow {
    val completion = live.completion
    val value = when {
        completion == null -> "Measuring"
        live.filledArticles > 0 ->
            String.format(Locale.US, "%.1f %% · %d missing, %d filled", completion, live.missing, live.filledArticles)
        else -> String.format(Locale.US, "%.1f %% · %d missing", completion, live.missing)
    }
    val dot = when {
        live.failure != null -> StatsDot.BAD
        live.missing > live.filledArticles -> StatsDot.WARN
        else -> StatsDot.NONE
    }
    return StatsRow(USENET_ARTICLES_LABEL, value, dot)
}

internal fun usenetFirstByteRow(live: UsenetLiveStats): StatsRow? = live.ttfbMs?.let {
    StatsRow(
        USENET_FIRST_BYTE_LABEL,
        String.format(Locale.US, "%.0f ms", it),
        if (it >= USENET_SLOW_FIRST_BYTE_MS) StatsDot.WARN else StatsDot.NONE
    )
}

internal fun usenetErrorsRow(live: UsenetLiveStats, names: Map<String, String>): StatsRow? {
    if (live.errors <= 0 && live.failure == null) return null
    val failing = live.providers.filter { it.errors > 0 }
    val who = when {
        live.servers.size <= 1 -> null
        failing.size == 1 -> live.server(failing.single())?.let { providerLabel(it, names) }
        else -> failing.mapNotNull { provider ->
            live.server(provider)?.let { "${providerLabel(it, names)} ${provider.errors}" }
        }.joinToString(", ").ifEmpty { null }
    }
    val parts = listOfNotNull(
        live.errors.takeIf { it > 0 }?.toString(),
        who,
        live.failure?.let { usenetFailureReasons[it] ?: it }
    )
    return StatsRow(
        USENET_ERRORS_LABEL,
        parts.joinToString(" · "),
        if (live.failure != null) StatsDot.BAD else StatsDot.WARN,
        marquee = true
    )
}
