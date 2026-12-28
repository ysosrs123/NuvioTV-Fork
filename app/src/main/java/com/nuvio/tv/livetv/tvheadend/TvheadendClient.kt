package com.nuvio.tv.livetv.tvheadend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class TvheadendServer(
    val name: String,
    val address: HttpUrl,
    val username: String,
    val password: String,
    val htspPort: Int,
    val streamProfile: String,
    val dvrProfile: String,
    val htspProfile: String = ""
) {
    fun encode() = JSONObject().put("name", name).put("address", address.toString())
        .put("username", username).put("password", password).put("htspPort", htspPort)
        .put("streamProfile", streamProfile).put("dvrProfile", dvrProfile).put("htspProfile", htspProfile).toString()

    fun editableAddress(): String = if (address.scheme == "http" && address.port == 80) {
        val host = if (':' in address.host) "[${address.host}]" else address.host
        "http://$host:80${address.encodedPath}"
    } else address.toString()

    companion object {
        fun address(value: String): HttpUrl? {
            val input = value.trim()
            val url = (if ("://" in input) input else "http://$input").toHttpUrlOrNull() ?: return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
            val authority = input.substringAfter("://").substringBefore('/')
            val hasPort = authority.substringAfter(']', authority).contains(':')
            return if (url.scheme == "http" && !hasPort) url.newBuilder().port(9981).build() else url
        }

        fun decode(raw: String): TvheadendServer? {
            val json = JSONObject(raw)
            return TvheadendServer(json.optString("name", "Tvheadend"), json.getString("address").toHttpUrlOrNull() ?: return null,
                json.optString("username"), json.optString("password"), json.optInt("htspPort", 9982),
                json.optString("streamProfile"), json.optString("dvrProfile"), json.optString("htspProfile"))
        }
    }
}

internal data class TvheadendChannel(val id: String, val name: String, val number: String, val groups: Set<String>)
internal data class TvheadendProgramme(val id: Long, val title: String, val start: Long, val stop: Long,
    val summary: String, val series: Boolean, val recordingId: String, val recordingState: String)
internal data class TvheadendDvrEntry(val id: String, val title: String, val channel: String, val start: Long,
    val stop: Long, val status: String, val state: String, val playable: Boolean) {
    val recording get() = state.startsWith("recording", true) || state.equals("running", true)
}
internal data class TvheadendRule(val id: String, val title: String, val recurring: Boolean, val enabled: Boolean)
internal data class TvheadendPage<T>(val items: List<T>, val more: Boolean)
internal enum class TvheadendDvrList(val endpoint: String) { UPCOMING("grid_upcoming"), FINISHED("grid_finished"), FAILED("grid_failed") }

internal class TvheadendClient(private val server: TvheadendServer) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false)
        .authenticator(Authenticator { _, response -> tvheadendAuthenticate(response, server.username, server.password) })
        .build()

    fun liveUrl(channel: TvheadendChannel): HttpUrl = url("stream/channel/${channel.id}").newBuilder().apply {
        server.streamProfile.takeIf(String::isNotBlank)?.let { addQueryParameter("profile", it) }
    }.build()

    fun recordingUrl(id: String): HttpUrl = url("dvrfile/$id")

    suspend fun channels(): List<TvheadendChannel> = entries(api("channel/grid", "limit" to "100000")) { row ->
        TvheadendChannel(row.getString("uuid"), row.getString("name"), row.optString("number").takeUnless { it == "0" }.orEmpty(),
            row.optJSONArray("tags")?.let { tags -> (0 until tags.length()).map(tags::getString).toSet() }.orEmpty())
    }

    suspend fun groups(): Map<String, String> = entries(api("channeltag/grid", "limit" to "10000")) {
        it.getString("uuid") to it.getString("name")
    }.toMap()

    suspend fun guide(channel: TvheadendChannel, offset: Int): TvheadendPage<TvheadendProgramme> = page(
        api("epg/events/grid", "channel" to channel.id, "start" to "$offset", "limit" to "$PAGE_SIZE"), offset
    ) { row ->
        if (!row.optString("channelUuid", channel.id).equals(channel.id, ignoreCase = true))
            throw IOException("Tvheadend returned guide data for another channel. Refresh the channel list.")
        TvheadendProgramme(row.getLong("eventId"), row.optString("title", "Programme"), row.getLong("start"),
            row.getLong("stop"), row.optString("summary").ifBlank { row.optString("description") },
            row.optString("serieslinkUri").isNotBlank(), row.optString("dvrUuid"), row.optString("dvrState"))
    }

    suspend fun recordings(list: TvheadendDvrList, offset: Int): TvheadendPage<TvheadendDvrEntry> = page(
        api("dvr/entry/${list.endpoint}", "start" to "$offset", "limit" to "$PAGE_SIZE",
            "sort" to "start", "dir" to if (list == TvheadendDvrList.UPCOMING) "ASC" else "DESC"), offset
    ) { row ->
        val state = row.optString("sched_status")
        TvheadendDvrEntry(row.getString("uuid"), row.optString("disp_title", "Recording"), row.optString("channelname"),
            row.optLong("start"), row.optLong("stop"), row.optString("status"), state,
            row.optString("url").isNotBlank() || row.optLong("filesize") > 0 || state == "recording")
    }

    suspend fun rules(): List<TvheadendRule> = listOf(false, true).flatMap { recurring ->
        val type = if (recurring) "timerec" else "autorec"
        entries(api("dvr/$type/grid", "limit" to "10000")) {
            TvheadendRule(it.getString("uuid"), it.optString("name").ifBlank { it.optString("title", "Recording rule") },
                recurring, it.optBoolean("enabled", true))
        }
    }

    suspend fun record(programme: TvheadendProgramme) = change("dvr/entry/create_by_event",
        "event_id" to programme.id.toString(), "config_uuid" to server.dvrProfile)

    suspend fun record(channel: TvheadendChannel, title: String, start: Long, stop: Long) {
        require(stop > start)
        save("dvr/entry/create", JSONObject().put("channel", channel.id).put("start", start).put("stop", stop)
            .put("title", JSONObject().put("eng", title)).apply { putProfile() })
    }

    suspend fun recordSeries(channel: TvheadendChannel, programme: TvheadendProgramme) {
        if (programme.series) change("dvr/autorec/create_by_series", "event_id" to programme.id.toString(), "config_uuid" to server.dvrProfile)
        else save("dvr/autorec/create", JSONObject().put("channel", channel.id).put("enabled", true)
            .put("title", "^${programme.title.replace(Regex("[.\\\\+*?\\[\\]^$(){}|]")) { "\\${it.value}" }}$").apply { putProfile() })
    }

    suspend fun recordRecurring(channel: TvheadendChannel, title: String, start: String, stop: String, days: List<Int>) =
        save("dvr/timerec/create", JSONObject().put("channel", channel.id).put("enabled", true).put("name", title)
            .put("title", title).put("start", start).put("stop", stop).put("weekdays", JSONArray(days)).apply { putProfile() })

    suspend fun cancel(id: String) = change("dvr/entry/cancel", "uuid" to id)
    suspend fun stop(id: String) = change("dvr/entry/stop", "uuid" to id)
    suspend fun delete(id: String) = change("idnode/delete", "uuid" to id)
    suspend fun setRuleEnabled(rule: TvheadendRule, enabled: Boolean) = change("idnode/save",
        "node" to JSONObject().put("uuid", rule.id).put("enabled", enabled).toString())

    suspend fun testConnection() {
        api("serverinfo")
        withContext(Dispatchers.IO) {
            HtspConnection(server).use { htsp ->
                htsp.open()
                htsp.call("getProfiles")
            }
        }
    }

    private fun JSONObject.putProfile() { if (server.dvrProfile.isNotBlank()) put("config_name", server.dvrProfile) }
    private suspend fun save(path: String, value: JSONObject) = change(path, "conf" to value.toString())
    private suspend fun change(path: String, vararg args: Pair<String, String>) {
        val result = call(path, args, post = true)
        if (path.substringAfterLast('/').startsWith("create")) {
            val id = result.opt("uuid")
            val created = (id is String && id.isNotBlank()) || (id is JSONArray && id.length() > 0)
            if (!created) throw IOException("Tvheadend did not confirm a recording ID. Refresh the recordings before retrying.")
        }
    }

    private suspend fun api(path: String, vararg args: Pair<String, String>): JSONObject = call(path, args, post = false)

    private suspend fun call(path: String, args: Array<out Pair<String, String>>, post: Boolean): JSONObject = withContext(Dispatchers.IO) {
        val target = url("api/$path")
        val request = if (post) Request.Builder().url(target).post(FormBody.Builder().apply {
            args.forEach { (key, value) -> add(key, value) }
        }.build()) else Request.Builder().url(target.newBuilder().apply {
            args.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build())
        http.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException(when (response.code) {
                401, 403 -> "Tvheadend denied access. Check the login and the server permissions."
                404 -> "This Tvheadend server does not provide the requested function."
                else -> "Tvheadend returned HTTP ${response.code}."
            })
            val body = response.body
            if (body.source().request(16 * 1024 * 1024L + 1)) throw IOException("Tvheadend returned too much data.")
            val payload = body.string()
            val json = if (post && payload.isBlank()) JSONObject() else JSONObject(payload)
            if (json.has("error") || json.optBoolean("success", true) == false) throw IOException("Tvheadend rejected the request.")
            json
        }
    }

    private fun url(path: String): HttpUrl = server.address.newBuilder().apply {
        if (server.address.encodedPath.endsWith('/')) removePathSegment(server.address.pathSegments.lastIndex)
        path.split('/').forEach(::addPathSegment)
    }.build()

    private fun <T> page(json: JSONObject, offset: Int, convert: (JSONObject) -> T): TvheadendPage<T> {
        val items = entries(json, convert)
        val total = json.optInt("totalCount", json.optInt("total", -1))
        return TvheadendPage(items, if (total >= 0) items.isNotEmpty() && offset + items.size < total else items.size == PAGE_SIZE)
    }

    private fun <T> entries(json: JSONObject, convert: (JSONObject) -> T): List<T> {
        val items = json.getJSONArray("entries")
        return List(items.length()) { index -> convert(items.getJSONObject(index)) }
    }

    companion object { const val PAGE_SIZE = 50 }
}

internal fun tvheadendAuthenticate(response: Response, username: String, password: String): Request? {
    if (username.isBlank() || response.request.header("Authorization") != null) return null
    val challenges = response.challenges()
    val digest = challenges.firstOrNull { it.scheme.equals("Digest", true) }
    val auth = digest?.let { challenge ->
        val params = challenge.authParams
        val realm = params["realm"] ?: return@let null
        val nonce = params["nonce"] ?: return@let null
        val algorithm = params["algorithm"] ?: "MD5"
        val hash = when (algorithm.uppercase()) {
            "MD5", "MD5-SESS" -> "MD5"
            "SHA-256", "SHA-256-SESS" -> "SHA-256"
            else -> return@let null
        }
        fun hex(value: String) = MessageDigest.getInstance(hash).digest(value.toByteArray(challenge.charset))
            .joinToString("") { "%02x".format(it) }
        fun quote(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        val qop = params["qop"]?.split(',')?.firstOrNull { it.trim().equals("auth", true) }?.trim()
        if (params.containsKey("qop") && qop == null) return@let null
        val cnonce = UUID.randomUUID().toString().replace("-", "")
        val uri = response.request.url.encodedPath + response.request.url.encodedQuery?.let { "?$it" }.orEmpty()
        val userHash = hex("$username:$realm:$password")
        val session = algorithm.endsWith("-sess", true)
        val ha1 = if (session) hex("$userHash:$nonce:$cnonce") else userHash
        val ha2 = hex("${response.request.method}:$uri")
        val answer = hex(if (qop == null) "$ha1:$nonce:$ha2" else "$ha1:$nonce:00000001:$cnonce:auth:$ha2")
        buildList {
            add("username=${quote(username)}"); add("realm=${quote(realm)}"); add("nonce=${quote(nonce)}")
            add("uri=${quote(uri)}"); add("response=${quote(answer)}"); add("algorithm=$algorithm")
            params["opaque"]?.let { add("opaque=${quote(it)}") }
            if (qop != null) { add("qop=auth"); add("nc=00000001") }
            if (qop != null || session) add("cnonce=${quote(cnonce)}")
        }.joinToString(", ", "Digest ")
    } ?: challenges.firstOrNull { it.scheme.equals("Basic", true) }?.let { Credentials.basic(username, password, it.charset) }
    return auth?.let { response.request.newBuilder().header("Authorization", it).build() }
}
