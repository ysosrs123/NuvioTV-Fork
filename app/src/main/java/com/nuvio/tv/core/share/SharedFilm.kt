package com.nuvio.tv.core.share

/** The film as the panel and the phone page show it. [startSeconds] is null when it plays from the beginning. */
data class SharedFilm(
    val title: String,
    val details: String,
    val artworkUrl: String?,
    val startSeconds: Long?,
    val durationMillis: Long,
    val sizeBytes: Long?,
    val extension: String?,
    /** Behind an address inside the box (Usenet, torrent), which only lasts as long as the player keeps it. */
    val insideBox: Boolean,
) {
    companion object {
        const val MIN_START_MILLIS = 60_000L
        private val EXTENSION = Regex("mkv|mp4|m4v|mov|avi|ts|m2ts|webm|wmv|mpg|mpeg", RegexOption.IGNORE_CASE)
        private val PICTURE_HOSTS = setOf("image.tmdb.org", "artworks.thetvdb.com", "assets.fanart.tv", "images.metahub.space", "episodes.metahub.space")

        fun startSeconds(positionMillis: Long): Long? = positionMillis.takeIf { it >= MIN_START_MILLIS }?.div(1000)

        fun extensionOf(fileName: String?): String? = fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf(EXTENSION::matches)

        /** The phone loads the picture itself, so only from public picture sites: other links can hold a key or a server's address. */
        fun publicArtwork(url: String?): String? {
            val uri = url?.let { runCatching { java.net.URI(it.trim()) }.getOrNull() } ?: return null
            return url.trim().takeIf { uri.scheme == "https" && uri.host?.lowercase() in PICTURE_HOSTS && uri.userInfo == null && uri.rawQuery == null }
        }
    }
}

/** Which file is shared: the title or episode and the file itself, whatever address it has at the moment. */
data class SharedFile(val titleId: String?, val season: Int?, val episode: Int?, val name: String?, val sizeBytes: Long?) {
    fun isSame(other: SharedFile): Boolean {
        if (titleId != other.titleId || season != other.season || episode != other.episode) return false
        if (sizeBytes != null && other.sizeBytes != null && sizeBytes != other.sizeBytes) return false
        if (!name.isNullOrBlank() && !other.name.isNullOrBlank()) return name == other.name
        return sizeBytes != null && sizeBytes == other.sizeBytes
    }

    override fun toString() = "SharedFile(withheld)"
}

/** Where the film is read from. Stays on the box. */
data class ShareSource(val url: String, val headers: Map<String, String>) {
    val insideBox: Boolean get() = HomeNetwork.isInsideBox(url)

    override fun toString() = "ShareSource(withheld)"
}

data class NowPlaying(val file: SharedFile, val source: ShareSource) {
    /** The same file, or for one without a name and size the same address and title. */
    fun isSameFilm(other: NowPlaying): Boolean = file.isSame(other.file) || (source.url == other.source.url &&
        file.titleId == other.file.titleId && file.season == other.file.season && file.episode == other.file.episode)

    override fun toString() = "NowPlaying(withheld)"
}

/** What a server asks for the film's address, once per transfer. */
interface ShareAddress {
    /** Null when the film is gone for good. */
    fun current(): ShareSource?
    /** [source] turned out to hold another file: it isn't handed out again. */
    fun refuse(source: ShareSource)
}

/**
 * Follows the player's address for as long as it plays the same file, so a renewed link is picked up, and keeps the
 * last one when the player moves on or closes. A film inside the box ends there instead. [ask] throws when the player
 * can't answer right now.
 */
class FollowedFilm(first: NowPlaying, private val insideBox: Boolean, ask: () -> NowPlaying?) : ShareAddress {
    private val file = first.file
    private val addressInsideBox = first.source.insideBox
    private var ask: (() -> NowPlaying?)? = ask
    private var last = first.source
    private var before: ShareSource? = null
    private val refused = HashSet<ShareSource>()
    private var over = false

    override fun current(): ShareSource? {
        val question = synchronized(this) { if (over) return null else ask } ?: return synchronized(this) { last }
        val answer = runCatching(question)
        return synchronized(this) {
            if (answer.isSuccess && ask === question) take(answer.getOrNull())
            last.takeUnless { over }
        }
    }

    @Synchronized override fun refuse(source: ShareSource) {
        refused += source
        if (last == source) before?.let { last = it }
    }

    /** The player closes with [playing] as its last word. Nothing of it is held afterwards. */
    @Synchronized fun leave(playing: NowPlaying?) {
        if (ask == null) return
        take(playing)
        ask = null
        if (insideBox) over = true
    }

    /** The same film was opened again: follow that player from here on. */
    @Synchronized fun follow(next: () -> NowPlaying?) {
        ask = next
    }

    @Synchronized fun isOn(playing: NowPlaying): Boolean = !over && isStill(playing)

    /** An address inside the box dies with the player, so it never takes the place of one outside, or the other way round. */
    private fun isStill(playing: NowPlaying): Boolean =
        playing.source.insideBox == addressInsideBox && playing.isSameFilm(NowPlaying(file, last))

    private fun take(playing: NowPlaying?) {
        if (playing != null && isStill(playing)) {
            if (playing.source != last && playing.source !in refused) {
                before = last
                last = playing.source
            }
        } else if (insideBox) {
            over = true
        }
    }

    override fun toString() = "FollowedFilm(withheld)"
}
