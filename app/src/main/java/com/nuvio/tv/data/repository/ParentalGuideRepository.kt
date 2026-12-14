package com.nuvio.tv.data.repository

import android.util.Log
import com.nuvio.tv.data.remote.api.ImdbApiParentsGuideCategory
import com.nuvio.tv.data.remote.api.ParentalGuideApi
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolved parental guide data with a single severity per category,
 * determined by the highest-voted severity level from the API.
 */
data class ParentalGuideResult(
    val nudity: String? = null,
    val violence: String? = null,
    val profanity: String? = null,
    val alcohol: String? = null,
    val frightening: String? = null
)

enum class ParentalGuideCategory { NUDITY, VIOLENCE, PROFANITY, ALCOHOL, FRIGHTENING }

data class ParentalGuideEntry(val category: ParentalGuideCategory, val severity: String)

private val severityRank = mapOf("severe" to 0, "moderate" to 1, "mild" to 2)

fun ParentalGuideResult.rankedEntries(): List<ParentalGuideEntry> = listOfNotNull(
    nudity?.let { ParentalGuideEntry(ParentalGuideCategory.NUDITY, it.lowercase()) },
    violence?.let { ParentalGuideEntry(ParentalGuideCategory.VIOLENCE, it.lowercase()) },
    profanity?.let { ParentalGuideEntry(ParentalGuideCategory.PROFANITY, it.lowercase()) },
    alcohol?.let { ParentalGuideEntry(ParentalGuideCategory.ALCOHOL, it.lowercase()) },
    frightening?.let { ParentalGuideEntry(ParentalGuideCategory.FRIGHTENING, it.lowercase()) }
).sortedBy { severityRank[it.severity] ?: 3 }

@Singleton
class ParentalGuideRepository @Inject constructor(
    private val api: ParentalGuideApi
) {
    private val cache = ConcurrentHashMap<String, ParentalGuideResult>()

    suspend fun getParentalGuide(imdbId: String): ParentalGuideResult? {
        if (!imdbId.startsWith("tt")) return null

        cache[imdbId]?.let { return it }

        return try {
            val response = api.getParentsGuide(imdbId)
            if (response.isSuccessful && !response.body()?.parentsGuide.isNullOrEmpty()) {
                val categories = response.body()!!.parentsGuide!!
                val result = mapToResult(categories)
                cache[imdbId] = result
                result
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e("ParentalGuide", "Failed to fetch parental guide for $imdbId", e)
            null
        }
    }

    private fun mapToResult(categories: List<ImdbApiParentsGuideCategory>): ParentalGuideResult {
        val categoryMap = categories.associateBy { it.category.uppercase() }

        return ParentalGuideResult(
            nudity = resolveSeverity(categoryMap["SEXUAL_CONTENT"]),
            violence = resolveSeverity(categoryMap["VIOLENCE"]),
            profanity = resolveSeverity(categoryMap["PROFANITY"]),
            alcohol = resolveSeverity(categoryMap["ALCOHOL_DRUGS"]),
            frightening = resolveSeverity(categoryMap["FRIGHTENING_INTENSE_SCENES"])
        )
    }

    /**
     * Determines the dominant severity level for a category by picking
     * the level with the highest vote count (excluding "none").
     * Returns null if no meaningful votes exist.
     */
    private fun resolveSeverity(category: ImdbApiParentsGuideCategory?): String? {
        if (category == null) return null

        val breakdowns = category.severityBreakdowns ?: return null

        // Find the severity with the most votes, excluding "none"
        val dominant = breakdowns
            .filter { !it.severityLevel.isNullOrBlank() && it.severityLevel.lowercase() != "none" }
            .maxByOrNull { it.voteCount ?: 0 }

        // If "none" has more votes than any other severity, treat as no concern
        val noneVotes = breakdowns
            .firstOrNull { it.severityLevel?.lowercase() == "none" }
            ?.voteCount ?: 0

        val dominantVotes = dominant?.voteCount ?: 0
        if (dominant == null || dominantVotes <= noneVotes) return null

        // A handful of votes where no level has at least half is too thin to show.
        val totalVotes = breakdowns.sumOf { it.voteCount ?: 0 }
        if (totalVotes < MIN_VOTES_WITHOUT_MAJORITY && dominantVotes * 2 < totalVotes) return null

        return dominant.severityLevel?.lowercase()
    }

    private companion object {
        const val MIN_VOTES_WITHOUT_MAJORITY = 10
    }
}
