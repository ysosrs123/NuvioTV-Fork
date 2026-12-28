package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.calendar.CalendarTestMatches
import com.nuvio.tv.livetv.calendar.calendarDay
import com.nuvio.tv.livetv.model.EpgProgram
import java.time.ZoneId

/** Resolve current guide cards to the scored fixture without changing TV Now's airing IDs or timings. */
internal class CurrentCricketBroadcasts(known: List<SportsEvent>, private val now: Long) {
    private val fixtures = SportsCurrentGuide.fixtures(known).filter { SportsCatalog.league(it.leagueId)?.sport == Sport.CRICKET }
    private val airings = if (fixtures.isEmpty()) emptyList() else known.filter {
        it.source == EventSource.GUIDE && SportsCatalog.league(it.leagueId)?.sport == Sport.CRICKET &&
            it.guideHits.any { (_, p) -> now in p.startMs until p.stopMs } && !it.isReplay
    }
    private val bigBash = if (airings.isEmpty()) emptyMap() else BigBashBroadcasts(known, now).resolve(airings)
    private val scheduled = sessionMatches() + bigBash

    private fun sessionMatches(): Map<String, SportsEvent> {
        if (airings.isEmpty()) return emptyMap()
        val zone = ZoneId.systemDefault()
        val tests = CalendarTestMatches.Fixtures(fixtures, zone) { SportsCatalog.league(it.leagueId) }
        // Use the full programme descriptions, including providers that put both teams below the title.
        val named = mutableMapOf<Pair<String, EpgProgram>, SportsEvent>()
        val slots = mutableMapOf<Pair<String, EpgProgram>, SportsEvent>()
        for (air in airings) {
            for (hit in air.guideHits) {
                val p = hit.second
                val key = air.leagueId to p
                if (key in slots || now !in p.startMs until p.stopMs ||
                    !SportsEventListings.liveCompetition(p, requireLiveLabel = false)) continue
                val slot = air.copy(title = p.title, subtitle = p.description, startMs = p.startMs,
                    away = null, home = null, guideHits = listOf(hit))
                slots[key] = slot
                tests.named(slot, SportsCatalog.league(air.leagueId))?.takeIf { tests.liveSession(p, it) }
                    ?.let { named[key] = it }
            }
        }
        val corroborated = named.entries.groupBy { it.key.second.startMs.calendarDay(zone) }
            .mapValues { (_, rows) -> rows.mapTo(HashSet()) { it.value.id } }
        val owners = slots.mapValues { (key, slot) ->
            val p = key.second
            named[key] ?: tests.unnamed(slot, SportsCatalog.league(key.first),
                corroborated[p.startMs.calendarDay(zone)].orEmpty())?.takeIf { tests.liveSession(p, it) }
        }
        return buildMap {
            for (air in airings) {
                val first = owners[air.leagueId to air.guideHits.first().second] ?: continue
                if (air.guideHits.all { owners[air.leagueId to it.second]?.id == first.id }) put(air.id, first)
            }
        }
    }

    class Coverage(val fixtureByAiring: Map<String, SportsEvent>, val channels: Map<String, List<ChannelMatch>>)

    fun resolve(matches: Map<String, List<ChannelMatch>>, settings: SportsSettings): Coverage {
        if (airings.isEmpty()) return Coverage(emptyMap(), matches)
        val confirmed = SportsCurrentGuide.confirmedFixtures(airings, fixtures, matches, now)
        val linked = mutableMapOf<String, SportsEvent>()
        val additions = mutableMapOf<String, MutableMap<String, ChannelMatch>>()
        for (air in airings) {
            val fixture = bigBash[air.id] ?: confirmed[air.id] ?: scheduled[air.id] ?: continue
            val current = matches[fixture.id].orEmpty()
            if (current.any { it.mapped }) { linked[air.id] = fixture; continue }
            // One grouped EPG card can contain simultaneous broadcasts of different Tests.
            // A detail-card match on one channel alone cannot assign the other channels to it.
            if (scheduled[air.id]?.id != fixture.id && !air.guideHits.all { (key, p) ->
                    current.any { it.sure && it.channel.key == key && it.program == p }
                }) continue
            val guide = matches[air.id].orEmpty().filter { m ->
                m.sure && m.program != null && (m.channel.key to m.program) in air.guideHits &&
                    "${fixture.id}|${m.channel.key}" !in settings.blocked
            }
            if (air.id !in bigBash && guide.isEmpty() && current.none { it.sure && (it.channel.key to it.program) in air.guideHits }) continue
            linked[air.id] = fixture
            for (match in guide) {
                // The fixture owns picks and ranking. A guide card's manual pick must not become a fixture pick.
                val existing = current.firstOrNull { it.channel.key == match.channel.key }
                if (existing != null && existing.program == match.program && existing.sure) continue
                val byChannel = additions.getOrPut(fixture.id) { mutableMapOf() }
                byChannel[match.channel.key] = if (existing != null && existing.score >= 100)
                    existing.copy(program = match.program) else match.copy(score = minOf(100, match.score))
            }
        }
        if (additions.isEmpty()) return Coverage(linked, matches)
        val rank = SportsMatcher.preferenceRank(settings)
        val updated = matches.toMutableMap()
        for ((id, additionsByChannel) in additions) {
            val byChannel = matches[id].orEmpty().associateBy { it.channel.key } + additionsByChannel
            updated[id] = SportsMatcher.sortMatches(byChannel.values.toList(), settings.bestChannelFirst, rank)
        }
        return Coverage(linked, updated)
    }
}
