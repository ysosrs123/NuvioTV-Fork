package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.player.thumbnail.CopyChoice
import com.nuvio.tv.core.player.thumbnail.CopyKind
import com.nuvio.tv.domain.model.Stream

/**
 * What an add-on's own text says about a link: already with the debrid service, or still to be fetched. Knows the
 * layouts built into AIOStreams and the marks Torrentio, Comet and MediaFusion use.
 */
object CacheMarks {
    private const val SERVICES = "rd|tb|ad|pm|dl|ed|oc|pkp"

    private val WAITS_IN_BRACKETS = Regex("""\[[^\]\n]*(?:⬇|⏳|\bdownload\b)[^\]\n]*]""")
    private val WAITS_IN_WORDS = Regex("""\buncached\b|\bnot cached\b""")
    /** Not "⏳]", which AIOStreams prints for a web link too, nor an age such as "⏳ 5d". */
    private val HOURGLASS = Regex("""⏳(?!\uFE0F?(?:]|[^\S\r\n]*\d))""")
    private const val ARROW = '⬇'
    private const val WAITS_TICKET = "\uD83C\uDF9F"
    private val SERVICE_ALONE = Regex("""\((?:$SERVICES)\)""")
    private val PRISM_WAITS = Regex("""❌\uFE0F?\s*not ready\b""")

    private val READY_IN_NAME = Regex("""⚡|\uD83C\uDFAB|\[(?:$SERVICES)\+|\(instant(?: (?:$SERVICES))?\)|\bcached\b""")
    private val PRISM_READY = Regex("""⚡\uFE0F?\s*ready\b""")

    /** For a link an add-on returned; its text decides, and a debrid link that says nothing stays [Readiness.UNKNOWN]. */
    fun read(stream: Stream): Readiness {
        val url = stream.url?.takeIf { it.isNotBlank() } ?: return Readiness.UNKNOWN
        val name = stream.name.orEmpty().lowercase()
        val details = listOfNotNull(stream.title, stream.description).joinToString("\n").lowercase()
        val service = CopyChoice.linkKind(url, name) == CopyKind.RESOLVE
        val fromService = service || Aggregators.sortsItself(stream.addonName)
        return when {
            WAITS_IN_WORDS.containsMatchIn(name) -> Readiness.NEEDS_DOWNLOAD
            // A web add-on's "[Download]" starts at once.
            fromService && (WAITS_IN_BRACKETS.containsMatchIn(name) || HOURGLASS.containsMatchIn(name) || ARROW in name ||
                SERVICE_ALONE.containsMatchIn(name)) -> Readiness.NEEDS_DOWNLOAD
            // These two stand for "not known" as well, so a web link carries them too.
            service && (WAITS_TICKET in name || PRISM_WAITS.containsMatchIn(details)) -> Readiness.NEEDS_DOWNLOAD
            READY_IN_NAME.containsMatchIn(name) || PRISM_READY.containsMatchIn(details) -> Readiness.READY
            fromService -> Readiness.UNKNOWN
            else -> Readiness.READY
        }
    }
}
