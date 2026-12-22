package com.nuvio.tv.core.aitranslate

/**
 * Translation of styled ASS/SSA subtitles. Only the spoken lines are translated: signs, songs, karaoke,
 * drawings and lines placed by hand keep their text. A translated line keeps the style tags at its start
 * (italics, colour, font); tags inside the sentence cannot follow the words into another language, so
 * they are dropped. Timing, styles, fonts and every other section stay as they are.
 */
object AssTranslation {
    data class Dialogue(val lineIndex: Int, val startMs: Long, val key: String)

    private val SKIP_STYLE = Regex("(?i)\\b(sign|signs|song|songs|op|ed|opening|ending|karaoke|kfx|title|lyrics?|note|tl ?note)\\b")
    private val SKIP_TAG = Regex("\\\\(pos|move|org|clip|iclip)\\(|\\\\(k|K|kf|ko)\\d|\\\\p[1-9]")
    private val OVERRIDE = Regex("\\{[^}]*\\}")
    private val LEADING_OVERRIDES = Regex("^(\\{[^}]*\\})+")
    private val TIME = Regex("(\\d+):(\\d{1,2}):(\\d{1,2})[.:](\\d{1,3})")

    private class Layout(val start: Int, val style: Int, val text: Int, val fields: Int)

    /** The spoken lines of [body] in time order, keyed the way [TranslationMemory] keys subtitle text. */
    fun dialogue(body: String): List<Dialogue> {
        val lines = body.lines()
        val out = ArrayList<Dialogue>()
        forEachDialogue(lines) { index, fields, layout ->
            val text = fields[layout.text]
            if (!spoken(fields[layout.style], text)) return@forEachDialogue
            val key = TranslationMemory.keyOf(visible(text))
            val start = timeMs(fields[layout.start]) ?: return@forEachDialogue
            if (key.isNotEmpty()) out += Dialogue(index, start, key)
        }
        return out.sortedBy { it.startMs }
    }

    /** [body] with each spoken line that [translations] knows replaced by its translation. */
    fun translate(body: String, translations: (String) -> String?): String {
        val lines = body.split("\n").toMutableList()
        var changed = false
        forEachDialogue(lines) { index, fields, layout ->
            val text = fields[layout.text]
            if (!spoken(fields[layout.style], text)) return@forEachDialogue
            val translated = translations(TranslationMemory.keyOf(visible(text))) ?: return@forEachDialogue
            val lead = LEADING_OVERRIDES.find(text)?.value.orEmpty()
            val cr = lines[index].endsWith("\r")
            val prefix = lines[index].trimEnd('\r').let { raw -> raw.substring(0, raw.length - text.length) }
            lines[index] = prefix + lead + assText(translated) + if (cr) "\r" else ""
            changed = true
        }
        return if (changed) lines.joinToString("\n") else body
    }

    internal fun spoken(style: String, text: String): Boolean =
        !SKIP_STYLE.containsMatchIn(style) && !SKIP_TAG.containsMatchIn(text)

    /** What a viewer reads: tags removed, ASS line breaks as new lines. */
    internal fun visible(text: String): String =
        OVERRIDE.replace(text, "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")

    private fun assText(translated: String): String =
        translated.replace(TranslationMemory.BREAK, "\\N").replace("\r", "").replace("\n", "\\N").replace("{", "(").replace("}", ")")

    private fun timeMs(value: String): Long? {
        val m = TIME.find(value.trim()) ?: return null
        val (h, min, s, frac) = m.destructured
        val fraction = frac.padEnd(3, '0').take(3).toLong()
        return ((h.toLong() * 60 + min.toLong()) * 60 + s.toLong()) * 1_000 + fraction
    }

    private inline fun forEachDialogue(lines: List<String>, action: (Int, List<String>, Layout) -> Unit) {
        var inEvents = false
        var layout: Layout? = null
        for ((index, rawLine) in lines.withIndex()) {
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) {
                inEvents = trimmed.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!inEvents) continue
            if (trimmed.startsWith("Format:", ignoreCase = true)) {
                val names = trimmed.substringAfter(':').split(',').map { it.trim().lowercase() }
                val text = names.indexOf("text")
                val start = names.indexOf("start")
                val style = names.indexOf("style")
                layout = if (text >= 0 && start >= 0 && style >= 0) Layout(start, style, text, names.size) else null
                continue
            }
            val current = layout ?: continue
            if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) continue
            val fields = line.substringAfter(':').trimStart().split(',', limit = current.fields)
            if (fields.size < current.fields || current.text != current.fields - 1) continue
            action(index, fields, current)
        }
    }
}
