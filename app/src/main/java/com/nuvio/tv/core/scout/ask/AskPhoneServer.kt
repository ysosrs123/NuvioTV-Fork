package com.nuvio.tv.core.scout.ask

import android.content.Context
import com.nuvio.tv.core.server.PhonePageServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

private const val MAX_BODY_BYTES = 16 * 1024

data class AskPhoneKeyStatus(val provider: AskProvider, val hasKey: Boolean, val model: String)

data class AskPhoneState(
    val selected: AskProvider,
    val active: AskProvider?,
    val providers: List<AskPhoneKeyStatus>,
    val testMessage: String?,
    val testGood: Boolean
)

/**
 * Runs only while the Ask screen is in front. Another device on the network cannot add a key or a question; a stored
 * key is never sent back out.
 */
class AskPhoneServer(
    private val page: () -> String,
    private val state: () -> AskPhoneState,
    private val onKey: (AskConfig) -> Boolean,
    private val onQuestion: (String) -> Unit,
    private val logo: () -> ByteArray?,
    port: Int,
    context: Context? = null
) : PhonePageServer(port, context) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The page asks for the state every two seconds. */
    override fun countsAsUse(session: IHTTPSession): Boolean = session.uri != "/api/state"

    override fun answer(session: IHTTPSession): Response {
        if (session.method == Method.GET && session.uri == "/") return html(page())
        if (session.method == Method.GET && session.uri == "/logo.png") {
            val bytes = logo() ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found").closing()
            return newFixedLengthResponse(Response.Status.OK, "image/png", ByteArrayInputStream(bytes), bytes.size.toLong())
        }
        return when {
            session.method == Method.GET && session.uri == "/api/state" -> ok(stateJson(state()).toString())
            session.method == Method.POST && session.uri == "/api/key" -> handleKey(session)
            session.method == Method.POST && session.uri == "/api/question" -> handleQuestion(session)
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found").closing()
        }
    }

    private fun handleKey(session: IHTTPSession): Response {
        val body = readBody(session) ?: return badRequest()
        val config = parseAskPhoneKey(body) ?: return badRequest()
        return if (onKey(config)) ok("""{"status":"saved"}""") else badRequest()
    }

    private fun handleQuestion(session: IHTTPSession): Response {
        val body = readBody(session) ?: return badRequest()
        val question = body.text("question")?.trim()?.take(ASK_MAX_QUESTION).orEmpty()
        if (question.isEmpty()) return badRequest()
        onQuestion(question)
        return ok("""{"status":"asked"}""")
    }

    private fun readBody(session: IHTTPSession): JsonObject? {
        val length = session.headers["content-length"]?.toIntOrNull() ?: return null
        if (length !in 1..MAX_BODY_BYTES) return null
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = session.inputStream.read(buffer, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return runCatching {
            json.parseToJsonElement(String(buffer, 0, offset, StandardCharsets.UTF_8)).jsonObject
        }.getOrNull()
    }

    private fun html(body: String) = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", body)
    private fun ok(body: String) = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body)
    private fun badRequest() = newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8", """{"error":"bad request"}""").closing()

    /** A refused request's body may be unread, and would be taken for the next request on the same connection. */
    private fun Response.closing(): Response = apply { addHeader("connection", "close") }

    companion object {
        fun startOnAvailablePort(
            page: () -> String,
            state: () -> AskPhoneState,
            onKey: (AskConfig) -> Boolean,
            onQuestion: (String) -> Unit,
            logo: () -> ByteArray? = { null },
            startPort: Int = 8103,
            maxAttempts: Int = 10,
            context: Context? = null
        ): AskPhoneServer? {
            for (port in startPort until startPort + maxAttempts) {
                try {
                    return AskPhoneServer(page, state, onKey, onQuestion, logo, port, context).also { it.start(SOCKET_READ_TIMEOUT, false) }
                } catch (_: Exception) {
                }
            }
            return null
        }
    }
}

private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

internal fun parseAskPhoneKey(body: JsonObject): AskConfig? {
    val provider = AskProvider.fromId(body.text("provider")) ?: return null
    val key = body.text("key")?.trim().orEmpty()
    if (key.isEmpty() || key.length > 1024 || key.any { it.code !in 33..126 }) return null
    return AskConfig(provider, key)
}

internal fun stateJson(state: AskPhoneState): JsonObject = buildJsonObject {
    put("selected", state.selected.id)
    state.active?.let { put("active", it.id) }
    state.testMessage?.let { put("test", it) }
    put("testGood", state.testGood)
    putJsonArray("providers") {
        state.providers.forEach {
            addJsonObject {
                put("id", it.provider.id)
                put("hasKey", it.hasKey)
                put("model", it.model)
            }
        }
    }
}
