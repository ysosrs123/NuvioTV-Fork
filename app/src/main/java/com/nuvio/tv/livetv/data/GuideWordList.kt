package com.nuvio.tv.livetv.data

import java.util.Locale

/** A packed copy of the unicode61 word list. Only ASCII alphanumeric anchors are
 * looked up here. SQLite still applies the original literal LIKE to the listing. */
internal class GuideWordList private constructor(private val words: String) {
    fun visit(anchor: String, accept: (String) -> Boolean): Boolean {
        val needle = anchor.lowercase(Locale.ROOT)
        var offset = 0
        while (offset < words.length) {
            val at = words.indexOf(needle, offset)
            if (at < 0) break
            val start = words.lastIndexOf('\n', at) + 1
            val end = words.indexOf('\n', at)
            if (!accept(words.substring(start, end))) return false
            offset = end + 1
        }
        return true
    }

    companion object {
        // Oversized dictionaries continue using SQLite without extra resident memory.
        private const val MAX_CHARS = 2 * 1024 * 1024
        fun pack(next: () -> String?): GuideWordList? {
            val tokens = StringBuilder()
            while (true) {
                val term = next() ?: break
                if (term.length >= MAX_CHARS - tokens.length ||
                    term.any { it in 'A'..'Z' || it == '\n' }) return null
                tokens.append(term).append('\n')
            }
            return GuideWordList(tokens.toString())
        }
    }
}
