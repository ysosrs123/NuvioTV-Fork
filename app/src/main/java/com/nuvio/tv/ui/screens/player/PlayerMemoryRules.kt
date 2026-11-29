package com.nuvio.tv.ui.screens.player

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.nuvio.tv.core.player.BufferMemoryKeeper
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.MemoryPressure
import com.nuvio.tv.core.player.SpeedupWarningHold
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Where the player's memory rules meet the speed-up pieces: the warning hold and the pieces left with no player. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object PlayerMemoryRules {
    private const val TAG = "PlayerMemoryRules"
    /** Just past the 45 s after which no open takes a retained session over. */
    const val STALE_CHECK_MS = 50_000L

    private val worker by lazy {
        ScheduledThreadPoolExecutor(1) { r -> Thread(r, "player-memory-rules").apply { isDaemon = true } }
    }

    @Volatile private var hold: SpeedupWarningHold? = null
    /** A player is sampling the speed-up: warnings on Home or between films start no hold. */
    @Volatile private var playerAlive = false

    private fun holdFor(context: Context): SpeedupWarningHold = hold ?: synchronized(this) {
        hold ?: run {
            val app = context.applicationContext
            val ram = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(app)
            val created = SpeedupWarningHold(
                smallBox = ram > 0L && BufferSizing.isSmallBox(ram),
                fireOs = android.os.Build.MANUFACTURER.orEmpty().trim().equals("Amazon", ignoreCase = true),
                inFront = { playerAlive && MemoryPressure.inFront },
                release = { worker.execute { runCatching { ParallelRangeDataSource.freeIdlePieces() } } },
                releaseAhead = { worker.execute { runCatching { ParallelRangeDataSource.freePiecesPastNext() } } },
                stands = {
                    val free = BufferSizing.read(app)
                    val swap = com.nuvio.tv.core.player.thumbnail.MemoryGovernor.readMeminfo()
                        ?.takeIf { it.swapTotalMb > 0L }?.swapFreeMb ?: -1L
                    free != null && BufferMemoryKeeper.warningStands(free, swap)
                },
            )
            MemoryPressure.register(app)
            MemoryPressure.addListener(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) { level ->
                if (created.onTrimMemory(level)) Log.i(TAG, "MEMORY: warning trim:$level holds the speed-up down")
            }
            ParallelRangeDataSource.keepNoIdleBuffers = { created.active }
            hold = created
            created
        }
    }

    /** The room the read-ahead may count on; none on a small box for a while after a strong warning that stands. */
    fun readAheadRoom(context: Context, nowMs: Long, roomBytes: Long): Long {
        playerAlive = true
        return readAheadRoomFor(holdFor(context), roomBytes, nowMs)
    }

    /** Only the read-ahead goes through the hold; the downloads and a film's start plan keep the box's own room. */
    fun readAheadRoomFor(hold: SpeedupWarningHold, roomBytes: Long, nowMs: Long): Long = hold.room(roomBytes, nowMs)

    /** The player was let go: pieces kept for a rebuild of the same film go once no rebuild can use them. */
    fun onPlayerGone() {
        playerAlive = false
        hold?.end()
        runCatching {
            worker.schedule({
                runCatching {
                    if (ParallelRangeDataSource.releaseStaleRetainedSession()) {
                        Log.i(TAG, "MEMORY: speed-up pieces let go, no player took them over")
                    }
                }
            }, STALE_CHECK_MS, TimeUnit.MILLISECONDS)
        }
    }
}
