package com.nuvio.tv.data.trakt

import android.util.Log
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.player.ScreensaverController
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

const val TRAKT_FOREGROUND_REFRESH_INTERVAL_MS = 5 * 60_000L

/**
 * Asks Trakt for changes made elsewhere while Arc stays on screen, every five minutes counted from the last check
 * of any kind, and not while something plays or the player is open. Run it only while the app is visible.
 */
@Singleton
class TraktForegroundRefresh internal constructor(
    private val syncRepository: TraktSyncRepository,
    private val playbackActive: StateFlow<Boolean>,
    private val nowEpochMs: () -> Long
) {
    @Inject
    constructor(syncRepository: TraktSyncRepository, screensaver: ScreensaverController) :
        this(syncRepository, screensaver.playbackActive, System::currentTimeMillis)

    suspend fun runWhileVisible(): Nothing {
        var missed = 0
        while (true) {
            delay(traktForegroundCheckDelayMs(lastChecked(), nowEpochMs()))
            if (playbackActive.value || PlayerSessionTracker.isOpenNow) {
                playbackActive.first { !it }
                PlayerSessionTracker.awaitClosed()
                continue
            }
            if (traktForegroundCheckDelayMs(lastChecked(), nowEpochMs()) > 0L) continue
            val before = lastChecked()
            try {
                syncRepository.refresh(TrackingRefreshIntent.AUTOMATIC)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("TraktForegroundRefresh", "Trakt check failed", error)
            }
            if (lastChecked() == before) {
                delay(traktForegroundRetryDelayMs(missed))
                missed += 1
            } else {
                missed = 0
            }
        }
    }

    private fun lastChecked(): Long? = syncRepository.state.value.snapshot.lastCheckedAtEpochMs
}

/** After checks that did not go through: 1, 2, 4, then 5 minutes, so a Trakt outage is not asked every minute. */
internal fun traktForegroundRetryDelayMs(missedChecks: Int): Long =
    (TRAKT_ERROR_RETRY_INTERVAL_MS shl missedChecks.coerceIn(0, 3)).coerceAtMost(TRAKT_FOREGROUND_REFRESH_INTERVAL_MS)

/** Time until five minutes after the last check; a full interval when there has been none yet. */
internal fun traktForegroundCheckDelayMs(lastCheckedAtEpochMs: Long?, nowEpochMs: Long): Long {
    val lastChecked = lastCheckedAtEpochMs ?: return TRAKT_FOREGROUND_REFRESH_INTERVAL_MS
    return (lastChecked + TRAKT_FOREGROUND_REFRESH_INTERVAL_MS - nowEpochMs)
        .coerceIn(0L, TRAKT_FOREGROUND_REFRESH_INTERVAL_MS)
}
