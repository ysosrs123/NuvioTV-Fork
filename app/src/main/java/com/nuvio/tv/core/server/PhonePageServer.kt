package com.nuvio.tv.core.server

import android.content.Context
import com.nuvio.tv.R
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Base of the phone pages opened from a QR code. The QR link carries a long key; someone typing the address enters
 * the six-digit code from the TV instead. Either one sets a cookie, which every later request needs.
 */
abstract class PhonePageServer(port: Int, private val pageContext: Context?) : NanoHTTPD(port) {
    private val key: String = randomHex()
    private val cookie: String = randomHex()
    private var triesLeft = MAX_TRIES

    /** What the TV shows beside the address. */
    val code: String = "%06d".format(Locale.ROOT, SecureRandom().nextInt(1_000_000))

    fun qrLink(address: String): String = "$address/?$KEY_PARAM=$key"

    init {
        lastUse.value = System.nanoTime()
    }

    final override fun serve(session: IHTTPSession): Response {
        if (same(cookieOf(session), cookie)) {
            if (countsAsUse(session)) used()
            if (session.uri == PING_PATH) return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "ok")
            return answer(session)
        }
        val opens = session.method == Method.GET && session.uri == "/"
        if (!opens) return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Not allowed").closing()
        val typed = session.parameters[CODE_PARAM]?.firstOrNull()
        if (same(session.parameters[KEY_PARAM]?.firstOrNull(), key) || isCode(typed)) {
            used()
            return answer(session).apply {
                addHeader("Set-Cookie", "${cookieName()}=$cookie; Path=/; HttpOnly; SameSite=Strict")
                addHeader("Cache-Control", "no-store")
                addHeader("Referrer-Policy", "no-referrer")
            }
        }
        return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/html; charset=utf-8", codePage(wrong = !typed.isNullOrBlank())).closing()
    }

    /** False for what a page asks for by itself, over and over, while nobody touches the phone. */
    protected open fun countsAsUse(session: IHTTPSession): Boolean = true

    private fun used() {
        lastUse.value = System.nanoTime()
        phones.value = lastUse.value
    }

    /** Only reached by a phone that has shown the key or the code. */
    internal abstract fun answer(session: IHTTPSession): Response

    @Synchronized
    private fun noTriesLeft() = triesLeft <= 0

    @Synchronized
    private fun isCode(given: String?): Boolean {
        if (given == null || triesLeft <= 0) return false
        if (same(given.filterNot(Char::isWhitespace), code)) return true
        triesLeft--
        return false
    }

    /** Cookies are shared between ports, so each page has its own name. */
    private fun cookieName() = "arc_phone_$listeningPort"

    private fun cookieOf(session: IHTTPSession): String? = session.headers["cookie"]
        ?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("${cookieName()}=") }
        ?.substringAfter('=')

    private fun codePage(wrong: Boolean): String {
        val title = pageContext?.getString(R.string.app_name) ?: "Nuvio Arc"
        val hint = if (wrong) {
            pageContext?.getString(R.string.phone_page_wrong_code) ?: "That code isn't right. Check the TV and try again."
        } else {
            pageContext?.getString(R.string.auth_qr_scan_instruction)
                ?: "Scan the QR code or enter the short code in your browser."
        }
        val open = pageContext?.getString(R.string.formats_ok) ?: "OK"
        val usedUp = pageContext?.getString(R.string.phone_page_tries_used)
            ?: "Too many wrong codes. Close this page on the TV and open it there again for a new code."
        fun safe(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val entry = if (noTriesLeft()) {
            """<p role="alert">${safe(usedUp)}</p>"""
        } else {
            """<label for="code"><p${if (wrong) " role=\"alert\"" else ""}>${safe(hint)}</p></label>
<input id="code" name="$CODE_PARAM" dir="ltr" inputmode="numeric" maxlength="7" autofocus required>
<button type="submit">${safe(open)}</button>"""
        }
        val attributes = pageContext?.let { WebPageDirection.htmlAttributes(it) } ?: "lang=\"en\" dir=\"ltr\""
        return """
<!DOCTYPE html>
<html $attributes>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>${safe(title)}</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background: #000; color: #fff; line-height: 1.5; }
  form { max-width: 420px; margin: 0 auto; padding: 48px 24px; }
  h1 { font-size: 22px; font-weight: 600; margin-bottom: 8px; }
  p { color: #b3b3b3; margin-bottom: 24px; }
  input, button { width: 100%; font: inherit; border-radius: 12px; padding: 14px; }
  input { background: #111; color: #fff; border: 1px solid #333; font-size: 26px; letter-spacing: 8px; text-align: center; }
  button { margin-top: 16px; border: 0; background: #fff; color: #000; font-weight: 600; }
</style>
</head>
<body>
<form action="/" method="get" autocomplete="off">
<h1>${safe(title)}</h1>
$entry
</form>
</body>
</html>""".trimIndent()
    }

    private fun Response.closing(): Response = apply { addHeader("connection", "close") }

    companion object {
        private const val KEY_PARAM = "k"
        private const val CODE_PARAM = "code"
        private const val MAX_TRIES = 10
        internal const val PING_PATH = "/api/ping"
        internal const val IDLE_LIMIT_MS = 10 * 60_000L

        private val lastUse = MutableStateFlow(0L)

        /** Moves each time a phone that was let in asks for something. Only one page is open at a time. */
        internal val activity: StateFlow<Long> = lastUse.asStateFlow()

        private val phones = MutableStateFlow(0L)

        /** Like [activity], but opening a page on the TV doesn't move it. */
        internal val phoneUse: StateFlow<Long> = phones.asStateFlow()

        internal fun idleLeftMs(now: Long = System.nanoTime()): Long = IDLE_LIMIT_MS - (now - lastUse.value) / 1_000_000

        private fun randomHex() = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

        private fun same(given: String?, wanted: String) =
            given != null && MessageDigest.isEqual(given.toByteArray(), wanted.toByteArray())
    }
}
