package com.nuvio.tv.core.logging

import java.net.URLDecoder
import java.net.URLEncoder

private val CREDENTIAL_PARAMETERS = listOf("api_key", "apikey", "token", "secret", "x-emby-token", "x-mediabrowser-token", "x-plex-token")
private val SERVER_KEY_PARAMETERS = setOf("api_key", "apikey")

private val URL_CREDENTIAL = Regex(
    """([?&](?:${CREDENTIAL_PARAMETERS.joinToString("|")})=)[^&#\s"']*""",
    RegexOption.IGNORE_CASE
)

private val LOG_CREDENTIAL_PARAMETERS =
    CREDENTIAL_PARAMETERS + listOf(
        "password", "pass", "auth", "access_token", "sig", "signature", "api_password", "auth_token",
        IptvLinkShapes.LOGIN_WORDS, IptvLinkShapes.LOGIN_PARAMETERS
    )

private val LOG_URL_CREDENTIAL = Regex(
    """([?&](?:${LOG_CREDENTIAL_PARAMETERS.joinToString("|")})=)[^&#\s"']*""",
    RegexOption.IGNORE_CASE
)

// Scheme, authority, then the rest of the link without trailing sentence punctuation.
private val LINK = Regex("""\b([A-Za-z][A-Za-z0-9+.\-]{0,15}://)([^/?#\s"'<>]*)([^\s"'<>]*[^\s"'<>.,;:!?)\]}])?""")
private val SECRET_SEGMENT = Regex("""[A-Za-z0-9_\-=+%~]{24,}""")
private val PORT = Regex(""":\d{1,5}$""")
private val PORTAL_MAC = Regex("""(?<![0-9a-f:])(?:[0-9a-f]{2}(?::|%3a)){5}[0-9a-f]{2}(?![0-9a-f])""", RegexOption.IGNORE_CASE)
private val DASHED_MAC = Regex("""(?:[0-9a-f]{2}-){5}[0-9a-f]{2}""", RegexOption.IGNORE_CASE)
private val JSON_LOGIN = Regex(
    """("(?:password|stb_mac|${IptvLinkShapes.LOGIN_WORDS}|${IptvLinkShapes.LOGIN_PARAMETERS})"\s*:\s*"?)[^",}\s]+""",
    RegexOption.IGNORE_CASE
)

/** A link as JSON may write it, http:\/\/host\/path. */
private const val JSON_SCHEME_END = """:\/\/"""
private val JSON_LINK = Regex("""[A-Za-z][A-Za-z0-9+.\-]{0,15}:\\/\\/[^\s"'<>]*""")
private val ENCODED_SECRET = Regex("""%(?:25)*(?:3a%(?:25)*2f|3d)""", RegexOption.IGNORE_CASE)
private const val MAX_NESTED = 3
private val DEBRID_SERVICES = setOf(
    "realdebrid", "alldebrid", "premiumize", "debridlink", "easydebrid", "offcloud", "torbox", "putio", "pikpak"
)
private val DEBRID_PAIR = Regex("""((?:${DEBRID_SERVICES.joinToString("|")})=)[^|,/%&?#]+""", RegexOption.IGNORE_CASE)

/** Masks access tokens carried in URL query strings, keeping the rest of the text readable. */
fun String.redactUrlCredentials(): String =
    URL_CREDENTIAL.replace(this) { match -> match.groupValues[1] + "REDACTED" }

/**
 * Masks secrets in every link found in log text: credential query values, user:password@, an IPTV plan's login, a
 * portal's MAC and key-like path segments (addon configs, API keys, hashes). Scheme, host and port stay readable. A link
 * carried inside another one, percent-encoded or not, is masked the same way.
 */
fun String.redactLinksForLog(): String = maskLinks(this, 0)

private fun maskLinks(text: String, depth: Int): String {
    val masked = LOG_URL_CREDENTIAL.replace(text) { match -> match.groupValues[1] + "REDACTED" }
    val plain = if (JSON_SCHEME_END !in masked) masked else JSON_LINK.replace(masked) { match ->
        maskLinks(match.value.replace("\\/", "/"), depth + 1).replace("/", "\\/")
    }
    if (!plain.contains("://")) return plain
    if (depth > MAX_NESTED) return "REDACTED"
    return LINK.replace(plain) { match ->
        val (scheme, authority, rest) = match.destructured
        maskLink(scheme, authority, rest, depth)
    }
}

private fun maskLink(scheme: String, authority: String, rest: String, depth: Int): String {
    val at = authority.lastIndexOf('@')
    val host = authority.substring(at + 1)
    val queryAt = rest.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
    val inner = rest.indexOf("://").takeIf { it in 0 until queryAt }?.let { rest.lastIndexOf('/', it) + 1 }
    val path = maskPath(rest.substring(0, inner ?: queryAt), couldBePanel(scheme, host), depth)
    val tail = rest.substring(inner ?: queryAt)
    return scheme + (if (at >= 0) "REDACTED@" else "") + host + path +
        if (inner != null) maskLinks(tail, depth + 1) else maskQuery(tail, depth)
}

/** Plain http or a port of its own, as providers have it; never a server at home or on this box. */
private fun couldBePanel(scheme: String, host: String): Boolean {
    val port = PORT.find(host)
    if (port == null && !scheme.equals("http://", ignoreCase = true)) return false
    val name = if (port == null) host else host.substring(0, port.range.first)
    return ReportHosts.label(name)?.startsWith("local network") != true
}

private fun maskPath(path: String, panel: Boolean, depth: Int): String {
    val segments = path.split('/')
    val login = IptvLinkShapes.loginAt(segments, panel)
    return segments.mapIndexed { i, segment ->
        val afterService = i > 0 && segment.isNotEmpty() && segments[i - 1].lowercase() in DEBRID_SERVICES
        if (i in login || afterService || segment.isSecretPathSegment() || DASHED_MAC.matches(segment)) "REDACTED"
        else maskValue(DEBRID_PAIR.replace(segment) { it.groupValues[1] + "REDACTED" }, depth)
    }.joinToString("/")
}

/** Each parameter by itself, so what follows a link inside one of them is not taken for a part of that link. */
private fun maskQuery(query: String, depth: Int): String =
    if (query.isEmpty()) query else query.split('&').joinToString("&") { parameter ->
        val value = parameter.indexOf('=') + 1
        parameter.substring(0, value) + maskValue(parameter.substring(value), depth)
    }

/** A value may be a link, a percent-encoded one or an encoded JSON object. It stays as it was unless it holds a secret. */
private fun maskValue(value: String, depth: Int): String {
    val here = PORTAL_MAC.replace(value, "REDACTED").let { if ("://" in it || JSON_SCHEME_END in it) maskLinks(it, depth + 1) else it }
    if ('%' !in here) return here
    val decoded = runCatching { URLDecoder.decode(here.replace("+", "%2B"), "UTF-8") }.getOrNull()
        ?: return if (ENCODED_SECRET.containsMatchIn(here)) "REDACTED" else here
    if (decoded == here) return here
    if (depth >= MAX_NESTED) return if (ENCODED_SECRET.containsMatchIn(here)) "REDACTED" else here
    val named = JSON_LOGIN.replace(decoded) { match -> match.groupValues[1] + "REDACTED" }
    // The "?" lets a first "username=" count as a parameter.
    val masked = maskValue(maskLinks("?$named", depth + 1).drop(1), depth + 1)
    return if (masked == decoded) here else URLEncoder.encode(masked, "UTF-8")
}

internal fun String.isSecretPathSegment(): Boolean =
    (length >= 12 && startsWith("eyJ")) || SECRET_SEGMENT.matches(this)

fun String?.redactedUrlForLog(): String = this?.redactLinksForLog() ?: "(null)"

/** Drops access token parameters from a single URL, keeping the other parameters and any fragment. */
fun String.withoutUrlCredentials(): String = filterQuery { name -> name.lowercase() !in CREDENTIAL_PARAMETERS }

/** The URL to keep for diagnostics: media server streams lose their token, other links stay as they are. */
fun String.diagnosticStreamUrl(isServerStream: Boolean): String {
    val carriesServerKey = queryParameterNames().any { it.lowercase() in SERVER_KEY_PARAMETERS }
    return if (isServerStream || carriesServerKey) withoutUrlCredentials() else this
}

private fun String.queryParameterNames(): List<String> {
    val queryStart = indexOf('?').takeIf { it >= 0 } ?: return emptyList()
    val fragmentStart = indexOf('#', queryStart).takeIf { it >= 0 } ?: length
    return substring(queryStart + 1, fragmentStart).split('&').map { it.substringBefore('=') }
}

private fun String.filterQuery(keep: (String) -> Boolean): String {
    val queryStart = indexOf('?').takeIf { it >= 0 } ?: return this
    val fragmentStart = indexOf('#', queryStart).takeIf { it >= 0 } ?: length
    val kept = substring(queryStart + 1, fragmentStart)
        .split('&')
        .filter { it.isNotEmpty() && keep(it.substringBefore('=')) }
    val query = if (kept.isEmpty()) "" else kept.joinToString("&", prefix = "?")
    return substring(0, queryStart) + query + substring(fragmentStart)
}
