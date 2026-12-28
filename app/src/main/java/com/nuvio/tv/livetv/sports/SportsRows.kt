package com.nuvio.tv.livetv.sports

/**
 * My Teams as rows: what's on now and next across everything you follow, then a row per team
 * (and country) you follow, a row per league on your top bar, a row per whole league or sport you
 * follow, and one per name you follow. Each row runs left to right in date order, opening on the
 * game that's on or next (results are to the left of it).
 */
internal class SportsRow(
    val key: String,
    val title: String,
    val kind: Kind,
    /** For a team row: whose it is. */
    val team: FollowedTeam? = null,
    /** For a league row. */
    val league: League? = null,
    val events: List<SportsEvent>,
    /** Where the row opens: the first game that isn't over. */
    val startIndex: Int = 0
) {
    enum class Kind { UPCOMING, LOCALS, ON_AIR, TEAM, LEAGUE, WORD }
}

/** [heroes]: the big card's games (on now first, then the next ones); left and right go through them. */
internal class MyTeamsPage(val heroes: List<SportsEvent>, val rows: List<SportsRow>)

internal fun SportsRow.focusKey(index: Int): String? = events.getOrNull(index)?.let { "$key|${it.id}" }

internal data class SportsRowSelection(val rowKey: String?, val eventId: String)

/** Kept outside the lazy rows so scrolling one off screen or opening a game doesn't lose its place. */
internal class SportsRowCursor {
    private val events = mutableMapOf<String, String>()
    var rowKey: String? = null
        private set
    var heroId: String? = null
    var openedFrom: SportsRowSelection? = null

    fun select(row: SportsRow, eventId: String) {
        rowKey = row.key
        events[row.key] = eventId
    }

    fun selectHero() { rowKey = null }

    fun index(row: SportsRow): Int {
        val id = events[row.key]
        return row.events.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: row.startIndex
    }

    fun adjacent(rows: List<SportsRow>, from: Int, step: Int): Int? {
        var i = from + step
        while (i in rows.indices) {
            if (rows[i].events.isNotEmpty()) return i
            i += step
        }
        return null
    }
}

/** Layout indices can still describe the previous row while fresh fixtures are being composed. */
internal fun SportsRow.restoreFocusKey(visibleIndices: List<Int>, lastEventId: String?): String? {
    val visible = visibleIndices.filter { it in events.indices }
    val previous = lastEventId?.let { id -> events.indexOfFirst { it.id == id } }?.takeIf { it in visible }
    val index = previous ?: startIndex.takeIf { it in visible } ?: visible.firstOrNull()
    return index?.let(::focusKey)
}

internal object SportsRows {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    /** Results kept at the start of a team's row. */
    private const val RESULTS = 5

    private enum class Category(val label: String, val suffix: String) {
        LIVE("Live", ""), LOCALS("Locals", "|locals"), SHOWS("Shows", "|shows")
    }

    private fun category(event: SportsEvent) = when {
        event.localRegion != null -> Category.LOCALS
        event.source == EventSource.GUIDE -> Category.SHOWS
        else -> Category.LIVE
    }

    /** Overnight and weather breaks belong ahead in a cricket timeline until the match ends. */
    private fun ongoingCricket(ev: SportsEvent, now: Long): Boolean = ev.isPausedOngoingCricket(now)

    private fun updatingCurrent(ev: SportsEvent, now: Long): Boolean = ev.awaitingUpdate &&
        now < (ev.endMs ?: (ev.startMs + (SportsCatalog.league(ev.leagueId)?.minutes ?: 180) * 60_000L))

    /** The keys of My Sports' rows (not Live & Upcoming), in your order (see [SportsFollows.order]). */
    fun rowKeys(f: SportsFollows): List<String> {
        val consolidated = SportsCompetitions.follows(f)
        if (consolidated != f) return rowKeys(consolidated)
        val all = LinkedHashSet<String>()
        f.teams.forEach { all += "t:${it.key}" }
        (f.pins + f.leagues).forEach { all += "l:$it" }
        f.words.forEach { all += "w:$it" }
        val placed = f.order.filter { it in all }
        return placed + all.filter { it !in placed }
    }

    /** Sports you follow something in (a team, a whole league, a league on the top bar). */
    @JvmOverloads
    fun followedSports(follows: SportsFollows, order: List<Sport>, saved: Map<String, League> = emptyMap()): List<Sport> {
        val ids = follows.teams.map { it.leagueId } + follows.leagues + follows.pins
        val sports = ids.mapNotNull { id ->
            if (id == InternationalCricket.LEAGUE_ID) Sport.CRICKET else (SportsCatalog.league(id) ?: saved[id])?.sport
        }.toSet()
        return sports.sortedBy { s -> order.indexOf(s).let { if (it < 0) 99 else it } }
    }

    /**
     * The rows; with [sport], only that sport's: its teams, its leagues and its games ("Football"
     * from the top bar shows Arsenal, England and the Premier League, not the NFL).
     */
    fun build(known: List<SportsEvent>, follows: SportsFollows, now: Long, sport: Sport? = null,
        fixtureByAiring: Map<String, SportsEvent> = emptyMap(), isMine: (SportsEvent) -> Boolean): MyTeamsPage {
        val consolidated = SportsCompetitions.follows(follows)
        if (consolidated != follows) return build(known, consolidated, now, sport, fixtureByAiring, isMine)
        if (sport != null) {
            fun of(id: String) = SportsCatalog.league(id)?.sport == sport
            val f = follows.copy(
                teams = follows.teams.filter { of(it.leagueId) },
                leagues = follows.leagues.filter { of(it) }.toSet(),
                pins = follows.pins.filter { of(it) },
                words = emptyList()
            )
            return build(known.filter { of(it.leagueId) }, f, now, null, fixtureByAiring, isMine)
        }
        // Apply follows to the original airing first (including keyword follows and saved reminders).
        fun List<SportsEvent>.asFixtures(): List<SportsEvent> = if (fixtureByAiring.isEmpty()) this else
            map { fixtureByAiring[it.id] ?: it }.distinctBy { it.id }
        val rows = ArrayList<SportsRow>()

        // ---- Live & Upcoming: everything you follow, on now or in the next week
        val soon = known.filter(isMine).asFixtures().filter { ev ->
            updatingCurrent(ev, now) || ev.state == GameState.LIVE || ongoingCricket(ev, now) ||
                (ev.state == GameState.PRE && ev.startMs in (now - 3 * HOUR)..(now + 8 * DAY))
        }.sortedWith(compareBy<SportsEvent> { if (it.state == GameState.LIVE) 0 else 1 }.thenBy { it.startMs })
        val upcoming = soon.groupBy(::category)
        val fixtures = upcoming[Category.LIVE].orEmpty()
        if (fixtures.isNotEmpty()) rows += SportsRow("up", "Live", SportsRow.Kind.UPCOMING, events = fixtures)
        upcoming[Category.LOCALS]?.let { rows += SportsRow("locals", "Locals", SportsRow.Kind.LOCALS, events = it) }
        upcoming[Category.SHOWS]?.let { rows += SportsRow("onair", "Shows", SportsRow.Kind.ON_AIR, events = it.take(24)) }
        val sections = mutableMapOf<String, List<SportsRow>>()

        // ---- a row per team or country
        for (t in follows.teams) {
            val games = known.filter(t::playsIn).asFixtures()
            sections["t:${t.key}"] = timeline("t:${t.key}", t.name, SportsRow.Kind.TEAM, games, now, team = t)
        }

        // ---- a row per top-bar league, then whole leagues and sports you follow
        val leagueIds = LinkedHashSet<String>().apply { addAll(follows.pins); addAll(follows.leagues) }
        for (id in leagueIds) {
            val l = SportsCatalog.league(id) ?: continue
            // The category relation is identical for every game from the same competition.
            val included = HashMap<String, Boolean>()
            val all = known.filter { event ->
                included.getOrPut(event.leagueId) { SportsTaxonomy.includesLeague(id, event.leagueId) }
            }.asFixtures()
            // This week (with the last two days' results); a league between rounds: its next games.
            // The last couple of days' results, then every game ahead we have (up to five weeks;
            // capped so a busy league like MLB stays a row you can get through).
            val recent = all.filter { it.startMs >= now - 2 * DAY && (it.state == GameState.POST || it.state == GameState.OFF) && !ongoingCricket(it, now) }
            val ahead = all.filter { updatingCurrent(it, now) || it.state == GameState.LIVE || ongoingCricket(it, now) || ((it.state == GameState.PRE || it.state == GameState.OFF) && it.startMs >= now - 3 * HOUR) }
                .sortedBy { it.startMs }
            val games = recent + ahead.groupBy(::category).values.flatMap { it.take(60) }
            if (games.isEmpty()) continue
            sections["l:$id"] = timeline("l:$id", l.name, SportsRow.Kind.LEAGUE, games.distinctBy { it.id }, now, league = l, results = 8)
        }

        // ---- names you follow
        for (w in follows.words) {
            val games = known.filter { it.word.equals(w, ignoreCase = true) }.asFixtures()
            if (games.isEmpty()) continue
            sections["w:$w"] = timeline("w:$w", "“$w”", SportsRow.Kind.WORD, games, now)
        }

        // The big card: games and events at a set time (not a week-long tournament).
        val heroes = fixtures.filter { it.hasTime && (updatingCurrent(it, now) || it.state == GameState.LIVE || ongoingCricket(it, now) || (it.state == GameState.PRE && it.startMs >= now - HOUR)) }.take(8)
        // Your order (Arrange My Sports); Live & Upcoming always first.
        rowKeys(follows).forEach { rows += sections[it].orEmpty() }
        return MyTeamsPage(heroes, rows)
    }

    /** Games in date order: the last few results, then what's on and what's next. */
    private fun timeline(
        key: String, title: String, kind: SportsRow.Kind, games: List<SportsEvent>, now: Long,
        team: FollowedTeam? = null, league: League? = null, results: Int = RESULTS
    ): List<SportsRow> {
        val groups = games.groupBy(::category)
        if (groups.isEmpty()) return listOf(SportsRow(key, title, kind, team, league, emptyList()))
        return Category.entries.mapNotNull { category ->
            val events = groups[category] ?: return@mapNotNull null
            val (done, ahead) = events.sortedBy { it.startMs }.partition {
                it.state == GameState.POST || (it.state == GameState.OFF && it.startMs < now && !ongoingCricket(it, now))
            }
            val past = done.takeLast(results)
            val start = if (ahead.isEmpty()) (past.size - 1).coerceAtLeast(0) else past.size
            SportsRow(key + category.suffix, "$title · ${category.label}", kind, team, league, past + ahead, start)
        }
    }
}
