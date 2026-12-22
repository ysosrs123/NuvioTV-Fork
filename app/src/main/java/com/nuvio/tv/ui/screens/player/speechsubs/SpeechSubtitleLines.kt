package com.nuvio.tv.ui.screens.player.speechsubs

/** A word heard in the film's sound, on the media timeline. */
internal data class SpokenWord(val startMs: Long, val endMs: Long, val text: String)

/** One subtitle made from speech. [text] uses "\n" between its two lines. */
internal data class SpeechCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * Turns timed words into subtitles that read like hand-made ones: at most two lines of
 * [MAX_LINE_CHARS], at most [MAX_CUE_MS] on screen, a new subtitle at a sentence end or a pause,
 * and every subtitle up long enough to read without running into the next one.
 */
internal object SpeechSubtitleLines {
    const val MAX_LINE_CHARS = 42
    const val MAX_CUE_MS = 6_000L
    const val MIN_CUE_MS = 1_000L
    const val PAUSE_BREAK_MS = 400L
    private const val TAIL_MS = 300L
    private const val GAP_MS = 80L
    private const val SENTENCE_MIN_CHARS = 16

    fun build(words: List<SpokenWord>): List<SpeechCue> {
        val groups = ArrayList<List<SpokenWord>>()
        var current = ArrayList<SpokenWord>()
        for (word in words) {
            if (word.text.isBlank()) continue
            val last = current.lastOrNull()
            if (last != null && breaksBefore(current, last, word)) {
                groups += current
                current = ArrayList()
            }
            current += word
        }
        if (current.isNotEmpty()) groups += current
        val cues = ArrayList<SpeechCue>(groups.size)
        for ((index, group) in groups.withIndex()) {
            val start = group.first().startMs
            val nextStart = groups.getOrNull(index + 1)?.first()?.startMs
            var end = maxOf(group.last().endMs + TAIL_MS, start + MIN_CUE_MS)
            if (nextStart != null) end = minOf(end, nextStart - GAP_MS)
            end = maxOf(end, group.last().endMs.coerceAtLeast(start + 1))
            cues += SpeechCue(start, end, wrap(group.joinToString(" ") { it.text.trim() }))
        }
        return cues
    }

    private fun breaksBefore(current: List<SpokenWord>, last: SpokenWord, word: SpokenWord): Boolean {
        val text = current.joinToString(" ") { it.text.trim() }
        if (!fitsTwoLines(text + " " + word.text.trim())) return true
        if (word.startMs - last.endMs >= PAUSE_BREAK_MS) return true
        if (word.endMs - current.first().startMs > MAX_CUE_MS) return true
        return endsSentence(last.text) && text.length >= SENTENCE_MIN_CHARS
    }

    private fun fitsTwoLines(text: String): Boolean {
        if (text.length <= MAX_LINE_CHARS) return true
        return text.indices.any { i -> text[i] == ' ' && i <= MAX_LINE_CHARS && text.length - i - 1 <= MAX_LINE_CHARS }
    }

    private fun endsSentence(text: String): Boolean {
        val trimmed = text.trimEnd('"', '\'', ')', '”', '’')
        return trimmed.endsWith('.') || trimmed.endsWith('?') || trimmed.endsWith('!') || trimmed.endsWith('…')
    }

    /** Splits [text] into two balanced lines when it is too long for one, preferring a break after punctuation. */
    fun wrap(text: String): String {
        if (text.length <= MAX_LINE_CHARS) return text
        val middle = text.length / 2
        var best = -1
        var bestScore = Int.MAX_VALUE
        for (i in text.indices) {
            if (text[i] != ' ') continue
            val first = i
            val second = text.length - i - 1
            if (first > MAX_LINE_CHARS || second > MAX_LINE_CHARS) continue
            var score = kotlin.math.abs(i - middle)
            if (i > 0 && text[i - 1] in ",;:") score -= 6
            if (score < bestScore) {
                bestScore = score
                best = i
            }
        }
        if (best < 0) {
            best = text.lastIndexOf(' ', middle).takeIf { it > 0 } ?: return text
        }
        return text.substring(0, best) + "\n" + text.substring(best + 1)
    }

    /** Joins recogniser tokens into words. A token starting with a space or "▁" begins a new word. */
    fun words(
        tokens: Array<String>,
        timestamps: FloatArray,
        durations: FloatArray,
        offsetMs: Long,
    ): List<SpokenWord> {
        val words = ArrayList<SpokenWord>()
        val text = StringBuilder()
        var start = 0L
        var end = 0L
        for (i in tokens.indices) {
            val token = tokens[i]
            val at = offsetMs + (timestamps.getOrElse(i) { 0f } * 1000f).toLong()
            val length = (durations.getOrElse(i) { 0f } * 1000f).toLong().coerceAtLeast(0L)
            val startsWord = token.startsWith('▁') || token.startsWith(' ') || text.isEmpty()
            if (startsWord && text.isNotEmpty()) {
                words += SpokenWord(start, end, text.toString())
                text.setLength(0)
            }
            if (text.isEmpty()) {
                start = at
                end = at
            }
            text.append(token.trimStart('▁', ' '))
            end = maxOf(end, at + length)
        }
        if (text.isNotEmpty()) words += SpokenWord(start, end, text.toString())
        return words.filter { it.text.isNotBlank() }
    }
}
