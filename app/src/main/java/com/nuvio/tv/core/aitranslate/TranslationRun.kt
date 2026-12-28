package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException

enum class TranslateStop { NONE, BAD_KEY, OUT_OF_ALLOWANCE, CREDIT_LOW, DAILY_LIMIT, MODELS_REFUSED, NO_LINES, REJECTED, FAILING, BUSY }

data class TranslateProgress(
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = false,
    val stop: TranslateStop = TranslateStop.NONE
) {
    val percent: Int get() = if (total <= 0) 0 else (done * 100 / total).coerceIn(0, 100)
    val finished: Boolean get() = total > 0 && done >= total
}

/** What a profile has spent today, in millionths of a US dollar, so a translation cannot run up a bill. */
interface TranslateMeter {
    /**
     * Adds [microUsd] to today's spend and returns true, or returns false and adds nothing when that would pass
     * today's limit. One step, so two translations running at once cannot both slip under the limit.
     */
    fun tryReserve(microUsd: Long): Boolean
    /** Adds to today's spend; a negative amount gives back a reserve that was not charged. */
    fun add(microUsd: Long)
}

/**
 * Translates one English subtitle into one language, batch by batch, around the play position. The subtitle's
 * timing never changes, and lines already in [memory] are never sent.
 *
 * Every request is paid for before it goes: its estimated cost is reserved against the limit, then settled from
 * the price the reply states, or else from the token counts it gives. A call that times out or is cancelled keeps its reserve, because the service
 * may have done the work. Failures in a row are capped, and a refusal the code does not know stops the run.
 */
class TranslationRun(
    private val transport: AskTransport,
    private val config: AskConfig,
    private val models: List<String>,
    private val language: TranslateLanguage,
    private val title: String?,
    glossary: TranslateGlossary,
    private val memory: TranslationMemory,
    private val meter: TranslateMeter,
    private val positionMs: () -> Long,
    private val onSaved: () -> Unit = {},
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** False while nobody may be watching (the still watching question is up): nothing more is sent. */
    private val canSend: () -> Boolean = { true },
    /** One line per request for problem reports: the model, how many lines, how long, the cost and what came back. Never the text. */
    private val log: (String) -> Unit = {},
    private val busyBeforeSwitch: Int = MODEL_SWITCH_AFTER,
    /** True for a track inside the file, whose lines keep coming while the film plays. */
    private val linesKeepComing: Boolean = false,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    /** When each model may be asked again after a limit per minute; it outlives one [run]. */
    private val restUntilMs = HashMap<String, Long>()

    /** The cast list can arrive after the first batch has gone; later batches carry it. */
    @Volatile
    var glossary: TranslateGlossary = glossary

    private val _progress = MutableStateFlow(TranslateProgress())
    val progress: StateFlow<TranslateProgress> = _progress.asStateFlow()

    /** How many requests went out, for reports and tests. */
    @Volatile
    var requests: Int = 0
        private set

    @Volatile
    private var lines: List<SourceLine> = emptyList()
    private val givenUp = HashSet<String>()

    /** A new cue list from sync or a better-fitting file of the same language; known lines stay translated. */
    fun updateLines(newLines: List<SourceLine>) {
        lines = newLines
        refreshProgress()
    }

    private fun refreshProgress() {
        val keys = lines.mapTo(HashSet()) { it.key }
        _progress.update { it.copy(total = keys.size, done = keys.count { key -> memory.contains(key) || key in givenUp }) }
    }

    suspend fun run(initial: List<SourceLine>) {
        lines = initial
        refreshProgress()
        if (initial.isEmpty()) {
            _progress.update { it.copy(running = false, stop = TranslateStop.NO_LINES) }
            return
        }
        _progress.update { it.copy(running = true, stop = TranslateStop.NONE) }
        var modelIndex = 0
        var size = TranslationPlanner.FIRST_BATCH
        var busyInRow = 0
        var failuresInRow = 0
        var unnumbered = 0
        try {
            while (true) {
                if (!canSend()) {
                    sleep(HELD_CHECK_MS)
                    continue
                }
                val batch = TranslationPlanner.next(lines, positionMs(), { memory.contains(it) || it in givenUp }, size) ?: break
                if (linesKeepComing && TranslationPlanner.canGather(batch, positionMs())) {
                    sleep(HELD_CHECK_MS)
                    continue
                }
                if (modelIndex > models.lastIndex) return stop(TranslateStop.MODELS_REFUSED)
                val usable = models.drop(modelIndex)
                val model = usable.firstOrNull { restMs(it) <= 0L }
                if (model == null) {
                    sleep(usable.minOf(::restMs).coerceIn(1L, MAX_WAIT_MS))
                    continue
                }
                val reserve = TranslateModels.microUsdPerLine(model).toLong() * batch.keys.size
                if (!meter.tryReserve(reserve)) return stop(TranslateStop.DAILY_LIMIT)
                val prompt = buildTranslatePrompt(title, language, batch.keys.map(TranslationMemory::promptText), batch.context, glossary)
                val started = System.nanoTime()
                requests++
                val result = try {
                    TranslateConnectors.parseResult(config, transport.send(TranslateConnectors.request(config, model, prompt)), batch.keys.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    TranslateResult(TranslateReply.Network, usage = null, billed = true)
                }
                // A model that never numbers its lines is taken in the plain form after a few tries; the repeat check still guards it.
                val answered = result.reply.let {
                    if (it is TranslateReply.Unnumbered && ++unnumbered > UNNUMBERED_TRIES) TranslateReply.Lines(it.lines) else it
                }
                val repeated = answered is TranslateReply.Lines && repeatsAcrossLines(batch.keys, answered.lines)
                val reply = if (repeated) TranslateReply.BadAnswer else answered
                val cost = when {
                    !result.billed -> 0L
                    result.costMicroUsd != null -> result.costMicroUsd
                    result.usage != null -> TranslateModels.costMicroUsd(model, result.usage)
                    else -> reserve
                }
                meter.add(cost - reserve)
                log(
                    "batch model=$model lines=${batch.keys.size} ms=${(System.nanoTime() - started) / 1_000_000} " +
                        "cost_micro_usd=$cost result=${if (repeated) "repeated" else if (answered !== result.reply) "ok_unnumbered" else replyName(reply)}"
                )
                if (reply !is TranslateReply.Busy && reply != TranslateReply.Network) busyInRow = 0
                when (reply) {
                    is TranslateReply.Lines -> {
                        failuresInRow = 0
                        size = (size * 2).coerceIn(TranslationPlanner.FIRST_BATCH, TranslationPlanner.BATCH)
                        val found = HashMap<String, String>(batch.keys.size)
                        batch.keys.zip(reply.lines).forEach { (key, text) ->
                            val shown = TranslationMemory.rewrapLike(key, TranslationMemory.displayText(text))
                            if (shown.isNotEmpty()) found[key] = shown else givenUp += key
                        }
                        memory.putAll(found)
                        onSaved()
                        refreshProgress()
                    }
                    is TranslateReply.Busy, TranslateReply.Network -> {
                        busyInRow++
                        if (busyInRow >= MAX_BUSY_IN_ROW) return stop(TranslateStop.BUSY)
                        val retryAfter = (reply as? TranslateReply.Busy)?.retryAfterMs
                        // A limit per minute counts for one model: the next one goes on while this one rests.
                        if (retryAfter != null) {
                            restUntilMs[model] = nowMs() + retryAfter.coerceIn(BACKOFF_MS, MAX_WAIT_MS)
                            continue
                        }
                        sleep((retryAfter ?: (BACKOFF_MS shl (busyInRow - 1).coerceAtMost(5))).coerceIn(BACKOFF_MS, MAX_WAIT_MS))
                        if (busyInRow % busyBeforeSwitch == 0 && modelIndex < models.lastIndex) modelIndex++
                    }
                    TranslateReply.ModelRefused -> modelIndex = models.indexOf(model) + 1
                    TranslateReply.BadKey -> return stop(TranslateStop.BAD_KEY)
                    TranslateReply.CreditLow -> return stop(TranslateStop.CREDIT_LOW)
                    TranslateReply.Rejected -> return stop(TranslateStop.REJECTED)
                    TranslateReply.OutOfAllowance -> {
                        val asked = models.indexOf(model)
                        if (asked < models.lastIndex) modelIndex = asked + 1 else return stop(TranslateStop.OUT_OF_ALLOWANCE)
                    }
                    is TranslateReply.Unnumbered -> {
                        failuresInRow++
                        if (failuresInRow >= MAX_FAILURES_IN_ROW) return stop(TranslateStop.FAILING)
                    }
                    TranslateReply.Declined, TranslateReply.BadAnswer -> {
                        failuresInRow++
                        if (failuresInRow >= MAX_FAILURES_IN_ROW) return stop(TranslateStop.FAILING)
                        // Halve the batch until the line the model will not answer stands alone, then keep its English.
                        if (batch.keys.size == 1) {
                            givenUp += batch.keys.first()
                            refreshProgress()
                        } else {
                            size = (batch.keys.size / 2).coerceAtLeast(1)
                        }
                    }
                }
            }
            refreshProgress()
            _progress.update { it.copy(running = false) }
        } finally {
            if (_progress.value.running) _progress.update { it.copy(running = false) }
        }
    }

    private fun restMs(model: String): Long = (restUntilMs[model] ?: return 0L) - nowMs()

    private fun replyName(reply: TranslateReply): String = when (reply) {
        is TranslateReply.Lines -> "ok"
        is TranslateReply.Busy -> "busy" + (reply.retryAfterMs?.let { " wait=$it" } ?: "")
        TranslateReply.OutOfAllowance -> "out_of_allowance"
        TranslateReply.CreditLow -> "credit_low"
        TranslateReply.BadKey -> "bad_key"
        TranslateReply.ModelRefused -> "model_refused"
        TranslateReply.Declined -> "declined"
        TranslateReply.BadAnswer -> "bad_answer"
        is TranslateReply.Unnumbered -> "unnumbered"
        TranslateReply.Rejected -> "rejected"
        TranslateReply.Network -> "network"
    }

    private fun stop(reason: TranslateStop) {
        log("stop reason=${reason.name.lowercase()} done=${_progress.value.done}/${_progress.value.total} requests=$requests")
        refreshProgress()
        _progress.update { it.copy(running = false, stop = reason) }
    }

    internal companion object {
        /**
         * True when one translation stands for two different English lines of a batch: a model that repeated a line
         * and moved the rest along. Short answers ("Yes.", "No!") can honestly repeat and are let through.
         */
        fun repeatsAcrossLines(keys: List<String>, lines: List<String>): Boolean {
            val seen = HashMap<String, String>()
            for ((key, text) in keys.zip(lines)) {
                val said = words(text)
                if (said.length < REPEAT_MIN_CHARS) continue
                val english = words(key)
                val before = seen.putIfAbsent(said, english)
                if (before != null && before != english) return true
            }
            return false
        }

        private val NOT_WORDS = Regex("[^\\p{L}\\p{N}]+")
        private fun words(text: String): String = text.lowercase().replace(TranslationMemory.BREAK, " ").replace(NOT_WORDS, " ").trim()

        const val REPEAT_MIN_CHARS = 20
        const val UNNUMBERED_TRIES = 2
        const val BACKOFF_MS = 2_000L
        const val MAX_WAIT_MS = 60_000L
        const val MODEL_SWITCH_AFTER = 4
        const val HELD_CHECK_MS = 2_000L
        /** Wrong answers in a row before the run gives up: enough to halve one batch down to its bad line. */
        const val MAX_FAILURES_IN_ROW = 8
        /** Busy or unreachable answers in a row, with growing waits up to a minute: about ten minutes. */
        const val MAX_BUSY_IN_ROW = 12
    }
}
