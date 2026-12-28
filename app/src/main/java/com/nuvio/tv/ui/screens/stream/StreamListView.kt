package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.Pick
import com.nuvio.tv.core.streamrules.PickContext
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.RankedList
import com.nuvio.tv.core.streamrules.RankedStream
import com.nuvio.tv.core.streamrules.Readiness
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.PlainWords
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StreamTraits
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class FilterGroup { QUICK, LANGUAGE, PICTURE, SOURCE, SOUND, VIDEO }

enum class FilterKey(val group: FilterGroup) {
    READY(FilterGroup.QUICK), IMAX(FilterGroup.QUICK),
    MULTI_AUDIO(FilterGroup.LANGUAGE), DUBBED(FilterGroup.LANGUAGE),
    DV_ONLY(FilterGroup.PICTURE), DV_HDR10(FilterGroup.PICTURE), HDR10_PLUS(FilterGroup.PICTURE),
    HDR10(FilterGroup.PICTURE), SDR(FilterGroup.PICTURE),
    REMUX(FilterGroup.SOURCE), BLURAY(FilterGroup.SOURCE), WEB_DL(FilterGroup.SOURCE),
    ATMOS(FilterGroup.SOUND), TRUEHD(FilterGroup.SOUND), DTS_X(FilterGroup.SOUND), DTS_HD_MA(FilterGroup.SOUND),
    DTS(FilterGroup.SOUND), DOLBY_DIGITAL(FilterGroup.SOUND),
    HEVC(FilterGroup.VIDEO), H264(FilterGroup.VIDEO), AV1(FilterGroup.VIDEO), VC1(FilterGroup.VIDEO),
    VP9(FilterGroup.VIDEO), HI10P(FilterGroup.VIDEO)
}

enum class FilterState { SHOW, ONLY, HIDE;
    fun next(): FilterState = entries[(ordinal + 1) % entries.size]
}

data class FilterRow(val key: FilterKey, val count: Int, val state: FilterState, val hiddenForTv: Boolean)

/** A release group in this list; [name] null for the streams that name none. */
data class ReleaseGroupRow(val name: String?, val count: Int, val state: FilterState) {
    val key: String get() = NameFilter.groupKey(name)
}

/** The part of this visit's filter that goes by names: release groups, and a word anywhere in the text. */
data class NameFilter(val groups: Map<String, FilterState> = emptyMap(), val word: String = "") {
    val hasWord: Boolean get() = PlainWords.normalise(word).isNotEmpty()
    val count: Int get() = groups.size + if (hasWord) 1 else 0

    fun cycle(key: String): NameFilter {
        val next = (groups[key] ?: FilterState.SHOW).next()
        return copy(groups = if (next == FilterState.SHOW) groups - key else groups + (key to next))
    }

    fun keepsGroup(name: String?): Boolean {
        val state = groups[groupKey(name)]
        return state != FilterState.HIDE && (state == FilterState.ONLY || groups.values.none { it == FilterState.ONLY })
    }

    companion object {
        fun groupKey(name: String?): String = name?.trim().orEmpty().lowercase()
    }
}

/** How many streams hold the word, whatever else is filtered, and what the first few are called. */
data class WordHits(val count: Int, val examples: List<String>)

data class StreamRowInfo(
    val tier: Tier,
    val reasons: List<Reason>,
    val alsoOn: Int = 0,
    val traits: StreamTraits? = null,
    val item: RankedStream? = null,
    /** The add-on whose own heading this row sits under, when that add-on sorts for itself beside others. */
    val section: String? = null,
    /** What its card shows; null keeps the add-on's own text. */
    val card: SourceCard? = null
) {
    val warnsOfSpeed: Boolean get() = tier != Tier.HIDDEN_BY_STYLE && tier != Tier.HIDDEN_FOR_TV &&
        (tier == Tier.MAY_BUFFER || reasons.any { it.kind == ReasonKind.MAY_BUFFER })

    val ofAnotherTitle: Boolean get() = reasons.any { it.kind == ReasonKind.ANOTHER_TITLE }

    /** What the row says of itself in any group: why it is hidden, or that its file belongs to another title. */
    val ownReasons: List<Reason> get() = when (tier) {
        Tier.HIDDEN_BY_STYLE, Tier.HIDDEN_FOR_TV -> reasons
        else -> reasons.filter { it.kind == ReasonKind.ANOTHER_TITLE }
    }
}

data class PlayBest(val stream: Stream, val reasons: List<Reason>, val addonFirstPick: String?)

/** Resolution (bucketed: 2160, 1080, 720, 480, or unknown) and kind of release, the pair the list shows a few of. */
data class StreamPair(val resolution: Int?, val source: SourceType)

/** Links of one heading held back beyond [StreamCap.PER_PAIR] of a pair; [first] is where focus goes once shown. */
data class MoreInTier(val count: Int, val first: Stream, val pairs: List<StreamPair>)

/** How many links sit under one add-on's own heading, or, with no name, in the groups below them. */
data class ListPart(val section: String?, val matched: Int, val total: Int)

/** What the stream screen draws: rows line up with the full list of the view, headings come from their tiers. */
data class StreamListView(
    val rows: List<StreamRowInfo> = emptyList(),
    val total: Int = 0,
    val sort: ListSort = ListSort.BEST_MATCH,
    val sortChanged: Boolean = false,
    val addonOrder: Boolean = false,
    val filters: Map<FilterKey, FilterState> = emptyMap(),
    val filterRows: List<FilterRow> = emptyList(),
    val hiddenByStyle: List<Stream> = emptyList(),
    val hiddenByStyleRows: List<StreamRowInfo> = emptyList(),
    val hiddenForTv: List<Stream> = emptyList(),
    val hiddenForTvRows: List<StreamRowInfo> = emptyList(),
    val playBest: PlayBest? = null,
    val matched: Int = rows.size,
    val more: Map<Tier, MoreInTier> = emptyMap(),
    val ranked: Boolean = true,
    /** The view holds one add-on only, set to "Let my add-on decide". */
    val ownOrder: Boolean = false,
    val parts: List<ListPart> = emptyList(),
    val style: com.nuvio.tv.core.streamrules.ViewingStyle = com.nuvio.tv.core.streamrules.ViewingStyle.CUSTOM,
    /** Extra controls on the streams page is off: links only, plus the hidden streams. */
    val plain: Boolean = false,
    val names: NameFilter = NameFilter(),
    val groupRows: List<ReleaseGroupRow> = emptyList(),
    val wordHits: WordHits? = null
) {
    val filterCount: Int get() = filters.count { it.value != FilterState.SHOW } + names.count

    /** One heading for the whole list: groups are for Best match, and never cut up an add-on that sorts for itself. */
    val flat: Boolean get() = addonOrder || sort != ListSort.BEST_MATCH || ownOrder
}

internal object StreamCap {
    const val PER_PAIR = 3
    private val capped = setOf(Tier.BEST, Tier.GOOD, Tier.MAY_BUFFER, Tier.OTHER)

    fun bucket(resolution: Int?): Int? = when {
        resolution == null || resolution <= 0 -> null
        resolution >= 1800 -> 2160
        resolution >= 900 -> 1080
        resolution >= 600 -> 720
        else -> 480
    }

    fun pairOf(traits: StreamTraits) = StreamPair(bucket(traits.resolution), traits.source)

    /**
     * Keeps the first [PER_PAIR] links of each pair within a heading, in list order; the rest of a heading not in
     * [expanded] is held back. Links not ranked yet are never held back, nor are the ones SeaDex lists as best,
     * which don't use up a place either.
     */
    fun <T> apply(items: List<Pair<T, StreamRowInfo>>, expanded: Set<Tier>, streamOf: (T) -> Stream): Pair<List<Pair<T, StreamRowInfo>>, Map<Tier, MoreInTier>> {
        val seen = HashMap<Pair<Tier, StreamPair>, Int>()
        val kept = ArrayList<Pair<T, StreamRowInfo>>(items.size)
        val held = LinkedHashMap<Tier, MutableList<Pair<T, StreamPair>>>()
        for (item in items) {
            val info = item.second
            val traits = info.traits
            val listed = info.reasons.any { it.kind == ReasonKind.SEADEX_BEST }
            if (traits == null || listed || info.section != null || info.tier !in capped) { kept += item; continue }
            val pair = pairOf(traits)
            val n = (seen[info.tier to pair] ?: 0) + 1
            seen[info.tier to pair] = n
            if (n <= PER_PAIR || info.tier in expanded) kept += item
            else held.getOrPut(info.tier) { ArrayList() } += item.first to pair
        }
        val more = held.mapValues { (_, list) ->
            MoreInTier(list.size, streamOf(list.first().first), list.map { it.second }.distinct())
        }
        return kept to more
    }
}

internal object StreamFilters {
    private val atmosCarriers = setOf(AudioFormat.TRUEHD, AudioFormat.DDP)

    fun matches(key: FilterKey, traits: StreamTraits): Boolean = when (key) {
        FilterKey.READY -> traits.readiness == Readiness.READY
        FilterKey.IMAX -> StreamFlag.IMAX in traits.flags
        FilterKey.MULTI_AUDIO -> StreamFlag.MULTI in traits.flags || traits.severalAudio
        FilterKey.DUBBED -> StreamFlag.DUBBED in traits.flags
        FilterKey.DV_ONLY -> HdrFormat.DV_ONLY in traits.hdr
        FilterKey.DV_HDR10 -> HdrFormat.DV_HDR10 in traits.hdr
        FilterKey.HDR10_PLUS -> HdrFormat.HDR10_PLUS in traits.hdr
        FilterKey.HDR10 -> HdrFormat.HDR10 in traits.hdr
        FilterKey.SDR -> traits.hdr.isEmpty()
        FilterKey.REMUX -> traits.source == SourceType.REMUX
        FilterKey.BLURAY -> traits.source == SourceType.BLURAY
        FilterKey.WEB_DL -> traits.source == SourceType.WEB_DL
        FilterKey.ATMOS -> AudioFormat.ATMOS in traits.audio
        FilterKey.TRUEHD -> AudioFormat.TRUEHD in traits.audio
        FilterKey.DTS_X -> AudioFormat.DTS_X in traits.audio
        FilterKey.DTS_HD_MA -> AudioFormat.DTS_HD_MA in traits.audio
        FilterKey.DTS -> AudioFormat.DTS in traits.audio
        FilterKey.DOLBY_DIGITAL -> AudioFormat.DD in traits.audio || AudioFormat.DDP in traits.audio
        FilterKey.HEVC -> traits.videoCodec == VideoCodec.HEVC
        FilterKey.H264 -> traits.videoCodec == VideoCodec.AVC
        FilterKey.AV1 -> traits.videoCodec == VideoCodec.AV1
        FilterKey.VC1 -> traits.videoCodec == VideoCodec.VC1
        FilterKey.VP9 -> traits.videoCodec == VideoCodec.VP9
        FilterKey.HI10P -> traits.hi10p
    }

    private fun soundKey(track: AudioFormat): FilterKey? = when (track) {
        AudioFormat.ATMOS -> FilterKey.ATMOS
        AudioFormat.TRUEHD -> FilterKey.TRUEHD
        AudioFormat.DTS_X -> FilterKey.DTS_X
        AudioFormat.DTS_HD_MA -> FilterKey.DTS_HD_MA
        AudioFormat.DTS -> FilterKey.DTS
        AudioFormat.DD, AudioFormat.DDP -> FilterKey.DOLBY_DIGITAL
        else -> null
    }

    /** A stream stays while any of its listed audio tracks is allowed. Atmos rides on the TrueHD or DD+ track. */
    private fun soundAllowed(traits: StreamTraits, filters: Map<FilterKey, FilterState>): Boolean {
        val only = filters.filter { it.key.group == FilterGroup.SOUND && it.value == FilterState.ONLY }.keys
        val hide = filters.filter { it.key.group == FilterGroup.SOUND && it.value == FilterState.HIDE }.keys
        if (only.isEmpty() && hide.isEmpty()) return true
        if (only.isNotEmpty() && only.none { matches(it, traits) }) return false
        if (hide.isEmpty() || traits.audio.isEmpty()) return true
        val atmos = AudioFormat.ATMOS in traits.audio
        val tracks = traits.audio - AudioFormat.ATMOS
        if (tracks.isEmpty()) return FilterKey.ATMOS !in hide
        return tracks.any { track ->
            val key = soundKey(track)
            (key == null || key !in hide) && !(atmos && FilterKey.ATMOS in hide && track in atmosCarriers)
        }
    }

    fun keeps(traits: StreamTraits, filters: Map<FilterKey, FilterState>): Boolean {
        if (filters.isEmpty() || filters.values.all { it == FilterState.SHOW }) return true
        for (group in FilterGroup.entries) {
            if (group == FilterGroup.SOUND) continue
            val only = filters.filter { it.key.group == group && it.value == FilterState.ONLY }.keys
            // Ready to play and IMAX have nothing to do with each other, so both must fit.
            if (only.isNotEmpty() && !(if (group == FilterGroup.QUICK) only.all { matches(it, traits) } else only.any { matches(it, traits) })) return false
            if (filters.any { it.key.group == group && it.value == FilterState.HIDE && matches(it.key, traits) }) return false
        }
        return soundAllowed(traits, filters)
    }

    /** Rows with no match for this title are left out; a format only this TV's hidden streams have reads "Hidden for this TV". */
    fun rows(visible: List<StreamTraits>, tvHidden: List<StreamTraits>, filters: Map<FilterKey, FilterState>): List<FilterRow> =
        FilterKey.entries.mapNotNull { key ->
            val shown = visible.count { matches(key, it) }
            val hidden = tvHidden.count { matches(key, it) }
            when {
                shown > 0 -> FilterRow(key, shown, filters[key] ?: FilterState.SHOW, false)
                hidden > 0 -> FilterRow(key, hidden, FilterState.SHOW, true)
                else -> null
            }
        }

    /** The groups in the list, most streams first; one the viewer set stays, also where this view has none of it. */
    fun groupRows(visible: List<StreamTraits>, names: NameFilter): List<ReleaseGroupRow> {
        val found = visible.groupBy { NameFilter.groupKey(it.group) }
        val rows = found.map { (key, list) ->
            val name = list.mapNotNull { it.group?.trim()?.takeIf(String::isNotEmpty) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ReleaseGroupRow(name, list.size, names.groups[key] ?: FilterState.SHOW)
        } + names.groups.filterKeys { it !in found }.map { (key, state) -> ReleaseGroupRow(key.ifEmpty { null }, 0, state) }
        return rows.sortedWith(compareBy<ReleaseGroupRow> { it.name == null }.thenByDescending { it.count }.thenBy { it.key })
    }
}

/**
 * One [StreamChoice.rank] result for every link that arrived, kept by a key that survives badge updates
 * (a badged copy is a new [Stream]). Views (All, one source, this visit's filter) are cut from it.
 */
internal class StreamRanking(
    val rules: StreamRules,
    val sortOverride: ListSort?,
    val ranked: RankedList,
    private val keyOf: (Stream) -> String,
    /** The streams the rules hide, ranked among themselves, for a view made only of them. */
    private val hiddenAlone: RankedList? = null
) {
    private val position = HashMap<String, Int>(ranked.shown.size * 2)
    private val shownByKey = HashMap<String, RankedStream>(ranked.shown.size * 2)
    private val hiddenByKey = HashMap<String, RankedStream>(ranked.hidden.size * 2)
    private val foldedKeys = HashSet<String>()
    private val cards = java.util.IdentityHashMap<StreamTraits, SourceCard?>()
    /** Made the first time a word is looked for. */
    private val texts = java.util.concurrent.ConcurrentHashMap<String, String>()

    init {
        (ranked.shown + ranked.hidden + hiddenAlone?.shown.orEmpty()).forEach { cards[it.traits] = SourceCard.of(it.stream, it.traits) }
        ranked.shown.forEachIndexed { index, item ->
            val key = keyOf(item.stream)
            position.putIfAbsent(key, index)
            shownByKey.putIfAbsent(key, item)
            item.alsoOn.forEach { foldedKeys += keyOf(it) }
        }
        ranked.hidden.forEach { hiddenByKey.putIfAbsent(keyOf(it.stream), it) }
    }

    fun covers(streams: List<Stream>): Boolean = streams.all {
        val key = keyOf(it)
        key in position || key in hiddenByKey || key in foldedKeys
    }

    fun shown(stream: Stream): RankedStream? = shownByKey[keyOf(stream)]

    fun card(item: RankedStream): SourceCard? = cards[item.traits]

    private fun textOf(stream: Stream): String = texts.getOrPut(keyOf(stream)) { PlainWords.searchable(stream) }

    /** The word can stand in the text of any copy a row stands for. */
    private fun holds(row: Pair<Stream, StreamRowInfo>, word: String): Boolean =
        PlainWords.holds(textOf(row.first), word) || row.second.item?.alsoOn.orEmpty().any { PlainWords.holds(textOf(it), word) }

    data class Cut(val streams: List<Stream>, val view: StreamListView)

    /**
     * The view of [chosen] (All, or one source). Links that arrived after the ranking go last, or, in add-on order,
     * where the add-on grouping puts them, until the ranking catches up.
     */
    fun cut(
        chosen: List<Stream>,
        filters: Map<FilterKey, FilterState>,
        effectiveSort: ListSort,
        addonOrderFallback: (List<Stream>) -> List<Stream>,
        expanded: Set<Tier> = emptySet(),
        capPairs: Boolean = false,
        grouped: Boolean = false,
        names: NameFilter = NameFilter()
    ): Cut {
        val known = ArrayList<Pair<Stream, RankedStream>>(chosen.size)
        val late = ArrayList<Stream>()
        val styleHidden = ArrayList<Pair<Stream, RankedStream>>()
        val tvHidden = ArrayList<Pair<Stream, RankedStream>>()
        for (stream in chosen) {
            val key = keyOf(stream)
            val shown = shownByKey[key]
            when {
                shown != null -> known += stream to shown
                key in foldedKeys -> Unit
                hiddenByKey[key] != null -> {
                    val hidden = hiddenByKey.getValue(key)
                    if (hidden.tier == Tier.HIDDEN_FOR_TV) tvHidden += stream to hidden else styleHidden += stream to hidden
                }
                else -> late += stream
            }
        }
        var ordered: List<Pair<Stream, StreamRowInfo>>
        if (known.isEmpty() && late.isEmpty() && styleHidden.isNotEmpty()) {
            // A view made only of streams the rules hide shows them all, ranked, as the list always has.
            val inView = styleHidden.associateBy { keyOf(it.first) }
            ordered = hiddenAlone?.shown?.mapNotNull { item ->
                (listOf(item.stream) + item.alsoOn).firstNotNullOfOrNull { inView[keyOf(it)] }?.let { it.first to info(item) }
            }?.distinctBy { keyOf(it.first) } ?: styleHidden.map { it.first to info(it.second) }
            styleHidden.clear()
        } else {
            known.sortBy { position.getValue(keyOf(it.first)) }
            ordered = known.map { it.first to info(it.second) }
            if (late.isNotEmpty()) {
                ordered = if (effectiveSort == ListSort.SOURCE_ORDER) {
                    val infos = HashMap<String, StreamRowInfo>(ordered.size * 2)
                    ordered.forEach { infos[keyOf(it.first)] = it.second }
                    addonOrderFallback(known.map { it.first } + late).map { it to (infos[keyOf(it)] ?: StreamRowInfo(Tier.OTHER, emptyList())) }
                } else ordered + late.map { it to StreamRowInfo(Tier.OTHER, emptyList()) }
            }
        }
        val total = ordered.size
        val visibleTraits = ordered.mapNotNull { it.second.traits }
        val withWord = if (names.hasWord) ordered.filterTo(java.util.Collections.newSetFromMap(java.util.IdentityHashMap())) { holds(it, names.word) } else null
        val filtered = if (names.count > 0 || filters.values.any { it != FilterState.SHOW }) {
            ordered.filter { row ->
                val traits = row.second.traits
                (withWord == null || row in withWord) &&
                    (traits == null || StreamFilters.keeps(traits, filters) && names.keepsGroup(traits.group))
            }
        } else ordered
        val best = playBest(filtered.map { it.first }, chosen)
        val deciding = if (rules.isCustom) emptySet() else
            rules.aggregators.filterValues { it == com.nuvio.tv.core.streamrules.AggregatorMode.ADDON_DECIDES }.keys
        val inView = ordered.mapTo(HashSet()) { it.first.addonName }
        val ownOrder = inView.size == 1 && inView.first() in deciding
        val inGroups = !rules.isCustom && effectiveSort == ListSort.BEST_MATCH && !ownOrder
        val sections = if (grouped && inGroups) sectionsOf(chosen, ordered, deciding) else emptyList()
        // A blended add-on keeps its order inside each group, so its links can arrive with the groups mixed.
        val arranged = if (!grouped || !inGroups) filtered else {
            val bySection = filtered.groupBy { row -> row.first.addonName.takeIf { it in sections } }
            sections.flatMap { name -> bySection[name].orEmpty().map { it.first to it.second.copy(section = name) } } +
                bySection[null].orEmpty().sortedBy { groupPlace(it.second.tier) }
        }
        val parts = if (sections.isEmpty()) emptyList() else (sections + null).map { name ->
            fun count(rows: List<Pair<Stream, StreamRowInfo>>) = rows.count { row -> row.first.addonName.takeIf { it in sections } == name }
            ListPart(name, count(filtered), count(ordered))
        }
        val (shown, more) = if (!capPairs || rules.plainList || !inGroups) arranged to emptyMap<Tier, MoreInTier>()
            else StreamCap.apply(arranged, expanded) { it }
        val view = StreamListView(
            rows = shown.map { it.second },
            matched = filtered.size,
            more = more,
            total = total,
            sort = effectiveSort,
            sortChanged = sortOverride != null,
            addonOrder = effectiveSort == ListSort.SOURCE_ORDER,
            ownOrder = ownOrder,
            parts = parts,
            style = rules.style,
            plain = rules.plainList,
            filters = filters.filterValues { it != FilterState.SHOW },
            filterRows = StreamFilters.rows(visibleTraits, tvHidden.map { it.second.traits }, filters),
            hiddenByStyle = styleHidden.map { it.first },
            hiddenByStyleRows = styleHidden.map { info(it.second) },
            hiddenForTv = tvHidden.map { it.first },
            hiddenForTvRows = tvHidden.map { info(it.second) },
            playBest = best,
            names = names,
            groupRows = StreamFilters.groupRows(visibleTraits, names),
            wordHits = withWord?.let { hits ->
                WordHits(hits.size, ordered.asSequence().filter { it in hits }.take(3).map { nameOf(it.first) }.toList())
            }
        )
        return Cut(shown.map { it.first }, view)
    }

    /** The add-ons that get a heading of their own, in Source priority order, else in add-on order. */
    private fun sectionsOf(chosen: List<Stream>, rows: List<Pair<Stream, StreamRowInfo>>, deciding: Set<String>): List<String> {
        if (deciding.isEmpty()) return emptyList()
        val mine = rows.filter { it.first.addonName in deciding }.groupBy { it.first.addonName }
        val inAddonOrder = chosen.map { it.addonName }.distinct().filter { it in mine }
        val priority = rules.sourcePriority ?: return inAddonOrder
        return inAddonOrder.sortedBy { name ->
            mine.getValue(name).minOf { (_, info) -> info.traits?.let { priority.rankOf(it.origin) } ?: Int.MAX_VALUE }
        }
    }

    private fun groupPlace(tier: Tier): Int = when (tier) {
        Tier.BEST -> 0
        Tier.GOOD -> 1
        Tier.OTHER -> 2
        Tier.MAY_BUFFER -> 3
        Tier.HIDDEN_BY_STYLE -> 4
        Tier.HIDDEN_FOR_TV -> 5
    }

    /** The plain list drops why the top one won, never its speed warning. */
    private fun info(item: RankedStream) = StreamRowInfo(item.tier, if (rules.plainList && item.tier == Tier.BEST) item.reasons.filter { it.kind == ReasonKind.MAY_BUFFER } else item.reasons, item.alsoOn.size, item.traits, item, card = card(item))

    private fun playBest(view: List<Stream>, chosen: List<Stream>): PlayBest? {
        // Under the viewer's own rules it would only be the first link again.
        if (view.isEmpty() || rules.isCustom || rules.plainList) return null
        var items = view.mapNotNull { stream -> shownByKey[keyOf(stream)]?.copy(stream = stream) }
        if (items.isEmpty()) return null
        var busy = com.nuvio.tv.core.player.BusyHosts.app.busyIn(items.map { it.stream })
        if (busy.isNotEmpty()) {
            // A copy may take over from a row on a busy host, but only one from the add-on being looked at.
            val inView = chosen.associateBy(keyOf)
            items = items.map { item -> item.copy(alsoOn = item.alsoOn.mapNotNull { inView[keyOf(it)] }) }
            busy = com.nuvio.tv.core.player.BusyHosts.app.busyIn(items.flatMap { listOf(it.stream) + it.alsoOn })
        }
        val list = RankedList(ranked.rulesVersion, items, emptyList(), ranked.nothingMatched, items.map { it.stream })
        val pick: Pick = StreamChoice.pick(
            list, rules, Purpose.PLAY_BEST, PickContext(busy = busy)
        ) ?: return null
        val addon = pick.stream.addonName.takeIf {
            rules.aggregators[it] == com.nuvio.tv.core.streamrules.AggregatorMode.ADDON_DECIDES
        }
        // Said only when Arc let it through on purpose: not when the whole list is over the speed, nor for an add-on's own pick.
        val slow = pick.reasons.filter { it.kind == ReasonKind.MAY_BUFFER && !rules.stayWithinSpeed && addon == null }
        return PlayBest(pick.stream, slow + pick.reasons.filter { it.kind != ReasonKind.MAY_BUFFER }, addon)
    }

    /** What the viewer knows a stream by: its file name, else the first line of its text. */
    private fun nameOf(stream: Stream): String = sequenceOf(
        stream.behaviorHints?.filename, stream.clientResolve?.filename, stream.clientResolve?.torrentName, stream.description, stream.title, stream.name
    ).mapNotNull { text -> text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() }.firstOrNull().orEmpty()

    companion object {
        fun rank(
            all: List<Stream>,
            rules: StreamRules,
            sortOverride: ListSort?,
            runtimeMs: Long?,
            addonOrder: (List<Stream>) -> List<Stream>,
            originalLanguage: String? = null,
            anime: Boolean = false,
            airingSeason: Int? = null,
            keyOf: (Stream) -> String
        ): StreamRanking {
            val sort = effectiveSort(rules, sortOverride)
            val input = if (sort == ListSort.SOURCE_ORDER) addonOrder(all) else all
            val ranked = StreamChoice.rank(input, rules, sortOverride, runtimeMs, originalLanguage, anime, airingSeason)
            val styleHidden = ranked.hidden.filter { it.tier == Tier.HIDDEN_BY_STYLE }.map { it.stream }
            val alone = if (styleHidden.isEmpty()) null else StreamChoice.rank(styleHidden, rules, sortOverride, runtimeMs, originalLanguage, anime, airingSeason)
            return StreamRanking(rules, sortOverride, ranked, keyOf, alone)
        }

        /** The sort the list shows: today's saved sort under the viewer's own rules, else the style's. */
        fun effectiveSort(rules: StreamRules, sortOverride: ListSort?): ListSort {
            sortOverride?.let { return it }
            rules.listSort?.let { return it }
            return if (rules.isCustom) when (rules.autoPlay.listSort) {
                com.nuvio.tv.data.local.StreamListSort.SOURCE_ORDER -> ListSort.SOURCE_ORDER
                com.nuvio.tv.data.local.StreamListSort.RESOLUTION_THEN_SIZE -> ListSort.RESOLUTION_THEN_SIZE
                else -> ListSort.BEST_MATCH
            } else ListSort.BEST_MATCH
        }
    }
}

/**
 * The player's sources panel: the same ranking as the stream screen, worked out off the main thread, with the
 * hidden streams kept at the end under their own heading so nothing goes missing from the panel.
 */
internal class StreamListCutter(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val keyOf: (Stream) -> String,
    private val onRanked: () -> Unit
) {
    @Volatile var rules: StreamRules = StreamRules()
    @Volatile var runtimeMs: Long? = null
    @Volatile var originalLanguage: String? = null
    @Volatile var anime: Boolean = false
    @Volatile var airingSeason: Int? = null
    @Volatile private var ranking: StreamRanking? = null
    private var job: kotlinx.coroutines.Job? = null
    private val lock = Any()

    fun reset() = synchronized(lock) {
        job?.cancel()
        ranking = null
    }

    fun covers(all: List<Stream>): Boolean = ranking?.let { it.rules.version == rules.version && it.covers(all) } == true

    fun cut(all: List<Stream>, addonName: String?): StreamRanking.Cut {
        val chosen = if (addonName == null) all else all.filter { it.addonGroupName == addonName }
        val current = rules
        val sort = StreamRanking.effectiveSort(current, null)
        val ranked = ranking?.takeIf { it.rules.version == current.version }
        if (all.isNotEmpty() && (ranked == null || !ranked.covers(all))) schedule(all, current)
        if (ranked == null) {
            return StreamRanking.Cut(chosen, StreamListView(rows = chosen.map { StreamRowInfo(Tier.OTHER, emptyList()) },
                total = chosen.size, sort = sort, ranked = false, style = current.style, plain = current.plainList))
        }
        val cut = ranked.cut(chosen, emptyMap(), sort, { it }, grouped = true)
        val view = cut.view
        return StreamRanking.Cut(
            cut.streams + view.hiddenByStyle + view.hiddenForTv,
            view.copy(rows = view.rows + view.hiddenByStyleRows + view.hiddenForTvRows)
        )
    }

    private fun schedule(all: List<Stream>, current: StreamRules) = synchronized(lock) {
        job?.cancel()
        val runtime = runtimeMs
        val language = originalLanguage
        val isAnime = anime
        val airing = airingSeason
        job = scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val next = StreamRanking.rank(all, current, null, runtime, { it }, language, isAnime, airing, keyOf)
            ensureActive()
            if (current.version != rules.version) return@launch
            ranking = next
            onRanked()
        }
    }
}

/** Genres as the stream screen receives them, one string. */
internal fun genresOf(text: String?): List<String> =
    text?.split(',', '|', '/', '\u2022', '\u00B7')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
