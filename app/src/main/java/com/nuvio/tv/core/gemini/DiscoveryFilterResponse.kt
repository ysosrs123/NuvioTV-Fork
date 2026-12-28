package com.nuvio.tv.core.gemini

import com.nuvio.tv.domain.model.DiscoveryQuery
import java.time.Year

// Gemini returns concepts as separate terms. DiscoveryQuery stores the editable comma-separated form.
private val decades = listOf("twenties", "thirties", "forties", "fifties", "sixties", "seventies", "eighties", "nineties")
private val decadePattern = """(?:(?:19|20)?[0-9]0['’]?s|${decades.joinToString("|")})"""
private const val holidayPattern = "(?:christmas|xmas|halloween|thanksgiving|easter|valentine['’]?s day)"
private const val mediaPattern = "(?:movies?|films?|tv shows?|shows?|series)"
private val decadeFirst = Regex("""['’]?($decadePattern)\s+($holidayPattern)\s+($mediaPattern)""", RegexOption.IGNORE_CASE)
private val decadeLast = Regex("""($holidayPattern)\s+($mediaPattern)\s+(?:from|released in|made in|of)\s+(?:the\s+)?['’]?($decadePattern)""", RegexOption.IGNORE_CASE)

private val placeAndDecade = Regex("""(?:['’]?($decadePattern)\s+)?($holidayPattern)(?:\s+($mediaPattern))?\s+(?:set\s+)?(?:in|at)\s+([a-z][a-z .'-]{0,48}?)(?:\s+(?:in|from|during)\s+(?:the\s+)?['’]?($decadePattern))?""", RegexOption.IGNORE_CASE)

internal fun holidayReleaseQuery(question: String, currentYear: Int = Year.now().value): DiscoveryQuery? {
    val phrase = question.trim().trimEnd('.', '?').trim().lowercase()
        .removePrefix("give me a list of ").removePrefix("show me ")
    val setting = placeAndDecade.matchEntire(phrase)
    val (decade, holiday, media) = decadeFirst.matchEntire(phrase)?.destructured?.let { (whenReleased, theme, type) ->
        Triple(whenReleased, theme, type)
    } ?: decadeLast.matchEntire(phrase)?.destructured?.let { (theme, type, whenReleased) ->
        Triple(whenReleased, theme, type)
    } ?: setting?.destructured?.let { (prefix, theme, type, place, suffix) ->
        if ((prefix.isNotBlank() && suffix.isNotBlank()) || place.removePrefix("the ") in decades) return null
        if (place.split(' ').any { it in setOf("with", "without", "about", "under", "over", "and", "or", "during", "from", "in") }) return null
        Triple(prefix.ifEmpty { suffix }, theme, type.ifEmpty { "movie" })
    } ?: return null
    val place = setting?.groupValues?.get(4)?.trim()?.let { if (it in setOf("nyc", "n.y.c.", "new york")) "new york city" else it }
    val digits = decade.takeWhile(Char::isDigit)
    val shortYear = digits.toIntOrNull() ?: (decades.indexOf(decade) + 2) * 10
    val thisCentury = currentYear / 100 * 100
    val firstYear = if (digits.length == 4) shortYear else (thisCentury + shortYear).let { if (it > currentYear) it - 100 else it }
    return DiscoveryQuery(television = media !in setOf("movie", "movies", "film", "films"),
        dateFrom = if (decade.isEmpty()) "" else "$firstYear-01-01", dateTo = if (decade.isEmpty()) "" else "${firstYear + 9}-12-31",
        keywords = listOfNotNull(if (holiday == "xmas") "christmas" else holiday.replace('’', '\''), place).joinToString(", "),
        matchAllKeywords = place != null)
}
