package com.nuvio.tv.data.stash

import com.nuvio.tv.core.network.consumeCancellableResponse
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import okhttp3.Cookie
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

@Serializable
internal class StashConnection(
    val address: String,
    val apiKey: String = "",
    val username: String = "",
    val password: String = ""
) {
    init {
        require((username.isEmpty() && password.isEmpty()) || (username.isNotBlank() && password.isNotEmpty()))
        require(username.isEmpty() || apiKey.isEmpty())
    }

    fun hasSameSettings(other: StashConnection?) = other != null &&
        address == other.address && apiKey == other.apiKey && username == other.username && password == other.password
}

internal enum class StashSection(val field: String) {
    SCENES("scenes"), PERFORMERS("performers"), STUDIOS("studios"), TAGS("tags")
}

internal data class StashFolder(val section: StashSection, val id: String, val name: String)

internal data class StashQuery(
    val section: StashSection = StashSection.SCENES,
    val folder: StashFolder? = null,
    val search: String = "",
    val page: Int = 1
) {
    fun body(): String {
        val scenes = section == StashSection.SCENES
        val field = section.field
        val args = if (scenes) ", scene_filter: \$criteria" else ""
        val variable = if (scenes) ", \$criteria: SceneFilterType" else ""
        val fields = if (scenes) "title files { basename } paths { screenshot stream }" else "title: name"
        val query = "query Browse(\$filter: FindFilterType!$variable) { " +
            "results: find${field.replaceFirstChar { it.uppercaseChar() }}(filter: \$filter$args) " +
            "{ count items: $field { id $fields } } }"
        return buildJsonObject {
            put("query", query)
            putJsonObject("variables") {
                putJsonObject("filter") {
                    put("page", page)
                    put("per_page", PAGE_SIZE)
                    put("sort", if (scenes) "created_at" else "name")
                    put("direction", if (scenes) "DESC" else "ASC")
                    if (search.isNotBlank()) put("q", search.trim())
                }
                if (folder != null) putJsonObject("criteria") {
                    putJsonObject(folder.section.field) {
                        put("modifier", "INCLUDES")
                        putJsonArray("value") { add(folder.id) }
                    }
                }
            }
        }.toString()
    }

    companion object {
        const val PAGE_SIZE = 36
    }
}

@Serializable
internal data class StashPage(val count: Int, val items: List<StashItem>)

@Serializable
internal class StashItem(
    val id: String,
    val title: String? = null,
    val files: List<VideoFile> = emptyList(),
    val paths: Paths? = null
) {
    @Serializable class VideoFile(val basename: String)
    @Serializable class Paths(val screenshot: String? = null, val stream: String? = null)

    val label: String get() = title?.takeIf { it.isNotBlank() }
        ?: files.firstOrNull()?.basename?.takeIf { it.isNotBlank() } ?: "#$id"
}

@Serializable private class Envelope(val data: Data? = null, val errors: List<Error>? = null)
@Serializable private class Data(val results: StashPage? = null, val findScene: StashDetails? = null)

@Serializable
internal class StashDetails(
    val id: String,
    val details: String? = null,
    val date: String? = null,
    val director: String? = null,
    val studio: Credit? = null,
    val performers: List<Credit> = emptyList(),
    val tags: List<Credit> = emptyList(),
    val files: List<FileInfo> = emptyList()
) {
    @Serializable class Credit(val name: String)
    @Serializable class FileInfo(val duration: Double? = null, val width: Int? = null, val height: Int? = null)
}
@Serializable private class Error(val message: String = "")

internal class StashAuthFailure : IOException()
internal class StashAddressFailure : IOException()
internal class StashResponseFailure : IOException()

private fun InetAddress.isLocal() = isSiteLocalAddress || isLoopbackAddress ||
    (this is Inet6Address && (address[0].toInt() and 0xfe) == 0xfc)

private object LanDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).filter { it.isLocal() }.ifEmpty { throw StashAddressFailure() }
}

internal fun stashAddress(input: String): HttpUrl {
    val raw = input.trim().trimEnd('/').removeSuffix("/graphql")
    val hasScheme = "://" in raw
    val url = (if (hasScheme) raw else "http://$raw").toHttpUrl()
    require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
    // OkHttp can bypass Dns for literal IP addresses.
    if (':' in url.host || url.host.all { it.isDigit() || it == '.' }) {
        require(InetAddress.getByName(url.host).isLocal())
    }
    val builder = url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/")
    if (!hasScheme && ':' !in raw.substringBefore('/').substringAfter(']')) builder.port(9999)
    return builder.build()
}

/** Runs after the origin/path guard. Keep the session private to this browser, including media requests. */
private class StashLogin(base: HttpUrl, connection: StashConnection) : Interceptor {
    private val login = Request.Builder().url(base.resolve("login")!!)
        .post(FormBody.Builder()
            .add("username", connection.username)
            .add("password", connection.password)
            .build())
        .build()
    @Volatile private var session: List<Cookie> = emptyList()

    private fun List<Cookie>.header(url: HttpUrl): String = filter {
        it.expiresAt > System.currentTimeMillis() && it.matches(url)
    }.joinToString("; ") { "${it.name}=${it.value}" }

    // A grid of thumbnails can hit an expired session at the same time. Sign in only once.
    @Synchronized
    private fun signIn(chain: Interceptor.Chain, rejected: List<Cookie>): List<Cookie> {
        val url = chain.request().url
        if (session !== rejected && session.header(url).isNotEmpty()) return session
        chain.proceed(login).use { response ->
            // Stash normally redirects to its UI on success. Never follow that redirect.
            if (!response.isSuccessful && !response.isRedirect) throw StashAuthFailure()
            val cookies = Cookie.parseAll(login.url, response.headers)
            if (cookies.header(url).isEmpty()) throw StashAuthFailure()
            session = cookies
            return cookies
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        fun send(cookies: List<Cookie>) = chain.proceed(
            request.newBuilder().header("Cookie", cookies.header(request.url)).build()
        )
        val current = session
        if (current.header(request.url).isEmpty()) return send(signIn(chain, current))
        val response = send(current)
        val needsLogin = response.code == 401 || response.code == 403 ||
            (response.isRedirect && response.header("Location")?.substringBefore('?')?.endsWith("/login") == true)
        if (!needsLogin) return response
        response.close()
        return send(signIn(chain, current))
    }
}

/** One isolated HTTP stack for GraphQL, artwork and direct playback. Never register as a catalog. */
internal class StashClient(connection: StashConnection) {
    private val base = stashAddress(connection.address)
    private val json = Json { ignoreUnknownKeys = true }
    private fun accepts(url: HttpUrl) = url.scheme == base.scheme && url.host == base.host &&
        url.port == base.port && url.username.isEmpty() && url.password.isEmpty() &&
        url.encodedPath.startsWith(base.encodedPath)

    val http = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(LanDns)
        .followRedirects(false)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            if (!accepts(request.url)) throw StashAddressFailure()
            chain.proceed(if (connection.apiKey.isEmpty()) request else
                request.newBuilder().header("ApiKey", connection.apiKey).build())
        }
        .apply {
            if (connection.username.isNotEmpty()) addInterceptor(StashLogin(base, connection))
        }
        .build()

    fun mediaUrl(path: String?): String? {
        val url = path?.takeIf { it.isNotBlank() }?.let(base::resolve)?.takeIf(::accepts) ?: return null
        // Stash can append its own key. Use only the header, including on range requests.
        return url.newBuilder().apply {
            url.queryParameterNames.filter { it.equals("apikey", true) }.forEach { removeAllQueryParameters(it) }
        }.fragment(null).build().toString()
    }

    suspend fun browse(query: StashQuery): StashPage = request(query.body()).results ?: throw StashResponseFailure()

    // Keep the initial grid lightweight. Load credits for one selected scene only.
    suspend fun details(id: String): StashDetails {
        val body = buildJsonObject {
            put("query", "query SceneDetails(\$id: ID!) { findScene(id: \$id) { " +
                "id details date director studio { name } performers { name } tags { name } " +
                "files { duration width height } } }")
            putJsonObject("variables") { put("id", id) }
        }
        return request(body.toString()).findScene?.takeIf { it.id == id } ?: throw StashResponseFailure()
    }

    private suspend fun request(body: String): Data = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base.resolve("graphql")!!)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(request)
        call.timeout().timeout(18, TimeUnit.SECONDS)
        call.consumeCancellableResponse { response ->
            if (response.code == 401 || response.code == 403) throw StashAuthFailure()
            if (!response.isSuccessful) throw StashResponseFailure()
            val source = response.body.source()
            if (source.request(2L * 1024 * 1024)) throw StashResponseFailure()
            val result = try {
                json.decodeFromString<Envelope>(source.readUtf8())
            } catch (_: IllegalArgumentException) {
                throw StashResponseFailure()
            }
            if (!result.errors.isNullOrEmpty()) {
                if (result.errors.any { it.message.contains("auth", true) }) throw StashAuthFailure()
                throw StashResponseFailure()
            }
            result.data ?: throw StashResponseFailure()
        }
    }
}
