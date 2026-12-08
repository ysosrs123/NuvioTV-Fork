package com.nuvio.tv.core.aitranslate

import java.util.concurrent.ConcurrentHashMap

/**
 * Translations keyed by the English line's text, not its number or time. A re-timed subtitle, or a
 * better-fitting English file of the same title, finds almost every line again.
 */
class TranslationMemory(initial: Map<String, String> = emptyMap()) {
    private val lines = ConcurrentHashMap(initial)

    @Volatile
    var version: Int = 0
        private set

    val size: Int get() = lines.size

    fun get(key: String): String? = lines[key]

    fun contains(key: String): Boolean = lines.containsKey(key)

    fun putAll(entries: Map<String, String>) {
        if (entries.isEmpty()) return
        lines.putAll(entries)
        version++
    }

    fun snapshot(): Map<String, String> = HashMap(lines)

    companion object {
        private val TAG = Regex("<[^>]{1,40}>")
        private val SPACES = Regex("[ \\t\\u00A0]+")
        const val BREAK = "<br>"

        /** One key for the same words whatever the tags, spacing or line ends around them. */
        fun keyOf(text: CharSequence): String = text.toString()
            .replace("\r\n", "\n")
            .replace(TAG, "")
            .lines()
            .map { it.replace(SPACES, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString(BREAK)

        /** The line as the model sees it: a two-line subtitle keeps its break as a marker. */
        fun promptText(key: String): String = key.replace(BREAK, " $BREAK ")

        fun displayText(translated: String): String = translated
            .replace(Regex("\\s*<br\\s*/?>\\s*", RegexOption.IGNORE_CASE), "\n")
            .trim()
    }
}
