package com.nuvio.tv.core.gemini

import com.nuvio.tv.core.network.consumeCancellableResponse
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val GEMINI_MODEL = "gemini-3.5-flash-lite"

@Singleton
class AiTransport @Inject constructor() {
    private val http = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()

    private val searchHttp = http.newBuilder().callTimeout(120, TimeUnit.SECONDS).readTimeout(110, TimeUnit.SECONDS).build()

    internal suspend fun request(payload: AiPrompt, key: AiCredential, onQuota: (GeminiQuota) -> Unit = {}): AiReply {
        val provider = key.provider
        val request = payload.request(key)
        val client = if (payload.search && provider != AiProvider.GEMINI) searchHttp else http
        return client.newCall(request).consumeCancellableResponse { response ->
            if (response.code == 429) {
                val details = response.peekBody(16_384).use { it.string() }
                val parsed = GeminiQuota.parse(response.header("Retry-After"), System.currentTimeMillis(), details)
                val quota = if (provider == AiProvider.GEMINI) parsed else parsed.copy(message = "${provider.label} limited this request (HTTP 429). Check your API quota or try again later.")
                onQuota(quota)
                throw IOException(quota.message)
            }
            if (!response.isSuccessful) throw IOException(when (response.code) {
                400 -> "${provider.label} rejected the request. Check the key and model access for this project."
                401, 403 -> "${provider.label} rejected this API key or account access."
                402 -> "Check your ${provider.label} API credits."
                404 -> "${provider.label} reports that ${provider.model} is unavailable for this project (HTTP 404)."
                503 -> "${provider.label} is temporarily unavailable (HTTP 503). Try again shortly."
                else -> "${provider.label} lookup failed (HTTP ${response.code})."
            })
            AiReply(provider, response.body?.string() ?: throw IOException("${provider.label} returned no answer."))
        }
    }
}
