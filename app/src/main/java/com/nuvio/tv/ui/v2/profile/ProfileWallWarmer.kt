package com.nuvio.tv.ui.v2.profile

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import com.nuvio.tv.core.image.ArtworkMemoryCache
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.data.repository.OpenFilesGuard
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphereHost
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Same request as a wall tile, so a wall decoded ahead of a move is a memory cache hit. */
internal fun posterWallRequest(context: Context, url: String, decodeWidth: Int, keyed: Boolean): ImageRequest.Builder =
    ImageRequest.Builder(context).data(url).size(decodeWidth, decodeWidth * 3 / 2).scale(Scale.FILL)
        .apply { if (keyed) diskCacheKey(url) }
        .memoryCachePolicy(CachePolicy.ENABLED).diskCachePolicy(CachePolicy.READ_ONLY)
        .networkCachePolicy(CachePolicy.DISABLED)

internal fun posterWallDecodeWidth(tileWidthPx: Float, limit: Int): Int = (tileWidthPx * 1.2f).toInt().coerceIn(120, limit)

/** Who's watching gets the other profiles' walls ready while it rests, nearest profiles first. */
internal object ProfileWallWarm {
    const val TAG = "ProfileWallWarm"
    const val REST_MS = 1_000L
    const val WALL_TILES = 24
    private const val FREE_MARGIN_MB = 200L
    /** Each warmed tile holds a picture buffer open; stop well short of [OpenFilesGuard.HIGH]. */
    private const val OPEN_FILES_STOP = OpenFilesGuard.HIGH - 150
    private const val BYTES_PER_PIXEL = 4L

    /** Next first, then previous, one step further out each round; small heaps stop at the direct neighbours. */
    fun order(ids: List<Int>, focusedId: Int, lowRam: Boolean, walls: Int): List<Int> {
        val at = ids.indexOf(focusedId)
        if (at < 0 || walls <= 0) return emptyList()
        val reach = if (lowRam) 1 else ids.size
        return buildList {
            for (step in 1..reach) {
                ids.getOrNull(at + step)?.let { add(it) }
                ids.getOrNull(at - step)?.let { add(it) }
            }
        }.distinct().filter { it != focusedId }.take(walls)
    }

    fun wallBytes(decodeWidth: Int): Long =
        WALL_TILES * decodeWidth.toLong() * (decodeWidth * 3 / 2) * BYTES_PER_PIXEL

    /** Walls held ready take at most half the poster cache; nothing when memory or open files are already short. */
    fun walls(posterCacheBytes: Long, decodeWidth: Int, memoryTight: Boolean, openFiles: Int = 0): Int {
        if (memoryTight || openFiles >= OPEN_FILES_STOP || decodeWidth <= 0 || posterCacheBytes <= 0) return 0
        return (posterCacheBytes / 2 / wallBytes(decodeWidth)).toInt()
    }

    fun memoryTight(lowMemory: Boolean, availMb: Long, thresholdMb: Long): Boolean =
        lowMemory || availMb - thresholdMb < FREE_MARGIN_MB

    /** When the focused wall finished drawing its tiles, or null while it is still loading or swapping. */
    fun wallSettledAt(settled: WallSettled?, focusedId: Int, swapping: Boolean): Long? =
        settled?.takeIf { it.profileId == focusedId && !swapping }?.at

    /** How long until the page counts as resting: [REST_MS] after the focused wall settled and after the last key. */
    fun restWait(now: Long, lastKeyAt: Long?, settledAt: Long): Long =
        maxOf(settledAt + REST_MS - now, if (lastKeyAt == null) 0L else lastKeyAt + REST_MS - now)

    /** Runs [block] until it finishes or a key comes; null when a key stopped it. */
    suspend fun <T> untilKey(clock: StateFlow<Long>?, block: suspend () -> T): T? = coroutineScope {
        val startedAt = clock?.value
        val work = async { block() }
        val watch = clock?.let { launch { it.first { at -> at != startedAt }; work.cancel() } }
        try {
            work.await()
        } catch (e: CancellationException) {
            if (!isActive) throw e
            null
        } finally {
            watch?.cancel()
        }
    }

    internal val dispatcher by lazy {
        ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "picker-wall-warm")
        }.asCoroutineDispatcher()
    }
}

internal data class WallSettled(val profileId: Int, val at: Long)

@Composable
internal fun ProfileWallWarmer(profileIds: List<Int>, focusedId: Int?, decodeWidth: State<Int>,
    snapshots: MutableMap<Int, List<String>>, settled: State<WallSettled?>, swapping: State<Boolean>?) {
    if (focusedId == null || profileIds.size < 2) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = LocalAtmosphereHost.current?.lastInteractionAt
    val lists = remember(snapshots) { HashMap<Int, List<String>>() }
    LaunchedEffect(profileIds, focusedId, snapshots, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val width = snapshotFlow { decodeWidth.value }.first { it > 0 }
            while (true) {
                val settledAt = snapshotFlow {
                    ProfileWallWarm.wallSettledAt(settled.value, focusedId, swapping?.value == true)
                }.first { it != null }!!
                while (true) {
                    val wait = ProfileWallWarm.restWait(SystemClock.elapsedRealtime(), clock?.value, settledAt)
                    if (wait <= 0) break
                    delay(wait)
                }
                val plan = withContext(Dispatchers.IO) { warmPlan(context, profileIds, focusedId, width) }
                val next = plan.firstOrNull { it !in snapshots } ?: break
                val started = SystemClock.elapsedRealtime()
                val warmed = ProfileWallWarm.untilKey(clock) {
                    val posters = lists[next] ?: withContext(Dispatchers.IO) { readProfilePosters(context, next) }
                        .also { lists[next] = it }
                    posters to warmWall(context, posters, width)
                } ?: continue
                snapshots[next] = warmed.first
                Log.i(ProfileWallWarm.TAG, "warmed profile=$next posters=${warmed.first.size} decoded=${warmed.second} " +
                    "ms=${SystemClock.elapsedRealtime() - started} width=$width plan=${plan.size}")
            }
        }
    }
}

private fun warmPlan(context: Context, profileIds: List<Int>, focusedId: Int, width: Int): List<Int> {
    val free = BufferSizing.read(context)
    val tight = free != null && ProfileWallWarm.memoryTight(free.lowMemory, free.availMb, free.thresholdMb)
    val cache = context.imageLoader.memoryCache
    val posterCache = (cache as? ArtworkMemoryCache)?.posterMaxSize ?: cache?.maxSize ?: 0L
    val openFiles = OpenFilesGuard.count()
    val walls = ProfileWallWarm.walls(posterCache, width, tight, openFiles)
    if (walls == 0) Log.i(ProfileWallWarm.TAG,
        "nothing warmed: tight=$tight openFiles=$openFiles cacheMb=${posterCache shr 20} width=$width")
    return ProfileWallWarm.order(profileIds, focusedId, MemoryBudget.isLowRamTier, walls)
}

private suspend fun warmWall(context: Context, posters: List<String>, width: Int): Int {
    var decoded = 0
    for (url in posters.take(ProfileWallWarm.WALL_TILES)) {
        val request = posterWallRequest(context, url, width, keyed = true)
            .fetcherCoroutineContext(ProfileWallWarm.dispatcher)
            .decoderCoroutineContext(ProfileWallWarm.dispatcher)
            .build()
        if (context.imageLoader.execute(request) is SuccessResult) decoded++
    }
    return decoded
}
