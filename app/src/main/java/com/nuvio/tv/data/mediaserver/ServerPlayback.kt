package com.nuvio.tv.data.mediaserver

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.domain.model.WatchProgress
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Singleton
class ServerPlayback internal constructor(
    private val repository: ServerRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long
) : ServerLinkSource {
    @Inject
    constructor(repository: ServerRepository) : this(
        repository = repository,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        clock = SystemClock::elapsedRealtime
    ) {
        ServerLinks.source = this
    }

    private val lock = Any()
    private val active = mutableMapOf<String, ActivePlayback>()
    private val segmentCache = LinkedHashMap<String, List<ServerSegment>>()
    private val chapterCache = LinkedHashMap<String, List<ServerChapter>>()
    private val scrobbledByUrl = LinkedHashMap<String, Set<String>>()
    private val stopped = LinkedHashMap<String, ActivePlayback>()

    /**
     * Opens a playback session for [target]. When the server allows no more streams and [replacing] is a session on
     * the same server, that session is closed first and the server is asked once more.
     */
    suspend fun prepare(target: ServerPlaybackTarget, replacing: String? = null): ServerPlaybackSession = try {
        open(target)
    } catch (error: ServerException) {
        if (error.failure != ServerFailure.STREAM_LIMIT || !closeForReplacement(replacing, target)) throw error
        Log.i(TAG, "Stream limit reached: closed the current session and asking again")
        open(target)
    }

    /** Whether [target] may be opened while the running episode can still be kept; false for a server not known here. */
    fun mayOpenAhead(target: ServerPlaybackTarget): Boolean {
        val connection = repository.connection(target.item.connectionId) ?: return false
        return repository.provider(connection)?.askOnlyAtTheSwitch == false
    }

    /**
     * Closes the session behind [url] on [target]'s server, or waits for its stop report if it has just ended.
     * False when nothing was sent for that session, so the server has no room yet.
     */
    private suspend fun closeForReplacement(url: String?, target: ServerPlaybackTarget): Boolean {
        val current = url?.let { key ->
            synchronized(lock) {
                (active[key] ?: stopped[key])
                    ?.takeIf { it.playback.target.item.connectionId == target.item.connectionId }
                    ?.also {
                        active.remove(key)
                        stopped.remove(key)
                    }
            }
        } ?: return false
        current.stopAndWait()
        return current.started || current.discarding != null
    }

    private suspend fun open(target: ServerPlaybackTarget): ServerPlaybackSession {
        val opened = openSession(ServerPlaybackRequest(target, ServerPlayerCapabilities()))
        val playback = opened.playback
        val orphans = synchronized(lock) {
            val unstarted = active.filterValues { !it.started }.keys.toList()
            val dropped = unstarted.mapNotNull(active::remove)
            active[playback.url] = opened
            dropped
        }
        orphans.forEach { it.stop() }
        scope.launch { runCatching { scrobbledServices(playback.url) } }
        return playback
    }

    /** A session nobody is left to play, because the caller went away meanwhile, is closed again. */
    private suspend fun openSession(request: ServerPlaybackRequest): ActivePlayback {
        var opened: ActivePlayback? = null
        try {
            repository.call(request.target.item.connectionId) { provider, session ->
                opened = ActivePlayback(provider, session, provider.preparePlayback(session, request))
            }
            currentCoroutineContext().ensureActive()
            return checkNotNull(opened)
        } catch (error: Throwable) {
            opened?.stop()
            throw error
        }
    }

    fun canFallback(url: String?): Boolean {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return false
        return current.playback.playMethod == ServerPlayMethod.DIRECT_PLAY &&
            current.playback.transcodeOffered &&
            !current.transcodeRefused
    }

    suspend fun fallback(url: String?): ServerPlaybackSession? {
        val failed = url?.let { synchronized(lock) { active[it] } } ?: return null
        if (!canFallback(url)) return null
        val session = restart(url, failed, audioStreamIndex = null, subtitleStreamIndex = null)
        if (session == null) failed.transcodeRefused = true
        return session
    }

    suspend fun switchAudio(url: String?, audioStreamIndex: Int): ServerPlaybackSession? {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return null
        if (current.playback.playMethod == ServerPlayMethod.DIRECT_PLAY) return null
        return restart(url, current, audioStreamIndex, current.playback.burnInSubtitles.selectedIndex())
    }

    suspend fun switchSubtitle(url: String?, subtitleStreamIndex: Int?): ServerPlaybackSession? {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return null
        if (current.playback.playMethod == ServerPlayMethod.DIRECT_PLAY) return null
        return restart(url, current, current.playback.audioTracks.selectedIndex(), subtitleStreamIndex)
    }

    override fun link(url: HttpUrl): ServerLink? = synchronized(lock) {
        active.values.firstOrNull { it.playerLink == url || it.link == url }?.takeUnless { it.needsRestart }?.toLink()
    }

    override fun subtitleLink(url: HttpUrl): ServerLink? = synchronized(lock) {
        active.entries.firstNotNullOfOrNull { (key, current) ->
            current.movedSubtitles[url]?.let { ServerLink(key, it, current.playback.headers, replaced = true) }
        }
    }

    override suspend fun renewedLink(link: ServerLink, background: Boolean): ServerLink? {
        val current = synchronized(lock) { active[link.key] } ?: return null
        val next = when {
            current.link != link.url -> current
            background && current.paused -> return null
            else -> startOver(link.key) ?: return null
        }
        return next.takeUnless { it.needsRestart }?.toLink()
    }

    override fun onLength(link: ServerLink, totalBytes: Long): Boolean = synchronized(lock) {
        val current = active[link.key]?.takeIf { it.link == link.url } ?: return true
        if (current.totalBytes == null) current.totalBytes = totalBytes
        current.needsRestart = current.totalBytes != totalBytes
        !current.needsRestart
    }

    /** Why the server closed the session behind [url]; null while it is open or when the server never says. */
    fun sessionEnd(url: String?): ServerSessionEnd? =
        url?.let { synchronized(lock) { active[it] } }?.let { it.provider.sessionEnd(it.playback) }

    /** True when the server behind [url] closes sessions by itself, so a refused link may only need a new session. */
    fun mayStartOver(url: String?): Boolean =
        url?.let { synchronized(lock) { active[it] } }?.let { it.started && it.provider.endsSessions } == true

    /**
     * The session to rebuild the player with after the server closed the one behind [url], under its own link from
     * here on. Null when the server closed it for good, still has it open, or gives no new one.
     */
    suspend fun reopen(url: String): ServerPlaybackSession? {
        val current = synchronized(lock) { active[url] } ?: return null
        val takenOver = current.link != current.playerLink && current.provider.sessionEnd(current.playback) == null
        val next = if (takenOver) current else startOver(url) ?: return null
        synchronized(lock) {
            if (active[url] !== next) return null
            active.remove(url)
            next.playerLink = next.link
            next.needsRestart = next.playback.playMethod != ServerPlayMethod.DIRECT_PLAY
            next.totalBytes = null
            active[next.playback.url] = next
        }
        return next.playback
    }

    /** One new session at a time for [url]; callers that come meanwhile get the same one. */
    private suspend fun startOver(url: String): ActivePlayback? {
        val (current, job) = synchronized(lock) {
            val current = active[url] ?: return null
            if (current.restart == null && current.triedRecently()) return null
            current to (current.restart ?: scope.async { openAgain(url, current) }.also { current.restart = it })
        }
        val next = job.await()
        if (next == null) synchronized(lock) { if (current.restart === job) current.restart = null }
        return next
    }

    private suspend fun openAgain(url: String, current: ActivePlayback): ActivePlayback? {
        val old = current.playback
        val direct = old.playMethod == ServerPlayMethod.DIRECT_PLAY
        val next = try {
            if (endOf(current)?.startsOver != true) return null
            val request = ServerPlaybackRequest(
                target = old.target,
                capabilities = ServerPlayerCapabilities(allowDirectPlay = direct),
                audioStreamIndex = if (direct) null else old.audioTracks.selectedIndex(),
                subtitleStreamIndex = if (direct) null else old.burnInSubtitles.selectedIndex()
            )
            withTimeoutOrNull(START_OVER_TIMEOUT_MS) { openSession(request) }
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (error: Exception) {
            Log.w(TAG, "New session refused: ${error.forLog()}")
            null
        }
        if (next == null) {
            current.refusedAtMs = clock()
            return null
        }
        val kept = synchronized(lock) {
            next.carryOn(current)
            next.needsRestart = !direct || next.playback.playMethod != ServerPlayMethod.DIRECT_PLAY ||
                next.playback.mediaSourceId != old.mediaSourceId
            (active[url] === current).also { if (it) active[url] = next }
        }
        current.stop()
        if (!kept) {
            next.stop()
            return null
        }
        Log.i(TAG, "The server had closed the session: playing on with a new one, restart=${next.needsRestart}")
        return next
    }

    /** The server's own word on why it closed the session, asked for with a report when it has not said yet. */
    private suspend fun endOf(current: ActivePlayback): ServerSessionEnd? {
        if (!current.started || !current.provider.endsSessions) return null
        current.provider.sessionEnd(current.playback)?.let { return it }
        withTimeoutOrNull(REPORT_TIMEOUT_MS) {
            repository.callForPlayback(current.session) { provider, session ->
                provider.report(session, current.playback, current.position())
            }
        }
        return current.provider.sessionEnd(current.playback)
    }

    fun audioTracks(url: String?): List<ServerTrack> {
        val playback = session(url) ?: return emptyList()
        if (playback.playMethod == ServerPlayMethod.DIRECT_PLAY || playback.audioTracks.size < 2) return emptyList()
        return playback.audioTracks
    }

    fun burnInSubtitles(url: String?): List<ServerTrack> {
        val playback = session(url) ?: return emptyList()
        if (playback.playMethod == ServerPlayMethod.DIRECT_PLAY) return emptyList()
        return playback.burnInSubtitles
    }

    fun session(url: String?): ServerPlaybackSession? = url?.let { synchronized(lock) { active[it] } }?.playback

    /** A link to read [target]'s file directly, without a playback session on the server; null when there is none. */
    suspend fun staticUrl(target: ServerPlaybackTarget): String? = try {
        repository.call(target.item.connectionId) { provider, session -> provider.staticStreamUrl(session, target) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Static link failed: ${error.serverFailure()}")
        null
    }

    /** The address [target]'s server is reached at now; null when its connection is gone. Never contacts the server. */
    fun serverAddress(target: ServerPlaybackTarget?): String? =
        target?.let { repository.connection(it.item.connectionId) }?.let(repository::activeAddress)

    /** Tracking services the server sends the play behind [url] to by itself; Nuvio leaves those to it. */
    suspend fun scrobbledServices(url: String?): Set<String> {
        if (url == null) return emptySet()
        val current = synchronized(lock) { active[url] } ?: return synchronized(lock) { scrobbledByUrl[url] }.orEmpty()
        val check = synchronized(lock) {
            current.scrobbleCheck ?: scope.async {
                try {
                    withTimeoutOrNull(SCROBBLE_CHECK_TIMEOUT_MS) { current.provider.scrobbledServices(current.liveSession()) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Scrobble check failed: ${error.serverFailure()}")
                    null
                }
            }.also { current.scrobbleCheck = it }
        }
        val services = check.await()
        if (services == null) {
            synchronized(lock) { if (current.scrobbleCheck === check) current.scrobbleCheck = null }
            return emptySet()
        }
        synchronized(lock) {
            scrobbledByUrl[url] = services
            if (scrobbledByUrl.size > SCROBBLED_MEMORY) scrobbledByUrl.remove(scrobbledByUrl.keys.first())
        }
        return services
    }

    fun providerName(url: String?): String? = url?.let { synchronized(lock) { active[it] } }?.provider?.displayName

    /** The server's own seek thumbnails for the file version behind [url]; null when the server has no such API. */
    fun thumbnails(url: String?): ServerThumbnailSource? {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return null
        val format = current.provider.thumbnailFormat ?: return null
        return ServerThumbnailSource(
            serverName = current.provider.displayName,
            format = format,
            connectionId = current.playback.target.item.connectionId,
            itemId = current.playback.target.item.itemId,
            mediaSourceId = current.playback.mediaSourceId,
            provider = current.provider,
            session = current::liveSession
        )
    }

    /** Intro, recap and credit markers for the item behind [url], fetched once per file version. */
    suspend fun segments(url: String?): List<ServerSegment> {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return emptyList()
        val target = current.playback.target
        val key = "${target.item.encode()}:${current.playback.mediaSourceId}"
        synchronized(lock) { segmentCache[key] }?.let { return it }
        val segments = try {
            withTimeoutOrNull(SEGMENTS_TIMEOUT_MS) {
                current.provider.segments(current.liveSession(), target.item.itemId, current.playback.mediaSourceId)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Segments failed: ${error.serverFailure()}")
            null
        } ?: return emptyList()
        synchronized(lock) {
            segmentCache[key] = segments
            if (segmentCache.size > SEGMENT_CACHE_SIZE) segmentCache.remove(segmentCache.keys.first())
        }
        return segments
    }

    /** Named chapters for the item behind [url], fetched once per file version. */
    suspend fun chapters(url: String?): List<ServerChapter> {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return emptyList()
        val target = current.playback.target
        val key = "${target.item.encode()}:${current.playback.mediaSourceId}"
        synchronized(lock) { chapterCache[key] }?.let { return it }
        val chapters = try {
            withTimeoutOrNull(SEGMENTS_TIMEOUT_MS) {
                current.provider.chapters(current.liveSession(), target.item.itemId, current.playback.mediaSourceId)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Chapters failed: ${error.serverFailure()}")
            null
        } ?: return emptyList()
        synchronized(lock) {
            chapterCache[key] = chapters
            if (chapterCache.size > SEGMENT_CACHE_SIZE) chapterCache.remove(chapterCache.keys.first())
        }
        return chapters
    }

    /** The server's own watch state for the item behind [url]; null when it has none or does not answer in time. */
    suspend fun resumeState(url: String?): ServerUserState? {
        val current = url?.let { synchronized(lock) { active[it] } } ?: return null
        if (!current.provider.supports(ServerCapability.USER_STATE_READ)) return null
        val details = try {
            withTimeoutOrNull(RESUME_TIMEOUT_MS) {
                repository.callForPlayback(current.session) { provider, session ->
                    provider.details(session, current.playback.target.item.itemId)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Resume state failed: ${error.serverFailure()}")
            return null
        }
        if (details == null) Log.w(TAG, "Resume state timed out")
        return details?.userStates?.singleOrNull()
    }

    fun isServerSource(url: String?): Boolean = url != null && synchronized(lock) { url in active }

    fun onPlaybackSnapshot(url: String?, positionMs: Long, isPlaying: Boolean, isLoading: Boolean, isEnded: Boolean) {
        val playback = url?.let { synchronized(lock) { active[it] } } ?: return
        if (isEnded) {
            playback.lastPositionMs = positionMs
            stop(url)
            return
        }
        playback.onSnapshot(positionMs, isPlaying, isLoading)
    }

    fun stop(url: String?) {
        val playback = url?.let { key ->
            synchronized(lock) {
                active.remove(key)?.also {
                    stopped[key] = it
                    if (stopped.size > STOPPED_MEMORY) stopped.remove(stopped.keys.first())
                }
            }
        } ?: return
        playback.stop()
    }

    private suspend fun restart(
        url: String,
        current: ActivePlayback,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?
    ): ServerPlaybackSession? {
        val request = ServerPlaybackRequest(
            target = current.playback.target,
            capabilities = ServerPlayerCapabilities(allowDirectPlay = false),
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex
        )
        val opened = try {
            openSession(request)
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Playback restart cancelled: server settings changed")
            return null
        } catch (error: Exception) {
            Log.w(TAG, "Playback restart failed: ${error.serverFailure()}")
            return null
        }
        stop(url)
        synchronized(lock) { active[opened.playback.url] = opened }
        return opened.playback
    }

    private fun List<ServerTrack>.selectedIndex(): Int? = firstOrNull { it.selected }?.index

    private inner class ActivePlayback(
        val provider: ServerProvider,
        val session: ServerSession,
        val playback: ServerPlaybackSession
    ) {
        private val events = Channel<ServerPlaybackEvent>(Channel.UNLIMITED)
        var started = false
            private set
        var lastPositionMs = 0L

        @Volatile
        var transcodeRefused = false

        /** The address the player asks for, kept when a new session's link takes over behind it. */
        var playerLink: HttpUrl? = playback.url.toHttpUrlOrNull()
        val link: HttpUrl? = playerLink
        var totalBytes: Long? = null

        /** The new session cannot carry on under the running player: another file, or not read as a plain file. */
        @Volatile
        var needsRestart = playback.playMethod != ServerPlayMethod.DIRECT_PLAY

        @Volatile
        var refusedAtMs: Long? = null
        private var tookOverAtMs: Long? = null

        /** Subtitle links of the sessions before this one, and where those subtitles are now. */
        var movedSubtitles: Map<HttpUrl, HttpUrl> = emptyMap()
            private set
        var restart: kotlinx.coroutines.Deferred<ActivePlayback?>? = null

        var scrobbleCheck: kotlinx.coroutines.Deferred<Set<String>?>? = null
        @Volatile
        var paused = false
            private set
        private var stopSent = false

        /** The closing of a session that never started; null while it is open or when the server keeps none. */
        @Volatile
        var discarding: Job? = null
            private set
        private var lastReportPositionMs = 0L
        private var lastReportAtMs = 0L

        private val reporter = scope.launch {
            for (event in events) {
                try {
                    withTimeoutOrNull(REPORT_TIMEOUT_MS) {
                        repository.callForPlayback(session) { server, current -> server.report(current, playback, event) }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Playback report ${event.type} failed: ${error.serverFailure()}")
                }
                if (!event.isPaused) startOverIfClosed()
            }
        }

        /** Once the film plays on, a session the server closed meanwhile is replaced before its link is needed again. */
        private fun startOverIfClosed() {
            if (needsRestart || refusedAtMs != null || provider.sessionEnd(playback)?.startsOver != true) return
            val url = synchronized(lock) { active.entries.firstOrNull { it.value === this }?.key } ?: return
            scope.launch { startOver(url) }
        }

        /** A server that refuses, or closes a new session straight away, is not asked again in quick succession. */
        fun triedRecently(): Boolean {
            val now = clock()
            return refusedAtMs?.let { now - it < REFUSED_WAIT_MS } == true ||
                tookOverAtMs?.let { now - it < TAKE_OVER_WAIT_MS } == true
        }

        fun toLink(): ServerLink? = synchronized(lock) {
            val key = active.entries.firstOrNull { it.value === this }?.key ?: return null
            ServerLink(key, link ?: return null, playback.headers, replaced = link != playerLink)
        }

        fun position() = ServerPlaybackEvent(ServerPlaybackEventType.PROGRESS, lastPositionMs, paused)

        /** Takes the place of [previous] mid-film, and tells the server where the film is. */
        fun carryOn(previous: ActivePlayback) {
            playerLink = previous.playerLink
            totalBytes = previous.totalBytes
            scrobbleCheck = previous.scrobbleCheck
            tookOverAtMs = clock()
            movedSubtitles = subtitlesFrom(previous)
            lastPositionMs = previous.lastPositionMs
            started = true
            paused = previous.paused
            send(ServerPlaybackEventType.PROGRESS, lastPositionMs, paused)
        }

        private fun subtitlesFrom(previous: ActivePlayback): Map<HttpUrl, HttpUrl> {
            val now = playback.subtitles.associate { it.id to it.url.toHttpUrlOrNull() }
            val moved = previous.playback.subtitles.mapNotNull { old ->
                val from = old.url.toHttpUrlOrNull() ?: return@mapNotNull null
                now[old.id]?.let { from to it }
            }.toMap()
            return previous.movedSubtitles.mapNotNull { (from, via) -> moved[via]?.let { from to it } }.toMap() + moved
        }

        fun liveSession(): ServerSession = repository.session(session.connection.id) ?: session

        fun onSnapshot(positionMs: Long, isPlaying: Boolean, isLoading: Boolean) = synchronized(lock) {
            if (!isLoading || positionMs > 0L) lastPositionMs = positionMs
            if (!started) {
                if (isPlaying && !isLoading) {
                    started = true
                    send(ServerPlaybackEventType.START, positionMs, isPaused = false)
                }
                return@synchronized
            }
            if (isLoading) return@synchronized
            val now = clock()
            val elapsed = now - lastReportAtMs
            val expected = lastReportPositionMs + if (paused) 0L else elapsed
            when {
                paused == isPlaying -> {
                    paused = !isPlaying
                    send(if (paused) ServerPlaybackEventType.PAUSE else ServerPlaybackEventType.RESUME, positionMs, paused)
                }
                abs(positionMs - expected) > SEEK_THRESHOLD_MS ||
                    elapsed >= if (isPlaying) PROGRESS_INTERVAL_MS else PAUSED_PROGRESS_INTERVAL_MS -> {
                    send(ServerPlaybackEventType.PROGRESS, positionMs, paused)
                }
            }
        }

        /** A session that never started reports nothing: a stop at 0 would replace the server's resume point. */
        fun stop() {
            val unused = synchronized(lock) {
                val first = !stopSent
                if (first && started) send(ServerPlaybackEventType.STOP, lastPositionMs, isPaused = true)
                stopSent = true
                events.close()
                first && !started
            }
            if (unused) discarding = provider.discard(liveSession(), playback)
        }

        /** Stops and waits until the server has been told, so it no longer counts this stream. */
        suspend fun stopAndWait() {
            stop()
            withTimeoutOrNull(REPORT_TIMEOUT_MS) {
                reporter.join()
                discarding?.join()
            }
        }

        private fun send(type: ServerPlaybackEventType, positionMs: Long, isPaused: Boolean) {
            lastReportAtMs = clock()
            lastReportPositionMs = positionMs
            events.trySend(ServerPlaybackEvent(type, positionMs, isPaused))
        }
    }

    private companion object {
        const val TAG = "ServerPlayback"
        const val PROGRESS_INTERVAL_MS = 10_000L
        const val PAUSED_PROGRESS_INTERVAL_MS = 5 * 60_000L
        const val SEEK_THRESHOLD_MS = 5_000L
        const val REPORT_TIMEOUT_MS = 10_000L
        const val SEGMENTS_TIMEOUT_MS = 3_000L
        const val SEGMENT_CACHE_SIZE = 16
        const val RESUME_TIMEOUT_MS = 1_500L
        const val SCROBBLE_CHECK_TIMEOUT_MS = 3_000L
        const val SCROBBLED_MEMORY = 8
        const val STOPPED_MEMORY = 4
        const val START_OVER_TIMEOUT_MS = 10_000L
        const val REFUSED_WAIT_MS = 5_000L
        const val TAKE_OVER_WAIT_MS = 30_000L
    }
}

/**
 * Where a server title starts: the server's resume point when it is newer than Nuvio's [saved] progress and the
 * item is not played there, otherwise [saved]. [blank] gives the entry to fill when Nuvio has no progress yet.
 */
fun newerServerResume(saved: WatchProgress?, state: ServerUserState?, blank: () -> WatchProgress?): WatchProgress? {
    val lastPlayed = state?.lastPlayedEpochMs
        ?.takeIf { !state.played && state.positionMs > 0L && state.durationMs > 0L }
        ?: return saved
    if (saved != null && saved.lastWatched >= lastPlayed) return saved
    val base = saved ?: blank() ?: return null
    return base.copy(
        position = state.positionMs,
        duration = state.durationMs,
        lastWatched = lastPlayed,
        progressPercent = null,
        source = WatchProgress.SOURCE_LOCAL
    )
}
