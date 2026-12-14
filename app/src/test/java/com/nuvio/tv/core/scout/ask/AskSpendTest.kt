package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.core.aitranslate.TranslateMeter
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private const val PICKS = """{"rowName":"Twisty","titles":[{"title":"Primer","year":2004,"type":"movie","reason":"Clever"}]}"""

private class Meter(private val limitMicroUsd: Long) : TranslateMeter {
    var spent = 0L
    override fun tryReserve(microUsd: Long): Boolean {
        if (spent + microUsd > limitMicroUsd) return false
        spent += microUsd
        return true
    }
    override fun add(microUsd: Long) {
        spent += microUsd
    }
}

private class Replies(val respond: () -> AskHttpResponse) : AskTransport {
    var sent = 0
    override suspend fun send(request: AskHttpRequest): AskHttpResponse {
        sent++
        return respond()
    }
}

private object Found : AskTitleLookup {
    override suspend fun lookup(pick: AskPick): MetaPreview = MetaPreview(
        id = "tmdb:${pick.title}", type = ContentType.MOVIE, name = pick.title, poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = emptyList()
    )
}

private fun answer(usage: Map<String, Any>) = buildJsonObject {
    put("choices", buildJsonArray {
        add(buildJsonObject {
            put("finish_reason", JsonPrimitive("stop"))
            put("message", buildJsonObject { put("content", JsonPrimitive(PICKS)) })
        })
    })
    put("usage", buildJsonObject {
        usage.forEach { (name, value) -> put(name, if (value is Number) JsonPrimitive(value) else JsonPrimitive(value.toString())) }
    })
}.toString()

class AskSpendTest {
    private suspend fun ask(provider: AskProvider, meter: Meter, transport: AskTransport) =
        AskEngine(transport, Found, meter = { meter }).ask(AskConfig(provider, "sk-test"), "something twisty", AskTaste(), "English")

    @Test
    fun `nothing is sent once the daily limit is used up`() = runTest {
        val transport = Replies { AskHttpResponse(200, answer(mapOf("prompt_tokens" to 10, "completion_tokens" to 10))) }
        val outcome = ask(AskProvider.GROQ, Meter(limitMicroUsd = 0), transport)
        assertEquals(AskOutcome.Failed(AskFailure.DAILY_LIMIT), outcome)
        assertEquals(0, transport.sent)
    }

    @Test
    fun `a reply is charged from its token counts`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        val outcome = ask(AskProvider.GROQ, meter, Replies { AskHttpResponse(200, answer(mapOf("prompt_tokens" to 1000, "completion_tokens" to 200))) })
        assertTrue(outcome is AskOutcome.Answer)
        assertEquals(Math.round(1000 * 0.33 + 200 * 0.71), meter.spent)
    }

    @Test
    fun `an OpenRouter reply is charged the price it states`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        ask(AskProvider.OPENROUTER, meter, Replies { AskHttpResponse(200, answer(mapOf("prompt_tokens" to 1000, "completion_tokens" to 200, "cost" to 0.0021))) })
        assertEquals(2100L, meter.spent)
    }

    @Test
    fun `a refused request costs nothing`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        val outcome = ask(AskProvider.GROQ, meter, Replies { AskHttpResponse(401, """{"error":{"message":"bad key"}}""") })
        assertEquals(AskOutcome.Failed(AskFailure.BAD_KEY), outcome)
        assertEquals(0L, meter.spent)
    }

    @Test
    fun `a call that never got an answer keeps its reserve`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        ask(AskProvider.GROQ, meter, Replies { throw IOException("gone") })
        assertTrue(meter.spent > 0)
    }

    @Test
    fun `a request settles on the profile that paid for it when the viewer switches meanwhile`() = runTest {
        val first = Meter(limitMicroUsd = 1_000_000)
        val second = Meter(limitMicroUsd = 1_000_000)
        var active = first
        val transport = Replies {
            active = second
            AskHttpResponse(200, answer(mapOf("prompt_tokens" to 1000, "completion_tokens" to 200)))
        }
        AskEngine(transport, Found, meter = { active }).ask(AskConfig(AskProvider.GROQ, "sk-test"), "q", AskTaste(), "English")
        assertEquals(Math.round(1000 * 0.33 + 200 * 0.71), first.spent)
        assertEquals(0L, second.spent)
    }

    @Test
    fun `a cancelled call keeps its reserve`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        try {
            ask(AskProvider.GROQ, meter, Replies { throw CancellationException("left the page") })
        } catch (_: CancellationException) {
        }
        assertTrue(meter.spent > 0)
    }

    @Test
    fun `an answer that cannot be read is charged its reserve`() = runTest {
        val meter = Meter(limitMicroUsd = 1_000_000)
        ask(AskProvider.GROQ, meter, Replies { AskHttpResponse(200, "not json") })
        assertTrue(meter.spent > 0)
    }

    @Test
    fun `the reserve covers a reply of the full length allowed`() {
        val prompt = AskPrompt("s".repeat(300), "u".repeat(300))
        val reserve = askReserveMicroUsd("openai/gpt-oss-120b", prompt)
        assertTrue(reserve >= Math.round(ASK_MAX_OUTPUT_TOKENS * 0.71))
        assertTrue(reserve < 10_000)
    }
}
