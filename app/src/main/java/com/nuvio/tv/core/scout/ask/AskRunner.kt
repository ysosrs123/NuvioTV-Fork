package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The one way a question gets asked, so every page also fills You asked. */
@Singleton
class AskRunner @Inject constructor(
    private val rows: AskRowsStore,
    private val service: AskService,
    private val limits: RatingLimitGate
) {
    suspend fun ask(rawQuestion: String): AskOutcome {
        val question = rawQuestion.trim().take(ASK_MAX_QUESTION)
        if (question.isEmpty()) return AskOutcome.Failed(AskFailure.NOTHING_FOUND)
        rows.remember(question)
        val outcome = service.ask(question).let { if (it is AskOutcome.Answer) limits.fitting(it) else it }
        if (outcome is AskOutcome.Answer) {
            rows.rememberArt(question, outcome.items.ifEmpty { outcome.held }.mapNotNull { it.meta.poster })
        }
        return outcome
    }
}

/** A limited profile only ever sees the titles whose rating fits its limit; without a limit nothing changes. */
internal suspend fun <T> RatingLimitGate.keepAllowed(items: List<T>, idOf: (T) -> Pair<String, String>): List<T> {
    if (items.isEmpty()) return items
    val limit = withContext(Dispatchers.IO) { activeLimit() } ?: return items
    return keepFitting(limit, items, idOf = idOf)
}

internal suspend fun RatingLimitGate.fitting(answer: AskOutcome.Answer): AskOutcome {
    val idOf = { item: AskItem -> item.meta.id to item.meta.apiType }
    val items = keepAllowed(answer.items, idOf)
    val held = keepAllowed(answer.held, idOf)
    return if (items.isEmpty() && held.isEmpty()) AskOutcome.Failed(AskFailure.NOTHING_FOUND) else answer.copy(items = items, held = held)
}
