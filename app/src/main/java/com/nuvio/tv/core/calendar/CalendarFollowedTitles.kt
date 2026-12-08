package com.nuvio.tv.core.calendar

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

data class CalendarTitleCandidate(
    val ids: CalendarIds,
    val type: CalendarTitleType,
    val origin: CalendarOrigin,
    val lastActivity: Instant? = null,
    val name: String? = null,
    val contentId: String? = null,
    val poster: String? = null,
    val releaseYear: Int? = null
)

data class CalendarFollowedTitle(
    val key: String,
    val ids: CalendarIds,
    val type: CalendarTitleType,
    val origins: Set<CalendarOrigin>,
    val lastActivity: Instant?,
    val name: String? = null,
    val contentId: String? = null,
    val poster: String? = null,
    val bellOn: Boolean = false
)

data class CalendarFollowRules(
    val includePersonalLists: Boolean = false,
    val hiddenTitleKeys: Set<String> = emptySet(),
    val bellOn: Set<String> = emptySet(),
    val removedFromContinueWatching: Set<String> = emptySet(),
    /** Ids of shows with an upcoming episode in Continue Watching; never idle, as Coming up shows them too. */
    val upcomingAliases: Set<String> = emptySet(),
    /** Ids of shows known to have ended or been cancelled; over the cap they make room for running shows first. */
    val endedAliases: Set<String> = emptySet(),
    val staleAfter: Duration = Duration.ofDays(365),
    val cap: Int = CALENDAR_MAX_TITLES
)

const val CALENDAR_MAX_TITLES = 300

/** A film from this many years before the current one has no release left to show. */
private const val CALENDAR_FILM_RELEASED_YEARS = 2
private const val MIN_RELEASE_YEAR = 1880

/** How long a show that ended is remembered after it was last seen as ended, so a revived show is checked again. */
val CALENDAR_ENDED_REMEMBERED: Duration = Duration.ofDays(180)

enum class CalendarLeftOutReason(val code: String) {
    HIDDEN("hidden"),
    DROPPED("dropped"),
    REMOVED_FROM_CONTINUE_WATCHING("removed-from-cw"),
    IDLE("idle"),
    FILM_NOT_SAVED("film-not-saved"),
    FILM_RELEASED("film-released"),
    OVER_CAP("over-cap"),
    ENDED_OVER_CAP("ended-over-cap")
}

data class CalendarLeftOut(
    val key: String,
    val name: String?,
    val reason: CalendarLeftOutReason,
    val lastActivity: Instant?
)

data class CalendarFollowResult(
    val titles: List<CalendarFollowedTitle>,
    val leftOut: List<CalendarLeftOut> = emptyList()
)

/**
 * Hidden titles are always left out. Unless the bell is on, so are dropped titles, titles removed from Continue
 * Watching, started shows idle for [CalendarFollowRules.staleAfter] (or with no date and not saved anywhere) and films
 * that were only watched, not saved, or came out [CALENDAR_FILM_RELEASED_YEARS] or more years ago. A show in the Nuvio
 * library is never idle, and over the cap titles with the bell on go first, then shows with an upcoming episode in
 * Continue Watching, then the Nuvio library (shows before films), then the most recently active. Shows that ended or
 * were cancelled go after all of those, so they are the first to make room.
 */
fun followCalendarTitles(
    candidates: List<CalendarTitleCandidate>,
    rules: CalendarFollowRules,
    now: Instant
): CalendarFollowResult {
    val usable = candidates.filter { !it.ids.isEmpty && (rules.includePersonalLists || !it.origin.personalList) }
    val bellOnly = rules.bellOn.mapNotNull { key ->
        val (type, ids) = parseCalendarTitleKey(key) ?: return@mapNotNull null
        CalendarTitleCandidate(ids, type, CalendarOrigin.BELL)
    }
    val groups = groupBySharedIds(usable + bellOnly)
    val removedAliases = rules.removedFromContinueWatching.flatMapTo(mutableSetOf()) { CalendarIds.fromContentId(it).aliases() }
    val staleBefore = now.minus(rules.staleAfter)
    val releasedBy = now.atZone(ZoneOffset.UTC).year - CALENDAR_FILM_RELEASED_YEARS
    val leftOut = mutableListOf<CalendarLeftOut>()

    val titles = groups.mapNotNull { group ->
        val type = group.first().type
        val ids = group.fold(CalendarIds()) { acc, candidate -> acc.merged(candidate.ids) }
        val key = calendarTitleKey(type, ids) ?: return@mapNotNull null
        val named = group.sortedBy { it.origin.ordinal }
        val name = named.firstNotNullOfOrNull { it.name?.takeIf(String::isNotBlank) }
        val bell = rules.bellOn.any { calendarKeyMatches(it, type, ids) }
        val origins = group.mapTo(linkedSetOf()) { it.origin }.apply { if (bell) add(CalendarOrigin.BELL) }
        val lastActivity = group.mapNotNull { it.lastActivity }.maxOrNull()
        val releaseYear = group.mapNotNull { it.releaseYear?.takeIf { year -> year >= MIN_RELEASE_YEAR } }.maxOrNull()
        val reason = when {
            rules.hiddenTitleKeys.any { calendarKeyMatches(it, type, ids) } -> CalendarLeftOutReason.HIDDEN
            bell -> null
            CalendarOrigin.DROPPED in origins -> CalendarLeftOutReason.DROPPED
            type == CalendarTitleType.SERIES && ids.aliases().any { it in removedAliases } ->
                CalendarLeftOutReason.REMOVED_FROM_CONTINUE_WATCHING
            CalendarOrigin.LIBRARY !in origins && origins.any { it.started } &&
                (lastActivity?.isBefore(staleBefore) ?: origins.none { it.savesFilms }) &&
                ids.aliases().none { it in rules.upcomingAliases } -> CalendarLeftOutReason.IDLE
            type == CalendarTitleType.MOVIE && origins.none { it.savesFilms } -> CalendarLeftOutReason.FILM_NOT_SAVED
            type == CalendarTitleType.MOVIE && releaseYear != null && releaseYear <= releasedBy &&
                ids.aliases().none { it in rules.upcomingAliases } ->
                CalendarLeftOutReason.FILM_RELEASED
            else -> null
        }
        if (reason != null) {
            leftOut += CalendarLeftOut(key, name, reason, lastActivity)
            return@mapNotNull null
        }
        CalendarFollowedTitle(
            key = key,
            ids = ids,
            type = type,
            origins = origins,
            lastActivity = lastActivity,
            name = name,
            contentId = ids.imdb ?: named.firstNotNullOfOrNull { it.contentId?.takeIf(String::isNotBlank) }
                ?: ids.tmdb?.let { "tmdb:$it" },
            poster = named.firstNotNullOfOrNull { it.poster?.takeIf(String::isNotBlank) },
            bellOn = bell
        )
    }

    val upcoming: Set<String> = if (rules.upcomingAliases.isEmpty()) emptySet() else {
        titles.filter { title -> title.type == CalendarTitleType.SERIES && title.ids.aliases().any { it in rules.upcomingAliases } }
            .mapTo(HashSet()) { it.key }
    }
    val ended: Set<String> = if (rules.endedAliases.isEmpty()) emptySet() else {
        titles.filter { title ->
            title.type == CalendarTitleType.SERIES && title.key !in upcoming &&
                title.ids.aliases().any { it in rules.endedAliases }
        }.mapTo(HashSet()) { it.key }
    }
    val ordered = titles.sortedWith(
        compareByDescending<CalendarFollowedTitle> { it.bellOn }
            .thenByDescending { it.key in upcoming }
            .thenBy { it.key in ended }
            .thenByDescending { CalendarOrigin.LIBRARY in it.origins }
            .thenBy { CalendarOrigin.LIBRARY in it.origins && it.type == CalendarTitleType.MOVIE }
            .thenByDescending { it.lastActivity ?: Instant.EPOCH }
            .thenBy { it.name.orEmpty().lowercase() }
            .thenBy { it.key }
    )
    val bells = ordered.count { it.bellOn }
    val room = (rules.cap - bells).coerceAtLeast(0)
    val others = ordered.filterNot { it.bellOn }
    others.drop(room).forEach {
        val reason = if (it.key in ended) CalendarLeftOutReason.ENDED_OVER_CAP else CalendarLeftOutReason.OVER_CAP
        leftOut += CalendarLeftOut(it.key, it.name, reason, it.lastActivity)
    }
    return CalendarFollowResult(ordered.filter { it.bellOn } + others.take(room), leftOut)
}

/**
 * Shows seen as ended or cancelled, by id, with when they were last seen so. A show the Calendar no longer holds keeps
 * its entry for [keepFor], so one left out over the cap is not brought back just to learn again that it ended; a show
 * seen running again, or one marked ended that still has an episode to come, is dropped at once.
 */
fun rememberEndedShows(
    previous: Map<String, Long>,
    records: List<CalendarTitleRecord>,
    now: Instant,
    keepFor: Duration = CALENDAR_ENDED_REMEMBERED
): Map<String, Long> {
    val nowMs = now.toEpochMilli()
    val cutoff = nowMs - keepFor.toMillis()
    val kept = previous.filterValues { it in cutoff..nowMs }.toMutableMap()
    records.forEach { record ->
        if (record.type != CalendarTitleType.SERIES) return@forEach
        when {
            record.status.isOver && !record.hasEpisodeToCome(now) -> record.ids.aliases().forEach { kept[it] = nowMs }
            record.status != CalendarShowStatus.UNKNOWN -> record.ids.aliases().forEach { kept.remove(it) }
        }
    }
    return kept
}

private fun CalendarTitleRecord.hasEpisodeToCome(now: Instant): Boolean =
    entries.any { it.kind == CalendarEntryKind.EPISODE && !it.isOut(now) }

/**
 * Titles the Calendar already holds from sources that could not be read this time, as candidates again, so a slow or
 * not yet loaded source does not take them off the Calendar. The follow rules still apply to them.
 */
fun carriedCalendarCandidates(
    stored: List<CalendarTitleRecord>,
    unreadOrigins: Set<CalendarOrigin>
): List<CalendarTitleCandidate> {
    if (unreadOrigins.isEmpty()) return emptyList()
    return stored.flatMap { record ->
        record.origins.filter { it in unreadOrigins }.map { origin ->
            CalendarTitleCandidate(
                record.ids, record.type, origin, record.lastActivityMs?.let(Instant::ofEpochMilli),
                record.name, record.contentId, record.poster
            )
        }
    }
}

private val SPACES = Regex("\\s+")

/** A few log lines on what a refresh left out and why: counts per reason, then up to [perReason] titles each. */
fun calendarLeftOutSummary(leftOut: List<CalendarLeftOut>, perReason: Int = 3): List<String> {
    if (leftOut.isEmpty()) return emptyList()
    val byReason = leftOut.groupBy { it.reason }.toSortedMap()
    val counts = byReason.entries.joinToString(" ") { (reason, items) -> "${reason.code}=${items.size}" }
    return listOf("left out ${leftOut.size}: $counts") + byReason.map { (reason, items) ->
        val shown = items.sortedByDescending { it.lastActivity ?: Instant.EPOCH }.take(perReason)
            .joinToString(", ") { item ->
                item.name?.replace(SPACES, " ")?.trim()?.take(40)?.takeIf(String::isNotEmpty) ?: item.key
            }
        val more = items.size - perReason
        "left out ${reason.code}: $shown" + if (more > 0) ", +$more more" else ""
    }
}

/** One log line naming the titles left out because no id the Calendar can read was found, with each id's prefix. */
fun calendarUnresolvedSummary(
    unresolved: List<Pair<CalendarTitleType, String>>,
    names: Map<String, String>,
    max: Int = 10
): String? {
    val ids = unresolved.map { it.second }.distinct()
    if (ids.isEmpty()) return null
    val shown = ids.take(max).joinToString(", ") { id ->
        val name = names[id]?.replace(SPACES, " ")?.trim()?.take(40)?.takeIf(String::isNotEmpty)
        if (name != null) "$name (${id.substringBefore(':')})" else id
    }
    val more = ids.size - max
    return "left out no-id=${ids.size}: $shown" + if (more > 0) ", +$more more" else ""
}

private fun groupBySharedIds(candidates: List<CalendarTitleCandidate>): List<List<CalendarTitleCandidate>> {
    val parent = IntArray(candidates.size) { it }
    fun find(i: Int): Int {
        var root = i
        while (parent[root] != root) root = parent[root]
        var node = i
        while (parent[node] != root) { val next = parent[node]; parent[node] = root; node = next }
        return root
    }
    val owner = HashMap<String, Int>()
    candidates.forEachIndexed { index, candidate ->
        candidate.ids.aliases().forEach { alias ->
            val key = "${candidate.type}|$alias"
            val other = owner.putIfAbsent(key, index)
            if (other != null) {
                val a = find(index)
                val b = find(other)
                if (a != b) parent[maxOf(a, b)] = minOf(a, b)
            }
        }
    }
    return candidates.indices.groupBy(::find).values.map { members -> members.map(candidates::get) }
}

/** A followed title keeps its stored record (and key) when they share an id; a new one is due at once. */
fun reconcileCalendarRecords(
    followed: List<CalendarFollowedTitle>,
    stored: List<CalendarTitleRecord>
): List<CalendarTitleRecord> {
    val used = BooleanArray(stored.size)
    return followed.map { title ->
        val index = stored.indices.firstOrNull { i ->
            !used[i] && stored[i].type == title.type && stored[i].ids.sharesIdWith(title.ids)
        }
        val previous = index?.let { used[it] = true; stored[it] }
        previous?.copy(
            ids = title.ids.merged(previous.ids),
            name = title.name ?: previous.name,
            contentId = title.contentId ?: previous.contentId,
            poster = title.poster ?: previous.poster,
            origins = title.origins,
            lastActivityMs = title.lastActivity?.toEpochMilli()
        ) ?: CalendarTitleRecord(
            key = title.key,
            type = title.type,
            ids = title.ids,
            name = title.name,
            contentId = title.contentId,
            poster = title.poster,
            origins = title.origins,
            lastActivityMs = title.lastActivity?.toEpochMilli()
        )
    }
}
