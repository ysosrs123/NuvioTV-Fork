package com.nuvio.tv.core.tracking

import com.nuvio.tv.core.player.AfterPlayer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope

data class TrackingProgressRefreshFailure(
    val providerId: TrackingProviderId,
    val cause: Throwable
)

@Singleton
class TrackingProgressRefreshCoordinator @Inject constructor(
    private val providers: TrackingProgressProviderRegistry
) {
    private val afterPlayer = AfterPlayer(CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
        refreshConnected(TrackingRefreshIntent.AUTOMATIC, oneAtATime = true)
    }

    /**
     * [refreshConnected] for the timed refreshes nobody waits for: an automatic one that comes due while the player is
     * open runs once after it has closed.
     */
    suspend fun refreshWhenPlayerClosed(intent: TrackingRefreshIntent, oneAtATime: Boolean = false) {
        if (intent == TrackingRefreshIntent.AUTOMATIC && afterPlayer.holds()) return
        refreshConnected(intent, oneAtATime)
    }

    /** [oneAtATime] runs the trackers one after another, for refreshes nobody is waiting on. */
    suspend fun refreshConnected(
        intent: TrackingRefreshIntent,
        oneAtATime: Boolean = false
    ): List<TrackingProgressRefreshFailure> =
        supervisorScope {
            val connected = providers.providers().filter { provider -> provider.isAuthenticated.first() }
            suspend fun refresh(provider: TrackingProgressProvider): TrackingProgressRefreshFailure? =
                try {
                    provider.refresh(intent)
                    null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    TrackingProgressRefreshFailure(provider.providerId, error)
                }
            if (oneAtATime) {
                connected.mapNotNull { refresh(it) }
            } else {
                connected.map { provider -> async { refresh(provider) } }.mapNotNull { operation -> operation.await() }
            }
        }
}
