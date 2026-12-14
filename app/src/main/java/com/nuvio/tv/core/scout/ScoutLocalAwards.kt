package com.nuvio.tv.core.scout

import android.content.Context
import org.json.JSONObject

private const val AWARDS_FILE = "scout_awards.json"
private const val AWARD_LANGUAGE_SHARE = 0.15

/** A country's own film awards: the lists behind its tile, and where and in which languages it counts as local. */
data class ScoutLocalAward(val sliceId: String, val lists: List<String>, val countries: Set<String>, val languages: Set<String>)

private val INDIAN = setOf("hi", "ta", "te", "ml", "kn", "bn", "mr", "pa", "gu")

val SCOUT_LOCAL_AWARDS: List<ScoutLocalAward> = listOf(
    ScoutLocalAward("award_aacta", listOf("aacta_best_film"), setOf("AU"), emptySet()),
    ScoutLocalAward("award_cesar", listOf("cesar_best_film"), setOf("FR", "BE"), setOf("fr")),
    ScoutLocalAward("award_goya", listOf("goya_best_film"), setOf("ES"), setOf("es")),
    ScoutLocalAward("award_david", listOf("david_best_film"), setOf("IT"), setOf("it")),
    ScoutLocalAward("award_german", listOf("german_best_film"), setOf("DE", "AT", "CH"), setOf("de")),
    ScoutLocalAward("award_japan_academy", listOf("japan_academy_picture"), setOf("JP"), setOf("ja")),
    ScoutLocalAward("award_korea", listOf("blue_dragon_best_film", "baeksang_best_film"), setOf("KR"), setOf("ko")),
    ScoutLocalAward("award_golden_horse", listOf("golden_horse_best_film"), setOf("TW", "HK"), setOf("zh", "cn")),
    ScoutLocalAward("award_india", listOf("filmfare_best_film", "national_award_india_feature"), setOf("IN"), INDIAN),
    ScoutLocalAward("award_ariel", listOf("ariel_best_picture"), setOf("MX"), emptySet()),
    ScoutLocalAward("award_guldbagge", listOf("guldbagge_best_film"), setOf("SE"), setOf("sv")),
    ScoutLocalAward("award_denmark", listOf("bodil_best_danish", "robert_best_danish"), setOf("DK"), setOf("da")),
    ScoutLocalAward("award_amanda", listOf("amanda_best_film"), setOf("NO"), setOf("no", "nb")),
    ScoutLocalAward("award_jussi", listOf("jussi_best_film"), setOf("FI"), setOf("fi")),
    ScoutLocalAward("award_canada", listOf("canadian_screen_best_film"), setOf("CA"), emptySet()),
    ScoutLocalAward("award_hong_kong", listOf("hk_film_award_best_film"), setOf("HK", "MO"), setOf("cn")),
    ScoutLocalAward("award_golden_rooster", listOf("golden_rooster_best_film"), setOf("CN"), setOf("zh")),
    ScoutLocalAward("award_silver_condor", listOf("silver_condor_best_film"), setOf("AR"), emptySet()),
    ScoutLocalAward("award_grande_otelo", listOf("grande_otelo_best_film"), setOf("BR"), setOf("pt"))
)

/**
 * The local awards that matter to this viewer: the box's own country's, and those of any non-English language that
 * carries a real share of what the profile watches.
 */
fun scoutRelevantAwards(region: String, languageShares: Map<String, Double>): List<ScoutLocalAward> {
    val code = region.uppercase()
    val languages = languageShares.filter { (language, share) -> language != "en" && share >= AWARD_LANGUAGE_SHARE }.keys
    return SCOUT_LOCAL_AWARDS.filter { award -> code in award.countries || award.languages.any { it in languages } }
}

/** Every title on those awards' lists, winners and nominees, as pick keys. */
fun scoutAwardKeys(awards: List<ScoutLocalAward>, lists: Map<String, ScoutAwardLists>): Set<String> =
    awards.flatMap { it.lists }.mapNotNull { lists[it] }.flatMapTo(HashSet()) { list ->
        (list.wonMovies + list.nominatedMovies).map { "movie:$it" } + (list.wonSeries + list.nominatedSeries).map { "tv:$it" }
    }

/** Winners first, newest first, one list after another in turn; a title shared by two lists comes once. */
fun scoutAwardWinners(awards: List<ScoutLocalAward>, lists: Map<String, ScoutAwardLists>): List<Pair<Int, Boolean>> =
    interleavedOnce(awards.flatMap { it.lists }.mapNotNull { lists[it] }.map { list ->
        list.wonMovies.map { it to false } + list.wonSeries.map { it to true }
    }) { it }

/** Local award tiles lead the Acclaim page where the box is in their country; everything else keeps its place. */
fun scoutAcclaimOrder(slices: List<ScoutSlice>, region: String): List<ScoutSlice> {
    val own = SCOUT_LOCAL_AWARDS.filter { region.uppercase() in it.countries }.map { it.sliceId }.toSet()
    return slices.filter { it.id in own } + slices.filter { it.id !in own }
}

object ScoutAwardFile {
    @Volatile private var loaded: Map<String, ScoutAwardLists>? = null

    fun parse(text: String): Map<String, ScoutAwardLists> {
        val awards = JSONObject(text).getJSONObject("awards")
        fun ints(side: JSONObject?, name: String): List<Int> {
            val list = side?.optJSONArray(name) ?: return emptyList()
            return List(list.length()) { list.getInt(it) }
        }
        return awards.keys().asSequence().associateWith { key ->
            val award = awards.getJSONObject(key)
            val won = award.optJSONObject("won")
            val nominated = award.optJSONObject("nominated")
            ScoutAwardLists(ints(won, "movie"), ints(won, "tv"), ints(nominated, "movie"), ints(nominated, "tv"))
        }
    }

    fun of(context: Context): Map<String, ScoutAwardLists> = loaded ?: synchronized(this) {
        loaded ?: runCatching { parse(context.assets.open(AWARDS_FILE).bufferedReader().use { it.readText() }) }
            .getOrDefault(emptyMap()).also { loaded = it }
    }
}
