package com.nuvio.tv.core.gemini

import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

internal data class GeminiQuota(val message: String, val retryAfterMs: Long) {
    companion object {
        fun parse(retryAfter: String?, now: Long, body: String = ""): GeminiQuota {
            val error = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("error") as? JsonObject
            val details = (error?.get("details") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val violations = details.flatMap { (it["violations"] as? JsonArray).orEmpty() }.filterIsInstance<JsonObject>()
            val limits = violations.mapNotNull { (it["quotaId"] as? JsonPrimitive)?.content?.replace("_", "")?.lowercase() }
            val daily = limits.any { "perday" in it }
            val resetDelay = if (daily) {
                val pacific = ZoneId.of("America/Los_Angeles")
                Instant.ofEpochMilli(now).atZone(pacific).toLocalDate().plusDays(1)
                    .atStartOfDay(pacific).toInstant().toEpochMilli() - now
            } else 0L
            val header = retryAfter?.trim().orEmpty()
            val headerDelay = header.toLongOrNull()?.coerceIn(0, (Long.MAX_VALUE - now) / 1000)?.times(1000)
                ?: runCatching { ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now }.getOrNull()
            val retryDelay = details.mapNotNull { (it["retryDelay"] as? JsonPrimitive)?.content?.removeSuffix("s")?.toDoubleOrNull() }
                .filter { it.isFinite() && it >= 0 }.maxOrNull()?.let { ceil(it * 1000).toLong().coerceAtMost(Long.MAX_VALUE - now) }
            val message = when {
                violations.any { (it["quotaValue"] as? JsonPrimitive)?.longOrNull == 0L } ||
                    Regex("""\blimit:\s*0(?=\s|,|$)""", RegexOption.IGNORE_CASE).containsMatchIn((error?.get("message") as? JsonPrimitive)?.content.orEmpty()) ->
                    "Google reports a zero quota for this request (HTTP 429). Check the project's limits in Google AI Studio."
                daily -> "Google's daily Gemini limit was reached (HTTP 429). Daily quotas reset at midnight Pacific time."
                limits.any { "perminute" in it } -> "Google's per-minute Gemini limit was reached (HTTP 429). Try again later."
                else -> "Google limited this Gemini request (HTTP 429). Check the project's rate limits in Google AI Studio."
            }
            return GeminiQuota(message, maxOf(resetDelay, headerDelay ?: 0L, retryDelay ?: 0L))
        }
    }
}
