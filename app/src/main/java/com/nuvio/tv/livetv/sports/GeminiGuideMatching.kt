package com.nuvio.tv.livetv.sports

import com.nuvio.tv.core.gemini.GEMINI_MODEL
import com.nuvio.tv.core.gemini.GeminiQuota
import com.nuvio.tv.livetv.model.EpgProgram
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

internal enum class GuideMatchDecision { MATCH, DIFFERENT, UNCERTAIN }

/** A content-keyed decision cache and a persistent device-wide request budget, not another guide. */
internal class GeminiGuideCache(private val dir: File, usageDir: File = dir,
                                private val clock: () -> Long = System::currentTimeMillis) {
    init { dir.mkdirs(); usageDir.mkdirs() }
    private val usageFile = File(usageDir, "gemini-guide-usage.json")
    private fun read(file: File) = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
    private fun file(profile: Int) = File(dir, "gemini-guide-$profile.json")

    @Synchronized fun get(profile: Int, key: String): GuideMatchDecision? {
        val entry = (read(file(profile))?.get(key) as? JsonObject) ?: return null
        val at = entry["at"]?.jsonPrimitive?.longOrNull ?: return null
        if (clock() - at !in 0 until 3 * 24 * 60 * 60_000L) return null
        return entry["decision"]?.jsonPrimitive?.contentOrNull?.let { runCatching { GuideMatchDecision.valueOf(it) }.getOrNull() }
    }
    @Synchronized fun put(profile: Int, key: String, decision: GuideMatchDecision) {
        save(profile, mapOf(key to buildJsonObject { put("decision", decision.name) }), clock())
    }

    @Synchronized fun observations(profile: Int): Map<String, SportsGuideFixtures.Observation> {
        val now = clock()
        return read(file(profile)).orEmpty().mapNotNull { (key, value) ->
            val data = value as? JsonObject ?: return@mapNotNull null
            if ("decision" in data) return@mapNotNull null
            readObservation(data, now)?.let { key to it }
        }.toMap()
    }

    private fun readObservation(data: JsonObject, now: Long): SportsGuideFixtures.Observation? {
        fun field(key: String) = data[key] as? JsonPrimitive
        val at = field("at")?.longOrNull ?: return null
        if (now - at !in 0 until SportsGuideFixtures.VALID_MS) return null
        val url = field("url")?.contentOrNull ?: return SportsGuideFixtures.Observation(null, at)
        if (!SportsFixtureDiscovery.isSourceUrl(url)) return null
        val start = field("start")?.longOrNull ?: return null
        val name = field("competition")?.contentOrNull ?: return null
        val evidence = field("evidence")?.contentOrNull ?: return null
        return SportsGuideFixtures.Observation(SportsFixtureDiscovery.Proof(url, name, start, evidence), at)
    }

    @Synchronized fun remember(profile: Int, proofs: Map<String, SportsFixtureDiscovery.Proof?>): Long {
        val now = clock()
        val entries = proofs.mapValues { (_, proof) ->
            buildJsonObject {
                if (proof != null) {
                    put("url", proof.url); put("competition", proof.competition)
                    put("start", proof.startMs); put("evidence", proof.evidence)
                }
            }
        }
        save(profile, entries, now)
        return now
    }

    private fun save(profile: Int, updates: Map<String, JsonObject>, now: Long) {
        dir.mkdirs()
        val entries = read(file(profile)).orEmpty().filterValues {
            val at = ((it as? JsonObject)?.get("at") as? JsonPrimitive)?.longOrNull ?: return@filterValues false
            now - at in 0 until 3 * 24 * 60 * 60_000L
        }.toMutableMap()
        updates.forEach { (key, fields) -> entries[key] = JsonObject(fields + ("at" to JsonPrimitive(now))) }
        // No raw EPG descriptions, channel identifiers or API keys are retained.
        val bounded = entries.entries.sortedByDescending { it.value.jsonObject["at"]!!.jsonPrimitive.long }.take(500)
        file(profile).writeText(JsonObject(bounded.associate { it.key to it.value }).toString())
    }
    // All callers, including manual lookups and different profiles, share this on-device ledger.
    companion object {
        private val budgetLock = Any()

        fun quotaPause(quota: GeminiQuota): Long =
            maxOf(15 * 60_000L, quota.retryAfterMs.takeIf { it > 0 } ?: 3_600_000L)
    }

    fun reserve(automatic: Boolean = false): Boolean = reserveOrExplain(automatic) == null

    /** Returns the local reason when blocked, or records one attempt and returns null. */
    fun reserveOrExplain(automatic: Boolean = false): String? = synchronized(budgetLock) {
        val now = clock()
        val hour = 3_600_000L
        val day = 24 * hour
        val usage = read(usageFile)
        fun times(key: String) = (usage?.get(key) as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.longOrNull }.filter { it > now - day }.sorted()
        val attempts = times("attempts")
        // Keep the original on-disk key so upgrading preserves recent automatic usage.
        val automaticChecks = times("searches")
        var next = now
        var reason = ""
        fun blockedUntil(time: Long?, why: String) {
            if (time != null && time > next) {
                next = time
                reason = why
            }
        }
        if (usage == null && usageFile.exists()) {
            blockedUntil(usageFile.lastModified() + day, "This device could not read its Sports lookup history.")
        }
        blockedUntil((usage?.get("pausedUntil") as? JsonPrimitive)?.longOrNull,
            if ((usage?.get("quotaPause") as? JsonPrimitive)?.booleanOrNull == true) "Sports is paused after your AI provider limited an earlier request."
            else "Sports lookups are paused on this device after an earlier request.")
        blockedUntil(attempts.lastOrNull()?.plus(15_000L), "This device spaces Sports lookups 15 seconds apart.")
        blockedUntil(attempts.getOrNull(attempts.size - 12)?.plus(hour), "This device has used its 12 Sports lookups in the past hour.")
        blockedUntil(attempts.getOrNull(attempts.size - 40)?.plus(day), "This device has used its 40 Sports lookups in the past 24 hours.")
        if (automatic) {
            blockedUntil(automaticChecks.getOrNull(automaticChecks.size - 3)?.plus(hour), "Automatic Sports checks have reached the hourly device limit.")
            blockedUntil(automaticChecks.getOrNull(automaticChecks.size - 8)?.plus(day), "Automatic Sports checks have reached the daily device limit.")
        }
        if (next > now) {
            val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM)
                .format(java.util.Date(next))
            return@synchronized "$reason Try again at $time."
        }
        usageFile.writeText(buildJsonObject {
            put("attempts", JsonArray((attempts + now).map(::JsonPrimitive)))
            put("searches", JsonArray((if (automatic) automaticChecks + now else automaticChecks).map(::JsonPrimitive)))
        }.toString())
        null
    }

    fun pause(minimumMs: Long = 15 * 60_000L, quota: Boolean = false) = synchronized(budgetLock) {
        val data = read(usageFile)
        if (data == null && usageFile.exists()) return@synchronized
        val usage = data.orEmpty().toMutableMap()
        val previous = usage["pausedUntil"]?.jsonPrimitive?.longOrNull ?: 0L
        val now = clock()
        val until = now + minimumMs.coerceAtMost(Long.MAX_VALUE - now)
        if (until > previous) {
            usage["pausedUntil"] = JsonPrimitive(until)
            usage["quotaPause"] = JsonPrimitive(quota || (previous > now && usage["quotaPause"] == JsonPrimitive(true)))
            usageFile.writeText(JsonObject(usage).toString())
        }
    }
}

internal object GeminiGuideInput {
    fun needsAutomaticCheck(event: SportsEvent, matches: List<ChannelMatch>, focused: String?, follows: SportsFollows): Boolean =
        matches.isNotEmpty() && matches.none { it.sure } && (event.id == focused || isMine(event, follows))

    private val url = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val opaque = Regex("[A-Za-z0-9_=-]{48,}")
    private fun clean(value: String?, limit: Int) = opaque.replace(url.replace(value.orEmpty(), "[link omitted]"), "[identifier omitted]").take(limit)
    fun listing(competition: String?, programme: EpgProgram): JsonObject = buildJsonObject {
        put("title", clean(programme.title, 200))
        programme.description?.takeIf(String::isNotBlank)?.let { put("description", clean(it, 500)) }
        competition?.let { put("guideCategory", clean(it, 100)) }
        programme.episode?.let { put("episode", clean(it, 80)) }
        put("airtime", java.time.Instant.ofEpochMilli(programme.startMs).toString())
    }
    fun data(event: SportsEvent, programme: EpgProgram): JsonObject = buildJsonObject {
        put("event", clean(event.title, 200))
        put("competition", clean(SportsCatalog.league(event.leagueId)?.name, 100))
        put("participants", JsonArray(event.sides.map { JsonPrimitive(clean(it.team.fullName, 100)) }))
        put("eventStartUtcMs", event.startMs)
        put("programme", clean(programme.title, 200))
        put("description", clean(programme.description, 700))
        put("programmeStartUtcMs", programme.startMs); put("programmeEndUtcMs", programme.stopMs)
    }
    fun key(data: JsonObject, model: String = GEMINI_MODEL) = MessageDigest.getInstance("SHA-256")
        .digest(("$model-guide-v1:" + data).toByteArray()).joinToString("") { "%02x".format(it) }
    fun decisionText(text: String): GuideMatchDecision {
        return when (Json.parseToJsonElement(text).jsonObject["decision"]?.jsonPrimitive?.content) {
            "match" -> GuideMatchDecision.MATCH
            "different" -> GuideMatchDecision.DIFFERENT
            "uncertain" -> GuideMatchDecision.UNCERTAIN
            else -> error("Invalid guide decision")
        }
    }
}
