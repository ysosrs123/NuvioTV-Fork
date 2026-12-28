package com.nuvio.tv.core.network

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.PasswordAuthentication
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Applies the stream proxy to a client: its route choice, its look-ups and, for an HTTP proxy, its sign-in. Its sockets have to come from one of Arc's own factories. */
fun OkHttpClient.Builder.withStreamProxy(): OkHttpClient.Builder =
    proxySelector(ArcProxy.selector).proxyAuthenticator(ArcProxy.authenticator).dns(ArcProxy.dnsOver(IPv4FirstDns()))

sealed interface ProxyCheckResult {
    data class Works(val ms: Long) : ProxyCheckResult
    data class Failed(val problem: ProxyProblem) : ProxyCheckResult
}

/**
 * The stream proxy: playback, add-on and Debrid requests go through it when it is on, everything else goes direct.
 * When the proxy can't be reached those requests fail; they never fall back to a direct connection.
 */
object ArcProxy {
    private const val TAG = "ArcProxy"
    private const val PREFS = "network_proxy"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_KIND = "kind"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "port"
    private const val KEY_USERNAME = "username"
    private const val SECRET_SLOT = 0
    private const val CHECK_URL = "https://v3-cinemeta.strem.io/manifest.json"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var appContext: Context? = null

    private val secrets: ProtectedProfilePreferences? by lazy {
        appContext?.let { ProtectedProfilePreferences(it, "network_proxy_secret", "com.nuvio.tv.proxy.credentials.v1") }
    }

    @Volatile
    private var password: String? = null

    @Volatile
    private var checking: Pair<ProxySettings, String>? = null

    @Volatile
    private var lastProblem: Pair<ProxyProblem, Long>? = null

    private val _settings = MutableStateFlow(ProxySettings())
    val settings: StateFlow<ProxySettings> = _settings.asStateFlow()

    private val changeListeners = CopyOnWriteArrayList<() -> Unit>()

    private val worker by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "arc-proxy").apply { isDaemon = true } }
    }

    val selector: java.net.ProxySelector = ArcProxySelector(
        settings = { _settings.value },
        isServerHost = ServerTrust::isServerHost,
        onFailure = ::noteFailure
    )

    val authenticator: okhttp3.Authenticator = ArcProxyAuthenticator(
        settings = { _settings.value },
        password = ::savedPassword,
        onRejected = { note(ProxyProblem.REJECTED) }
    )

    fun init(context: Context) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        appContext = app
        val loaded = ProxySettings(
            enabled = p.getBoolean(KEY_ENABLED, false),
            kind = ProxyKind.fromId(p.getString(KEY_KIND, null)),
            host = p.getString(KEY_HOST, null).orEmpty(),
            port = p.getInt(KEY_PORT, 0),
            username = p.getString(KEY_USERNAME, null).orEmpty()
        )
        _settings.value = loaded
        if (loaded.active) {
            installSocksGate()
            Log.i(TAG, "proxy=${loaded.kind.id}")
        }
    }

    /** Runs [listener] after every change, for example to drop idle pooled connections made the old way. */
    fun onChange(listener: () -> Unit) {
        changeListeners += listener
    }

    /** [newPassword] null keeps the saved one; a blank username always clears it. */
    fun set(value: ProxySettings, newPassword: String?) {
        val cleaned = value.copy(host = normalisedProxyHost(value.host), username = value.username.trim())
        val secret = when {
            !cleaned.hasUsername -> ""
            newPassword != null -> newPassword
            else -> null
        }
        if (secret != null) password = secret
        _settings.value = cleaned
        lastProblem = null
        if (cleaned.active) installSocksGate()
        prefs?.edit()
            ?.putBoolean(KEY_ENABLED, cleaned.enabled)
            ?.putString(KEY_KIND, cleaned.kind.id)
            ?.putString(KEY_HOST, cleaned.host)
            ?.putInt(KEY_PORT, cleaned.port)
            ?.putString(KEY_USERNAME, cleaned.username)
            ?.apply()
        worker.execute {
            if (secret != null) {
                runCatching { secrets?.write(SECRET_SLOT, secret.ifEmpty { null }) }
                    .onFailure { Log.w(TAG, "proxy password not saved: ${it.javaClass.simpleName}") }
            }
            changeListeners.forEach { runCatching { it() } }
        }
        Log.i(TAG, "proxy=${if (cleaned.active) cleaned.kind.id else "off"}")
    }

    /** Address, port and sign-in go together, and Arc is as it was before the first set-up. Empty values are saved, so that a backup knows of it. */
    fun remove() = set(ProxySettings(), newPassword = "")

    fun setEnabled(enabled: Boolean) = set(_settings.value.copy(enabled = enabled), newPassword = null)

    /** The proxy problem seen at or after [sinceElapsedMs], for the player's error card. */
    fun problemSince(sinceElapsedMs: Long): ProxyProblem? {
        if (!_settings.value.active) return null
        val (problem, at) = lastProblem ?: return null
        return problem.takeIf { at >= sinceElapsedMs }
    }

    /** Whether a request to [url] goes through the proxy now; home addresses and media servers go direct. */
    fun routes(url: String): Boolean = ProxyRoutes.usesProxy(url, _settings.value, ServerTrust::isServerHost)

    private val tunnel = ProxyTunnel(1, settings = { _settings.value }, password = ::savedPassword, onFailure = ::noteFailure, onReached = ::answered)

    /** See [ProxyTunnel.dns]. Never without a socket factory of Arc's own: any other would really ask for the made-up address. */
    internal fun dnsOver(usual: okhttp3.Dns): okhttp3.Dns = tunnel.dns(usual, ServerTrust::isServerHost)

    /** For whoever watches the player's connections: OkHttp doesn't tell its proxy chooser when the proxy turns an https address down. */
    fun connectFailed(error: IOException) {
        if (_settings.value.active && ProxyFailures.classify(error) == ProxyProblem.NOT_OPENED) note(ProxyProblem.NOT_OPENED)
    }

    /** A connection through the proxy stands, so it can be reached after all. */
    fun answered() {
        if (lastProblem?.first == ProxyProblem.UNREACHABLE) lastProblem = null
    }

    fun note(problem: ProxyProblem) {
        lastProblem = problem to SystemClock.elapsedRealtime()
        Log.w(TAG, "proxy problem: ${problem.name.lowercase()}")
    }

    /** MPV's http-proxy value for [url]; a SOCKS5 proxy blocks the load and says why on the error card. */
    fun mpvProxyFor(url: String): String {
        val current = _settings.value
        if (!current.active) return ""
        val secret = if (current.kind == ProxyKind.HTTP && current.hasUsername) savedPassword() else ""
        val value = mpvHttpProxyValue(current, secret, url, ServerTrust::isServerHost)
        if (value == MPV_BLOCKED_PROXY) note(ProxyProblem.MPV_SOCKS)
        return value
    }

    /** Opens one add-on address through [candidate] without saving it. Blocking: call off the main thread. */
    fun check(candidate: ProxySettings, candidatePassword: String?): ProxyCheckResult {
        val settings = candidate.copy(enabled = true, host = normalisedProxyHost(candidate.host), username = candidate.username.trim())
        val secret = if (!settings.hasUsername) "" else candidatePassword ?: savedPassword()
        var rejected = false
        val client = OkHttpClient.Builder()
            .proxySelector(ArcProxySelector({ settings }))
            .proxyAuthenticator(ArcProxyAuthenticator({ settings }, { secret }, onRejected = { rejected = true }))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        if (settings.kind == ProxyKind.SOCKS5) installSocksGate()
        checking = settings to secret
        val start = SystemClock.elapsedRealtime()
        return try {
            client.newCall(Request.Builder().url(CHECK_URL).get().build()).execute().use { response ->
                if (response.code == 407) ProxyCheckResult.Failed(ProxyProblem.REJECTED)
                else ProxyCheckResult.Works(SystemClock.elapsedRealtime() - start)
            }
        } catch (e: IOException) {
            ProxyCheckResult.Failed(if (rejected) ProxyProblem.REJECTED else ProxyFailures.classify(e) ?: ProxyProblem.UNREACHABLE)
        } finally {
            checking = null
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun noteFailure(error: IOException) {
        ProxyFailures.classify(error)?.let(::note)
    }

    private fun savedPassword(): String {
        password?.let { return it }
        synchronized(this) {
            password?.let { return it }
            val loaded = runCatching { secrets?.read(SECRET_SLOT) }.getOrNull().orEmpty()
            password = loaded
            return loaded
        }
    }

    @Volatile
    private var gateInstalled = false

    /**
     * SOCKS5 sign-in goes through the platform's Authenticator. This one answers only the SOCKS proxy that is set (or
     * being checked), at its own address and port, and nothing else.
     */
    private fun installSocksGate() {
        if (gateInstalled) return
        synchronized(this) {
            if (gateInstalled) return
            java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val protocol = requestingProtocol
                    val host = requestingHost
                    val port = requestingPort
                    checking?.let { (settings, secret) ->
                        if (ProxyCredentialScope.answersSocks(settings, protocol, host, port)) {
                            return PasswordAuthentication(settings.username, secret.toCharArray())
                        }
                    }
                    val current = _settings.value
                    if (current.active && ProxyCredentialScope.answersSocks(current, protocol, host, port)) {
                        return PasswordAuthentication(current.username, savedPassword().toCharArray())
                    }
                    return null
                }
            })
            gateInstalled = true
        }
    }
}
