package com.nuvio.tv.livetv.sports

internal data class SportsPageRequest(val day: Int, val chip: String?, val openId: String?)

internal data class SportsPageFilters(
    val settings: SportsSettings,
    val follows: SportsFollows,
    val active: Set<String>,
    val followedSports: List<Sport>,
    val localSports: List<Sport> = emptyList(),
    val hasMappingSource: Boolean = false
) {
    fun showLocals(saved: String?) = hasMappingSource && (localSports.isNotEmpty() || saved?.startsWith(CHIP_LOCALS) == true)

    fun chip(saved: String?): String {
        val default = defaultSportsChip(follows)
        if (saved == null || saved == CHIP_LIVE || saved.startsWith(CHIP_LEAGUE)) return default
        if (saved.startsWith(CHIP_LOCALS) && !hasMappingSource) return default
        if (saved.startsWith(CHIP_SPORT) && followedSports.none { CHIP_SPORT + it.name == saved }) return default
        return if (Sport.entries.any { it.name == saved }) default else saved
    }
}

private fun defaultSportsChip(follows: SportsFollows) = if (follows.isEmpty) CHIP_ALL else CHIP_MINE

internal fun SportsPageFilters?.displayChip(saved: String?, follows: SportsFollows): String =
    this?.chip(saved) ?: saved?.takeUnless { it.startsWith(CHIP_LOCALS) } ?: defaultSportsChip(follows)

/** The displayed game state depends on the event feeds and clock, never on channel-match progress. */
internal class SportsDisplayFeed(rawEvents: List<SportsEvent>, rawKnown: List<SportsEvent>, val now: Long) {
    val events = SportsEventListings.display(rawEvents, now)
    val known = if (rawKnown === rawEvents) events else SportsEventListings.display(rawKnown, now)
    val cricket by lazy { CurrentCricketBroadcasts(known, now) }

    private data class DayFixtures(val start: Long, val end: Long, val events: List<SportsEvent>)
    private var lastDay: DayFixtures? = null

    // A channel match can change visibility, but it cannot change the fixture schedule.
    @Synchronized
    fun scheduledBetween(start: Long, end: Long): List<SportsEvent> {
        lastDay?.let { if (it.start == start && it.end == end) return it.events }
        return SportsEventListings.allEvents(known, start, end, now).also {
            lastDay = DayFixtures(start, end, it)
        }
    }
}

internal class SportsPageLists(
    val request: SportsPageRequest,
    val filters: SportsPageFilters,
    val events: List<SportsEvent>,
    val known: List<SportsEvent>,
    val matches: Map<String, List<ChannelMatch>>,
    val dayEvents: List<SportsEvent>,
    val shown: List<SportsEvent>,
    val liveCount: Int,
    val entryIndex: Int,
    val timelineReady: Boolean,
    val teams: MyTeamsPage?,
    val opened: SportsEvent?,
    val playing: SportsEvent?,
    val playingKey: String?,
    val fixtureByAiring: Map<String, SportsEvent> = emptyMap()
) {
    val localSports get() = filters.localSports
    // A live score can arrive after playlist matching. An untouched list can still follow it.
    val entrySettled get() = timelineReady && (request.day != 0 || shown.getOrNull(entryIndex)?.let {
        it.state == GameState.LIVE && !it.awaitingUpdate
    } == true)

    companion object {
        fun build(request: SportsPageRequest, filters: SportsPageFilters,
            feed: SportsDisplayFeed, rawMatches: Map<String, List<ChannelMatch>>,
            start: Long, end: Long, hasChannels: Boolean, matched: Boolean, playingKey: String?, scheduleLoaded: Boolean = true): SportsPageLists {
            val events = feed.events
            val known = feed.known
            val now = feed.now
            val (settings, follows, active, sports) = filters
            val chip = filters.chip(request.chip)
            val mine = followsForPage(follows)
            val coverage = feed.cricket.resolve(rawMatches, settings)
            val matches = coverage.channels
            val fixtures = feed.scheduledBetween(start, end)
                .filter { (chip != CHIP_ALL || it.localRegion == null) && (it.leagueId in active || mine(it)) }
            val dayEvents = SportsEventListings.onMyChannels(fixtures, matches, settings.onlyOnMyChannels && hasChannels, matched, now, mine)
            val shown = if (chip.startsWith(CHIP_LOCALS)) dayEvents.filter { ev ->
                ev.leagueId !in settings.hiddenLeagues && ev.localRegion != null && (chip == CHIP_LOCALS || chip == CHIP_LOCAL_SPORT + (SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER).name)
            } else if (chip == CHIP_TV_NOW) SportsCurrentGuide.withFixtures(SportsEventListings.tvNow(events, now),
                SportsCurrentGuide.fixtures(events).filter { it.leagueId in active }, matches, now).filter { it.leagueId in active }
                else dayEvents
            val sport = sports.firstOrNull { CHIP_SPORT + it.name == chip }
            val teams = if (chip == CHIP_MINE || sport != null) SportsRows.build(known, follows, now, sport, coverage.fixtureByAiring, mine) else null
            val opened = request.openId?.let { id -> known.firstOrNull { it.id == id } }?.let { event ->
                if (event.source == EventSource.GUIDE)
                    SportsCurrentGuide.withFixtures(listOf(event), SportsCurrentGuide.fixtures(known), matches, now).single()
                else event
            }
            val playing = if (playingKey == null) null else events.asSequence()
                .filter { event -> matches[event.id]?.any { it.channel.key == playingKey } == true }
                .minByOrNull { if (it.state == GameState.LIVE) 0 else if (it.state == GameState.PRE) 1 else 2 }
            val ready = scheduleLoaded && (!hasChannels || matched)
            return SportsPageLists(request, filters, events, known, matches, dayEvents, shown,
                dayEvents.count { it.state == GameState.LIVE && it.localRegion == null },
                SportsEventListings.entryIndex(shown, now, ready, today = request.day == 0), ready, teams, opened, playing, playingKey,
                coverage.fixtureByAiring)
        }
    }
}
