package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.data.repository.segmentCategory

/**
 * Derive skip intervals from container chapters (MKV/Matroska).
 *
 * Chapter titles are matched case-insensitively. Only titles that are essentially
 * the segment label itself (with an optional number suffix) are matched, to avoid
 * false positives on scene-named chapters like "The Opening" or "Alternate Ending".
 *
 * Matched types: OP/Opening, ED/Ending/Credits, Recap/Previously, Intro.
 * "Intro" is promoted to opening only when no dedicated OP/Opening chapter exists.
 *
 * Titles containing "post-credits", "mid-credits", or "after-credits" are excluded
 * to avoid skipping post-credits scenes.
 */
internal object ChapterSkipIntervals {

    private const val PROVIDER = "chapters"

    private const val MIN_DURATION_SEC = 5.0
    private const val MAX_DURATION_SEC = 240.0 // 4 minutes max for OP/ED/recap
    private const val MAX_CREDITS_DURATION_SEC = 900.0

    // Strict: title must be essentially the label, optionally followed by a number.
    // e.g. "OP", "OP 2", "Opening", "Opening Credits", but NOT "The Opening Scene".
    // A song title may follow the short form, "credits"/"theme" or a number ("OP: Song", "Opening 4 - Song"),
    // but not the bare word: "Opening - The Heist" is a scene.
    private const val SONG_SUFFIX = "(?:(?:\\s*[|:(\"\\u2013\\u2014]|\\s+-).*)?"
    private val OPENING_PATTERN = segmentPattern(short = "op", long = "opening")
    private val ENDING_PATTERN = segmentPattern(short = "ed", long = "ending")
    private val CREDITS_PATTERN = Regex("^\\s*(end|closing)?\\s*credits\\s*$", RegexOption.IGNORE_CASE)
    private val RECAP_PATTERN = Regex("^\\s*(recap|previously(\\s+on.*)?)\\s*$", RegexOption.IGNORE_CASE)
    private val INTRO_PATTERN = Regex("^\\s*intro\\s*$", RegexOption.IGNORE_CASE)

    private fun segmentPattern(short: String, long: String): Regex {
        val label = "(?:$short(?:\\s*(?:credits|theme))?|$long\\s*(?:credits|theme)|$long(?=\\s*\\d))"
        return Regex("^\\s*(?:$label\\s*\\d*$SONG_SUFFIX|$long)\\s*$", RegexOption.IGNORE_CASE)
    }

    private val POST_CREDITS_PATTERN = Regex("(post|mid|after)[\\s-]credits", RegexOption.IGNORE_CASE)

    fun fromChapters(
        chapters: List<PlayerChapter>,
        durationMs: Long
    ): List<SkipInterval> {
        if (chapters.size < 2 || durationMs <= 0L) return emptyList()

        val classified = chapters.mapIndexed { index, chapter ->
            val endMs = if (index + 1 < chapters.size) {
                chapters[index + 1].startMs
            } else {
                durationMs
            }
            ClassifiedChapter(
                chapter = chapter,
                endMs = endMs,
                type = classifyTitle(chapter.title)
            )
        }

        val hasExplicitOpening = classified.any { it.type == ChapterType.OPENING }
        val resolved = if (hasExplicitOpening) {
            classified.map { c ->
                if (c.type == ChapterType.INTRO) c.copy(type = null) else c
            }
        } else {
            classified.map { c ->
                if (c.type == ChapterType.INTRO) c.copy(type = ChapterType.OPENING) else c
            }
        }

        return resolved.mapNotNull { c ->
            val type = c.type ?: return@mapNotNull null
            // Post-credits scenes are classified but excluded from skip intervals.
            if (type == ChapterType.POST_CREDITS) return@mapNotNull null
            val skipType = type.skipIntervalType
            val startSec = c.chapter.startMs / 1000.0
            val endSec = c.endMs / 1000.0
            val duration = endSec - startSec
            if (duration < MIN_DURATION_SEC) return@mapNotNull null
            val maxDuration = if (type == ChapterType.CREDITS) MAX_CREDITS_DURATION_SEC else MAX_DURATION_SEC
            if (duration > maxDuration) return@mapNotNull null
            // Credits this long only count at the end, not as a long title sequence.
            if (duration > MAX_DURATION_SEC && c.chapter.startMs < durationMs / 2) return@mapNotNull null
            SkipInterval(
                startTime = startSec,
                endTime = endSec,
                type = skipType,
                provider = PROVIDER
            )
        }
    }

    private fun classifyTitle(title: String?): ChapterType? {
        if (title.isNullOrBlank()) return null
        // Check post-credits first (before credits pattern would match)
        if (POST_CREDITS_PATTERN.containsMatchIn(title)) return ChapterType.POST_CREDITS
        if (OPENING_PATTERN.matches(title)) return ChapterType.OPENING
        if (ENDING_PATTERN.matches(title)) return ChapterType.ENDING
        if (CREDITS_PATTERN.matches(title)) return ChapterType.CREDITS
        if (RECAP_PATTERN.matches(title)) return ChapterType.RECAP
        if (INTRO_PATTERN.matches(title)) return ChapterType.INTRO
        return null
    }

    private enum class ChapterType(val skipIntervalType: String) {
        OPENING("intro"),
        ENDING("outro"),
        CREDITS("outro"),
        RECAP("recap"),
        INTRO("intro"),
        POST_CREDITS("post-credits"),
    }

    private data class ClassifiedChapter(
        val chapter: PlayerChapter,
        val endMs: Long,
        val type: ChapterType?
    )
}

internal fun mergeSkipIntervals(
    apiIntervals: List<SkipInterval>,
    chapterIntervals: List<SkipInterval>,
    isMovie: Boolean = false
): List<SkipInterval> {
    if (chapterIntervals.isEmpty()) return apiIntervals
    if (apiIntervals.isEmpty()) return chapterIntervals
    // For movies: prefer API entirely when it has data (handles post-credits trimming)
    if (isMovie && apiIntervals.isNotEmpty()) return apiIntervals
    val chosen = LinkedHashMap<String, List<SkipInterval>>()
    for (interval in chapterIntervals) {
        val category = segmentCategory(interval.type) ?: continue
        chosen.putIfAbsent(category, listOf(interval))
    }
    apiIntervals.filter { segmentCategory(it.type) != null }
        .groupBy { segmentCategory(it.type)!! }
        .forEach { (category, intervals) -> chosen.putIfAbsent(category, intervals) }
    val uncategorized = (chapterIntervals + apiIntervals)
        .filter { segmentCategory(it.type) == null }
    return chosen.values.flatten() + uncategorized
}
