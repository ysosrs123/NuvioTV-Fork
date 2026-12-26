package com.nuvio.tv.core.logging

/**
 * The shapes of a link or path that carries an IPTV login, in one place: reports (ReportText) and the log
 * (redactLinksForLog) both use them. A report hides anything that could be one, a log line keeps the rest of the link.
 */
internal object IptvLinkShapes {
    private const val KINDS = "live|movie|series|timeshift"
    private const val CHANNEL_END = """(?:ts|m3u8?)"""

    /** Values that belong to a login whether written "username: x" or "username=x". */
    const val LOGIN_WORDS = "username|passwd|pwd"

    /** Values that belong to a login only as "user=x"; as a plain word they are ordinary text. */
    const val LOGIN_PARAMETERS = "user|pass|login|sn|serial|device_id2?|mac|play_token"

    /** A whole link of a panel: http://host/live/user/pass/... */
    val LINK = Regex("""(?i)^[a-z]+://[^/]+/(?:$KINDS)/[^/?#]+/[^/?#]+/""")

    /** A panel's path anywhere in a text. */
    val PATH = Regex("""(?i)/($KINDS)/[^/\s"']+/[^/\s"']+/\S*""")

    /** The short form in a text, /user/pass/12345.ts, the end left out as well. */
    val SHORT_PATH = Regex("""(?<![\w.:/])/[^/\s"']+/[^/\s"']+/\d+(?:\.$CHANNEL_END)?(?=[\s"',;)]|$)""")

    val LOGIN_VALUE = Regex("""(?i)\b($LOGIN_WORDS|(?<=\b)(?:$LOGIN_PARAMETERS)(?==))\s*[:=]\s*[^\s,;&"']+""")

    private val KIND = Regex(KINDS, RegexOption.IGNORE_CASE)
    private val FILM_KIND = Regex("movie|series", RegexOption.IGNORE_CASE)
    private val DIGITS = Regex("""\d+""")
    private val NUMBERED = Regex("""\d+(?:\.\w{1,5})?""")
    private val CHANNEL_FILE = Regex("""\d+\.$CHANNEL_END""", RegexOption.IGNORE_CASE)
    private val TITLE_ID = Regex("""tt\d{7,10}""", RegexOption.IGNORE_CASE)
    private val DATABASE = Regex("tvdb|tmdb|imdb", RegexOption.IGNORE_CASE)
    private val EPISODE_OR_MONTH = Regex("""\d{1,2}""")
    private val FOLDER = Regex("""hls|dash|videos?|media|streams?|segments?|api|v\d""", RegexOption.IGNORE_CASE)
    private val PICTURE_SIZE = Regex("""\d{3,4}p?|v\d{1,2}|low|mid|medium|high|audio|video""", RegexOption.IGNORE_CASE)
    private val ORDINARY_START = Regex(
        """library|items?|videos?|metadata|api|v\d{1,2}|d|dl|dld|downloads?|files?|streams?|play|proxy|hls|dash|media|movies?|series|shows?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Where the user name and the password are in a link's path, split at its slashes; empty for any other path.
     * [panel]: a server that could be a provider's, so /name/word/12 without an ending counts as well.
     * Empty parts are passed over, and what follows a "|" (headers some lists add) is not part of the path.
     */
    fun loginAt(segments: List<String>, panel: Boolean): List<Int> {
        val parts = ArrayList<IndexedValue<String>>()
        for ((index, segment) in segments.withIndex()) {
            if (segment.isEmpty()) continue
            parts += IndexedValue(index, segment.substringBefore('|'))
            if ('|' in segment) break
        }
        for (k in 0..parts.size - 3) {
            if (!KIND.matches(parts[k].value)) continue
            val user = parts[k + 1].value
            val password = parts[k + 2].value
            val file = parts.getOrNull(k + 3)?.value
            val login = when {
                FILM_KIND.matches(parts[k].value) -> file != null && isFilmLogin(user, password, file)
                // Cut short after the password; /live/channel/index.m3u8 is an ordinary stream.
                file == null -> '.' !in password
                else -> true
            }
            if (login) return listOf(parts[k + 1].index, parts[k + 2].index)
        }
        if (parts.size != 3) return emptyList()
        val (user, password, file) = parts.map { it.value }
        val login = when {
            CHANNEL_FILE.matches(file) -> !(FOLDER.matches(user) && PICTURE_SIZE.matches(password))
            DIGITS.matches(file) -> panel && !ORDINARY_START.matches(user)
            else -> false
        }
        return if (login) listOf(parts[0].index, parts[1].index) else emptyList()
    }

    /** A panel numbers its films. /series/tt0944947/..., /series/1399/1/2.mkv and /movie/2020/12/34.mkv are an add-on's own folders. */
    private fun isFilmLogin(user: String, password: String, file: String): Boolean =
        NUMBERED.matches(file) && !file.endsWith(".json", ignoreCase = true) && !EPISODE_OR_MONTH.matches(password) &&
            !TITLE_ID.matches(user) && !DATABASE.matches(user)
}
