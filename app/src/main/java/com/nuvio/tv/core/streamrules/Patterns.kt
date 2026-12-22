package com.nuvio.tv.core.streamrules

import android.util.Log
import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream

/**
 * Expert patterns, compiled once. A pattern that does not compile or is too long never matches. One that runs out
 * of time counts a strike (a pause on a slow box can cause one) and is dropped after three, so a badly written
 * pattern cannot hold up auto play.
 */
object Patterns {
    const val MAX_LENGTH = 200
    private const val MAX_INPUT = 600
    internal var budgetNanos = 20_000_000L
    private const val SAMPLE = "Film.Title.2016.2160p.UHD.BluRay.REMUX.HDR10.DV.HEVC.TrueHD.Atmos.7.1-GROUP [AIOStreams] 47.7 GB aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!"
    private const val STRIKES = 3
    private const val TAG = "StreamPatterns"
    private val compiled = HashMap<String, Regex?>()
    private val strikes = HashMap<String, Int>()

    /** For the editor: false when the pattern would never be used. */
    fun usable(pattern: String): Boolean = regexFor(pattern) != null

    fun matches(pattern: String, stream: Stream): Boolean = matches(pattern, DirectDebridStreamFilter.streamSearchText(stream))

    fun matches(pattern: String, text: String): Boolean {
        val regex = regexFor(pattern) ?: return false
        return timed(regex, text) ?: run { strike(pattern); false }
    }

    // getOrPut would compile a dropped pattern (stored as null) again, so check the key itself.
    private fun regexFor(pattern: String): Regex? = synchronized(compiled) {
        if (compiled.containsKey(pattern)) compiled[pattern] else compile(pattern).also { compiled[pattern] = it }
    }

    // Android's regex engine copies the text before matching, so the time limit below only works on the JVM.
    // Shapes that can backtrack without end are refused before they ever run: a repeated group that itself
    // repeats ("(a+)+", "(\\w*)*", "(a|a)+"), back-references and look-behinds.
    private val NESTED_REPEAT = Regex("""\((?:[^()\\]|\\.)*[+*}](?:[^()\\]|\\.)*\)\s*[+*{]""")
    private val REPEATED_ALTERNATION = Regex("""\((?:[^()\\]|\\.)*\|(?:[^()\\]|\\.)*\)\s*[+*{]""")
    private val RISKY_SYNTAX = Regex("""\\[1-9]|\(\?<[=!]""")

    internal fun risky(pattern: String): Boolean =
        NESTED_REPEAT.containsMatchIn(pattern) || REPEATED_ALTERNATION.containsMatchIn(pattern) || RISKY_SYNTAX.containsMatchIn(pattern)

    private fun compile(pattern: String): Regex? {
        if (pattern.isBlank() || pattern.length > MAX_LENGTH || risky(pattern)) return null
        val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull() ?: return null
        return regex.takeIf { timed(it, SAMPLE) != null || timed(it, SAMPLE) != null }
    }

    private fun strike(pattern: String) = synchronized(compiled) {
        val count = (strikes[pattern] ?: 0) + 1
        strikes[pattern] = count
        if (count >= STRIKES) {
            compiled[pattern] = null
            Log.w(TAG, "Expert pattern dropped after $count time-outs, length ${pattern.length}")
        }
    }

    /** True or false, or null when the match ran out of time. */
    private fun timed(regex: Regex, text: String): Boolean? {
        val input = Deadline(if (text.length > MAX_INPUT) text.substring(0, MAX_INPUT) else text, System.nanoTime() + budgetNanos)
        return try {
            regex.containsMatchIn(input)
        } catch (_: TimeUp) {
            null
        }
    }

    private object TimeUp : RuntimeException() {
        private fun readResolve(): Any = TimeUp
        override fun fillInStackTrace(): Throwable = this
    }

    private class Deadline(private val text: CharSequence, private val until: Long) : CharSequence {
        override val length: Int get() = text.length
        override fun get(index: Int): Char {
            if (System.nanoTime() > until) throw TimeUp
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = Deadline(text.subSequence(startIndex, endIndex), until)
        override fun toString(): String = text.toString()
    }
}
