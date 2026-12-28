package com.nuvio.tv.livetv.sports

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.data.LiveTvChannelStore
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.buffer
import okio.source
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything behind the Sports page: today's games from ESPN (refreshed every 30 seconds while
 * a game is on and you're looking, much less otherwise), sports found in your guide, and which
 * of your channels show each one. Kept on the device so the page opens straight away.
 */
@Singleton
class SportsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LiveTvPreferences,
    private val liveRepo: LiveTvRepository,
    private val channelStore: LiveTvChannelStore,
    private val guideDb: EpgDatabase,
    private val playback: LiveTvPlaybackController,
    private val gemini: dagger.Lazy<SportsGemini>,
    private val fixtureCache: dagger.Lazy<SportsFixtureCache>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val feeds = SportsFeeds()
    private val freeDb = FreeSportsDb()
    private val cricketAustralia = CricketAustralia()
    private val cricketData = MutableStateFlow<Map<Int, List<SportsEvent>>>(emptyMap())
    private val cricketAttempts = mutableMapOf<Int, Long>()
    private val freeLeagues = LinkedHashMap<String, League>()
    private val broadcastEnrichment = MutableStateFlow<Map<String, List<SportsBroadcast>>>(emptyMap())
    private val freeAttemptAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val matcher = SportsMatcher(guideDb, File(context.cacheDir, "sports-guide"), incremental = true)
    private val tvNowMatcher = SportsMatcher(guideDb, incremental = true)
    private var tvNowMatchIds = emptySet<String>()
    private var lastTeamSearch: List<Any?>? = null
    @Volatile private var tvNowFixtureMatches = emptyMap<String, List<ChannelMatch>>()
    private val sportsCache = SportsDiskCache.directory(context.filesDir, context.cacheDir)
    private val dir get() = sportsCache.apply { mkdirs() }
    // Keep the existing file so earlier installations retain their confirmed scores.
    private val scoreCache = SportsScoreCache(File(sportsCache, "college-scores.json"))

    private fun scoreboardResults(league: League, games: List<SportsEvent>, now: Long): List<SportsEvent> {
        if (league.espnPath == null || league.kind != LeagueKind.TEAMS) return games
        if (backgroundAllowed.value && !PlayerSessionTracker.hasOpenTrailer) scoreCache.remember(games, now)
        return games.map { scoreCache.apply(it, now) }
    }

    val settings: StateFlow<SportsSettings> = prefs.sportsSettingsJson
        .map { SportsSettings.fromJson(it) }
        .stateIn(scope, SharingStarted.Eagerly, SportsSettings())

    val follows: StateFlow<SportsFollows> = combine(prefs.sportsMineJson, SportsCatalog.extraFlow) { raw, _ ->
            SportsCompetitions.follows(SportsFollows.fromJson(raw))
        }
        .stateIn(scope, SharingStarted.Eagerly, SportsFollows())

    private class LeagueData(val events: List<SportsEvent>, val fetchedAt: Long, val error: String?)

    private val leagueData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** ESPN games from the day after tomorrow to a week ahead (updated a few times a day). */
    private val weekData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    private val fixtureData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /**
     * Leagues you follow or show on My Teams: their games from a week ahead to five weeks ahead
     * (the week before that is in [weekData]), so a league's row runs well past this week.
     */
    private val aheadData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Followed teams' whole seasons from ESPN, by followed team key. */
    private val scheduleData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Partial schedules/results from the free TheSportsDB API, by league id. */
    private val tsdbData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    private val baseData = MutableStateFlow<List<SportsEvent>>(emptyList())
    private val baseFeed by lazy { SportsBaseFeed(dir, com.nuvio.tv.BuildConfig.SPORTS_BASE_FEED_URL, allowLocalhost = com.nuvio.tv.BuildConfig.DEBUG || com.nuvio.tv.BuildConfig.STABILITY_FIXTURES) }
    private var appliedBaseAt = 0L
    private val baseApplyGate = kotlinx.coroutines.sync.Mutex()
    private val scoreAttempts = java.util.concurrent.ConcurrentHashMap<SportsRefreshPolicy.Board, Long>()
    private var lastSharedScoreRound = 0L
    private val focusedEvent = MutableStateFlow<String?>(null)
    private val geminiMatchGate = kotlinx.coroutines.sync.Mutex()
    private val tsdbTeams = java.util.concurrent.ConcurrentHashMap<String, List<TeamInfo>>()
    /** Games of teams looked up on a table (their card), by team key: so their game pages open. */
    private val lookedUp = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Shows found in the guide, by day (the day's start). */
    private val scheduleObservations = MutableStateFlow<Map<SportsGuideFixtures.Listing, SportsGuideFixtures.Observation>>(emptyMap())
    private val guideData = MutableStateFlow<Map<Long, List<SportsEvent>>>(emptyMap())
    private val pageData = MutableStateFlow<List<SportsEvent>>(emptyList())
    private val pageRestored = MutableStateFlow(false)
    private var pageSnapshotAt = 0L

    private val mappingFeed by lazy { SportsMappingFeed(File(dir, "provider-metadata")) }
    private val mappingSources = prefs.playlists.map { playlists ->
        playlists.mapNotNull { source -> MappingSource.from(source)?.let { source.id to it } }.toMap()
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyMap())

    internal val hasMappingSource = mappingSources.map { it.isNotEmpty() }.distinctUntilChanged()
    private val guideTick = MutableStateFlow(0L)
    internal val tvNowVisible = MutableStateFlow(false)
    private val mappingBase = MutableStateFlow<MappingBase?>(null)
    internal val localLeagues = MutableStateFlow<Map<String, Sport>>(emptyMap())
    private val mappingAvailability = MutableStateFlow<MappingAvailability?>(null)
    private val mappingBoundary = MutableStateFlow(0L)
    @Volatile private var nextMappingBoundary = Long.MAX_VALUE

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val mappingInventory = mappingSources.flatMapLatest { sources ->
        if (sources.isEmpty()) flowOf(null) else {
            val index = MappingChannelIndex()
            val inventory = channelStore.displayChannels.map { list -> index.build(sources, list) to list }
            combine(inventory, prefs.settings, prefs.userState, settings, ParentalControls.unlocked) { inputs, live, user, sports, _ ->
                val (raw, channels) = inputs
                val pickedKeys = (sports.networkChannels.values + sports.leagueChannels.values + sports.teamChannels.values +
                    sports.eventChannels.values.map { it.substringBeforeLast('|') }).toHashSet()
                val chosen = if (pickedKeys.isEmpty()) emptyMap() else
                    visibleSportsChannels(live, user, sports, channels.filter { it.key in pickedKeys }).associateBy { it.key }
                val allowed = visibleSportsChannels(live, user, sports, raw.values.flatten()).mapTo(HashSet()) { it.key }
                val mapped = raw.mapValues { (_, alternatives) -> alternatives.filter { it.key in allowed } }.filterValues { it.isNotEmpty() }
                MappingInventory(mapped, chosen, user.channelQuality, sports)
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private fun applyMappingBase(base: MappingBase?) {
        if (mappingBase.value === base) return
        val locals = base?.records?.values.orEmpty().groupBy { it.event.leagueId }
        val leagues = base?.leagues?.values.orEmpty().filter { it.id in locals }.map { league ->
            val regions = locals.getValue(league.id).map { it.event.localRegion }
            if (regions.all { it != null }) league.copy(regions = regions.mapTo(HashSet()) {
                if (it in setOf("AU","ACT","NSW","NT","QLD","SA","TAS","VIC","WA","NZ")) "AU" else "OTHER"
            }) else league
        }
        localLeagues.value = leagues.filter { league -> locals[league.id].orEmpty().any { it.event.localRegion != null && it.visible } }.associate { it.id to it.sport }
        SportsCatalog.setMappingLeagues(leagues)
        mappingBase.value = base
    }

    private suspend fun refreshMappingFeed() {
        if (mappingSources.value.isEmpty()) return
        val now = System.currentTimeMillis()
        val attempts = mappingFeed.requests.get()
        if (mappingBase.value == null) applyMappingBase(mappingFeed.cachedBase()?.takeIf { it.fresh(now) })
        val base = mappingFeed.base()?.takeIf { it.fresh(System.currentTimeMillis()) }
        if (mappingSources.value.isEmpty()) return
        applyMappingBase(base)
        val inventory = mappingInventory.value
        if (base != null && inventory != null && base.needsAvailability(inventory, now))
            mappingAvailability.value = mappingFeed.availability()
        if (mappingFeed.requests.get() != attempts) Log.i(TAG, "Sports feed: sources=${mappingSources.value.size}, mapped streams=${inventory?.channels?.size ?: 0}, records=${base?.records?.size ?: 0}, requests=${mappingFeed.requests.get()}, decodes=${mappingFeed.decodes.get()}")
        if (now >= nextMappingBoundary) mappingBoundary.value = now
    }

    /** Every game and event on the page's days (yesterday to a week ahead). */
    val events: StateFlow<List<SportsEvent>> = combine(leagueData, weekData, fixtureData, guideData, tsdbData) { l, w, f, g, t ->
        val guide = mergeWrestlingAirings(g.values.flatten())
        val from = dayStart(-DAYS_BACK - 1)
        val to = dayStart(DAYS_AHEAD + 2)
        val tsdb = t.values.flatMap { it.events }.filter { it.startMs in from until to }
        // Keep provider fixtures even when the guide has an airing at a similar time.
        // All Events uses these verified entries; TV Now uses the guide's programme times.
        val fixtures = f.values.flatMap { it.events }
        val espn = SportsDaySchedule.freshest(l.values.flatMap { it.events } + w.values.flatMap { it.events })
        // Prefer scored fixtures over matching calendar entries. Keep TV airings separately:
        // they belong to TV Now even when All Events already contains the actual match.
        val identities = SportsEventIdentity.Round()
        val espnIndex = SportsFixtureIndex(espn)
        val tsdbIndex = SportsFixtureIndex(tsdb)
        fun coveredByEspn(ev: SportsEvent): Boolean {
            val league = SportsCatalog.league(ev.leagueId) ?: return false
            if (league.espnPath != null) return false
            fun covers(candidate: SportsEvent): Boolean {
                val other = SportsCatalog.league(candidate.leagueId) ?: return false
                return league.sport == other.sport && SportsEventIdentity.guideCoversFixture(ev, candidate, other)
            }
            return espnIndex.anyNear(ev, ::covers) || tsdbIndex.anyNear(ev, ::covers)
        }
        (espn + fixtures.filterNot(::coveredByEspn) + guide + tsdb.filterNot { event ->
            val league = SportsCatalog.league(event.leagueId)
            league != null && espnIndex.anyNear(event) { other -> SportsCatalog.league(other.leagueId)?.let {
                identities.same(event, other, league, it) } == true }
        }).distinctBy { it.id }
    }.combine(baseData) { current, base ->
        (current + base).groupBy { it.id }.values.map { versions -> versions.maxBy { it.updatedAt ?: 0L } }
    }.combine(cricketData) { current, cricket ->
        CricketAustralia.merge(current, cricket.values.flatten())
    }.combine(broadcastEnrichment) { list, enriched ->
        list.map { e -> enriched[e.id]?.let { coverage -> e.copy(broadcastCoverage = coverage,
            broadcasts = (e.broadcasts + coverage.filter { it.country == null || (FreeSportsDb.region(it.country) ?: "OTHER") == SportsCatalog.regionOf(settings.value) }.map { it.name }).distinct()) } ?: e }
    }.combine(pageData) { list, saved ->
        if (saved.isEmpty()) list else (list + saved).groupBy { it.id }.values.map { versions ->
            versions.maxBy { it.updatedAt ?: 0L }
        }
    }
    .combine(combine(mappingBase, settings, follows) { base, sp, mine ->
        base?.let { catalog ->
            val active = activeLeagues(sp, mine).mapTo(HashSet()) { it.id }
            catalog to catalog.records.values.asSequence().filter { record ->
                record.visible && record.event.leagueId !in sp.hiddenLeagues &&
                    (record.event.leagueId in active || com.nuvio.tv.livetv.sports.isMine(record.event, mine))
            }.map { it.event.id }.toHashSet()
        }
    }.distinctUntilChanged()) { list, selection ->
        if (selection == null) list else selection.first.merge(list) { it.event.id in selection.second }
    }
    .combine(settings) { list, s ->
        list.filter { SportsTaxonomy.acceptsEvent(SportsCatalog.league(it.leagueId), it.title, it.subtitle, s.excludedSportsNodes) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Everything we know, for My Teams: the page's days plus your teams' whole seasons and the
     * non-league seasons. A game in both counts once (the fresher copy, from the page's days).
     */
    private val providerAndGuideEvents = combine(events, scheduleData, tsdbData, aheadData, lookedUp) { ev, s, t, a, lu ->
        val seen = HashSet<String>(ev.size * 2)
        ev.forEach { seen += dedupeKey(it) }
        val extra = (a.values.flatMap { it.events } + s.values.flatMap { it.events } + t.values.flatMap { it.events } + lu.values.flatMap { it.events })
            .filter { seen.add(dedupeKey(it)) }
        ev + extra
    }
    private val discoveryChannels = combine(channelStore.displayChannels, prefs.settings, prefs.userState) { channels, live, user ->
        Triple(channels, live, user)
    }.stateIn(scope, SharingStarted.WhileSubscribed(), null)
    val known: StateFlow<List<SportsEvent>> = combine(providerAndGuideEvents, scheduleObservations, guideData,
        discoveryChannels, settings) { list, observations, days, inputs, sp ->
        if (inputs == null || !sp.discoverGuideFixtures || observations.values.none { it.proof != null }) return@combine list
        val (channels, live, user) = inputs
        val visible = visibleSportsChannels(live, user, sp, channels).mapTo(HashSet()) { it.key }
        SportsGuideFixtures.add(list, observations, System.currentTimeMillis(), days.values.asSequence().flatten(), visible::contains)
    }.combine(settings) { list, s ->
        list.filter { SportsTaxonomy.acceptsEvent(SportsCatalog.league(it.leagueId), it.title, it.subtitle, s.excludedSportsNodes) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * One wrestling show aired at different times (USA at 8 pm, a later or overseas feed at 1 am):
     * one entry, at the earliest airing, with every channel and its time. Airings of the same show
     * within 12 hours of the first count as one; next week's episode never does.
     */
    private fun mergeWrestlingAirings(guide: List<SportsEvent>): List<SportsEvent> {
        val (wrestling, rest) = guide.partition { SportsCatalog.league(it.leagueId)?.sport == Sport.WRESTLING }
        if (wrestling.size < 2) return guide
        val out = ArrayList<SportsEvent>(wrestling.size)
        val byShow = wrestling.groupBy { it.leagueId + "|" + SportsCatalog.norm(wrestlingHeadline(it.title)).trim() }
        for ((_, airings) in byShow) {
            var run = ArrayList<SportsEvent>()
            fun flush() {
                if (run.isEmpty()) return
                val first = run.first()
                out += if (run.size == 1) first else first.copy(
                    // On now if any airing is; otherwise the first airing's state.
                    state = if (run.any { it.state == GameState.LIVE }) GameState.LIVE else first.state,
                    guideHits = run.flatMap { it.guideHits }.distinctBy { (key, p) -> key + "|" + p.startMs },
                    endMs = run.mapNotNull { it.endMs }.maxOrNull() ?: first.endMs,
                    subtitle = first.subtitle ?: run.firstNotNullOfOrNull { it.subtitle },
                    word = first.word ?: run.firstNotNullOfOrNull { it.word }
                )
                run = ArrayList()
            }
            for (ev in airings.sortedBy { it.startMs }) {
                if (run.isNotEmpty() && ev.startMs - run.first().startMs > 12 * HOUR) flush()
                run += ev
            }
            flush()
        }
        return rest + out
    }

    private fun dedupeKey(ev: SportsEvent): String = ev.espnId?.let { "e:$it" } ?: ev.id

    private var lastMappedIds: Set<String> = emptySet()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val mappedChannels = mappingBase.flatMapLatest { base ->
        if (base == null) flowOf(emptyMap()) else {
            val fixtures = known.distinctUntilChanged { previous, current ->
                previous.size == current.size && previous.indices.all { i -> previous[i].sameMappingInputs(current[i]) }
            }
            combine(fixtures, mappingInventory, mappingAvailability, mappingBoundary) { events, inventory, live, _ ->
                if (inventory == null) return@combine emptyMap()
                val now = System.currentTimeMillis()
                var boundary = base.at + 2 * HOUR + 1
                fun expire(at: Long) { if (at > now) boundary = minOf(boundary, at) }
                expire(base.at + 30 * MINUTE + 1)
                live?.let { expire(it.at + 10 * MINUTE + 1) }
                val found = buildMap {
                    for (event in events) {
                        if (event.source == EventSource.GUIDE) continue
                        val record = base.record(event) ?: continue
                        expire(event.startMs)
                        for (link in record.links) {
                            expire(link.start)
                            expire(record.end(link, base))
                        }
                        val matches = record.resolve(event, inventory, base, live, now)
                        if (matches.isNotEmpty()) put(event.id, matches)
                    }
                }
                nextMappingBoundary = boundary
                if (found.keys != lastMappedIds) {
                    lastMappedIds = found.keys.toSet()
                    Log.i(TAG, "Sports feed resolved ${found.size} fixtures from ${inventory.channels.size} local stream IDs")
                }
                found
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun SportsEvent.sameMappingInputs(other: SportsEvent) = this === other ||
        (id == other.id && leagueId == other.leagueId && source == other.source && startMs == other.startMs &&
            endMs == other.endMs && hasTime == other.hasTime && title == other.title && state == other.state &&
            home?.team?.key == other.home?.team?.key && away?.team?.key == other.away?.team?.key &&
            home?.team?.fullName == other.home?.team?.fullName && away?.team?.fullName == other.away?.team?.fullName &&
            broadcasts == other.broadcasts)

    private val _matches = MutableStateFlow<Map<String, List<ChannelMatch>>>(emptyMap())
    /** Event id -> the channels showing it, best first. */
    val matches: StateFlow<Map<String, List<ChannelMatch>>> = combine(_matches, known.map { list ->
        list.filter { it.source == EventSource.VERIFIED_SCHEDULE }
    }.distinctUntilChanged(), settings) { local, verified, sp ->
        if (verified.isEmpty()) return@combine local
        val links = local.entries.asSequence().filter { it.key.startsWith("guide:") }
            .flatMap { it.value.asSequence() }.associateBy { it.channel.key to it.program }
        val additions = verified.associate { ev ->
            val guide = ev.guideHits.mapNotNull { hit -> links[hit]?.copy(score = 78, how = "Guide listing at scheduled start") }
            val picks = local[ev.id].orEmpty().filter { it.score >= 150 || (it.channel.key to it.program) in ev.guideHits }
            ev.id to SportsMatcher.sortMatches((picks + guide).distinctBy { it.channel.key }
                .filterNot { ev.id + "|" + it.channel.key in sp.blocked }, sp.bestChannelFirst, SportsMatcher.preferenceRank(sp))
        }
        local + additions
    }.combine(mappedChannels) { ordinary, resolved -> if (resolved.isEmpty()) ordinary else ordinary + resolved }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _matching = MutableStateFlow(false)
    private val firstMatchingComplete = MutableStateFlow(false)
    val channelsMatched: StateFlow<Boolean> = firstMatchingComplete.asStateFlow()
    /** Looking through your channels and guide (the first time takes a few seconds). */
    private val readingFirstGuide = MutableStateFlow(false)
    val matching: StateFlow<Boolean> = combine(_matching, readingFirstGuide,
        com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding, firstMatchingComplete) { bulk, current, building, complete ->
        bulk || current || (building && !complete)
    }
        .stateIn(scope, SharingStarted.Eagerly, false)
    private val problems = SportsProblems()
    /** Something went wrong getting scores (shown quietly on the page). */
    val problem: StateFlow<String?> = problems.message.stateIn(scope, SharingStarted.Eagerly, null)
    private val _updatedAt = MutableStateFlow(0L)
    val updatedAt: StateFlow<Long> = _updatedAt.asStateFlow()

    private val viewers = MutableStateFlow(0)
    val visibleWork: StateFlow<String?> = combine(viewers, loading, matching, readingFirstGuide) { count, load, match, guide ->
        when {
            count == 0 -> null
            load -> "Loading sports…"
            guide -> "Finding sports shows in your guide…"
            match -> "Matching sports channels…"
            else -> null
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    private val foreground = MutableStateFlow(true)
    private val kick = MutableStateFlow(0)
    internal val browsingAllowed = sportsBrowsingAllowed(
        foreground, viewers, playback.state, com.nuvio.tv.livetv.ui.LiveTvFullscreen.active
    ).stateIn(scope, SharingStarted.Eagerly, false)
    internal val channelLookupAllowed = sportsChannelLookupAllowed(
        foreground, viewers, com.nuvio.tv.livetv.ui.LiveTvFullscreen.active
    ).stateIn(scope, SharingStarted.Eagerly, false)
    internal val backgroundAllowed = sportsBackgroundAllowed(
        foreground, playback.state, com.nuvio.tv.livetv.ui.LiveTvFullscreen.active
    ).stateIn(scope, SharingStarted.Eagerly, false)

    private val cacheLoaded = MutableStateFlow(false)
    internal val scheduleLoaded = cacheLoaded.asStateFlow()
    @Volatile private var started = false

    /** Starts the background updates (once). Called by the app as it starts. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            collectMappingUpdates(hasMappingSource, channelLookupAllowed, guideTick,
                clear = {
                    applyMappingBase(null)
                    mappingAvailability.value = null
                    nextMappingBoundary = Long.MAX_VALUE
                }, refresh = ::refreshMappingFeed)
        }
        // A score can change without any change to the matched channels. Publish
        // only after the corresponding event list has actually reached the flow.
        scope.launch {
            combine(events, matches) { list, channels -> list to channels }.conflate().collect { (list, channels) ->
                rebuildLiveScores(list, channels)
            }
        }
        scope.launch { discoverGuideFixtures() }
        // One bounded, user-visible restore survives a brief visit. No Sports disk work at app start.
        scope.launch {
            channelLookupAllowed.first { it }
            val openedAt = android.os.SystemClock.elapsedRealtime()
            try {
                val now = System.currentTimeMillis()
                val page = withContext(SportsPageSnapshot.dispatcher) {
                    scoreCache.read(now)
                    SportsPageSnapshot.read(File(dir, "page-snapshot.json"), now)
                }
                if (page != null) {
                    pageSnapshotAt = page.savedAt
                    page.items.mapNotNull { it.event.league?.league() }.distinctBy { it.id }
                        .filter { SportsCatalog.league(it.id) == null }.forEach { freeLeagues[it.id] = it }
                    if (freeLeagues.isNotEmpty()) SportsCatalog.setExtra(freeLeagues.values.toList())
                    pageData.value = page.events.map { scoreCache.apply(it, now) }
                    scope.launch {
                        val channels = channelStore.displayChannels.first { it.isNotEmpty() }.associateBy { it.key }
                        _matches.update { page.matches(channels) + it }
                    }
                }
                withContext(SportsPageSnapshot.dispatcher) {
                    val file = File(dir, "matches.json")
                    if ((page == null || page.items.all { it.matches.isEmpty() }) && file.isFile && file.length() <= SportsPageSnapshot.MAX_BYTES) {
                        scope.launch {
                            val channels = channelStore.displayChannels.first { it.isNotEmpty() }.associateBy { it.key }
                            withContext(SportsPageSnapshot.dispatcher) { restoreMatches(file, channels) }
                        }
                    }
                }
                Log.d(TAG, "Page restore: ${page?.items?.size ?: 0} fixtures in ${android.os.SystemClock.elapsedRealtime() - openedAt} ms")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Page restore unavailable", e)
            } finally { pageRestored.value = true }
        }
        scope.launch {
            pageRestored.first { it }
            var savedAt = 0L
            // Resume from the newest page when playback ends, even without another score change.
            combine(events, matches, backgroundAllowed) { ev, matched, idle ->
                if (idle) ev to matched else null
            }.conflate().collect { page ->
                val (ev, matched) = page ?: return@collect
                val now = System.currentTimeMillis()
                if (!backgroundAllowed.value || !cacheLoaded.value || viewers.value == 0 || ev.isEmpty() || now - savedAt < 30_000L) return@collect
                val observed = maxOf(_updatedAt.value, ev.maxOf { it.updatedAt ?: 0L })
                if (observed <= 0L) return@collect
                withContext(SportsPageSnapshot.dispatcher) {
                    SportsPageSnapshot.write(File(dir, "page-snapshot.json"), ev, matched, observed,
                        dayStart(-DAYS_BACK), dayStart(DAYS_AHEAD + 1), now, followsForPage(follows.value))
                }
                savedAt = now
            }
        }
        scope.launch {
            // Catalogue decoding belongs to the visible Sports page, including preview.
            // Leaving the page cancels disk parsing and any unfinished download.
            channelLookupAllowed.collectLatest { allowed ->
                if (!allowed || cacheLoaded.value) return@collectLatest
                _loading.value = true
                try {
                    pageRestored.first { it }
                    // Cache decoding is needed for the page: never queue it behind bulk imports.
                    withContext(SportsPageSnapshot.dispatcher) { loadCache() }
                    withContext(SportsPageSnapshot.dispatcher) {
                        if (baseFeed.enabled && appliedBaseAt == 0L) {
                            baseFeed.refresh()?.let { applyBaseFeed(it) }
                            if (appliedBaseAt == 0L) problems.catalogue.value = "Sports schedule unavailable. Try refreshing."
                        }
                    }
                    cacheLoaded.value = true
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    problems.catalogue.value = "Sports schedule unavailable. Try refreshing."
                    Log.w(TAG, "Sports catalogue load failed", e)
                    cacheLoaded.value = true
                } finally {
                    _loading.value = false
                }
            }
        }
        scope.launch {
            cacheLoaded.first { it }
            backgroundAllowed.collectLatest { allowed ->
                if (!allowed) return@collectLatest
                // Structured children are cancelled together as soon as tuning/full screen starts.
                coroutineScope {
                    launch { matchLoop() }
                    launch {
                        while (true) {
                            if (!baseFeed.enabled && viewers.value > 0) runCatching {
                                updateTsdb(System.currentTimeMillis(), false)
                            }.onFailure {
                                currentCoroutineContext().ensureActive()
                                Log.w(TAG, "Free sports data update failed: ${describe(it)}")
                            }
                            delay(30_000)
                        }
                    }
                    updateLoop()
                }
            }
        }
        scope.launch {
            channelLookupAllowed.combine(cacheLoaded) { allowed, loaded -> allowed && loaded }
                .distinctUntilChanged().collectLatest { allowed ->
                    if (!allowed) return@collectLatest
                    while (true) {
                        if (baseFeed.enabled) sportsCatching {
                            val snapshot = baseFeed.refresh()
                            if (snapshot != null) applyBaseFeed(snapshot)
                            else if (appliedBaseAt > 0) {
                                baseData.value = emptyList()
                                leagueData.value = emptyMap()
                                tsdbData.value = emptyMap()
                            }
                        }
                        delay(30_000L)
                    }
                }
        }
        scope.launch {
            // Local current-airing reads work while a Sports preview plays, independently
            // of catalogue downloads, whole-guide imports and bulk fixture matching.
            channelLookupAllowed.collectLatest { allowed ->
                if (!allowed) return@collectLatest
                val ticks = kotlinx.coroutines.flow.flow {
                    while (true) {
                        emit(Unit)
                        delay(30_000)
                        if (mappingSources.value.isNotEmpty()) guideTick.value++
                    }
                }
                val changes = combine(channelStore.displayChannels, settings, follows, liveRepo.guideGeneration) { _, _, _, _ -> Unit }
                val fixtures = combine(events, mappedChannels.map { it.keys }.distinctUntilChanged()) { list, resolved ->
                    list.isEmpty() to SportsCurrentGuide.fixtureKeys(if (resolved.isEmpty()) list else list.filterNot { it.id in resolved })
                }.distinctUntilChanged()
                val preview = playback.state.map { it.channelKey != null }.distinctUntilChanged()
                val cadence = SportsGuideCadence()
                var first = true
                try {
                    combine(changes, fixtures, ticks, preview, tvNowVisible) { _, _, _, playing, tvNow -> playing to tvNow }
                        .conflate().collect { (playing, tvNow) ->
                            if (!cadence.due(android.os.SystemClock.elapsedRealtime(), playing, tvNow)) return@collect
                            readingFirstGuide.value = first
                            sportsCatching { refreshTvNow() }
                                .onSuccess { if (it) cadence.completed(android.os.SystemClock.elapsedRealtime(), tvNow) }
                                .onFailure { Log.w(TAG, "Current TV sports discovery failed", it) }
                            first = false
                            readingFirstGuide.value = false
                        }
                } finally { readingFirstGuide.value = false }
            }
        }
        scope.launch {
            channelLookupAllowed.collectLatest { allowed ->
                    if (!allowed) return@collectLatest
                    while (true) {
                        updateCricket()
                        delay(30_000L)
                    }
                }
        }
        scope.launch {
            val allowed = sportsScoresAllowed(foreground, playback.state, viewing = viewers)
            val browsingWithoutVideo = sportsScoreCatchUpAllowed(backgroundAllowed, channelLookupAllowed)
            combine(allowed, browsingWithoutVideo, known.map { it.isNotEmpty() }.distinctUntilChanged()) { canScore, idle, hasFixtures ->
                if (canScore && hasFixtures) idle else null
            }.distinctUntilChanged().collectLatest { fast ->
                if (fast == null) return@collectLatest
                while (true) {
                    val lastKick = kick.value
                    val wasLoaded = cacheLoaded.value
                    val fixtureCount = known.value.size
                    var waitMs = 30_000L
                    runCatching {
                        if (baseFeed.enabled) waitMs = updateSharedScores(System.currentTimeMillis(), fast)
                        val channel = playback.state.value.channelKey
                        val now = System.currentTimeMillis()
                        val watching = known.value.filter { event ->
                            FreeSportsDb.refreshableWhileWatching(event, now) && _matches.value[event.id].orEmpty()
                                .any { it.channel.key == channel && it.sure }
                        }.maxByOrNull { it.startMs }
                        if (watching != null) refreshFreeEvent(watching)
                    }.onFailure {
                        currentCoroutineContext().ensureActive()
                        Log.w(TAG, "Live score update failed; will retry", it)
                    }
                    // The saved page may arrive before the current catalogue. A
                    // completed restore must wake a sleeping score loop, without
                    // cancelling requests that are already in flight.
                    withTimeoutOrNull(waitMs) {
                        combine(kick, cacheLoaded, known) { k, loaded, fixtures ->
                            k != lastKick || fast && (loaded != wasLoaded || fixtures.size > fixtureCount)
                        }.first { it }
                    }
                }
            }
        }
    }

    internal fun takeCalendarEvent(id: String): SportsEvent? {
        val event = fixtureCache.get().takeSelected()?.takeIf { it.id == id } ?: return null
        // Imported fixtures belong to the eligible feed. The independent lookup cache outlives it.
        if (event.source == EventSource.MAPPED) return event.takeIf { mappingSources.value.isNotEmpty() }
        val independent = if (event.localRegion == null) event else event.copy(localRegion = null)
        lookedUp.update { it + ("calendar" to LeagueData(listOf(independent), System.currentTimeMillis(), null)) }
        return event
    }

    /** The Calendar day supplies its own verified programmes, including later sessions of a Test. */
    internal fun calendarChannels(event: SportsEvent) = combine(channelStore.displayChannels, prefs.settings,
        prefs.userState, settings, ParentalControls.unlocked) { channels, live, user, sports, _ ->
        val at = System.currentTimeMillis()
        val programmes = event.guideHits.groupBy({ it.first }, { it.second })
        val manual = sports.eventChannels[event.id]?.substringBeforeLast('|')
        val eligible = visibleSportsChannels(live, user, sports, channels.filter { it.key in programmes || it.key == manual })
        val matches = eligible.filterNot { "${event.id}|${it.key}" in sports.blocked }.map { ch ->
            val slots = programmes[ch.key].orEmpty()
            val p = slots.firstOrNull { at in it.startMs until it.stopMs }
                ?: slots.filter { it.startMs > at }.minByOrNull { it.startMs } ?: slots.maxByOrNull { it.startMs }
            val picked = ch.key == manual
            ChannelMatch(ch, if (picked) 200 else 100, if (picked) "Your pick" else "Guide: ${p?.title.orEmpty()}",
                p, user.channelQuality[ch.key] ?: SportsMatcher.nameQuality(ch.name), false)
        }
        SportsMatcher.sortMatches(matches, sports.bestChannelFirst, SportsMatcher.preferenceRank(sports))
    }.combine(mappedChannels) { guide, resolved -> resolved[event.id] ?: guide }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** The Sports page (or a game) is on screen: keep scores fresh. */
    fun setViewing(on: Boolean) {
        if (on) {
            val calendar = fixtureCache.get()
            calendar.known = known
            calendar.matches = matches
        }
        viewers.update { (it + if (on) 1 else -1).coerceAtLeast(0) }
        if (on) {
            queueGeminiMatching()
            liveRepo.ensureLoaded(updateCheckDelayMs = 20_000)
            liveRepo.refreshIfStale()
            kick.value++
            // Nothing matched yet (or not for a while): do it now, don't wait for the next round.
            if (_matches.value.isEmpty() || System.currentTimeMillis() - lastMatchAt > 3 * MINUTE) matchKick.value++
        }
    }

    fun setForeground(on: Boolean) {
        foreground.value = on
        if (on) kick.value++
    }

    /** Update now (the page's refresh, a day picked). */
    fun refreshNow() {
        matchKick.value++
        if (baseFeed.enabled && channelLookupAllowed.value) scope.launch(SportsPageSnapshot.dispatcher) {
            _loading.value = true
            try {
                val fresh = baseFeed.refresh(force = true)
                if (fresh == null) problems.catalogue.value = "Sports schedule unavailable. Try refreshing."
                else applyBaseFeed(fresh)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                problems.catalogue.value = "Sports schedule unavailable. Try refreshing."
            } finally { _loading.value = false }
        }
        forceAll = true
        forceExtras = true
        kick.value++
    }

    /** Explicit date selection can fill gaps in the shared catalogue, including during preview. */
    suspend fun loadDay(offset: Int): String? = withContext(Dispatchers.IO) {
        if (offset !in -DAYS_BACK..DAYS_AHEAD) return@withContext null
        cacheLoaded.first { it }
        val start = dayStart(offset)
        val end = dayStart(offset + 1)
        val gate = Semaphore(3)
        val failed = java.util.concurrent.atomic.AtomicInteger()
        coroutineScopeFetch(activeLeagues()) { league ->
            gate.withPermit {
                val zone = java.time.ZoneId.of(if (league.sport == Sport.CRICKET || league.id.startsWith("tsdb/")) "UTC" else "America/New_York")
                val dates = SportsDaySchedule.dates(start, end, zone, if (league.id.startsWith("tsdb/")) "yyyy-MM-dd" else "yyyyMMdd")
                val fetched = mutableListOf<SportsEvent>()
                for (date in if (league.fixtureSlug != null && league.espnPath == null) listOf("calendar") else dates) {
                    if (league.espnPath == null && league.fixtureSlug == null && !league.id.startsWith("tsdb/")) continue
                    val result = sportsCatching {
                        val saved = freeCached("day_${safe(league.id)}_$date", 30 * MINUTE) {
                            when {
                                league.espnPath != null -> feeds.scoreboardDayRaw(league, date)
                                league.fixtureSlug != null -> feeds.fixturesRaw(league.fixtureSlug)
                                else -> freeDb.get("eventsday.php", "d" to date, "l" to league.id.removePrefix("tsdb/"))
                            }
                        } ?: error("Schedule unavailable")
                        when {
                            league.espnPath != null -> SportsFeeds.parseScoreboard(league, saved.second)
                            league.fixtureSlug != null -> SportsFeeds.parseFixtures(league, saved.second)
                            else -> FreeSportsDb.events(league, saved.second, saved.first)
                        }.map { it.copy(updatedAt = saved.first) }
                    }
                    result.onSuccess { fetched += scoreboardResults(league, it, System.currentTimeMillis()) }
                        .onFailure { failed.incrementAndGet() }
                }
                // Keep other dates and already saved fixtures when a provider is unavailable.
                val key = "day|$start|${league.id}"
                weekData.update { data -> data + (key to LeagueData(SportsDaySchedule.freshest(
                    fetched + data[key]?.events.orEmpty()), System.currentTimeMillis(), null)) }
            }
        }
        if (failed.get() > 0) "Some events couldn't be loaded for this date. Showing available events." else null
    }

    @Volatile private var forceAll = false
    @Volatile private var forceExtras = false

    // ------------------------------------------------------------------ which leagues

    /** Leagues on the Sports page, plus any league you follow a team or the whole league in. */
    fun activeLeagues(s: SportsSettings = settings.value, f: SportsFollows = follows.value): List<League> {
        val mine = followedLeagueIds(f)
        return SportsCatalog.ordered(s).filter { (SportsCatalog.shown(it, s) || it.id in mine) && SportsTaxonomy.accepts(it, s.excludedSportsNodes) }
    }

    /**
     * Leagues you follow something in: your teams' leagues and the other competitions they play
     * in (cups, European games, a country's qualifiers), whole leagues, and top-bar leagues.
     */
    fun followedLeagueIds(f: SportsFollows = follows.value): Set<String> {
        val out = LinkedHashSet<String>()
        f.teams.forEach { t -> out += t.leagueId; out += SportsCatalog.relatedLeagues(t.leagueId) }
        out += f.leagues
        out += f.pins
        if (out.isEmpty()) return emptySet()
        val descendants = SportsCatalog.all.filter { candidate -> out.any { SportsTaxonomy.includesLeague(it, candidate.id) } }
        return (out + descendants.map { it.id } + out.flatMap { SportsCompetitions.sources(it).map(League::id) }).toSet()
    }

    private fun isMine(l: League, f: SportsFollows) = l.id in followedLeagueIds(f)

    // ------------------------------------------------------------------ updates

    private suspend fun updateLoop() {
        var lastKick = -1
        var lastFixtures = 0L
        while (true) {
            val active = foreground.value && (viewers.value > 0 || playback.state.value.channelKey != null || followedLeagueIds().isNotEmpty() || follows.value.reminders.isNotEmpty())
            if (active && baseFeed.enabled) {
                // Personal full-season requests remain tied to followed teams, while Sports is open.
                if (viewers.value > 0) sportsCatching { updateSchedules(System.currentTimeMillis(), false) }
            } else if (active) {
                sportsCatching { updateOnce(System.currentTimeMillis()) }.onFailure { Log.w(TAG, "Sports update failed", it) }
                val force = forceExtras.also { forceExtras = false }
                sportsCatching { updateWeek(System.currentTimeMillis(), force) }.onFailure { Log.w(TAG, "Sports week update failed", it) }
                sportsCatching { updateAhead(System.currentTimeMillis(), force) }.onFailure { Log.w(TAG, "Sports weeks-ahead update failed", it) }
                sportsCatching { updatePast(System.currentTimeMillis()) }.onFailure { Log.w(TAG, "Sports past days update failed", it) }
                sportsCatching { updateSchedules(System.currentTimeMillis(), force) }.onFailure { Log.w(TAG, "Team schedules update failed", it) }
                if (System.currentTimeMillis() - lastFixtures > 12 * HOUR) {
                    lastFixtures = System.currentTimeMillis()
                    sportsCatching { updateFixtures() }
                }
            }
            currentCoroutineContext().ensureActive()
            val wait = if (viewers.value > 0) 10_000L else 30_000L
            lastKick = kick.value
            withTimeoutOrNull(wait) { kick.first { it != lastKick } }
        }
    }

    fun focusEvent(id: String?) {
        focusedEvent.value = id
        kick.value++
    }

    private suspend fun applyBaseFeed(snapshot: SportsBaseFeed.Snapshot) = baseApplyGate.withLock {
        if (snapshot.generatedAt <= appliedBaseAt && problems.catalogue.value == null) return@withLock
        applyFreeLeagues(snapshot.metadata.toString())
        val parsed = ArrayList<SportsEvent>()
        val prior = baseData.value
        val today = dayStart(0) until dayStart(1)
        val firstPage = ArrayList<SportsEvent>()
        var providers = 0
        var failedProviders = 0
        var nextPreviewAt = 0L
        var complete = false
        try {
            val loaded = baseFeed.readEntries(snapshot) { entry ->
                val league = SportsCatalog.league(entry.leagueId) ?: return@readEntries
                providers++
                val events = try {
                    when {
                        entry.provider == "espn" && league.espnPath != null -> SportsFeeds.parseScoreboard(league, entry.payload, strict = true)
                        entry.provider == "tsdb" && league.id.startsWith("tsdb/") -> FreeSportsDb.events(league, entry.payload, entry.fetchedAt)
                        entry.provider == "calendar" && league.fixtureSlug != null -> SportsFeeds.parseFixtures(league, entry.payload)
                        else -> emptyList()
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failedProviders++
                    emptyList()
                }
                val now = System.currentTimeMillis()
                val scheduled = events.mapNotNull { SportsPageSnapshot.display(SportsBaseFeed.scheduled(it, entry.fetchedAt), entry.fetchedAt, now) }
                val batch = scheduled.map { scoreCache.apply(it, now) }
                parsed.addAll(batch)
                if (appliedBaseAt == 0L && pageData.value.isEmpty()) {
                    val grew = firstPage.addAll(batch.filter { it.state == GameState.LIVE || it.startMs in today })
                    if (grew && now >= nextPreviewAt) {
                        baseData.value = firstPage.toList()
                        nextPreviewAt = now + 1_000L
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!loaded) return@withLock
            check(providers == 0 || failedProviders < providers) { "No sports schedule could be parsed" }
            if (parsed.none { it.leagueId == "tsdb/5806" }) appendLocalWorldCupSchedule(parsed)
            problems.catalogue.value = if (failedProviders > 0) "Some sports schedules are unavailable. Try refreshing." else null
            baseData.value = parsed
            if (snapshot.generatedAt > pageSnapshotAt) pageData.value = emptyList()
            appliedBaseAt = snapshot.generatedAt
            _updatedAt.value = snapshot.generatedAt
            complete = true
        } finally {
            if (!complete) baseData.value = prior
        }
    }

    // This Onn candidate uses the generator's tournament slice until the shared feed carries it.
    private fun appendLocalWorldCupSchedule(events: MutableList<SportsEvent>) {
        val now = System.currentTimeMillis()
        val entries = mutableListOf<SportsBaseFeed.Entry>()
        val snapshot = try {
            context.assets.open("onn-world-cup.json").source().buffer().use { source ->
                SportsBaseFeed.parse(source, now) { entries.add(it) }
            }
        } catch (_: IllegalArgumentException) {
            return // The bundled schedule has aged out of the normal feed window.
        }
        if (SportsCatalog.league("tsdb/5806") == null) applyFreeLeagues(snapshot.metadata.toString())
        for (entry in entries) {
            val league = SportsCatalog.league(entry.leagueId) ?: continue
            FreeSportsDb.events(league, entry.payload, entry.fetchedAt).mapNotNullTo(events) {
                SportsPageSnapshot.display(SportsBaseFeed.scheduled(it, entry.fetchedAt), entry.fetchedAt, now)
            }
        }
    }

    private suspend fun updateSharedScores(now: Long, fast: Boolean): Long {
        val spacing = if (fast) 2_000L else 30_000L
        val remaining = lastSharedScoreRound + spacing - now
        if (remaining > 0) return remaining
        val channel = playback.state.value.channelKey
        val playing = if (channel == null) emptySet() else _matches.value.filterValues { list ->
            list.any { it.channel.key == channel && it.sure }
        }.keys
        val browsing = browsingAllowed.value && viewers.value > 0
        scoreAttempts.entries.removeAll { it.value < now - 2 * DAY }
        val due = SportsRefreshPolicy.choose(known.value, activeLeagues(), focusedEvent.value.takeIf { browsing },
            playing, followedLeagueIds(), browsing, now, scoreAttempts)
        if (due.isNotEmpty()) {
            lastSharedScoreRound = now
            val batch = due.take(2)
            val results = if (fast) coroutineScope { batch.map { async { fetchSharedScore(it, now) } }.awaitAll() }
                else batch.map { fetchSharedScore(it, now) }
            problems.scores.value = if (results.none { it }) "Live scores unavailable; showing saved schedules and results." else null
        }
        return if (fast && (due.size > 2 || !cacheLoaded.value)) spacing else 30_000L
    }

    private suspend fun fetchSharedScore(board: SportsRefreshPolicy.Board, now: Long): Boolean {
        val league = board.league
        val previousAttempt = scoreAttempts.put(board, now)
        try {
            return sportsCatching {
                val scoreboard = SportsFeeds.parseScoreboard(league, feeds.scoreboardDayRaw(league, board.day))
                    .map { it.copy(updatedAt = now) }
                val parsed = scoreboardResults(league, scoreboard, now)
                val prior = leagueData.value[league.id]?.events.orEmpty()
                if (parsed.isNotEmpty()) leagueData.update { map ->
                    val kept = map[league.id]?.events.orEmpty().filter { it.startMs >= now - DAY || (it.endMs ?: 0L) > now }
                    map + (league.id to LeagueData(SportsDaySchedule.freshest(parsed + kept), now, null))
                }
                // Alert only for this board's previously observed games, never the initial baseline.
                if (previousAttempt != null) noticeScoring(league, prior.filter { it.updatedAt == previousAttempt }, parsed)
                Log.d(TAG, "Live scores: ${league.id} ${board.day}, ${parsed.size} games, ${parsed.count { it.state == GameState.LIVE }} live")
            }.onFailure { Log.w(TAG, "Live scoreboard failed for ${league.id}: ${describe(it)}") }.isSuccess
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (previousAttempt == null) scoreAttempts.remove(board, now) else scoreAttempts.replace(board, now, previousAttempt)
            throw cancelled
        }
    }

    private suspend fun updateOnce(now: Long) {
        val s = settings.value
        val f = follows.value
        val viewing = viewers.value > 0
        val force = forceAll.also { forceAll = false }
        val data = leagueData.value
        val playingKey = playback.state.value.channelKey
        val playingLeagues = if (playingKey == null) emptySet() else _matches.value
            .filter { (_, list) -> list.any { it.channel.key == playingKey && it.sure } }
            .keys.mapNotNull { id -> events.value.firstOrNull { it.id == id && it.state == GameState.LIVE }?.leagueId }.toSet()
        val due = activeLeagues(s, f).filter { l ->
            if (l.espnPath == null) return@filter false
            val d = data[l.id]
            val age = now - (d?.fetchedAt ?: 0L)
            val live = d?.events?.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 15 * MINUTE)..(now + 10 * MINUTE)) } == true
            val mine = isMine(l, f)
            if (!viewing && !mine && l.id !in playingLeagues) return@filter false
            when {
                l.sport == Sport.CRICKET -> viewing && age >= 5 * MINUTE
                force -> age > 15_000
                viewing -> age > (if (live) 30_000 else 5 * MINUTE)
                l.id in playingLeagues && s.scoreOnInfoBar -> age > 60_000
                mine && live -> age > (if (s.scoringAlerts) 45_000 else 90_000)
                mine -> age > 30 * MINUTE
                // Not looking and not yours: only so the page isn't empty when it opens.
                d == null -> SportsCatalog.shown(l, s) && age > 6 * HOUR
                else -> false
            }
        }
        if (due.isEmpty()) return
        _loading.value = true
        try {
            val (from, to) = espnRange(now)
            val days = espnDays(now)
            val gate = Semaphore(4)
            val failed = ArrayList<String>()
            val reasons = LinkedHashSet<String>()
            coroutineScopeFetch(due) { l ->
                gate.withPermit {
                    val r = sportsCatching { fetchScoreboard(l, from, to, days) }
                    r.onSuccess { raws ->
                        val parsed = raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrElse { emptyList() } }
                            .distinctBy { it.id }
                        val before = leagueData.value[l.id]?.events
                        leagueData.update { it + (l.id to LeagueData(parsed, System.currentTimeMillis(), null)) }
                        sportsCatching { File(dir, "sb_${safe(l.id)}.json").writeText("${System.currentTimeMillis()}\n" + raws.joinToString(RAW_SEP)) }
                        if (before != null) noticeScoring(l, before, parsed)
                    }.onFailure { e ->
                        synchronized(failed) { failed += l.name; reasons += describe(e) }
                        leagueData.update { m ->
                            val old = m[l.id]
                            m + (l.id to LeagueData(old?.events.orEmpty(), old?.fetchedAt ?: (System.currentTimeMillis() - 4 * MINUTE), e.message))
                        }
                    }
                }
            }
            val why = reasons.take(2).joinToString(", ")
            problems.scores.value = if (failed.size >= due.size && due.isNotEmpty()) "Couldn't reach the scores service ($why). Showing what was saved." else null
            if (failed.isNotEmpty()) {
                val line = "Sports: couldn't get scores for ${failed.take(6).joinToString(", ")}${if (failed.size > 6) " and ${failed.size - 6} more" else ""} ($why)"
                if (line != lastFailLine) { lastFailLine = line; LiveTvLoadReport.add(line) }
            } else lastFailLine = null
            _updatedAt.value = System.currentTimeMillis()
        } finally {
            _loading.value = false
        }
    }

    private var lastFailLine: String? = null

    // ------------------------------------------------------------------ the week ahead, seasons

    /** ESPN games from the day after tomorrow to a week ahead: a few times a day. */
    private suspend fun updateWeek(now: Long, force: Boolean) {
        val s = settings.value
        val f = follows.value
        val viewing = viewers.value > 0
        val due = activeLeagues(s, f).filter { l ->
            if (l.espnPath == null) return@filter false
            val age = now - (weekData.value[l.id]?.fetchedAt ?: 0L)
            when {
                force -> age > 30 * MINUTE
                viewing -> age > 3 * HOUR
                isMine(l, f) -> age > 6 * HOUR
                else -> false
            }
        }
        if (due.isEmpty()) return
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val from = fmt.format(java.util.Date(now + 2 * DAY))
        val to = fmt.format(java.util.Date(now + DAYS_AHEAD * DAY))
        val singleDays = (2..DAYS_AHEAD).map { d -> fmt.format(java.util.Date(now + d * DAY)) }
        val gate = Semaphore(3)
        coroutineScopeFetch(due) { l ->
            gate.withPermit {
                // One request for the whole week; a feed that won't take a range of days: a day at a time.
                // A day at a time (ESPN turns down a range of days).
                val raws: List<String> = singleDays.mapNotNull { d -> sportsCatching { feeds.scoreboardDayRaw(l, d) }.getOrNull() }
                val at = System.currentTimeMillis()
                if (raws.isEmpty()) {
                    // Try again in an hour, not straight away.
                    weekData.update { m -> m + (l.id to LeagueData(m[l.id]?.events.orEmpty(), at - 2 * HOUR, "failed")) }
                    LiveTvLoadReport.add("Sports: couldn't get the week ahead for ${l.name}")
                    return@withPermit
                }
                val parsed = raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.distinctBy { it.id }
                weekData.update { it + (l.id to LeagueData(parsed, at, null)) }
                sportsCatching { File(dir, "wk_${safe(l.id)}.json").writeText("$at\n" + raws.joinToString(RAW_SEP)) }
            }
        }
    }

    /**
     * Leagues you follow or show on My Teams: up to five weeks ahead (one request each, a few
     * times a day), so their rows aren't only this week. Not for feeds that need asking a day at a time.
     */
    private suspend fun updateAhead(now: Long, force: Boolean) {
        val f = follows.value
        // Plus your teams' competitions where ESPN gives no team schedule (rugby): their games
        // further ahead come from the league's months instead.
        val noSchedule = f.teams.flatMap { listOf(it.leagueId) + SportsCatalog.relatedLeagues(it.leagueId) }
            .filter { it.startsWith("rugby/") || it.startsWith("australian-football/") ||
                (f.teams.any { t -> t.leagueId == InternationalCricket.LEAGUE_ID } &&
                    SportsCatalog.league(it)?.let(InternationalCricket::includes) == true) }
        val ids = (f.pins + f.leagues + noSchedule).toSet()
        if (aheadData.value.keys.any { it !in ids }) aheadData.update { m -> m.filterKeys { it in ids } }
        val due = ids.mapNotNull { SportsCatalog.league(it) }.filter { l ->
            l.espnPath != null && now - (aheadData.value[l.id]?.fetchedAt ?: 0L) > (if (force) HOUR else 6 * HOUR)
        }
        if (due.isEmpty()) return
        // ESPN takes a whole month ("202611") though not a range of days: the months the next
        // five weeks touch, kept from a week ahead on (the week before is in [weekData]).
        val months = SimpleDateFormat("yyyyMM", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val wanted = listOf(now + (DAYS_AHEAD + 1) * DAY, now + 35 * DAY).map { months.format(java.util.Date(it)) }.distinct()
        val keepFrom = dayStart(DAYS_AHEAD + 1)
        val keepTo = now + 36 * DAY
        for (l in due) {
            val raws = wanted.mapNotNull { m -> sportsCatching { feeds.scoreboardDayRaw(l, m) }.getOrNull() }
            val at = System.currentTimeMillis()
            if (raws.isEmpty()) {
                aheadData.update { m -> m + (l.id to LeagueData(m[l.id]?.events.orEmpty(), at - 5 * HOUR, "failed")) }
                continue
            }
            val parsed = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }
                    .filter { it.startMs in keepFrom until keepTo }.distinctBy { it.id }
            }
            aheadData.update { it + (l.id to LeagueData(parsed, at, null)) }
        }
    }

    @Volatile private var pastWanted = 0L

    /** A day before yesterday is on screen: get the week back (once, then every couple of hours while looked at). */
    fun wantPast() {
        val now = System.currentTimeMillis()
        if (now - pastWanted > 60_000L) {
            pastWanted = now
            kick.value++
        }
    }

    /** The week before yesterday, for the page's past days: only when someone has looked at one. */
    private suspend fun updatePast(now: Long) {
        if (viewers.value == 0) return
        if (now - pastWanted > 30 * MINUTE) return
        val due = activeLeagues().filter { l ->
            l.espnPath != null && now - (weekData.value["p|" + l.id]?.fetchedAt ?: 0L) > 2 * HOUR
        }
        if (due.isEmpty()) return
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val from = fmt.format(java.util.Date(now - DAYS_BACK * DAY))
        val to = fmt.format(java.util.Date(now - 2 * DAY))
        val singleDays = (2..DAYS_BACK).map { d -> fmt.format(java.util.Date(now - d * DAY)) }
        val gate = Semaphore(3)
        coroutineScopeFetch(due) { l ->
            gate.withPermit {
                val raws: List<String> = singleDays.mapNotNull { d -> sportsCatching { feeds.scoreboardDayRaw(l, d) }.getOrNull() }
                val at = System.currentTimeMillis()
                val parsed = raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.distinctBy { it.id }
                weekData.update { it + ("p|" + l.id to LeagueData(parsed, if (raws.isEmpty()) at - HOUR else at, null)) }
            }
        }
    }

    /** Your teams' whole seasons (every competition), from ESPN: every 6 hours. */
    private suspend fun updateSchedules(now: Long, force: Boolean) {
        val f = follows.value
        val keys = f.teams.map { it.key }.toSet()
        if (scheduleData.value.keys.any { it !in keys }) scheduleData.update { m -> m.filterKeys { it in keys } }
        for (t in f.teams) {
            val l = SportsCatalog.league(t.leagueId) ?: continue
            val path = l.espnPath ?: continue
            val cur = scheduleData.value[t.key]
            if (cur != null && now - cur.fetchedAt < (if (force) HOUR else 6 * HOUR)) continue
            val raws = ArrayList<Pair<League, String>>()
            sportsCatching { feeds.teamScheduleRaw(path, t.teamId, fixtures = false) }.getOrNull()?.let { raws += l to it }
            if (path.startsWith("soccer/") || l.national) {
                sportsCatching { feeds.teamScheduleRaw(path, t.teamId, fixtures = true) }.getOrNull()?.let { raws += l to it }
                for (rid in SportsCatalog.relatedLeagues(l.id)) {
                    val rl = SportsCatalog.league(rid) ?: continue
                    val rp = rl.espnPath ?: continue
                    sportsCatching { feeds.teamScheduleRaw(rp, t.teamId, fixtures = true) }.getOrNull()?.let { raws += rl to it }
                }
            }
            val at = System.currentTimeMillis()
            // The league's team list (saved for a week): where the colours come from.
            if (raws.isNotEmpty()) sportsCatching { leagueTeams(l) }
            if (raws.isEmpty()) {
                scheduleData.update { m -> m + (t.key to LeagueData(m[t.key]?.events.orEmpty(), at - 5 * HOUR, "failed")) }
                continue
            }
            val list = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { mergeSchedule(raws) }
            scheduleData.update { it + (t.key to LeagueData(list, at, null)) }
            sportsCatching {
                File(dir, "ts_${safe(t.key)}.json").writeText("$at\n" + raws.joinToString(RAW_SEP) { (rl, raw) -> rl.id + "\t" + raw })
            }
        }
    }

    /** One list from a team's schedule answers: each game once, under the first competition it came with. */
    private fun mergeSchedule(raws: List<Pair<League, String>>): List<SportsEvent> {
        val byId = LinkedHashMap<String, SportsEvent>()
        for ((rl, raw) in raws) {
            // First answer wins: the team's main league is asked first, and only has its own
            // games (or, when the feed says which competition a game is in, it's under that one).
            runCatching { SportsFeeds.parseSchedule(rl, raw) }.getOrDefault(emptyList()).forEach { ev ->
                byId.putIfAbsent(ev.espnId ?: ev.id, ev)
            }
        }
        // A team's schedule from ESPN leaves out the teams' colours (the scoreboard has them):
        // filled in from the league's team list and today's games, so every card has its colours.
        val known = HashMap<String, TeamInfo>()
        fun learn(t: TeamInfo) {
            if (t.color == null && t.altColor == null) return
            known.putIfAbsent(SportsCatalog.teamFamily(t.leagueId) + "|" + t.id, t)
        }
        raws.map { it.first }.distinctBy { it.id }.forEach { l -> cachedTeams(l).forEach(::learn) }
        (leagueData.value.values + weekData.value.values).forEach { d -> d.events.forEach { ev -> ev.sides.forEach { learn(it.team) } } }
        synchronized(teamCache) { teamCache.values.toList() }.forEach { list -> list.forEach(::learn) }
        fun fill(side: Side?): Side? {
            if (side == null || side.team.color != null) return side
            val k = known[SportsCatalog.teamFamily(side.team.leagueId) + "|" + side.team.id] ?: return side
            return side.copy(team = side.team.copy(color = k.color, altColor = k.altColor, logo = side.team.logo ?: k.logo))
        }
        return byId.values.map { ev -> if (ev.sides.all { it.team.color != null }) ev else ev.copy(away = fill(ev.away), home = fill(ev.home)) }
            .sortedBy { it.startMs }
    }

    /** A league's teams as already saved (no download): for colours. */
    private fun cachedTeams(league: League): List<TeamInfo> {
        synchronized(teamCache) { teamCache[league.id] }?.let { return it }
        val file = File(dir, "teams_${safe(league.id)}.json")
        if (!file.exists()) return emptyList()
        return runCatching { SportsFeeds.parseTeams(league, file.readText()) }.getOrDefault(emptyList())
    }

    private suspend fun freeCached(name: String, maxAge: Long, fetch: suspend () -> String): Pair<Long, String>? {
        val file = File(dir, "free_$name.json")
        val saved = sportsCatching { file.readText().let { it.substringBefore('\n').toLong() to it.substringAfter('\n') } }.getOrNull()
        val now = System.currentTimeMillis()
        if (saved != null && now - saved.first < maxAge) return saved
        var allowed = false
        freeAttemptAt.compute(name) { _, prior ->
            if (prior == null || now - prior >= 5 * MINUTE) { allowed = true; now } else prior
        }
        if (!allowed) return saved
        return try {
            sportsCatching {
                val raw = fetch()
                val payload = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                require(payload != null && payload.keys.any { it in setOf("leagues", "countries", "events", "event", "tvevent", "tv", "eventtv", "teams", "fixture") })
                file.writeText("$now\n$raw")
                freeAttemptAt.remove(name)
                now to raw
            }.getOrElse { saved }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // Changing the selected date must not turn an interrupted request into a failure backoff.
            freeAttemptAt.remove(name)
            throw cancelled
        }
    }

    /** Cricket requests stop when Sports Hub closes, including fullscreen playback. */
    private suspend fun updateCricket() {
        val now = System.currentTimeMillis()
        for (format in CricketAustralia.formats) {
            if (!channelLookupAllowed.value) return
            val interval = CricketAustralia.interval(format)
            if (now - (cricketAttempts[format] ?: 0L) < interval) continue
            cricketAttempts[format] = now
            try {
                sportsCatching {
                    val file = File(dir, "cricket_au_$format.json")
                    val saved = sportsCatching { file.readText().let {
                        it.substringBefore('\n').toLong() to it.substringAfter('\n')
                    } }.getOrNull()
                    if (cricketData.value[format] == null && saved != null) {
                        cricketData.update { it + (format to CricketAustralia.parse(saved.second, saved.first).map { e ->
                            if (now - saved.first > interval && e.state == GameState.LIVE)
                                e.copy(state = GameState.OFF, status = "Awaiting update") else e
                        }) }
                    }
                    val fresh = if (saved != null && now - saved.first < interval) saved else
                        now to cricketAustralia.fixtures(format, now)
                    val parsed = CricketAustralia.parse(fresh.second, fresh.first)
                    cricketAttempts[format] = fresh.first
                    cricketData.update { it + (format to parsed) }
                    if (fresh !== saved) file.writeText("${fresh.first}\n${fresh.second}")
                }.onFailure {
                    currentCoroutineContext().ensureActive()
                    cricketData.update { data -> data + (format to data[format].orEmpty().map { e ->
                        if (e.state == GameState.LIVE) e.copy(state = GameState.OFF, status = "Awaiting update") else e
                    }) }
                    Log.w(TAG, "Cricket Australia update failed", it)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                cricketAttempts.remove(format)
                throw cancelled
            }
        }
        // BBL remains on SportsDB, at the international five-minute cadence.
        known.value.filter { it.source == EventSource.THESPORTSDB &&
            SportsCatalog.league(it.leagueId)?.sport == Sport.CRICKET &&
            it.state != GameState.POST && it.startMs <= now &&
            now <= (it.endMs ?: (it.startMs + 24 * HOUR))
        }.take(12).forEach { if (channelLookupAllowed.value) refreshFreeEvent(it) }
    }

    /** Independent public-key fallback. Every list is explicitly partial on this tier. */
    private suspend fun updateTsdb(now: Long, @Suppress("UNUSED_PARAMETER") force: Boolean) {
        for (id in FreeSportsDb.seedIds) {
            if (!foreground.value || viewers.value == 0) return
            freeCached("league_$id", 24 * HOUR) { freeDb.get("lookupleague.php", "id" to id) }
                ?.second?.let { applyFreeLeagues(it) }
        }
        val selected = SportsCatalog.all.filter { SportsTaxonomy.accepts(it, settings.value.excludedSportsNodes) }.map { it.sport }.toSet()
        for (sport in FreeSportsDb.discoverySports.filterKeys { it in selected }.values.flatten().distinct()) {
            if (!foreground.value || viewers.value == 0) return
            freeCached("discovery_${safe(sport)}", 24 * HOUR) { freeDb.get("search_all_leagues.php", "s" to sport) }
                ?.second?.let { applyFreeLeagues(it) }
        }
        val active = activeLeagues().filter { it.id.startsWith("tsdb/") }
        // Prioritise followed leagues, then the stalest; bounded batches leave room for event coverage lookups.
        val mine = followedLeagueIds()
        for (league in active.filter { tsdbData.value[it.id]?.let { d -> now - d.fetchedAt >= 30 * MINUTE } != false }
            .sortedWith(compareByDescending<League> { it.id in mine }.thenByDescending { it.id.removePrefix("tsdb/") in FreeSportsDb.seedIds }.thenBy { tsdbData.value[it.id]?.fetchedAt ?: 0L }).take(4)) {
            if (!foreground.value || viewers.value == 0) return
            val id = league.id.removePrefix("tsdb/")
            val saved = freeCached("events_$id", 30 * MINUTE) {
                val day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
                val raw = listOf("eventsnextleague.php", "eventspastleague.php").map {
                    freeDb.get(it, "id" to id)
                } + freeDb.get("eventsday.php", "d" to day, "l" to id)
                FreeSportsDb.joinEvents(raw)
            } ?: continue
            val prior = tsdbData.value[league.id]?.events.orEmpty().associateBy { it.id }
            val fetched = FreeSportsDb.events(league, saved.second, saved.first).map { e -> prior[e.id]?.let { old -> e.copy(broadcastCoverage = old.broadcastCoverage, broadcasts = old.broadcasts) } ?: e }
            val old = tsdbData.value[league.id]?.events.orEmpty().filter { it.startMs >= now - 7 * DAY }
            tsdbData.update { it + (league.id to LeagueData((fetched + old).distinctBy { e -> e.id }, saved.first, null)) }
        }
    }

    private fun applyFreeLeagues(raw: String) {
        FreeSportsDb.leagues(raw).forEach { freeLeagues[it.id] = it }
        SportsCatalog.setExtra(freeLeagues.values.toList())
    }

    /** Event-specific TV listings; only a verified cross-feed identity may enrich an ESPN event. */
    internal suspend fun cricketPlayers(id: Int, completed: Boolean): List<Performer> = withContext(Dispatchers.IO) {
        val saved = freeCached("ca_card_${id}_${if (completed) "final" else "live"}", if (completed) DAY else 30_000L) {
            cricketAustralia.scorecard(id)
        } ?: return@withContext emptyList()
        if (!completed && System.currentTimeMillis() - saved.first > 2 * MINUTE) return@withContext emptyList()
        SportsPlayerStats.cricketAustralia(org.json.JSONObject(saved.second), id)
    }

    suspend fun loadBroadcasts(event: SportsEvent) = withContext(Dispatchers.IO) {
        if (hasCurrentMapping(event)) return@withContext
        var candidate = event
        if (event.source != EventSource.THESPORTSDB) {
            if (event.sides.size != 2 || !event.hasTime) return@withContext
            val league = SportsCatalog.league(event.leagueId) ?: return@withContext
            val query = listOfNotNull(event.home, event.away).joinToString("_vs_") { it.team.fullName }
            val day = java.time.Instant.ofEpochMilli(event.startMs).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
            val saved = freeCached("search_${safe(event.id)}", 6 * HOUR) {
                freeDb.get("searchevents.php", "e" to query, "d" to day)
            } ?: return@withContext
            val matched = ArrayList<SportsEvent>()
            for (leagueId in FreeSportsDb.eventLeagueIds(saved.second)) {
                if (!leagueId.all(Char::isDigit)) continue
                val metadata = freeCached("league_$leagueId", 24 * HOUR) { freeDb.get("lookupleague.php", "id" to leagueId) } ?: continue
                val otherLeague = FreeSportsDb.leagues(metadata.second).firstOrNull { it.id == "tsdb/$leagueId" } ?: continue
                matched += FreeSportsDb.events(otherLeague, saved.second, saved.first).filter {
                    SportsEventIdentity.same(event, it, league, otherLeague)
                }
            }
            candidate = matched.singleOrNull() ?: return@withContext
        }
        val id = candidate.id.substringAfterLast(':').takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@withContext
        val saved = freeCached("tv_$id", 6 * HOUR) { freeDb.get("lookuptv.php", "id" to id) } ?: return@withContext
        val coverage = FreeSportsDb.coverage(saved.second, id)
        broadcastEnrichment.update { it + (event.id to coverage) }
    }

    /** V1 may report a score/status for an individual event; never infer it from the clock. */
    suspend fun refreshFreeEvent(event: SportsEvent) = withContext(Dispatchers.IO) {
        if (!foreground.value || event.source != EventSource.THESPORTSDB) return@withContext
        val id = event.id.substringAfterLast(':').takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@withContext
        val league = SportsCatalog.league(event.leagueId) ?: return@withContext
        if (league.sport == Sport.CRICKET && !channelLookupAllowed.value) return@withContext
        val saved = freeCached("event_$id", if (league.sport == Sport.CRICKET) 5 * MINUTE else 90_000) { freeDb.get("lookupevent.php", "id" to id) } ?: return@withContext
        val updated = FreeSportsDb.events(league, saved.second, saved.first).singleOrNull { it.id == event.id } ?: return@withContext
        if (baseFeed.enabled) {
            tsdbData.update { map ->
                val prior = map[league.id]?.events.orEmpty()
                map + (league.id to LeagueData(listOf(updated) + prior.filter { it.id != updated.id }, saved.first, null))
            }
        } else tsdbData.update { map -> map.mapValues { (_, data) -> LeagueData(data.events.map { if (it.id == event.id) updated else it }, data.fetchedAt, data.error) } }
    }

    /** Leagues whose feed wouldn't take a range of days (asked one day at a time from then on). */
    private val dayByDay: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /**
     * A league's games for the three days around today: one request for the whole range; if the
     * feed won't take that, one request per day; failing that, whatever day the feed picks.
     */
    private suspend fun fetchScoreboard(l: League, @Suppress("UNUSED_PARAMETER") from: String, @Suppress("UNUSED_PARAMETER") to: String, days: List<String>): List<String> {
        // ESPN turns down a range of days ("20261019-20261021": HTTP 400, in every league), so
        // a day at a time (the ESPN check in nuvio-data showed it).
        var firstError: Throwable? = null
        val singles = days.mapNotNull { d ->
            sportsCatching { feeds.scoreboardDayRaw(l, d) }.onFailure { if (firstError == null) firstError = it }.getOrNull()
        }
        if (singles.isNotEmpty()) return singles
        sportsCatching { feeds.scoreboardDefaultRaw(l) }.getOrNull()?.let { return listOf(it) }
        throw firstError ?: java.io.IOException("no answer")
    }

    private fun describe(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "no internet or the address can't be found"
        is java.net.SocketTimeoutException -> "timed out"
        is javax.net.ssl.SSLException -> "secure connection failed: ${e.message?.take(60)}"
        else -> e.message?.take(80)?.ifBlank { null } ?: e.javaClass.simpleName
    }

    private suspend fun coroutineScopeFetch(list: List<League>, block: suspend (League) -> Unit) {
        kotlinx.coroutines.coroutineScope { list.map { l -> async { block(l) } }.awaitAll() }
    }

    private suspend fun updateFixtures() {
        val s = settings.value
        val followed = followedLeagueIds()
        val leagues = activeLeagues(s).filter { it.fixtureSlug != null && (viewers.value > 0 || it.id in followed) }
        for (l in leagues) {
            val slug = l.fixtureSlug ?: continue
            val file = File(dir, "fx_$slug.json")
            val raw = sportsCatching { feeds.fixturesRaw(slug) }.onSuccess { sportsCatching { file.writeText(it) } }.getOrNull()
                ?: sportsCatching { file.readText() }.getOrNull() ?: continue
            val list = sportsCatching { SportsFeeds.parseFixtures(l, raw) }.getOrDefault(emptyList())
            fixtureData.update { it + (l.id to LeagueData(list, System.currentTimeMillis(), null)) }
        }
    }

    private suspend fun loadCache() {
        if (baseFeed.enabled) {
            baseFeed.cached()?.let { applyBaseFeed(it) }
            return
        }
        val now = System.currentTimeMillis()
        fun saved(list: List<SportsEvent>, at: Long) = list.mapNotNull { SportsPageSnapshot.display(it, at, now) }
        val m = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            if (l.espnPath == null) continue
            val file = File(dir, "sb_${safe(l.id)}.json")
            if (!file.exists()) continue
            sportsCatching {
                val text = file.readText()
                val nl = text.indexOf('\n')
                val at = text.substring(0, nl).toLong()
                if (now - at > 2 * DAY) return@sportsCatching
                // Saved a while ago: counts as old, so it's checked again when wanted.
                m[l.id] = LeagueData(
                    saved(text.substring(nl + 1).split(RAW_SEP).flatMap { SportsFeeds.parseScoreboard(l, it) }.distinctBy { it.id }, at), at, null
                )
            }
        }
        val fx = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            val slug = l.fixtureSlug ?: continue
            val file = File(dir, "fx_$slug.json")
            if (!file.exists()) continue
            sportsCatching { fx[l.id] = LeagueData(saved(SportsFeeds.parseFixtures(l, file.readText()), file.lastModified()), 0L, null) }
        }
        leagueData.value = m
        fixtureData.value = fx
        // The week ahead, team seasons and non-league football, as last saved.
        val wk = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            if (l.espnPath == null) continue
            val file = File(dir, "wk_${safe(l.id)}.json")
            if (!file.exists()) continue
            sportsCatching {
                val text = file.readText()
                val nl = text.indexOf('\n')
                val at = text.substring(0, nl).toLong()
                if (now - at > 3 * DAY) return@sportsCatching
                wk[l.id] = LeagueData(saved(text.substring(nl + 1).split(RAW_SEP).flatMap { SportsFeeds.parseScoreboard(l, it) }.distinctBy { it.id }, at), at, null)
            }
        }
        weekData.value = wk
        dir.listFiles().orEmpty().filter { it.name.startsWith("free_league_") || it.name.startsWith("free_discovery_") }.forEach { file ->
            sportsCatching { applyFreeLeagues(file.readText().substringAfter('\n')) }
        }
        val f = follows.value
        val sched = HashMap<String, LeagueData>()
        for (t in f.teams) {
            val file = File(dir, "ts_${safe(t.key)}.json")
            if (!file.exists()) continue
            sportsCatching {
                val text = file.readText()
                val nl = text.indexOf('\n')
                val at = text.substring(0, nl).toLong()
                val raws = text.substring(nl + 1).split(RAW_SEP).mapNotNull { part ->
                    val tab = part.indexOf('\t')
                    if (tab <= 0) null else SportsCatalog.league(part.substring(0, tab))?.let { it to part.substring(tab + 1) }
                }
                if (raws.isNotEmpty()) sched[t.key] = LeagueData(saved(mergeSchedule(raws), at), at, null)
            }
        }
        scheduleData.value = sched
        val ts = HashMap<String, LeagueData>()
        for (league in SportsCatalog.extra) {
            val file = File(dir, "free_events_${league.id.removePrefix("tsdb/")}.json")
            sportsCatching {
                val raw = file.readText(); val at = raw.substringBefore('\n').toLong()
                ts[league.id] = LeagueData(saved(FreeSportsDb.events(league, raw.substringAfter('\n'), at), at), at, null)
            }
        }
        tsdbData.value = ts
    }

    // ------------------------------------------------------------------ matching channels

    @OptIn(FlowPreview::class)
    private suspend fun matchLoop() = coroutineScope {
        val trace = SportsMatchTrace()
        val matchingAllowed = sportsBulkMatchingAllowed(viewers).stateIn(this, SharingStarted.Eagerly, false)
        val fixtures = combine(events, mappedChannels.map { it.keys }.distinctUntilChanged()) { list, resolved ->
            list.filter { it.source != EventSource.GUIDE && it.id !in resolved }.map { "${it.id}@${it.startMs}:${it.broadcasts.hashCode()}:${it.broadcastCoverage.hashCode()}" }
        }.distinctUntilChanged().onEach(trace::fixtures)
        // User/channel/guide changes invalidate a pass; incoming fixtures only queue the next one.
        val trigger = combine(
            // Providers rotate fixture names on existing channels without changing the channel count.
            channelStore.displayChannels.onEach { trace.observe("channels", it) },
            settings.map { listOf(it.networkChannels, it.eventChannels, it.teamChannels, it.leagueChannels, it.blocked, it.bestChannelFirst, it.hiddenLeagues, it.excludedSportsNodes, it.region, it.preferredGroups, it.backgroundGeminiMatching) }.distinctUntilChanged().onEach { trace.observe("settings", it) },
            follows.onEach { trace.observe("follows", it) },
            liveRepo.guideGeneration.onEach { trace.observe("guideGeneration", it) }
        ) { _, _, _, _ -> Unit }.combine(
            prefs.userState.map { it.hiddenChannels to it.hiddenGroups }.distinctUntilChanged()
        ) { _, _ -> Unit }
        var lastRun = 0L
        launch {
            // …and every 15 minutes (shows move on; new guide listings).
            while (true) {
                delay(15 * MINUTE)
                val now = System.currentTimeMillis()
                if (foreground.value && periodicMatchDue(
                        elapsedMs = now - lastRun,
                        visible = viewers.value > 0,
                        hasMatches = _matches.value.isNotEmpty(),
                        hasReminders = follows.value.reminders.isNotEmpty(),
                        busy = com.nuvio.tv.livetv.data.LauncherUsage.busyPeriod(context, now)
                    )) matchKick.value++
            }
        }
        // Last time's matches straight away (the games, the channels), so the page isn't empty
        // while the new round runs.
        launch {
            val chans = channelStore.displayChannels.first { it.isNotEmpty() }.associateBy { it.key }
            if (_matches.value.isEmpty()) withContext(Dispatchers.IO) {
                sportsCatching { restoreMatches(File(dir, "matches.json"), chans) }
            }
        }
        trigger.collectLatest {
            firstMatchingComplete.value = false
            // A busy scoreboard must not repeatedly cancel the guide discovery at the end of a pass.
            combine(fixtures, matchKick.onEach { trace.observe("matchKick", it) }) { f, k -> f to k }
                .debounce { if (_matches.value.isEmpty()) 0L else 1_500L }.conflate().collect {
                    matchingAllowed.matchWhenAllowed {
                        val offscreen = viewers.value == 0
                        if (offscreen && (!foreground.value || !settings.value.showInSidebar)) return@matchWhenAllowed
                        if (offscreen && playback.state.value.channelKey == null &&
                            followedLeagueIds().isEmpty() && follows.value.reminders.isEmpty()) return@matchWhenAllowed
                        if (!liveRepo.status.value.loadedOnce && channelStore.displayChannels.value.isEmpty()) return@matchWhenAllowed
                        pickPending = false
                        val started = System.currentTimeMillis()
                        lastRun = started
                        trace.begin()
                        var completed = false
                        try {
                            completed = sportsCatching { com.nuvio.tv.livetv.data.BackgroundWork.heavy { runMatch() } }
                                .onFailure { Log.w(TAG, "Sports matching failed", it) }.isSuccess
                        } finally { trace.end(completed) }
                        lastMatchAt = System.currentTimeMillis()
                        val took = lastMatchAt - started
                        if (took > 2_000) LiveTvLoadReport.add("Sports matching took ${took / 1000.0} s (page open: ${viewers.value > 0})")
                        sportsCatching { saveMatches() }
                    }
                }
        }
    }

    private val matchKick = MutableStateFlow(0)
    @Volatile private var lastMatchAt = 0L

    private val matchSaveGate = kotlinx.coroutines.sync.Mutex()

    /** Saves which channels were matched to which games, to show right away next time. */
    private suspend fun saveMatches() = withContext(Dispatchers.IO) { matchSaveGate.withLock {
        val work = currentCoroutineContext()
        SportsMatchCache.write(File(dir, "matches.json"), _matches.value) { work.ensureActive() }
    } }

    private suspend fun restoreMatches(file: File, chans: Map<String, LiveChannel>) {
        val work = currentCoroutineContext()
        val out = SportsMatchCache.read(file, chans, limits=SportsMatchLimits.DEFAULT, settings=settings.value) { work.ensureActive() }
        if (out.isNotEmpty() && _matches.value.isEmpty()) {
            _matches.value = out
            LiveTvLoadReport.add("Sports: showing last time's channels for ${out.size} games while matching again")
        }
    }
    @Volatile private var pickPending = false
    private var lastSummary: String? = null

    private fun visibleSportsChannels(live: com.nuvio.tv.livetv.model.LiveTvSettings,
        user: com.nuvio.tv.livetv.model.LiveUserState, sp: SportsSettings, channels: List<LiveChannel> = channelStore.displayChannels.value): List<LiveChannel> {
        val picked = HashSet<String>().apply {
            sp.eventChannels.values.forEach { add(it.substringBeforeLast('|')) }
            addAll(sp.networkChannels.values); addAll(sp.teamChannels.values); addAll(sp.leagueChannels.values)
        }
        return channels.filter { ch ->
            (ch.key in picked || !user.isHiddenFromSports(ch)) &&
                !ParentalControls.isLocked(ch.groupId, ch.group, live, user.lockedGroups) &&
                !(ParentalControls.enabled(live) && live.lockAdultContent && ParentalControls.isAdult(ch.name))
        }
    }

    private suspend fun discoverGuideFixtures() {
        settings.map { it.discoverGuideFixtures }.distinctUntilChanged().collectLatest { enabled ->
            scheduleObservations.value = emptyMap()
            if (!enabled) return@collectLatest
            val client = gemini.get()
            client.sessions.distinctUntilChanged().collectLatest sessionLoop@ { session ->
                scheduleObservations.value = emptyMap()
                if (session.second == null) return@sessionLoop
                combine(backgroundAllowed, viewers, firstMatchingComplete) { allowed, viewing, ready ->
                    allowed && viewing > 0 && ready
                }.distinctUntilChanged().collectLatest viewingLoop@ { allowed ->
                    if (!allowed) return@viewingLoop
                    while (true) {
                        val now = System.currentTimeMillis()
                        scheduleObservations.update { previous -> previous.filter { (entry, value) ->
                            entry.programme.stopMs > now && now - value.checkedAt in 0 until SportsGuideFixtures.VALID_MS
                        } }
                        val sp = settings.value
                        val channels = visibleSportsChannels(prefs.settings.first(), prefs.userState.first(), sp)
                            .mapTo(HashSet()) { it.key }
                        val fixtures = known.value.filter { it.source != EventSource.GUIDE && it.source != EventSource.VERIFIED_SCHEDULE }
                        val coveredHits = fixtures.asSequence().flatMap { _matches.value[it.id].orEmpty().asSequence() }
                            .filter { it.sure && it.program != null }.map { it.channel.key to it.program }.toSet()
                        val active = activeLeagues(sp).mapTo(HashSet()) { it.id }
                        val airings = guideData.value.values.asSequence().flatten().filter { it.leagueId in active &&
                            SportsTaxonomy.acceptsEvent(SportsCatalog.league(it.leagueId), it.title, it.subtitle, sp.excludedSportsNodes) }
                        if (!_loading.value) {
                            val resolved = mappedChannels.value
                            val mappedByChannel = if (resolved.isEmpty()) emptyMap() else fixtures.flatMap { game ->
                                resolved[game.id].orEmpty().map { it.channel.key to game }
                            }.groupBy({ it.first }, { it.second })
                            val unknownAirings = if (mappedByChannel.isEmpty()) airings else airings.filterNot { air ->
                                air.guideHits.any { (key, _) -> mappedByChannel[key].orEmpty().any { game ->
                                    SportsCatalog.league(game.leagueId)?.let { SportsEventIdentity.guideCoversFixture(air, game, it) } == true
                                } }
                            }
                            val candidates = SportsGuideFixtures.candidates(unknownAirings, fixtures, channels, coveredHits,
                                scheduleObservations.value.keys, now, focusedEvent.value, follows.value)
                            val results = sportsCatching { client.discover(candidates, session) }.getOrNull().orEmpty()
                            currentCoroutineContext().ensureActive()
                            if (results.isNotEmpty() && settings.value.discoverGuideFixtures && session == client.session())
                                scheduleObservations.update { it + results }
                        }
                        delay(60_000L)
                    }
                }
            }
        }
    }

    /** Refine only uncertain, timed EPG candidates after publishing the local results. */
    private fun queueGeminiMatching() {
        if (!backgroundAllowed.value || viewers.value == 0 || !settings.value.backgroundGeminiMatching) return
        scope.launch {
            backgroundAllowed.whileAllowed {
                if (!geminiMatchGate.tryLock()) return@whileAllowed
                try {
                    val client = gemini.get()
                    val session = client.session()
                    if (session.second == null) return@whileAllowed
                    val resolved = mappedChannels.value
                    val local = _matches.value
                    val focused = focusedEvent.value
                    val mine = follows.value
                    val candidates = known.value.asSequence().filter { event ->
                        event.id !in resolved && GeminiGuideInput.needsAutomaticCheck(event, local[event.id].orEmpty(), focused, mine)
                    }.sortedBy { it.id != focused }.flatMap { event ->
                        local[event.id].orEmpty().asSequence()
                            .filter { it.score in 40..79 && it.program != null }.map { event to it }
                    }.distinctBy { (event, match) -> GeminiGuideInput.key(GeminiGuideInput.data(event, match.program!!)) }.take(3)
                    for ((event, match) in candidates) {
                        if (!foreground.value || viewers.value == 0 || !settings.value.backgroundGeminiMatching || client.session() != session) break
                        val programme = match.program ?: continue
                        val latest = _matches.value[event.id].orEmpty()
                        if (event.id in mappedChannels.value || hasCurrentMapping(event) ||
                            !GeminiGuideInput.needsAutomaticCheck(event, latest, focusedEvent.value, follows.value) ||
                            latest.none { it.score in 40..79 && it.program == programme }) continue
                        val key = GeminiGuideInput.key(GeminiGuideInput.data(event, programme))
                        val decision = sportsCatching { client.verifyProgramme(event, programme, session) }.getOrNull() ?: continue
                        if (!settings.value.backgroundGeminiMatching || client.session() != session) break
                        if (decision != GuideMatchDecision.UNCERTAIN) _matches.update { current ->
                            val list = current[event.id].orEmpty().map { candidate ->
                                val same = candidate.score in 40..79 && candidate.program?.let {
                                    GeminiGuideInput.key(GeminiGuideInput.data(event, it)) == key
                                } == true
                                if (!same) candidate else when (decision) {
                                    GuideMatchDecision.MATCH -> candidate.copy(score = 78, how = "AI suggests this programme; unconfirmed")
                                    GuideMatchDecision.DIFFERENT -> candidate.copy(score = 35, how = "AI suggests a different programme")
                                    else -> candidate
                                }
                            }
                            current + (event.id to SportsMatcher.sortMatches(list, settings.value.bestChannelFirst,
                                SportsMatcher.preferenceRank(settings.value)))
                        }
                        delay(15_000)
                    }
                } finally { geminiMatchGate.unlock() }
            }
        }
    }

    private suspend fun refreshTvNow(): Boolean = withContext(SportsWork.current) {
        val startedAt = System.currentTimeMillis()
        val work = currentCoroutineContext()
        val pacing = SportsMatchPacing()
        val background = com.nuvio.tv.livetv.data.BackgroundWork
        val checkpoint = {
            work.ensureActive()
            // Keep making progress even during a long scroll or a stalled tune. The
            // current-airing worker is independent of the focused game and score feeds.
            pacing.checkpoint(playback.state.value.channelKey != null &&
                (background.navigating || background.playbackUnstable))
        }
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val s = settings.value
        val f = follows.value
        val channels = visibleSportsChannels(live, user, s).associateBy { it.key }
        if (channels.isEmpty()) return@withContext false
        val now = System.currentTimeMillis()
        val shift = live.epgOffsetMinutes * MINUTE
        val protectedIds = s.eventChannels.keys + s.blocked.map { it.substringBefore('|') } +
            f.reminders.map { it.eventId } + listOfNotNull(focusedEvent.value)
        val scheduled = SportsCurrentGuide.fixtures(events.value)
        val fixtures = if (mappingSources.value.isEmpty()) scheduled else scheduled.filterNot { it.id in mappedChannels.value || hasCurrentMapping(it) }
        if (fixtures.isEmpty() && events.value.isEmpty() && !cacheLoaded.value) return@withContext false
        var publishedFirst = false
        fun publishCandidates(visible: List<Pair<String, com.nuvio.tv.livetv.model.EpgProgram>>) {
            if (visible.isEmpty()) return
            val hitChannels = visible.mapNotNull { channels[it.first] }.distinctBy { it.key }
            val early = tvNowMatcher.match(SportsMatcher.Input(fixtures, hitChannels, user.channelQuality, shift, s, now,
                includeGuide = false, currentGuidePrograms = visible), checkpoint).matches
                .mapValues { (_, list) -> list.filter { it.program != null && it.sure } }.filterValues { it.isNotEmpty() }
            if (early.isNotEmpty()) {
                tvNowFixtureMatches = SportsCurrentGuide.mergeMatches(tvNowFixtureMatches, emptyMap(), early, s)
                _matches.update { SportsCurrentGuide.mergeMatches(it, emptyMap(), early, s) }
                if (!publishedFirst) Log.d(TAG, "First guide matches: ${early.size}/${fixtures.size} live fixtures in ${System.currentTimeMillis() - startedAt} ms")
                publishedFirst = true
            }
        }
        // New fixtures need not wait for a whole-guide scan to see a confirmed channel.
        // Keep the preview bounded and use the same time, visibility and confidence gates.
        val teamSearch = listOf(SportsCurrentGuide.fixtureKeys(fixtures), liveRepo.guideGeneration.value, shift)
        if (teamSearch != lastTeamSearch && fixtures.isNotEmpty() && backgroundAllowed.value &&
            !PlayerSessionTracker.hasOpenTrailer) {
            sportsCatching {
                val resident = tvNowMatcher.visibleFixturePrograms(fixtures, liveRepo.programs.value, shift, now, checkpoint)
                publishCandidates(resident.filter { it.first in channels }.take(512))
                checkpoint()
                if (!publishedFirst) {
                    val quick = tvNowMatcher.currentTeams(fixtures, shift, now, checkpoint)
                    checkpoint()
                    publishCandidates(quick.filter { it.first in channels })
                }
                lastTeamSearch = teamSearch
            }.onFailure { Log.w(TAG, "Early current fixture check failed", it) }
        }
        val snapshot = tvNowMatcher.tvNowSnapshot(activeLeagues(s, f), f.words, channels, shift, now, fixtures,
            onFixturePrograms = ::publishCandidates, settings = s, quality = user.channelQuality, checkCancelled = checkpoint)
        Log.d(TAG, "Current TV scan: channels in " + (now - startedAt) +
            " ms, guide in " + (System.currentTimeMillis() - now) + " ms")
        val discovered = SportsGuideEvents.merge(snapshot.airings, protectedIds)
        // The airings already identify their channels: do not index every playlist channel.
        val hitKeys = (discovered.flatMap { it.guideHits.map { hit -> hit.first } } + snapshot.fixturePrograms.map { it.first }).toSet()
        val found = tvNowMatcher.matchCurrent(SportsMatcher.Input(discovered + fixtures,
            channels.filterKeys { it in hitKeys }.values.toList(), user.channelQuality, shift, s, now,
            includeGuide = false, currentGuidePrograms = snapshot.fixturePrograms), checkpoint).matches
        val fixtureIds = fixtures.mapTo(HashSet()) { it.id }
        val fixtureMatches = found.filterKeys { it in fixtureIds }
        val extra = SportsCurrentGuide.additionalAirings(discovered, fixtures, fixtureMatches, now)
        val airings = discovered + extra
        val fixtureChannels = fixtureMatches.values.flatten()
        val matches = found + extra.associate { airing -> airing.id to fixtureChannels.filter {
            (it.channel.key to it.program) in airing.guideHits
        }.distinctBy { it.channel.key } }
        val ids = airings.mapTo(HashSet()) { it.id }
        guideData.update { previous ->
            (previous + (dayStart(0) to (previous[dayStart(0)].orEmpty().filterNot {
                it.id in ids || (it.id in tvNowMatchIds && it.id !in protectedIds)
            } + airings)))
                .filterKeys { it >= dayStart(-1) && it < dayStart(2) }
        }
        val obsolete = tvNowMatchIds - ids - protectedIds
        val previouslyOwned = tvNowFixtureMatches
        tvNowFixtureMatches = fixtureMatches
        _matches.update { previous -> SportsCurrentGuide.mergeMatches(previous - obsolete, previouslyOwned, matches, s) }
        tvNowMatchIds = ids
        val confirmed = fixtureMatches.count { (_, list) -> list.any { it.sure && it.program != null } }
        Log.d(TAG, "Current TV sports: ${airings.size} airings; live fixtures matched $confirmed/${fixtures.size}; ${System.currentTimeMillis() - startedAt} ms")
        true
    }

    private fun guideReady(): Boolean = !com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding.value || guideDb.fingerprint() != null

    /** Publish inexpensive local suggestions before accessing the guide or any remote service. */
    private fun hasCurrentMapping(event: SportsEvent): Boolean {
        if (mappingSources.value.isEmpty()) return false
        val inventory = mappingInventory.value ?: return false
        val base = mappingBase.value ?: return false
        val record = base.record(event) ?: return false
        return record.resolve(event, inventory, base, mappingAvailability.value, System.currentTimeMillis()).isNotEmpty()
    }

    private data class OpenedResult(val inputs: List<Any?>, val until: Long)
    private val openedResults = com.nuvio.tv.livetv.data.boundedCache<String, OpenedResult>(64)
    private val openedGates = Array(8) { kotlinx.coroutines.sync.Mutex() }

    suspend fun loadEventChannels(event: SportsEvent) = openedGates[(event.id.hashCode() and Int.MAX_VALUE) % openedGates.size].withLock {
        searchOpenedEvent(event)
    }

    private suspend fun searchOpenedEvent(event: SportsEvent) = withContext(Dispatchers.Default) {
        if (!sportsReplayLookup(event, System.currentTimeMillis()) && hasCurrentMapping(event)) return@withContext
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val sp = settings.value
        val coverage = broadcastEnrichment.value[event.id].orEmpty()
        val enriched = event.copy(broadcastCoverage = event.broadcastCoverage + coverage,
            broadcasts = (event.broadcasts + coverage.filter { it.country == null || FreeSportsDb.region(it.country) == SportsCatalog.regionOf(sp) }.map { it.name }).distinct())
        combine(channelStore.displayChannels, liveRepo.status) { channels, status ->
            channels.isNotEmpty() || status.loadedOnce
        }.first { it }
        if (event.id in mappedChannels.value && !sportsReplayLookup(event, System.currentTimeMillis())) return@withContext
        val now = System.currentTimeMillis()
        val inventory = channelStore.displayChannels.value
        val guideRevision = liveRepo.guideGeneration.value
        val replay = sportsReplayLookup(event, now)
        val signature = listOf(event.id, event.startMs, event.endMs, event.state, event.title, event.home?.team?.key,
            event.away?.team?.key, event.guideHits, enriched.broadcasts, enriched.broadcastCoverage, replay, guideRevision,
            System.identityHashCode(inventory), live.epgOffsetMinutes, live.lockAdultContent, user.hiddenChannels,
            user.hiddenGroups, user.lockedGroups, user.channelQuality, user.epgOverrides, ParentalControls.unlocked.value,
            sp.eventChannels[event.id], sp.blocked, sp.teamChannels, sp.leagueChannels, sp.networkChannels, sp.preferredGroups, sp.bestChannelFirst, sp.region)
        openedResults[event.id]?.let { if (it.inputs == signature && now < it.until) return@withContext }
        val channels = visibleSportsChannels(live, user, sp, inventory)
        fun input(guide: Boolean) = SportsMatcher.Input(listOf(enriched), channels, user.channelQuality,
            live.epgOffsetMinutes * MINUTE, sp, System.currentTimeMillis(),
            replay = sportsReplayLookup(event, System.currentTimeMillis()),
            guideAssignments = liveRepo.autoMatches.value + user.epgOverrides, includeGuide = guide)
        fun valid() = event.id !in mappedChannels.value && channelStore.displayChannels.value === inventory &&
            sp == settings.value && liveRepo.guideGeneration.value == guideRevision
        fun publish(result: SportsMatcher.Result, quick: Boolean = false) {
            if (!valid()) return
            _matches.update { previous ->
                val matches = when {
                    quick -> SportsMatcher.keepGuideMatches(previous, result.matches, setOf(event.id), input(false))
                    event.state == GameState.LIVE -> SportsMatcher.keepGuideMatches(tvNowFixtureMatches, result.matches,
                        setOf(event.id), input(false), currentOnly = true)
                    else -> result.matches
                }
                val found = matches[event.id]
                // An empty refinement must not discard channels already shown on the game page.
                if (!quick && found.isNullOrEmpty()) previous
                else found?.let { previous + (event.id to it) } ?: (previous - event.id)
            }
        }
        val workContext = currentCoroutineContext()
        val checkpoint = { workContext.ensureActive() }
        val started = android.os.SystemClock.elapsedRealtime()
        val quick = matcher.match(input(false), checkpoint)
        publish(quick, quick = true)
        // Save the quick suggestions without making the opened game wait behind a full cache write.
        val savingQuick = launch { saveMatches() }
        // The database retains its committed guide while a replacement is imported.
        if (event.id in mappedChannels.value) return@withContext
        val detailed = withContext(com.nuvio.tv.livetv.data.BackgroundWork.reads) {
            matcher.matchOpened(input(true), checkpoint) { first ->
                if (!valid()) return@matchOpened
                _matches.update { previous ->
                    SportsCurrentGuide.mergeMatches(previous, emptyMap(), first.matches, sp)
                }
                Log.d(TAG, "Opened event: first confirmed guide batch after ${android.os.SystemClock.elapsedRealtime() - started} ms")
            }
        }
        if (!valid()) return@withContext
        publish(detailed)
        val completed = detailed.matches[event.id].orEmpty()
        val retryAt = now + (if (event.startMs <= now + HOUR) 5 else 30) * MINUTE
        val boundary = completed.mapNotNull { it.program?.stopMs?.takeIf { stop -> stop > now } }.minOrNull() ?: retryAt
        if (guideReady() && (completed.isEmpty() || _matches.value[event.id].orEmpty().isNotEmpty())) openedResults[event.id] = OpenedResult(signature, minOf(boundary, retryAt))
        Log.d(TAG, "Opened event: channel matching complete after ${android.os.SystemClock.elapsedRealtime() - started} ms")
        savingQuick.join()
        saveMatches()
        queueGeminiMatching()
    }

    private suspend fun runMatch() = withContext(SportsWork.bulk) {
        val workContext = currentCoroutineContext()
        val pacing = SportsMatchPacing()
        val checkpoint = {
            workContext.ensureActive()
            if (PlayerSessionTracker.hasBulkPlayback) {
                throw kotlinx.coroutines.CancellationException("Player session opened")
            }
            pacing.checkpoint(com.nuvio.tv.livetv.data.BackgroundWork.navigating)
        }
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val channels = visibleSportsChannels(live, user, settings.value)
        if (channels.isEmpty()) {
            firstMatchingComplete.value = true
            return@withContext
        }
        val now = System.currentTimeMillis()
        val shift = live.epgOffsetMinutes * MINUTE
        val s = settings.value
        val f = follows.value
        val keys = channels.associateBy { it.key }
        fun input(list: List<SportsEvent>, guide: Boolean) = SportsMatcher.Input(list, channels,
            user.channelQuality, shift, s, now, includeGuide = guide,
            resolvedSinceStart = if (mappingSources.value.isEmpty()) null else { id -> id in mappedChannels.value })
        fun keepCurrent(matches: Map<String, List<ChannelMatch>>): Map<String, List<ChannelMatch>> {
            // A slow all-fixture pass must not overwrite newer current-programme discoveries.
            val publishAt = System.currentTimeMillis()
            val currentMatches = tvNowFixtureMatches.mapValues { (id, list) -> list.filter { match ->
                match.channel.key in keys && "$id|${match.channel.key}" !in s.blocked &&
                    match.program?.let { it.startMs <= publishAt && it.stopMs > publishAt } == true
            } }.filterValues { it.isNotEmpty() }
            return SportsCurrentGuide.mergeMatches(matches, emptyMap(), currentMatches, s)
        }
        fun publish(result: SportsMatcher.Result, quick: Boolean = false) {
            _matches.update { previous ->
                val merged = SportsCurrentGuide.mergeBulkMatches(previous, result.matches, events.value,
                    input(emptyList(), false), focusedEvent.value, quick)
                keepCurrent(merged)
            }
        }
        // Guide-sourced events already have a dedicated direct-airing pass below. Matching
        // them here as well retained multiple full copies of every confirmed channel list.
        val current = events.value.filter { it.source != EventSource.GUIDE && it.id !in mappedChannels.value }
        if (mappingBase.value != null) Log.i(TAG, "Sports mapping: resolved=${mappedChannels.value.size}, fallback=${current.size}, requests=${mappingFeed.requests.get()}, decodes=${mappingFeed.decodes.get()}")
        _matching.value = !firstMatchingComplete.value
        try {
            val quickStarted = System.currentTimeMillis()
            val quick = matcher.matchProgressively(input(current, false), focusedEvent.value,
                { publish(it, quick = true) }, checkpoint)
            Log.d(TAG, "Quick matching ${current.size} events finished in ${System.currentTimeMillis() - quickStarted} ms")
            publish(quick, quick = true)
            saveMatches()
            val guideLeagues = activeLeagues(s, f)
            // Restore completed discoveries before the all-fixture pass, including after process death.
            for (offset in listOf(0, 1, -1)) {
                val saved = matcher.guideEvents(dayStart(offset), dayStart(offset + 1), guideLeagues,
                    f.words, keys, shift, now, cachedOnly = true, selection = s, quality = user.channelQuality, checkCancelled = checkpoint)
                if (saved.isNotEmpty()) guideData.update { previous ->
                    val protectedIds = s.eventChannels.keys + s.blocked.map { it.substringBefore('|') } +
                        f.reminders.map { it.eventId } + listOfNotNull(focusedEvent.value)
                    (previous + (dayStart(offset) to SportsGuideEvents.merge(saved, protectedIds.toSet())))
                        .filterKeys { it >= dayStart(-1) && it < dayStart(2) }
                }
            }
            // Importing a new guide cannot prevent already loaded channel names and user picks appearing.
            if (!guideReady()) return@withContext
            withContext(SportsWork.bulk) {
                // EPG-only fixtures should not wait behind all of the API fixtures' channel searches.
                var guideMatches = emptyMap<String, List<ChannelMatch>>()
                val scanContext = currentCoroutineContext()
                fun discoverGuideMatches() {
                    for (offset in listOf(0, 1, -1)) {
                        val scanStarted = System.currentTimeMillis()
                        val discovered = try {
                            checkpoint()
                            val found = matcher.guideEvents(dayStart(offset), dayStart(offset + 1), guideLeagues, f.words, keys, shift, now, selection=s, quality=user.channelQuality) { scanContext.ensureActive(); checkpoint() }
                            val protectedIds = s.eventChannels.keys + s.blocked.map { it.substringBefore('|') } +
                                f.reminders.map { it.eventId } + listOfNotNull(focusedEvent.value)
                            SportsGuideEvents.merge(found, protectedIds.toSet())
                        } catch (e: Exception) {
                            checkpoint()
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            Log.w(TAG, "Guide fixture discovery failed", e)
                            emptyList()
                        }
                        Log.d(TAG, "Guide day $offset: ${discovered.size} fixtures in ${System.currentTimeMillis() - scanStarted} ms")
                        // Today's guide-only fixtures need not wait for tomorrow and yesterday's scans.
                        guideData.update { previous -> (previous + (dayStart(offset) to discovered))
                            .filterKeys { it >= dayStart(-1) && it < dayStart(2) } }
                        guideMatches = matcher.matchProgressively(input(guideData.value.values.flatten(), false),
                            null, {}, checkpoint).matches
                        publish(SportsMatcher.Result(quick.matches + guideMatches, quick.summary), quick = true)
                    }
                }
                val matchStarted = System.currentTimeMillis()
                Log.d(TAG, "Matching ${current.size} events against ${channels.size} channels")
                val resolved = mappedChannels.value
                val remaining = if (resolved.isEmpty()) current else current.filterNot { it.id in resolved }
                val result = matcher.matchProgressively(input(remaining, true), focusedEvent.value, { priority ->
                    _matches.update { previous ->
                        keepCurrent(SportsCurrentGuide.mergeMatches(previous, emptyMap(), priority.matches, s))
                    }
                    Log.d(TAG, "Priority guide matching: ${priority.matches.size} events published in ${System.currentTimeMillis() - matchStarted} ms")
                }, checkpoint, beforeRemainingGuide = ::discoverGuideMatches)
                Log.d(TAG, "Fixture matching finished in ${System.currentTimeMillis() - matchStarted} ms")
                publish(SportsMatcher.Result(result.matches + guideMatches, result.summary))
                queueGeminiMatching()
                if (result.summary != lastSummary) {
                    lastSummary = result.summary
                    LiveTvLoadReport.add(result.summary)
                }
            }
            firstMatchingComplete.value = true
        } finally { _matching.value = false }
    }

    // ------------------------------------------------------------------ scores elsewhere in the app

    /** Channel key -> the live game it's showing (sure matches only), for the Live TV info bar. */
    private fun rebuildLiveScores(listings: List<SportsEvent>, channels: Map<String, List<ChannelMatch>>) {
        val now = System.currentTimeMillis()
        val evs = listings.asSequence().filter { it.state == GameState.LIVE }
            .map { SportsEventListings.currentStatus(it, now) }.associateBy { it.id }
        val out = HashMap<String, SportsEvent>()
        val cards = HashMap<String, SportsEvent>()
        for ((id, list) in channels) {
            val ev = evs[id] ?: continue
            if (ev.state != GameState.LIVE) continue
            list.filter { it.sure }.forEach { m ->
                cards.putIfAbsent(m.channel.key, ev)
                if (ev.hasScore) out.putIfAbsent(m.channel.key, ev)
            }
        }
        SportsLive.byChannel.value = out
        SportsLive.cardByChannel.value = cards
    }

    /** A team you follow scored: tell the app (Scoring Alerts). */
    private fun noticeScoring(league: League, before: List<SportsEvent>, after: List<SportsEvent>) {
        if (!settings.value.scoringAlerts) return
        noticeScoreIncreases(league, before, after, follows.value, SportsLive::alert)
    }

    // ------------------------------------------------------------------ teams, details

    private val teamCache = HashMap<String, List<TeamInfo>>()

    /** A league's teams (for Pick Your Teams): saved for a week, then fetched again. */
    // ------------------------------------------------------------------ tables

    private val _standings = MutableStateFlow<Map<String, Standings>>(emptyMap())
    /** League tables looked at (or needed for My Sports' row headers), by league id. */
    val standings: StateFlow<Map<String, Standings>> = _standings.asStateFlow()
    /** Leagues without a table (a cup, golf…): when we found out, so they aren't asked again for a while. */
    private val noTable = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tableLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /** Whether [league] might have a table (it's asked once; one without is left out after that). */
    fun mayHaveTable(league: League): Boolean {
        if (noTable.containsKey(league.id) && System.currentTimeMillis() - (noTable[league.id] ?: 0L) < 12 * HOUR) return false
        if (league.id in CricketAustralia.domesticTables) return true
        if (league.guideOnly) return false
        if (league.id.startsWith("tsdb/")) return false
        if (league.espnPath == null) return false
        if (league.kind == LeagueKind.EVENT) return league.sport == Sport.RACING && league.id in RACING_TABLES
        return league.sport !in setOf(Sport.GOLF, Sport.TENNIS, Sport.FIGHTING, Sport.WRESTLING, Sport.DARTS, Sport.SNOOKER)
    }

    /**
     * Leagues for the Tables page, in My Sports' order: your teams' leagues (and the European
     * club competitions they play in), the leagues you follow and the ones on your top bar.
     */
    fun tableLeagues(f: SportsFollows = follows.value): List<League> {
        val ids = LinkedHashSet<String>()
        for (key in SportsRows.rowKeys(f)) {
            when {
                key.startsWith("t:") -> f.teams.firstOrNull { "t:${it.key}" == key }?.let { t ->
                    ids += t.leagueId
                    SportsCatalog.relatedLeagues(t.leagueId).filter { it in EUROPEAN_TABLES }.forEach { ids += it }
                }
                key.startsWith("l:") -> ids += key.removePrefix("l:")
            }
        }
        return ids.mapNotNull { SportsCatalog.league(it) }.filter { mayHaveTable(it) }
    }

    /**
     * [leagueId]'s table: from memory when it's under an hour old ([force]: fetched again),
     * otherwise from ESPN or the nuvio-data file, with recent form and places moved since the
     * last round. Null when the league has no table (or it can't be had right now).
     */
    suspend fun standings(leagueId: String, force: Boolean = false, caCompetitionId: Int? = null): Standings? = withContext(Dispatchers.IO) {
        val league = SportsCatalog.league(leagueId) ?: return@withContext null
        val domestic = leagueId in CricketAustralia.domesticTables
        val currentSeries = if (domestic) cricketData.value.values.asSequence().flatten()
            .filter { it.leagueId == leagueId && it.caCompetitionId != null }.maxByOrNull { it.startMs }?.caCompetitionId else null
        val series = caCompetitionId ?: currentSeries
        if (domestic && series == null) return@withContext null
        val key = series?.let { "ca-series-$it" } ?: leagueId
        fun publish(table: Standings): Standings {
            _standings.update { existing ->
                val updated = existing + (key to table)
                if (domestic && currentSeries == series) updated + (leagueId to table) else updated
            }
            return table
        }
        val lock = tableLocks.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }
        lock.lock()
        try {
            val now = System.currentTimeMillis()
            _standings.value[key]?.let {
                if (!force && now - it.fetchedAt < Standings.CACHE_DURATION_MS) return@withContext if (domestic) publish(it) else it
            }
            if (series == null && !mayHaveTable(league)) return@withContext null
            if (series != null && !force && now - (noTable[key] ?: 0L) < HOUR) return@withContext null
            val file = File(dir, "table_${safe(key)}.json")
            val raw = sportsCatching {
                if (series != null) cricketAustralia.seriesPage(series)
                else if (leagueId.startsWith("tsdb/")) return@withContext null
                else feeds.standingsRaw(league, Standings.espnUrl(league) ?: return@withContext null)
            }.getOrElse { e ->
                Log.w(TAG, "Table for $leagueId failed: ${describe(e)}")
                // No connection: the last copy (it says how old it is on the page).
                val old = sportsCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()
                val at = old?.substringBefore('\n')?.toLongOrNull() ?: return@withContext _standings.value[key]
                return@withContext (parseTable(league, old!!.substringAfter('\n'), at, series) ?: _standings.value[key])
                    ?.let(::publish)
            }
            var table = parseTable(league, raw, now, series)
            if (table == null) {
                noTable[key] = now
                return@withContext null
            }
            sportsCatching { file.writeText("$now\n$raw") }
            // Form (the last five as squares): ESPN's tables don't have it, so it comes from the last
            // six weeks' results (one request).
            if (table.kind != StandingsKind.RACING && league.sport != Sport.CRICKET && table.source == "ESPN") {
                val recent = known.value.filter { it.leagueId == leagueId }
                val past = sportsCatching {
                    val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
                    SportsFeeds.parseScoreboard(league, feeds.scoreboardRaw(league, fmt.format(now - 42 * DAY), fmt.format(now)))
                }.getOrDefault(emptyList())
                table = Standings.withForm(table, Standings.formFrom((past + recent).distinctBy { it.espnId ?: it.id }, leagueId))
            }
            // Team colours for the rows: the league's team list (kept for a week), else games we know.
            if (table.kind != StandingsKind.RACING && league.sport != Sport.CRICKET) {
                val listed = if (league.espnPath != null) sportsCatching { leagueTeams(league) }.getOrDefault(emptyList()).associateBy { it.id } else emptyMap()
                val fam = SportsCatalog.teamFamily(leagueId)
                val seen = HashMap<String, TeamInfo>()
                if (listed.size < table.groups.sumOf { it.rows.size }) known.value.forEach { ev ->
                    ev.sides.forEach { sd -> if (sd.team.color != null && SportsCatalog.teamFamily(sd.team.leagueId) == fam) seen.putIfAbsent(sd.team.id, sd.team) }
                }
                table = table.copy(groups = table.groups.map { g ->
                    g.copy(rows = g.rows.map { r ->
                        val t = listed[r.id]?.takeIf { it.color != null || it.altColor != null } ?: seen[r.id]
                        if (t == null) r else r.copy(color = t.color, altColor = t.altColor, logo = r.logo ?: t.logo)
                    })
                })
            }
            // Places moved since the last round (remembered on this TV).
            val mem = File(dir, "table_moves_${safe(key)}.json")
            val (moved, save) = Standings.withChanges(table, sportsCatching { mem.takeIf { it.exists() }?.readText() }.getOrNull())
            sportsCatching { mem.writeText(save) }
            publish(moved)
        } finally {
            lock.unlock()
        }
    }

    private fun parseTable(league: League, raw: String, at: Long, series: Int?): Standings? = runCatching {
        if (series != null) CricketAustralia.parseTable(league.id, raw, at)
        else if (league.id.startsWith("tsdb/")) Standings.parseTsdb(league, raw, at) else Standings.parseEspn(league, raw, at)
    }.getOrNull()?.takeIf { s -> s.groups.any { it.rows.isNotEmpty() } }

    /** The tables My Sports' row headers need ("2nd in Premier League"): your teams' own leagues. */
    suspend fun loadTeamTables() {
        val ids = follows.value.teams.map { it.leagueId }.distinct()
        for (id in ids) {
            val l = SportsCatalog.league(id) ?: continue
            if (!mayHaveTable(l)) continue
            sportsCatching { standings(id) }
        }
    }

    /**
     * A team as the app knows it (colours and logo from its league's team list), for a row of a
     * table: so following it from the table is the same as following it anywhere else.
     */
    fun teamFor(leagueId: String, row: StandingsRow): TeamInfo {
        val league = SportsCatalog.league(leagueId)
        val info = league?.let { l -> (synchronized(teamCache) { teamCache[l.id] } ?: cachedTeams(l)).firstOrNull { it.id == row.id } }
            ?: tsdbTeams[leagueId]?.firstOrNull { it.id == row.id }
            ?: known.value.asSequence().flatMap { it.sides.asSequence() }.map { it.team }
                .firstOrNull { it.id == row.id && SportsCatalog.teamFamily(it.leagueId) == SportsCatalog.teamFamily(leagueId) }
        return info?.copy(leagueId = leagueId, logo = info.logo ?: row.logo)
            ?: TeamInfo(leagueId, row.id, row.shortName, row.name, row.abbr, null, null, null, row.logo)
    }

    /**
     * A team's games for its card: results and games to come. A followed team's season is
     * already here; another team's is fetched (and kept for an hour, so its games open).
     */
    suspend fun teamGames(team: TeamInfo): List<SportsEvent> = withContext(Dispatchers.IO) {
        val fam = SportsCatalog.teamFamily(team.leagueId)
        fun mine(ev: SportsEvent) = ev.sides.any { it.team.id == team.id && SportsCatalog.teamFamily(it.team.leagueId) == fam }
        val now = System.currentTimeMillis()
        val league = SportsCatalog.league(team.leagueId)
        val followed = follows.value.teams.any { it.leagueId == team.leagueId && it.teamId == team.id }
        val cur = lookedUp.value[team.key]
        val path = league?.espnPath
        if (!followed && league != null && path != null && (cur == null || now - cur.fetchedAt > HOUR)) {
            val raws = ArrayList<Pair<League, String>>()
            sportsCatching { feeds.teamScheduleRaw(path, team.id, fixtures = false) }.getOrNull()?.let { raws += league to it }
            if (path.startsWith("soccer/") || league.national) {
                sportsCatching { feeds.teamScheduleRaw(path, team.id, fixtures = true) }.getOrNull()?.let { raws += league to it }
            }
            if (raws.isNotEmpty()) {
                val list = mergeSchedule(raws)
                // Only a few teams at a time (the most recent ones).
                lookedUp.update { m -> (m + (team.key to LeagueData(list, now, null))).entries.sortedByDescending { it.value.fetchedAt }.take(6).associate { it.key to it.value } }
            }
        }
        known.value.filter(::mine).distinctBy { dedupeKey(it) }.sortedBy { it.startMs }
    }

    suspend fun teams(league: League): List<TeamInfo> = withContext(Dispatchers.IO) {
        if (league.id == InternationalCricket.LEAGUE_ID) return@withContext InternationalCricket.teams
        val loaded = SportsCompetitions.sources(league.id).filter {
            it.espnPath != null || it.id.startsWith("ca/") || (it.id.startsWith("tsdb/") && it.kind == LeagueKind.TEAMS)
        }.flatMap { sourceTeams(it) }
        SportsCompetitions.teams(league.id, loaded, follows.value)
    }

    private suspend fun sourceTeams(league: League): List<TeamInfo> = withContext(Dispatchers.IO) {
        if (league.id.startsWith("tsdb/")) {
            if (tsdbTeams[league.id] == null) {
                freeCached("teams_${safe(league.id)}", 24 * HOUR) {
                    freeDb.get("search_all_teams.php", "l" to league.name)
                }?.second?.let { tsdbTeams[league.id] = FreeSportsDb.teams(league, it) }
            }
            return@withContext tsdbTeams[league.id].orEmpty()
        }
        // Countries: the same list whichever international competition you open (every country
        // ESPN lists in any of them), so England is there even between tournaments.
        if (league.national) {
            val all = LinkedHashMap<String, TeamInfo>()
            for (l in SportsCatalog.leagues.filter { it.national && it.nationalGroup == league.nationalGroup }) {
                leagueTeams(l).forEach { t -> all.putIfAbsent(t.id, if (l.id == league.id) t else t.copy(leagueId = league.id)) }
            }
            return@withContext all.values.sortedBy { it.fullName.lowercase(Locale.ROOT) }
        }
        leagueTeams(league)
    }

    private suspend fun leagueTeams(league: League): List<TeamInfo> {
        synchronized(teamCache) { teamCache[league.id] }?.let { return it }
        if (league.id.startsWith("ca/")) return cricketData.value.values.flatten()
            .filter { it.leagueId == league.id }.flatMap { it.sides }.map { it.team }.distinctBy { it.id }
        if (league.espnPath == null) return emptyList()
        val file = File(dir, "teams_${safe(league.id)}.json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 7 * DAY
        val raw = (if (fresh) sportsCatching { file.readText() }.getOrNull() else null)
            ?: sportsCatching { feeds.teamsRaw(league).also { sportsCatching { file.writeText(it) } } }.getOrNull()
            ?: sportsCatching { file.readText() }.getOrNull()
            ?: return emptyList()
        val list = sportsCatching { SportsFeeds.parseTeams(league, raw) }.getOrDefault(emptyList())
            .sortedBy { (it.location ?: it.fullName).lowercase(Locale.ROOT) }
        if (list.isNotEmpty()) synchronized(teamCache) { teamCache[league.id] = list }
        return list
    }

    /** A game's summary as last asked: when, the score then, its scoring plays and the rest. */
    private class GameSummary(val at: Long, val sig: String, val extras: GameExtras)
    private class SummarySlot {
        val lock = kotlinx.coroutines.sync.Mutex()
        var cached: GameSummary? = null
    }
    private val summaryCache = object : LinkedHashMap<String, SummarySlot>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SummarySlot>?): Boolean = size > 32
    }

    /**
     * The game's ESPN summary, one request for the latest scoring and everything under it (team
     * stats, leaders, form, the table…). Asked again after 25 seconds while it's on (straight away
     * when the score changes), otherwise after half an hour.
     */
    private suspend fun summaryFor(ev: SportsEvent): GameSummary? = withContext(Dispatchers.IO) {
        val league = SportsCatalog.league(ev.leagueId) ?: return@withContext null
        val id = ev.espnId ?: return@withContext null
        if (league.kind != LeagueKind.TEAMS || league.espnPath == null) return@withContext null
        val slot = synchronized(summaryCache) { summaryCache.getOrPut(ev.id) { SummarySlot() } }
        slot.lock.withLock {
            val now = System.currentTimeMillis()
            fun signature(game: SportsEvent) = "${game.away?.score}-${game.home?.score}-${game.state}"
            val sig = signature(ev)
            val cached = slot.cached
            val awaiting = ev.awaitingUpdate || ev.state == GameState.PRE && ev.startMs <= now
            val ttl = if (ev.state == GameState.LIVE || awaiting) 25_000L else 30 * MINUTE
            if (cached != null && cached.sig == sig && now - cached.at < ttl) return@withLock cached
            val root = sportsCatching { feeds.summaryJson(league, id) }.getOrNull() ?: return@withLock cached
            val score = SportsFeeds.summaryScore(league, ev, root, now)
            if (score != null) leagueData.update { map ->
                val old = map[league.id]
                val games = SportsDaySchedule.freshest(listOf(score) + old?.events.orEmpty())
                map + (league.id to LeagueData(games, old?.fetchedAt ?: 0L, old?.error))
            }
            if (score != null && backgroundAllowed.value && !PlayerSessionTracker.hasOpenTrailer) scoreCache.remember(listOf(score), now)
            val current = score ?: ev
            val plays = if (current.state == GameState.PRE) emptyList() else sportsCatching { SportsFeeds.parseSummary(root) }.getOrDefault(emptyList())
            val extras = sportsCatching { SportsExtras.parse(root, current, league.sport) }.getOrDefault(GameExtras())
            GameSummary(now, signature(current), extras.copy(scoring = plays)).also { slot.cached = it }
        }
    }

    /** The game's scoring plays (touchdowns, goals…), when ESPN has them. */
    suspend fun scoringPlays(ev: SportsEvent): List<ScoringPlay> =
        if (ev.state == GameState.PRE) emptyList() else summaryFor(ev)?.extras?.scoring.orEmpty()

    /** Everything else about the game ESPN has (see [GameExtras]); null when there's nothing to ask. */
    suspend fun gameExtras(ev: SportsEvent): GameExtras? = summaryFor(ev)?.extras

    // ------------------------------------------------------------------ your choices

    fun updateSettings(transform: (SportsSettings) -> SportsSettings) {
        scope.launch { prefs.editSportsSettings { raw -> transform(SportsSettings.fromJson(raw)).toJson() } }
    }

    fun updateFollows(transform: (SportsFollows) -> SportsFollows) {
        scope.launch {
            prefs.editSportsMine { raw ->
                SportsCompetitions.follows(transform(SportsCompetitions.follows(SportsFollows.fromJson(raw)))).toJson()
            }
            kick.value++
        }
    }

    fun toggleTeam(team: TeamInfo) = updateFollows { f ->
        val had = f.followedTeam(team)
        if (had != null) f.copy(teams = f.teams - had)
        // Just the team (its league isn't followed with it: following the NFL is a separate choice).
        else f.copy(teams = f.teams + FollowedTeam(team.leagueId, team.id, team.name, team.abbr, team.color, team.logo), setUp = true)
    }

    /** Moves a row of My Sports up ([by] -1) or down (+1). */
    fun moveRow(key: String, by: Int) = updateFollows { f ->
        val keys = SportsRows.rowKeys(f).toMutableList()
        val i = keys.indexOf(key)
        val j = i + by
        if (i < 0 || j !in keys.indices) f
        else {
            keys.add(j, keys.removeAt(i))
            f.copy(order = keys)
        }
    }

    /** A league's own button on the Sports top bar (and its row under My Teams): on or off. */
    fun togglePin(leagueId: String) = updateFollows { f ->
        val id = SportsCompetitions.canonicalId(leagueId)
        if (id in f.pins) f.copy(pins = f.pins - id, unpinned = f.unpinned + id)
        else f.copy(pins = f.pins + id, unpinned = f.unpinned - id, setUp = true)
    }

    fun toggleLeague(leagueId: String) = updateFollows { f ->
        f.copy(leagues = if (leagueId in f.leagues) f.leagues - leagueId else f.leagues + leagueId, setUp = true)
    }

    fun addWord(word: String) {
        val w = word.trim()
        if (w.length < 3) return
        updateFollows { f -> if (f.words.any { it.equals(w, true) }) f else f.copy(words = f.words + w, setUp = true) }
    }

    fun removeWord(word: String) = updateFollows { f -> f.copy(words = f.words.filterNot { it.equals(word, true) }) }

    fun markSetUp() = updateFollows { it.copy(setUp = true) }

    fun isReminded(ev: SportsEvent): Boolean = follows.value.reminders.any { it.eventId == ev.id }

    fun toggleReminder(ev: SportsEvent) = updateFollows { f ->
        if (f.reminders.any { it.eventId == ev.id }) f.copy(reminders = f.reminders.filterNot { it.eventId == ev.id })
        else f.copy(reminders = (f.reminders.filter { it.startMs > System.currentTimeMillis() - 3 * HOUR } + SportsReminder(ev.id, ev.title, ev.startMs)))
    }

    /** This game's reminder: switch to it by itself, or ask (sets a reminder if there wasn't one). */
    fun setAutoSwitch(ev: SportsEvent, on: Boolean) = updateFollows { f ->
        val has = f.reminders.any { it.eventId == ev.id }
        f.copy(reminders = if (has) f.reminders.map { if (it.eventId == ev.id) it.copy(autoSwitch = on) else it }
            else f.reminders + SportsReminder(ev.id, ev.title, ev.startMs, on))
    }

    /** Whether [ev]'s reminder switches by itself: its own choice, else the setting. */
    fun switchesFor(ev: SportsEvent): Boolean =
        follows.value.reminders.firstOrNull { it.eventId == ev.id }?.autoSwitch ?: settings.value.autoSwitch

    fun dropReminder(eventId: String) = updateFollows { f -> f.copy(reminders = f.reminders.filterNot { it.eventId == eventId }) }

    /**
     * "This is the right channel" for [ev]. With [forNetworks], also for every game the same
     * network has from now on (FOX on your FOX 4K channel, say).
     */
    fun pickChannel(ev: SportsEvent, channelKey: String, forNetworks: Boolean, forTeam: TeamInfo? = null, forLeague: Boolean = false) = updateSettings { s ->
        val keep = s.eventChannels.filterValues { v -> (v.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis() - 3 * DAY }
        s.copy(
            eventChannels = keep + (ev.id to "$channelKey|${ev.startMs}"),
            networkChannels = if (forNetworks) s.networkChannels + ev.broadcasts.associate { SportsMatcher.networkKey(it) to channelKey } else s.networkChannels,
            teamChannels = if (forTeam != null) s.teamChannels + (teamChannelKey(ev.leagueId, forTeam.id) to channelKey) else s.teamChannels,
            leagueChannels = if (forLeague) s.leagueChannels + (ev.leagueId to channelKey) else s.leagueChannels,
            blocked = s.blocked - "${ev.id}|$channelKey"
        )
    }.also {
        // Show it on the game straight away (the next channel search keeps it there), and
        // search again now rather than waiting for the guide to finish loading.
        channelStore.displayChannels.value.firstOrNull { it.key == channelKey }?.let { ch ->
            val mine = ChannelMatch(ch, 200, "Your pick", null, SportsMatcher.nameQuality(ch.name), false)
            _matches.value = _matches.value + (ev.id to (listOf(mine) + _matches.value[ev.id].orEmpty().filter { it.channel.key != channelKey }))
        }
        pickPending = true
        matchKick.value++
    }

    /** "Not this channel" for [ev] (and it stops being used for its network). */
    fun blockChannel(ev: SportsEvent, channelKey: String) = updateSettings { s ->
        s.copy(
            blocked = (s.blocked + "${ev.id}|$channelKey").toList().takeLast(400).toSet(),
            eventChannels = s.eventChannels.filterNot { (id, v) -> id == ev.id && v.substringBeforeLast('|') == channelKey },
            networkChannels = s.networkChannels.filterNot { (n, key) -> key == channelKey && ev.broadcasts.any { SportsMatcher.networkKey(it) == n } },
            teamChannels = s.teamChannels.filterNot { (t, key) -> key == channelKey && ev.sides.any { teamChannelKey(ev.leagueId, it.team.id) == t } },
            leagueChannels = s.leagueChannels.filterNot { (l, key) -> key == channelKey && l == ev.leagueId }
        )
    }.also {
        _matches.value[ev.id]?.let { l -> _matches.value = _matches.value + (ev.id to l.filter { it.channel.key != channelKey }) }
        pickPending = true
        matchKick.value++
    }

    fun clearFixes() = updateSettings { it.copy(networkChannels = emptyMap(), eventChannels = emptyMap(), blocked = emptySet(), teamChannels = emptyMap(), leagueChannels = emptyMap()) }

    /** The channel to tune for a reminder or "watch now": the best match, if any. */
    fun bestChannel(eventId: String): ChannelMatch? = matches.value[eventId]?.firstOrNull()

    val channelsForPicker: StateFlow<List<LiveChannel>> = channelStore.displayChannels

    // ------------------------------------------------------------------ days

    fun dayStart(offset: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, offset)
    }.timeInMillis

    /** ESPN groups games by US Eastern days: yesterday to tomorrow there covers the page's three days. */
    private fun espnRange(now: Long): Pair<String, String> {
        val f = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        return f.format(java.util.Date(now - DAY)) to f.format(java.util.Date(now + DAY))
    }

    /** The ESPN (US Eastern) dates for yesterday, today and tomorrow. */
    private fun espnDays(now: Long): List<String> {
        val f = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        return listOf(now - DAY, now, now + DAY).map { f.format(java.util.Date(it)) }
    }

    private fun safe(id: String) = id.replace(Regex("[^a-zA-Z0-9]+"), "_")

    companion object {
        private const val TAG = "Sports"
        /** Racing series with a drivers' table on ESPN. */
        private val RACING_TABLES = setOf("racing/f1", "racing/nascar-premier", "racing/nascar-secondary", "racing/nascar-truck", "racing/irl")
        /** Club competitions with a table of their own (the league phase), shown with your team's league. */
        private val EUROPEAN_TABLES = setOf("soccer/uefa.champions", "soccer/uefa.europa", "soccer/uefa.europa.conf")
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
        /** The page's days run from this many days back to [DAYS_AHEAD] ahead. */
        const val DAYS_AHEAD = 7
        const val DAYS_BACK = 7
        /** Between saved answers when a league was asked one day at a time. */
        private const val RAW_SEP = "\n\u0001\n"
    }
}

/** A team you follow just scored (shown for a few seconds wherever you are). */
data class SportsAlert(val event: SportsEvent, val team: TeamInfo, val league: League, val id: Long = System.nanoTime())

internal fun noticeScoreIncreases(league: League, before: List<SportsEvent>, after: List<SportsEvent>,
    follows: SportsFollows, notify: (SportsAlert) -> Unit) {
    val old = before.associateBy { it.id }
    for (event in after) {
        if (event.state != GameState.LIVE || !event.hasScore) continue
        val previous = old[event.id]?.takeIf { it.hasScore } ?: continue
        for (side in event.sides) {
            if (!follows.followsTeam(side.team) && league.id !in follows.leagues) continue
            val was = previous.sides.firstOrNull { it.team.id == side.team.id }?.score?.toDoubleOrNull() ?: continue
            val score = side.score?.toDoubleOrNull() ?: continue
            if (score > was) notify(SportsAlert(event, side.team, league))
        }
    }
}

/** Sports data the rest of the app shows: scores on Live TV's info bar, scoring alerts. */
object SportsLive {
    val byChannel = MutableStateFlow<Map<String, SportsEvent>>(emptyMap())
    /** Channel key -> the live game on it (with or without a score), for the card on the info panel. */
    val cardByChannel = MutableStateFlow<Map<String, SportsEvent>>(emptyMap())
    val alerts = MutableStateFlow<SportsAlert?>(null)
    fun alert(a: SportsAlert) { alerts.value = a }
}
