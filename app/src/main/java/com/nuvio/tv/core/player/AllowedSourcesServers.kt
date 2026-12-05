package com.nuvio.tv.core.player

/**
 * Media servers start ticked in a narrowed allowed sources list: the servers a profile already had when servers
 * joined the list, and every server added or renamed later. An empty list already allows everything and stays empty.
 */
object AllowedSourcesServers {
    data class Result(val selected: Set<String>, val known: Set<String>?)

    fun next(selected: Set<String>, known: Set<String>?, current: Set<String>): Result {
        if (known == null && current.isEmpty()) return Result(selected, null)
        val seen = known.orEmpty()
        val added = current - seen
        val ticked = if (selected.isEmpty() || added.isEmpty()) selected else selected + added
        return Result(ticked, seen + current)
    }
}
