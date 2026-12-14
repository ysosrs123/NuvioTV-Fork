package com.nuvio.tv.core.scout

import android.content.Context
import org.json.JSONObject
import java.util.Locale

private const val KEYWORDS_FILE = "scout_keywords.json"
private val LATIN_AMERICA = setOf("MX", "AR", "CO", "CL", "PE", "VE", "EC", "GT", "CU", "BO", "DO", "HN", "PY", "SV", "NI", "CR", "PA", "UY", "PR", "US", "419")
private val TRADITIONAL = setOf("TW", "HK", "MO")

/** Languages whose "you love this person and ..." sentence needs a different form of the keyword than the plain one. */
private val OTHER_FORM_WITH_PERSON = setOf("sl", "hr", "bs", "sr", "ru", "uk", "lt", "el", "iw")

/** Languages whose keyword names keep the same form outside the reason sentence, as in a row name "Drama: ...". */
private val SAME_FORM_ANYWHERE = setOf("en", "nl", "da", "no", "sv", "fr", "it", "es", "pt", "ja", "zh", "vi", "in")

/** The names a keyword list is looked up by for an app language, most specific first. */
internal fun scoutKeywordLanguages(locale: Locale): List<String> {
    val language = when (val code = locale.language) {
        "id" -> "in"
        "he" -> "iw"
        "nb", "nn" -> "no"
        else -> code
    }
    val country = locale.country
    return buildList {
        when (language) {
            "es" -> if (country in LATIN_AMERICA) add("es-419")
            "sr" -> if (locale.script == "Latn") add("sr-Latn")
            "zh" -> add(if (locale.script == "Hant" || country in TRADITIONAL) "zh-TW" else "zh-CN")
            "pt" -> if (country.isNotBlank()) add("pt-$country")
        }
        add(language)
    }.distinct()
}

/**
 * TMDB keywords in the app's language, for the reason under a pick. Only keywords on the bundled list are named at
 * all, so a mood tag or a sensitive subject never shows up as "Because you like ...".
 */
class ScoutKeywordNames(private val names: Map<String, Map<String, String>>) {
    /** The name as it reads after a colon, or null in languages where the reason sentence changes its form. */
    fun standalone(keyword: String, locale: Locale): String? =
        if (scoutKeywordLanguages(locale).last() in SAME_FORM_ANYWHERE) name(keyword, locale) else null

    /** The name for the sentence that also names a loved person, or null where the language needs another form there. */
    fun withPerson(keyword: String, locale: Locale): String? =
        if (scoutKeywordLanguages(locale).last() in OTHER_FORM_WITH_PERSON) null else name(keyword, locale)

    fun keywords(): Set<String> = names.keys

    fun name(keyword: String, locale: Locale): String? {
        val forKeyword = names[keyword.trim().lowercase()] ?: return null
        return scoutKeywordLanguages(locale).firstNotNullOfOrNull { forKeyword[it]?.takeIf(String::isNotBlank) }
    }

    companion object {
        @Volatile private var loaded: ScoutKeywordNames? = null

        fun parse(text: String): ScoutKeywordNames {
            val root = JSONObject(text)
            val names = HashMap<String, Map<String, String>>()
            root.keys().forEach { keyword ->
                val languages = root.getJSONObject(keyword)
                names[keyword] = languages.keys().asSequence().associateWith { languages.getString(it) }
            }
            return ScoutKeywordNames(names)
        }

        fun of(context: Context): ScoutKeywordNames = loaded ?: synchronized(this) {
            loaded ?: (runCatching { parse(context.assets.open(KEYWORDS_FILE).bufferedReader().use { it.readText() }) }
                .getOrDefault(ScoutKeywordNames(emptyMap()))).also { loaded = it }
        }
    }
}
