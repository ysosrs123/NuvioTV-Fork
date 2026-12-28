package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream
import java.text.Normalizer
import java.util.IdentityHashMap

/**
 * Every name Arc knows for a title without asking anyone. [othersKnown] is true when its names in other languages are
 * among them; [originalKnown] when at least the original one is, or the title is English.
 */
data class TitleNames(
    val names: Set<String>,
    val originalKnown: Boolean,
    val othersKnown: Boolean,
    val anime: Boolean = false,
    /** The profile has a rating limit: a file that names something else needs no right one beside it to be left out. */
    val limited: Boolean = false,
    /** The original title itself is among [names], not only its language known. */
    val originalNamed: Boolean = false,
    /** The dubs the viewer listens to. A file in one of them may carry the title's translated name, which can be missing from [names]. */
    val dubs: Set<String> = emptySet()
) {
    fun heardBy(listens: ListensTo?, originalLanguage: String?): TitleNames {
        val original = originalLanguage?.let(::spokenCode)?.takeIf { it.isNotEmpty() }
        return copy(dubs = listens?.forTitle(original).orEmpty() - (original ?: "en"))
    }

    /** A profile with a rating limit is not given the benefit of the doubt. */
    internal fun mayBeTranslated(stream: Stream): Boolean {
        if (dubs.isEmpty() || limited) return false
        val spoken = StreamReader.read(stream).spoken
        return spoken.several || (spoken.named + spoken.heard).any { spokenCode(it) in dubs }
    }
}

/** The title in front of the year or the episode of a file name, and its words as they are compared. */
internal class FileTitle(val text: String, val words: List<String>) {
    val joined = words.joinToString("")
    /** The words that tell titles apart; all of them when there are no others ("It", "Up"). */
    val telling = words.filter { it.length > 1 && it !in FileTitles.SMALL_WORDS }.ifEmpty { words }
    val initials = words.joinToString("") { it.take(1) }
}

/** Finds the files whose name says that they are another film or show than the one being chosen for. */
object FileTitles {
    internal val SMALL_WORDS = words(
        "the a an and of in on to for at by with from or is it la le les l el los las de del di da do das der die den dem des du un une una uno " +
            "il lo gli i y et und e o en og och van het een"
    )

    /** A pack is named after the collection, not after what is in it. */
    private val PACK = words("collection collections complete pack saga trilogy quadrilogy anthology boxset box filmography movies films series")

    private val ANCHOR = Regex(
        "(?<![\\p{L}\\p{N}])(?:(?:19|20)\\d\\d|s\\d{1,2}(?:[ ._-]?e\\d{1,4})?|\\d{1,2}x\\d{2,3}|season[ ._-]?\\d{1,2})(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )
    private val YEARS = Regex("(?:19|20)\\d\\d[ ._)]*[-–][ ._(]*(?:19|20)\\d\\d")
    private val FILE = Regex("\\.(?:mkv|mp4|avi|m4v|mov|ts|m2ts|wmv)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    private val TECH = Regex("(?<![a-z0-9])(?:2160p|1080[pi]|720p|576p|480p|web[ ._-]?dl|web[ ._-]?rip|blu-?ray|bdrip|remux|dvdrip|hdtv|[xh][ ._]?26[45]|hevc|xvid)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    /** "[SubsPlease]" and "www.site.org - " in front of the title. */
    private val LEADING = Regex("^(?:\\s*(?:\\[[^\\]]*\\]|【[^】]*】|www\\.[\\w.]+\\s*-\\s*))+", RegexOption.IGNORE_CASE)
    /** A line that is a release name and nothing else: no signs, no sizes. */
    private val PLAIN = Regex("^[\\p{L}\\p{M}\\p{N}\\s._\\-()\\[\\]{}+'’&,!:~]+$")
    private val SIZE = Regex("\\d\\s?[kmgt]i?b(?![a-z])", RegexOption.IGNORE_CASE)
    private val WORD = Regex("[\\p{L}\\p{N}]+")
    private val MARKS = Regex("\\p{M}+")
    private val APOSTROPHES = Regex("['’`´]")
    private val LATIN = Regex("[a-z]")

    /** [files] are the names of the file and its torrent; [mentions] what else the add-on writes, which only speaks for a source. */
    private class Named(val files: List<FileTitle>, val mentions: List<FileTitle>, identify: () -> FileId) {
        val file: FileId by lazy(LazyThreadSafetyMode.PUBLICATION, identify)
    }

    /** Add-ons round sizes, so one per cent apart is still the same file. */
    private const val SAME_SIZE_SHARE = 100
    private const val CACHE_SIZE = 2048
    private val cache = object : LinkedHashMap<Stream, Named>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Stream, Named>?) = size > CACHE_SIZE
    }

    /**
     * The sources of another title, with the title they name. Only while another source does carry the right title, or in a
     * profile with a rating limit once the original title is known; never on a guess: a file without a readable title, a pack,
     * an unknown original title or a dub the viewer listens to says nothing.
     */
    fun another(streams: List<Stream>, titles: TitleNames?): Map<Stream, String> {
        if (titles == null || streams.size < 2 && !titles.limited || !titles.originalKnown || titles.anime && !titles.othersKnown) return emptyMap()
        val known = titles.names.map { titleOf(it) }.filter { title -> title.words.any { LATIN.containsMatchIn(it) || it.all(Char::isDigit) } }
        if (known.isEmpty()) return emptyMap()
        val another = IdentityHashMap<Stream, FileTitle>()
        var right = 0
        val shared = HashMap<String, Boolean>()
        fun isKnown(file: FileTitle) = shared.getOrPut(file.joined) { known.any { sameTitle(file, it) } }
        for (stream in streams) {
            val named = titlesOf(stream)
            when {
                named.files.any(::isKnown) || named.mentions.any(::isKnown) -> right++
                named.files.isNotEmpty() && !titles.mayBeTranslated(stream) -> another[stream] = named.files.first()
            }
        }
        if (another.isEmpty()) return emptyMap()
        if (right == 0 && !(titles.limited && (titles.originalNamed || titles.othersKnown))) return emptyMap()
        if (!titles.othersKnown) {
            // Two add-ons with different files under the same name know the title under it. One file seen through two
            // add-ons proves nothing. More files under that name than under the one on the screen only count while the
            // original title is missing: the one on the screen may be a translation then.
            val excused = another.entries.groupBy({ it.value.joined }, { it.key })
                .filterValues { knowTheTitle(it) || right > 0 && !titles.originalNamed && moreDifferentFilesThan(right, it) }.keys
            another.entries.removeAll { it.value.joined in excused }
        }
        return IdentityHashMap<Stream, String>(another.size).apply { another.forEach { (stream, title) -> put(stream, title.text) } }
    }

    /** [streams] without the files of another title. Judged over the whole list, so do it before narrowing the list down. */
    fun right(streams: List<Stream>, titles: TitleNames?): List<Stream> {
        val another = another(streams, titles)
        return if (another.isEmpty()) streams else streams.filter { it !in another }
    }

    /** The list a failed [pick] moves down in. The viewer may have picked a file of another title, so that one stays. */
    fun belowPick(pick: Stream, streams: List<Stream>, titles: TitleNames?): List<Stream> {
        val another = another(streams, titles)
        return if (another.isEmpty()) streams else streams.filter { it == pick || it !in another }
    }

    private fun knowTheTitle(sources: List<Stream>): Boolean =
        anyDifferentAcross(sources.map { it.addonName to titlesOf(it) }, { it.first }) { a, b -> maybeSameFile(a.second.file, b.second.file) }

    private fun moreDifferentFilesThan(limit: Int, sources: List<Stream>): Boolean =
        moreDifferentThan(limit, sources.map(::titlesOf)) { a, b -> maybeSameFile(a.file, b.file) }

    /** Whether two of [items] with different owners differ. Items of one owner are never compared. */
    internal fun <T> anyDifferentAcross(items: List<T>, owner: (T) -> String, same: (T, T) -> Boolean): Boolean {
        val byOwner = items.groupBy(owner).values.toList()
        for (first in byOwner.indices) for (second in first + 1 until byOwner.size) {
            for (a in byOwner[first]) for (b in byOwner[second]) if (!same(a, b)) return true
        }
        return false
    }

    /** Stops at the first item that settles it, so a list of hundreds costs a few comparisons for each at most. */
    internal fun <T> moreDifferentThan(limit: Int, items: List<T>, same: (T, T) -> Boolean): Boolean {
        val different = ArrayList<T>()
        for (item in items) {
            if (different.any { same(it, item) }) continue
            different += item
            if (different.size > limit) return true
        }
        return false
    }

    /** What tells one file from another, worked out once for each source. */
    private class FileId(val hash: String?, val size: Long?, val name: String?)

    private fun maybeSameFile(a: FileId, b: FileId): Boolean {
        if (a.hash != null && a.hash == b.hash) return true
        if (a.size != null && b.size != null && kotlin.math.abs(a.size - b.size) <= maxOf(a.size, b.size) / SAME_SIZE_SHARE) return true
        return a.name != null && a.name == b.name
    }

    private fun fileIdOf(stream: Stream) = FileId(
        hash = stream.getEffectiveInfoHash()?.lowercase(),
        size = StreamReader.read(stream).sizeBytes,
        name = (stream.behaviorHints?.filename ?: stream.clientResolve?.filename)
            ?.let { titleOf(FILE.replace(it, " ")).joined }?.takeIf { it.isNotEmpty() }
    )

    private fun titlesOf(stream: Stream): Named {
        synchronized(cache) { cache[stream] }?.let { return it }
        val resolve = stream.clientResolve
        val names = listOfNotNull(
            stream.behaviorHints?.filename, resolve?.filename, resolve?.torrentName, resolve?.stream?.raw?.filename, resolve?.stream?.raw?.torrentName
        )
        val (releases, others) = DirectDebridStreamFilter.streamTexts(stream).flatMap { it.lines() }.map { it.trim() }
            .filter { FILE.containsMatchIn(it) || TECH.containsMatchIn(it) }
            .partition { PLAIN.matches(it) && !SIZE.containsMatchIn(it) }
        val read = Named(
            files = (names + releases).mapNotNull(::read).distinctBy { it.joined },
            mentions = others.mapNotNull(::read).distinctBy { it.joined },
            identify = { fileIdOf(stream) }
        )
        synchronized(cache) { cache[stream] = read }
        return read
    }

    /** The title a file name begins with, or null when it has none that can be read. */
    internal fun read(name: String): FileTitle? {
        val text = LEADING.replace(name, "")
        if (YEARS.containsMatchIn(text)) return null
        for (anchor in ANCHOR.findAll(text)) {
            val title = titleOf(text.substring(0, anchor.range.first).substringAfterLast('/').substringAfterLast('\\'))
            if (title.words.isEmpty()) continue
            if (title.words.any { it in PACK } || title.words.none { LATIN.containsMatchIn(it) } || TECH.containsMatchIn(title.text)) return null
            return title
        }
        return null
    }

    internal fun titleOf(text: String): FileTitle {
        val plain = MARKS.replace(Normalizer.normalize(APOSTROPHES.replace(text, ""), Normalizer.Form.NFD), "").lowercase()
            .replace("ß", "ss").replace("æ", "ae").replace("ø", "o").replace("ł", "l").replace("&", " and ")
        val words = ArrayList<String>()
        var letters = StringBuilder()
        // "S.W.A.T." and "9-1-1" are one word.
        fun close() { if (letters.isNotEmpty()) words += letters.toString(); letters = StringBuilder() }
        for (found in WORD.findAll(plain)) {
            if (found.value.length == 1) letters.append(found.value) else { close(); words += found.value }
        }
        close()
        return FileTitle(WORD.findAll(APOSTROPHES.replace(text, "")).joinToString(" ") { it.value }, words)
    }

    /** True as soon as anything speaks for the same title. */
    internal fun sameTitle(file: FileTitle, known: FileTitle): Boolean {
        if (file.joined.length >= 4 && known.joined.length >= 4 && (known.joined in file.joined || file.joined in known.joined)) return true
        if (file.words.size == 1 && file.joined.length in 3..6 && file.joined == known.initials) return true
        if (known.words.size == 1 && known.joined.length in 3..6 && known.joined == file.initials) return true
        return file.telling.any { a -> known.telling.any { b -> sameWord(a, b) } }
    }

    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        val shorter = minOf(a.length, b.length)
        if (shorter >= 4 && (a.startsWith(b) || b.startsWith(a))) return true
        return shorter >= 6 && slips(a, b) <= 1
    }

    /** Letters that differ, are missing or are too many; 2 stands for more than one. */
    private fun slips(a: String, b: String): Int {
        if (a.length > b.length) return slips(b, a)
        if (b.length - a.length > 1) return 2
        var at = 0
        while (at < a.length && a[at] == b[at]) at++
        if (at == a.length) return b.length - a.length
        val rest = if (a.length == b.length) a.substring(at + 1) == b.substring(at + 1) else a.substring(at) == b.substring(at + 1)
        return if (rest) 1 else 2
    }

    private fun words(list: String): Set<String> = list.split(' ').toSet()
}
