package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.os.Debug
import android.util.Log
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

// The native memory tiers are derived from total device RAM and have never been checked against
// what the process actually resides at, which is what the kernel kills on.
@UnstableApi
object PlayerMemoryReporter {

    private const val TAG = "PlayerMemory"
    private const val SECOND_SAMPLE_AFTER_MS = 60_000L
    private const val SAMPLE_INTERVAL_MS = 10 * 60_000L
    private const val FINAL_DELAY_MS = 3_000L
    internal const val THREAD_NAME = "player-memory"

    // The memory map read costs about a second of CPU on small boxes, so it runs at background priority and the
    // closing player and the screen behind it go first.
    internal val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, THREAD_NAME)
            .apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @Volatile
    private var samplerJob: Job? = null

    @Volatile
    private var peakRssMb: Int = 0

    // Read on the main thread by the sampler, since ExoPlayer state is not thread safe.
    @Volatile
    var bufferedAheadProvider: (() -> Long)? = null

    fun snapshot(context: Context, allocStats: String = allocatorStats()): String {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val rssMb = info.totalPss / 1024
        if (rssMb > peakRssMb) peakRssMb = rssMb

        val activityManager =
            context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val system = android.app.ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(system)

        return "rssMb=$rssMb peakMb=$peakRssMb " +
            "javaMb=${info.dalvikPrivateDirty / 1024} nativeMb=${info.nativePrivateDirty / 1024} " +
            "$allocStats arenaPoolMb=${NuvioExoPlayerPerformanceHelper.NATIVE_ARENA_POOL_BYTES / (1024 * 1024)} " +
            "deviceAvailMb=${system.availMem / (1024L * 1024L)} deviceLow=${system.lowMemory}"
    }

    /** Logs [prefix] with a snapshot behind it; the memory map read runs off the caller's thread. */
    fun logWithSnapshot(tag: String, prefix: String, context: Context) {
        val appContext = context.applicationContext
        val allocStats = allocatorStats()
        scope.launch { Log.i(tag, prefix + snapshot(appContext, allocStats)) }
    }

    // Peak is what matters for calibration, and a single reading at playback start misses it.
    fun startSampling(context: Context) {
        if (samplerJob?.isActive == true) return
        peakRssMb = 0
        val appContext = context.applicationContext
        samplerJob = scope.launch {
            var taken = 0
            while (isActive) {
                val aheadMs = withContext(Dispatchers.Main) {
                    runCatching { bufferedAheadProvider?.invoke() }.getOrNull() ?: -1L
                }
                Log.i(TAG, "MEM_SAMPLE: aheadMs=$aheadMs ${snapshot(appContext)}")
                delay(sampleDelayMs(++taken))
            }
        }
    }

    internal fun sampleDelayMs(taken: Int): Long = if (taken <= 1) SECOND_SAMPLE_AFTER_MS else SAMPLE_INTERVAL_MS

    // Held against idle shows whether growth outgrew the native arena pool, which the
    // allocator's own recycling would otherwise hide.
    private fun allocatorStats(): String {
        val allocator = NuvioExoPlayerPerformanceHelper.liveAllocator
            ?: return "allocHeldMb=- allocIdleMb=- allocFootprintMb=-"
        return "allocHeldMb=${allocator.totalBytesAllocated / (1024 * 1024)} " +
            "allocIdleMb=${allocator.availableBytes / (1024 * 1024)} " +
            "allocFootprintMb=${allocator.memoryFootprint / (1024 * 1024)}"
    }

    // The allocator is read here, before the player lets go of it; the memory map read waits until the screen
    // behind the player has settled.
    fun stopSampling(context: Context) {
        samplerJob?.cancel()
        samplerJob = null
        val appContext = context.applicationContext
        val allocStats = allocatorStats()
        scope.launch {
            delay(FINAL_DELAY_MS)
            Log.i(TAG, "MEM_FINAL: ${snapshot(appContext, allocStats)}")
        }
    }
}
