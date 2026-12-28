package com.nuvio.tv.core.gemini

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal data class AiPrompt(
    val input: String,
    val maxTokens: Int,
    val instruction: String = "",
    val json: Boolean = false,
    val search: Boolean = false,
    val schema: JsonObject? = null
) {
    fun request(credentials: AiCredential): Request {
        val provider = credentials.provider
        val builder = Request.Builder().url(provider.endpoint)
        val payload = when (provider) {
            AiProvider.GEMINI -> {
                builder.header("x-goog-api-key", credentials.key)
                buildJsonObject {
                    fun part(text: String) = buildJsonObject {
                        put("parts", buildJsonArray { add(buildJsonObject { put("text", text) }) })
                    }
                    if (instruction.isNotEmpty()) put("systemInstruction", part(instruction))
                    put("contents", buildJsonArray { add(part(input)) })
                    if (search) put("tools", buildJsonArray { add(buildJsonObject { put("google_search", buildJsonObject {}) }) })
                    put("generationConfig", buildJsonObject {
                        put("maxOutputTokens", maxTokens)
                        if (json) put("responseMimeType", "application/json")
                        schema?.let { put("responseSchema", it) }
                    })
                }
            }
            AiProvider.CLAUDE -> {
                builder.header("x-api-key", credentials.key).header("anthropic-version", "2023-06-01")
                buildJsonObject {
                    put("model", provider.model)
                    put("max_tokens", maxTokens)
                    instructions().takeIf(String::isNotBlank)?.let { put("system", it) }
                    put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", input) }) })
                    if (search) put("tools", buildJsonArray { add(buildJsonObject {
                        put("type", "web_search_20250305"); put("name", "web_search"); put("max_uses", 3)
                    }) })
                }
            }
            AiProvider.OPENAI, AiProvider.GROK -> {
                builder.header("Authorization", "Bearer ${credentials.key}")
                buildJsonObject {
                    put("model", provider.model)
                    put("store", false)
                    put("input", buildJsonArray {
                        if (instructions().isNotBlank()) add(buildJsonObject {
                            put("role", "system")
                            put("content", instructions())
                        })
                        add(buildJsonObject { put("role", "user"); put("content", input) })
                    })
                    put("max_output_tokens", maxTokens.coerceAtLeast(512))
                    put("reasoning", buildJsonObject { put("effort", "low") })
                    if (search) put("tools", buildJsonArray { add(buildJsonObject { put("type", "web_search") }) })
                    if (json) put("text", buildJsonObject { put("format", buildJsonObject { put("type", "json_object") }) })
                }
            }
        }
        return builder.post(payload.toString().toRequestBody("application/json".toMediaType())).build()
    }

    private fun instructions() = listOfNotNull(
        instruction.takeIf { it.isNotEmpty() },
        if (json) "Return only a JSON object with no markdown or commentary." else null
    ).joinToString("\n")
}

internal data class AiCitation(val url: String, val title: String, val start: Int, val end: Int)
internal data class AiText(val text: String, val citations: List<AiCitation>)

internal class AiReply(val provider: AiProvider, val raw: String) {
    private val root by lazy { Json.parseToJsonElement(raw).jsonObject }
    val parts: List<AiText> by lazy {
        when (provider) {
            AiProvider.GEMINI -> {
                val candidate = root.objects("candidates").firstOrNull()
                (candidate?.get("content") as? JsonObject)?.objects("parts").orEmpty()
                    .filter { it.string("thought") != "true" }
                    .mapNotNull { it.string("text")?.let { value -> AiText(value, emptyList()) } }
            }
            AiProvider.CLAUDE -> {
                if (root.string("stop_reason") != "end_turn") throw IOException("Claude returned an incomplete answer.")
                root.objects("content").filter { it.string("type") == "text" }.map { block ->
                    val text = block.string("text").orEmpty()
                    val sources = block.objects("citations").filter { it.string("type") == "web_search_result_location" }
                    val start = text.indexOfFirst { !it.isWhitespace() }
                    val end = text.indexOfLast { !it.isWhitespace() } + 1
                    AiText(text, if (start < 0) emptyList() else sources.mapNotNull { citation(it, start, end) })
                }
            }
            AiProvider.OPENAI, AiProvider.GROK -> {
                if (root.string("status") != "completed") throw IOException("${provider.label} returned an incomplete answer.")
                root.objects("output").filter { it.string("type") == "message" && it.string("role") == "assistant" }
                    .flatMap { it.objects("content") }.filter { it.string("type") == "output_text" }.map { block ->
                        val text = block.string("text").orEmpty()
                        val sources = block.objects("annotations").filter { it.string("type") == "url_citation" }
                        val count = text.codePointCount(0, text.length)
                        AiText(text, sources.mapNotNull { source ->
                            val start = source.string("start_index")?.toIntOrNull() ?: return@mapNotNull null
                            val end = source.string("end_index")?.toIntOrNull() ?: return@mapNotNull null
                            if (start !in 0 until end || end > count) null
                            else citation(source, text.offsetByCodePoints(0, start), text.offsetByCodePoints(0, end))
                        })
                    }
            }
        }
    }

    fun text(): String = parts.joinToString("") { it.text }.trim().ifBlank {
        throw IOException("${provider.label} returned no usable answer.")
    }

    private fun citation(source: JsonObject, start: Int, end: Int): AiCitation? {
        val url = source.string("url")?.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return AiCitation(url.toString(), source.string("title") ?: url.host, start, end)
    }
}

private fun JsonObject.string(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.objects(name: String) = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
