package com.nuvio.tv.livetv.sports

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Other screens can read the schedule Sports Hub already loaded without starting its workers. */
@Singleton
class SportsFixtureCache @Inject constructor(@ApplicationContext private val context: Context) {
    @Volatile internal var known: StateFlow<List<SportsEvent>>? = null
    @Volatile internal var matches: StateFlow<Map<String, List<ChannelMatch>>>? = null
    private val selected = java.util.concurrent.atomic.AtomicReference<SportsEvent?>()
    internal fun select(event: SportsEvent) { selected.set(event) }
    internal fun takeSelected(): SportsEvent? = selected.getAndSet(null)

    internal data class Fixtures(val events: List<SportsEvent>, val savedLeagues: Map<String, League> = emptyMap(),
        val channels: Map<String, List<String>> = emptyMap(), val resolved: Set<String> = emptySet())

    internal suspend fun read(now: Long, includeMappings: Boolean): Fixtures {
        // Hundreds of channel aliases can share one programme. Run the live-event
        // checks only once for identical title, description and category text.
        val checked = com.nuvio.tv.livetv.data.boundedCache<Triple<String, String?, String?>, Boolean>(1024)
        fun live(program: com.nuvio.tv.livetv.model.EpgProgram) =
            checked.getOrPut(Triple(program.title, program.description, program.category)) {
                SportsEventListings.liveCompetition(program)
            }
        known?.value?.takeIf { it.isNotEmpty() }?.let { events ->
            val published = matches?.value.orEmpty()
            val visible = if (includeMappings) events else events.filterNot { it.source == EventSource.MAPPED }
            val resolved = if (includeMappings) published.filterValues { hits -> hits.any { it.mapped } }.keys else emptySet()
            return Fixtures(visible, resolved = resolved, channels = published.mapValues { (_, hits) ->
                hits.filter { (includeMappings || !it.mapped) && it.sure && !it.catchup &&
                    (it.program == null || live(it.program)) }.map { it.channel.key }
            })
        }
        val page = SportsPageSnapshot.read(File(context.cacheDir, "sports/page-snapshot.json"), now)
            ?: return Fixtures(emptyList())
        val leagues = page.items.mapNotNull { it.event.league }.distinctBy { it.id }.associate { it.id to it.league() }
        return Fixtures(page.events, leagues, page.items.associate { it.event.id to
            it.matches.filter { match -> match.score >= 80 && !match.catchup && (match.program == null || live(match.program.program())) }.map { match -> match.key } })
    }
}
