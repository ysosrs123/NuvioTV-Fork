package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskHttpResponse
import com.nuvio.tv.core.scout.ask.AskProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateConnectorsTest {
    private val dutch = TranslateLanguages.all.first { it.code == "nl" }
    private val prompt = buildTranslatePrompt("Film", dutch, listOf("Hello.", "Goodbye."), emptyList(), TranslateGlossary.EMPTY)

    @Test
    fun `claude requests carry no temperature and no prefilled answer`() {
        val request = TranslateConnectors.request(AskConfig(AskProvider.CLAUDE, "k"), "claude-sonnet-5-5", prompt)
        val body = JSONObject(request.body!!)
        assertFalse(body.has("temperature"))
        assertEquals(1, body.getJSONArray("messages").length())
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("k", request.headers["x-api-key"])
    }

    @Test
    fun `gpt 6 asks for low reasoning effort instead of a temperature`() {
        val body = JSONObject(TranslateConnectors.request(AskConfig(AskProvider.CHATGPT, "k"), "gpt-6-luna", prompt).body!!)
        assertEquals("low", body.getString("reasoning_effort"))
        assertFalse(body.has("temperature"))
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))
    }

    @Test
    fun `gemini asks for json and sends the key in a header`() {
        val request = TranslateConnectors.request(AskConfig(AskProvider.GEMINI, "k"), "gemini-3.1-flash-lite", prompt)
        assertTrue(request.url.endsWith("/models/gemini-3.1-flash-lite:generateContent"))
        assertFalse(request.url.contains("key="))
        assertEquals("application/json", JSONObject(request.body!!).getJSONObject("generationConfig").getString("responseMimeType"))
    }

    @Test
    fun `numbered lines from claude lose their numbers`() {
        assertEquals(listOf("Hallo.", "Dag."), TranslateConnectors.parseLines("""Here: ```json
{"lines": ["1. Hallo.", "2) Dag."]}
```"""))
    }

    @Test
    fun `a reply with the wrong number of lines is a bad answer`() {
        val body = """{"choices":[{"message":{"content":"{\"lines\":[\"Hallo.\"]}"},"finish_reason":"stop"}]}"""
        val reply = TranslateConnectors.parse(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(200, body), 2)
        assertEquals(TranslateReply.BadAnswer, reply)
    }

    @Test
    fun `gemini reply lines are read and thinking parts skipped`() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"{\"lines\":[\"Hallo.\",\"Dag.\"]}"}]},"finishReason":"STOP"}]}"""
        val reply = TranslateConnectors.parse(AskConfig(AskProvider.GEMINI, "k"), AskHttpResponse(200, body), 2)
        assertEquals(TranslateReply.Lines(listOf("Hallo.", "Dag.")), reply)
    }

    @Test
    fun `gemini per minute quota is waited out but the daily one stops`() {
        val minute = """{"error":{"code":429,"message":"You exceeded your current quota","details":[{"violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},{"retryDelay":"37s"}]}}"""
        val day = """{"error":{"code":429,"message":"You exceeded your current quota","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}]}}"""
        assertEquals(TranslateReply.Busy(37_000L), TranslateConnectors.failure(AskHttpResponse(429, minute)))
        assertEquals(TranslateReply.OutOfAllowance, TranslateConnectors.failure(AskHttpResponse(429, day)))
    }

    @Test
    fun `token counts are read from every service and turned into a cost`() {
        val openAi = TranslateConnectors.parseResult(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(200,
            """{"choices":[{"message":{"content":"{\"lines\":[\"a\"]}"}}],"usage":{"prompt_tokens":100,"completion_tokens":40}}"""), 1)
        assertEquals(TranslateUsage(100, 40), openAi.usage)
        val claude = TranslateConnectors.parseResult(AskConfig(AskProvider.CLAUDE, "k"), AskHttpResponse(200,
            """{"content":[{"type":"text","text":"{\"lines\":[\"a\"]}"}],"usage":{"input_tokens":120,"output_tokens":30}}"""), 1)
        assertEquals(TranslateUsage(120, 30), claude.usage)
        val gemini = TranslateConnectors.parseResult(AskConfig(AskProvider.GEMINI, "k"), AskHttpResponse(200,
            """{"candidates":[{"content":{"parts":[{"text":"{\"lines\":[\"a\"]}"}]}}],"usageMetadata":{"promptTokenCount":90,"candidatesTokenCount":20,"thoughtsTokenCount":5}}"""), 1)
        assertEquals(TranslateUsage(90, 25), gemini.usage)
        assertEquals(2_000L * 2 + 1_000L * 10, TranslateModels.costMicroUsd("claude-sonnet-5-5", TranslateUsage(2_000, 1_000)))
        val refused = TranslateConnectors.parseResult(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(429, "{}"), 1)
        assertTrue(!refused.billed)
    }

    @Test
    fun `an unknown refusal is its own answer, not a wrong translation`() {
        assertEquals(TranslateReply.Rejected, TranslateConnectors.failure(AskHttpResponse(400, """{"error":{"message":"response_format is not supported"}}""")))
    }

    @Test
    fun `credit and key failures are told apart`() {
        assertEquals(TranslateReply.OutOfAllowance, TranslateConnectors.failure(AskHttpResponse(429, """{"error":{"code":"insufficient_quota"}}""")))
        assertEquals(TranslateReply.BadKey, TranslateConnectors.failure(AskHttpResponse(401, "{}")))
        assertEquals(TranslateReply.ModelRefused, TranslateConnectors.failure(AskHttpResponse(400, """{"error":{"message":"The model gpt-x does not exist"}}""")))
        assertEquals(TranslateReply.Busy(null), TranslateConnectors.failure(AskHttpResponse(503, "busy")))
        assertNull(TranslateConnectors.failure(AskHttpResponse(200, "{}")))
    }

    @Test
    fun `the prompt names the subtitle style and carries the glossary`() {
        val arabic = TranslateLanguages.all.first { it.code == "ar" }
        val p = buildTranslatePrompt("Dune", arabic, listOf("Paul?"), listOf("Earlier."), TranslateGlossary.of(listOf("Paul Atreides", "Chani")))
        assertTrue(p.system.contains("Modern Standard Arabic"))
        assertTrue(p.system.contains("Paul Atreides, Chani"))
        assertTrue(p.system.contains("exactly 1 strings"))
        assertTrue(p.user.startsWith("Earlier lines"))
        assertTrue(p.user.endsWith("1. Paul?"))
    }
}
