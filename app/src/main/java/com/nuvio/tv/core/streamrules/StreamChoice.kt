package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.player.StreamListOrder
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.Stream
import java.util.IdentityHashMap

enum class Tier { BEST, GOOD, MAY_BUFFER, OTHER, HIDDEN_BY_STYLE, HIDDEN_FOR_TV }

enum class ReasonKind {
    RESOLUTION, REMUX, DOLBY_VISION, PLAYS_AS_HDR10, HDR10_PLUS, HDR10, ATMOS, LOSSLESS, CORE_TRACK, STEREO,
    READY_TO_PLAY, NEEDS_DOWNLOAD, FITS_SPEED, MAY_BUFFER, SOURCE_PRIORITY, PREFERRED, ADDON_ORDER,
    /** arg "group|LIST|tier", for example "FraMeSToR|REMUX|1". */
    TRUSTED_GROUP,
    /** SeaDex lists this anime release as best (arg RELEASE), or a release like it from the same group (arg GROUP). */
    SEADEX_BEST,
    /** arg is the group. */
    LOW_QUALITY_GROUP,
    /** Bitrate far below what its resolution and source should have: often mislabelled or squeezed. arg = Mbps. */
    SMALL_FOR_LABEL,
    /** The file name names another film or show (arg). */
    ANOTHER_TITLE,
    /** Real-Debrid may refuse to fetch this kind of release (its copyright blocks). */
    DEBRID_MAY_REFUSE,
    /** A season pack for a season still airing: not every episode is in it yet. */
    INCOMPLETE_PACK,
    /** A 4K Blu-ray encode from an unknown group when no 4K remux or trusted 4K encode exists. */
    UNTRUSTED_4K_ENCODE,
    /** Top release groups first chose it; arg is the group, null for a SeaDex release without one. */
    TOP_GROUP,
    FAILS_ON_THIS_TV, SLOW_ON_THIS_TV, DOLBY_VISION_ONLY, NEVER_CHOICE, MISSING_MUST
}

data class Reason(val kind: ReasonKind, val arg: String? = null)

data class RankedStream(
    val stream: Stream,
    val traits: StreamTraits,
    val tier: Tier,
    val reasons: List<Reason>,
    val alsoOn: List<Stream> = emptyList(),
    val score: Double = 0.0,
    /** With Top release groups first on: 0 own Prefer group, 1 SeaDex best, 2 SeaDex alternative, 3 to 5 TRaSH tier 1 to 3. */
    val topTier: Int? = null,
    /** Names its audio languages, and none of them is one the viewer listens to or the title's own. */
    val foreign: Boolean = false,
    /** Its file name names another film or show, while another source has the right one. */
    val anotherTitle: Boolean = false
)

data class RankedList(
    val rulesVersion: Long,
    val shown: List<RankedStream>,
    val hidden: List<RankedStream>,
    val nothingMatched: Boolean,
    internal val input: List<Stream>
) {
    val streams: List<Stream> get() = shown.map { it.stream }
}

enum class Purpose { LIST, AUTO_PLAY, PLAY_BEST, NEXT_EPISODE, FALLBACK, PREFETCH }

data class PickContext(
    val bingeGroup: String? = null,
    val bingeGroupOnly: Boolean = false,
    val tried: Set<Stream> = emptySet(),
    val answered: Set<SourceKey>? = null,
    /** On a host that is turning requests away: taken only when nothing as good is left. */
    val busy: Set<Stream> = emptySet()
)

data class Pick(val stream: Stream, val reasons: List<Reason>, val decidedEarly: Boolean = false)

/** The one place that orders, filters and picks streams. Screens ask it and show what comes back. */
object StreamChoice {
    private const val GOOD_GAP = 12.0
    private const val MAX_GOOD = 3

    fun rank(
        streams: List<Stream>,
        rules: StreamRules,
        sortOverride: ListSort? = null,
        runtimeMs: Long? = null,
        originalLanguage: String? = null,
        anime: Boolean = false,
        airingSeason: Int? = null
    ): RankedList = if (rules.isCustom) rankCustom(streams, rules, sortOverride, runtimeMs) else rankStyled(streams, rules, sortOverride, runtimeMs, originalLanguage, anime, airingSeason)

    /**
     * Ranks and picks in one go. Today's settings (CUSTOM) go straight to today's selector without ranking the list,
     * so auto play costs what it cost before.
     */
    fun choose(
        streams: List<Stream>,
        rules: StreamRules,
        purpose: Purpose,
        context: PickContext = PickContext(),
        runtimeMs: Long? = null,
        originalLanguage: String? = null,
        anime: Boolean = false,
        airingSeason: Int? = null
    ): Stream? {
        if (streams.isEmpty()) return null
        if (rules.isCustom && purpose != Purpose.PLAY_BEST && purpose != Purpose.LIST) {
            val right = FileTitles.right(streams, rules.titles)
            if (right.size < streams.size) {
                return choose(right, rules, purpose, context, runtimeMs, originalLanguage, anime, airingSeason)
            }
            fun select(left: Set<Stream>): Stream? = selectLegacy(
                if (left.isEmpty()) streams else streams.filter { it !in left }, rules, rules.autoPlay.mode, rules.autoPlay.listSort, context
            )
            val first = select(context.tried)
            if (first == null || first !in context.busy) return first
            val other = select(context.tried + context.busy) ?: return first
            return if (needsDownload(other) && !needsDownload(first)) first else other
        }
        return pick(rank(streams, rules, runtimeMs = runtimeMs, originalLanguage = originalLanguage, anime = anime, airingSeason = airingSeason), rules, purpose, context)?.stream
    }

    internal fun needsDownload(stream: Stream): Boolean = StreamReader.readinessOf(stream) == Readiness.NEEDS_DOWNLOAD

    fun pick(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext = PickContext()): Pick? {
        val first = pickFrom(list, rules, purpose, context)
        if (first == null || first.stream !in context.busy) return first
        val free = withFreeCopies(list, context)
        val other = pickFrom(free, rules, purpose, context.copy(tried = context.tried + context.busy)) ?: return first
        return if (isWorseKind(free, other.stream, list, first.stream)) first else other
    }

    /** One row stands for the same release from several sources: a row on a busy host moves to a copy that is not. */
    private fun withFreeCopies(list: RankedList, context: PickContext): RankedList {
        if (list.shown.none { it.stream in context.busy && it.alsoOn.isNotEmpty() }) return list
        return list.copy(shown = list.shown.map { row ->
            if (row.stream !in context.busy) return@map row
            for (copy in row.alsoOn) {
                if (copy in context.busy || copy in context.tried || !StreamAutoPlaySelector.isPlayable(copy)) continue
                val read = StreamReader.read(copy, null)
                if (row.traits.readiness == Readiness.READY && read.readiness != Readiness.READY) continue
                if (row.traits.readiness != Readiness.NEEDS_DOWNLOAD && read.readiness == Readiness.NEEDS_DOWNLOAD) continue
                return@map row.copy(
                    stream = copy,
                    traits = row.traits.copy(readiness = read.readiness, origin = read.origin, legacy = read.legacy),
                    alsoOn = row.alsoOn.filter { it !== copy } + row.stream
                )
            }
            row
        })
    }

    /** Going round a busy host must not start a download, or a file too big for the connection. */
    private fun isWorseKind(free: RankedList, other: Stream, list: RankedList, first: Stream): Boolean {
        val second = free.shown.firstOrNull { it.stream === other } ?: return false
        val best = list.shown.firstOrNull { it.stream === first } ?: return false
        return second.anotherTitle && !best.anotherTitle || second.foreign && !best.foreign ||
            second.traits.readiness == Readiness.NEEDS_DOWNLOAD && best.traits.readiness != Readiness.NEEDS_DOWNLOAD ||
            second.tier == Tier.MAY_BUFFER && best.tier != Tier.MAY_BUFFER
    }

    private fun pickFrom(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext): Pick? {
        val right = list.withoutAnotherTitle()
        if (right !== list) return pickFrom(right, rules, purpose, context)
        val understood = list.withoutForeign(context.tried)
        pickIn(understood, rules, purpose, context)?.let { return it }
        if (understood === list || context.bingeGroupOnly && styledMode(rules) != StreamAutoPlayMode.MANUAL) return null
        return pickIn(list, rules, purpose, context)
    }

    /** Without the files of another film or show. With nothing else left the viewer gets the list, never such a file. */
    private fun RankedList.withoutAnotherTitle(): RankedList {
        val (other, kept) = shown.partition { it.anotherTitle }
        return if (other.isEmpty()) this else copy(shown = kept, input = input.filter { stream -> other.none { it.stream === stream } })
    }

    /** The sources that name only languages the viewer doesn't listen to, for a caller that goes down the list itself. */
    fun foreign(streams: List<Stream>, rules: StreamRules, originalLanguage: String?, anime: Boolean): Set<Stream> {
        val understood = understood(rules, originalLanguage, anime)
        return if (understood.isEmpty()) emptySet() else streams.filterTo(HashSet()) { StreamReader.read(it).spoken.foreignTo(understood) }
    }

    private fun originalOf(originalLanguage: String?, anime: Boolean): String? =
        originalLanguage?.lowercase()?.take(2)?.let(::spokenCode) ?: if (anime) "ja" else null

    /** Null while it is not known what the viewer listens to. */
    private fun listensTo(rules: StreamRules, original: String?): Set<String>? = rules.listensTo?.let { listens ->
        listens.forTitle(original) + rules.choices.mapNotNull { (trait, choice) ->
            (trait as? Trait.Language)?.takeIf { choice == Choice.PREFER || choice == Choice.MUST }?.let { spokenCode(it.code) }
        }
    }

    private fun understood(rules: StreamRules, originalLanguage: String?, anime: Boolean): Set<String> {
        val original = originalOf(originalLanguage, anime)
        return listensTo(rules, original)?.plus(listOfNotNull(original)).orEmpty()
    }

    /**
     * Without the sources in a language the viewer doesn't listen to, as long as something else is left that needs no
     * download. With only downloads left beside them, what plays now goes first.
     */
    private fun RankedList.withoutForeign(tried: Set<Stream>): RankedList {
        if (shown.none { it.foreign }) return this
        val kept = shown.filterNot { it.foreign }
        val left = kept.filter { it.stream !in tried && StreamAutoPlaySelector.isPlayable(it.stream) }
        return when {
            left.isEmpty() -> this
            left.any { it.traits.readiness != Readiness.NEEDS_DOWNLOAD } -> copy(shown = kept)
            else -> copy(shown = shown.sortedBy { it.traits.readiness == Readiness.NEEDS_DOWNLOAD })
        }
    }

    private fun pickIn(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext): Pick? {
        val top = if (rules.isCustom) null else pickTopGroup(list, rules, purpose, context)
        val stream = top?.stream ?: (if (rules.isCustom) pickCustom(list, rules, purpose, context) else pickStyled(list, rules, purpose, context))
        stream ?: return null
        val own = list.shown.firstOrNull { it.stream === stream }
        val listHead = list.shown.firstOrNull { it.stream !in context.tried }
        val priority = rules.sourcePriority
        // Source priority, not the score, chose it: say where it comes from, or the viewer can't tell why.
        val fromSource = top == null && !rules.isCustom && priority != null && own != null && listHead != null &&
            own !== listHead && priority.rankOf(own.traits.origin) < priority.rankOf(listHead.traits.origin)
        val ownReasons = own?.reasons.orEmpty()
        val reasons = when {
            top != null -> listOf(Reason(ReasonKind.TOP_GROUP, top.traits.group)) + ownReasons
            fromSource -> listOf(Reason(ReasonKind.SOURCE_PRIORITY, stream.addonName)) + ownReasons
            else -> ownReasons
        }
        val early = context.answered?.let { canStartNow(list, rules, it, context.busy) } ?: false
        return Pick(stream, reasons, early)
    }

    /**
     * True once the pick can no longer change: the source holding the best ready stream has answered,
     * and so has every source ranked above it. Without a source priority the list waits as today. A stream on a
     * [busy] host holds no place: the sources after it may still bring the pick.
     */
    fun canStartNow(list: RankedList, rules: StreamRules, answered: Set<SourceKey>, busy: Set<Stream> = emptySet()): Boolean {
        val priority = rules.sourcePriority ?: return false
        if (rules.isCustom || rules.topGroupsFirst) return false
        if (list.nothingMatched) return false
        val shown = if (busy.isEmpty()) list.shown else withFreeCopies(list, PickContext(busy = busy)).shown.filter { it.stream !in busy }
        val rank = shown.filter { !it.foreign && !it.anotherTitle && matchesForPriority(it) }.minOfOrNull { priority.rankOf(it.traits.origin) } ?: return false
        return priority.order.filterIndexed { index, _ -> index <= rank }.all { key ->
            if (priority.byKind) answered.any { it.kind == key.kind } else key in answered
        }
    }

    /**
     * "Matches my preferences" for source priority: shown (passes Must have, Never and the TV), fits the speed
     * (not in May buffer) and ready to play. A lower source never wins only because it scores a little higher.
     */
    private fun matchesForPriority(item: RankedStream): Boolean =
        item.tier != Tier.MAY_BUFFER && mayStartNow(item.stream, item.traits)

    /** Ready, or a link whose add-on doesn't say: only a known download counts against it. */
    private fun mayStartNow(stream: Stream, traits: StreamTraits): Boolean = traits.readiness == Readiness.READY ||
        traits.readiness == Readiness.UNKNOWN && !stream.url.isNullOrBlank() && stream.builtInUsenetRank == null

    private fun legacySort(rules: StreamRules, sortOverride: ListSort?): StreamListSort = when (sortOverride ?: rules.listSort) {
        ListSort.SOURCE_ORDER -> StreamListSort.SOURCE_ORDER
        ListSort.RESOLUTION_THEN_SIZE -> StreamListSort.RESOLUTION_THEN_SIZE
        ListSort.BEST_MATCH -> StreamListSort.BEST_QUALITY_FIRST
        ListSort.QUICKEST, null -> rules.autoPlay.listSort
    }

    private fun rankCustom(streams: List<Stream>, rules: StreamRules, sortOverride: ListSort?, runtimeMs: Long?): RankedList {
        val sort = legacySort(rules, sortOverride)
        val traits = streams.map { StreamReader.read(it, runtimeMs) }
        val byIdentity = IdentityHashMap<Stream, Int>(streams.size)
        streams.forEachIndexed { index, stream -> byIdentity[stream] = index }
        val ordered: List<Stream>
        val kept: Set<Int>
        if (sort == StreamListSort.SOURCE_ORDER || streams.isEmpty()) {
            ordered = streams
            kept = streams.indices.toSet()
        } else {
            val order = StreamListOrder.of(streams, rules.legacy, sort) { byIdentity[it].toString() }
            ordered = order.apply(streams)
            kept = ordered.mapTo(HashSet()) { byIdentity.getValue(it) }
        }
        val quickest = (sortOverride ?: rules.listSort) == ListSort.QUICKEST
        val finalOrder = if (!quickest) ordered else ordered.sortedWith(
            compareBy<Stream> { if (traits[byIdentity.getValue(it)].readiness == Readiness.READY) 0 else 1 }
                .thenBy { traits[byIdentity.getValue(it)].sizeBytes ?: Long.MAX_VALUE }
        )
        val another = FileTitles.another(streams, rules.titles)
        val shown = finalOrder.mapIndexed { position, stream ->
            val index = byIdentity.getValue(stream)
            val named = another[streams[index]]?.let { Reason(ReasonKind.ANOTHER_TITLE, it) }
            RankedStream(stream, traits[index], tierByPosition(position), listOfNotNull(named) + reasonsFor(traits[index], rules), anotherTitle = named != null)
        }
        val hidden = streams.indices.filter { it !in kept }.map {
            RankedStream(streams[it], traits[it], Tier.HIDDEN_BY_STYLE, listOf(Reason(ReasonKind.NEVER_CHOICE)))
        }
        return RankedList(rules.version, shown, hidden, false, streams)
    }

    private fun tierByPosition(position: Int): Tier = when {
        position == 0 -> Tier.BEST
        position <= MAX_GOOD -> Tier.GOOD
        else -> Tier.OTHER
    }

    private fun pickCustom(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext): Stream? {
        if (purpose == Purpose.PLAY_BEST || purpose == Purpose.LIST) {
            return list.shown.firstOrNull { StreamAutoPlaySelector.isPlayable(it.stream) }?.stream
        }
        val pool = if (context.tried.isEmpty()) list.input else list.input.filter { it !in context.tried }
        return selectLegacy(pool, rules, rules.autoPlay.mode, rules.autoPlay.listSort, context)
    }

    private fun selectLegacy(
        streams: List<Stream>,
        rules: StreamRules,
        mode: StreamAutoPlayMode,
        listSort: StreamListSort,
        context: PickContext
    ): Stream? {
        val auto = rules.autoPlay
        val binge = context.bingeGroup
        return StreamAutoPlaySelector.selectAutoPlayStream(
            streams = streams,
            mode = mode,
            regexPattern = auto.regex,
            source = auto.scope,
            installedAddonNames = auto.installedAddonNames,
            selectedAddons = auto.selectedAddons,
            selectedPlugins = auto.selectedPlugins,
            preferredBingeGroup = binge,
            preferBingeGroupInSelection = binge != null,
            bingeGroupOnly = context.bingeGroupOnly,
            debridStreamPreferences = rules.legacy,
            listSort = listSort
        )
    }

    private class Judged(
        val index: Int,
        val stream: Stream,
        val traits: StreamTraits,
        var score: Double,
        val tvHidden: Reason?,
        var styleHidden: Reason?,
        /** Needs more than the measured speed: always said, but it only changes the place while that is asked for. */
        val overSpeed: Boolean,
        val mayBuffer: Boolean,
        var reasons: List<Reason>,
        val addonDecides: Boolean,
        /** An add-on that decides keeps what only the style would hide, not what the viewer ruled out. */
        val staysListed: Boolean,
        val best: BestMatch? = null,
        val trustedScore: Double = 0.0,
        val topTier: Int? = null,
        /** So small that the label can't be true, not only a lean encode. */
        val farTooSmall: Boolean = false,
        val foreign: Boolean = false,
        /** The other film or show its file name names. */
        val anotherTitle: String? = null
    ) {
        fun isJunk(reason: Reason): Boolean = reason.kind in QualityChecks.JUNK && (reason.kind != ReasonKind.SMALL_FOR_LABEL || farTooSmall)
    }

    private fun rankStyled(
        streams: List<Stream>,
        rules: StreamRules,
        sortOverride: ListSort?,
        runtimeMs: Long?,
        originalLanguage: String?,
        anime: Boolean,
        airingSeason: Int?
    ): RankedList {
        val weights = StylePresets.weights(rules.style)
        val language = originalLanguage?.lowercase()?.take(2)
        val listensTo = listensTo(rules, originalOf(originalLanguage, anime))
        val ownGroups = rules.choices.keys.filterIsInstance<Trait.Group>().mapTo(HashSet()) { it.name.lowercase() }
        val topLists = if (rules.topGroupsFirst) TrustedGroups.topLists(rules.trusted, language, anime, listensTo) else emptySet()
        val preset = StylePresets.defaultChoices(rules.style)
        val ownNever = rules.choices.filter { (trait, choice) -> choice == Choice.NEVER && preset[trait] != Choice.NEVER }
        val title = TitleFacts(language, TrustedGroups.listsInUse(rules.style, rules.trusted, language, anime, listensTo), ownGroups, anime, airingSeason, topLists, ownNever,
            understood = understood(rules, originalLanguage, anime))
        val another = FileTitles.another(streams, rules.titles)
        val judged = streams.mapIndexed { index, stream -> judge(index, stream, StreamReader.read(stream, runtimeMs), rules, weights, title, another[stream]) }
        raiseBest(judged, rules, title)
        QualityChecks.untrustedFourK(judged.filter { it.tvHidden == null && it.styleHidden == null }, rules, title)
        QualityChecks.hideJunkWhenPlenty(judged.filter { it.tvHidden == null }, rules)
        val tvHidden = judged.filter { it.tvHidden != null }
        val playable = judged.filter { it.tvHidden == null }
        var styleHidden = playable.filter { it.styleHidden != null && !it.staysListed }
        var visible = playable.filter { it.styleHidden == null || it.staysListed }
        var nothingMatched = false
        // A file of another title is no match, however well it fits, and one in a foreign language only when nothing else comes close.
        val matching = visible.filter { it.anotherTitle == null }
        val hiddenRight = styleHidden.filter { it.anotherTitle == null }.ifEmpty { if (visible.isEmpty()) styleHidden else emptyList() }
        val missingMust = hiddenRight.filter { it.styleHidden?.kind == ReasonKind.MISSING_MUST }
        val closest = when {
            // Closest matches: what a Must have left out, never what a Never ruled out.
            matching.isEmpty() -> missingMust.ifEmpty { hiddenRight }
            matching.all { it.foreign } -> missingMust.filterNot { it.foreign }
            else -> emptyList()
        }
        if (closest.isNotEmpty()) {
            val back = closest.toSet()
            visible = (visible + closest).sortedBy { it.index }
            styleHidden = styleHidden.filter { it !in back }
            nothingMatched = true
        }
        val foreignLast = visible.any { !it.foreign && it.anotherTitle == null && it.traits.readiness != Readiness.NEEDS_DOWNLOAD }
        val ordered = order(visible, rules, sortOverride, foreignLast)
        val folded = fold(ordered, rules)
        val shown = assignTiers(folded, foreignLast)
        val hidden = styleHidden.map { RankedStream(it.stream, it.traits, Tier.HIDDEN_BY_STYLE, listOfNotNull(it.styleHidden)) } +
            tvHidden.map { RankedStream(it.stream, it.traits, Tier.HIDDEN_FOR_TV, listOfNotNull(it.tvHidden)) }
        return RankedList(rules.version, shown, hidden, nothingMatched, streams)
    }

    private class TitleFacts(
        val originalLanguage: String?,
        val trustedLists: Set<TrustedList> = emptySet(),
        val ownGroups: Set<String> = emptySet(),
        val anime: Boolean = false,
        val airingSeason: Int? = null,
        val topLists: Set<TrustedList> = emptySet(),
        /** What the viewer set to Never themselves, without the style's own. */
        val ownNever: Map<Trait, Choice> = emptyMap(),
        /** The viewer's languages and the title's own; empty while they are not known. */
        val understood: Set<String> = emptySet()
    )

    /** The checks borrowed from experienced AIOStreams set-ups, done the engine's way: push down, hide only when there is plenty. */
    private object QualityChecks {
        private const val ENOUGH_GOOD = 10
        val JUNK = setOf(ReasonKind.LOW_QUALITY_GROUP, ReasonKind.SMALL_FOR_LABEL, ReasonKind.DEBRID_MAY_REFUSE, ReasonKind.UNTRUSTED_4K_ENCODE)

        /** Minimum believable bitrate (Mbps) for a resolution and source; anime only gets the overall floor. */
        fun floorMbps(traits: StreamTraits, anime: Boolean): Double {
            if (anime) return 0.67
            val res = traits.resolution ?: return 0.67
            return when {
                res >= 2160 -> when (traits.source) {
                    SourceType.REMUX -> 25.0; SourceType.BLURAY -> 13.6
                    SourceType.WEB_DL, SourceType.WEBRIP -> 4.6; SourceType.HDTV -> 11.33; else -> 0.67
                }
                res >= 1080 -> when (traits.source) {
                    SourceType.REMUX -> 13.6; SourceType.BLURAY -> 6.77
                    SourceType.WEB_DL, SourceType.WEBRIP -> 1.67; SourceType.HDTV -> 4.51; else -> 0.67
                }
                res >= 720 -> when (traits.source) {
                    SourceType.BLURAY -> 3.43; SourceType.WEB_DL, SourceType.WEBRIP -> 1.67; SourceType.HDTV -> 2.28; else -> 0.67
                }
                else -> 0.67
            }
        }

        private const val SMALL_PENALTY = 20.0
        private const val FAR_TOO_SMALL = 0.6
        const val SMALL_WORTH_SAYING = SMALL_PENALTY / 2

        /** Grows with the distance below the floor, and is full at [FAR_TOO_SMALL] of it. */
        fun smallPenalty(mbps: Double, floor: Double): Double =
            if (mbps >= floor) 0.0 else SMALL_PENALTY * minOf(1.0, (1.0 - mbps / floor) / (1.0 - FAR_TOO_SMALL))

        fun farTooSmall(mbps: Double, floor: Double): Boolean = mbps < floor * FAR_TOO_SMALL

        private const val DOUBTFUL_REMUX_PENALTY = 10.0
        private const val DOUBTFUL_REMUX_MBPS = 40.0
        private val STREAMING_SOUND = setOf(AudioFormat.DD, AudioFormat.DDP, AudioFormat.AAC)

        /** A 4K disc nearly always brings lossless or DTS sound: a small "remux" that names neither is probably not one. */
        fun doubtfulRemuxPenalty(mbps: Double, traits: StreamTraits, style: ViewingStyle): Double {
            val doubtful = style == ViewingStyle.HOME_CINEMA && traits.source == SourceType.REMUX &&
                (traits.resolution ?: 0) >= 2160 && mbps < DOUBTFUL_REMUX_MBPS &&
                traits.audio.isNotEmpty() && STREAMING_SOUND.containsAll(traits.audio)
            return if (doubtful) DOUBTFUL_REMUX_PENALTY else 0.0
        }

        private val DISC_SOUND = setOf(AudioFormat.TRUEHD, AudioFormat.DTS_HD_MA, AudioFormat.DTS_X)

        /**
         * A media server may keep the file name to itself, and then the kind of release is unknown. Streaming services
         * send no lossless surround sound, so a file with it that is big enough for a disc encode counts as one.
         */
        fun surelyFromDisc(traits: StreamTraits, style: ViewingStyle): Boolean {
            if (style != ViewingStyle.HOME_CINEMA || traits.source != SourceType.UNKNOWN || traits.audio.none { it in DISC_SOUND }) return false
            val mbps = traits.bitrateMbps ?: return false
            val resolution = traits.resolution ?: return false
            return mbps >= (if (resolution >= 2160) 20.0 else if (resolution >= 1080) 12.0 else return false)
        }

        private val RD_BLOCKED = listOf("web-dl", "webrip", "bdrip", "hdrip", "dvdrip", "bluray.x264", "hdtv.x264", "hdtv.xvid", "web.x264", "web.h264")

        fun realDebridMayRefuse(stream: Stream, traits: StreamTraits): Boolean {
            if (traits.readiness == Readiness.READY) return false
            val service = (stream.clientResolve?.service ?: stream.debridCacheStatus?.providerId).orEmpty().lowercase()
            if (service != "realdebrid" && service != "real-debrid" && service != "rd") return false
            val text = com.nuvio.tv.core.debrid.DirectDebridStreamFilter.streamSearchText(stream)
            return RD_BLOCKED.any { text.contains(it) }
        }

        private val EPISODE = Regex("(^|[^a-z0-9])s\\d{1,2}[ ._-]?e\\d{1,3}|(^|[^a-z0-9])\\d{1,2}x\\d{2}([^0-9]|$)")
        private val SEASON = Regex("(^|[^a-z0-9])(s|season[ ._-]?)(\\d{1,2})([^0-9]|$)")

        /** A whole-season pack of the season still airing (no episode number in the name). */
        fun incompletePack(stream: Stream, airingSeason: Int?): Boolean {
            airingSeason ?: return false
            val text = com.nuvio.tv.core.debrid.DirectDebridStreamFilter.streamSearchText(stream)
            if (EPISODE.containsMatchIn(text)) return false
            return SEASON.findAll(text).any { it.groupValues[3].toIntOrNull() == airingSeason }
        }

        fun untrustedFourK(items: List<Judged>, rules: StreamRules, title: TitleFacts) {
            if (rules.style != ViewingStyle.HOME_CINEMA) return
            val fourK = items.filter { (it.traits.resolution ?: 0) >= 2160 }
            if (fourK.any { it.traits.source == SourceType.REMUX }) return
            val trusted = fourK.any { it.traits.source == SourceType.BLURAY && it.reasons.any { r -> r.kind == ReasonKind.TRUSTED_GROUP || r.kind == ReasonKind.SEADEX_BEST } }
            if (trusted) return
            fourK.filter { it.traits.source == SourceType.BLURAY && it.traits.group?.lowercase() !in title.ownGroups }.forEach {
                it.score -= 15.0
                it.reasons = it.reasons + Reason(ReasonKind.UNTRUSTED_4K_ENCODE)
            }
        }

        /** With plenty of good streams, the doubtful ones move to the hidden row; with few, they stay as fallbacks. */
        fun hideJunkWhenPlenty(items: List<Judged>, rules: StreamRules) {
            if (rules.trusted.lowQuality == Choice.DONT_MIND) return
            val shown = items.filter { it.styleHidden == null && !it.addonDecides }
            val (junk, good) = shown.partition { j -> j.best == null && j.reasons.any(j::isJunk) }
            if (junk.isEmpty()) return
            if (good.count { !it.foreign && it.anotherTitle == null && !it.mayBuffer && mayStartNow(it.stream, it.traits) } < ENOUGH_GOOD) return
            junk.forEach { j -> j.styleHidden = j.reasons.first(j::isJunk) }
        }
    }

    // "MA" (Movies Anywhere) as a word of its own in a web release, not the MA of DTS-HD MA.
    private val MOVIES_ANYWHERE = Regex("(^|[^a-z0-9])ma([^a-z0-9]|$)")
    private val DTS_HD_MA_WORDS = Regex("dts[ ._-]?hd[ ._-]?ma")

    private fun isMoviesAnywhere(traits: StreamTraits, stream: Stream): Boolean {
        if (traits.source != SourceType.WEB_DL) return false
        val text = DTS_HD_MA_WORDS.replace(com.nuvio.tv.core.debrid.DirectDebridStreamFilter.streamSearchText(stream), " ")
        return MOVIES_ANYWHERE.containsMatchIn(text)
    }

    /** Score and reasons from the trusted lists; nothing when the viewer chose for this group themselves. */
    private fun trustedEffect(traits: StreamTraits, stream: Stream, rules: StreamRules, title: TitleFacts): Pair<Double, Reason?> {
        if (title.trustedLists.isEmpty() && rules.trusted.lowQuality == null) return 0.0 to null
        val group = traits.group ?: return 0.0 to null
        if (group.lowercase() in title.ownGroups) return 0.0 to null
        val verdict = TrustedGroups.verdict(traits, title.trustedLists)
        // A good group doesn't help with sound nobody here understands.
        val foreign = traits.spoken.foreignTo(title.understood)
        if (verdict.list != null && !foreign) {
            var bonus = when (verdict.tier) { 1 -> 18.0; 2 -> 12.0; else -> 6.0 }
            if (rules.style == ViewingStyle.STREAMING_4K && verdict.list == TrustedList.WEB &&
                isMoviesAnywhere(traits, stream)) bonus += 6.0
            return bonus to Reason(ReasonKind.TRUSTED_GROUP, "$group|${verdict.list.name}|${minOf(verdict.tier, 3)}")
        }
        if (verdict.lowQuality && rules.trusted.enabled) {
            return when (rules.trusted.lowQuality) {
                Choice.DONT_MIND, Choice.PREFER -> 0.0 to null
                else -> -15.0 to Reason(ReasonKind.LOW_QUALITY_GROUP, group)
            }
        }
        if (verdict.fallback && !foreign && title.trustedLists.isNotEmpty()) return 4.0 to null
        return 0.0 to null
    }

    private const val BEST_RELEASE = 28.0
    private const val BEST_GROUP = 22.0

    /**
     * Lifts what SeaDex lists as best, in place of the trusted-group points. It stays where it is when this TV
     * struggles with it, when it still has to download and something else is ready, or when it lacks something the
     * viewer prefers that another stream has.
     */
    private fun raiseBest(judged: List<Judged>, rules: StreamRules, title: TitleFacts) {
        if (judged.none { it.best != null }) return
        val rivals = judged.filter { it.tvHidden == null && it.styleHidden == null && !it.mayBuffer }
        val anyReady = rivals.any { it.traits.readiness == Readiness.READY }
        val preset = StylePresets.defaultChoices(rules.style)
        val wanted = rules.choices.filter { (trait, choice) ->
            choice == Choice.PREFER && preset[trait] != Choice.PREFER && trait != Trait.OriginalLanguage
        }.keys.filter { trait -> rivals.any { matches(trait, it.traits, it.stream, title) } }
        for (item in judged) {
            val points = when (item.best ?: continue) { BestMatch.RELEASE -> BEST_RELEASE; BestMatch.GROUP -> BEST_GROUP }
            val slow = rules.device.verdict(item.traits.videoCodec) == CodecVerdict.SLOW ||
                item.traits.hi10p && rules.device.hi10p == CodecVerdict.SLOW
            val waits = anyReady && !mayStartNow(item.stream, item.traits)
            if (slow || waits || wanted.any { !matches(it, item.traits, item.stream, title) }) continue
            item.score += maxOf(0.0, points - item.trustedScore)
        }
    }

    private fun judge(index: Int, stream: Stream, traits: StreamTraits, rules: StreamRules, weights: StyleWeights, title: TitleFacts, anotherTitle: String?): Judged {
        val device = rules.device
        val addonDecides = rules.aggregators[stream.addonName] == AggregatorMode.ADDON_DECIDES
        val tvHidden: Reason? = when {
            device.verdict(traits.videoCodec) == CodecVerdict.FAILS -> Reason(ReasonKind.FAILS_ON_THIS_TV, traits.videoCodec.name)
            traits.hi10p && device.hi10p == CodecVerdict.FAILS -> Reason(ReasonKind.FAILS_ON_THIS_TV, "HI10P")
            device.known && HdrFormat.DV_ONLY in traits.hdr && HdrFormat.DV_ONLY !in device.hdr && HdrFormat.DV_HDR10 !in device.hdr ->
                Reason(ReasonKind.DOLBY_VISION_ONLY)
            else -> null
        }
        val styleHidden = styleVerdict(traits, stream, rules.choices, title)
        var score = 0.0
        score += weights.resolutionScore(traits.resolution)
        score += weights.source[traits.source] ?: 0
        val playsDv = HdrFormat.DV_ONLY in traits.hdr || HdrFormat.DV_HDR10 in traits.hdr
        val tvShowsDv = !device.known || HdrFormat.DV_HDR10 in device.hdr || HdrFormat.DV_ONLY in device.hdr
        score += when {
            playsDv && tvShowsDv -> weights.dolbyVision
            traits.hdr.isNotEmpty() -> weights.hdr10
            else -> weights.sdr
        }
        score += audioScore(traits, rules, weights)
        score += when (traits.readiness) {
            Readiness.READY -> weights.ready
            Readiness.NEEDS_DOWNLOAD -> -weights.ready - 10
            else -> 0
        }
        if (weights.efficientCodec != 0 && (traits.videoCodec == VideoCodec.HEVC || traits.videoCodec == VideoCodec.AV1) &&
            device.verdict(traits.videoCodec) != CodecVerdict.SLOW) score += weights.efficientCodec
        traits.sizeBytes?.let { score -= weights.sizePenaltyPerGb * it / 1_000_000_000.0 }
        if (device.verdict(traits.videoCodec) == CodecVerdict.SLOW || (traits.hi10p && device.hi10p == CodecVerdict.SLOW)) score -= 25
        if (rules.style == ViewingStyle.LOW_POWER && traits.videoCodec == VideoCodec.AV1 && device.verdict(VideoCodec.AV1) != CodecVerdict.PLAYS) score -= 30
        score += preferBonus(traits, stream, rules, title)
        val best = if (addonDecides || anotherTitle != null || leftToViewer(traits, rules)) null else rules.best?.match(stream, traits, device)
        val (groupScore, groupReason) = if (anotherTitle != null) 0.0 to null else trustedEffect(traits, stream, rules, title)
        // A listed release isn't pushed down for its group's name; hiding such groups is the viewer's own choice and stays.
        val lowGroup = groupReason?.kind == ReasonKind.LOW_QUALITY_GROUP
        val overruled = best != null && lowGroup && rules.trusted.lowQuality != Choice.NEVER
        val trustedScore = if (overruled) 0.0 else groupScore
        val trustedReason = if (overruled || best != null && !lowGroup) null else groupReason
        score += trustedScore
        val extra = ArrayList<Reason>(2)
        var farTooSmall = false
        traits.bitrateMbps?.let { mbps ->
            val floor = QualityChecks.floorMbps(traits, title.anime)
            val penalty = QualityChecks.smallPenalty(mbps, floor) + QualityChecks.doubtfulRemuxPenalty(mbps, traits, rules.style)
            score -= penalty
            farTooSmall = QualityChecks.farTooSmall(mbps, floor)
            if (penalty >= QualityChecks.SMALL_WORTH_SAYING) extra += Reason(ReasonKind.SMALL_FOR_LABEL, "%.1f".format(java.util.Locale.ROOT, mbps))
        }
        if (QualityChecks.realDebridMayRefuse(stream, traits)) { score -= 25.0; extra += Reason(ReasonKind.DEBRID_MAY_REFUSE) }
        val packHidden = if (QualityChecks.incompletePack(stream, title.airingSeason)) Reason(ReasonKind.INCOMPLETE_PACK) else null
        val ceiling = ceilingMbps(rules, weights)
        val over = ceiling != null && traits.bitrateMbps != null && traits.bitrateMbps > ceiling
        val overStyleMax = weights.maxMbps != null && traits.bitrateMbps != null && traits.bitrateMbps > weights.maxMbps
        val mayBuffer = over && rules.stayWithinSpeed
        if (ceiling != null && !over && QualityChecks.surelyFromDisc(traits, rules.style)) {
            score += (weights.source[SourceType.BLURAY] ?: 0) - (weights.source[SourceType.UNKNOWN] ?: 0)
        }
        if (overStyleMax && !mayBuffer) score -= 30
        val lowHidden = if (trustedReason?.kind == ReasonKind.LOW_QUALITY_GROUP && rules.trusted.lowQuality == Choice.NEVER) trustedReason else null
        val ownHidden = if (addonDecides) styleVerdict(traits, stream, title.ownNever, title) ?: lowHidden else null
        val bestReason = best?.let { Reason(ReasonKind.SEADEX_BEST, it.name) }
        val foreign = traits.spoken.foreignTo(title.understood)
        val topTier = if (rules.topGroupsFirst && !foreign && anotherTitle == null) topTier(stream, traits, rules, title) else null
        return Judged(index, stream, traits, score, tvHidden, ownHidden ?: styleHidden ?: lowHidden ?: packHidden, over, mayBuffer,
            listOfNotNull(anotherTitle?.let { Reason(ReasonKind.ANOTHER_TITLE, it) }, bestReason) + reasonsFor(traits, rules) + listOfNotNull(trustedReason) + extra, addonDecides, addonDecides && ownHidden == null, best, trustedScore, topTier, farTooSmall, foreign, anotherTitle)
    }

    /** The tier Top release groups first gives a stream, lowest first; null when it is not a trusted release. */
    private fun topTier(stream: Stream, traits: StreamTraits, rules: StreamRules, title: TitleFacts): Int? {
        val group = traits.group
        if (group != null) {
            val own = rules.choices.entries.firstOrNull { (trait, _) -> trait is Trait.Group && trait.name.equals(group, ignoreCase = true) }?.value
            if (own == Choice.PREFER || own == Choice.MUST) return 0
            if (own != null) return null
        }
        rules.best?.let { best ->
            if (best.match(stream, traits, rules.device) != null) return 1
            if (best.alternativeMatch(stream, traits, rules.device) != null) return 2
        }
        if (group == null) return null
        val verdict = TrustedGroups.verdict(traits, title.topLists)
        if (verdict.list == null || verdict.lowQuality) return null
        return 2 + verdict.tier.coerceIn(1, 3)
    }

    /** The viewer set this group to Don't mind or Never themselves. */
    private fun leftToViewer(traits: StreamTraits, rules: StreamRules): Boolean {
        if (rules.best == null) return false
        return rules.choices.any { (trait, choice) ->
            trait is Trait.Group && (choice == Choice.DONT_MIND || choice == Choice.NEVER) && trait.name.equals(traits.group, ignoreCase = true)
        }
    }

    private fun ceilingMbps(rules: StreamRules, weights: StyleWeights): Double? {
        val speed = rules.device.speedMbps ?: return null
        val share = if (rules.style == ViewingStyle.HOME_CINEMA) weights.ceiling else rules.speedCeiling
        return speed * share * if (rules.device.steady) 1.0 else 0.75
    }

    private fun effectiveSound(rules: StreamRules): SoundSystem {
        if (rules.sound != SoundSystem.AUTOMATIC) return rules.sound
        val device = rules.device
        if (!device.known) return SoundSystem.AV_RECEIVER
        return when {
            device.passthrough.any { it == AudioFormat.TRUEHD || it == AudioFormat.DTS_HD_MA } -> SoundSystem.AV_RECEIVER
            device.passthrough.any { it == AudioFormat.DDP || it == AudioFormat.ATMOS } -> SoundSystem.SOUNDBAR
            (device.outputChannels ?: 2) <= 2 -> SoundSystem.TV_SPEAKERS
            else -> SoundSystem.SOUNDBAR
        }
    }

    /** A soundbar takes this stream's lossless track when the box sends that format to it untouched. */
    internal fun soundbarTakesLossless(traits: StreamTraits, device: DeviceFacts): Boolean {
        if (!device.known) return false
        val sent = device.passthrough
        return traits.audio.any { format ->
            when (format) {
                AudioFormat.TRUEHD -> AudioFormat.TRUEHD in sent
                AudioFormat.DTS_HD_MA, AudioFormat.DTS_X -> AudioFormat.DTS_HD_MA in sent || AudioFormat.DTS_X in sent
                else -> false
            }
        }
    }

    private fun losslessPlays(traits: StreamTraits, sound: SoundSystem, rules: StreamRules): Boolean = when (sound) {
        SoundSystem.AV_RECEIVER, SoundSystem.AUTOMATIC -> true
        SoundSystem.SOUNDBAR -> soundbarTakesLossless(traits, rules.device)
        SoundSystem.TV_SPEAKERS -> false
    }

    private fun audioScore(traits: StreamTraits, rules: StreamRules, weights: StyleWeights): Double {
        val sound = effectiveSound(rules)
        val surround = (traits.channels ?: 0f) > 2.5f
        val losslessPlays = traits.lossless && losslessPlays(traits, sound, rules)
        var score = when {
            losslessPlays -> weights.lossless
            traits.lossless -> if (traits.hasCoreTrack) weights.surround else weights.surround - 6
            surround -> weights.surround
            traits.channels != null -> weights.stereo
            else -> weights.stereo
        }.toDouble()
        if (AudioFormat.ATMOS in traits.audio) {
            score += when (sound) {
                SoundSystem.AV_RECEIVER, SoundSystem.AUTOMATIC -> weights.atmos
                SoundSystem.SOUNDBAR -> if (traits.lossless && !losslessPlays) 0 else weights.atmos
                SoundSystem.TV_SPEAKERS -> 0
            }
        }
        if (sound == SoundSystem.TV_SPEAKERS && !surround) score += weights.stereo
        return score
    }

    private fun matches(trait: Trait, traits: StreamTraits, stream: Stream, title: TitleFacts): Boolean = when (trait) {
        is Trait.Resolution -> traits.resolution == trait.p
        is Trait.Source -> traits.source == trait.type
        is Trait.Hdr -> trait.format in traits.hdr
        Trait.Sdr -> traits.hdr.isEmpty()
        is Trait.Codec -> traits.videoCodec == trait.codec
        Trait.Hi10p -> traits.hi10p
        Trait.Interlaced -> traits.interlaced
        Trait.HighFrameRate -> traits.highFrameRate
        is Trait.Audio -> trait.format in traits.audio
        Trait.Stereo -> traits.channels != null && traits.channels <= 2.5f
        is Trait.Flag -> trait.flag in traits.flags
        is Trait.Group -> traits.group.equals(trait.name, ignoreCase = true)
        Trait.UnknownGroup -> traits.group == null
        is Trait.Word -> PlainWords.matches(trait.text, stream)
        is Trait.Pattern -> Patterns.matches(trait.regex, stream)
        is Trait.Language -> trait.code in traits.languages || trait.code in traits.flagLanguages
        Trait.OriginalLanguage -> title.originalLanguage != null &&
            (title.originalLanguage in traits.languages || title.originalLanguage in traits.flagLanguages)
        Trait.ReadyToPlay -> traits.readiness == Readiness.READY
    }

    private fun styleVerdict(traits: StreamTraits, stream: Stream, choices: Map<Trait, Choice>, title: TitleFacts): Reason? {
        val audioNever = choices.filter { it.key is Trait.Audio && it.value == Choice.NEVER }.keys.map { (it as Trait.Audio).format }.toSet()
        // A flag is too weak to hide a source.
        val asNamed = if (traits.flagLanguages.isEmpty()) traits else traits.copy(flagLanguages = emptySet())
        for ((trait, choice) in choices) {
            when (choice) {
                Choice.NEVER -> {
                    if (trait is Trait.Audio) {
                        // A stream stays while any listed track is allowed.
                        if (traits.audio.isNotEmpty() && traits.audio.all { it in audioNever || it == AudioFormat.ATMOS && traits.audio.size > 1 }) {
                            return Reason(ReasonKind.NEVER_CHOICE, trait.format.name)
                        }
                    } else if (matches(trait, asNamed, stream, title)) return Reason(ReasonKind.NEVER_CHOICE, label(trait))
                }
                Choice.MUST -> if (trait == Trait.OriginalLanguage && title.originalLanguage == null) Unit
                    else if (trait == Trait.ReadyToPlay && mayStartNow(stream, traits)) Unit
                    else if (!matches(trait, traits, stream, title)) return Reason(ReasonKind.MISSING_MUST, label(trait))
                else -> Unit
            }
        }
        return null
    }

    private fun preferBonus(traits: StreamTraits, stream: Stream, rules: StreamRules, title: TitleFacts): Double {
        val own = rules.choices.entries.sumOf { (trait, choice) -> if (choice == Choice.PREFER && matches(trait, traits, stream, title)) 10.0 else 0.0 }
        // Original audio first by default (a K-drama in Korean, a Hindi film in Hindi); a viewer's own line, even Don't mind, replaces it.
        val original = if (Trait.OriginalLanguage !in rules.choices && matches(Trait.OriginalLanguage, traits, stream, title)) 10.0 else 0.0
        return own + original
    }

    private fun label(trait: Trait): String = when (trait) {
        is Trait.Resolution -> "${trait.p}p"
        is Trait.Source -> trait.type.name
        is Trait.Hdr -> trait.format.name
        is Trait.Codec -> trait.codec.name
        is Trait.Audio -> trait.format.name
        is Trait.Flag -> trait.flag.name
        is Trait.Group -> trait.name
        is Trait.Word -> trait.text
        is Trait.Pattern -> trait.regex
        is Trait.Language -> trait.code
        else -> trait.toString()
    }

    private fun order(items: List<Judged>, rules: StreamRules, sortOverride: ListSort?, foreignLast: Boolean): List<Judged> {
        val sort = sortOverride ?: rules.listSort ?: ListSort.BEST_MATCH
        val sorted = when (sort) {
            ListSort.SOURCE_ORDER -> items.sortedBy { it.anotherTitle != null }
            ListSort.RESOLUTION_THEN_SIZE -> items.sortedWith(compareBy<Judged> { it.anotherTitle != null }.thenByDescending { it.traits.resolution ?: 0 }.thenByDescending { it.traits.sizeBytes ?: 0L })
            ListSort.QUICKEST -> items.sortedWith(compareBy<Judged> { it.anotherTitle != null }.thenBy { if (it.traits.readiness == Readiness.READY) 0 else 1 }.thenBy { it.traits.sizeBytes ?: Long.MAX_VALUE })
            ListSort.BEST_MATCH -> items.sortedWith(compareBy<Judged> { it.mayBuffer }.thenBy { it.anotherTitle != null }.thenBy { foreignLast && it.foreign }.thenByDescending { it.score })
        }
        return blendAggregators(sorted, items, rules)
    }

    /** Streams from an add-on that sorts for itself keep that add-on's own order, in the slots its streams took. */
    private fun blendAggregators(sorted: List<Judged>, incoming: List<Judged>, rules: StreamRules): List<Judged> {
        val ownOrder = rules.aggregators.filterValues { it != AggregatorMode.ARC_DECIDES }.keys
        if (ownOrder.isEmpty()) return sorted
        val result = sorted.toMutableList()
        for (addon in ownOrder) {
            val slots = result.indices.filter { result[it].stream.addonName == addon }
            val inOwnOrder = incoming.filter { it.stream.addonName == addon && sorted.contains(it) }
            slots.zip(inOwnOrder).forEach { (slot, item) -> result[slot] = item }
        }
        return result
    }

    private class Folded(val head: Judged, val copies: List<Stream>)

    private fun fold(items: List<Judged>, rules: StreamRules): List<Folded> {
        val groups = LinkedHashMap<String, MutableList<Judged>>()
        val singles = ArrayList<Pair<Int, Judged>>()
        items.forEachIndexed { position, item ->
            val key = releaseKey(item)
            if (key == null) singles += position to item else groups.getOrPut(key) { mutableListOf() } += item
        }
        if (groups.values.none { it.size > 1 }) return items.map { Folded(it, emptyList()) }
        val priority = rules.sourcePriority
        val heads = IdentityHashMap<Judged, List<Stream>>()
        for (members in groups.values) {
            val head = members.minWith(
                compareBy<Judged> { copyOrder(it.traits.readiness) }
                    .thenBy { priority?.rankOf(it.traits.origin) ?: 0 }
                    .thenBy { items.indexOf(it) }
            )
            heads[head] = members.filter { it !== head }.map { it.stream }
        }
        return items.mapNotNull { item ->
            when {
                releaseKey(item) == null -> Folded(item, emptyList())
                heads.containsKey(item) -> Folded(item, heads.getValue(item))
                else -> null
            }
        }
    }

    private fun copyOrder(readiness: Readiness): Int = when (readiness) {
        Readiness.READY -> 0
        Readiness.CHECKING, Readiness.UNKNOWN -> 1
        Readiness.NEEDS_DOWNLOAD -> 2
    }

    private fun releaseKey(item: Judged): String? {
        // A file of another title is never a copy of this one.
        if (item.anotherTitle != null) return null
        val traits = item.traits
        val group = traits.group?.lowercase() ?: return null
        val size = traits.sizeBytes ?: return null
        val sizeBucket = size / 50_000_000L
        val dv = HdrFormat.DV_ONLY in traits.hdr || HdrFormat.DV_HDR10 in traits.hdr
        return "$group|${traits.resolution}|${traits.source}|${traits.videoCodec}|$dv|$sizeBucket"
    }

    private fun assignTiers(items: List<Folded>, foreignLast: Boolean): List<RankedStream> {
        val bestScore = items.firstOrNull { !it.head.mayBuffer && it.head.anotherTitle == null && !(foreignLast && it.head.foreign) }?.head?.score
        var good = 0
        var bestTaken = false
        return items.map { folded ->
            val item = folded.head
            val tier = when {
                item.mayBuffer -> Tier.MAY_BUFFER
                item.anotherTitle != null || foreignLast && item.foreign -> Tier.OTHER
                !bestTaken -> { bestTaken = true; Tier.BEST }
                bestScore != null && good < MAX_GOOD && item.score >= bestScore - GOOD_GAP -> { good++; Tier.GOOD }
                else -> Tier.OTHER
            }
            val reasons = if (item.overSpeed) item.reasons.filter { it.kind != ReasonKind.FITS_SPEED } + Reason(ReasonKind.MAY_BUFFER) else item.reasons
            RankedStream(item.stream, item.traits, tier, reasons, folded.copies, item.score, item.topTier, item.foreign, item.anotherTitle != null)
        }
    }

    private fun reasonsFor(traits: StreamTraits, rules: StreamRules): List<Reason> {
        val out = ArrayList<Reason>(6)
        traits.resolution?.let { out += Reason(ReasonKind.RESOLUTION, it.toString()) }
        if (traits.source == SourceType.REMUX) out += Reason(ReasonKind.REMUX)
        val dv = HdrFormat.DV_ONLY in traits.hdr || HdrFormat.DV_HDR10 in traits.hdr
        val device = rules.device
        when {
            dv && device.known && HdrFormat.DV_HDR10 !in device.hdr && HdrFormat.DV_HDR10 in traits.hdr -> out += Reason(ReasonKind.PLAYS_AS_HDR10)
            dv -> out += Reason(ReasonKind.DOLBY_VISION)
            HdrFormat.HDR10_PLUS in traits.hdr -> out += Reason(ReasonKind.HDR10_PLUS)
            traits.hdr.isNotEmpty() -> out += Reason(ReasonKind.HDR10)
        }
        val sound = if (rules.isCustom) SoundSystem.AV_RECEIVER else effectiveSound(rules)
        when {
            AudioFormat.ATMOS in traits.audio && sound != SoundSystem.TV_SPEAKERS &&
                !(sound == SoundSystem.SOUNDBAR && traits.lossless && !soundbarTakesLossless(traits, device)) ->
                out += Reason(ReasonKind.ATMOS)
            traits.lossless && (sound == SoundSystem.AV_RECEIVER || sound == SoundSystem.SOUNDBAR && soundbarTakesLossless(traits, device)) ->
                out += Reason(ReasonKind.LOSSLESS, traits.channels?.toString())
            traits.lossless && traits.hasCoreTrack -> out += Reason(ReasonKind.CORE_TRACK)
            traits.channels != null && traits.channels <= 2.5f -> out += Reason(ReasonKind.STEREO)
        }
        when (traits.readiness) {
            Readiness.READY -> out += Reason(ReasonKind.READY_TO_PLAY)
            Readiness.NEEDS_DOWNLOAD -> out += Reason(ReasonKind.NEEDS_DOWNLOAD)
            else -> Unit
        }
        if (!rules.isCustom && device.speedMbps != null && traits.bitrateMbps != null) {
            out += Reason(ReasonKind.FITS_SPEED, device.speedMbps.toInt().toString())
        }
        return out
    }

    /**
     * Top release groups first: among streams that play here, pass the viewer's rules, fit the speed and need no
     * download, the highest tier present wins; the usual order decides within a tier. This comes before Source
     * priority while it is on, so a top group's copy on a lower source beats an ordinary copy on the first one.
     * Null leaves the pick to the normal steps.
     */
    private fun pickTopGroup(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext): RankedStream? {
        if (!rules.topGroupsFirst || list.nothingMatched) return null
        val mode = when (purpose) {
            Purpose.PLAY_BEST, Purpose.LIST, Purpose.FALLBACK -> StreamAutoPlayMode.FIRST_STREAM
            else -> styledMode(rules)
        }
        if (mode == StreamAutoPlayMode.MANUAL || mode == StreamAutoPlayMode.REGEX_MATCH) return null
        if (!context.bingeGroup.isNullOrBlank()) {
            if (context.bingeGroupOnly) return null
            val pool = list.shown.filter { it.stream !in context.tried }.map { it.stream }
            if (selectLegacy(pool, rules, mode, StreamListSort.SOURCE_ORDER, context.copy(bingeGroupOnly = true)) != null) return null
        }
        val plain = context.copy(bingeGroup = null, bingeGroupOnly = false)
        val candidates = list.shown.filter {
            it.topTier != null && it.stream !in context.tried && it.tier != Tier.MAY_BUFFER && it.traits.readiness != Readiness.NEEDS_DOWNLOAD
        }
        if (candidates.isEmpty()) return null
        for ((_, members) in candidates.groupBy { it.topTier!! }.toSortedMap()) {
            val chosen = selectLegacy(members.map { it.stream }, rules, mode, StreamListSort.SOURCE_ORDER, plain) ?: continue
            return members.first { it.stream === chosen }
        }
        return null
    }

    /** Under a style the list is already in the style's order, so Best quality plays its top stream. */
    private fun styledMode(rules: StreamRules): StreamAutoPlayMode =
        if (rules.autoPlay.mode == StreamAutoPlayMode.QUALITY_RANK) StreamAutoPlayMode.FIRST_STREAM else rules.autoPlay.mode

    private fun pickStyled(list: RankedList, rules: StreamRules, purpose: Purpose, context: PickContext): Stream? {
        val shown = list.shown.filter { it.stream !in context.tried }
        val mode = when (purpose) {
            Purpose.PLAY_BEST, Purpose.LIST, Purpose.FALLBACK -> StreamAutoPlayMode.FIRST_STREAM
            else -> styledMode(rules)
        }
        if (mode == StreamAutoPlayMode.REGEX_MATCH) {
            return selectLegacy(shown.map { it.stream }, rules, mode, StreamListSort.SOURCE_ORDER, context)
        }
        val ordered = shown.map { it.stream }
        if (!context.bingeGroup.isNullOrBlank()) {
            selectLegacy(ordered, rules, mode, StreamListSort.SOURCE_ORDER, context.copy(bingeGroupOnly = true))?.let { return it }
            if (context.bingeGroupOnly) return null
        }
        val plain = context.copy(bingeGroup = null, bingeGroupOnly = false)
        val priority = rules.sourcePriority
        if (priority != null && mode != StreamAutoPlayMode.MANUAL && !list.nothingMatched) {
            val matching = shown.filter { matchesForPriority(it) }
            for ((_, members) in matching.groupBy { priority.rankOf(it.traits.origin) }.toSortedMap()) {
                selectLegacy(members.map { it.stream }, rules, mode, StreamListSort.SOURCE_ORDER, plain)?.let { return it }
            }
        }
        return selectLegacy(ordered, rules, mode, StreamListSort.SOURCE_ORDER, plain)
    }
}
