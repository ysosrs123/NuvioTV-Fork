package com.nuvio.tv.core.tracking

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.trakt.traktAccount
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A "watched" a tracker did not take when the film or episode ended, kept on the box until it can be sent. */
@androidx.annotation.Keep
data class PendingTrackerMark(
    val profileId: Int,
    val provider: String,
    val media: TrackingMediaReference,
    val watchedAtEpochMs: Long,
    val attempts: Int = 0,
    /** Whose sign-in it was meant for, when the tracker names one. */
    val account: String? = null,
    /** It had to wait for a new sign-in, which can take the viewer longer than a tracker's bad day. */
    val held: Boolean = false
)

/** Where the waiting marks are kept between starts. */
interface PendingTrackerMarkStore {
    fun read(): List<PendingTrackerMark>
    fun write(marks: List<PendingTrackerMark>)
}

/**
 * The end of a film or an episode reaches a tracker as a stop. When that stop fails (no network, the tracker busy or
 * down) nothing ever repaired it, so the tracker never learnt it was watched. Such a stop is kept here and sent again
 * later as a plain "watched" for that tracker only, with the time it was really watched.
 */
class TrackerMarkRetryCore(
    private val store: PendingTrackerMarkStore,
    private val writer: (TrackingProviderId) -> TrackingHistoryWriter?,
    private val isConnected: suspend (TrackingProviderId) -> Boolean,
    private val activeProfileId: () -> Int?,
    private val nowMs: () -> Long,
    /** The account signed in for a profile, or null when it is not known. [ended] also names one whose sign-in just ended. */
    private val account: suspend (id: TrackingProviderId, profileId: Int, ended: Boolean) -> String? = { _, _, _ -> null }
) {
    private val lock = Mutex()

    suspend fun noteFailedStops(
        profileId: Int,
        event: TrackingScrobbleEvent,
        failures: List<TrackingScrobbleFailure>,
        delivered: Set<TrackingProviderId> = emptySet()
    ) {
        if (!endsPlayback(event)) return
        if (TrackingHistoryItem(event.media).isWholeSeriesMark) return
        val now = nowMs()
        val accounts = failures.associate { it.providerId to account(it.providerId, profileId, true) }
        lock.withLock {
            val before = store.read()
            val kept = before.toMutableList()
            // A later end of the same item that a tracker did take makes the mark kept for it unnecessary.
            val deliveredIds = delivered.mapTo(hashSetOf()) { it.storageId }
            kept.removeAll { it.profileId == profileId && it.provider in deliveredIds && it.media.stableKey == event.media.stableKey }
            failures.forEach { failure ->
                val provider = failure.providerId.storageId
                kept.removeAll { it.profileId == profileId && it.provider == provider && it.media.stableKey == event.media.stableKey }
                kept += PendingTrackerMark(profileId, provider, event.media, now, account = accounts[failure.providerId])
            }
            if (kept != before) store.write(kept.takeLast(MAX_KEPT))
        }
    }

    fun waiting(): Int = store.read().size

    /** Sends what waits for the profile in use. Returns how many marks were delivered. */
    suspend fun retry(): Int = lock.withLock {
        val profileId = activeProfileId() ?: return@withLock 0
        val now = nowMs()
        var delivered = 0
        val left = mutableListOf<PendingTrackerMark>()
        for (mark in store.read()) {
            if (now - mark.watchedAtEpochMs > (if (mark.held) MAX_HELD_AGE_MS else MAX_AGE_MS) || mark.attempts >= MAX_ATTEMPTS) continue
            val id = TrackingProviderId.fromStorage(mark.provider) ?: continue
            val target = writer(id) ?: continue
            if (mark.profileId != profileId) {
                left += mark
                continue
            }
            if (!isConnected(id)) {
                left += mark.copy(held = true)
                continue
            }
            if (mark.account != null) {
                val signedIn = account(id, profileId, false)
                if (signedIn == null) left += mark.copy(held = true)
                if (signedIn != mark.account) continue
            }
            try {
                target.addToHistory(mark.profileId, listOf(TrackingHistoryItem(mark.media, mark.watchedAtEpochMs)))
                delivered++
            } catch (error: CancellationException) {
                left += mark
                throw error
            } catch (error: Throwable) {
                Log.w(TAG, "${mark.provider} watched mark still not taken (${mark.attempts + 1})", error)
                left += mark.copy(attempts = mark.attempts + 1)
            }
        }
        store.write(left)
        if (delivered > 0) Log.i(TAG, "sent $delivered watched mark(s) a tracker missed earlier")
        delivered
    }

    companion object {
        private const val TAG = "TrackerMarkRetry"
        const val MAX_KEPT = 50
        const val MAX_ATTEMPTS = 8
        const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000
        const val MAX_HELD_AGE_MS = 90L * 24 * 60 * 60 * 1000

        /** The stop that ends a viewing: past the completion bar, or past the credits when they are known. */
        fun endsPlayback(event: TrackingScrobbleEvent): Boolean =
            !event.sessionless && (
                event.progressPercent >= TRACKING_COMPLETION_BAR_PERCENT ||
                    event.contentEndPercent?.let { event.progressPercent >= it } == true
                )
    }
}

@Singleton
class TrackerMarkRetry @Inject constructor(
    @ApplicationContext context: Context,
    historyWriters: TrackingHistoryWriterRegistry,
    providers: TrackingProviderRegistry,
    private val profileManager: ProfileManager,
    private val traktAuth: dagger.Lazy<TraktAuthDataStore>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var retryJob: Job? = null
    private val core = TrackerMarkRetryCore(
        store = PrefsPendingTrackerMarkStore(context),
        writer = historyWriters::writer,
        isConnected = { id ->
            providers.isAuthenticated(id) && (id != TrackingProviderId.TRAKT || traktAuth.get().takesMarks())
        },
        activeProfileId = { profileManager.activeProfileId.value },
        nowMs = System::currentTimeMillis,
        account = { id, profileId, ended ->
            if (id == TrackingProviderId.TRAKT) traktAuth.get().markAccount(profileId, ended) else null
        }
    )

    /** Called after every stop: a failed one is kept, a delivered one shows the trackers answer again. */
    fun noteStop(event: TrackingScrobbleEvent, failures: List<TrackingScrobbleFailure>, delivered: Set<TrackingProviderId>) {
        val profileId = profileManager.activeProfileId.value
        scope.launch {
            core.noteFailedStops(profileId, event, failures, delivered)
            if (failures.isNotEmpty() || core.waiting() > 0) retrySoon()
        }
    }

    /** Tries again in a few steps: one bad minute on the tracker's side should not cost the mark. */
    fun retrySoon() {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            if (core.waiting() == 0) return@launch
            for (waitMs in RETRY_STEPS_MS) {
                delay(waitMs)
                runCatching { core.retry() }
                if (core.waiting() == 0) break
            }
        }
    }

    private companion object {
        val RETRY_STEPS_MS = longArrayOf(60_000L, 5 * 60_000L, 30 * 60_000L)
    }
}

internal suspend fun TraktAuthDataStore.takesMarks(): Boolean = !getCurrentState().appRefused

internal suspend fun TraktAuthDataStore.markAccount(profileId: Int, ended: Boolean): String? =
    getCurrentState(profileId).let { it.traktAccount ?: it.endedAccount.takeIf { ended } }

private class PrefsPendingTrackerMarkStore(context: Context) : PendingTrackerMarkStore {
    private val prefs = context.getSharedPreferences("tracker_mark_retry", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val type = object : TypeToken<List<PendingTrackerMark>>() {}.type

    override fun read(): List<PendingTrackerMark> = runCatching {
        prefs.getString(KEY, null)?.let { gson.fromJson<List<PendingTrackerMark>>(it, type) }
    }.getOrNull().orEmpty().filter { it.provider.isNotBlank() }

    override fun write(marks: List<PendingTrackerMark>) {
        prefs.edit().apply { if (marks.isEmpty()) remove(KEY) else putString(KEY, gson.toJson(marks)) }.apply()
    }

    companion object {
        private const val KEY = "marks"
    }
}
