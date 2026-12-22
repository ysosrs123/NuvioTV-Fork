package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream

/**
 * Audio languages the Quality rules don't know, read from release names. Full names count anywhere outside the
 * title; three-letter codes only in a run of two or more language codes ("Hin-Tam-Tel", "TAM + TEL + MAL"), because
 * on their own many of them are ordinary words or names (Mal, Ben, Dan, Fin).
 */
object MoreLanguages {
    private val NAMES: Map<String, List<String>> = mapOf(
        "ta" to listOf("tamil"),
        "te" to listOf("telugu"),
        "ml" to listOf("malayalam"),
        "kn" to listOf("kannada"),
        "bn" to listOf("bengali", "bangla"),
        "mr" to listOf("marathi"),
        "pa" to listOf("punjabi"),
        "gu" to listOf("gujarati"),
        "ur" to listOf("urdu"),
        "th" to listOf("thai"),
        "vi" to listOf("vietnamese"),
        "id" to listOf("indonesian"),
        "ms" to listOf("malay"),
        "tl" to listOf("tagalog", "filipino"),
        "tr" to listOf("turkish"),
        "ar" to listOf("arabic"),
        "fa" to listOf("persian", "farsi"),
        "ru" to listOf("russian"),
        "uk" to listOf("ukrainian"),
        "nl" to listOf("dutch"),
        "sv" to listOf("swedish"),
        "no" to listOf("norwegian"),
        "da" to listOf("danish"),
        "fi" to listOf("finnish"),
        "el" to listOf("greek"),
        "hu" to listOf("hungarian"),
        "ro" to listOf("romanian")
    )

    private val CODES: Map<String, String> = mapOf(
        "tam" to "ta", "tel" to "te", "mal" to "ml", "kan" to "kn", "ben" to "bn", "mar" to "mr", "pun" to "pa",
        "guj" to "gu", "urd" to "ur", "tha" to "th", "vie" to "vi", "ind" to "id", "tur" to "tr", "ara" to "ar",
        "rus" to "ru", "ukr" to "uk", "dut" to "nl", "nld" to "nl", "swe" to "sv", "nor" to "no", "dan" to "da",
        "fin" to "fi", "gre" to "el", "hun" to "hu", "rum" to "ro", "ron" to "ro"
    )

    /** Codes that only count beside another language code. Known languages are included so "Hin-Tam" works. */
    private val RUN_CODES = CODES.keys + setOf("hin", "eng", "jpn", "kor", "chi", "spa", "ita", "fre", "ger", "por")

    private val nameRegex: Map<String, Regex> = NAMES.mapValues { (_, words) ->
        Regex("(^|[^a-z])(${words.joinToString("|")})([^a-z]|$)")
    }
    private val runRegex = Regex("(?:^|[^a-z])((?:${RUN_CODES.joinToString("|")})(?:[ ._+/&-]+(?:${RUN_CODES.joinToString("|")}))+)(?=[^a-z]|$)")

    fun read(stream: Stream): Set<String> {
        val parsed = stream.clientResolve?.stream?.raw?.parsed?.languages.orEmpty().map { it.lowercase() }
        val text = DirectDebridStreamFilter.languageSearchText(stream)
        return read(text, parsed)
    }

    fun read(text: String, parsed: List<String> = emptyList()): Set<String> {
        val out = HashSet<String>()
        for ((code, words) in NAMES) if (parsed.any { it == code || it in words }) out += code
        for ((code, regex) in nameRegex) if (regex.containsMatchIn(text)) out += code
        for (run in runRegex.findAll(text)) {
            run.groupValues[1].split(Regex("[ ._+/&-]+")).forEach { token -> CODES[token]?.let { out += it } }
        }
        return out
    }
}
