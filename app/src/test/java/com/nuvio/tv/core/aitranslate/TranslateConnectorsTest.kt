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
```""", 2))
    }

    @Test
    fun `reply lines are put in place by their numbers`() {
        assertEquals(listOf("Hallo.", "Dag.", "Tot ziens."), TranslateConnectors.parseLines(
            """{"lines":[{"n":2,"t":"Dag."},{"n":"3","t":"Tot ziens."},{"n":1,"t":"Hallo."}]}""", 3))
    }

    @Test
    fun `a skipped, doubled or unnumbered line throws the whole reply away`() {
        assertNull(TranslateConnectors.parseLines("""{"lines":[{"n":1,"t":"a"},{"n":1,"t":"a"},{"n":3,"t":"c"}]}""", 3))
        assertNull(TranslateConnectors.parseLines("""{"lines":[{"n":1,"t":"a"},{"n":2,"t":"b"},{"n":4,"t":"d"}]}""", 3))
        assertNull(TranslateConnectors.parseLines("""{"lines":["a","b"]}""", 2))
        assertEquals(listOf("a"), TranslateConnectors.parseLines("""{"lines":["a"]}""", 1))
    }

    @Test
    fun `a number echoed in the text, a number written oddly and an empty text are read`() {
        assertEquals(listOf("Hallo.", "Dag.", ""), TranslateConnectors.parseLines(
            """{"lines":[{"n":1.0,"t":"1. Hallo."},{"n":"2.","t":"Dag."},{"n":3,"t":null}]}""", 3))
    }

    @Test
    fun `a plain list of the right length is told apart from a wrong answer`() {
        val body = """{"choices":[{"message":{"content":"{\"lines\":[\"Hallo.\",\"Dag.\"]}"},"finish_reason":"stop"}]}"""
        assertEquals(TranslateReply.Unnumbered(listOf("Hallo.", "Dag.")),
            TranslateConnectors.parse(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(200, body), 2))
    }

    @Test
    fun `a reply with the wrong number of lines is a bad answer`() {
        val body = """{"choices":[{"message":{"content":"{\"lines\":[\"Hallo.\"]}"},"finish_reason":"stop"}]}"""
        val reply = TranslateConnectors.parse(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(200, body), 2)
        assertEquals(TranslateReply.BadAnswer, reply)
    }

    @Test
    fun `gemini reply lines are read and thinking parts skipped`() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"{\"lines\":[{\"n\":1,\"t\":\"Hallo.\"},{\"n\":2,\"t\":\"Dag.\"}]}"}]},"finishReason":"STOP"}]}"""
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
    fun `gemini's minute limit is no used up allowance although it speaks of billing`() {
        val text = "You exceeded your current quota, please check your plan and billing details."
        val minute = """{"error":{"code":429,"message":"$text Please retry in 21.4s.","details":[{"violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},{"retryDelay":"21s"}]}}"""
        val day = """{"error":{"code":429,"message":"$text","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]},{"retryDelay":"21s"}]}}"""
        val credit = """{"error":{"code":429,"message":"Your prepayment credits are depleted. Manage your project and billing."}}"""
        assertEquals(TranslateReply.Busy(21_000L), TranslateConnectors.failure(AskHttpResponse(429, minute)))
        assertEquals(TranslateReply.OutOfAllowance, TranslateConnectors.failure(AskHttpResponse(429, day)))
        assertEquals(TranslateReply.OutOfAllowance, TranslateConnectors.failure(AskHttpResponse(429, credit)))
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
    fun `openrouter requests pin the tested provider and keep the reply format`() {
        val config = AskConfig(AskProvider.OPENROUTER, "k")
        val prompt = buildTranslatePrompt("Dune", TranslateLanguages.all.first { it.code == "nl" }, listOf("Hi."), emptyList(), TranslateGlossary.EMPTY)
        val luna = JSONObject(TranslateConnectors.request(config, "openai/gpt-6-luna", prompt).body!!)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", TranslateConnectors.request(config, "openai/gpt-6-luna", prompt).url)
        assertEquals("low", luna.getJSONObject("reasoning").getString("effort"))
        assertTrue(!luna.has("reasoning_effort"))
        assertTrue(!luna.has("temperature"))
        assertEquals(16_000, luna.getInt("max_tokens"))
        assertEquals("openai", luna.getJSONObject("provider").getJSONArray("only").getString(0))
        assertEquals("deny", luna.getJSONObject("provider").getString("data_collection"))
        assertTrue(luna.getJSONObject("provider").getBoolean("require_parameters"))
        val gemini = JSONObject(TranslateConnectors.request(config, "google/gemini-3.1-flash-lite", prompt).body!!)
        assertEquals("google-ai-studio", gemini.getJSONObject("provider").getJSONArray("only").getString(0))
        assertEquals(0.2, gemini.getDouble("temperature"), 0.0)
        assertTrue(!gemini.has("reasoning"))
        assertEquals(16_000, gemini.getInt("max_tokens"))
        assertEquals("json_object", gemini.getJSONObject("response_format").getString("type"))
    }

    @Test
    fun `openrouter's stated price is the cost, and low credit is its own stop`() {
        val config = AskConfig(AskProvider.OPENROUTER, "k")
        val result = TranslateConnectors.parseResult(config, AskHttpResponse(200,
            """{"choices":[{"message":{"content":"{\"lines\":[\"a\"]}"}}],"usage":{"prompt_tokens":100,"completion_tokens":40,"cost":0.000123}}"""), 1)
        assertEquals(123L, result.costMicroUsd)
        val direct = TranslateConnectors.parseResult(AskConfig(AskProvider.CHATGPT, "k"), AskHttpResponse(200,
            """{"choices":[{"message":{"content":"{\"lines\":[\"a\"]}"}}],"usage":{"prompt_tokens":100,"completion_tokens":40,"cost":0.5}}"""), 1)
        assertNull(direct.costMicroUsd)
        val low = """{"error":{"code":402,"message":"Insufficient credits"}}"""
        assertEquals(TranslateReply.CreditLow, TranslateConnectors.failure(AskHttpResponse(402, low), AskProvider.OPENROUTER))
        assertEquals(TranslateReply.OutOfAllowance, TranslateConnectors.failure(AskHttpResponse(402, low), AskProvider.CHATGPT))
    }

    @Test
    fun `the prompt names the subtitle style and carries the glossary`() {
        val arabic = TranslateLanguages.all.first { it.code == "ar" }
        val p = buildTranslatePrompt("Dune", arabic, listOf("Paul?"), listOf("Earlier."), TranslateGlossary.of(listOf("Paul Atreides", "Chani")))
        assertTrue(p.system.contains("Modern Standard Arabic"))
        assertTrue(p.system.contains("Paul Atreides, Chani"))
        assertTrue(p.system.contains("exactly 1 items"))
        assertTrue(p.user.startsWith("Earlier lines"))
        assertTrue(p.user.endsWith("1. Paul?"))
        assertTrue(p.system.contains("<br>"))
    }

    @Test
    fun `the stronger choice puts each service's stronger model first, the cheaper one behind it`() {
        assertEquals(listOf("gemini-3.6-flash", "gemini-3.1-flash-lite"), TranslateModels.chain(AskConfig(AskProvider.GEMINI, "k"), higherQuality = true))
        assertEquals(listOf("gpt-6.1-terra", "gpt-6-luna"), TranslateModels.chain(AskConfig(AskProvider.CHATGPT, "k"), higherQuality = true))
        val korean = TranslateLanguages.forPreference("ko")!!
        assertEquals(
            listOf("google/gemini-3.6-flash", "google/gemini-3.1-flash-lite", "openai/gpt-6.1-terra", "openai/gpt-6-luna"),
            TranslateModels.chain(AskConfig(AskProvider.OPENROUTER, "k"), higherQuality = true, language = korean)
        )
        assertEquals(TranslateModels.chain(AskConfig(AskProvider.GROQ, "k")), TranslateModels.chain(AskConfig(AskProvider.GROQ, "k"), higherQuality = true))
        assertFalse(TranslateModels.hasStrongerModel(AskProvider.GROQ))
        assertTrue(TranslateModels.hasStrongerModel(AskProvider.GEMINI))
    }

    @Test
    fun `gemini flash thinks little and costs more per line than flash-lite`() {
        val flash = JSONObject(TranslateConnectors.request(AskConfig(AskProvider.GEMINI, "k"), "gemini-3.6-flash", prompt).body!!)
        assertEquals("low", flash.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        val lite = JSONObject(TranslateConnectors.request(AskConfig(AskProvider.GEMINI, "k"), "gemini-3.1-flash-lite", prompt).body!!)
        assertFalse(lite.getJSONObject("generationConfig").has("thinkingConfig"))
        assertTrue(TranslateModels.microUsdPerLine("gemini-3.6-flash") > TranslateModels.microUsdPerLine("gemini-3.1-flash-lite"))
    }

    @Test
    fun `openrouter keeps terra and gemini flash on providers that keep no data`() {
        assertEquals("openai", com.nuvio.tv.core.scout.ask.OpenRouterModels.providerFor("openai/gpt-6.1-terra"))
        assertEquals("google-ai-studio", com.nuvio.tv.core.scout.ask.OpenRouterModels.providerFor("google/gemini-3.6-flash"))
    }
}
