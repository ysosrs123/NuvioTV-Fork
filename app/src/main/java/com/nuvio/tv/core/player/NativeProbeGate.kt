package com.nuvio.tv.core.player

import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * The native frame rate readers open an address themselves and can't be told which certificate is right. They get one
 * only after Arc's own checked request for it was answered and every server on the way proved itself. A server the viewer
 * allowed stays closed to them; the player then reports the frame rate itself. NextLib checks no certificate at all, so
 * it never gets a secure address.
 */
internal object NativeProbeGate {
    private const val MAX_ADDRESSES = 16
    private val FILES = setOf("file", "content")

    private val answered = object : LinkedHashMap<String, List<HttpUrl>>(MAX_ADDRESSES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<HttpUrl>>): Boolean = size > MAX_ADDRESSES
    }

    /** The outermost interceptor of the probe's client: it sees the address asked for and where the request ended. */
    val recorder = Interceptor { chain ->
        val asked = chain.request().url
        chain.proceed(chain.request()).also { note(asked, it) }
    }

    private fun note(asked: HttpUrl, response: Response) {
        if (!response.isSuccessful) return
        val servers = generateSequence(response) { it.priorResponse }.map { it.request.url }.toList()
        synchronized(answered) { answered[asked.toString()] = servers }
    }

    /** Where Arc's own request for [address] ended, or null while the readers must stay away from it. */
    fun checkedAddress(address: String, isProven: (String) -> Boolean = StreamTrust::isProven): String? {
        val url = address.toHttpUrlOrNull()
            ?: return address.takeIf { FrameRateUtils.parseUriScheme(it).let { scheme -> scheme == null || scheme in FILES } }
        if (!url.isHttps && PlayerMediaSourceFactory.isLoopbackUrl(address)) return address
        val servers = synchronized(answered) { answered[url.toString()] } ?: return null
        return servers.first().toString().takeIf { servers.all { !it.isHttps || isProven(it.host) } }
    }

    /** The same for NextLib, which would send a secure address to whoever answers. */
    fun addressForNextLib(address: String, isProven: (String) -> Boolean = StreamTrust::isProven): String? =
        checkedAddress(address, isProven)?.takeUnless { it.toHttpUrlOrNull()?.isHttps == true }

    internal fun clearForTest() = synchronized(answered) { answered.clear() }
}
