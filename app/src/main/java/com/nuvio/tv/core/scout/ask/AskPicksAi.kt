package com.nuvio.tv.core.scout.ask

internal const val ASK_SORT_CANDIDATES = 100
internal const val ASK_MAX_SUMMARY = 400
internal const val ASK_MIN_TAGS = 2
internal const val ASK_MAX_TAGS = 6
private val LIST_YEAR = Regex("\\s*\\(\\d{4}\\)\\s*(movie|series)?\\s*$")

data class AskCandidate(val key: String, val title: String, val year: Int?, val isSeries: Boolean, val originalLanguage: String? = null)

/** A title's original language in English words, so the AI need not guess from a translated name. */
internal fun askLanguageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() }?.let { com.nuvio.tv.core.scout.scoutLanguageLocale(it).getDisplayLanguage(java.util.Locale.ENGLISH).takeIf { name -> name.isNotBlank() && name != it } }

data class AskRanked(val key: String, val reason: String)

private fun tasteLines(taste: AskTaste) = buildString {
    taste.summary?.takeIf { it.isNotBlank() }?.let { append("\nThe viewer's taste in their own words: ").append(it.take(ASK_MAX_SUMMARY)) }
    taste.likedTitles.take(ASK_MAX_LIKED).takeIf { it.isNotEmpty() }?.let {
        append("\nTitles the viewer liked: ").append(it.joinToString("; "))
    }
    taste.dislikedTitles.take(ASK_MAX_DISLIKED).takeIf { it.isNotEmpty() }?.let {
        append("\nTitles the viewer did not like: ").append(it.joinToString("; "))
    }
    taste.leaveOutGenres.takeIf { it.isNotEmpty() }?.let {
        append("\nGenres the viewer leaves out: ").append(it.joinToString(", "))
    }
}

internal fun buildSortPrompt(candidates: List<AskCandidate>, taste: AskTaste, answerLanguage: String): AskPrompt {
    val system = """
        You sort film and series suggestions for one viewer of a TV app. Answer with JSON only, in this shape:
        {"rowName":"","includeSeen":false,"titles":[{"title":"...","year":1999,"type":"movie","reason":"..."}]}
        - Choose the $ASK_MAX_TITLES titles from the list that best fit this viewer, best first.
        - Only titles from the list. title: only the name before the | sign, copied exactly. Never add a title that is not on the list.
        - reason: one short sentence, at most 15 words, in $answerLanguage, saying why it suits this viewer. Do not mention the list.
        - Prefer a varied selection over many of the same kind. Avoid what the viewer did not like.
        - Titles come from many countries. Judge a title by what it is, not by how well known it is in English-speaking countries.
    """.trimIndent()
    val user = buildString {
        append("The list:\n")
        candidates.take(ASK_SORT_CANDIDATES).forEach { candidate ->
            append(candidate.title).append(" | ")
            candidate.year?.let { append(it).append(" | ") }
            append(if (candidate.isSeries) "series" else "movie")
            askLanguageName(candidate.originalLanguage)?.let { append(" | ").append(it) }
            append('\n')
        }
        append(tasteLines(taste).trimStart())
    }
    return AskPrompt(system, user)
}

internal fun buildSummaryPrompt(taste: AskTaste, answerLanguage: String): AskPrompt {
    val system = """
        You describe one viewer's taste in films and series for a TV app. Answer with JSON only, in this shape:
        {"rowName":"...","includeSeen":false,"titles":[]}
        - rowName: the description, at most 35 words, in $answerLanguage, plain and specific, about tone, pace and themes.
        - Say what they avoid if their dislikes show it. Do not list the titles. Do not guess at anything personal about the viewer.
    """.trimIndent()
    return AskPrompt(system, tasteLines(taste).trimStart())
}

internal fun buildMoodPrompt(mood: String, candidates: List<AskCandidate>): AskPrompt {
    val system = """
        You check that films and series really fit the mood a viewer picked in a TV app. Answer with JSON only, in this shape:
        {"rowName":"1,4,7","includeSeen":false,"titles":[]}
        - rowName: the numbers of the titles to keep, separated by commas. Use only numbers on the list.
        - Keep a title only if its main feel delivers the mood for a typical viewer. Judge the whole title, not one subplot or episode.
    """.trimIndent()
    val user = buildString {
        append("Mood: ").append(mood).append('\n')
        candidates.forEachIndexed { index, candidate ->
            append(index + 1).append(". ").append(candidate.title)
            candidate.year?.let { append(" (").append(it).append(")") }
            append(if (candidate.isSeries) " - series" else " - movie")
            askLanguageName(candidate.originalLanguage)?.let { append(", ").append(it) }
            append('\n')
        }
    }
    return AskPrompt(system, user)
}

internal fun buildTagPrompt(candidates: List<AskCandidate>, tags: List<String>): AskPrompt {
    val system = """
        You tag films and series for the suggestions of a TV app. Answer with JSON only, in this shape:
        {"rowName":"","includeSeen":false,"titles":[{"title":"1","year":0,"type":"movie","reason":"friendship, revenge, small town"}]}
        - One entry for each numbered title you know well. title: its number. reason: 3 to 6 tags that describe what the title is about and how it feels, separated by commas.
        - Use only tags from the tag list, copied exactly. Leave out a title you do not know. Never guess.
    """.trimIndent()
    val user = buildString {
        append("Tags: ").append(tags.joinToString(", ")).append("\n\nTitles:\n")
        candidates.forEachIndexed { index, candidate ->
            append(index + 1).append(". ").append(candidate.title)
            candidate.year?.let { append(" (").append(it).append(")") }
            append(if (candidate.isSeries) " - series" else " - movie")
            askLanguageName(candidate.originalLanguage)?.let { append(", ").append(it) }
            append('\n')
        }
    }
    return AskPrompt(system, user)
}

/** Tags by list number; only tags on the list count, and a title with fewer than two is left untagged. */
internal fun parseTags(parsed: AskParsed, size: Int, allowed: Set<String>): Map<Int, List<String>> =
    parsed.picks.mapNotNull { pick ->
        val number = pick.title.trim().trimStart('#').toIntOrNull()?.takeIf { it in 1..size } ?: return@mapNotNull null
        val tags = pick.reason.split(',', ';').map { it.trim().lowercase() }.filter { it in allowed }.distinct().take(ASK_MAX_TAGS)
        if (tags.size < ASK_MIN_TAGS) null else number to tags
    }.toMap()

internal fun parseMoodKeep(text: String, size: Int): Set<Int>? =
    parseSummary(text)?.split(',', ' ')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in 1..size }?.toSet()?.takeIf { it.isNotEmpty() }

/** Only what was on the list survives, so the AI cannot put a title on the box that Scout did not find. */
internal fun matchSorted(parsed: AskParsed, candidates: List<AskCandidate>): List<AskRanked> {
    val byName = candidates.groupBy { normaliseTitle(it.title) }
    return parsed.picks.mapNotNull { pick ->
        val same = byName[normaliseTitle(pick.title.substringBefore('|').replace(LIST_YEAR, ""))].orEmpty()
        val found = same.firstOrNull { it.year == pick.year && (pick.isSeries == null || pick.isSeries == it.isSeries) }
            ?: same.singleOrNull()
            ?: return@mapNotNull null
        AskRanked(found.key, pick.reason)
    }.distinctBy { it.key }
}

/** Works for any shape of the reply: the description travels in the same field as a row's name. */
internal fun parseSummary(text: String): String? {
    val match = Regex("\"rowName\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text) ?: return null
    return match.groupValues[1].replace("\\\"", "\"").replace("\\n", " ").replace("\\\\", "\\")
        .trim().take(ASK_MAX_SUMMARY).ifBlank { null }
}
