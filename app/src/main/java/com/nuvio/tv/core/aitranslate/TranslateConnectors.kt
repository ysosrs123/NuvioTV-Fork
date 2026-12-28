package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskFormat
import com.nuvio.tv.core.scout.ask.AskHttpRequest
import com.nuvio.tv.core.scout.ask.AskHttpResponse
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.core.scout.ask.OpenRouterModels
import com.nuvio.tv.core.scout.ask.putOpenRouterRouting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The translation model for each service, best value first. The rest are tried when one is refused or busy. */
object TranslateModels {
    /**
     * The models a key tries in order. An OpenRouter key runs both tested families: the one the language does best
     * with first, the other when it is busy or refused. The stronger choice puts each service's stronger model
     * first and keeps the cheaper one behind it; Groq has only the one model.
     */
    fun chain(config: AskConfig, higherQuality: Boolean = false, language: TranslateLanguage? = null): List<String> = when (config.provider) {
        AskProvider.OPENROUTER -> {
            val openAi = if (higherQuality) listOf(OpenRouterModels.TERRA, OpenRouterModels.LUNA) else listOf(OpenRouterModels.LUNA)
            val google = if (higherQuality) listOf(OpenRouterModels.GEMINI_FLASH, OpenRouterModels.GEMINI_FLASH_LITE) else listOf(OpenRouterModels.GEMINI_FLASH_LITE)
            val lunaFirst = language == null || TranslateLanguages.serviceFor(language, setOf(AskProvider.CHATGPT, AskProvider.GEMINI)) != AskProvider.GEMINI
            if (lunaFirst) openAi + google else google + openAi
        }
        AskProvider.GEMINI -> if (higherQuality) listOf(GEMINI_FLASH, "gemini-3.1-flash-lite") else listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite")
        AskProvider.CHATGPT -> if (higherQuality) listOf("gpt-6.1-terra", "gpt-6-luna") else listOf("gpt-6-luna")
        AskProvider.CLAUDE -> if (higherQuality) listOf("claude-sonnet-5-5") else listOf("claude-sonnet-5-5", "claude-haiku-5-5")
        AskProvider.GROQ -> listOf("openai/gpt-oss-120b")
    }

    /** Whether the stronger choice changes anything for this service. */
    fun hasStrongerModel(provider: AskProvider): Boolean = provider != AskProvider.GROQ

    private const val GEMINI_FLASH = "gemini-3.6-flash"

    /** A full Flash model thinks at length by default; a subtitle line needs little. */
    fun geminiThinksLow(model: String): Boolean {
        val name = model.substringAfterLast('/')
        return name.startsWith("gemini-") && name.contains("-flash") && !name.contains("lite")
    }

    /** Busy answers in a row before the next model is tried: an OpenRouter key tries again once, then switches. */
    fun busyBeforeSwitch(provider: AskProvider): Int =
        if (provider == AskProvider.OPENROUTER) 2 else TranslationRun.MODEL_SWITCH_AFTER

    /**
     * Rough cost of one subtitle line in millionths of a US dollar, from each model's cost for a two-hour film
     * (about 1,200 lines, context and instructions included). Unknown models count high. A free Gemini key
     * costs nothing but is counted at the paid price, so the limit errs on the safe side.
     */
    fun microUsdPerLine(model: String): Int {
        val name = model.substringAfterLast('/').lowercase()
        return when {
            name.startsWith("gpt-6-luna") -> 9
            name.startsWith("gpt-6.1-terra") -> 68
            name.startsWith("claude-sonnet") -> 217
            name.startsWith("claude-haiku") -> 24
            name.startsWith("gemini-3.1-flash-lite") -> 24
            name.startsWith("gemini-3.6-flash") -> 48
            name.startsWith("gemini") -> 40
            name.startsWith("gpt-oss") -> 16
            else -> 250
        }
    }

    /** Price per token in millionths of a US dollar (input, output), the same as US$ per million tokens. */
    fun microUsdPerToken(model: String): Pair<Double, Double> {
        val name = model.substringAfterLast('/').lowercase()
        return when {
            name.startsWith("gpt-6-luna") -> 0.10 to 0.50
            name.startsWith("gpt-6.1-terra") -> 1.0 to 5.0
            name.startsWith("claude-sonnet") -> 2.0 to 10.0
            name.startsWith("claude-haiku") -> 0.10 to 0.50
            name.startsWith("gemini-3.1-flash-lite") -> 0.25 to 1.50
            name.startsWith("gemini-3.6-flash") -> 0.50 to 3.00
            name.startsWith("gemini") -> 0.30 to 2.50
            name.startsWith("gpt-oss-120b") -> 0.33 to 0.71
            else -> 2.0 to 10.0
        }
    }

    /** What a reply cost from the token counts it reports. */
    fun costMicroUsd(model: String, usage: TranslateUsage): Long {
        val (input, output) = microUsdPerToken(model)
        return Math.round(usage.inputTokens * input + usage.outputTokens * output)
    }

    /** Groq's models translate clearly worse than the others. */
    fun isRougher(provider: AskProvider): Boolean = provider == AskProvider.GROQ
}

sealed interface TranslateReply {
    data class Lines(val lines: List<String>) : TranslateReply
    /** Per-minute limits: wait and go on. */
    data class Busy(val retryAfterMs: Long?) : TranslateReply
    /** The day's allowance or the credit is used up: stop until tomorrow or until the viewer adds credit. */
    data object OutOfAllowance : TranslateReply
    /** The OpenRouter account ran short of credit. Every model runs on that credit, so the run pauses. */
    data object CreditLow : TranslateReply
    data object BadKey : TranslateReply
    data object ModelRefused : TranslateReply
    data object Declined : TranslateReply
    /** The reply did not hold exactly the lines asked for. */
    data object BadAnswer : TranslateReply
    /** The right count of lines, but without their numbers, so nothing proves each is on its own subtitle. */
    data class Unnumbered(val lines: List<String>) : TranslateReply
    /** A refusal the code does not know, such as a custom service that rejects the request's shape. */
    data object Rejected : TranslateReply
    data object Network : TranslateReply
}

data class TranslateUsage(val inputTokens: Long, val outputTokens: Long)

/**
 * [billed] is false when the service turned the request away before doing any work. [costMicroUsd] is what the
 * service says the reply cost, when it says so.
 */
data class TranslateResult(val reply: TranslateReply, val usage: TranslateUsage?, val billed: Boolean, val costMicroUsd: Long? = null)

internal object TranslateConnectors {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val CLAUDE_API_VERSION = "2023-06-01"
    private const val MAX_OUTPUT_TOKENS = 16_000

    fun request(config: AskConfig, model: String, prompt: TranslatePrompt): AskHttpRequest {
        val base = config.effectiveBase
        return when (config.provider.format) {
            AskFormat.OPENAI -> AskHttpRequest(
                "$base/chat/completions",
                mapOf("Authorization" to "Bearer ${config.key}", "Content-Type" to "application/json"),
                buildJsonObject {
                    put("model", model)
                    putJsonArray("messages") {
                        addJsonObject { put("role", "system"); put("content", prompt.system) }
                        addJsonObject { put("role", "user"); put("content", prompt.user) }
                    }
                    putJsonObject("response_format") { put("type", "json_object") }
                    if (config.provider == AskProvider.OPENROUTER) {
                        put("max_tokens", MAX_OUTPUT_TOKENS)
                        if (OpenRouterModels.takesReasoning(model)) putJsonObject("reasoning") { put("effort", "low") }
                        else put("temperature", 0.2)
                        putOpenRouterRouting(model)
                    } else if (usesReasoningEffort(model)) put("reasoning_effort", "low") else put("temperature", 0.2)
                }.toString()
            )
            // Claude 5.5 models refuse temperature and a prefilled answer.
            AskFormat.CLAUDE -> AskHttpRequest(
                "$base/messages",
                mapOf("x-api-key" to config.key, "anthropic-version" to CLAUDE_API_VERSION, "Content-Type" to "application/json"),
                buildJsonObject {
                    put("model", model)
                    put("max_tokens", MAX_OUTPUT_TOKENS)
                    put("system", prompt.system)
                    putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", prompt.user) } }
                }.toString()
            )
            AskFormat.GEMINI -> AskHttpRequest(
                "$base/models/$model:generateContent",
                mapOf("x-goog-api-key" to config.key, "Content-Type" to "application/json"),
                buildJsonObject {
                    putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", prompt.system) } } }
                    putJsonArray("contents") {
                        addJsonObject {
                            put("role", "user")
                            putJsonArray("parts") { addJsonObject { put("text", prompt.user) } }
                        }
                    }
                    putJsonObject("generationConfig") {
                        put("responseMimeType", "application/json")
                        put("temperature", 0.2)
                        if (TranslateModels.geminiThinksLow(model)) putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
                    }
                }.toString()
            )
        }
    }

    private fun usesReasoningEffort(model: String): Boolean {
        val name = model.substringAfterLast('/')
        return name.startsWith("gpt-5") || name.startsWith("gpt-6") || name.startsWith("gpt-oss") || name.matches(Regex("o\\d.*"))
    }

    fun parse(config: AskConfig, response: AskHttpResponse, expected: Int): TranslateReply = parseResult(config, response, expected).reply

    fun parseResult(config: AskConfig, response: AskHttpResponse, expected: Int): TranslateResult {
        failure(response, config.provider)?.let { return TranslateResult(it, usage = null, billed = false) }
        val root = runCatching { json.parseToJsonElement(response.body).jsonObject }.getOrNull()
            ?: return TranslateResult(TranslateReply.BadAnswer, usage = null, billed = true)
        return TranslateResult(parseReply(config, root, expected), usage(config, root), billed = true, reportedCost(config, root))
    }

    /**
     * What a finished reply cost: the price the service states, else its token counts at the model's price.
     * A request the service turned away costs nothing; null when a reply gives neither.
     */
    fun replyCostMicroUsd(config: AskConfig, model: String, response: AskHttpResponse): Long? {
        if (response.code !in 200..299) return 0L
        val root = runCatching { json.parseToJsonElement(response.body).jsonObject }.getOrNull() ?: return null
        return reportedCost(config, root) ?: usage(config, root)?.let { TranslateModels.costMicroUsd(model, it) }
    }

    /** OpenRouter gives each reply's price in US dollars. */
    private fun reportedCost(config: AskConfig, root: JsonObject): Long? {
        if (config.provider != AskProvider.OPENROUTER) return null
        val usd = ((root["usage"] as? JsonObject)?.get("cost") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return null
        return if (usd.isFinite() && usd >= 0.0) Math.round(usd * 1_000_000) else null
    }

    /** OpenAI, Claude and Gemini all report the tokens a reply used; thinking tokens are billed as output. */
    private fun usage(config: AskConfig, root: JsonObject): TranslateUsage? {
        fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        return when (config.provider.format) {
            AskFormat.OPENAI -> (root["usage"] as? JsonObject)?.let { u ->
                val input = u.long("prompt_tokens") ?: return null
                TranslateUsage(input, u.long("completion_tokens") ?: 0L)
            }
            AskFormat.CLAUDE -> (root["usage"] as? JsonObject)?.let { u ->
                val input = u.long("input_tokens") ?: return null
                TranslateUsage(input + (u.long("cache_creation_input_tokens") ?: 0L) + (u.long("cache_read_input_tokens") ?: 0L), u.long("output_tokens") ?: 0L)
            }
            AskFormat.GEMINI -> (root["usageMetadata"] as? JsonObject)?.let { u ->
                val input = u.long("promptTokenCount") ?: return null
                TranslateUsage(input, (u.long("candidatesTokenCount") ?: 0L) + (u.long("thoughtsTokenCount") ?: 0L))
            }
        }
    }

    private fun parseReply(config: AskConfig, root: JsonObject, expected: Int): TranslateReply {
        val text = when (config.provider.format) {
            AskFormat.OPENAI -> {
                val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return TranslateReply.BadAnswer
                val message = choice["message"] as? JsonObject
                if (choice.string("finish_reason") == "content_filter" || message?.string("refusal") != null) return TranslateReply.Declined
                message?.string("content")
            }
            AskFormat.CLAUDE -> {
                if (root.string("stop_reason") == "refusal") return TranslateReply.Declined
                (root["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    .filter { it.string("type") == "text" }.joinToString("") { it.string("text").orEmpty() }
            }
            AskFormat.GEMINI -> {
                if ((root["promptFeedback"] as? JsonObject)?.string("blockReason") != null) return TranslateReply.Declined
                val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return TranslateReply.BadAnswer
                val finish = candidate.string("finishReason")
                if (finish == "SAFETY" || finish == "PROHIBITED_CONTENT" || finish == "BLOCKLIST") return TranslateReply.Declined
                ((candidate["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    .filterNot { it.string("thought") == "true" }.joinToString("") { it.string("text").orEmpty() }
            }
        }
        val reply = text.orEmpty()
        return parseLines(reply, expected)?.let { TranslateReply.Lines(it) }
            ?: parsePlainLines(reply, expected)?.let { TranslateReply.Unnumbered(it) }
            ?: TranslateReply.BadAnswer
    }

    /**
     * The reply's lines put in order by their numbers, or null when a number is missing, doubled or out of range,
     * so a skipped or repeated line can never move its neighbours onto the wrong subtitle. Models wrap the JSON in
     * fences or thinking text, and some send numbered strings instead of objects. Only a lone line may be unnumbered.
     */
    fun parseLines(text: String, expected: Int): List<String>? {
        val array = replyLines(text)?.takeIf { it.size == expected } ?: return null
        val byNumber = arrayOfNulls<String>(expected)
        for (item in array) {
            val (number, value) = numbered(item) ?: (if (expected == 1) unnumbered(item)?.let { 1 to it } else null) ?: return null
            if (number !in 1..expected || byNumber[number - 1] != null) return null
            byNumber[number - 1] = value
        }
        return byNumber.map { it.orEmpty() }
    }

    /** A reply in the plain list form, every line a string in order: right only if the model kept the order. */
    fun parsePlainLines(text: String, expected: Int): List<String>? {
        val array = replyLines(text)?.takeIf { it.size == expected } ?: return null
        return array.map { item -> ((item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null).replace(LINE_NUMBER, "").trim() }
    }

    /** Models wrap the JSON in fences or thinking text. */
    private fun replyLines(text: String): JsonArray? {
        val cleaned = text.replace(Regex("(?s)<think>.*?</think>"), "")
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root = runCatching { json.parseToJsonElement(cleaned.substring(start, end + 1)).jsonObject }.getOrNull() ?: return null
        return root["lines"] as? JsonArray
    }

    private fun numbered(item: JsonElement): Pair<Int, String>? {
        if (item is JsonObject) {
            val number = (item["n"] as? JsonPrimitive)?.contentOrNull?.trim()?.trimEnd('.', ')')?.toDoubleOrNull()
                ?.takeIf { it % 1.0 == 0.0 }?.toInt() ?: return null
            val value = (item["t"] ?: return null).let { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
            return number to value.replace(Regex("^\\s*$number[.)]\\s+"), "").trim()
        }
        val value = (item as? JsonPrimitive)?.contentOrNull ?: return null
        val match = LINE_NUMBER.find(value) ?: return null
        return match.groupValues[1].toInt() to value.substring(match.range.last + 1).trim()
    }

    private fun unnumbered(item: JsonElement): String? =
        ((if (item is JsonObject) item["t"] else item) as? JsonPrimitive)?.contentOrNull?.replace(LINE_NUMBER, "")?.trim()

    private val LINE_NUMBER = Regex("^\\s*(\\d+)[.)]\\s+")

    /**
     * Gemini words its per-minute 429 with "quota" just like a daily cap, so only a per-day or credit
     * message stops the run; every other 429 is waited out. Its text also says "check your plan and billing
     * details", so a minute limit is told by the quota it names or the time it asks to wait.
     */
    fun failure(response: AskHttpResponse, provider: AskProvider? = null): TranslateReply? {
        if (response.code in 200..299) return null
        val body = response.body.lowercase()
        val perDay = "perday" in body || "per day" in body || "per_day" in body
        val minuteLimit = response.code == 429 && !perDay && "insufficient_quota" !in body &&
            ("perminute" in body || "per minute" in body || retryDelayMs(body) != null)
        return when {
            minuteLimit -> TranslateReply.Busy(retryDelayMs(body))
            provider == AskProvider.OPENROUTER && response.code == 402 -> TranslateReply.CreditLow
            response.code == 402 || "insufficient_quota" in body || "credit balance" in body || "billing" in body -> TranslateReply.OutOfAllowance
            response.code == 429 && perDay -> TranslateReply.OutOfAllowance
            response.code == 429 -> TranslateReply.Busy(retryDelayMs(body))
            response.code == 401 -> TranslateReply.BadKey
            response.code == 400 && ("api key not valid" in body || "api_key_invalid" in body) -> TranslateReply.BadKey
            response.code == 404 -> TranslateReply.ModelRefused
            (response.code == 400 || response.code == 403) && modelRefused(body) -> TranslateReply.ModelRefused
            response.code == 403 -> TranslateReply.BadKey
            response.code == 408 || response.code >= 500 -> TranslateReply.Busy(null)
            else -> TranslateReply.Rejected
        }
    }

    private val MODEL_REFUSALS = listOf(
        "not found", "does not exist", "decommissioned", "deprecated", "no longer", "not supported",
        "does not have access", "do not have access", "not available", "model_not_found", "not allowed to use"
    )

    private fun modelRefused(body: String): Boolean = "model" in body && "api key" !in body && MODEL_REFUSALS.any { it in body }

    private val RETRY_DELAY = Regex(""""retrydelay"\s*:\s*"([0-9]+(?:\.[0-9]+)?)s"""")

    private fun retryDelayMs(body: String): Long? =
        RETRY_DELAY.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1_000).toLong() }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
}
