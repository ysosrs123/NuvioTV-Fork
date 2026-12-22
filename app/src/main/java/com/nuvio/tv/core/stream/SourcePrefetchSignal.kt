package com.nuvio.tv.core.stream

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter

/**
 * UI-facing signal for the details-page source line (fork feature).
 *
 * RANKED: the auto-play winner is chosen; [facts] carry its parsed badges.
 * READY: the winner's link is usable (debrid resolve Success, or a
 * direct-URL source needing no resolve).
 * SEARCHING is not emitted here: the ViewModel derives it from "key set,
 * no matching signal yet".
 */
enum class SourcePrefetchPhase { SEARCHING, RANKED, READY, EMPTY }

data class SourcePrefetchSignal(
    val uiKey: String,
    val phase: SourcePrefetchPhase,
    val facts: DirectDebridStreamFilter.StreamFacts?,
    val badges: List<com.nuvio.tv.domain.model.StreamBadge> = emptyList(),
    val fileSizeBytes: Long? = null,
    val badgesHidden: Boolean = false,
    /** The size badge counts in units of 1000, as the winner's own text writes its size. */
    val decimalFileSize: Boolean = false,
    /** Picked by a viewing style: the line starts with "Best match". Custom keeps today's line. */
    val bestMatch: Boolean = false
)

/** The winner's size for the line, and whether its own text counts it in units of 1000. */
internal fun sourceLineFileSize(stream: com.nuvio.tv.domain.model.Stream): Pair<Long?, Boolean> {
    val bytes = com.nuvio.tv.core.debrid.StreamTextSizeParser.effectiveSizeBytes(stream)?.takeIf { it > 0 }
        ?: return null to false
    return bytes to com.nuvio.tv.core.debrid.StreamTextSizeParser.writesDecimalSize(stream, bytes)
}

/** Tick on the line: READY, or RANKED when the badges are hidden and the tick stands in for them. */
internal val SourcePrefetchSignal.showsReadyTick: Boolean
    get() = phase == SourcePrefetchPhase.READY || (phase == SourcePrefetchPhase.RANKED && badgesHidden)

internal fun SourcePrefetchSignal.withFileSizeVisibility(visible: Boolean) =
    copy(fileSizeBytes = fileSizeBytes?.takeIf { visible && it > 0 })

/** The details-page switches: [showLine] off keeps only the phase sign, [showReleaseGroup] off drops the group chip. */
internal fun SourcePrefetchSignal?.withSourceLineVisibility(showLine: Boolean, showReleaseGroup: Boolean): SourcePrefetchSignal? {
    if (this == null) return null
    if (!showLine) return copy(facts = null, badges = emptyList(), fileSizeBytes = null, badgesHidden = true)
    val facts = facts ?: return this
    return if (showReleaseGroup || facts.releaseGroup.isBlank()) this else copy(facts = facts.copy(releaseGroup = ""))
}

/** One UI winner, with a generation distinct from its content key (including A -> B -> A). */
internal class SourcePrefetchSignalStore {
    private val state = kotlinx.coroutines.flow.MutableStateFlow<SourcePrefetchSignal?>(null)
    val signals: kotlinx.coroutines.flow.StateFlow<SourcePrefetchSignal?> = state
    private var generation = 0L

    @Synchronized fun begin(key: String): Long {
        generation++
        state.value = SourcePrefetchSignal(key, SourcePrefetchPhase.SEARCHING, null)
        return generation
    }

    @Synchronized fun publish(ticket: Long?, signal: SourcePrefetchSignal) {
        if (ticket == generation) state.value = signal
    }

    @Synchronized fun ready(ticket: Long?) {
        if (ticket == generation && state.value?.phase == SourcePrefetchPhase.RANKED) {
            state.value = state.value?.copy(phase = SourcePrefetchPhase.READY)
        }
    }
}
