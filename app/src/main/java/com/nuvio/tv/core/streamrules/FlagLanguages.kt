package com.nuvio.tv.core.streamrules

import com.nuvio.tv.domain.model.Stream

/**
 * Audio languages an add-on shows only as flags ("🔊 🇬🇧 · 🇫🇷 [💬 🇬🇧]"). Add-ons put the audio first and the subtitles
 * after a sign of their own, so only the first group of flags counts.
 */
object FlagLanguages {
    /** Countries that stand for one language in the add-ons. India, Switzerland, Belgium and Canada don't. */
    private val COUNTRIES: Map<String, String> = mapOf(
        "GB" to "en", "US" to "en", "AU" to "en", "DE" to "de", "AT" to "de", "FR" to "fr", "IT" to "it", "ES" to "es", "MX" to "es",
        "PT" to "pt", "BR" to "pt", "JP" to "ja", "KR" to "ko", "CN" to "zh", "TW" to "zh", "RU" to "ru", "UA" to "uk", "PL" to "pl",
        "NL" to "nl", "SE" to "sv", "NO" to "no", "DK" to "da", "FI" to "fi", "GR" to "el", "HU" to "hu", "RO" to "ro", "TR" to "tr",
        "CZ" to "cs", "SK" to "sk", "BG" to "bg", "HR" to "hr", "SI" to "sl", "RS" to "sr", "LT" to "lt", "LV" to "lv", "EE" to "et",
        "IL" to "he", "SA" to "ar", "IR" to "fa", "TH" to "th", "VN" to "vi", "ID" to "id", "MY" to "ms", "BD" to "bn"
    )

    /** More flags than this are the subtitles of an anime release or everything a service ever offered. */
    internal const val MOST = 8

    private const val FLAG = "[\\x{1F1E6}-\\x{1F1FF}]{2}"

    /** Between two flags of one group: a separator, the globe for "multi" or the dancer for Latin American Spanish. */
    private const val BETWEEN = "(?:[\\s/|,·•+&\uFE0F\u200B-\u200F]|\\x{1F30E}|\\x{1F483}[\\x{1F3FB}-\\x{1F3FF}]?)*"

    private val group = Regex("$FLAG(?:$BETWEEN$FLAG)*")
    private val oneFlag = Regex(FLAG)

    /** 💬, 📝, ✏ or a word for subtitles right before the flags. */
    private val subtitles = Regex("(?:\\x{1F4AC}|\\x{1F4DD}|\\x{270F}|\\bsubs?|\\bsubtitles?|\\bs-titres|\\bsous-titres)[\\s:/|\\[(\uFE0F]*$", RegexOption.IGNORE_CASE)

    /** An add-on's own flag, part of its name ("IlCorsaroViola 🧲🇮🇹"). */
    private val ownFlag = Regex("\\x{1F9F2}\\s*$")

    fun read(stream: Stream): Set<String> = listOfNotNull(stream.title, stream.description).firstNotNullOfOrNull(::firstGroup)?.let(::languages).orEmpty()

    internal fun read(text: String): Set<String> = firstGroup(text)?.let(::languages).orEmpty()

    internal fun afterSubtitleSign(line: String, at: Int): Boolean = subtitles.containsMatchIn(line.substring(maxOf(0, at - 20), at))

    private fun firstGroup(text: String): String? {
        if ('\uD83C' !in text) return null
        for (line in text.lineSequence()) for (found in group.findAll(line)) {
            if (afterSubtitleSign(line, found.range.first)) break
            val before = line.substring(maxOf(0, found.range.first - 20), found.range.first)
            if (!ownFlag.containsMatchIn(before)) return found.value
        }
        return null
    }

    private fun languages(flags: String): Set<String> {
        val countries = oneFlag.findAll(flags).map { flag -> country(flag.value) }.toSet()
        return if (countries.size > MOST) emptySet() else countries.mapNotNull(COUNTRIES::get).toSet()
    }

    /** The two letters are the second halves of the flag's two characters. */
    private fun country(flag: String): String = "${'A' + (flag[1] - '\uDDE6')}${'A' + (flag[3] - '\uDDE6')}"
}
