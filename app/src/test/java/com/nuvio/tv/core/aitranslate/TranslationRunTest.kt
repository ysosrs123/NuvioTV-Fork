package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskHttpRequest
import com.nuvio.tv.core.scout.ask.AskHttpResponse
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.core.scout.ask.AskTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Answers like OpenAI: each numbered line comes back upper-cased, so a test can see what was translated. */
private class FakeOpenAi(
    private val failFirst: List<AskHttpResponse> = emptyList(),
    private val usage: Pair<Long, Long>? = null
) : AskTransport {
    val sentLines = mutableListOf<List<String>>()
    var calls = 0

    override suspend fun send(request: AskHttpRequest): AskHttpResponse {
        val queued = failFirst.getOrNull(calls++)
        if (queued != null) return queued
        val user = JSONObject(request.body!!).getJSONArray("messages").getJSONObject(1).getString("content")
        val lines = user.substringAfter("Translate these lines:\n").lines().map { it.substringAfter(". ") }
        sentLines += lines
        val content = numberedReply(lines.map { it.uppercase() })
        val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)).put("finish_reason", "stop")))
        usage?.let { (input, output) -> body.put("usage", JSONObject().put("prompt_tokens", input).put("completion_tokens", output)) }
        return AskHttpResponse(200, body.toString())
    }
}

private fun numberedReply(lines: List<String>, numbers: List<Int> = lines.indices.map { it + 1 }): String =
    JSONObject().put("lines", JSONArray(lines.zip(numbers).map { (text, n) -> JSONObject().put("n", n).put("t", text) })).toString()

private fun openAiBody(content: String) = JSONObject()
    .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)).put("finish_reason", "stop")))
    .put("usage", JSONObject().put("prompt_tokens", 100).put("completion_tokens", 50)).toString()

private class MemoryStore(var limit: Int? = null) : SpendStore {
    var day: String? = null
    var spent = 0L
    override fun read() = day to spent
    override fun write(day: String, microUsd: Long) { this.day = day; spent = microUsd }
    override fun limitCents() = limit
}

private fun meter(limitCents: Int? = null) = SpendMeter(MemoryStore(limitCents)) { "2026-12-07" }

/** Seven lines whatever was asked: never the count of a batch the run sends (20, 10, 5, 2, 1, 40, 50). */
private fun wrongCount() = AskHttpResponse(200, """{"choices":[{"message":{"content":"{\"lines\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\"]}"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1000,"completion_tokens":500}}""")

class TranslationRunTest {
    private val dutch = TranslateLanguages.all.first { it.code == "nl" }
    private val config = AskConfig(AskProvider.CHATGPT, "k")

    private fun lines(count: Int, shiftMs: Long = 0, prefix: String = "line") =
        (0 until count).map { SourceLine(it * 2_000L + shiftMs, "$prefix $it") }

    private fun run(
        transport: AskTransport,
        memory: TranslationMemory,
        meter: TranslateMeter = meter(),
        position: Long = 0L,
        models: List<String> = listOf("gpt-6-luna"),
        canSend: () -> Boolean = { true }
    ) = TranslationRun(transport, config, models, dutch, "Film", TranslateGlossary.EMPTY, memory, meter, { position }, sleep = {}, canSend = canSend)

    @Test
    fun `a reply that repeats a line is sent again and nothing lands on the wrong subtitle`() = runTest {
        val sent = mutableListOf<Int>()
        val transport = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                val user = JSONObject(request.body!!).getJSONArray("messages").getJSONObject(1).getString("content")
                val lines = user.substringAfter("Translate these lines:\n").lines().map { it.substringAfter(". ").uppercase() }
                sent += lines.size
                val shifted = if (sent.size == 1) listOf(lines[0], lines[0]) + lines.drop(2) else lines
                return AskHttpResponse(200, openAiBody(numberedReply(shifted)))
            }
        }
        val memory = TranslationMemory()
        val run = run(transport, memory)
        run.run(lines(6, prefix = "a much longer line number"))
        assertEquals("A MUCH LONGER LINE NUMBER 1", memory.get("a much longer line number 1"))
        assertEquals(6, memory.size)
        assertTrue(sent.size > 1)
        assertTrue(run.progress.value.finished)
    }

    @Test
    fun `one translation for two different english lines is a repeat, short answers are not`() {
        assertTrue(TranslationRun.repeatsAcrossLines(listOf("Where were you last night?", "We need to leave now."),
            listOf("Waar was je gisteravond?", "Waar was je gisteravond?")))
        assertTrue(!TranslationRun.repeatsAcrossLines(listOf("Yes.", "Yeah."), listOf("Ja.", "Ja.")))
        assertTrue(!TranslationRun.repeatsAcrossLines(listOf("Where were you last night?", "Where were you last night?!"),
            listOf("Waar was je gisteravond?", "Waar was je gisteravond?")))
        assertTrue(!TranslationRun.repeatsAcrossLines(listOf("Thank you so much.", "Thanks a lot."),
            listOf("Muchas gracias.", "Muchas gracias.")))
    }

    @Test
    fun `a model that never numbers its lines is taken in the plain form after two tries`() = runTest {
        var calls = 0
        val transport = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                calls++
                val user = JSONObject(request.body!!).getJSONArray("messages").getJSONObject(1).getString("content")
                val lines = user.substringAfter("Translate these lines:\n").lines().map { it.substringAfter(". ").uppercase() }
                return AskHttpResponse(200, openAiBody(JSONObject().put("lines", JSONArray(lines)).toString()))
            }
        }
        val memory = TranslationMemory()
        val run = run(transport, memory)
        run.run(lines(20))
        assertEquals("LINE 7", memory.get("line 7"))
        assertEquals(3, calls)
        assertTrue(run.progress.value.finished)
    }

    @Test
    fun `every line is translated once and progress reaches the end`() = runTest {
        val memory = TranslationMemory()
        val transport = FakeOpenAi()
        val run = run(transport, memory)
        run.run(lines(120))
        assertEquals(120, memory.size)
        assertEquals("LINE 7", memory.get("line 7"))
        assertEquals(120, transport.sentLines.sumOf { it.size })
        assertTrue(run.progress.value.finished)
    }

    @Test
    fun `the first batch starts at the play position`() = runTest {
        val transport = FakeOpenAi()
        run(transport, TranslationMemory(), position = 100_000L).run(lines(200))
        assertEquals("line 48", transport.sentLines.first().first())
    }

    @Test
    fun `a re-timed subtitle sends nothing again`() = runTest {
        val memory = TranslationMemory()
        run(FakeOpenAi(), memory).run(lines(60))
        val again = FakeOpenAi()
        val second = run(again, memory)
        second.run(lines(60, shiftMs = 1_250L))
        assertTrue(again.sentLines.isEmpty())
        assertTrue(second.progress.value.finished)
    }

    @Test
    fun `a better fitting English file only sends the lines that differ`() = runTest {
        val memory = TranslationMemory()
        run(FakeOpenAi(), memory).run(lines(60))
        val switched = lines(60, shiftMs = 400L).toMutableList()
        switched[10] = SourceLine(switched[10].startMs, "a new line")
        val again = FakeOpenAi()
        run(again, memory).run(switched)
        assertEquals(listOf(listOf("a new line")), again.sentLines)
    }

    @Test
    fun `a per minute limit is waited out, costs nothing and the run goes on`() = runTest {
        val busy = AskHttpResponse(429, """{"error":{"message":"Rate limit reached, try again in 2s"}}""")
        val memory = TranslationMemory()
        val spend = meter()
        run(FakeOpenAi(listOf(busy, busy)), memory, spend).run(lines(10))
        assertEquals(10, memory.size)
        assertEquals(10L * TranslateModels.microUsdPerLine("gpt-6-luna"), spend.spentToday())
    }

    @Test
    fun `a model at its minute limit rests while the other one goes on`() = runTest {
        val limit = AskHttpResponse(429, """{"error":{"details":[{"quotaId":"RequestsPerMinute"},{"retryDelay":"30s"}]}}""")
        val asked = mutableListOf<String>()
        var now = 0L
        val transport = object : AskTransport {
            val inner = FakeOpenAi(listOf(limit))
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                asked += JSONObject(request.body!!).getString("model")
                now += 20_000
                return inner.send(request)
            }
        }
        val memory = TranslationMemory()
        val run = TranslationRun(transport, config, listOf("first", "second"), dutch, "Film", TranslateGlossary.EMPTY, memory, meter(),
            { 0L }, sleep = { now += it }, nowMs = { now })
        run.run(lines(100))
        assertEquals(100, memory.size)
        assertEquals(listOf("first", "second", "second", "first"), asked.take(4))
    }

    @Test
    fun `with every model at its minute limit the run waits and does not stop`() = runTest {
        val limit = AskHttpResponse(429, """{"error":{"details":[{"retryDelay":"30s"}]}}""")
        var now = 0L
        val memory = TranslationMemory()
        val run = TranslationRun(FakeOpenAi(listOf(limit, limit)), config, listOf("first", "second"), dutch, "Film", TranslateGlossary.EMPTY,
            memory, meter(), { 0L }, sleep = { now += it }, nowMs = { now })
        run.run(lines(10))
        assertEquals(10, memory.size)
        assertEquals(TranslateStop.NONE, run.progress.value.stop)
        assertEquals(30_000L, now)
    }

    @Test
    fun `lines of a track inside the file are gathered until they are needed`() = runTest {
        val all = lines(60)
        val transport = FakeOpenAi()
        var now = 0L
        lateinit var run: TranslationRun
        run = TranslationRun(transport, config, listOf("m"), dutch, "Film", TranslateGlossary.EMPTY, TranslationMemory(), meter(), { now },
            sleep = { now += it; run.updateLines(all.filter { line -> line.startMs <= now + 45_000 }) }, linesKeepComing = true, nowMs = { now })
        run.run(all.filter { it.startMs <= 45_000 })
        while (!run.progress.value.finished || run.progress.value.total < all.size) {
            now += 2_000
            run.run(all.filter { it.startMs <= now + 45_000 })
        }
        assertEquals(60, run.progress.value.done)
        assertTrue("requests ${run.requests}", run.requests <= 8)
    }

    @Test
    fun `a service that stays busy stops the run after a capped number of tries`() = runTest {
        val busy = AskHttpResponse(503, "busy")
        val transport = FakeOpenAi(List(100) { busy })
        val run = run(transport, TranslationMemory())
        run.run(lines(10))
        assertEquals(TranslateStop.BUSY, run.progress.value.stop)
        assertEquals(TranslationRun.MAX_BUSY_IN_ROW, transport.calls)
    }

    @Test
    fun `a used up allowance stops the run`() = runTest {
        val out = AskHttpResponse(429, """{"error":{"code":"insufficient_quota"}}""")
        val run = run(FakeOpenAi(listOf(out)), TranslationMemory())
        run.run(lines(10))
        assertEquals(TranslateStop.OUT_OF_ALLOWANCE, run.progress.value.stop)
    }

    @Test
    fun `the daily spending limit stops before a batch would pass it`() = runTest {
        val transport = FakeOpenAi()
        // One cent covers the first 20 Sonnet lines; the next, larger batch would pass the limit.
        val spend = meter(limitCents = 1)
        val run = run(transport, TranslationMemory(), spend, models = listOf("claude-sonnet-5-5"))
        run.run(lines(200))
        assertEquals(TranslateStop.DAILY_LIMIT, run.progress.value.stop)
        assertEquals(listOf(20), transport.sentLines.map { it.size })
        assertTrue(spend.spentToday() <= 10_000L)
    }

    @Test
    fun `the token counts in the reply set the cost`() = runTest {
        val spend = meter()
        run(FakeOpenAi(usage = 2_000L to 1_000L), TranslationMemory(), spend).run(lines(10))
        assertEquals(TranslateModels.costMicroUsd("gpt-6-luna", TranslateUsage(2_000, 1_000)), spend.spentToday())
    }

    @Test
    fun `a reply with the wrong lines is still paid for and the halving is capped`() = runTest {
        val transport = FakeOpenAi(List(1_000) { wrongCount() })
        val spend = meter()
        val run = run(transport, TranslationMemory(), spend)
        run.run(lines(200))
        assertEquals(TranslateStop.FAILING, run.progress.value.stop)
        assertEquals(TranslationRun.MAX_FAILURES_IN_ROW, transport.calls)
        val perReply = TranslateModels.costMicroUsd("gpt-6-luna", TranslateUsage(1_000, 500))
        assertEquals(perReply * TranslationRun.MAX_FAILURES_IN_ROW, spend.spentToday())
    }

    @Test
    fun `a refusal the code does not know stops at once`() = runTest {
        val transport = FakeOpenAi(listOf(AskHttpResponse(400, """{"error":{"message":"response_format is not supported"}}""")))
        val spend = meter()
        val run = run(transport, TranslationMemory(), spend)
        run.run(lines(50))
        assertEquals(TranslateStop.REJECTED, run.progress.value.stop)
        assertEquals(1, transport.calls)
        assertEquals(0L, spend.spentToday())
    }

    @Test
    fun `a call that never answers keeps its reserve`() = runTest {
        val failing = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse = throw IOException("timeout")
        }
        val spend = meter()
        run(failing, TranslationMemory(), spend).run(lines(5))
        assertEquals(TranslationRun.MAX_BUSY_IN_ROW * 5L * TranslateModels.microUsdPerLine("gpt-6-luna"), spend.spentToday())
    }

    @Test
    fun `a request cancelled on the way keeps its reserve`() = runTest {
        val sent = CompletableDeferred<Unit>()
        val hanging = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                sent.complete(Unit)
                awaitCancellation()
            }
        }
        val spend = meter()
        val run = run(hanging, TranslationMemory(), spend)
        val job = launch { run.run(lines(5)) }
        sent.await()
        job.cancel()
        job.join()
        assertEquals(5L * TranslateModels.microUsdPerLine("gpt-6-luna"), spend.spentToday())
        assertTrue(!run.progress.value.running)
    }

    @Test
    fun `no limit lets every line go and cheap models hardly count`() = runTest {
        val spend = meter(limitCents = null)
        run(FakeOpenAi(), TranslationMemory(), spend).run(lines(1200))
        assertEquals(1200L * 9, spend.spentToday())
        assertTrue(withinLimit(spend.spentToday(), 0L, 2))
    }

    @Test
    fun `nothing is sent while the still watching question is up`() = runTest {
        var holds = 3
        val transport = FakeOpenAi()
        val memory = TranslationMemory()
        run(transport, memory, canSend = { holds-- <= 0 }).run(lines(10))
        assertEquals(10, memory.size)
        assertEquals(1, transport.sentLines.size)
    }

    @Test
    fun `a line the model will not answer keeps its English and the rest go on`() = runTest {
        val refusing = object : AskTransport {
            val inner = FakeOpenAi()
            override suspend fun send(request: AskHttpRequest): AskHttpResponse =
                if (request.body!!.substringAfter("Translate these lines").contains("line 3")) AskHttpResponse(200, """{"choices":[{"message":{"content":"no"},"finish_reason":"stop"}]}""")
                else inner.send(request)
        }
        val memory = TranslationMemory()
        val run = run(refusing, memory)
        run.run(lines(8))
        assertEquals(7, memory.size)
        assertEquals(null, memory.get("line 3"))
        assertTrue(run.progress.value.finished)
    }

    @Test
    fun `an openrouter reply's stated price sets the cost`() = runTest {
        val transport = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                val user = JSONObject(request.body!!).getJSONArray("messages").getJSONObject(1).getString("content")
                val lines = user.substringAfter("Translate these lines:\n").lines().map { it.substringAfter(". ").uppercase() }
                val content = numberedReply(lines)
                return AskHttpResponse(200, JSONObject()
                    .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))))
                    .put("usage", JSONObject().put("prompt_tokens", 1_000_000).put("completion_tokens", 0).put("cost", 0.00025))
                    .toString())
            }
        }
        val spend = meter()
        TranslationRun(transport, AskConfig(AskProvider.OPENROUTER, "k"), listOf("openai/gpt-6-luna"), dutch, "Film",
            TranslateGlossary.EMPTY, TranslationMemory(), spend, { 0L }, sleep = {}).run(lines(10))
        assertEquals(250L, spend.spentToday())
    }

    @Test
    fun `low openrouter credit pauses the run without trying the other model`() = runTest {
        val transport = FakeOpenAi(listOf(AskHttpResponse(402, """{"error":{"code":402,"message":"Insufficient credits"}}""")))
        val run = TranslationRun(transport, AskConfig(AskProvider.OPENROUTER, "k"), listOf("openai/gpt-6-luna", "google/gemini-3.1-flash-lite"),
            dutch, "Film", TranslateGlossary.EMPTY, TranslationMemory(), meter(), { 0L }, sleep = {})
        run.run(lines(10))
        assertEquals(TranslateStop.CREDIT_LOW, run.progress.value.stop)
        assertEquals(1, transport.calls)
    }

    @Test
    fun `an openrouter key tries again once, then moves to the other model`() = runTest {
        val models = mutableListOf<String>()
        val busy = AskHttpResponse(429, """{"error":{"code":429,"message":"Rate limited"}}""")
        val inner = FakeOpenAi(listOf(busy, busy))
        val transport = object : AskTransport {
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                models += JSONObject(request.body!!).getString("model")
                return inner.send(request)
            }
        }
        TranslationRun(transport, AskConfig(AskProvider.OPENROUTER, "k"), listOf("openai/gpt-6-luna", "google/gemini-3.1-flash-lite"),
            dutch, "Film", TranslateGlossary.EMPTY, TranslationMemory(), meter(), { 0L }, sleep = {},
            busyBeforeSwitch = TranslateModels.busyBeforeSwitch(AskProvider.OPENROUTER)).run(lines(10))
        assertEquals(listOf("openai/gpt-6-luna", "openai/gpt-6-luna", "google/gemini-3.1-flash-lite"), models.take(3))
    }
}

class SpendMeterTest {
    @Test
    fun `spend is kept per day and a new day starts at zero`() {
        val store = MemoryStore(limit = 100)
        var today = "2026-12-07"
        val meter = SpendMeter(store) { today }
        meter.add(400_000)
        assertEquals(400_000L, meter.spentToday())
        assertEquals("2026-12-07", store.day)
        today = "2026-12-08"
        assertEquals(0L, meter.spentToday())
        assertTrue(meter.allows(1_000_000))
        assertTrue(!meter.allows(1_000_001))
    }

    @Test
    fun `reserving checks and adds in one step, so parallel runs cannot pass the limit together`() {
        val meter = SpendMeter(MemoryStore(limit = 1)) { "2026-12-07" }
        val granted = java.util.concurrent.atomic.AtomicInteger()
        val threads = List(8) { Thread { repeat(100) { if (meter.tryReserve(1_000)) granted.incrementAndGet() } } }
        threads.forEach(Thread::start)
        threads.forEach(Thread::join)
        assertEquals(10, granted.get())
        assertEquals(10_000L, meter.spentToday())
        assertTrue(!meter.tryReserve(1))
    }

    @Test
    fun `a given back reserve never takes the spend below zero and no limit allows anything`() {
        val store = MemoryStore(limit = null)
        val meter = SpendMeter(store) { "2026-12-07" }
        meter.add(100)
        meter.add(-500)
        assertEquals(0L, meter.spentToday())
        assertTrue(meter.allows(Long.MAX_VALUE / 2))
    }
}
