package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream

/**
 * The audio languages a source gives away. [named] comes from the release tags alone, sure enough to count against a
 * source; [heard] adds every other mention, which only ever speaks for one. [original] is a release that says it keeps
 * the original sound (VOSTFR), [several] one that says it has more than one track without naming them.
 */
data class SpokenLanguages(
    val named: Set<String> = emptySet(),
    val heard: Set<String> = emptySet(),
    val original: Boolean = false,
    val several: Boolean = false
) {
    /** True when the source names its languages and [wanted] has none of them. */
    fun foreignTo(wanted: Set<String>): Boolean =
        wanted.isNotEmpty() && named.isNotEmpty() && !original && !several && (named + heard).none { spokenCode(it) in wanted }
}

/** One code for each spoken language: regions and older codes go, Latin American Spanish counts as Spanish. */
internal fun spokenCode(code: String): String = when (val base = code.trim().lowercase().substringBefore('-').substringBefore('_')) {
    "la" -> "es"
    "br", "pob" -> "pt"
    "cn", "yue", "cmn" -> "zh"
    "iw" -> "he"
    "in" -> "id"
    "nb", "nn" -> "no"
    "fil" -> "tl"
    else -> base
}

/** Reads [SpokenLanguages] from release names, leaving out titles, episode titles and subtitles. */
object SpokenLanguageReader {
    private val NAMES: Map<String, String> = buildMap {
        fun of(code: String, words: String) = words.split(' ').forEach { put(it, code) }
        of("en", "english ingles inglés inglese anglais englisch")
        of("fr", "french truefrench vff vfq vfi vf2 français francais frances francés francese französisch")
        of("de", "german deutsch aleman alemán tedesco allemand")
        of("it", "italian italiano")
        of("es", "spanish espanol español castellano")
        of("la", "latino")
        of("pt", "portuguese portugues português dublado")
        of("pl", "polish polaco lektor pldub dubpl")
        of("cs", "czech")
        of("sk", "slovak")
        of("hu", "hungarian magyar")
        of("nl", "dutch flemish gesproken")
        of("tr", "turkish turkce türkçe dublaj")
        of("ko", "korean coreano")
        of("ja", "japanese japones japonés giapponese")
        of("zh", "chinese mandarin cantonese")
        of("he", "hebrew hebdub")
        of("hi", "hindi")
        of("bg", "bulgarian")
        of("hr", "croatian")
        of("sr", "serbian")
        of("sl", "slovenian")
        of("lt", "lithuanian")
        of("lv", "latvian")
        of("et", "estonian")
        of("is", "icelandic")
        of("ta", "tamil")
        of("te", "telugu")
        of("ml", "malayalam")
        of("kn", "kannada")
        of("bn", "bengali bangla")
        of("mr", "marathi")
        of("pa", "punjabi")
        of("gu", "gujarati")
        of("ur", "urdu")
        of("th", "thai")
        of("vi", "vietnamese")
        of("id", "indonesian")
        of("ms", "malay")
        of("tl", "tagalog filipino")
        of("ar", "arabic")
        of("fa", "persian farsi")
        of("ru", "russian ruso russo")
        of("uk", "ukrainian")
        of("sv", "swedish")
        of("no", "norwegian")
        of("da", "danish")
        of("fi", "finnish")
        of("el", "greek")
        of("ro", "romanian")
    }

    private val CODES: Map<String, String> = mapOf(
        "eng" to "en", "ita" to "it", "ger" to "de", "deu" to "de", "fre" to "fr", "fra" to "fr", "spa" to "es", "esp" to "es",
        "por" to "pt", "pol" to "pl", "rus" to "ru", "ukr" to "uk", "hin" to "hi", "jpn" to "ja", "jap" to "ja", "kor" to "ko",
        "tur" to "tr", "cze" to "cs", "hun" to "hu", "dut" to "nl", "nld" to "nl", "swe" to "sv", "nor" to "no", "dan" to "da",
        "fin" to "fi", "tam" to "ta", "tel" to "te", "mal" to "ml", "kan" to "kn", "ben" to "bn", "mar" to "mr", "pun" to "pa",
        "guj" to "gu", "urd" to "ur", "tha" to "th", "vie" to "vi", "ind" to "id", "ara" to "ar", "gre" to "el", "rum" to "ro",
        "ron" to "ro", "chi" to "zh", "heb" to "he"
    )

    /** Names and words as well, so these only count beside another language. */
    private val ONLY_BESIDE = setOf("por", "nor", "dan", "fin", "tel", "mal", "kan", "ben", "mar", "pun", "ind", "chi", "tam")

    /** Two letters count in capitals only. */
    private val SHORT = mapOf("PL" to "pl", "CZ" to "cs", "VF" to "fr")

    private val SUBTITLES = words(
        "sub subs subbed subtitle subtitles subtitled subtitulado subtitulada legendas legenda legendado napisy softsub softsubs " +
            "hardsub hardsubs vost vose stfr"
    )
    private val KEEPS_ORIGINAL = words("vostfr vost vose omu legendado subtitulado")
    private val SEVERAL = Regex("multi\\d*|dual|bilingual|multiaudio|dualaudio")

    /** What may stand between the year or episode and the resolution without being part of an episode title. */
    private val TAGS = SUBTITLES + KEEPS_ORIGINAL + words(
        "repack proper rerip real internal extended uncut unrated remastered imax hybrid limited complete dubbed dub multi dual audio " +
            "dl ml custom remux criterion theatrical directors director s cut edition version final hdr dv sdr amzn nf dsnp atvp hmax max " +
            "hulu pcok pmtp nordic subfrench hc"
    )

    private val TECH = Regex(
        "(?<![a-z0-9])(?:2160p|1440p|1080[pi]|720p|576p|480p|uhd|web[ ._-]?dl|web[ ._-]?rip|blu-?ray|bdrip|brrip|bdremux|remux|dvdrip|hdtv|" +
            "hdrip|x26[45]|h[ ._]?26[45]|hevc|xvid|divx|av1|10bit|aac|e?ac-?3|ddp?[ ._]?[257][ ._][01]|dts|truehd)(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val ANCHOR = Regex(
        "(?<![a-z0-9])(?:(?:19|20)\\d\\d|s\\d{1,2}(?:[ ._-]?e\\d{1,4})?|\\d{1,2}x\\d{2,3}|season[ ._-]?\\d{1,2})(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val WORD = Regex("[\\p{L}\\p{N}]+")
    private val EPISODE_OR_NUMBER = Regex("e?\\d+")

    /** "[EN+AR]", as Radarr and Sonarr write the sound. */
    private val BRACKETS = Regex("\\[([A-Z]{2}(?:\\+[A-Z]{2})*)\\]")
    private val BRACKET_CODES = NAMES.values.toSet() - "la"

    /** The languages after a subtitle sign (💬, 📝, ✏). */
    private val AFTER_SUBTITLE_SIGN =
        Regex("(?:\\x{1F4AC}|\\x{1F4DD}|\\x{270F})\\x{FE0F}?[ \\t]*(?:\\p{L}+(?:[ \\t]*[/|,·•][ \\t]*\\p{L}+)*)?")

    fun read(stream: Stream): SpokenLanguages {
        val read = DirectDebridStreamFilter.streamTexts(stream).map(::read)
        val parsed = stream.clientResolve?.stream?.raw?.parsed?.languages.orEmpty().mapNotNull {
            val word = it.trim().lowercase()
            NAMES[word] ?: CODES[word] ?: word.takeIf { code -> code.length == 2 }
        }
        return SpokenLanguages(
            named = read.flatMapTo(HashSet()) { it.named },
            heard = read.flatMapTo(HashSet()) { it.heard } + parsed + FlagLanguages.read(stream),
            original = read.any { it.original },
            several = read.any { it.several }
        )
    }

    internal fun read(text: String): SpokenLanguages {
        val named = HashSet<String>()
        val heard = HashSet<String>()
        var original = false
        var several = false
        for (raw in text.lineSequence()) {
            val line = Line(AFTER_SUBTITLE_SIGN.replace(raw) { " ".repeat(it.value.length) })
            if (line.words.any { it.lower in KEEPS_ORIGINAL }) original = true
            for (index in line.words.indices) if (line.isSure(index)) heard += line.languages[index]!!
            val anchor = ANCHOR.findAll(line.text).lastOrNull { TECH.find(line.text, it.range.last + 1) != null }
            val tagsFrom = anchor?.let { it.range.last + 1 } ?: TECH.find(line.text)?.range?.first ?: continue
            val techFrom = TECH.find(line.text, tagsFrom)?.range?.first ?: continue
            val between = line.words.indices.filter { line.words[it].from in tagsFrom until techFrom }
            val onlyTags = between.all { line.languages[it] != null || line.words[it].lower in TAGS || EPISODE_OR_NUMBER.matches(line.words[it].lower) }
            // An episode title may stand here: beside other words only "FRENCH" and "iTALiAN" count, not "French".
            val mixedCase = line.text.substring(0, techFrom).any { it.isLowerCase() }
            for (index in line.words.indices) {
                val word = line.words[index]
                if (word.from < tagsFrom) continue
                if (SEVERAL.matches(word.lower) || word.lower == "dl" && index > 0 && line.words[index - 1].lower != "web") several = true
                if (!line.isSure(index)) continue
                if (word.from >= techFrom || onlyTags || mixedCase && word.capitals >= 2) named += line.languages[index]!!
            }
            for (found in BRACKETS.findAll(line.text, techFrom)) {
                found.groupValues[1].lowercase().split('+').filterTo(named) { it in BRACKET_CODES }
            }
        }
        return SpokenLanguages(named, heard, original, several)
    }

    private fun words(list: String): Set<String> = list.split(' ').toSet()

    private class Word(val text: String, val from: Int) {
        val lower = text.lowercase()
        val capitals = text.count { it.isUpperCase() }
        val end = from + text.length
    }

    private class Line(val text: String) {
        val words = WORD.findAll(text).map { Word(it.value, it.range.first) }.toList()
        val languages = words.map { NAMES[it.lower] ?: CODES[it.lower] ?: SHORT[it.text] }
        private val subtitles = BooleanArray(words.size)

        init {
            // "SUB ITA" names the subtitles after the word, "French Subs" those before it.
            for (index in words.indices) {
                if (words[index].lower !in SUBTITLES) continue
                var next = index + 1
                while (next < words.size && languages[next] != null) subtitles[next++] = true
                if (next > index + 1) continue
                var before = index - 1
                while (before >= 0 && languages[before] != null) subtitles[before--] = true
            }
        }

        fun isSure(index: Int): Boolean {
            if (languages[index] == null || subtitles[index]) return false
            val word = words[index]
            if (word.lower in NAMES || word.text in SHORT) return true
            return word.capitals >= 2 && word.lower !in ONLY_BESIDE || besideAnother(index)
        }

        private fun besideAnother(index: Int): Boolean {
            fun counts(other: Int) = other in words.indices && languages[other] != null && !subtitles[other]
            return counts(index - 1) && words[index].from - words[index - 1].end <= NEAR ||
                counts(index + 1) && words[index + 1].from - words[index].end <= NEAR
        }
    }

    private const val NEAR = 3
}
