package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream

/** "Words in the name" without regex: case, dots, dashes and underscores don't matter, and only whole words match. */
object PlainWords {
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}+]+")

    fun normalise(text: String): String = text.lowercase().replace("'", "").replace(SEPARATORS, " ").trim()

    fun matches(word: String, stream: Stream): Boolean = matches(word, DirectDebridStreamFilter.streamSearchText(stream))

    fun matches(word: String, text: String): Boolean {
        val needle = normalise(word)
        if (needle.isEmpty()) return false
        return " ${normalise(text)} ".contains(" $needle ")
    }
}
