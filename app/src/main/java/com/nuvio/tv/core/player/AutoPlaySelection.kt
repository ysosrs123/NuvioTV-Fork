package com.nuvio.tv.core.player

import com.nuvio.tv.core.streamrules.AutoPlayRules
import com.nuvio.tv.core.streamrules.Pick
import com.nuvio.tv.core.streamrules.PickContext
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.RankedList
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream

/**
 * The single call site for auto-play selection, so the stream screen, the
 * details-page pre-resolve and the prefetch rank cannot pick differently.
 * A divergent pre-resolve would cost a wasted debrid link on every play.
 *
 * No selection logic lives here: it builds the rule set and asks StreamChoice.
 * Only [bingeGroupOnly] is passed; the binge group comes from [Inputs].
 *
 * [debridStreamPreferences] is not part of [Inputs]: callers read it at call
 * time, and a snapshot would change when it is read.
 *
 * Upstream: NuvioMedia/NuvioTV. Licensed under GPL-3.0.
 */
object AutoPlaySelection {

    /**
     * Settings-derived selector inputs, snapshotted once per loadStreams().
     * Every field is already a snapshot in the caller: playerSettings comes
     * from a single .first(), installedAddonOrder from a single
     * getInstalledAddons().first(), and preferredBingeGroup from a single
     * BingeGroupCacheDataStore.get().
     */
    data class Inputs(
        val mode: StreamAutoPlayMode,
        val regexPattern: String,
        val source: StreamAutoPlaySource,
        val installedAddonNames: Set<String>,
        val selectedAddons: Set<String>,
        val selectedPlugins: Set<String>,
        val preferredBingeGroup: String?,
        val listSort: StreamListSort
    ) {
        /** A server set to go first is allowed even when the allowed sources list leaves it out. */
        fun allowing(names: Set<String>): Inputs =
            if (selectedAddons.isEmpty()) this else copy(selectedAddons = selectedAddons + names)

        fun autoPlayRules(): AutoPlayRules = AutoPlayRules(
            mode = mode,
            regex = regexPattern,
            scope = source,
            installedAddonNames = installedAddonNames,
            selectedAddons = selectedAddons,
            selectedPlugins = selectedPlugins,
            listSort = listSort
        )
    }

    /**
     * The rule set for one selection. Custom (or no [base]) is today's settings exactly; a viewing style keeps its
     * compiled rules and takes this call's auto play lists, so a server set to go first is allowed here too.
     */
    fun rulesFor(inputs: Inputs, debridStreamPreferences: DebridStreamPreferences?, base: StreamRules? = null): StreamRules =
        if (base == null || base.isCustom) StreamRules.custom(inputs.autoPlayRules(), debridStreamPreferences).copy(plainList = base?.plainList == true, titles = base?.titles)
        else base.copy(autoPlay = inputs.autoPlayRules(), legacy = null)

    /** The same, for callers that hold today's auto play settings rather than [Inputs]. */
    fun rulesFor(autoPlay: AutoPlayRules, debridStreamPreferences: DebridStreamPreferences?, base: StreamRules?): StreamRules =
        if (base == null || base.isCustom) StreamRules.custom(autoPlay, debridStreamPreferences).copy(plainList = base?.plainList == true, titles = base?.titles)
        else base.copy(autoPlay = autoPlay, legacy = null)

    /** What a prefetched pick must match besides [Inputs]: zero for Custom, whose settings are all in [Inputs]. */
    fun rulesVersion(base: StreamRules?): Long = if (base == null || base.isCustom) 0L else base.version

    /** A pick made ahead, before Arc knew every name of the title, can turn out to be a file of another one. */
    fun isOfAnotherTitle(pick: PrefetchedSelection, rules: StreamRules?): Boolean {
        val another = com.nuvio.tv.core.streamrules.FileTitles.another(pick.candidates, rules?.titles)
        return pick.candidates.any { (it === pick.winner || it == pick.winner) && it in another }
    }

    /** The length a prefetched pick was ranked with: null for Custom, which never looks at the speed a file needs. */
    fun rankedLength(base: StreamRules?, runtimeMs: Long?): Long? = runtimeMs?.takeUnless { base == null || base.isCustom }

    /**
     * Selects the stream to auto-play, or null for the picker.
     *
     * @param bingeGroupOnly when true, a binge-group miss returns null instead
     *   of falling back to the configured mode -- the eager pre-timeout check.
     * @param runtimeMs how long the title runs, so a file's speed can be worked out; null when unknown.
     * @param rules the profile's compiled rules (StreamRulesSource); null keeps today's settings.
     * @param originalLanguage the title's original language, for the styles' original-language line.
     * @param anime whether the title is anime ([com.nuvio.tv.core.streamrules.TitleKind.isAnime]).
     * @param airingSeason the season being played when it is still airing ([com.nuvio.tv.core.streamrules.TitleKind.airingSeason]).
     */
    fun select(
        streams: List<Stream>,
        inputs: Inputs,
        debridStreamPreferences: DebridStreamPreferences?,
        runtimeMs: Long?,
        bingeGroupOnly: Boolean = false,
        purpose: Purpose = Purpose.AUTO_PLAY,
        rules: StreamRules? = null,
        originalLanguage: String? = null,
        anime: Boolean = false,
        airingSeason: Int? = null
    ): Stream? {
        val compiled = rulesFor(inputs, debridStreamPreferences, rules)
        val context = PickContext(bingeGroup = inputs.preferredBingeGroup, bingeGroupOnly = bingeGroupOnly, busy = BusyHosts.app.busyIn(streams))
        if (compiled.isCustom || streams.isEmpty()) {
            return StreamChoice.choose(streams = streams, rules = compiled, purpose = purpose, context = context, runtimeMs = runtimeMs, originalLanguage = originalLanguage, anime = anime, airingSeason = airingSeason)
        }
        // A viewing style ranks the whole list anyway; keep the list so a report can say why the pick won.
        val list = StreamChoice.rank(streams, compiled, runtimeMs = runtimeMs, originalLanguage = originalLanguage, anime = anime, airingSeason = airingSeason)
        val pick = StreamChoice.pick(list, compiled, purpose, context) ?: return null
        notePick(compiled, list, pick, context.busy)
        return pick.stream
    }

    @Volatile private var lastLogged = ""

    /** Why this source, without its name. The same answer again, as a preview asks for it, is not repeated. */
    private fun logPick(list: RankedList, pick: Pick) {
        val row = list.shown.firstOrNull { it.stream === pick.stream }
        val spoken = row?.traits?.spoken
        val line = "PICK score=${row?.score?.let { "%.1f".format(java.util.Locale.ROOT, it) }} " +
            "reason=${pick.reasons.firstOrNull()?.kind?.name?.lowercase()} languages=${spoken?.named.orEmpty().sorted()}" +
            "${if (spoken?.several == true) "+multi" else ""} foreign=${row?.foreign} " +
            "priority=${pick.reasons.any { it.kind == com.nuvio.tv.core.streamrules.ReasonKind.SOURCE_PRIORITY }} " +
            "of=${list.shown.size} foreignInList=${list.shown.count { it.foreign }} otherTitle=${row?.anotherTitle} otherTitlesInList=${list.shown.count { it.anotherTitle }}"
        if (line == lastLogged) return
        lastLogged = line
        android.util.Log.i("StreamPick", line)
    }

    private fun notePick(rules: StreamRules, list: RankedList, pick: Pick, busy: Set<Stream>) {
        val runnerUp = list.shown.firstOrNull { it.stream !== pick.stream }
        logPick(list, pick)
        fun words(reasons: List<Reason>) = reasons.joinToString(",") { r -> r.arg?.let { "${r.kind.name.lowercase()}:$it" } ?: r.kind.name.lowercase() }
        com.nuvio.tv.data.repository.ArcStreamPicks.note(
            decidedBy = "style:${rules.style.name.lowercase()}",
            winner = "${pick.stream.addonName} [${words(pick.reasons)}]",
            runnerUp = runnerUp?.let { "${it.stream.addonName} ${it.tier.name.lowercase()} [${words(it.reasons)}]${if (it.stream in busy) " busy host" else ""}" } ?: "none"
        )
    }
}
