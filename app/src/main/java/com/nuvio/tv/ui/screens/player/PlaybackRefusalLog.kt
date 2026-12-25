package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.core.logging.withoutRequestSecrets
import com.nuvio.tv.core.player.BusyHosts
import com.nuvio.tv.core.player.thumbnail.RequestBudget
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Says who turned a request away and how busy this box had been with that domain. Sees every hop, so a refusal behind
 * a redirect names the server that sent it. Only the listed headers and the start of the page are logged.
 */
internal class PlaybackRefusalLog(
    private val budget: RequestBudget = RequestBudget.app,
    private val busyHosts: BusyHosts = BusyHosts.app,
    private val sink: (String) -> Unit = { line ->
        Log.w("NuvioNet", line)
        PlaybackConnectionEvents.recordEvent(line)
    },
    private val recorder: (String) -> Unit = { detail ->
        com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.NETWORK, detail)
    },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pageAllowed: (String) -> Boolean = { pageAllowedFor(it) }
) : Interceptor {
    private val lastPageAt = HashMap<String, Long>()

    private fun firstInWindow(host: String, code: Int): Boolean = synchronized(lastPageAt) {
        val now = clockMs()
        val key = "$code $host"
        val last = lastPageAt[key]
        if (last != null && now - last < PAGE_WINDOW_MS) return false
        if (lastPageAt.size >= MAX_PAGE_KEYS) lastPageAt.entries.removeAll { now - it.value >= PAGE_WINDOW_MS }
        if (lastPageAt.size >= MAX_PAGE_KEYS) lastPageAt.clear()
        lastPageAt[key] = now
        true
    }

    private fun pageOf(response: Response, host: String): String? =
        if (pageAllowed(host) && isText(response.header("Content-Type"))) response.peekBody(PEEK_BYTES).string() else null

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val host = chain.request().url.host
        budget.note(host)
        busyHosts.onAnswer(host, response.code, ParallelRangeRetryAfter.parseHeaderMs(response.header("Retry-After")))
        if (response.code == 429 || response.code == 503) {
            budget.noteRefused(host, ParallelRangeRetryAfter.parseHeaderMs(response.header("Retry-After")))
            runCatching {
                val page = pageOf(response, host)
                val domain = RequestBudget.domainOf(host)
                recorder(
                    "refused code=${response.code} server=${com.nuvio.tv.core.logging.ReportHosts.label(host)} last60s=${budget.requests(domain, 60_000L)} " +
                        "retryAfter=${response.header("Retry-After")?.take(20) ?: "none"}"
                )
                sink(
                    "NET_REFUSED code=${response.code} host=$host domain=$domain " +
                        "last60s=${budget.requests(domain, 60_000L)} last300s=${budget.requests(domain, 300_000L)} " +
                        "headers=[${interestingHeaders(response.headers)}] page=[${answerText(page)}]"
                )
            }
        }
        if (response.code == 426) {
            runCatching {
                val asked = "upgrade=${upgradeToken(response.header("Upgrade"))} scheme=${chain.request().url.scheme} " +
                    "proto=${response.protocol}"
                recorder("refused code=426 server=${com.nuvio.tv.core.logging.ReportHosts.label(host)} $asked")
                val page = pageOf(response, host)
                sink("NET_UPGRADE code=426 $asked headers=[${interestingHeaders(response.headers)}] page=[${answerText(page)}]")
            }
        }
        if (response.code in PLAIN_REFUSALS && firstInWindow(host, response.code)) {
            runCatching {
                val server = com.nuvio.tv.core.logging.ReportHosts.label(host)
                val page = pageOf(response, host)
                val said = answerText(page)
                recorder("refused code=${response.code} server=$server said=${if (said.isEmpty()) "none" else "yes"}")
                sink("NET_REFUSED code=${response.code} host=$server headers=[${interestingHeaders(response.headers)}] page=[$said]")
            }
        }
        return response
    }

    companion object {
        private const val PEEK_BYTES = 2_048L
        private const val PAGE_WINDOW_MS = 60_000L
        private const val MAX_PAGE_KEYS = 32
        private val PLAIN_REFUSALS = setOf(400, 401, 403, 404, 410, 451)
        private const val MAX_VALUE = 100
        private const val MAX_PAGE = 160
        private const val MAX_PROTOCOLS = 3
        private val PROTOCOL = Regex("""[A-Za-z][A-Za-z0-9+-]{0,15}(/[0-9][0-9.]{0,5})?""")
        private val NAMES = listOf("server", "cf-ray", "cf-mitigated", "cf-cache-status", "retry-after", "via", "content-type", "content-length")
        private val TITLE = Regex("""(?is)<title[^>]*>(.*?)</title>""")
        private val SPACES = Regex("""\s+""")

        fun interestingHeaders(headers: Headers): String =
            headers.names()
                .filter { name -> name.lowercase().let { it in NAMES || it.startsWith("x-ratelimit") || it.startsWith("ratelimit") } }
                .sorted()
                .joinToString(" ") { name ->
                    val value = headers[name].orEmpty().let { if (name.equals("cf-ray", ignoreCase = true)) it.substringBefore('-') else it }
                    "$name=${value.take(MAX_VALUE)}"
                }

        /** The protocol names a 426 asks for ("h2c", "HTTP/2.0,TLS/1.3"); anything that is not a protocol name is dropped. */
        fun upgradeToken(value: String?): String =
            value.orEmpty().split(',')
                .map { it.trim() }
                .filter { PROTOCOL.matches(it) }
                .take(MAX_PROTOCOLS)
                .joinToString(",")
                .ifEmpty { "none" }

        /**
         * What a refusal page says, and nothing else of the body: an HTML title, or a JSON message, msg, error or detail text.
         */
        fun answerText(page: String?): String {
            if (page.isNullOrBlank()) return ""
            val text = TITLE.find(page)?.groupValues?.get(1)
                ?: JSON_MESSAGE.find(page)?.groupValues?.get(2)?.replace("\\\"", "\"")
                ?: return ""
            val cleaned = SPACES.replace(text, " ").trim().withoutRequestSecrets().withoutPageSecrets()
            return com.nuvio.tv.data.repository.ReportText.redact(cleaned).take(MAX_PAGE)
        }

        /**
         * A page is free text from the server, so a key, a user name or a query string can follow a word with only a
         * space or a quote before it. The word stays, what follows it does not.
         */
        internal fun String.withoutPageSecrets(): String =
            replace(QUERY, "?[query]").replace(PAGE_SECRET) { match ->
                val value = match.groupValues[3]
                if (value.trim('"', '\'').lowercase() in PLAIN_WORDS) match.value else "${match.groupValues[1]}${match.groupValues[2]}[redacted]"
            }

        private val PLAIN_WORD_LIST = listOf(
            "not", "is", "was", "are", "has", "had", "does", "did", "missing", "invalid", "expired", "required", "denied",
            "found", "for", "the", "a", "an", "or", "and", "of", "in", "on", "to", "no", "limit", "reached", "exceeded",
            "blocked", "banned", "unknown", "error", "provided", "given", "needed"
        )
        private val PLAIN_WORDS = PLAIN_WORD_LIST.toSet()
        private const val SECRET_WORDS = "api[ _-]?key|key|token|password|passwd|pass|user(?:name)?|account|login|email"
        private const val SEPARATOR = """["'\s:=]+"""

        /** The word, then up to three plain words ("User not found: x", "API key provided: x"), then the value. */
        private val PAGE_SECRET = Regex(
            "(?i)\\b($SECRET_WORDS)\\b((?:$SEPARATOR(?:${PLAIN_WORD_LIST.joinToString("|")})\\b){0,3}$SEPARATOR)" +
                """("?[^\s"',;:]+"?)"""
        )

        /** A box on the home network or a bare address names its page after its owner ("Pauls NAS"); its page is left out. */
        internal fun pageAllowedFor(host: String): Boolean {
            val label = com.nuvio.tv.core.logging.ReportHosts.label(host) ?: return false
            return !label.startsWith("local network") && label != "internet address"
        }


        private val JSON_MESSAGE = Regex("""(?i)"(message|msg|error|detail)"\s*:\s*"((?:[^"\\]|\\.){0,400})"""")
        private val QUERY = Regex("""\?\S*""")

        internal fun isText(type: String?): Boolean =
            type != null && (type.startsWith("text/", ignoreCase = true) || type.contains("json", ignoreCase = true))
    }
}
