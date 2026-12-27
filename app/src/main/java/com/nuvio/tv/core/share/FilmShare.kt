package com.nuvio.tv.core.share

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.player.thumbnail.ConnectionLedger
import com.nuvio.tv.core.player.thumbnail.Refusal
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.runtime.WorkAfterLeaving
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call

data class FilmShareLink(val film: SharedFilm, val pageUrl: String, val shortAddress: String, val use: StateFlow<ShareUse>) {
    override fun toString() = "FilmShareLink(withheld)"
}

/** The open player as the share sees it. [ask] is called off the main thread and throws when there is no answer in time. */
class SharePlayer(internal val profileId: Int, ask: () -> NowPlaying?) {
    /** Null once the player has left, so nothing keeps it in memory. */
    @Volatile internal var ask: (() -> NowPlaying?)? = ask
        private set

    internal fun leave() { ask = null }
}

/** Starts and ends the one film that is shared. It goes on without the player, except for a film inside the box. */
@Singleton
class FilmShare internal constructor(
    private val profiles: ProfileManager,
    private val accounts: AuthManager,
    private val limits: RatingLimitGate,
    private val box: Box,
) {
    /** What the share needs from the box it runs on. [stayAwake] is called for every share, also one taken up again. */
    internal class Box(
        val address: () -> String?,
        val stayAwake: () -> Unit,
        val now: () -> Long = SystemClock::elapsedRealtime,
        val onHomeNetwork: (String?) -> Boolean = HomeNetwork::isHomeAddress,
    )

    @Inject constructor(
        @ApplicationContext context: Context,
        profiles: ProfileManager,
        accounts: AuthManager,
        limits: RatingLimitGate,
    ) : this(profiles, accounts, limits, Box({ HomeNetwork.address(context) }, { startService(context) }))

    private class Running(val server: FilmShareServer, val film: FollowedFilm, val host: String, val watch: Job, var player: SharePlayer)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running: Running? = null
    private var lastServer: FilmShareServer? = null
    private val current = MutableStateFlow<FilmShareLink?>(null)
    val share: StateFlow<FilmShareLink?> = current.asStateFlow()

    /** The share for [film], the running one if it is the same file. Null without a home network or a free port. */
    suspend fun start(film: SharedFilm, playing: NowPlaying, look: FilmShareLook, player: SharePlayer): FilmShareLink? =
        withContext(Dispatchers.IO) { begin(film, playing, look, player) }

    fun stop() {
        val server = running?.server ?: return
        scope.launch { server.end(FilmShareServer.End.STOPPED) }
    }

    /** [player] may be on another film now. */
    fun playerMoved(player: SharePlayer) {
        scope.launch { ofPlayer(player)?.server?.recheckFilm() }
    }

    fun playerLeft(player: SharePlayer, playing: NowPlaying?) {
        player.leave()
        scope.launch {
            ofPlayer(player)?.let {
                it.film.leave(playing)
                it.server.recheckFilm()
            }
        }
    }

    internal fun readWithin(millis: Long): Boolean = running?.server?.readWithin(millis) == true

    @Synchronized private fun ofPlayer(player: SharePlayer): Running? = running?.takeIf { it.player === player }

    @Synchronized private fun begin(film: SharedFilm, playing: NowPlaying, look: FilmShareLook, player: SharePlayer): FilmShareLink? {
        val ask = player.ask ?: return null
        val host = box.address() ?: return null
        val limit = limits.limitFor(player.profileId)
        val needed = FilmShareServer.neededMillis(film.durationMillis, film.startSeconds)
        running?.takeIf {
            it.host == host && it.player.profileId == player.profileId && it.film.isOn(playing) && it.server.check() &&
                (it.server.lastsFor(needed) || it.server.inUse())
        }?.let {
            if (!it.server.lastsFor(needed)) it.server.lastAtLeast(FilmShareServer.lifeMillis(needed, limit != null))
            it.player = player
            it.film.follow(ask)
            it.server.show(film, look)
            box.stayAwake()
            return publish(film, it.server)
        }
        lastServer?.stop()
        lastServer = null
        val followed = FollowedFilm(playing, film.insideBox, ask)
        val server = FilmShareServer.start(
            host, film, look, followed, SourceOrigin(), FilmShareServer.lifeMillis(film.durationMillis, limit != null),
            now = box.now, log = { Log.i(TAG, it) }, onHomeNetwork = box.onHomeNetwork
        ) ?: return null
        val pick = profiles.profileSelectionRevision.value
        val watch = scope.launch {
            shareOwnerGone(
                player.profileId, pick, limit, profiles.profileSelectionRevision, profiles.activeProfileId,
                profiles.profiles.map { list -> list.map { it.id }.toSet() }, accounts.authState, limits.limits.map { it[player.profileId] },
                profiles.activeProfileUnpicked
            )
            server.end(FilmShareServer.End.OWNER)
        }
        running = Running(server, followed, host, watch, player)
        lastServer = server
        WorkAfterLeaving.begins(server)
        server.onEnd = { ended(server) }
        if (server.ended) {
            ended(server)
            return null
        }
        return publish(film, server).also { box.stayAwake() }
    }

    private fun publish(film: SharedFilm, server: FilmShareServer): FilmShareLink =
        FilmShareLink(film, server.pageUrl, server.shortAddress, server.use).also { current.value = it }

    @Synchronized private fun ended(server: FilmShareServer) {
        WorkAfterLeaving.ends(server)
        val share = running?.takeIf { it.server === server } ?: return
        running = null
        current.value = null
        share.watch.cancel()
    }

    /** Reads the film the way the player does and counts it with the player's connections. One client per address. */
    private class SourceOrigin : ShareOrigin {
        private var made: Pair<ShareSource, Call.Factory>? = null

        @Synchronized override fun client(source: ShareSource): Call.Factory =
            made?.takeIf { it.first == source }?.second
                ?: PlayerPlaybackNetworking.sharedFilmClientFor(source.url, source.headers).also { made = source to it }

        override fun slot(url: String): ShareSlot? = ConnectionLedger.app.shared(url)?.let { slot ->
            object : ShareSlot {
                override fun moveTo(url: String) = slot.moveTo(url)
                override fun refused() = slot.refused(Refusal.TOO_MANY)
                override fun close() = slot.close()
            }
        }
    }

    companion object {
        private const val TAG = "FilmShare"

        private fun startService(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, FilmShareService.intent(context)) }
                .onFailure { Log.w(TAG, "no service for the share: ${it.javaClass.simpleName}") }
        }

        fun of(context: Context): FilmShare =
            EntryPointAccessors.fromApplication(context.applicationContext, FilmShareEntryPoint::class.java).filmShare()
    }
}

/**
 * Returns once the share no longer belongs to who started it: a profile was picked (the same one counts too) or has to
 * be picked again, the profile is gone, its rating limit changed, or the account signed out or changed.
 */
internal suspend fun shareOwnerGone(
    profileId: Int,
    pick: Long,
    limit: RatingLimit?,
    picks: Flow<Long>,
    active: Flow<Int>,
    listed: Flow<Set<Int>>,
    account: Flow<AuthState>,
    limits: Flow<RatingLimit?>,
    unpicked: Flow<Boolean>,
) {
    var user: String? = null
    val otherAccount = account.map { state ->
        when (state) {
            is AuthState.FullAccount -> (user ?: state.userId.also { user = it }) != state.userId
            AuthState.SignedOut -> user != null
            AuthState.Loading -> false
        }
    }
    val picked = combine(picks, unpicked) { nowPick, again -> nowPick != pick || again }
    combine(picked, active, listed, otherAccount, limits) { newPick, nowActive, ids, other, nowLimit ->
        newPick || nowActive != profileId || profileId !in ids || other || nowLimit != limit
    }.first { it }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface FilmShareEntryPoint {
    fun filmShare(): FilmShare
}
