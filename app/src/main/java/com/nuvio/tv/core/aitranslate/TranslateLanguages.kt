package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskProvider
import java.util.Locale

enum class TranslateTier { HIGH, GOOD, UNTESTED }

/**
 * A language subtitles can be translated into. [style] names the written form subtitles use, because
 * without it models write a regional dialect (Arabic) or the wrong script or variant.
 */
data class TranslateLanguage(
    val code: String,
    val englishName: String,
    val tier: TranslateTier,
    val style: String? = null,
    val best: AskProvider? = null,
    val weakOn: Set<AskProvider> = emptySet()
) {
    val promptName: String get() = style ?: englishName
}

object TranslateLanguages {
    /** A language added later without a judged result is held back until it is checked. */
    const val OFFER_UNTESTED = false

    private val G = AskProvider.GEMINI
    private val L = AskProvider.CHATGPT
    private val geminiWeak = setOf(G)
    private val lunaWeak = setOf(L)

    val all: List<TranslateLanguage> = listOf(
        TranslateLanguage("sq", "Albanian", TranslateTier.HIGH, best = G, weakOn = lunaWeak),
        TranslateLanguage(
            "ar", "Arabic", TranslateTier.HIGH,
            style = "Arabic in Modern Standard Arabic (fusha), as used in professional Arabic subtitles, not a regional dialect",
            best = L, weakOn = geminiWeak
        ),
        TranslateLanguage("bn", "Bengali", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("pt-BR", "Brazilian Portuguese", TranslateTier.HIGH, style = "Brazilian Portuguese"),
        TranslateLanguage("bg", "Bulgarian", TranslateTier.HIGH, best = L),
        TranslateLanguage("hr", "Croatian", TranslateTier.HIGH, best = G),
        TranslateLanguage("cs", "Czech", TranslateTier.HIGH, best = L),
        TranslateLanguage("da", "Danish", TranslateTier.HIGH, best = G),
        TranslateLanguage("nl", "Dutch", TranslateTier.HIGH),
        TranslateLanguage("et", "Estonian", TranslateTier.HIGH, best = G, weakOn = lunaWeak),
        TranslateLanguage("pt", "European Portuguese", TranslateTier.HIGH, style = "European Portuguese (as written in Portugal), not Brazilian Portuguese"),
        TranslateLanguage("fi", "Finnish", TranslateTier.HIGH, best = L),
        TranslateLanguage("fr", "French", TranslateTier.HIGH),
        TranslateLanguage("de", "German", TranslateTier.HIGH, best = G),
        TranslateLanguage("el", "Greek", TranslateTier.HIGH, best = L),
        TranslateLanguage("he", "Hebrew", TranslateTier.HIGH),
        TranslateLanguage("hi", "Hindi", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("is", "Icelandic", TranslateTier.HIGH),
        TranslateLanguage("id", "Indonesian", TranslateTier.HIGH, best = L),
        TranslateLanguage("it", "Italian", TranslateTier.HIGH),
        TranslateLanguage("ja", "Japanese", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("ko", "Korean", TranslateTier.HIGH, best = G, weakOn = lunaWeak),
        TranslateLanguage("lt", "Lithuanian", TranslateTier.HIGH, best = L),
        TranslateLanguage("ms", "Malay", TranslateTier.HIGH),
        TranslateLanguage("no", "Norwegian", TranslateTier.HIGH, style = "Norwegian (Bokmål)"),
        TranslateLanguage("fa", "Persian", TranslateTier.HIGH, best = G),
        TranslateLanguage("pl", "Polish", TranslateTier.HIGH, best = G, weakOn = lunaWeak),
        TranslateLanguage("ro", "Romanian", TranslateTier.HIGH),
        TranslateLanguage("ru", "Russian", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("sr", "Serbian", TranslateTier.HIGH, style = "Serbian in Cyrillic script", best = G),
        TranslateLanguage("sk", "Slovak", TranslateTier.HIGH, best = L),
        TranslateLanguage("sl", "Slovenian", TranslateTier.HIGH),
        TranslateLanguage("sv", "Swedish", TranslateTier.HIGH),
        TranslateLanguage("zh-Hant", "Traditional Chinese", TranslateTier.HIGH, style = "Traditional Chinese (as used in Taiwan)", best = L),
        TranslateLanguage("tr", "Turkish", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("uk", "Ukrainian", TranslateTier.HIGH, best = L, weakOn = geminiWeak),
        TranslateLanguage("ur", "Urdu", TranslateTier.HIGH, best = L),
        TranslateLanguage("hu", "Hungarian", TranslateTier.GOOD),
        TranslateLanguage("ml", "Malayalam", TranslateTier.GOOD),
        TranslateLanguage("zh-Hans", "Simplified Chinese", TranslateTier.GOOD, style = "Simplified Chinese (as used in mainland China)"),
        TranslateLanguage("es", "Spanish", TranslateTier.GOOD, style = "Spanish (neutral Latin American Spanish, as used in subtitles)", best = G, weakOn = lunaWeak),
        TranslateLanguage("es-ES", "European Spanish", TranslateTier.GOOD, style = "European Spanish (as written in Spain)", best = G, weakOn = lunaWeak),
        TranslateLanguage("th", "Thai", TranslateTier.GOOD),
        TranslateLanguage("vi", "Vietnamese", TranslateTier.GOOD, best = G, weakOn = lunaWeak),
        TranslateLanguage("ca", "Catalan", TranslateTier.HIGH),
        TranslateLanguage("te", "Telugu", TranslateTier.HIGH, best = L),
        TranslateLanguage("mr", "Marathi", TranslateTier.HIGH, best = L),
        TranslateLanguage("lv", "Latvian", TranslateTier.HIGH, best = L),
        TranslateLanguage("mk", "Macedonian", TranslateTier.HIGH, best = L),
        TranslateLanguage("bs", "Bosnian", TranslateTier.HIGH, style = "Bosnian in Latin script", best = G),
        TranslateLanguage("ta", "Tamil", TranslateTier.GOOD, best = L, weakOn = geminiWeak),
        TranslateLanguage("kn", "Kannada", TranslateTier.GOOD, best = L),
        TranslateLanguage("fil", "Filipino", TranslateTier.GOOD, best = G),
        TranslateLanguage("sw", "Swahili", TranslateTier.GOOD, best = L),
    )

    val offered: List<TranslateLanguage>
        get() = if (OFFER_UNTESTED) all else all.filter { it.tier != TranslateTier.UNTESTED }

    /**
     * The language a subtitle preference such as "pt-br", "por", "zh-TW" or "chi" stands for, or null when
     * it is not one subtitles can be translated into.
     */
    fun forPreference(preference: String?): TranslateLanguage? {
        val raw = preference?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        val code = when (raw) {
            "pt-br", "pob", "pb", "ptbr" -> "pt-BR"
            "pt", "pt-pt", "por" -> "pt"
            "zh-tw", "zh-hk", "zh-hant", "zht", "cht" -> "zh-Hant"
            "zh", "zh-cn", "zh-hans", "chi", "zho", "chs" -> "zh-Hans"
            "es-es", "spa-es" -> "es-ES"
            "es", "spa", "es-419", "es-mx", "es-la", "ea" -> "es"
            "nb", "nn", "nob", "nno", "nor" -> "no"
            "tl", "tgl", "fil" -> "fil"
            "iw" -> "he"
            "in" -> "id"
            else -> {
                val base = raw.substringBefore('-')
                if (base.length == 3) threeLetter[base] ?: base else base
            }
        }
        return offered.firstOrNull { it.code == code }
    }

    private val threeLetter = mapOf(
        "sqi" to "sq", "alb" to "sq", "ara" to "ar", "ben" to "bn", "bul" to "bg", "hrv" to "hr", "ces" to "cs", "cze" to "cs",
        "dan" to "da", "nld" to "nl", "dut" to "nl", "est" to "et", "fin" to "fi", "fra" to "fr", "fre" to "fr", "deu" to "de",
        "ger" to "de", "ell" to "el", "gre" to "el", "heb" to "he", "hin" to "hi", "isl" to "is", "ice" to "is", "ind" to "id",
        "ita" to "it", "jpn" to "ja", "kor" to "ko", "lit" to "lt", "msa" to "ms", "may" to "ms", "fas" to "fa", "per" to "fa",
        "pol" to "pl", "ron" to "ro", "rum" to "ro", "rus" to "ru", "srp" to "sr", "scc" to "sr", "slk" to "sk", "slo" to "sk",
        "slv" to "sl", "swe" to "sv", "tur" to "tr", "ukr" to "uk", "urd" to "ur", "hun" to "hu", "mal" to "ml", "tha" to "th",
        "vie" to "vi", "cat" to "ca", "tam" to "ta", "tel" to "te", "kan" to "kn", "mar" to "mr", "swa" to "sw", "lav" to "lv",
        "mkd" to "mk", "mac" to "mk", "bos" to "bs", "eng" to "en"
    )

    private val ENGLISH_WORDS = setOf(
        "the", "you", "i", "to", "a", "and", "it", "is", "that", "what", "of", "in", "me", "we", "this", "don't",
        "i'm", "it's", "your", "for", "no", "yes", "he", "she", "they", "be", "have", "do", "are", "was", "not", "my"
    )

    /**
     * Whether subtitle lines read as English: a media server or add-on can label a Finnish file as English.
     * Common English words make up a fair share of any English dialogue and almost none of other languages.
     */
    fun looksEnglish(lines: List<String>): Boolean {
        val words = lines.asSequence().take(400)
            .flatMap { it.replace("<br>", " ").lowercase().split(' ', ',', '.', '?', '!', '-', '"').asSequence() }
            .filter { it.isNotBlank() }
            .toList()
        if (words.size < 60) return true
        return words.count { it in ENGLISH_WORDS } >= words.size * 0.12
    }

    /** True when a subtitle's language tag is English, the language translations start from. */
    fun isEnglish(lang: String?): Boolean {
        val raw = lang?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-') ?: return false
        val base = raw.substringBefore('-')
        return base == "en" || base == "eng" || raw == "english"
    }

    /**
     * The service to translate into [language] with, from those the viewer has keys for: the one the
     * language does best with, then GPT-6 Luna, Gemini, Claude and Groq. An OpenRouter key stands in for
     * Luna and Gemini when there is no direct key for them. A service that was weak in that language, and
     * Groq, whose models translated worst overall, are used only when nothing else is available.
     */
    fun serviceFor(language: TranslateLanguage, available: Set<AskProvider>): AskProvider? {
        val order = buildList {
            language.best?.let(::add)
            addAll(listOf(AskProvider.CHATGPT, AskProvider.GEMINI, AskProvider.CLAUDE, AskProvider.GROQ))
        }.distinct()
        fun usable(provider: AskProvider): AskProvider? = when {
            provider in available -> provider
            provider in OPENROUTER_RUNS && AskProvider.OPENROUTER in available -> AskProvider.OPENROUTER
            else -> null
        }
        return order.firstOrNull { it !in language.weakOn && it != AskProvider.GROQ && usable(it) != null }?.let(::usable)
            ?: order.firstOrNull { it != AskProvider.GROQ && usable(it) != null }?.let(::usable)
            ?: order.firstNotNullOfOrNull(::usable)
    }

    private val OPENROUTER_RUNS = setOf(AskProvider.CHATGPT, AskProvider.GEMINI)
}
