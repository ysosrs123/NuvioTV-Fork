package com.nuvio.tv.core.share

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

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
    val tracks: ShareTracks = ShareTracks(),
    /** The one [startSeconds] lies in, for a player that can start at a chapter only. Null in the first, or without any. */
    val chapter: ShareChapter? = null,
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

/** [index] counts every chapter of the file from 0, intros included. */
data class ShareChapter(val index: Int, val startMillis: Long) {
    companion object {
        /** Null in the first chapter or one that starts within the first minute: that is the beginning of the film. */
        fun at(positionMillis: Long, startsMillis: List<Long>): ShareChapter? =
            startsMillis.indexOfLast { it <= positionMillis }.takeIf { it > 0 && startsMillis[it] >= SharedFilm.MIN_START_MILLIS }
                ?.let { ShareChapter(it, startsMillis[it]) }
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
    /** [source] could not be read: the address to try now, the same one when there is no other. May take a while. */
    fun insteadOf(source: ShareSource): ShareSource? = current()
}

/** Another copy of the film, picked for the other device only. */
class SharePick(val key: String, val name: String, val details: String, val sizeBytes: Long?, val extension: String?) {
    fun on(film: SharedFilm): SharedFilm =
        film.copy(details = details, sizeBytes = sizeBytes, extension = extension, insideBox = false, tracks = film.tracks.forOtherCopy(), chapter = null)

    override fun toString() = "SharePick(withheld)"
}

/**
 * The address of a picked copy. The player knows nothing of it, so it is renewed by [renew], once for everybody who reads
 * it. Nobody waits for that who hasn't found the address broken.
 */
class PickedCopy(first: ShareSource, private val now: () -> Long = System::nanoTime, private val renew: () -> ShareSource?) : ShareAddress {
    private var last = first
    private var renewal: CompletableFuture<Unit>? = null
    private var nextAt: Long? = null
    private val refused = HashSet<ShareSource>()

    @Synchronized override fun current(): ShareSource = last

    @Synchronized override fun refuse(source: ShareSource) {
        refused += source
    }

    override fun insteadOf(source: ShareSource): ShareSource {
        val own = CompletableFuture<Unit>()
        val running = synchronized(this) {
            if (source != last || nextAt?.let { now() - it < 0 } == true) return last
            renewal ?: null.also { renewal = own }
        }
        if (running != null) {
            runCatching { running.get(WAIT_SECONDS, TimeUnit.SECONDS) }
            return current()
        }
        val found = runCatching(renew).getOrNull()
        synchronized(this) {
            if (found != null && found !in refused) last = found
            nextAt = if (last == source) now() + PAUSE_NANOS else null
            renewal = null
        }
        own.complete(Unit)
        return current()
    }

    override fun toString() = "PickedCopy(withheld)"

    private companion object {
        /** For a device whose own read has failed as well: a little patience saves its film. */
        const val WAIT_SECONDS = 15L
        /** A service that had nothing to give isn't asked again at once. */
        const val PAUSE_NANOS = 10_000_000_000L
    }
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
