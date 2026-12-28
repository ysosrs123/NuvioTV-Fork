package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram

/**
 * Scan the title and description once for all current fixtures. A prefix only
 * selects candidates. The same literal comparison as the original search still
 * decides every hit. A search is local to one scan and one set of fixture words.
 */
internal class FixtureTextSearch(words: List<String>) {
    private val empty = words.isEmpty()
    private val prefixes = arrayOfNulls<MutableList<String>>(1024)
    private val other = ArrayList<String>()
    private var last: EpgProgram? = null
    private var matched = false

    init {
        for (word in words) {
            // Leave supplementary case pairs to the platform's String comparison.
            if (word.length < 3 || word.any { it.isSurrogate() }) {
                other += word
                continue
            }
            val key = prefix(fold(word[0]), fold(word[1]), fold(word[2]))
            val bucket = prefixes[key] ?: ArrayList<String>().also { prefixes[key] = it }
            bucket.add(word)
        }
    }

    fun matches(program: EpgProgram): Boolean {
        // Aliases for a physical airing are adjacent. Remember only that airing,
        // and keep channel eligibility, timing and ranking outside this test.
        if (empty) return false
        if (last === program) return matched
        matched = contains(program.title) || program.description?.let(::contains) == true
        last = program
        return matched
    }

    private fun contains(text: String): Boolean {
        if (other.any { text.contains(it, ignoreCase = true) }) return true
        if (text.length < 3) return false
        var a = fold(text[0])
        var b = fold(text[1])
        for (i in 2 until text.length) {
            val c = fold(text[i])
            val bucket = prefixes[prefix(a, b, c)]
            if (bucket != null) for (word in bucket) {
                if (text.regionMatches(i - 2, word, 0, word.length, ignoreCase = true)) return true
            }
            a = b
            b = c
        }
        return false
    }

    private fun fold(c: Char) = when {
        c in 'A'..'Z' -> c.code + 32
        c.code < 128 -> c.code
        else -> c.uppercaseChar().lowercaseChar().code
    }

    private fun prefix(a: Int, b: Int, c: Int) = ((a * 31 + b) * 31 + c) and (prefixes.size - 1)
}
