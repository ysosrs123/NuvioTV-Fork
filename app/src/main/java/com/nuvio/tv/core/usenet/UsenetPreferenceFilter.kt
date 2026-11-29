package com.nuvio.tv.core.usenet

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream
import java.util.Collections
import java.util.IdentityHashMap

/**
 * The built-in Usenet list leaves out what the stream preferences exclude, as auto play does: when every
 * release would go, the list stays as it was. Requirements and limits are left to the Usenet ranking.
 */
object UsenetPreferenceFilter {
    fun kept(streams: List<Stream>, preferences: DebridStreamPreferences): List<Stream> {
        val usenet = streams.filter { it.isUsenet() }
        if (usenet.isEmpty()) return streams
        val passing = usenet.filterTo(Collections.newSetFromMap(IdentityHashMap())) {
            DirectDebridStreamFilter.passesExclusionFilters(DirectDebridStreamFilter.factsFor(it, preferences), preferences)
        }
        if (passing.isEmpty() || passing.size == usenet.size) return streams
        return streams.filter { !it.isUsenet() || it in passing }
    }
}
