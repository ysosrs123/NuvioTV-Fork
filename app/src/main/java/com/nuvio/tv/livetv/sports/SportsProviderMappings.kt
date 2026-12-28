package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource
import kotlin.math.abs
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val HOUR_MS = 3_600_000L
internal const val MAPPING_MINUTE = 60_000L
internal const val FREE_HOST = "free.austreams.online"
private const val PRIMARY_HOST = "ausmate.online"

internal data class MappingSource(val host: String, val user: String?, val password: String?) {
    companion object {
        fun from(source: PlaylistSource): MappingSource? {
            if (!source.liveEnabled || source.isStalker) return null
            val url = source.resolvedUrl().toHttpUrlOrNull() ?: return null
            val host = url.host.trimEnd('.')
            if (listOf("ausmate.online", "austreams.online").none { host == it || host.endsWith("." + it) }) return null
            return MappingSource(host, url.queryParameter("username"), url.queryParameter("password"))
        }
    }
}

internal data class MappingStream(val host: String, val id: Long)
internal data class MappingLink(val stream: MappingStream, val score: Int, val type: Int, val start: Long, val end: Long)
internal data class MappingRecord(val event: SportsEvent, val visible: Boolean, val links: List<MappingLink>)
internal class MappingBase(val at: Long, val leagues: Map<String, League>, val records: Map<String, MappingRecord>) {
    val hasLiveEvents = records.values.any { it.visible && it.event.state == GameState.LIVE }
    private data class AliasKey(val id: String, val league: String, val start: Long, val home: String, val away: String)
    private val aliases = com.nuvio.tv.livetv.data.boundedCache<AliasKey, String>(8192)
    private val bySlot = records.values.filter { it.event.sides.size == 2 }.groupBy { it.event.startMs / HOUR_MS }

    private val assignments = records.values.flatMap { record -> record.links.map { link -> link.stream to (record to link) } }
        .groupBy({ it.first }, { it.second })
    private val freeAssignments = assignments.filterKeys { it.host == FREE_HOST }

    fun needsAvailability(inventory: MappingInventory, now: Long): Boolean = freeAssignments.any { (stream, entries) ->
        stream in inventory.channels && entries.any { (record, link) ->
            record.event.state != GameState.POST && (link.score >= 90 || link.type == 1 && link.score >= 86) && now in link.start until record.end(link, this)
        }
    }

    fun exclusive(record: MappingRecord, link: MappingLink, at: Long): Boolean =
        assignments[link.stream].orEmpty().none { (other, allocation) -> other !== record &&
            allocation.start != 0L && at in allocation.start until other.end(allocation, this) }

    fun fresh(now: Long) = now - at in -2 * MAPPING_MINUTE..2 * HOUR_MS

    /** Unique scoped IDs cover provider Events and sessions too. Other fixtures require two participants. */
    fun record(event: SportsEvent): MappingRecord? {
        records[event.id]?.let {
            return it.takeIf { rec -> rec.event.leagueId == event.leagueId && abs(rec.event.startMs - event.startMs) <= 15 * MAPPING_MINUTE }
        }
        if (!event.hasTime || event.home == null || event.away == null || event.source == EventSource.GUIDE) return null
        val league = SportsCatalog.league(event.leagueId) ?: return null
        val key = AliasKey(event.id, event.leagueId, event.startMs, event.home.team.fullName, event.away.team.fullName)
        aliases[key]?.let { return records[it] }
        val slot = event.startMs / HOUR_MS
        val round = SportsEventIdentity.Round()
        val match = (slot - 2..slot + 2).asSequence().flatMap { bySlot[it].orEmpty().asSequence() }
            .filter { candidate -> leagues[candidate.event.leagueId]?.let { other ->
                round.same(event, candidate.event, league, other)
            } == true }.take(2).singleOrNull()
        aliases[key] = match?.event?.id.orEmpty()
        return match
    }

    fun merge(events: List<SportsEvent>, include: (MappingRecord) -> Boolean = { true }): List<SportsEvent> {
        val seen = HashSet<String>()
        val merged = ArrayList<SportsEvent>(events.size + records.size)
        for (event in events) {
            seen.add(event.id)
            val match = record(event)
            if (match != null) seen.add(match.event.id)
            merged += if (match?.event?.localRegion != null) event.copy(localRegion = match.event.localRegion) else event
        }
        for (record in records.values) if (record.visible && record.event.id !in seen && include(record)) merged += record.event
        return merged
    }
}

private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
private fun JsonArray.num(i: Int) = (getOrNull(i) as? JsonPrimitive)?.longOrNull
private fun JsonArray.text(i: Int) = (getOrNull(i) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun parseMappingBase(doc: JsonObject): MappingBase {
    val observedAt = doc.seconds("at")
    require(doc.string("schema") == "2" && observedAt > 0)
    val hosts = doc.getValue("hosts").jsonObject.mapValues { it.value.jsonPrimitive.content }
    val teams = doc.getValue("teams").jsonObject
    val leagues = doc.getValue("leagues").jsonObject.mapValues { (id, value) ->
        val row = value.jsonObject
        val sport = Sport.entries.find { it.name == row.string("sp") } ?: Sport.OTHER
        League(id, sport, row.string("n"), row.string("s"), kind = if (row.string("k") == "T") LeagueKind.TEAMS else LeagueKind.EVENT,
            minutes = row.string("m").toIntOrNull()?.coerceIn(20, 1440) ?: 180)
    }
    val events = doc.getValue("events").jsonArray
    require(events.size <= 20_000)
    val records = LinkedHashMap<String, MappingRecord>()
    for (item in events) {
        val row = item as? JsonObject ?: continue
        val id = row.string("i")
        val league = leagues[row.string("l")] ?: continue
        val start = row.seconds("s")
        if (id.isEmpty() || start == 0L || row.string("n").isBlank()) continue
        val tuples = row["c"] as? JsonArray ?: continue
        val links = tuples.mapNotNull { value ->
            val tuple = value as? JsonArray ?: return@mapNotNull null
            if (tuple.size != 7) return@mapNotNull null
            val host = hosts[tuple.text(0)]?.takeIf { it == FREE_HOST || it == PRIMARY_HOST } ?: return@mapNotNull null
            val stream = tuple.num(1)?.takeIf { it > 0 } ?: return@mapNotNull null
            val score = tuple.num(2)?.takeIf { it in 0..100 } ?: return@mapNotNull null
            val type = tuple.num(3)?.takeIf { it in 0..6 } ?: return@mapNotNull null
            val begin = tuple.num(4)?.takeIf { it in 0..4102444800L } ?: return@mapNotNull null
            val end = tuple.num(5)?.takeIf { it in 0..4102444800L } ?: return@mapNotNull null
            MappingLink(MappingStream(host, stream), score.toInt(), type.toInt(), begin * 1000, end * 1000)
        }.distinct()
        if (links.isEmpty()) continue
        fun side(key: String): Side? {
            val entry = row[key] as? JsonObject ?: return null
            val teamKey = entry.string("k")
            val team = teams[teamKey] as? JsonArray ?: return null
            val name = team.text(0)
            if (name.isEmpty()) return null
            return Side(TeamInfo(league.id, teamKey.substringAfterLast(':'), name, name, team.text(2), null, null, null, null),
                entry.string("s").ifEmpty { null }, null, false, key == "H")
        }
        val state = when (row.string("t")) { "1" -> GameState.LIVE; "2" -> GameState.POST; else -> GameState.PRE }
        val event = SportsEvent(id, league.id, start, row.string("h") != "0", state, row.string("n"),
            row.string("u").ifBlank { null }, row.string("x").ifBlank { null }, side("A"), side("H"),
            source = EventSource.MAPPED, updatedAt = observedAt, endMs = row.seconds("m").takeIf { it > start },
            localRegion = row.string("lo").trim().uppercase().ifBlank { null })
        records[id] = MappingRecord(event, row.string("v") != "0", links)
    }
    return MappingBase(observedAt, leagues, records)
}

/** URL parsing is per changed source inventory, independent of scores, locks, picks or guide changes. */
internal class MappingChannelIndex {
    private class SourceEntries(val account: MappingSource, val channels: List<LiveChannel>,
        val streams: Map<MappingStream, List<LiveChannel>>)
    private val previous = mutableMapOf<String, SourceEntries>()

    fun build(sources: Map<String, MappingSource>, channels: List<LiveChannel>): Map<MappingStream,List<LiveChannel>> {
        val bySource = channels.asSequence().filter { it.sourceId in sources }.groupBy { it.sourceId }
        previous.keys.retainAll(bySource.keys)
        for ((id, group) in bySource) {
            val source = sources.getValue(id)
            val old = previous[id]
            if (old != null && old.account == source && old.channels == group) continue
            val streams = group.mapNotNull { ch -> MappingInventory.stream(source, ch)?.let { it to ch } }
                .groupBy({ it.first }, { it.second })
            previous[id] = SourceEntries(source, group, streams)
        }
        if (previous.size == 1) return previous.values.single().streams
        val result = mutableMapOf<MappingStream, MutableList<LiveChannel>>()
        for (entries in previous.values) for ((stream, list) in entries.streams)
            result.getOrPut(stream) { mutableListOf() }.addAll(list)
        return result
    }
}

internal data class MappingInventory(val channels: Map<MappingStream, List<LiveChannel>>, val picks: Map<String, LiveChannel>,
    val quality: Map<String,String>, val settings: SportsSettings) {
    companion object {
        private val streamName = Regex("""([0-9]+)(?:\.(?:ts|m3u8))?""", RegexOption.IGNORE_CASE)
        fun stream(source: MappingSource, channel: LiveChannel): MappingStream? {
            val url = channel.url.toHttpUrlOrNull() ?: return null
            val host = url.host.trimEnd('.')
            if (host != source.host || (host != PRIMARY_HOST && host != FREE_HOST)) return null
            val path = url.pathSegments
            val offset = when {
                path.size == 4 && path.first() == "live" -> 1
                path.size == 3 && source.user != null && source.password != null -> 0
                else -> return null
            }
            if (source.user != null && path[offset] != source.user || source.password != null && path[offset + 1] != source.password) return null
            val id = streamName.matchEntire(path.last())?.groupValues?.get(1)?.toLongOrNull() ?: return null
            return MappingStream(host, id)
        }
    }
}

internal fun MappingRecord.end(link: MappingLink, base: MappingBase): Long {
    if (link.end > 0) return link.end
    val duration = (base.leagues[event.leagueId]?.minutes ?: 180).coerceAtMost(240) * MAPPING_MINUTE
    return minOf(link.start + duration, event.endMs ?: Long.MAX_VALUE)
}

internal fun MappingRecord.resolve(event: SportsEvent, inventory: MappingInventory, base: MappingBase,
    availability: MappingAvailability?, now: Long): List<ChannelMatch> {
    if (!base.fresh(now) || event.state == GameState.POST || event.state == GameState.OFF) return emptyList()
    val sp = inventory.settings
    val found = LinkedHashMap<String, ChannelMatch>()
    fun add(ch: LiveChannel, score: Int, reason: String) {
        if (event.id + "|" + ch.key in sp.blocked || (found[ch.key]?.score ?: -1) >= score) return
        found[ch.key] = ChannelMatch(ch, score, reason, null, inventory.quality[ch.key] ?: SportsMatcher.nameQuality(ch.name), false, mapped = true)
    }
    for (link in links) {
        val available = inventory.channels[link.stream] ?: continue
        // Broadcaster-only or weak evidence needs independent confirmation from the normal matcher.
        if (link.start == 0L) continue
        val assigned = link.type == 1 && link.end > link.start && link.score >= 86
        if (!assigned && link.score < 90) continue
        val duration = (base.leagues[this.event.leagueId]?.minutes ?: 180).coerceAtMost(240) * MAPPING_MINUTE
        val end = end(link, base)
        if (end <= link.start || now >= end || end <= event.startMs ||
            link.start >= (event.endMs ?: (event.startMs + duration))) continue
        val current = now >= event.startMs || event.state == GameState.LIVE
        if (current && (now < link.start || now - base.at > 30 * MAPPING_MINUTE)) continue
        if (current && link.stream.host == FREE_HOST && (availability == null || availability.base != base.at || availability.at < base.at ||
                now - availability.at !in -2 * MAPPING_MINUTE..10 * MAPPING_MINUTE || link.stream.id in availability.down)) continue
        if (!base.exclusive(this, link, maxOf(now, link.start, event.startMs))) continue
        for (ch in available) add(ch, link.score, "Scheduled channel")
    }
    if (found.isEmpty()) return emptyList()
    fun pick(key: String?, score: Int, label: String) { inventory.picks[key]?.let { add(it, score, label) } }
    for (name in event.broadcasts) pick(sp.networkChannels[SportsMatcher.networkKey(name)], 75, "Your channel for " + name)
    pick(sp.leagueChannels[event.leagueId], 140, "Your competition channel")
    for (side in event.sides) pick(sp.teamChannels[teamChannelKey(event.leagueId, side.team.id)], 150, "Your team channel")
    pick(sp.eventChannels[event.id]?.substringBeforeLast('|'), 200, "Your pick")
    return SportsMatcher.sortMatches(found.values.toList(), sp.bestChannelFirst, SportsMatcher.preferenceRank(sp))
}
