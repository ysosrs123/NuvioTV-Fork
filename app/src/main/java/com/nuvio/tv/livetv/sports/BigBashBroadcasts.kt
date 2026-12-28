package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram

/** Match current Big Bash guide listings to a single scheduled game in the same competition. */
internal class BigBashBroadcasts(fixtures: List<SportsEvent>, private val now: Long) {
    private data class Game(val event: SportsEvent, val teams: Set<String>)

    private val games = fixtures.asSequence().filter {
        it.hasTime && it.sides.size == 2 && (it.state == GameState.LIVE ||
            it.state == GameState.PRE && it.startMs in now..(now + 60 * MINUTE))
    }
        .mapNotNull { event ->
            val league = competition(event.leagueId) ?: return@mapNotNull null
            val teams = event.sides.mapNotNull { club.find(SportsTaxonomy.normalize(it.team.fullName))?.value }.toSet()
            if (teams.size == 2) league to Game(event, teams) else null
        }.groupBy({ it.first }, { it.second })

    fun resolve(airings: List<SportsEvent>): Map<String, SportsEvent> {
        if (games.isEmpty()) return emptyMap()
        val listings = airings.filter { competition(it.leagueId)?.let(games::containsKey) == true }
            .flatMap { air -> air.guideHits.map { (air.leagueId to it.second) } }.distinct()
        val owners = mutableMapOf<Pair<String, EpgProgram>, SportsEvent>()
        val unnamed = mutableMapOf<Pair<String, EpgProgram>, SportsEvent>()
        for (key in listings) {
            val (league, program) = key
            if (now !in program.startMs until program.stopMs) continue
            val division = competition(league) ?: continue
            val title = SportsTaxonomy.normalize(program.title)
            val description = SportsTaxonomy.normalize(program.description.orEmpty())
            val women = womenLabel.containsMatchIn(title) || womenLabel.containsMatchIn(description)
            if (women && division == BBL) continue
            val generic = (if (division == WBBL) genericWomen else genericMen).matches(title)
            val evidence = if (generic) program.copy(title = if (division == WBBL) "Women's Big Bash League" else "Big Bash League") else program
            if (!SportsEventListings.liveCompetition(evidence, requireLiveLabel = false)) continue
            val named = pairings(title).ifEmpty { pairings(description) }
            val candidates = games.getValue(division).filter { (game, teams) ->
                program.startMs in (game.startMs - 60 * MINUTE)..(game.startMs + 45 * MINUTE) &&
                    program.stopMs > game.startMs && (named.isEmpty() || named.singleOrNull() == teams)
            }
            val match = candidates.singleOrNull()?.event?.takeIf { it.state == GameState.LIVE } ?: continue
            if (named.isNotEmpty()) owners[key] = match
            else if (generic && !club.containsMatchIn(description)) unnamed[key] = match
        }
        // A league-only name needs independent evidence of the actual matchup in this time slot.
        val corroborated = owners.values.mapTo(HashSet()) { it.id }
        owners.putAll(unnamed.filterValues { it.id in corroborated })
        return buildMap {
            for (air in airings) {
                val owner = air.guideHits.map { owners[air.leagueId to it.second] }.distinct().singleOrNull()
                if (owner != null) put(air.id, owner)
            }
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val BBL = "taxonomy/cricket.franchise-t20-leagues.bbl"
        const val WBBL = "taxonomy/cricket.franchise-t20-leagues.wbbl"

        fun competition(league: String): String? = when {
            league == "tsdb/4461" || SportsCompetitions.same(league, BBL) -> BBL
            SportsCompetitions.same(league, WBBL) -> WBBL
            else -> null
        }

        val nicknames = "strikers|heat|hurricanes|renegades|stars|scorchers|sixers|thunder"
        val club = Regex("\\b(?:$nicknames)\\b")
        val team = "(?:(?:adelaide|brisbane|hobart|melbourne|perth|sydney) )?($nicknames)"
        val pairing = Regex("\\b$team (?:v|vs|versus|and|against|face|faces|take on|takes on) (?:the )?$team\\b")
        val womenLabel = Regex("\\b(?:wbbl|women s big bash|womens big bash|women s bbl)\\b")
        val genericMen = Regex("(?:live )?(?:(?:australian |kfc )?big bash(?: league)?(?: cricket)?|bbl)(?: live)?")
        val genericWomen = Regex("(?:live )?(?:(?:women s |womens )big bash(?: league)?(?: cricket)?|wbbl(?: cricket)?)(?: live)?")

        fun pairings(text: String): Set<Set<String>> = pairing.findAll(text).map { match ->
            setOf(match.groupValues[1], match.groupValues[2])
        }.toSet()
    }
}
