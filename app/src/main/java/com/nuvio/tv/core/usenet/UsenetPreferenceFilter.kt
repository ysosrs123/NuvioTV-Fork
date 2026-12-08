package com.nuvio.tv.core.usenet

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream
import java.util.Collections
import java.util.IdentityHashMap

/**
 * The built-in Usenet list leaves out what the stream preferences exclude, as auto play does: when every
 * release would go, the list stays as it was. The per resolution, per quality and per resolution and quality limits
 * then cap it in the Usenet ranking's order. Requirements are left to the ranking, and the Usenet settings keep their own max results.
 */
object UsenetPreferenceFilter {
    fun kept(streams: List<Stream>, preferences: DebridStreamPreferences): List<Stream> {
        val usenet = streams.filter { it.isUsenet() }
        if (usenet.isEmpty()) return streams
        val withFacts = usenet.map { it to DirectDebridStreamFilter.factsFor(it, preferences) }
        val passing = withFacts.filter { (_, facts) -> DirectDebridStreamFilter.passesExclusionFilters(facts, preferences) }
            .ifEmpty { withFacts }
        val limited = DirectDebridStreamFilter.applyLimits(passing, preferences.copy(maxResults = 0))
        if (limited.size == usenet.size) return streams
        val keep = limited.mapTo(Collections.newSetFromMap(IdentityHashMap())) { it.first }
        return streams.filter { !it.isUsenet() || it in keep }
    }
}
