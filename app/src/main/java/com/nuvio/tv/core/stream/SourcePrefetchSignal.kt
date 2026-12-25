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
    val bestMatch: Boolean = false,
    /** While searching: how many sources were asked and how many have answered; 0 asked when not known yet. */
    val asked: Int = 0,
    val answered: Int = 0
)

/** How far the newest source search has come. */
data class SourceSearchProgress(
    val type: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val asked: Int,
    val answered: Int = 0
)

/** Counts the sources of the newest search. An older search still ending does not change its count. */
internal class SourceSearchCounter {
    private var token: Any? = null
    private val state = kotlinx.coroutines.flow.MutableStateFlow<SourceSearchProgress?>(null)
    val progress: kotlinx.coroutines.flow.StateFlow<SourceSearchProgress?> = state

    /** Starts a count; the result is called once for each source that has answered. */
    @Synchronized fun begin(progress: SourceSearchProgress): () -> Unit {
        val mine = Any()
        token = mine
        state.value = progress
        return { answered(mine) }
    }

    @Synchronized private fun answered(search: Any) {
        val now = state.value ?: return
        if (token === search && now.answered < now.asked) state.value = now.copy(answered = now.answered + 1)
    }
}

/** The count belongs to a search that is still running; a found or empty line has none. */
internal fun SourcePrefetchSignal.withProgress(progress: SourceSearchProgress?): SourcePrefetchSignal =
    if (progress == null || phase != SourcePrefetchPhase.SEARCHING) this
    else copy(asked = progress.asked, answered = progress.answered)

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

    /** [keepLine] leaves what the line already shows for [key] in place until the new answer. */
    @Synchronized fun begin(key: String, keepLine: Boolean = false): Long {
        generation++
        val shown = state.value
        if (!keepLine || shown?.uiKey != key) {
            state.value = SourcePrefetchSignal(key, SourcePrefetchPhase.SEARCHING, null)
        }
        return generation
    }

    /** A new search for [key] is starting: an earlier "nothing found" no longer counts. A found pick stays. */
    @Synchronized fun forgetEmpty(key: String) {
        val shown = state.value ?: return
        if (shown.uiKey == key && shown.phase == SourcePrefetchPhase.EMPTY) state.value = null
    }

    /** The search for [key] was dropped: without an answer by now it counts as nothing found. A pick that still comes is shown. */
    @Synchronized fun endUnanswered(key: String) {
        val shown = state.value
        if (shown?.uiKey == key && shown.phase != SourcePrefetchPhase.SEARCHING) return
        state.value = SourcePrefetchSignal(key, SourcePrefetchPhase.EMPTY, null)
    }

    /** The ranking behind [ticket] failed or was cancelled, so it must not leave the line searching. */
    @Synchronized fun failed(ticket: Long?) {
        val shown = state.value ?: return
        if (ticket == generation && shown.phase == SourcePrefetchPhase.SEARCHING) state.value = shown.copy(phase = SourcePrefetchPhase.EMPTY)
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
