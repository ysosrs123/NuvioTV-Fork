package com.nuvio.tv.ui.screens.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.tv.core.network.ArcProxy
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.PlaybackSocketFactory
import com.nuvio.tv.core.network.ServerTrust
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.core.network.isCertificateFault
import com.nuvio.tv.core.network.withStreamProxy
import com.nuvio.tv.core.network.withStreamTrust
import com.nuvio.tv.ui.screens.player.RedirectHeaders.keepHeadersOnRedirect
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal object PlayerPlaybackNetworking {
    private const val LOOPBACK_READ_TIMEOUT_SECONDS = 65L

    internal const val FALLBACK_USER_AGENT = "NuvioPlayer/1.0"
    internal val UA_REJECTION_CODES = setOf(428, 403)
    private const val FALLBACK_UA_HOSTS_MAX = 64

    /**
     * Hosts that rejected a browser (Mozilla) User-Agent with 428/403 and accepted
     * [FALLBACK_USER_AGENT]. Kept in memory only (never persisted) so later range/segment
     * requests and MPV loads skip the failing browser-UA attempt. Bounded in size.
     */
    private val fallbackUaHosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private object FallbackUserAgentTag

    /** True for a request the User-Agent fallback re-sent with [FALLBACK_USER_AGENT]. */
    internal fun isFallbackUserAgentRequest(request: Request): Boolean =
        request.tag(FallbackUserAgentTag::class.java) != null

    internal val userAgentFallbackInterceptor: Interceptor = UserAgentFallbackInterceptor()

    private val playbackRefusalLog = PlaybackRefusalLog()

    /**
     * Repeats a request whose secure connection broke, from a clean start: no TLS sessions and no connections shared
     * with [playbackHttpClient]. It checks certificates just as strictly.
     */
    internal val repeatPlaybackHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(IPv4FirstDns())
            .socketFactory(PlaybackSocketFactory)
            .eventListenerFactory(PlaybackConnectionEvents)
            .addNetworkInterceptor(playbackRefusalLog)
            .withStreamTrust(StreamTrust.newSocketFactory())
            .withStreamProxy()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
            .also {
                ServerTrust.closeConnectionsOnWithdrawal(it.connectionPool)
                StreamTrust.closeConnectionsOnForget(it.connectionPool)
                ArcProxy.onChange(it.connectionPool::evictAll)
            }
    }

    private val playbackTlsRepeatInterceptor = tlsRepeatInterceptor { repeatPlaybackHttpClient }

    /** OkHttp doesn't try a broken TLS handshake again when the server has one address. A refused certificate is final. */
    private fun tlsRepeatInterceptor(repeat: () -> OkHttpClient) = Interceptor { chain ->
        try {
            chain.proceed(chain.request())
        } catch (e: SSLException) {
            if (isCertificateFault(e) || ServerTrust.isServerHost(chain.request().url.host)) throw e
            repeat().newCall(chain.request()).execute()
        }
    }

    internal val playbackHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(IPv4FirstDns())
            .socketFactory(PlaybackSocketFactory)
            // Attached HERE because OkHttpClient.Builder(client) copies
            // eventListenerFactory, so every newBuilder() derivative inherits
            // it -- the prewarm client, createHttpDataSourceFactory's client
            // and PlayerMediaSourceFactory's chunk-session client -- and
            // applyNetworkOptimizations sets no listener, so nothing
            // overwrites it. One attachment covers all three startup opens.
            .eventListenerFactory(PlaybackConnectionEvents)
            .addNetworkInterceptor(playbackRefusalLog)
            .withStreamTrust()
            .withStreamProxy()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor(ServerLinkInterceptor())
            .addInterceptor(userAgentFallbackInterceptor)
            .addInterceptor(playbackTlsRepeatInterceptor)
            .build()
            .also {
                ServerTrust.closeConnectionsOnWithdrawal(it.connectionPool)
                StreamTrust.closeConnectionsOnForget(it.connectionPool)
                ArcProxy.onChange {
                    it.connectionPool.evictAll()
                    NuvioExoPlayerPerformanceHelper.sharedConnectionPool.evictAll()
                }
            }
    }

    /** Counts a shared film's requests for the pace, but keeps its refusals out of the player's log and error cards. */
    private val sharedFilmRequests = PlaybackRefusalLog(
        busyHosts = com.nuvio.tv.core.player.BusyHosts(note = {}), sink = {}, recorder = {})

    /** The kernel sizes its buffers: up to four of these run beside the player on a small box. */
    private fun OkHttpClient.Builder.outsidePlayerLog(): OkHttpClient.Builder = apply {
        eventListener(okhttp3.EventListener.NONE)
        socketFactory(com.nuvio.tv.core.network.NoDelaySocketFactory)
        interceptors().add(0, sharedFilmCalls)
        networkInterceptors().replaceAll { if (it === playbackRefusalLog) sharedFilmRequests else it }
    }

    /** The fallbacks start a request of their own inside the first; ending the transfer has to reach that one too. */
    private val sharedFilmCalls = Interceptor { chain ->
        chain.request().tag(com.nuvio.tv.core.share.ShareCalls::class.java)?.add(chain.call())
        chain.proceed(chain.request())
    }

    internal val sharedFilmTlsRepeat = tlsRepeatInterceptor {
        repeatPlaybackHttpClient.newBuilder().outsidePlayerLog().build()
    }

    /** For a film handed on to another device: the player's way out, outside the player's own connection log. */
    internal fun sharedFilmClientFor(url: String, headers: Map<String, String>): OkHttpClient {
        val sent = headers.filterKeys { !it.equals("Range", ignoreCase = true) }
        val http1 = createHttpClient(
            sent, useLongReadTimeout = PlayerMediaSourceFactory.isLoopbackUrl(url), slowStart = SlowStartServer.matches(url)
        ).newBuilder().outsidePlayerLog().apply {
            interceptors().replaceAll { if (it === playbackTlsRepeatInterceptor) sharedFilmTlsRepeat else it }
            interceptors().add(0, Interceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    if (request.header("User-Agent") != null) request
                    else request.newBuilder().header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT).build()
                )
            })
        }.build()
        return if (sent.isEmpty()) withHttp2On426Fallback(http1) else withHttp2On403Fallback(http1)
    }

    /** One attempt that ends within [seconds], the repeat of a broken handshake left out: that call would outlast the limit. */
    internal fun oneAttemptClient(seconds: Long): OkHttpClient = playbackHttpClient.newBuilder()
        .apply { interceptors().remove(playbackTlsRepeatInterceptor) }
        .callTimeout(seconds, TimeUnit.SECONDS)
        .build()

    /** Diagnostic owners never borrow playback's dispatcher, pool or event listener. */
    internal fun createContentLengthProbeCallFactory(
        primary: OkHttpClient = playbackHttpClient,
        fallback: () -> OkHttpClient = { repeatPlaybackHttpClient }
    ): okhttp3.Call.Factory = createDiagnosticCallFactory(primary, fallback, 5_000, 2_000, "Nuvio-length-probe")

    internal fun createStreamSpeedTestCallFactory(
        primary: OkHttpClient = playbackHttpClient,
        fallback: () -> OkHttpClient = { repeatPlaybackHttpClient }
    ): okhttp3.Call.Factory = createDiagnosticCallFactory(primary, fallback, 15_000, 3_000, "Nuvio-stream-test")

    private fun createDiagnosticCallFactory(
        primary: OkHttpClient,
        fallback: () -> OkHttpClient,
        totalMs: Long,
        ioMs: Long,
        threadName: String
    ): okhttp3.Call.Factory {
        // A blocked platform resolver may outlive cancellation. One worker and one queued
        // follow-up bound that resource; Each diagnostic owner holds admission until callbacks end.
        val executor = java.util.concurrent.ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, java.util.concurrent.ArrayBlockingQueue<Runnable>(1),
            java.util.concurrent.ThreadFactory { task ->
                Thread(task, threadName).apply { isDaemon = true }
            }
        )
        val dispatcher = okhttp3.Dispatcher(executor).apply {
            maxRequests = 1
            maxRequestsPerHost = 1
        }
        val pool = okhttp3.ConnectionPool(0, 1L, TimeUnit.SECONDS)
        fun isolated(client: OkHttpClient) = client.newBuilder()
            .apply { interceptors().clear(); networkInterceptors().clear() }
            .dispatcher(dispatcher).connectionPool(pool).cache(null)
            .eventListener(okhttp3.EventListener.NONE)
            .retryOnConnectionFailure(false)
            .callTimeout(totalMs, TimeUnit.MILLISECONDS)
            .connectTimeout(ioMs, TimeUnit.MILLISECONDS).readTimeout(ioMs, TimeUnit.MILLISECONDS)
            .writeTimeout(ioMs, TimeUnit.MILLISECONDS).build()
        // Retain playback's existing TLS compatibility policy, with both calls owned by
        // the same cancellable wrapper instead of a blocking fallback interceptor.
        return PlaybackPrewarmCallFactory(isolated(primary), {
            isolated(fallback())
        })
    }

    private val prewarmCoordinator = PlaybackPrewarmCoordinator(
        onSelection = PrefetchWindowStore::clear,
        onEvent = { event -> android.util.Log.i("PlaybackPrewarm", "PREWARM_RESULT $event") },
        publish = publish@{ request, resolvedUrl, window, head ->
            if (!canReusePrewarmFor(request.url.toString(), resolvedUrl)) return@publish false
            val entry = ParallelRangeDataSource.BootstrapCacheEntry(
                requestUri = android.net.Uri.parse(request.url.toString()),
                startPosition = window.start,
                resolvedUri = android.net.Uri.parse(resolvedUrl),
                openLength = if (head) window.total else window.bytes.size.toLong(),
                totalFileLength = window.total,
                bootstrapData = window.bytes,
                bootstrapSize = window.bytes.size,
                createdAtUptimeMs = android.os.SystemClock.uptimeMillis(),
                prewarmIdentity = PlaybackPrewarmIdentity.from(
                    request.url.toString(), request.headers.toMap()
                )
            )
            if (head) PrefetchWindowStore.putHead(entry) else PrefetchWindowStore.putTail(entry)
        }
    )

    /** Selected playback only: one bounded head/suffix pair, with no application-level warm retries. */
    fun prewarmSelectedPlayback(url: String?, headers: Map<String, String>?) {
        val request = prewarmRequest(url, headers) ?: return
        if (SlowStartServer.matches(request.url.toString())) return
        if (!canReusePrewarmFor(request.url.toString())) return
        prewarmCoordinator.start(request) {
            // Keep the playback pool, DNS and event listener.
            val primary = playbackHttpClient.newBuilder()
                // Warm-up owns its fallback call so cancellation also stops its body read.
                .apply { interceptors().remove(playbackTlsRepeatInterceptor) }
                .let { NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(it) }
                .callTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { logPoolIdentity("prewarm", it) }
            PlaybackPrewarmCallFactory(primary, fallback = {
                repeatPlaybackHttpClient.newBuilder()
                    .let { NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(it) }
                    .callTimeout(15, TimeUnit.SECONDS)
                    .build()
                    .also { logPoolIdentity("prewarm-tls-fallback", it) }
            })
        }
    }

    /** The player needs a piece the early fetch may still be loading, see [PlaybackPrewarmCoordinator.join]. */
    internal fun joinPrewarm(identity: PlaybackPrewarmIdentity, head: Boolean) {
        val waitedMs = try {
            prewarmCoordinator.join(identity, head, EarlyFetchDataSource.JOIN_LIMIT_MS) ?: return
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException()
        }
        android.util.Log.i("PlaybackPrewarm", "PREWARM_JOIN head=$head waitedMs=$waitedMs")
    }

    fun cancelSelectedPlaybackPrewarm(url: String, headers: Map<String, String>) {
        prewarmRequest(url, headers)?.let(prewarmCoordinator::cancel)
    }

    // The chunk client also uses the mutable extension cookie jar. Until its cookie version can
    // be bound to a warm entry, fall through to normal playback for these authenticated sources.
    internal fun canReusePrewarmFor(url: String, resolvedUrl: String = url): Boolean =
        listOf(url, resolvedUrl).all { value ->
            val parsed = value.toHttpUrlOrNull()
            parsed != null && com.nuvio.tv.NuvioApplication.extensionCookieJar.loadForRequest(parsed).isEmpty()
        }

    internal fun prewarmRequest(url: String?, headers: Map<String, String>?): okhttp3.Request? {
        return try {
            val normalized = PlayerMediaSourceFactory.normalizePlaybackRequest(url?.trim().orEmpty(), headers)
            val builder = okhttp3.Request.Builder().url(normalized.url)
                .header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            normalized.headers.forEach { (name, value) -> builder.header(name, value) }
            // Optional warmed bytes must describe the same identity representation used by range playback.
            builder.header("Accept-Encoding", "identity").header("Icy-MetaData", "1")
                .removeHeader("Range").build()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Pool sharing only works if the prewarm client and the client the
     * probe uses hold the SAME ConnectionPool instance. The pool is a fixed
     * singleton val, so matching ids are the EXPECTED steady state; a
     * mismatch here means the invariant is broken.
     */
    private fun logPoolIdentity(label: String, client: OkHttpClient) {
        val poolId = System.identityHashCode(client.connectionPool)
        val protos = client.protocols.joinToString(",")
        android.util.Log.i(
            "NuvioNet",
            "POOL_ID client=$label pool=$poolId protocols=$protos " +
                "maxIdle=${NuvioExoPlayerPerformanceHelper.NUVIO_SHARED_POOL_MAX_IDLE} " +
                "demand=${NuvioExoPlayerPerformanceHelper.connectionPoolSize}"
        )
    }

    internal fun isBrowserUserAgent(userAgent: String?): Boolean =
        userAgent?.trim()?.startsWith("Mozilla/", ignoreCase = true) == true

    internal fun effectiveUserAgent(headers: Map<String, String>): String =
        headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?.trim()
            ?: PlayerMediaSourceFactory.DEFAULT_USER_AGENT

    internal fun withFallbackUserAgent(headers: Map<String, String>): Map<String, String> {
        val updated = LinkedHashMap<String, String>(headers.size + 1)
        headers.forEach { (key, value) ->
            if (!key.equals("User-Agent", ignoreCase = true)) {
                updated[key] = value
            }
        }
        updated["User-Agent"] = FALLBACK_USER_AGENT
        return updated
    }

    internal fun shouldRetryWithFallbackUserAgent(
        httpStatus: Int?,
        headers: Map<String, String>,
        alreadyRetried: Boolean
    ): Boolean = !alreadyRetried &&
        httpStatus in UA_REJECTION_CODES &&
        isBrowserUserAgent(effectiveUserAgent(headers))

    internal fun resolvePlaybackHeadersForUrl(
        url: String,
        headers: Map<String, String>
    ): Map<String, String> {
        if (!isFallbackUserAgentHost(url)) return headers
        if (!isBrowserUserAgent(effectiveUserAgent(headers))) return headers
        return withFallbackUserAgent(headers)
    }

    internal fun isFallbackUserAgentHost(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return false
        return host in fallbackUaHosts
    }

    internal fun rememberFallbackUserAgentHost(url: String) {
        val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return
        rememberFallbackUserAgentHostName(host)
    }

    private fun rememberFallbackUserAgentHostName(host: String) {
        if (isLoopbackHost(host)) return
        if (fallbackUaHosts.size >= FALLBACK_UA_HOSTS_MAX) fallbackUaHosts.clear()
        fallbackUaHosts.add(host)
    }

    private fun isLoopbackHost(host: String): Boolean =
        host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"

    internal fun clearFallbackUserAgentHostsForTest() {
        fallbackUaHosts.clear()
    }

    private fun withFallbackUserAgent(request: Request): Request =
        request.newBuilder()
            .header("User-Agent", FALLBACK_USER_AGENT)
            .tag(FallbackUserAgentTag::class.java, FallbackUserAgentTag)
            .build()

    internal class UserAgentFallbackInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val initialUa = request.header("User-Agent")
            val initialHost = request.url.host.lowercase(Locale.ROOT)
            if (isBrowserUserAgent(initialUa) && initialHost in fallbackUaHosts) {
                val cachedResponse = chain.proceed(withFallbackUserAgent(request))
                if (cachedResponse.code !in UA_REJECTION_CODES) {
                    return cachedResponse
                }
                fallbackUaHosts.remove(initialHost)
                cachedResponse.close()
                return chain.proceed(request)
            }

            val response = chain.proceed(request)
            val sentUa = initialUa ?: response.networkResponse?.request?.header("User-Agent")
            if (
                response.code !in UA_REJECTION_CODES ||
                !isBrowserUserAgent(sentUa) ||
                !userAgentRetryApplies(request)
            ) {
                return response
            }

            response.close()
            val retry = chain.proceed(withFallbackUserAgent(request))
            if (retry.isSuccessful) {
                // The host looked up above is the request host, so that is the one remembered.
                rememberFallbackUserAgentHostName(initialHost)
            }
            return retry
        }
    }

    /**
     * A reopen past the start of the file comes from a host that already took the browser User-Agent, and a link
     * with expiring credentials is refreshed by the expired-link path: a 403 there is the link, not the User-Agent.
     */
    internal fun userAgentRetryApplies(request: Request): Boolean {
        if (rangeStartOf(request.header("Range")) > 0L) return false
        return !request.url.toString().hasLikelyExpiringPlaybackCredentials()
    }

    private fun rangeStartOf(range: String?): Long =
        range?.trim()
            ?.takeIf { it.startsWith("bytes=", ignoreCase = true) }
            ?.substring(6)
            ?.substringBefore('-')
            ?.trim()
            ?.toLongOrNull()
            ?: 0L

    /**
     * Hosts that rejected an HTTP/1.1 request with 403 or 426 (Upgrade Required) but accepted
     * the same request over HTTP/2. Kept in memory only (never persisted) so later requests to
     * that host skip the failing HTTP/1.1 attempt. Bounded so it can never grow without limit.
     */
    private val http2Hosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private const val HTTP2_HOSTS_MAX = 64
    private val HTTP2_UPGRADE_ONLY_CODES = setOf(426)
    private val HTTP2_PROXY_FALLBACK_CODES = setOf(403, 426)

    private object Http2DelegatedTag

    internal fun clearHttp2HostsForTest() {
        http2Hosts.clear()
    }

    /**
     * Playback stays on HTTP/1.1 by default. If an HTTPS request gets a protocol-upgrade refusal
     * (426 Upgrade Required on the playback stream, or 403 on streams carrying addon proxyHeaders),
     * it is repeated once over HTTP/2 (ALPN, falling back to HTTP/1.1). A successful retry marks
     * the host so subsequent requests go straight to HTTP/2. Cleartext URLs never negotiate HTTP/2
     * and are left alone. If the retry also fails, the original response is returned unchanged.
     */
    private class Http2FallbackInterceptor(
        private val http2Client: OkHttpClient,
        private val retryCodes: Set<Int>
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (request.tag(Http2DelegatedTag::class.java) != null) {
                return chain.proceed(request)
            }
            if (!http2RetryApplies(request)) return chain.proceed(request)
            val host = request.url.host
            if (host in http2Hosts) return http2Client.newCall(request).execute()

            val forwarded = request.newBuilder()
                .tag(Http2DelegatedTag::class.java, Http2DelegatedTag)
                .build()
            val response = chain.proceed(forwarded)
            if (response.code !in retryCodes) return response

            val retry = try {
                http2Client.newCall(request).execute()
            } catch (e: IOException) {
                return response
            }
            return if (retry.isSuccessful) {
                if (http2Hosts.size >= HTTP2_HOSTS_MAX) http2Hosts.clear()
                http2Hosts.add(host)
                response.close()
                retry
            } else {
                retry.close()
                response
            }
        }
    }

    /** A User-Agent retry already costs one more request, so it is not doubled over HTTP/2. */
    internal fun http2RetryApplies(request: Request): Boolean =
        request.url.isHttps && !isFallbackUserAgentRequest(request)

    private fun withHttp2Fallback(
        http1Client: OkHttpClient,
        retryCodes: Set<Int>
    ): OkHttpClient {
        // Same client (same pool, dispatcher, SSL fallback, cookieJar and network interceptors)
        // but allowed to negotiate HTTP/2. It does not contain Http2FallbackInterceptor (so it
        // cannot loop) or UserAgentFallbackInterceptor (so a UA rejection cannot falsely mark a
        // host as HTTP/2).
        val http2Client = http1Client.newBuilder()
            .apply {
                interceptors().removeAll {
                    it is UserAgentFallbackInterceptor || it is Http2FallbackInterceptor
                }
            }
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .build()
        val builder = http1Client.newBuilder()
        val interceptor = Http2FallbackInterceptor(http2Client, retryCodes)
        val existingIndex = builder.interceptors().indexOfFirst { it is Http2FallbackInterceptor }
        if (existingIndex >= 0) {
            // Place caller-scoped fallback before the base interceptor so the caller's http2Client
            // (which includes proxyHeaders / custom socketFactory / cookieJar) owns both the
            // http2Hosts fast path and the retry, while Http2DelegatedTag makes inner ones no-ops.
            builder.interceptors().add(existingIndex, interceptor)
        } else {
            builder.addInterceptor(interceptor)
        }
        return builder.build()
    }

    internal fun withHttp2On403Fallback(http1Client: OkHttpClient): OkHttpClient =
        withHttp2Fallback(http1Client, HTTP2_PROXY_FALLBACK_CODES)

    internal fun withHttp2On426Fallback(http1Client: OkHttpClient): OkHttpClient =
        withHttp2Fallback(http1Client, HTTP2_UPGRADE_ONLY_CODES)

    fun createHttpClient(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        slowStart: Boolean = false,
        http2On403: Boolean = false
    ): OkHttpClient {
        val builder = playbackHttpClient.newBuilder()
        if (useLongReadTimeout) {
            builder.readTimeout(LOOPBACK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } else if (slowStart) {
            builder.readTimeout(SlowStartServer.FIRST_DATA_WAIT_MS, TimeUnit.MILLISECONDS)
        }
        val proxyHeaders = defaultHeaders.filterKeys { key -> !key.equals("Range", ignoreCase = true) }
        builder.keepHeadersOnRedirect(proxyHeaders)
        val http1Client = builder
            .let { NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(it) }
            .build()
        // Clients built on top of this one (pieces, thumbnails, hashing) keep their own cookies, timeouts
        // and connections; the retry's inner client would bypass all three.
        if (!http2On403) return http1Client.also { logPoolIdentity("datasource", it) }

        val withFallback = if (proxyHeaders.isEmpty()) {
            withHttp2On426Fallback(http1Client)
        } else {
            withHttp2On403Fallback(http1Client)
        }
        return withFallback.also { logPoolIdentity("datasource", it) }
    }

    /** The client of the single playback stream: the only one that repeats a 403 or 426 over HTTP/2. */
    internal fun createPlaybackStreamClient(
        requestHeaders: Map<String, String>,
        useLongReadTimeout: Boolean = false,
        slowStart: Boolean = false
    ): OkHttpClient = createHttpClient(requestHeaders, useLongReadTimeout, slowStart, http2On403 = true)

    @UnstableApi
    fun createHttpDataSourceFactory(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        slowStart: Boolean = false
    ): DataSource.Factory {
        val requestHeaders = defaultHeaders.mapNotNull { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty() || key.equals("Range", ignoreCase = true)) {
                null
            } else {
                key to value
            }
        }.toMap()
        val client = createPlaybackStreamClient(requestHeaders, useLongReadTimeout, slowStart)
        val httpFactory = OkHttpDataSource.Factory(client).apply {
            setDefaultRequestProperties(requestHeaders)
            if (requestHeaders.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                setUserAgent(PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
        }
        return LoggingDataSourceFactory(httpFactory, LoggingDataSource.HTTP_SITE)
    }

    @UnstableApi
    fun createDataSourceFactory(
        context: android.content.Context,
        defaultHeaders: Map<String, String> = emptyMap(),
        slowStart: Boolean = false
    ): DataSource.Factory {
        return DefaultDataSource.Factory(context, createHttpDataSourceFactory(defaultHeaders, slowStart = slowStart))
    }

    fun openConnection(
        url: String,
        headers: Map<String, String>,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        range: String? = null
    ): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = method
            setRequestProperty("User-Agent", headers["User-Agent"] ?: PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            headers.forEach { (key, value) ->
                if (key.equals("Range", ignoreCase = true)) return@forEach
                if (key.equals("User-Agent", ignoreCase = true)) return@forEach
                setRequestProperty(key, value)
            }
            range?.let { setRequestProperty("Range", it) }
        }
    }
}
