package com.nuvio.tv.core.player

import android.app.Activity
import com.nuvio.tv.core.logging.redactedUrlForLog
import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.media3.common.MimeTypes
import io.github.anilbeesetti.nextlib.mediainfo.MediaInfo
import io.github.anilbeesetti.nextlib.mediainfo.MediaInfoBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Auto frame rate matching utility.
 * Switches the display refresh rate to match the video frame rate for judder-free playback.
 */
object FrameRateUtils {
    /** Follows the "Allow 25 and 30 Hz" setting: 25 and 30 fps keep their own rate instead of 50 and 60 Hz. */
    @Volatile var allowLowRates: Boolean = false

    private const val TAG = "FrameRateUtils"
    private const val SWITCH_TIMEOUT_MS = 4000L
    private const val REFRESH_MATCH_MIN_TOLERANCE_HZ = 0.08f
    private const val NTSC_FILM_FPS = 24000f / 1001f
    private const val CINEMA_24_FPS = 24f
    private const val MIN_VALID_VIDEO_FPS = 10f
    private const val MAX_VALID_VIDEO_FPS = 120f
    private val NEXTLIB_HTTP_SCHEMES = setOf("http", "https")
    private val LIVE_STREAM_EXTENSIONS = listOf(".mpd", ".ism/manifest")
    private const val MKV_EXTENSION = ".mkv"
    private const val HLS_PLAYLIST_MAX_BYTES = 4L * 1024 * 1024
    // fMP4 segments go through MediaExtractor timestamp sampling which needs ~50+ samples;
    // at ~16 Mbps that is ~4s of video, so 2.5MB was not enough for high-bitrate streams.
    private const val HLS_SEGMENT_PROBE_MAX_BYTES = 8L * 1024 * 1024
    private const val HLS_INIT_SEGMENT_MAX_BYTES = 1024L * 1024
    private const val HLS_MAX_SEGMENTS_TO_PROBE = 3
    private const val HLS_TS_CHUNK_BYTES = 512L * 1024
    private const val HLS_STREAM_BUFFER_BYTES = 64 * 1024
    private const val HLS_TS_PES_TARGET_SAMPLES = 64
    private const val HLS_PROBE_PREFIX_FALLBACK_MAX_BYTES = 32L * 1024 * 1024
    private const val HLS_MIN_PES_SAMPLES = 40
    private const val HLS_MAX_PES_SAMPLES = 400
    private const val TS_PACKET_SIZE = 188
    private const val TS_SYNC_BYTE = 0x47
    private const val SWITCH_POLL_INTERVAL_MS = 60L
    private const val SWITCH_REQUIRED_STABLE_POLLS = 2
    /** Below this the reported rate is not real content; never switch the panel for it. */
    private const val MIN_AFR_SWITCH_FPS = 20f
    private const val RESOLUTION_MATCH_MIN_SHORT_SIDE = 720
    private const val RESOLUTION_FIT_SLACK = 1.02f
    private const val OTHER_SIZE_SHAPE_SLACK = 0.02f
    private const val HDR_TYPE_DOLBY_VISION = 1
    private const val HDR_TYPE_HDR10 = 2
    private const val HDR_TYPE_HLG = 3
    private const val SINGLE_RATE_TEST_PROPERTY = "debug.arc.afr.singlerate"
    private val CLEAN_REFRESH_MULTIPLES = listOf(3f, 4f, 5f, 6f)
    private const val REFRESH_ERROR_SLACK = 0.0001f
    private const val TIMESTAMP_REORDER_MARGIN = 16

    data class DisplayModeSwitchResult(
        val appliedMode: Display.Mode
    )

    private var originalMode: DisplayModeSpec? = null

    /** The mode Arc last asked for the film on screen; null when nothing was asked or the original mode is back. */
    @Volatile var lastRequest: AfrRequest? = null
        private set

    private const val FRAME_RATE_CACHE_SIZE = 64
    private val frameRateCache = object : LinkedHashMap<String, FrameRateDetection>(FRAME_RATE_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FrameRateDetection>?): Boolean {
            return size > FRAME_RATE_CACHE_SIZE
        }
    }

    // Disk persistence for the fps cache, so a cold start can switch the
    // display mode before prepare instead of mid-prepare.
    //  - Inert until initFrameRateCachePersistence is called (unit tests
    //    never call it).
    //  - Only SHA-256(key) is written; keys can embed header tokens.
    //  - Entries expire after 30 days: a stale entry cannot be corrected
    //    within a play.
    //  - Writes are debounced 2 s onto one daemon thread, temp file + rename.
    private const val PERSIST_CAP = 256
    private const val PERSIST_TTL_MS = 30L * 24 * 60 * 60 * 1000
    private const val PERSIST_FLUSH_DELAY_MS = 2000L
    private const val PERSIST_FILE_NAME = "afr_fps_cache_v1.txt"

    private class PersistedDetection(
        val detection: FrameRateDetection,
        val storedAtMs: Long
    )

    @Volatile private var persistFile: java.io.File? = null
    private val persistFlushPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val persistExecutor: java.util.concurrent.ScheduledExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "AfrCachePersist").apply { isDaemon = true }
        }
    }

    // SHA-256(cache key) -> detection + store time. Guarded by the
    // frameRateCache lock so reader promotion, writer insertion and flush
    // snapshots cannot interleave.
    private val persistedCache = object : LinkedHashMap<String, PersistedDetection>(PERSIST_CAP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PersistedDetection>?): Boolean {
            return size > PERSIST_CAP
        }
    }

    /** Idempotent; call once from Application.onCreate. Loads off-thread. */
    fun initFrameRateCachePersistence(context: android.content.Context) {
        if (persistFile != null) return
        val file = java.io.File(context.filesDir, PERSIST_FILE_NAME)
        persistFile = file
        persistExecutor.execute { loadPersistedCache(file) }
    }

    private fun hashKey(key: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(key.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) sb.append('0')
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    private fun loadPersistedCache(file: java.io.File) {
        val now = System.currentTimeMillis()
        val loaded = ArrayList<Pair<String, PersistedDetection>>()
        try {
            if (!file.exists()) return
            file.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val (hash, storedAt, detection) = parsePersistedLine(line) ?: return@forEach
                    if (now - storedAt > PERSIST_TTL_MS) return@forEach
                    loaded.add(hash to PersistedDetection(detection, storedAt))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "AFR fps cache load failed (starting empty): ${e.message}")
            return
        }
        if (loaded.isEmpty()) return
        synchronized(frameRateCache) {
            loaded.forEach { (hash, entry) ->
                if (!persistedCache.containsKey(hash)) persistedCache[hash] = entry
            }
        }
        Log.i(TAG, "AFR fps cache hydrated: ${loaded.size} persisted detection(s)")
    }

    /**
     * One cache line; the interlaced mark is a 7th field and the film's dynamic range an 8th, each written only
     * when known. Older builds skip an 8-field line.
     */
    internal fun persistedLine(hash: String, storedAtMs: Long, detection: FrameRateDetection): String = buildString {
        append(hash).append('|')
        append(storedAtMs).append('|')
        append(detection.raw).append('|')
        append(detection.snapped).append('|')
        append(detection.videoWidth?.toString() ?: "").append('|')
        append(detection.videoHeight?.toString() ?: "")
        val range = detection.dynamicRange
        if (detection.interlaced || range != FilmDynamicRange.UNKNOWN) append(if (detection.interlaced) "|i" else "|")
        if (range != FilmDynamicRange.UNKNOWN) append('|').append(range.name)
    }

    internal fun parsePersistedLine(line: String): Triple<String, Long, FrameRateDetection>? {
        val parts = line.split('|')
        if (parts.size !in 6..8) return null
        val storedAt = parts[1].toLongOrNull() ?: return null
        val raw = parts[2].toFloatOrNull() ?: return null
        val snapped = parts[3].toFloatOrNull() ?: return null
        val detection = FrameRateDetection(
            raw = raw,
            snapped = snapped,
            videoWidth = parts[4].toIntOrNull(),
            videoHeight = parts[5].toIntOrNull(),
            interlaced = parts.getOrNull(6) == "i",
            dynamicRange = parts.getOrNull(7)
                ?.let { name -> FilmDynamicRange.entries.firstOrNull { it.name == name } }
                ?: FilmDynamicRange.UNKNOWN
        )
        return Triple(parts[0], storedAt, detection)
    }

    private fun schedulePersistFlush() {
        if (persistFile == null) return
        if (!persistFlushPending.compareAndSet(false, true)) return
        persistExecutor.schedule({
            persistFlushPending.set(false)
            flushPersistedCache()
        }, PERSIST_FLUSH_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun flushPersistedCache() {
        val file = persistFile ?: return
        val snapshot: List<Pair<String, PersistedDetection>> = synchronized(frameRateCache) {
            persistedCache.entries.map { it.key to it.value }
        }
        try {
            val tmp = java.io.File(file.parentFile, file.name + ".tmp")
            tmp.bufferedWriter().use { w ->
                snapshot.forEach { (hash, e) ->
                    w.append(persistedLine(hash, e.storedAtMs, e.detection))
                    w.newLine()
                }
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.w(TAG, "AFR fps cache flush failed: ${e.message}")
        }
    }

    private fun sanitizeHeaders(headers: Map<String, String>?): Map<String, String> {
        val raw = headers ?: return emptyMap()
        if (raw.isEmpty()) return emptyMap()
        val sanitized = LinkedHashMap<String, String>(raw.size)
        raw.forEach { (key, value) ->
            val k = key.trim()
            val v = value.trim()
            if (k.isNotEmpty() && v.isNotEmpty() && !k.equals("Range", ignoreCase = true)) {
                sanitized[k] = v
            }
        }
        return sanitized
    }

    /**
     * Headers used for NextLib bypass decision and NextLib probe invocation.
     * Range is stripped because it is never meaningful for frame-rate probing.
     */
    internal fun streamHeadersForAfrProbe(headers: Map<String, String>): Map<String, String> {
        return headers.filterKeys { !it.equals("Range", ignoreCase = true) }
    }

    /**
     * Headers for MediaExtractor fallback. Adds Connection: close so the probe
     * connection is torn down promptly after sampling.
     */
    internal fun extractorProbeHeaders(headers: Map<String, String>): Map<String, String> {
        return streamHeadersForAfrProbe(headers).toMutableMap().apply {
            put("Connection", "close")
        }
    }

    /**
     * True when headers contain values NextLib cannot forward (auth tokens, cookies, etc.).
     * Synthetic / always-present headers (Range, User-Agent, Connection) are ignored so public
     * and debrid streams that only inject UA still get NextLib probing.
     */
    internal fun hasNextLibBlockingHeaders(headers: Map<String, String>): Boolean {
        return headers.any { (k, v) ->
            v.isNotBlank() &&
                !k.equals("Range", ignoreCase = true) &&
                !k.equals("User-Agent", ignoreCase = true) &&
                !k.equals("Connection", ignoreCase = true)
        }
    }

    internal fun buildCacheKey(url: String, headers: Map<String, String>, filename: String?): String {
        // A per-play session id (Plex sends a fresh X-Plex-Session-Identifier on every start) names the
        // playback, not the file, so it must not split one title into a new entry each time.
        val sanitized = sanitizeHeaders(headers).filterKeys { !isPlaySessionHeader(it) }
        // The resolved CDN host rotates per debrid resolve (one title can land on
        // several edges), so a key with the host would miss whenever a fresh
        // resolve landed on a different edge.
        // The filename identifies the content; the host is transport. Reader and
        // writer both come through here, so the two sides cannot disagree.
        val baseKey = if (!filename.isNullOrBlank()) {
            "file://$filename"
        } else {
            url.substringBefore('?')
        }

        if (sanitized.isEmpty()) return baseKey
        return buildString {
            append(baseKey)
            // Normalize header names to lowercase so cache hits are stable across casing.
            sanitized.mapKeys { (key, _) -> key.lowercase(Locale.ROOT) }
                .toSortedMap()
                .forEach { (key, value) ->
                    append('|')
                    append(key)
                    append('=')
                    append(value)
                }
        }
    }

    private fun isPlaySessionHeader(name: String): Boolean =
        name.contains("session", ignoreCase = true)

    fun getCachedFrameRate(url: String, headers: Map<String, String>, filename: String? = null): FrameRateDetection? {
        val key = buildCacheKey(url, headers, filename)
        synchronized(frameRateCache) {
            val inMemory = frameRateCache[key]
            if (inMemory != null) return inMemory
            if (persistedCache.isEmpty()) return null
            val hash = hashKey(key)
            val persisted = persistedCache[hash] ?: return null
            if (System.currentTimeMillis() - persisted.storedAtMs > PERSIST_TTL_MS) {
                persistedCache.remove(hash)
                return null
            }
            // Promote so LRU ordering and later writes behave exactly as a
            // same-process detection would.
            frameRateCache[key] = persisted.detection
            Log.i(TAG, "AFR fps cache: served from persisted entry")
            return persisted.detection
        }
    }

    fun cacheFrameRate(url: String, headers: Map<String, String>, detection: FrameRateDetection, filename: String? = null) {
        val key = buildCacheKey(url, headers, filename)
        synchronized(frameRateCache) {
            val saved = frameRateCache[key] ?: persistedCache[hashKey(key)]?.detection
            val stored = keepInterlaced(saved, detection)
            frameRateCache[key] = stored
            if (persistFile != null) {
                persistedCache[hashKey(key)] = PersistedDetection(stored, System.currentTimeMillis())
            }
        }
        schedulePersistFlush()
    }

    /** Test-only: wipe the in-memory FPS cache between unit tests. */
    internal fun clearFrameRateCache() {
        synchronized(frameRateCache) {
            frameRateCache.clear()
            persistedCache.clear()
        }
    }

    /** A probe that cannot see interlacing does not erase what the track format already found for the same rate. */
    internal fun keepInterlaced(saved: FrameRateDetection?, detection: FrameRateDetection): FrameRateDetection {
        val kept = if (!detection.interlaced && saved?.interlaced == true && saved.snapped == detection.snapped) {
            detection.copy(interlaced = true)
        } else {
            detection
        }
        return if (kept.dynamicRange == FilmDynamicRange.UNKNOWN && saved != null &&
            saved.dynamicRange != FilmDynamicRange.UNKNOWN && saved.snapped == detection.snapped
        ) {
            kept.copy(dynamicRange = saved.dynamicRange)
        } else {
            kept
        }
    }

    /** The saved or seeded rate took the frame rate where this interlaced track needs its field rate. */
    internal fun seedMissedFieldRate(trackInterlaced: Boolean, seedInterlaced: Boolean, snappedTrack: Float): Boolean =
        trackInterlaced && !seedInterlaced && allowLowRates && prefersDoubleRate(snappedTrack)

    data class FrameRateDetection(
        val raw: Float,
        val snapped: Float,
        val videoWidth: Int? = null,
        val videoHeight: Int? = null,
        val interlaced: Boolean = false,
        val dynamicRange: FilmDynamicRange = FilmDynamicRange.UNKNOWN
    )

    internal data class DisplayModeSpec(
        val modeId: Int,
        val width: Int,
        val height: Int,
        val refreshRate: Float,
        val alternativeRefreshRates: List<Float> = emptyList(),
        /** HDR types this mode carries; null before Android 14, which lists them for the whole display only. */
        val hdrTypes: List<Int>? = null
    )

    private fun Display.Mode.toSpec() = DisplayModeSpec(
        modeId,
        physicalWidth,
        physicalHeight,
        refreshRate,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) alternativeRefreshRates.toList() else emptyList(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) supportedHdrTypes.toList() else null
    )

    enum class FilmDynamicRange { SDR, HDR10, HLG, DOLBY_VISION, UNKNOWN }

    /** "Use another resolution if needed" for one film. Low RAM and the test property are filled in here. */
    data class OtherSizes(
        val enabled: Boolean = false,
        val dynamicRange: FilmDynamicRange = FilmDynamicRange.UNKNOWN,
        val lowRam: Boolean = false,
        val pretendSingleRate: Boolean = false
    ) {
        companion object {
            val OFF = OtherSizes()
        }
    }

    private fun OtherSizes.withDeviceFacts(activity: Activity): OtherSizes {
        if (!enabled) return this
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        return copy(
            lowRam = am?.isLowRamDevice == true || BufferSizing.isOneGbBox(activity),
            pretendSingleRate = singleRateTestOn()
        )
    }

    /** Box testing only: `adb shell setprop debug.arc.afr.singlerate 1` makes the usual size offer just its rate. */
    private fun singleRateTestOn(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java, String::class.java)
            .invoke(null, SINGLE_RATE_TEST_PROPERTY, "") == "1"
    }.getOrDefault(false)

    /** After a switch to another size the usual size stays the reference, so a next episode plans from it. */
    private fun homeModeFor(activeSpec: DisplayModeSpec): DisplayModeSpec =
        originalMode?.takeIf { switchedToOtherSize } ?: activeSpec

    /** Arc asked for another size since the usual mode was saved; leaving the player puts it back in any mode. */
    @Volatile var switchedToOtherSize: Boolean = false
        private set

    /** The last plan skipped other sizes only because the film's HDR type was not known yet. */
    @Volatile var otherSizeWaitsForDynamicRange: Boolean = false
        private set

    private fun isSeamlessFrom(activeMode: DisplayModeSpec, mode: DisplayModeSpec): Boolean {
        if (mode.modeId == activeMode.modeId) return true
        if (mode.width != activeMode.width || mode.height != activeMode.height) return false
        return activeMode.alternativeRefreshRates.any { matchesTargetRefresh(mode.refreshRate, it) }
    }

    private fun matchesTargetRefresh(refreshRate: Float, target: Float): Boolean {
        val tolerance = max(REFRESH_MATCH_MIN_TOLERANCE_HZ, target * 0.003f)
        return abs(refreshRate - target) <= tolerance
    }

    private fun pickBestForTarget(modes: List<DisplayModeSpec>, target: Float): DisplayModeSpec? {
        if (target <= 0f) return null
        val closest = modes.minByOrNull { abs(it.refreshRate - target) } ?: return null
        return if (matchesTargetRefresh(closest.refreshRate, target)) closest else null
    }

    private fun refreshError(refreshRate: Float, target: Float): Float = abs(refreshRate - target) / target

    private fun multipleError(refreshRate: Float, frameRate: Float): Float =
        CLEAN_REFRESH_MULTIPLES.minOf { refreshError(refreshRate, frameRate * it) }

    private fun refreshWeight(refresh: Float, fps: Float): Float {
        if (fps <= 0f || refresh <= 0f) return Float.MAX_VALUE
        val div = refresh / fps
        if (div < 0.5f) return (fps - refresh) / fps

        val candidateRatios = floatArrayOf(1.0f, 2.0f, 2.5f, 3.0f, 4.0f, 5.0f, 6.0f)
        var minCadenceError = Float.MAX_VALUE
        for (m in candidateRatios) {
            val err = abs(div / m - 1f)
            if (err < minCadenceError) {
                minCadenceError = err
            }
        }

        var weight = minCadenceError

        val isCinemaOrNtscContent = fps in 23.5f..24.5f || fps in 29.5f..30.5f || fps in 59.5f..60.5f
        val isPalRefresh = abs(refresh - 25.0f) <= 0.1f || abs(refresh - 50.0f) <= 0.1f
        if (isCinemaOrNtscContent && isPalRefresh) {
            weight += 0.5f
        }

        if (refresh > 60f && div > 1f) {
            weight += div / 10000f
        }
        return weight
    }

    private fun recordOriginalMode(display: Display) {
        if (originalMode == null) {
            originalMode = display.mode.toSpec()
            switchedToOtherSize = false
        }
    }

    /**
     * Refine ambiguous cinema rates for the size the film will play at.
     * Useful when probe reports ~24.x but panel supports both 23.976 and 24.000.
     */
    fun refineFrameRateForDisplay(
        activity: Activity,
        detectedFps: Float,
        prefer23976Near24: Boolean = false,
        videoWidth: Int? = null,
        videoHeight: Int? = null,
        resolutionMatchingEnabled: Boolean = false,
        otherSizes: OtherSizes = OtherSizes.OFF
    ): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return detectedFps
        if (detectedFps !in 23.5f..24.5f) return detectedFps

        return try {
            val window = activity.window ?: return detectedFps
            val display = window.decorView.display ?: return detectedFps
            val activeSpec = display.mode.toSpec()
            refineFrameRateForModes(
                modes = display.supportedModes.map { it.toSpec() },
                activeMode = activeSpec,
                detectedFps = detectedFps,
                prefer23976Near24 = prefer23976Near24,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                resolutionMatchingEnabled = resolutionMatchingEnabled,
                otherSizes = otherSizes.withDeviceFacts(activity),
                homeMode = homeModeFor(activeSpec)
            )
        } catch (_: Exception) {
            detectedFps
        }
    }

    /** 23.976 or 24 by what the size the planner picks offers; 23.976 and 24 count as the same rate when it picks. */
    internal fun refineFrameRateForModes(
        modes: List<DisplayModeSpec>,
        activeMode: DisplayModeSpec,
        detectedFps: Float,
        prefer23976Near24: Boolean,
        videoWidth: Int?,
        videoHeight: Int?,
        resolutionMatchingEnabled: Boolean,
        otherSizes: OtherSizes = OtherSizes.OFF,
        homeMode: DisplayModeSpec = activeMode
    ): Float {
        if (detectedFps !in 23.5f..24.5f) return detectedFps
        val planned = planDisplayMode(
            modes = modes,
            activeMode = activeMode,
            frameRate = detectedFps,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            resolutionMatchingEnabled = resolutionMatchingEnabled,
            allowSeamlessSwitch = false,
            interlaced = false,
            quiet = true,
            otherSizes = otherSizes,
            homeMode = homeMode
        ).choice?.mode ?: homeMode
        val sizeModes = modes.filter { it.width == planned.width && it.height == planned.height }
        if (sizeModes.isEmpty()) return detectedFps

        val has23976 = pickBestForTarget(sizeModes, NTSC_FILM_FPS) != null
        val has24 = pickBestForTarget(sizeModes, CINEMA_24_FPS) != null

        return when {
            has23976 && has24 -> {
                if (prefer23976Near24) {
                    NTSC_FILM_FPS
                } else if (abs(detectedFps - NTSC_FILM_FPS) <= abs(detectedFps - CINEMA_24_FPS)) {
                    NTSC_FILM_FPS
                } else {
                    CINEMA_24_FPS
                }
            }
            has23976 -> NTSC_FILM_FPS
            has24 -> CINEMA_24_FPS
            else -> detectedFps
        }
    }

    /**
     * How well a chosen mode actually serves the content's frame rate.
     * EXACT, DOUBLE and MULTIPLE (3x to 6x, such as 24 fps at 120 Hz) are clean cadences;
     * PULLDOWN is 2:3 judder that merely happens to divide evenly; FALLBACK is the
     * least-bad of a bad set. Callers use it to tell a clean match from a judder-inducing one.
     */
    internal enum class ModeMatchQuality { EXACT, DOUBLE, MULTIPLE, PULLDOWN, FALLBACK }

    internal data class ModeChoice(val mode: DisplayModeSpec, val quality: ModeMatchQuality)

    /** True for cadences worth giving up a resolution match to obtain. */
    private fun ModeMatchQuality.isExactOrDouble() =
        this == ModeMatchQuality.EXACT || this == ModeMatchQuality.DOUBLE

    private fun ModeMatchQuality.isClean() = isExactOrDouble() || this == ModeMatchQuality.MULTIPLE

    private fun chooseBestModeForFrameRate(
        activeMode: DisplayModeSpec,
        modes: List<DisplayModeSpec>,
        frameRate: Float,
        allowSeamlessSwitch: Boolean,
        interlaced: Boolean
    ): ModeChoice {
        val choice = chooseBestCadence(activeMode, modes, frameRate, interlaced)
        // A switch without a mode change (QMS) avoids the blank screen, but some boxes then show frames
        // unevenly, so a real mode change is the default and the seamless pick is opt-in.
        if (!allowSeamlessSwitch || activeMode.alternativeRefreshRates.isEmpty()) return choice
        if (!choice.quality.isExactOrDouble() || isSeamlessFrom(activeMode, choice.mode)) return choice
        val seamlessModes = modes.filter { isSeamlessFrom(activeMode, it) }
        if (seamlessModes.isEmpty()) return choice
        val seamless = chooseBestCadence(activeMode, seamlessModes, frameRate, interlaced)
        return if (seamless.quality.isExactOrDouble()) seamless else choice
    }

    private fun chooseBestCadence(
        activeMode: DisplayModeSpec,
        modes: List<DisplayModeSpec>,
        frameRate: Float,
        interlaced: Boolean
    ): ModeChoice {
        // 25 and 29.97/30 fps play at 50 and 59.94/60 Hz when the display has them: the same clean cadence,
        // with menus, subtitles and the TV's motion handling at their usual rate. Interlaced sources show up
        // here as 25/29.97 and need the field rate whatever "Allow 25 and 30 Hz" says: the decoder
        // deinterlaces them to one picture per field.
        if (wantsDoubleRate(frameRate, interlaced, allowLowRates)) {
            pickBestForTarget(modes, frameRate * 2f)?.let {
                return ModeChoice(it, ModeMatchQuality.DOUBLE)
            }
        }
        pickBestForTarget(modes, frameRate)?.let {
            return ModeChoice(it, ModeMatchQuality.EXACT)
        }
        pickBestForTarget(modes, frameRate * 2f)?.let {
            return ModeChoice(it, ModeMatchQuality.DOUBLE)
        }
        val pulldown = pickBestForTarget(modes, frameRate * 2.5f)
        val pulldownError = pulldown?.let { refreshError(it.refreshRate, frameRate * 2.5f) } ?: Float.MAX_VALUE
        // A clean multiple only wins when it matches the frame rate at least as closely as pulldown.
        CLEAN_REFRESH_MULTIPLES.firstNotNullOfOrNull { multiple ->
            val target = frameRate * multiple
            pickBestForTarget(modes, target)
                ?.takeIf { refreshError(it.refreshRate, target) <= pulldownError + REFRESH_ERROR_SLACK }
        }?.let {
            return ModeChoice(it, ModeMatchQuality.MULTIPLE)
        }
        pulldown?.let {
            return ModeChoice(it, ModeMatchQuality.PULLDOWN)
        }
        // 48 fps on a display without 48/96/120/144 Hz: 60 Hz repeats every fourth frame, an even pattern;
        // 50 Hz, the nearest rate, hitches twice a second.
        if (frameRate in 47.5f..48.5f) {
            pickBestForTarget(modes, frameRate * 1.25f)?.let {
                return ModeChoice(it, ModeMatchQuality.PULLDOWN)
            }
        }
        val modeFallback = modes.minByOrNull { refreshWeight(it.refreshRate, frameRate) }
        return ModeChoice(modeFallback ?: activeMode, ModeMatchQuality.FALLBACK)
    }

    internal fun prefersDoubleRate(frameRate: Float): Boolean =
        frameRate in 24.5f..25.5f || frameRate in 29.5f..30.5f

    internal fun wantsDoubleRate(frameRate: Float, interlaced: Boolean, allowLowRates: Boolean): Boolean =
        prefersDoubleRate(frameRate) && (interlaced || !allowLowRates)

    private fun hasValidVideoSize(videoWidth: Int?, videoHeight: Int?): Boolean {
        return (videoWidth ?: 0) > 0 && (videoHeight ?: 0) > 0
    }

    private fun normalizedSize(width: Int, height: Int): Pair<Int, Int> {
        return if (width >= height) width to height else height to width
    }

    internal fun selectResolutionCandidates(
        modeSizes: List<Pair<Int, Int>>,
        videoWidth: Int,
        videoHeight: Int
    ): List<Pair<Int, Int>> = resolutionCandidateGroups(
        modes = modeSizes.mapIndexed { index, (width, height) -> DisplayModeSpec(index, width, height, 0f) },
        videoWidth = videoWidth,
        videoHeight = videoHeight
    ).firstOrNull().orEmpty().map { it.width to it.height }

    private fun floorEligibleModes(modes: List<DisplayModeSpec>): List<DisplayModeSpec> =
        modes.filter { min(it.width, it.height) >= RESOLUTION_MATCH_MIN_SHORT_SIDE }.ifEmpty { modes }

    private fun resolutionCandidateGroups(
        modes: List<DisplayModeSpec>,
        videoWidth: Int,
        videoHeight: Int
    ): List<List<DisplayModeSpec>> {
        if (modes.isEmpty()) return emptyList()
        val (targetWidth, targetHeight) = normalizedSize(videoWidth, videoHeight)

        fun area(mode: DisplayModeSpec): Long {
            val (normalizedWidth, normalizedHeight) = normalizedSize(mode.width, mode.height)
            return normalizedWidth.toLong() * normalizedHeight.toLong()
        }

        // An encode a few pixels over a mode (1928x1080, 3848x2160) still belongs to that mode.
        fun fits(mode: DisplayModeSpec): Boolean {
            val (modeWidth, modeHeight) = normalizedSize(mode.width, mode.height)
            return modeWidth * RESOLUTION_FIT_SLACK >= targetWidth && modeHeight * RESOLUTION_FIT_SLACK >= targetHeight
        }

        // Never below 720p when the display offers 720p or larger.
        val eligible = floorEligibleModes(modes)
        val fitting = eligible.filter { fits(it) }
        if (fitting.isNotEmpty()) {
            return fitting.groupBy { area(it) }.toSortedMap().values.toList()
        }

        val maxArea = eligible.maxOf { area(it) }
        return listOf(eligible.filter { area(it) == maxArea })
    }

    internal fun selectDisplayMode(
        modes: List<DisplayModeSpec>,
        activeMode: DisplayModeSpec,
        frameRate: Float,
        videoWidth: Int?,
        videoHeight: Int?,
        resolutionMatchingEnabled: Boolean,
        allowSeamlessSwitch: Boolean = false,
        interlaced: Boolean = false,
        otherSizes: OtherSizes = OtherSizes.OFF,
        homeMode: DisplayModeSpec = activeMode
    ): DisplayModeSpec? = planDisplayMode(
        modes = modes,
        activeMode = activeMode,
        frameRate = frameRate,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        resolutionMatchingEnabled = resolutionMatchingEnabled,
        allowSeamlessSwitch = allowSeamlessSwitch,
        interlaced = interlaced,
        otherSizes = otherSizes,
        homeMode = homeMode
    ).choice?.mode

    internal class DisplayModePlan(
        val choice: ModeChoice?,
        val candidateCount: Int,
        val changesSize: Boolean = false,
        val waitsForDynamicRange: Boolean = false
    )

    internal fun planDisplayMode(
        modes: List<DisplayModeSpec>,
        activeMode: DisplayModeSpec,
        frameRate: Float,
        videoWidth: Int?,
        videoHeight: Int?,
        resolutionMatchingEnabled: Boolean,
        allowSeamlessSwitch: Boolean,
        interlaced: Boolean,
        quiet: Boolean = false,
        otherSizes: OtherSizes = OtherSizes.OFF,
        homeMode: DisplayModeSpec = activeMode
    ): DisplayModePlan {
        if (resolutionMatchingEnabled && hasValidVideoSize(videoWidth, videoHeight)) {
            val sizeGroups = resolutionCandidateGroups(
                modes = modes,
                videoWidth = videoWidth ?: activeMode.width,
                videoHeight = videoHeight ?: activeMode.height
            )
            if (sizeGroups.isEmpty()) {
                if (!quiet) Log.d(
                    TAG,
                    "No candidate display modes; leaving the display at " +
                        "${activeMode.refreshRate}Hz for ${frameRate}fps"
                )
                return DisplayModePlan(null, 0)
            }
            // Frame rate first: the smallest size that shows the rate exactly or doubled.
            val groupChoices = sizeGroups.map { group ->
                chooseBestModeForFrameRate(activeMode, group, frameRate, allowSeamlessSwitch, interlaced) to group.size
            }
            groupChoices.firstOrNull { (choice, _) -> choice.quality.isExactOrDouble() }
                ?.let { (choice, count) -> return DisplayModePlan(choice, count) }
            // An exact or double frame-rate match beats a resolution match; a multiple,
            // pulldown or fallback match does not. So when no size that fits the video can
            // serve the cadence that way, look at every size above the floor before settling.
            val nearest = groupChoices.first().first
            val eligible = floorEligibleModes(modes)
            val wider = chooseBestModeForFrameRate(activeMode, eligible, frameRate, allowSeamlessSwitch, interlaced)
            if (wider.quality.isExactOrDouble()) {
                if (!quiet) Log.d(
                    TAG,
                    "Resolution-matched modes offer only a ${nearest.quality} match for " +
                        "${frameRate}fps; widening to all display modes for a " +
                        "${wider.quality} match at ${wider.mode.refreshRate}Hz " +
                        "(${wider.mode.width}x${wider.mode.height})"
                )
                return DisplayModePlan(wider, eligible.size)
            }
            // Then the smallest fitting size with a clean multiple, before 3:2 pulldown,
            // when it is as exact as the pulldown at the video size.
            val pulldownError = if (nearest.quality == ModeMatchQuality.PULLDOWN) {
                refreshError(nearest.mode.refreshRate, frameRate * 2.5f)
            } else {
                Float.MAX_VALUE
            }
            groupChoices.firstOrNull { (choice, _) ->
                choice.quality == ModeMatchQuality.MULTIPLE &&
                    multipleError(choice.mode.refreshRate, frameRate) <= pulldownError + REFRESH_ERROR_SLACK
            }?.let { (choice, count) -> return DisplayModePlan(choice, count) }
            return DisplayModePlan(nearest, sizeGroups.first().size)
        }

        val useOtherSizes = otherSizes.enabled && !resolutionMatchingEnabled
        val sameSizeModes = modes.filter {
            it.width == homeMode.width && it.height == homeMode.height
        }.let { sameSize ->
            if (useOtherSizes && otherSizes.pretendSingleRate) {
                sameSize.filter { abs(it.refreshRate - homeMode.refreshRate) <= RESTORE_RATE_TOLERANCE_HZ }.take(1)
            } else {
                sameSize
            }
        }
        if (sameSizeModes.isEmpty()) {
            if (!quiet) Log.d(
                TAG,
                "No candidate display modes; leaving the display at " +
                    "${activeMode.refreshRate}Hz for ${frameRate}fps"
            )
            return DisplayModePlan(null, 0)
        }
        // Away from the usual size (a next episode after a switch), its one mode is still the way back.
        val awayFromHome = homeMode.width != activeMode.width || homeMode.height != activeMode.height
        val homeChoice = chooseBestModeForFrameRate(activeMode, sameSizeModes, frameRate, allowSeamlessSwitch, interlaced)
        val sameSizeChoice = homeChoice.takeIf { resolutionMatchingEnabled || sameSizeModes.size > 1 || awayFromHome }
        var waitsForDynamicRange = false
        if (useOtherSizes && !homeChoice.quality.isClean()) {
            val other = chooseOtherSize(
                modes, activeMode, homeMode, homeChoice, frameRate, videoWidth, videoHeight,
                allowSeamlessSwitch, interlaced, otherSizes
            )
            if (other.choice != null) {
                if (!quiet) Log.i(
                    TAG,
                    "AFR other size: ${homeMode.width}x${homeMode.height} offers " +
                        "${homeChoice.quality} for ${frameRate}fps; " +
                        "${other.choice.quality} at ${other.choice.mode.width}x${other.choice.mode.height}" +
                        "@${other.choice.mode.refreshRate} range=${otherSizes.dynamicRange} " +
                        "lowRam=${otherSizes.lowRam} singleRateTest=${otherSizes.pretendSingleRate}"
                )
                return DisplayModePlan(other.choice, other.candidateCount, changesSize = true)
            }
            waitsForDynamicRange = other.waitsForDynamicRange
            if (!quiet) Log.i(
                TAG,
                "AFR other size: none for ${frameRate}fps from ${homeMode.width}x${homeMode.height} " +
                    "range=${otherSizes.dynamicRange} lowRam=${otherSizes.lowRam} " +
                    "waitsForRange=$waitsForDynamicRange singleRateTest=${otherSizes.pretendSingleRate}"
            )
        }
        if (sameSizeChoice == null) {
            if (!quiet) Log.d(
                TAG,
                "Display offers a single mode at ${homeMode.width}x${homeMode.height} " +
                    "(${homeMode.refreshRate}Hz): no app-side frame rate matching is " +
                    "possible for ${frameRate}fps"
            )
            return DisplayModePlan(null, sameSizeModes.size, waitsForDynamicRange = waitsForDynamicRange)
        }
        return DisplayModePlan(sameSizeChoice, sameSizeModes.size, waitsForDynamicRange = waitsForDynamicRange)
    }

    private class OtherSizeChoice(
        val choice: ModeChoice?,
        val candidateCount: Int,
        val waitsForDynamicRange: Boolean
    )

    /**
     * "Use another resolution if needed": the nearest other size of the same shape, never below the video or
     * 720p, that shows the film exactly or doubled, or as a clean multiple when the usual size has only
     * pulldown. Never pulldown at another size. A low-RAM box does not go up. HDR and Dolby Vision move only
     * to a mode that lists the film's HDR type (Android 14 and later); before that they stay at the usual size.
     */
    private fun chooseOtherSize(
        modes: List<DisplayModeSpec>,
        activeMode: DisplayModeSpec,
        homeMode: DisplayModeSpec,
        homeChoice: ModeChoice,
        frameRate: Float,
        videoWidth: Int?,
        videoHeight: Int?,
        allowSeamlessSwitch: Boolean,
        interlaced: Boolean,
        otherSizes: OtherSizes
    ): OtherSizeChoice {
        val (homeWidth, homeHeight) = normalizedSize(homeMode.width, homeMode.height)
        val homeArea = homeWidth.toLong() * homeHeight
        val homeShape = homeWidth.toFloat() / homeHeight
        val (floorWidth, floorHeight) = if (hasValidVideoSize(videoWidth, videoHeight)) {
            normalizedSize(videoWidth ?: 0, videoHeight ?: 0)
        } else {
            homeWidth to homeHeight
        }
        val shaped = modes.filter { mode ->
            val (width, height) = normalizedSize(mode.width, mode.height)
            val area = width.toLong() * height
            (mode.width != homeMode.width || mode.height != homeMode.height) &&
                abs(width.toFloat() / height / homeShape - 1f) <= OTHER_SIZE_SHAPE_SLACK &&
                height >= RESOLUTION_MATCH_MIN_SHORT_SIDE &&
                width * RESOLUTION_FIT_SLACK >= floorWidth && height * RESOLUTION_FIT_SLACK >= floorHeight &&
                (!otherSizes.lowRam || area <= homeArea)
        }
        val eligible = shaped.filter { keepsDynamicRange(it, homeMode, otherSizes.dynamicRange) }
        val waits = eligible.size < shaped.size && otherSizes.dynamicRange == FilmDynamicRange.UNKNOWN
        if (eligible.isEmpty()) return OtherSizeChoice(null, 0, waits)
        val groups = eligible
            .groupBy { normalizedSize(it.width, it.height) }
            .entries
            .sortedWith(
                compareBy<Map.Entry<Pair<Int, Int>, List<DisplayModeSpec>>> { (size, _) ->
                    abs(size.first.toLong() * size.second - homeArea)
                }.thenByDescending { (size, _) -> size.first.toLong() * size.second }
            )
            .map { it.value }
        val choices = groups.map { chooseBestModeForFrameRate(activeMode, it, frameRate, allowSeamlessSwitch, interlaced) to it.size }
        choices.firstOrNull { (choice, _) -> choice.quality.isExactOrDouble() }
            ?.let { (choice, count) -> return OtherSizeChoice(choice, count, false) }
        val homeQuality = homeChoice.quality
        if (homeQuality == ModeMatchQuality.PULLDOWN || homeQuality == ModeMatchQuality.FALLBACK) {
            val pulldownError = if (homeQuality == ModeMatchQuality.PULLDOWN) {
                refreshError(homeChoice.mode.refreshRate, frameRate * 2.5f)
            } else {
                Float.MAX_VALUE
            }
            choices.firstOrNull { (choice, _) ->
                choice.quality == ModeMatchQuality.MULTIPLE &&
                    multipleError(choice.mode.refreshRate, frameRate) <= pulldownError + REFRESH_ERROR_SLACK
            }?.let { (choice, count) -> return OtherSizeChoice(choice, count, false) }
        }
        return OtherSizeChoice(null, 0, waits)
    }

    /** Android 14 lists HDR types per mode; before that it cannot tell, so only SDR films change size. */
    internal fun keepsDynamicRange(mode: DisplayModeSpec, homeMode: DisplayModeSpec, range: FilmDynamicRange): Boolean {
        if (range == FilmDynamicRange.SDR) return true
        val types = mode.hdrTypes ?: return false
        return when (range) {
            FilmDynamicRange.HDR10 -> HDR_TYPE_HDR10 in types
            FilmDynamicRange.HLG -> HDR_TYPE_HLG in types
            FilmDynamicRange.DOLBY_VISION -> HDR_TYPE_DOLBY_VISION in types
            FilmDynamicRange.UNKNOWN -> homeMode.hdrTypes?.let { types.containsAll(it) } ?: false
            FilmDynamicRange.SDR -> true
        }
    }

    /**
     * Main thread only. Whether [matchFrameRateAndWait] would ask for another mode, so a caller can leave
     * playback and audio alone when nothing will change. Null when the display cannot be read.
     */
    fun wouldSwitchDisplayMode(
        activity: Activity,
        frameRate: Float,
        videoWidth: Int?,
        videoHeight: Int?,
        resolutionMatchingEnabled: Boolean,
        allowSeamlessSwitch: Boolean = false,
        interlaced: Boolean = false,
        otherSizes: OtherSizes = OtherSizes.OFF
    ): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        if (frameRate < MIN_AFR_SWITCH_FPS) return false
        if (BoxOwnOutput.on(activity)) return false
        return runCatching {
            val display = activity.window?.decorView?.display ?: return null
            val activeSpec = display.mode.toSpec()
            val choice = planDisplayMode(
                modes = display.supportedModes.map { it.toSpec() },
                activeMode = activeSpec,
                frameRate = frameRate,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                resolutionMatchingEnabled = resolutionMatchingEnabled,
                allowSeamlessSwitch = allowSeamlessSwitch,
                interlaced = interlaced,
                quiet = true,
                otherSizes = otherSizes.withDeviceFacts(activity),
                homeMode = homeModeFor(activeSpec)
            ).choice
            choice != null && choice.mode.modeId != activeSpec.modeId
        }.getOrNull()
    }

    /** True 23.976 reads slightly under 23.988; anything from there up snaps to 24.000 and must stay there. */
    fun prefers23976(rawFps: Float): Boolean = rawFps in 23.95f..23.988f

    suspend fun matchFrameRateAndWait(
        activity: Activity,
        frameRate: Float,
        videoWidth: Int? = null,
        videoHeight: Int? = null,
        resolutionMatchingEnabled: Boolean = false,
        allowSeamlessSwitch: Boolean = false,
        interlaced: Boolean = false,
        otherSizes: OtherSizes = OtherSizes.OFF
    ): DisplayModeSwitchResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        if (frameRate <= 0f) return null
        // Sanity floor. A broken source can report an absurd rate (for example a
        // 30 s 1280x720 error stub at frameRate=1.0), and switching the panel for it
        // costs a switch, a settle and an exit blank. snapToStandardRate
        // recognises nothing below 23.90 fps, so anything under this floor cannot be
        // matched meaningfully anyway; leave the display alone.
        if (frameRate < MIN_AFR_SWITCH_FPS) {
            Log.w(TAG, "Refusing display-mode switch for implausible frame rate ${frameRate}fps")
            return null
        }
        if (BoxOwnOutput.on(activity)) {
            BoxOwnOutput.logAfrSkip()
            return null
        }

        var seamless: Boolean? = null
        var fromHz: Float? = null
        var fromModeId: Int? = null
        val switchPlan = withContext(Dispatchers.Main) {
            val window = activity.window ?: return@withContext null
            val display = window.decorView.display ?: return@withContext null
            val activeMode = display.mode
            fromHz = activeMode.refreshRate
            fromModeId = activeMode.modeId
            val supportedModes = display.supportedModes.toList()
            val activeSpec = activeMode.toSpec()

            val plan = planDisplayMode(
                modes = supportedModes.map { it.toSpec() },
                activeMode = activeSpec,
                frameRate = frameRate,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                resolutionMatchingEnabled = resolutionMatchingEnabled,
                allowSeamlessSwitch = allowSeamlessSwitch,
                interlaced = interlaced,
                otherSizes = otherSizes.withDeviceFacts(activity),
                homeMode = homeModeFor(activeSpec)
            )
            otherSizeWaitsForDynamicRange = plan.waitsForDynamicRange
            val candidateCount = plan.candidateCount
            plan.choice?.let { choice ->
                Log.d(
                    TAG,
                    "AFR: seamless rates=${activeSpec.alternativeRefreshRates} " +
                        "from=${activeSpec.width}x${activeSpec.height}@${activeSpec.refreshRate} " +
                        "picked=${choice.mode.refreshRate} seamless=${isSeamlessFrom(activeSpec, choice.mode)} " +
                        "interlaced=$interlaced"
                )
                if (choice.mode.modeId != activeSpec.modeId) seamless = isSeamlessFrom(activeSpec, choice.mode)
            }
            val modeBest = plan.choice?.let { choice ->
                supportedModes.firstOrNull { it.modeId == choice.mode.modeId }
                    ?: activeMode.takeIf { it.modeId == choice.mode.modeId }
            }
            if (modeBest == null) {
                lastRequest = null
                return@withContext Pair<Display.Mode?, DisplayModeSwitchResult?>(
                    null,
                    DisplayModeSwitchResult(activeMode)
                )
            }
            recordOriginalMode(display)
            if (plan.changesSize && modeBest.modeId != activeMode.modeId) switchedToOtherSize = true
            lastRequest = AfrRequest(
                modeId = modeBest.modeId,
                refreshHz = modeBest.refreshRate,
                width = modeBest.physicalWidth,
                height = modeBest.physicalHeight,
                videoFps = frameRate,
                fromModeId = activeMode.modeId,
                result = if (modeBest.modeId == activeMode.modeId) AfrRequest.KEPT else AfrRequest.ASKED
            )
            if (modeBest.modeId == activeMode.modeId) {
                // Not necessarily optimal: very often it is simply the only mode on offer,
                // and calling 60Hz "optimal" for 25fps content is a plain untruth. Say
                // which of the two it is.
                val alternatives = candidateCount - 1
                Log.d(
                    TAG,
                    if (alternatives <= 0) {
                        "No alternative display mode at " +
                            "${activeMode.physicalWidth}x${activeMode.physicalHeight}: staying at " +
                            "${activeMode.refreshRate}Hz for ${frameRate}fps. The panel may still be " +
                            "matching the content on its own. Android cannot report that."
                    } else {
                        "Keeping ${activeMode.refreshRate}Hz for ${frameRate}fps: best of " +
                            "$candidateCount candidate modes"
                    }
                )
                return@withContext Pair<Display.Mode?, DisplayModeSwitchResult?>(
                    null,
                    DisplayModeSwitchResult(activeMode)
                )
            }

            Log.d(
                TAG,
                "Switching display mode: ${activeMode.refreshRate}Hz -> ${modeBest.refreshRate}Hz " +
                    "(video ${frameRate}fps)"
            )
            com.nuvio.tv.core.report.PlaybackRecorder.event(
                com.nuvio.tv.core.report.RecorderEvent.DISPLAY_MODE,
                "asked fromHz=${activeMode.refreshRate} toHz=${modeBest.refreshRate} " +
                    "${modeBest.physicalWidth}x${modeBest.physicalHeight} videoFps=$frameRate seamless=$seamless"
            )

            com.nuvio.tv.data.repository.ArcBreadcrumbs.note(
                "display ${activeMode.refreshRate.roundForNote()} to ${modeBest.refreshRate.roundForNote()} Hz" +
                    if (seamless == true) " without a mode change" else ""
            )
            val layoutParams = window.attributes
            layoutParams.preferredDisplayModeId = modeBest.modeId
            window.attributes = layoutParams
            lastSwitchRequestedAtElapsed = android.os.SystemClock.elapsedRealtime()
            Pair(modeBest, null)
        } ?: return null

        val immediateResult = switchPlan.second
        if (immediateResult != null) {
            DisplayRefreshMeter.measure(immediateResult.appliedMode.refreshRate, seamless = null)
            return immediateResult
        }

        val expectedMode = switchPlan.first ?: return null
        var stablePolls = 0
        var lastMode: Display.Mode? = null
        val start = System.currentTimeMillis()

        while (System.currentTimeMillis() - start < SWITCH_TIMEOUT_MS) {
            val mode = withContext(Dispatchers.Main) {
                activity.window?.decorView?.display?.mode
            } ?: break

            lastMode = mode
            val modeStable = switchReported(mode.modeId, mode.refreshRate, expectedMode.modeId, expectedMode.refreshRate, fromModeId)
            if (modeStable) {
                stablePolls += 1
                if (stablePolls >= SWITCH_REQUIRED_STABLE_POLLS) {
                    Log.d(
                        TAG,
                        "Display mode switch stabilized at ${mode.refreshRate}Hz (modeId=${mode.modeId})"
                    )
                    com.nuvio.tv.core.report.PlaybackRecorder.event(
                        com.nuvio.tv.core.report.RecorderEvent.DISPLAY_MODE,
                        "android_reports hz=${mode.refreshRate}"
                    )
                    DisplayRefreshMeter.measure(mode.refreshRate, seamless, fromHz = fromHz)
                    markRequest(expectedMode.modeId, AfrRequest.REACHED)
                    return DisplayModeSwitchResult(mode)
                }
            } else {
                stablePolls = 0
            }
            delay(SWITCH_POLL_INTERVAL_MS)
        }

        val fallbackMode = lastMode ?: expectedMode
        Log.w(
            TAG,
            "Display mode polling timed out after ${SWITCH_TIMEOUT_MS}ms, using ${fallbackMode.refreshRate}Hz"
        )
        com.nuvio.tv.core.report.PlaybackRecorder.event(
            com.nuvio.tv.core.report.RecorderEvent.DISPLAY_MODE,
            "timed_out lastHz=${fallbackMode.refreshRate}"
        )
        markRequest(expectedMode.modeId, AfrRequest.TIMED_OUT)
        return DisplayModeSwitchResult(fallbackMode)
    }

    fun cleanupDisplayListener() {
        // Kept for API compatibility with existing call sites.
    }

    fun clearOriginalDisplayMode() {
        originalMode = null
        lastRequest = null
        switchedToOtherSize = false
    }

    private fun markRequest(modeId: Int, result: String) {
        val request = lastRequest ?: return
        if (request.modeId == modeId) lastRequest = request.copy(result = result)
    }

    /** Elapsed-realtime of the last display mode request, for the settle wait. 0 before any. */
    @Volatile var lastSwitchRequestedAtElapsed: Long = 0L
        private set

    /**
     * Android has reached the requested mode. A mode within tolerance counts only once the mode id has left the
     * one active before the request: 59.94 and 60, or 23.976 and 24, are within tolerance of each other.
     */
    internal fun switchReported(
        reportedModeId: Int,
        reportedHz: Float,
        expectedModeId: Int,
        expectedHz: Float,
        fromModeId: Int?
    ): Boolean = reportedModeId == expectedModeId ||
        (reportedModeId != fromModeId && matchesTargetRefresh(reportedHz, expectedHz))

    /**
     * The original mode must be written back when the display is elsewhere, and also when it still shows the
     * original but the window asks for another mode: a switch requested just before leaving would otherwise
     * complete afterwards and stay.
     */
    internal fun restoreNeedsWrite(displayModeId: Int, requestedModeId: Int, targetModeId: Int): Boolean =
        displayModeId != targetModeId || (requestedModeId != 0 && requestedModeId != targetModeId)

    /**
     * Leaving the player: the mode goes back once the film's video decoder has been released (it is released off the
     * player thread, see VideoCodecReleaseGate), so on the AM9 the decoder closes before the HDMI mode changes, as when
     * it was released in place. The wait is off the screen thread and at most [RESTORE_AFTER_DECODER_WAIT_MS]. A
     * mode another film asked for in the meantime is left alone.
     */
    fun restoreOriginalDisplayModeAfterVideoRelease(
        activity: Activity,
        gate: VideoCodecReleaseGate = VideoCodecReleaseGate.shared
    ) {
        if (gate.pendingCount() == 0) {
            if (originalMode != null) Log.i(TAG, "AFR_RESTORE: order=decoder_released_first waitMs=0")
            restoreOriginalDisplayMode(activity)
            return
        }
        val askedAt = lastSwitchRequestedAtElapsed
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val released = gate.awaitPending(RESTORE_AFTER_DECODER_WAIT_MS, who = "afr")
            val waitedMs = android.os.SystemClock.elapsedRealtime() - startedAt
            main.post {
                val activityGone = activity.isFinishing || activity.isDestroyed
                if (!restoreStillWanted(askedAt, lastSwitchRequestedAtElapsed, activityGone)) {
                    if (activityGone) {
                        originalMode = null
                        switchedToOtherSize = false
                        Log.i(TAG, "AFR_RESTORE: skipped, screen gone waitMs=$waitedMs")
                    } else {
                        Log.i(TAG, "AFR_RESTORE: skipped, another film asked for a mode waitMs=$waitedMs")
                    }
                    return@post
                }
                Log.i(
                    TAG,
                    "AFR_RESTORE: order=${if (released) "decoder_released_first" else "decoder_still_releasing"} " +
                        "waitMs=$waitedMs"
                )
                restoreOriginalDisplayMode(activity)
            }
        }, "AfrRestoreWait").apply { isDaemon = true }.start()
    }

    /** A delayed restore runs only when no film asked for a mode since and the activity is still there. */
    internal fun restoreStillWanted(askedAtSchedule: Long, askedNow: Long, activityGone: Boolean): Boolean =
        !activityGone && askedNow == askedAtSchedule

    private const val RESTORE_AFTER_DECODER_WAIT_MS = 500L

    internal data class RestoreChoice(val modeId: Int, val by: String)

    /**
     * A new mode list from the TV renumbers the modes, so the saved id is trusted only while it still names the same
     * size and rate. Otherwise the same mode under its new id, and failing that 0, which hands the choice back to the
     * system.
     */
    internal fun chooseRestoreMode(saved: DisplayModeSpec, offered: List<DisplayModeSpec>): RestoreChoice {
        fun same(mode: DisplayModeSpec) = mode.width == saved.width && mode.height == saved.height &&
            abs(mode.refreshRate - saved.refreshRate) <= RESTORE_RATE_TOLERANCE_HZ
        offered.firstOrNull { it.modeId == saved.modeId && same(it) }?.let { return RestoreChoice(it.modeId, "id") }
        offered.firstOrNull { same(it) }?.let { return RestoreChoice(it.modeId, "match") }
        return RestoreChoice(0, "default")
    }

    private const val RESTORE_RATE_TOLERANCE_HZ = 0.01f

    fun restoreOriginalDisplayMode(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        DisplayRefreshMeter.clear()
        lastRequest = null
        switchedToOtherSize = false
        val saved = originalMode ?: return false

        return try {
            originalMode = null
            val window = activity.window
            if (window == null) {
                Log.i(TAG, "AFR_RESTORE: skipped, no window mode=${saved.modeId}")
                return false
            }
            val display = window.decorView.display
            val choice = if (display == null) {
                RestoreChoice(0, "default_no_display")
            } else {
                chooseRestoreMode(saved, display.supportedModes.map { it.toSpec() })
            }
            val activeModeId = display?.mode?.modeId
            val requested = window.attributes.preferredDisplayModeId
            val needsWrite = if (choice.modeId == 0) {
                requested != 0
            } else {
                restoreNeedsWrite(activeModeId ?: -1, requested, choice.modeId)
            }
            if (needsWrite) {
                cleanupDisplayListener()
                val layoutParams = window.attributes
                layoutParams.preferredDisplayModeId = choice.modeId
                window.attributes = layoutParams
                Log.i(
                    TAG,
                    "AFR_RESTORE: asked mode=${choice.modeId} by=${choice.by} saved=${saved.modeId} " +
                        "${saved.width}x${saved.height}@${saved.refreshRate} from=$activeModeId"
                )
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "AFR_RESTORE: failed", e)
            false
        }
    }

    // An explicit proximity gate for the pre-seed. snapToStandardRate is
    // NOT usable for this test -- an input already equal to a ladder value
    // returns unchanged, so "snap changed the value" cannot distinguish an
    // on-ladder rate from an off-ladder one. Only a rate this close to a known
    // standard is trusted enough to switch the panel before prepare; anything
    // else (a torn/misparsed head, an audio DefaultDuration mistaken for video)
    // is left to the post-prepare track-format path.
    private val STANDARD_RATES = floatArrayOf(
        NTSC_FILM_FPS, CINEMA_24_FPS, 25f, 30000f / 1001f, 30f, 50f, 60000f / 1001f, 60f
    )
    private const val STANDARD_RATE_TOLERANCE_FPS = 0.05f

    internal fun isNearStandardRate(fps: Float): Boolean {
        if (!fps.isFinite() || fps < MIN_AFR_SWITCH_FPS) return false
        for (r in STANDARD_RATES) {
            if (abs(fps - r) <= STANDARD_RATE_TOLERANCE_FPS) return true
        }
        return false
    }

    fun snapToStandardRate(formatFrameRate: Float): Float {
        if (formatFrameRate <= 0f) return formatFrameRate
        return when {
            // Frame durations rounded to whole milliseconds: 42 ms (23.810), 33 ms (30.303), 17 ms (58.824).
            // Each could be either member of its pair; the 1000/1001 rate is by far the common one.
            formatFrameRate in 23.80f..23.82f -> NTSC_FILM_FPS
            formatFrameRate in 30.29f..30.32f -> 30000f / 1001f
            formatFrameRate in 58.81f..58.84f -> 60000f / 1001f
            formatFrameRate in 23.90f..23.988f -> NTSC_FILM_FPS
            formatFrameRate in 23.988f..24.1f -> CINEMA_24_FPS
            formatFrameRate in 24.9f..25.1f -> 25f
            formatFrameRate in 29.90f..29.985f -> 30000f / 1001f
            formatFrameRate in 29.985f..30.1f -> 30f
            formatFrameRate in 49.9f..50.1f -> 50f
            formatFrameRate in 59.9f..59.97f -> 60000f / 1001f
            formatFrameRate in 59.97f..60.1f -> 60f
            else -> formatFrameRate
        }
    }

    // Samples come in decode order. With B-frames that is not presentation order, and the newest samples
    // of any read can be ahead of frames that were never read, so sort and leave those out.
    // skipFirst drops the lowest timestamps after sorting, not the first samples decoded.
    internal fun averageSampleDurationUs(timestampsUs: List<Long>, skipFirst: Int, skipLast: Int): Float? {
        val sorted = timestampsUs.sorted()
        val last = sorted.size - 1 - skipLast
        val intervals = last - skipFirst
        if (intervals < 30) return null
        val average = (sorted[last] - sorted[skipFirst]).toFloat() / intervals
        return average.takeIf { it > 0f }
    }

    private fun snapProbeRateByFrameDuration(measuredFps: Float, averageFrameDurationUs: Float): Float {
        if (measuredFps in 23.5f..24.5f) {
            val frameUs23976 = 1_000_000f / NTSC_FILM_FPS
            val frameUs24 = 1_000_000f / CINEMA_24_FPS
            val diff23976 = abs(averageFrameDurationUs - frameUs23976)
            val diff24 = abs(averageFrameDurationUs - frameUs24)
            val nearestCinema = if (diff23976 <= diff24) NTSC_FILM_FPS else CINEMA_24_FPS
            val nearestDiff = min(diff23976, diff24)

            // If probe timing is reasonably close to cinema cadence, trust frame-duration matching.
            if (nearestDiff <= 120f) {
                return nearestCinema
            }
        }
        return snapToStandardRate(measuredFps)
    }

    private fun isValidVideoFrameRate(frameRate: Float): Boolean {
        return frameRate.isFinite() && frameRate in MIN_VALID_VIDEO_FPS..MAX_VALID_VIDEO_FPS
    }

    private val probeHttpClient by lazy {
        com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(14, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .apply { interceptors().add(0, NativeProbeGate.recorder) }
            .build()
    }

    /** Tiny Range used only to pay cold debrid/CDN TTFB before the real head/tail probe. */
    internal const val AFR_CDN_WARMUP_MAX_BYTES = 262_144L // 256 KiB

    // Coroutine cancellation cannot interrupt blocking OkHttp calls; the probe chain polls this
    // between stages and inside download loops so a cancelled preflight stops downloading.
    internal val NEVER_CANCELLED: () -> Boolean = { false }

    /**
     * Issues a small `bytes=0-(N-1)` GET so TLS + debrid origin spin-up happen on a cheap
     * request. The following 4 MB head / moov tail then reuse the warmed connection pool.
     * Failures are ignored — warmup is best-effort.
     */
    internal fun warmHttpOriginForAfrProbe(
        url: String,
        headers: Map<String, String>,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): Boolean {
        val scheme = parseUriScheme(url)
        if (scheme != "http" && scheme != "https") return false
        if (isCancelled()) return false

        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .header("Range", "bytes=0-${AFR_CDN_WARMUP_MAX_BYTES - 1}")

        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header(
                "User-Agent",
                com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT
            )
        }
        headers.forEach { (k, v) ->
            if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }

        val call = probeHttpClient.newCall(requestBuilder.build())
        return try {
            call.execute().use { response ->
                if (response.code != 206 && response.code != 200) {
                    Log.d(TAG, "AFR CDN warmup skipped (HTTP ${response.code})")
                    return false
                }
                val body = response.body ?: return false
                body.byteStream().use { input ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (total < AFR_CDN_WARMUP_MAX_BYTES) {
                        if (isCancelled()) {
                            call.cancel()
                            return false
                        }
                        val read = input.read(
                            buffer,
                            0,
                            minOf(buffer.size.toLong(), AFR_CDN_WARMUP_MAX_BYTES - total).toInt()
                        )
                        if (read <= 0) break
                        total += read
                    }
                    val warmed = total > 0L
                    if (warmed) {
                        Log.d(TAG, "AFR CDN warmup drained ${total}B (rangeSatisfied=${response.code == 206})")
                    }
                    warmed
                }
            }
        } catch (e: Exception) {
            call.cancel()
            Log.d(TAG, "AFR CDN warmup failed: ${e.message}")
            false
        }
    }

    fun detectFrameRateFromSource(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String> = emptyMap(),
        mimeType: String? = null,
        filename: String? = null
    ): FrameRateDetection? {
        detectFrameRateWithOkHttpProbe(context, sourceUrl, headers, mimeType, filename)?.let { return it }
        detectFrameRateFromNextLib(context, sourceUrl, headers, mimeType, filename)?.let { return it }
        return detectFrameRateFromExtractor(context, sourceUrl, headers)
    }

    fun detectFrameRateFromNextLib(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String> = emptyMap(),
        mimeType: String? = null,
        filename: String? = null
    ): FrameRateDetection? {
        return detectFrameRateWithNextLib(context, sourceUrl, headers, mimeType, filename)
    }

    fun detectFrameRateFromExtractor(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String> = emptyMap(),
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): FrameRateDetection? {
        if (isResolveProxyUrl(sourceUrl)) {
            val embeddedResolveUrl = extractEmbeddedResolveUrl(sourceUrl)
            if (!embeddedResolveUrl.isNullOrBlank()) {
                detectFrameRateWithExtractor(context, embeddedResolveUrl, headers, isCancelled = isCancelled)
                    ?.let { return it }
            }
        }
        return detectFrameRateWithExtractor(context, sourceUrl, headers, isCancelled = isCancelled)
    }

    internal fun isMp4Source(
        sourceUrl: String,
        mimeType: String? = null,
        filename: String? = null
    ): Boolean {
        if (mimeType?.equals(MimeTypes.VIDEO_MP4, ignoreCase = true) == true ||
            mimeType?.equals("video/iso.segment", ignoreCase = true) == true) return true
        if (filename != null) {
            val lower = filename.lowercase(Locale.ROOT)
            if (lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mov")) return true
        }
        val normalized = sourceUrl.substringBefore('?').lowercase(Locale.ROOT)
        return normalized.endsWith(".mp4") || normalized.endsWith(".m4v") || normalized.endsWith(".mov")
    }

    internal fun parseContentRangeTotalLength(contentRangeHeader: String?): Long? {
        if (contentRangeHeader.isNullOrBlank()) return null
        val totalStr = contentRangeHeader.substringAfter('/', missingDelimiterValue = "").trim()
        if (totalStr == "*") return null
        return totalStr.toLongOrNull()?.takeIf { it > 0L }
    }


    internal data class HttpRangeFetchResult(
        val success: Boolean,
        val totalContentLength: Long? = null,
        /** True only when the server honored Range with HTTP 206. */
        val rangeSatisfied: Boolean = false
    )

    internal fun patchMdatHeaderForCompactMp4(targetFile: java.io.File, moovOffset: Long) {
        if (!targetFile.exists() || targetFile.length() < 32) return
        runCatching {
            java.io.RandomAccessFile(targetFile, "rw").use { raf ->
                var pos = 0L
                val fileLen = raf.length()
                while (pos + 8 <= fileLen && pos < moovOffset) {
                    raf.seek(pos)
                    val boxSize32 = raf.readInt().toLong() and 0xFFFFFFFFL
                    val type = ByteArray(4)
                    raf.readFully(type)
                    val typeStr = String(type, Charsets.US_ASCII)

                    val is64Bit = boxSize32 == 1L
                    val actualBoxSize = if (is64Bit) {
                        raf.readLong()
                    } else if (boxSize32 == 0L) {
                        fileLen - pos
                    } else {
                        boxSize32
                    }

                    if (typeStr == "mdat") {
                        val newMdatSize = (moovOffset - pos).coerceAtLeast(8L)
                        raf.seek(pos)
                        if (is64Bit) {
                            raf.writeInt(1)
                            raf.write("mdat".toByteArray(Charsets.US_ASCII))
                            raf.writeLong(newMdatSize)
                        } else {
                            raf.writeInt(newMdatSize.toInt())
                        }
                        Log.d(TAG, "Patched mdat box size to $newMdatSize for compact MP4 probe at pos $pos")
                        break
                    }

                    if (actualBoxSize <= 0) break
                    pos += actualBoxSize
                }
            }
        }
    }

    // Box types a valid MP4/MOV/fMP4 stream can start with: ftyp/styp (ISO BMFF / DASH),
    // moov/moof/sidx (header or segment first), free/skip/wide/pnot (QuickTime padding),
    // mdat (raw QuickTime with moov at the end), uuid (camera vendor boxes).
    private val MP4_LEADING_BOX_TYPES = setOf(
        "ftyp", "styp", "moov", "moof", "sidx", "free", "skip", "wide", "mdat", "pnot", "uuid"
    )

    internal fun hasFtypAtom(file: java.io.File): Boolean {
        if (!file.exists() || file.length() < 8) return false
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(8)
                raf.readFully(bytes)
                val size32 = ((bytes[0].toLong() and 0xFF) shl 24) or
                    ((bytes[1].toLong() and 0xFF) shl 16) or
                    ((bytes[2].toLong() and 0xFF) shl 8) or
                    (bytes[3].toLong() and 0xFF)
                // 0 = box extends to EOF, 1 = 64-bit size follows, otherwise header-inclusive size.
                val sizePlausible = size32 == 0L || size32 == 1L || size32 >= 8L
                val type = String(bytes, 4, 4, java.nio.charset.StandardCharsets.US_ASCII)
                sizePlausible && type in MP4_LEADING_BOX_TYPES
            }
        }.getOrDefault(false)
    }

    /** EBML / Matroska magic at file start (`1A 45 DF A3`) — used for extensionless MKV detection. */
    internal fun hasEbmlHeader(file: java.io.File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(4)
                raf.readFully(bytes)
                bytes[0] == 0x1A.toByte() &&
                    bytes[1] == 0x45.toByte() &&
                    bytes[2] == 0xDF.toByte() &&
                    bytes[3] == 0xA3.toByte()
            }
        }.getOrDefault(false)
    }

    internal fun hasMoovAtom(file: java.io.File): Boolean {
        if (!file.exists() || file.length() < 8) return false
        val fileLength = file.length()
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                // Check head (first 4 MB)
                val headLen = fileLength.coerceAtMost(4_194_304L).toInt()
                val headBytes = ByteArray(headLen)
                raf.seek(0L)
                raf.readFully(headBytes)
                for (i in 0 until headBytes.size - 3) {
                    if (headBytes[i] == 0x6d.toByte() &&
                        headBytes[i + 1] == 0x6f.toByte() &&
                        headBytes[i + 2] == 0x6f.toByte() &&
                        headBytes[i + 3] == 0x76.toByte()
                    ) {
                        return@use true
                    }
                }

                // Check tail (last 32 MB) if file is larger than 4 MB
                if (fileLength > 4_194_304L) {
                    val tailSize = (fileLength - 4_194_304L).coerceAtMost(33_554_432L).toInt()
                    val tailBytes = ByteArray(tailSize)
                    raf.seek(fileLength - tailSize)
                    raf.readFully(tailBytes)
                    for (i in 0 until tailBytes.size - 3) {
                        if (tailBytes[i] == 0x6d.toByte() &&
                            tailBytes[i + 1] == 0x6f.toByte() &&
                            tailBytes[i + 2] == 0x6f.toByte() &&
                            tailBytes[i + 3] == 0x76.toByte()
                        ) {
                            return@use true
                        }
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    fun detectFrameRateWithOkHttpProbe(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String> = emptyMap(),
        mimeType: String? = null,
        filename: String? = null,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): FrameRateDetection? {
        // This probe writes video snippets to a temporary file. Usenet stays
        // memory-backed; use the player's extractor/decoded-format AFR path.
        if (com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(sourceUrl)) return null
        val scheme = parseUriScheme(sourceUrl)
        if (scheme == "data") {
            // Addon-embedded inline HLS playlists (data:...;base64,<m3u8>) cannot be fetched
            // over HTTP; decode the playlist and probe its absolute media segment URLs.
            return detectFrameRateFromHlsPlaylist(
                context = context,
                playlistUrl = sourceUrl,
                headers = headers,
                playlistFile = null,
                isCancelled = isCancelled
            )
        }
        if (scheme != "http" && scheme != "https") return null
        if (isLiveStreamUrl(sourceUrl)) return null

        val targetUrl = if (isResolveProxyUrl(sourceUrl)) {
            extractEmbeddedResolveUrl(sourceUrl)?.takeIf { parseUriScheme(it) == "http" || parseUriScheme(it) == "https" } ?: sourceUrl
        } else {
            sourceUrl
        }

        val tempFile = try {
            java.io.File.createTempFile("afr_probe_", ".tmp", context.cacheDir)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create temp file for AFR probe: ${e.message}")
            return null
        }

        try {
            // Pay cold debrid/CDN TTFB on a tiny Range so the real 4 MB head + moov/Tracks tail
            // run on a warmed origin/connection instead of racing the preflight budget.
            warmHttpOriginForAfrProbe(targetUrl, headers, isCancelled)

            // Pass 1: Head Range Probe (first 4 MB - bytes=0-4194303)
            val headMaxBytes = 4_194_304L + 65_536L
            val headResult = fetchHttpRangeToFile(
                targetUrl, headers, "bytes=0-4194303", headMaxBytes, tempFile, fileOffset = 0L,
                isCancelled = isCancelled
            )
            if (isCancelled()) return null
            val isMp4Detected = isMp4Source(targetUrl, mimeType, filename) || hasFtypAtom(tempFile)
            val isMkvDetected = isMkvSource(targetUrl, mimeType, filename) || hasEbmlHeader(tempFile)

            // HLS playlists carry no container metadata the file probes can read; resolve the
            // playlist to a media segment and measure its timestamps instead. On failure fall
            // through to the regular file probes in case the mime hint was wrong.
            if (isHlsSource(targetUrl, mimeType, filename) || fileStartsWithHlsPlaylist(tempFile)) {
                detectFrameRateFromHlsPlaylist(
                    context = context,
                    playlistUrl = targetUrl,
                    headers = headers,
                    playlistFile = tempFile,
                    isCancelled = isCancelled
                )?.let { return it }
            }

            if (headResult.success && tempFile.length() > 0) {
                // For MP4/MKV files where moov/header is in the first 4MB, probe immediately.
                // If moov is not in the first 4MB (Legacy MP4), skip local probing to save ~4.5s wasted parsing stall.
                //
                // Pass 1 uses a truncated head range only — never run MediaExtractor timestamp
                // sampling here. Sampling ~350 frames on an incomplete MKV/MP4 can hang for the
                // full OkHttp preflight budget and starve NextLib/extractor fallbacks (MPV total
                // AFR await is only ~18s). Declared KEY_FRAME_RATE / NextLib on the head chunk is enough.
                if (isMkvDetected) {
                    val mkvDetection = probeMkvFromHeadAndSparseTracks(
                        context = context,
                        targetUrl = targetUrl,
                        headers = headers,
                        tempFile = tempFile,
                        rangeSatisfied = headResult.rangeSatisfied,
                        isCancelled = isCancelled
                    )
                    if (mkvDetection != null) return mkvDetection
                    Log.d(TAG, "MKV OkHttp probe exhausted; aborting for full-URL NextLib/extractor fallback")
                    return null
                }

                if (!isMp4Detected || hasMoovAtom(tempFile)) {
                    val detection = detectFrameRateFromLocalFile(
                        context = context,
                        file = tempFile,
                        allowTimestampSampling = false
                    )
                    if (detection != null) {
                        Log.d(TAG, "OkHttp AFR probe Pass 1 (head 4MB) succeeded: FPS=${detection.snapped}")
                        return detection
                    }
                } else {
                    Log.d(TAG, "Pass 1 head 4MB does not contain 'moov' atom; proceeding directly to Pass 2 tail probe")
                }
            }

            // Pass 2: Sparse File Head (ftyp) + Tail (moov) for Legacy MP4/MOV
            // Writing tail at fileOffset=tailStart via RandomAccessFile preserves exact MP4 atom offsets (stco/co64) without breaking FFmpeg container parser.
            if (isMp4Detected) {
                if (!headResult.rangeSatisfied) {
                    Log.w(TAG, "CDN did not satisfy Range (no HTTP 206); skipping MP4 tail probe")
                    return null
                }
                if (isCancelled()) return null
                val contentLength = headResult.totalContentLength
                    ?: fetchContentLength(targetUrl, headers, isCancelled)
                if (contentLength > 4_194_304L) {
                    val nextBoxOffset = resolveMp4TailStartAfterMdat(
                        targetUrl = targetUrl,
                        headers = headers,
                        tempFile = tempFile,
                        contentLength = contentLength,
                        isCancelled = isCancelled
                    )
                    if (nextBoxOffset == null || nextBoxOffset >= contentLength) {
                        Log.w(TAG, "MP4 box parsing could not resolve mdat end, aborting probe")
                        return null
                    }
                    val tailStart = nextBoxOffset

                    val tailSizeBytes = contentLength - tailStart
                    // Apply a safety limit (e.g. max 128 MB) to prevent excessive network usage
                    val safeTailSizeBytes = tailSizeBytes.coerceAtMost(134_217_728L)
                    val tailRange = "bytes=$tailStart-${tailStart + safeTailSizeBytes - 1}"
                    val tailMaxBytes = safeTailSizeBytes + 65_536L

                    Log.d(TAG, "OkHttp AFR probe Pass 2 fetching range $tailRange (size: $safeTailSizeBytes bytes)")

                    // Strategy A: Sparse offset file (Head at 0, Tail at original tailStart)
                    // Preserves exact co64/stco sample chunk offsets for Android Stagefright native MPEG4Extractor.
                    // On ext4/f2fs, sparse file takes only 14 MB physical disk space despite 23GB+ reported file length.
                    val usableSpace = runCatching { context.cacheDir.usableSpace }.getOrDefault(0L)
                    if (usableSpace > 50_000_000L) { // Requires only 50 MB usable disk space for 14 MB sparse blocks
                        val tailResultSparse = fetchHttpRangeToFile(
                            targetUrl, headers, tailRange, tailMaxBytes, tempFile, fileOffset = tailStart,
                            isCancelled = isCancelled
                        )
                        if (tailResultSparse.success && tailResultSparse.rangeSatisfied && tempFile.length() > 0) {
                            val detection = detectFrameRateFromLocalFile(context, tempFile)
                            if (detection != null) {
                                Log.d(TAG, "OkHttp AFR probe Pass 2 (sparse head+tail file) succeeded for MP4: FPS=${detection.snapped}")
                                return detection
                            }
                        }
                    }

                    // Strategy B: Compact file fallback (Head 4MB + Tail concatenated)
                    if (isCancelled()) return null
                    tempFile.delete()
                    val headResultCompact = fetchHttpRangeToFile(
                        targetUrl, headers, "bytes=0-4194303", headMaxBytes, tempFile, fileOffset = 0L,
                        isCancelled = isCancelled
                    )
                    if (headResultCompact.success && headResultCompact.rangeSatisfied) {
                        val compactOffset = tempFile.length()
                        val tailResultCompact = fetchHttpRangeToFile(
                            targetUrl, headers, tailRange, tailMaxBytes, tempFile, fileOffset = compactOffset,
                            isCancelled = isCancelled
                        )
                        if (tailResultCompact.success && tailResultCompact.rangeSatisfied && tempFile.length() > 0) {
                            patchMdatHeaderForCompactMp4(tempFile, compactOffset)
                            val detection = detectFrameRateFromLocalFile(context, tempFile)
                            if (detection != null) {
                                Log.d(TAG, "OkHttp AFR probe Pass 2 (compact head+tail file) succeeded for MP4: FPS=${detection.snapped}")
                                return detection
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "OkHttp AFR probe failed: ${e.message}")
        } finally {
            runCatching { tempFile.delete() }
        }
        return null
    }

    /**
     * MKV OkHttp path:
     * 1) Truncate torn EBML at the last complete Segment child, probe locally (no sample loop)
     * 2) If Tracks is missing/incomplete and CDN supports Range, SeekHead-sparse-fetch Tracks
     */
    internal fun probeMkvFromHeadAndSparseTracks(
        context: Context,
        targetUrl: String,
        headers: Map<String, String>,
        tempFile: java.io.File,
        rangeSatisfied: Boolean,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): FrameRateDetection? {
        val layout = MatroskaAfrProbe.analyzeHead(tempFile)
        if (layout != null) {
            val before = tempFile.length()
            val truncated = MatroskaAfrProbe.truncateToSafePrefix(tempFile, layout)
            if (truncated != null && truncated < before) {
                Log.d(TAG, "MKV safe EBML truncate: $before -> $truncated bytes")
            }
            // Attachment-heavy releases push the first Cluster tens of MB in, far past the head
            // window, and a Cluster-less head makes demuxers discard the Tracks they just parsed.
            if (truncated != null && layout.tracksCompleteInPrefix && !layout.clusterInPrefix) {
                val patched = MatroskaAfrProbe.appendStubClusterForHeadProbe(
                    file = tempFile,
                    layout = layout,
                    contentEnd = truncated
                )
                if (patched != null) {
                    Log.d(TAG, "MKV head has no Cluster; appended stub Cluster (length=$patched)")
                } else {
                    Log.w(TAG, "MKV head has no Cluster and stub Cluster patch failed")
                }
            }
        }

        detectFrameRateFromLocalFile(
            context = context,
            file = tempFile,
            allowTimestampSampling = allowMkvLocalTimestampSampling(tempFile)
        )?.let { detection ->
            Log.d(TAG, "OkHttp AFR MKV Pass 1 (safe head) succeeded: FPS=${detection.snapped}")
            return detection
        }

        if (!rangeSatisfied) {
            Log.w(TAG, "CDN did not satisfy Range (no HTTP 206); skipping MKV Tracks sparse probe")
            return null
        }

        val tracksOffset = layout?.tracksAbsoluteOffset
        if (tracksOffset == null || tracksOffset < 0L) {
            Log.d(TAG, "MKV SeekHead did not resolve Tracks offset; skipping sparse probe")
            return null
        }

        // Tracks already fully in the safe prefix but NextLib still failed — sparse won't help
        // (likely missing DefaultDuration). Fall through to full-URL fallbacks.
        if (layout.tracksCompleteInPrefix) {
            Log.d(TAG, "MKV Tracks already complete in head but FPS not found; skipping sparse probe")
            return null
        }

        val usableSpace = runCatching { context.cacheDir.usableSpace }.getOrDefault(0L)
        if (usableSpace < 50_000_000L) {
            Log.w(TAG, "Insufficient cache space for MKV sparse Tracks probe")
            return null
        }

        // Peek Tracks header to learn exact element size, then fetch the full element (capped).
        if (isCancelled()) return null
        val peekBytes = 64L
        val peekFile = java.io.File(tempFile.parentFile, "afr_mkv_tracks_peek_${tempFile.name}")
        try {
            val peekResult = fetchHttpRangeToFile(
                url = targetUrl,
                headers = headers,
                rangeHeader = "bytes=$tracksOffset-${tracksOffset + peekBytes - 1}",
                maxBytes = peekBytes,
                targetFile = peekFile,
                fileOffset = 0L,
                isCancelled = isCancelled
            )
            if (!peekResult.success || !peekResult.rangeSatisfied || peekFile.length() < 4L) {
                Log.w(TAG, "MKV Tracks header peek failed")
                return null
            }
            val peekBuf = peekFile.readBytes()
            val tracksHeader = MatroskaAfrProbe.readElementFromBufferStart(peekBuf, tracksOffset)
            if (tracksHeader == null || tracksHeader.id != MatroskaAfrProbe.ID_TRACKS || tracksHeader.unknownSize) {
                Log.w(TAG, "MKV Tracks peek did not yield a sized Tracks element")
                return null
            }
            val tracksTotalSize = tracksHeader.headerSize + tracksHeader.dataSize
            if (tracksTotalSize <= 0L || tracksTotalSize > MatroskaAfrProbe.MAX_TRACKS_FETCH_BYTES) {
                Log.w(TAG, "MKV Tracks element size $tracksTotalSize outside probe limits")
                return null
            }

            // Keep the safe prefix at 0, then append Tracks contiguously at EOF. Writing at the
            // remote absolute offset creates a sparse hole that breaks Matroska demuxers.
            if (layout != null && layout.safePrefixLength > 0L && tempFile.length() > layout.safePrefixLength) {
                MatroskaAfrProbe.truncateToSafePrefix(tempFile, layout)
            }
            val tracksWriteOffset = tempFile.length()

            val tracksRange = "bytes=$tracksOffset-${tracksOffset + tracksTotalSize - 1}"
            Log.d(TAG, "OkHttp AFR MKV Pass 2 fetching Tracks range $tracksRange (append at $tracksWriteOffset)")
            val tracksResult = fetchHttpRangeToFile(
                url = targetUrl,
                headers = headers,
                rangeHeader = tracksRange,
                maxBytes = tracksTotalSize + 4_096L,
                targetFile = tempFile,
                fileOffset = tracksWriteOffset,
                isCancelled = isCancelled
            )
            if (!tracksResult.success || !tracksResult.rangeSatisfied) {
                Log.w(TAG, "MKV Tracks sparse fetch failed")
                return null
            }

            // Same rule as Pass 1: a Cluster-less file makes demuxers discard the Tracks they
            // just parsed, so terminate the sparse file with a stub Cluster + patched Segment size.
            if (!layout.clusterInPrefix) {
                val patched = MatroskaAfrProbe.appendStubClusterForHeadProbe(
                    file = tempFile,
                    layout = layout,
                    contentEnd = tempFile.length()
                )
                if (patched != null) {
                    Log.d(TAG, "MKV sparse Tracks file has no Cluster; appended stub Cluster (length=$patched)")
                } else {
                    Log.w(TAG, "MKV sparse Tracks stub Cluster patch failed")
                }
            }

            detectFrameRateFromLocalFile(
                context = context,
                file = tempFile,
                allowTimestampSampling = allowMkvLocalTimestampSampling(tempFile)
            )?.let { detection ->
                Log.d(TAG, "OkHttp AFR MKV Pass 2 (sparse Tracks) succeeded: FPS=${detection.snapped}")
                return detection
            }
        } finally {
            runCatching { peekFile.delete() }
        }
        return null
    }

    /**
     * Result of walking top-level MP4 boxes looking for the end of 'mdat'.
     * [NeedHeaderAt] means the next box header lies past the bytes currently present in the
     * local probe file (common when a large 'free'/'uuid' precedes 'mdat' and exceeds the
     * 4 MB head window) — caller should Range-peek ~64 bytes at [offset] and resume.
     */
    internal sealed class Mp4MdatWalkResult {
        data class Found(val mdatEnd: Long) : Mp4MdatWalkResult()
        data class NeedHeaderAt(val offset: Long) : Mp4MdatWalkResult()
        data object Failed : Mp4MdatWalkResult()
    }

    /**
     * Resolves the byte offset where the box after 'mdat' begins (typically 'moov').
     * Continues past non-mdat boxes whose payload is not in the local head by header-only skip,
     * peeking remote headers when needed.
     */
    private fun resolveMp4TailStartAfterMdat(
        targetUrl: String,
        headers: Map<String, String>,
        tempFile: java.io.File,
        contentLength: Long,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): Long? {
        var startPos = 0L
        var lastPeekAt = -1L
        repeat(12) {
            if (isCancelled()) return null
            when (val walk = walkMp4BoxesForMdatEnd(tempFile, contentLength, startPos)) {
                is Mp4MdatWalkResult.Found -> {
                    Log.d(TAG, "MP4 mdat end resolved at ${walk.mdatEnd}")
                    return walk.mdatEnd
                }
                is Mp4MdatWalkResult.Failed -> {
                    Log.w(TAG, "MP4 box walk failed to resolve mdat end")
                    return null
                }
                is Mp4MdatWalkResult.NeedHeaderAt -> {
                    val peekAt = walk.offset
                    if (peekAt < 0L || peekAt >= contentLength) return null
                    // Same offset after a successful peek means the server returned fewer bytes
                    // than the box header needs; re-requesting would repeat identically.
                    if (peekAt == lastPeekAt) {
                        Log.w(TAG, "MP4 header peek at $peekAt made no progress; aborting")
                        return null
                    }
                    lastPeekAt = peekAt
                    val peekLen = 64L
                    val peekEnd = minOf(peekAt + peekLen - 1L, contentLength - 1L)
                    Log.d(TAG, "MP4 box walk needs header peek at $peekAt")
                    val peekResult = fetchHttpRangeToFile(
                        url = targetUrl,
                        headers = headers,
                        rangeHeader = "bytes=$peekAt-$peekEnd",
                        maxBytes = peekLen,
                        targetFile = tempFile,
                        fileOffset = peekAt,
                        isCancelled = isCancelled
                    )
                    if (!peekResult.success || !peekResult.rangeSatisfied) {
                        Log.w(TAG, "MP4 header peek failed at $peekAt")
                        return null
                    }
                    startPos = peekAt
                }
            }
        }
        Log.w(TAG, "MP4 box walk exceeded peek budget without resolving mdat end")
        return null
    }

    /**
     * Parses top-level MP4 boxes to find the end offset of 'mdat'.
     * Non-mdat boxes may be skipped using only their header size even when the payload is not
     * present locally (e.g. multi-MB 'free' padding larger than the 4 MB head window).
     */
    internal fun walkMp4BoxesForMdatEnd(
        file: java.io.File,
        contentLength: Long,
        startPos: Long = 0L
    ): Mp4MdatWalkResult {
        if (!file.exists() || contentLength <= 0L) return Mp4MdatWalkResult.Failed
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                var pos = startPos.coerceAtLeast(0L)
                repeat(64) {
                    if (pos >= contentLength) return@use Mp4MdatWalkResult.Failed
                    if (pos + 8L > fileLen) return@use Mp4MdatWalkResult.NeedHeaderAt(pos)

                    raf.seek(pos)
                    val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
                    val typeBytes = ByteArray(4)
                    raf.readFully(typeBytes)
                    val type = String(typeBytes, java.nio.charset.StandardCharsets.US_ASCII)

                    val headerSize: Int
                    val boxSize: Long
                    when {
                        size32 == 1L -> {
                            if (pos + 16L > fileLen) return@use Mp4MdatWalkResult.NeedHeaderAt(pos)
                            val size64 = raf.readLong()
                            headerSize = 16
                            boxSize = size64
                        }
                        size32 == 0L -> {
                            headerSize = 8
                            boxSize = contentLength - pos
                        }
                        else -> {
                            headerSize = 8
                            boxSize = size32
                        }
                    }

                    if (boxSize < headerSize.toLong()) return@use Mp4MdatWalkResult.Failed

                    if (type == "mdat") {
                        val mdatEnd = pos + boxSize
                        return@use if (mdatEnd in (pos + headerSize.toLong())..contentLength) {
                            Mp4MdatWalkResult.Found(mdatEnd)
                        } else {
                            Mp4MdatWalkResult.Failed
                        }
                    }

                    // Header-only skip: payload need not be present in the local probe file.
                    pos += boxSize
                    if (pos < contentLength && pos + 8L > fileLen) {
                        return@use Mp4MdatWalkResult.NeedHeaderAt(pos)
                    }
                }
                Mp4MdatWalkResult.Failed
            }
        }.getOrDefault(Mp4MdatWalkResult.Failed)
    }

    /**
     * Parses top-level MP4 boxes from a local head file to determine the end offset of the 'mdat'
     * box. This allows pinpointing the start of the next box (typically 'moov') for tail range probing.
     * Returns null when the mdat header is not present locally (use [walkMp4BoxesForMdatEnd] + peek).
     */
    internal fun findNextBoxOffsetAfterMdat(file: java.io.File, contentLength: Long): Long? {
        return when (val walk = walkMp4BoxesForMdatEnd(file, contentLength)) {
            is Mp4MdatWalkResult.Found -> walk.mdatEnd
            else -> null
        }
    }

    internal fun fetchHttpRangeToFile(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String,
        maxBytes: Long,
        targetFile: java.io.File,
        fileOffset: Long = 0L,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): HttpRangeFetchResult {
        if (isCancelled()) return HttpRangeFetchResult(success = false)
        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .header("Range", rangeHeader)

        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
        }

        headers.forEach { (k, v) ->
            if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }

        val call = probeHttpClient.newCall(requestBuilder.build())
        return try {
            call.execute().use { response ->
                if (response.code != 206 && response.code != 200) {
                    Log.w(TAG, "fetchHttpRangeToFile server did not return 200/206 Content (code=${response.code})")
                    return HttpRangeFetchResult(success = false)
                }
                val totalLength = parseContentRangeTotalLength(response.header("Content-Range"))
                    ?: response.header("Content-Length")?.toLongOrNull()

                val body = response.body ?: return HttpRangeFetchResult(success = false)
                body.byteStream().use { input ->
                    java.io.RandomAccessFile(targetFile, "rw").use { raf ->
                        if (fileOffset > 0L) {
                            raf.seek(fileOffset)
                        }
                        val buffer = ByteArray(8192)
                        var totalRead = 0L
                        while (totalRead < maxBytes) {
                            if (isCancelled()) {
                                call.cancel()
                                return HttpRangeFetchResult(success = false)
                            }
                            val toRead = minOf(buffer.size.toLong(), maxBytes - totalRead).toInt()
                            val bytesRead = input.read(buffer, 0, toRead)
                            if (bytesRead <= 0) break
                            raf.write(buffer, 0, bytesRead)
                            totalRead += bytesRead
                        }
                        HttpRangeFetchResult(
                            success = totalRead > 0,
                            totalContentLength = totalLength,
                            rangeSatisfied = response.code == 206
                        )
                    }
                }
            }
        } catch (e: Exception) {
            call.cancel()
            Log.w(TAG, "fetchHttpRangeToFile failed for url=${url.redactedUrlForLog()} range=$rangeHeader: ${e.message}")
            HttpRangeFetchResult(success = false)
        }
    }

    internal fun fetchContentLength(
        url: String,
        headers: Map<String, String>,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): Long {
        if (isCancelled()) return -1L
        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .head()

        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
        }

        headers.forEach { (k, v) ->
            if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }

        val call = probeHttpClient.newCall(requestBuilder.build())
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) return -1L
                response.header("Content-Length")?.toLongOrNull() ?: -1L
            }
        } catch (_: Exception) {
            call.cancel()
            -1L
        }
    }

    private fun allowMkvLocalTimestampSampling(file: java.io.File): Boolean {
        val layout = MatroskaAfrProbe.analyzeHead(file) ?: return false
        return layout.clusterInPrefix
    }

    internal fun detectFrameRateFromLocalFile(
        context: Context,
        file: java.io.File,
        allowTimestampSampling: Boolean = true,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): FrameRateDetection? {
        if (isCancelled()) return null
        detectFrameRateWithNextLibFromLocalFile(context, file)?.let {
            return if (localFileInterlaced(file)) it.copy(interlaced = true) else it
        }

        return detectFrameRateWithExtractor(
            context = context,
            sourceUrl = file.absolutePath,
            headers = emptyMap(),
            allowTimestampSampling = allowTimestampSampling,
            isCancelled = isCancelled
        )
    }

    private const val INTERLACE_HEAD_BYTES = 4 * 1024 * 1024

    private fun localFileInterlaced(file: java.io.File): Boolean {
        if (hasEbmlHeader(file)) {
            val fromHead = runCatching {
                val size = minOf(file.length(), INTERLACE_HEAD_BYTES.toLong()).toInt()
                val head = ByteArray(size)
                java.io.RandomAccessFile(file, "r").use { it.readFully(head) }
                MatroskaAfrProbe.videoInterlaceFromHead(head)
            }.getOrNull()
            if (fromHead != null) return fromHead
        }
        return runCatching {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                    .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                    ?.let { mediaFormatInterlaced(it) } == true
            } finally {
                extractor.release()
            }
        }.getOrDefault(false)
    }

    private fun mediaFormatInterlaced(format: android.media.MediaFormat): Boolean {
        val mime = format.getString(android.media.MediaFormat.KEY_MIME)
        val setup = listOf("csd-0", "csd-1").mapNotNull { key ->
            runCatching { format.getByteBuffer(key) }.getOrNull()?.let { buffer ->
                val copy = buffer.duplicate()
                copy.rewind()
                ByteArray(copy.remaining()).also { copy.get(it) }
            }
        }
        return VideoInterlace.isInterlaced(mime, setup)
    }

    internal fun detectFrameRateWithNextLibFromLocalFile(
        context: Context,
        file: java.io.File
    ): FrameRateDetection? {
        try {
            val uri = Uri.fromFile(file)
            val mediaInfo = MediaInfoBuilder().from(context = context, uri = uri).build()
            if (mediaInfo != null) {
                try {
                    val video = mediaInfo.videoStream
                    if (video != null) {
                        val measured = video.frameRate.toFloat()
                        if (isValidVideoFrameRate(measured)) {
                            return FrameRateDetection(
                                raw = measured,
                                snapped = snapToStandardRate(measured),
                                videoWidth = video.frameWidth.takeIf { it > 0 },
                                videoHeight = video.frameHeight.takeIf { it > 0 }
                            )
                        }
                    }
                } finally {
                    runCatching { mediaInfo.release() }
                }
            }
        } catch (e: Throwable) {
            Log.d(TAG, "Local NextLib probe failed: ${e.message}")
        }
        return null
    }

    private fun detectFrameRateWithNextLib(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String>,
        mimeType: String? = null,
        filename: String? = null
    ): FrameRateDetection? {
        if (!shouldUseNextLibProbe(sourceUrl, headers, mimeType, filename)) return null

        val embeddedResolveUrl = extractEmbeddedResolveUrl(sourceUrl)
        val shouldPreferEmbedded = isResolveProxyUrl(sourceUrl)
        val candidates = buildList {
            if (shouldPreferEmbedded && !embeddedResolveUrl.isNullOrBlank() && embeddedResolveUrl != sourceUrl) {
                add(embeddedResolveUrl)
                add(sourceUrl)
                return@buildList
            }

            add(sourceUrl)
            if (!embeddedResolveUrl.isNullOrBlank() && embeddedResolveUrl != sourceUrl) {
                add(embeddedResolveUrl)
            }
        }

        candidates.forEach { candidateUrl ->
            var mediaInfo: MediaInfo? = null
            try {
                val uri = Uri.parse(NativeProbeGate.addressForNextLib(candidateUrl) ?: return@forEach)
                val builder = MediaInfoBuilder().from(context = context, uri = uri)
                mediaInfo = builder.build() ?: return@forEach

                val video = mediaInfo.videoStream ?: return@forEach
                val measured = video.frameRate.toFloat()
                if (!isValidVideoFrameRate(measured)) return@forEach

                return FrameRateDetection(
                    raw = measured,
                    snapped = snapToStandardRate(measured),
                    videoWidth = video.frameWidth.takeIf { it > 0 },
                    videoHeight = video.frameHeight.takeIf { it > 0 }
                )
            } catch (e: Throwable) {
                Log.w(TAG, "NextLib frame rate probe failed: ${e.message}")
            } finally {
                runCatching { mediaInfo?.release() }
            }
        }
        return null
    }

    /** Hard deadline after which a stuck extractor probe is force-released. */
    private const val EXTRACTOR_PROBE_HARD_DEADLINE_MS = 6_000L

    private fun detectFrameRateWithExtractor(
        context: Context,
        sourceUrl: String,
        headers: Map<String, String>,
        allowTimestampSampling: Boolean = true,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): FrameRateDetection? {
        if (NativeProbeGate.checkedAddress(sourceUrl) == null) return null
        val safeHeaders = headers
        val extractor = MediaExtractor()
        // MediaExtractor.setDataSource() is a blocking native call
        // that cooperative withTimeoutOrNull cancellation cannot interrupt. On a
        // non-faststart MP4 (moov atom at the tail) it reads toward end-of-file
        // and can block for minutes. Releasing the extractor from a
        // watchdog thread aborts the native open, making the probe budget real.
        val probeFinished = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = Thread({
            try {
                Thread.sleep(EXTRACTOR_PROBE_HARD_DEADLINE_MS)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (!probeFinished.get()) {
                Log.w(TAG, "AFR extractor probe exceeded ${EXTRACTOR_PROBE_HARD_DEADLINE_MS} ms; force-releasing extractor")
                try {
                    extractor.release()
                } catch (_: Throwable) {
                }
            }
        }, "afr-probe-watchdog").apply {
            isDaemon = true
            start()
        }
        return try {
            val uri = Uri.parse(sourceUrl)
            when (uri.scheme?.lowercase()) {
                "http", "https" -> extractor.setDataSource(sourceUrl, safeHeaders)
                else -> extractor.setDataSource(context, uri, safeHeaders)
            }

            var videoTrackIndex = -1
            var videoFormat: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME)
                if (mime?.startsWith("video/") == true) {
                    videoTrackIndex = i
                    videoFormat = format
                    break
                }
            }
            if (videoTrackIndex < 0) return null

            val detectedVideoWidth = videoFormat
                ?.takeIf { it.containsKey(android.media.MediaFormat.KEY_WIDTH) }
                ?.runCatching { getInteger(android.media.MediaFormat.KEY_WIDTH) }
                ?.getOrNull()
                ?.takeIf { it > 0 }
            val detectedVideoHeight = videoFormat
                ?.takeIf { it.containsKey(android.media.MediaFormat.KEY_HEIGHT) }
                ?.runCatching { getInteger(android.media.MediaFormat.KEY_HEIGHT) }
                ?.getOrNull()
                ?.takeIf { it > 0 }

            val interlaced = videoFormat?.let { runCatching { mediaFormatInterlaced(it) }.getOrDefault(false) } == true
            val declaredFrameRate = videoFormat
                ?.takeIf { it.containsKey(android.media.MediaFormat.KEY_FRAME_RATE) }
                ?.runCatching { getFloat(android.media.MediaFormat.KEY_FRAME_RATE) }
                ?.getOrNull()
            if (declaredFrameRate != null && isValidVideoFrameRate(declaredFrameRate)) {
                return FrameRateDetection(
                    raw = declaredFrameRate,
                    snapped = snapToStandardRate(declaredFrameRate),
                    videoWidth = detectedVideoWidth,
                    videoHeight = detectedVideoHeight,
                    interlaced = interlaced
                )
            }

            // Truncated OkHttp head probes must not enter the sample loop — it can block for seconds
            // on incomplete MKV/MP4 containers and exhaust the AFR preflight budget.
            if (!allowTimestampSampling) return null

            extractor.selectTrack(videoTrackIndex)
            val timestamps = ArrayList<Long>(400)
            val ignoreSamples = 3
            val targetSamples = 350 + ignoreSamples

            while (timestamps.size < targetSamples) {
                if (isCancelled()) return null
                val ts = extractor.sampleTime
                if (ts < 0) break
                timestamps.add(ts)
                if (!extractor.advance()) break
            }

            val averageFrameDurationUs =
                averageSampleDurationUs(timestamps, ignoreSamples, TIMESTAMP_REORDER_MARGIN) ?: return null

            val measured = 1_000_000f / averageFrameDurationUs
            if (!isValidVideoFrameRate(measured)) return null

            FrameRateDetection(
                raw = measured,
                snapped = snapProbeRateByFrameDuration(measured, averageFrameDurationUs),
                videoWidth = detectedVideoWidth,
                videoHeight = detectedVideoHeight,
                interlaced = interlaced
            )
        } catch (e: Exception) {
            Log.w(TAG, "Frame rate probe failed: ${e.message}")
            null
        } finally {
            probeFinished.set(true)
            watchdog.interrupt()
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HLS frame-rate probing
    //
    // m3u8 playlists expose no frame rate and the playlist bytes themselves are not media.
    // Resolve master -> media playlist -> first clear segment, then measure the frame rate
    // from the segment: MPEG-TS via PES PTS timestamps (works even for SAMPLE-AES, whose PES
    // headers stay cleartext), fMP4 via the local NextLib/MediaExtractor probes.
    // ─────────────────────────────────────────────────────────────────────────

    internal data class HlsMediaSegment(
        val uri: String,
        val byteRangeStart: Long?,
        val byteRangeLength: Long?,
        val sequenceNumber: Long,
        val keyMethod: String?,
        val keyUri: String?,
        val keyIv: String?
    ) {
        val aes128Encrypted: Boolean get() = keyMethod == "AES-128"
    }

    internal data class HlsMediaPlaylist(
        val segments: List<HlsMediaSegment>,
        val initUri: String?,
        val initByteRangeStart: Long? = null,
        val initByteRangeLength: Long? = null,
        val live: Boolean = false
    )

    internal fun HlsMediaPlaylist.segmentsToProbe(): List<HlsMediaSegment> =
        if (live) segments.takeLast(HLS_MAX_SEGMENTS_TO_PROBE).asReversed()
        else segments.take(HLS_MAX_SEGMENTS_TO_PROBE)

    internal fun isHlsSource(
        sourceUrl: String,
        mimeType: String? = null,
        filename: String? = null
    ): Boolean {
        if (!mimeType.isNullOrBlank()) {
            val normalized = mimeType.lowercase(Locale.ROOT)
            if (normalized.contains("mpegurl") || normalized.contains("m3u8")) return true
        }
        filename?.lowercase(Locale.ROOT)?.let {
            if (it.endsWith(".m3u8") || it.endsWith(".m3u")) return true
        }
        val normalized = sourceUrl.substringBefore('?').lowercase(Locale.ROOT)
        if (normalized.startsWith("data:")) {
            val meta = normalized.substringBefore(',')
            return meta.contains("mpegurl") || meta.contains(".m3u8")
        }
        return normalized.endsWith(".m3u8") || normalized.endsWith(".m3u")
    }

    internal fun FrameRateDetection.withFallbackVideoSize(
        width: Int?,
        height: Int?
    ): FrameRateDetection {
        if (hasValidVideoSize(videoWidth, videoHeight)) return this
        val validWidth = width?.takeIf { it > 0 } ?: return this
        val validHeight = height?.takeIf { it > 0 } ?: return this
        return copy(videoWidth = validWidth, videoHeight = validHeight)
    }

    /**
     * Decodes an inline `data:` URI carrying an HLS playlist, e.g. addon-embedded
     * `data:application/vnd.apple.mpegurl;...;base64,<m3u8>`. Returns the playlist text only
     * when the payload actually is an #EXTM3U playlist.
     */
    internal fun decodeInlineHlsPlaylist(dataUri: String): String? {
        if (!dataUri.startsWith("data:", ignoreCase = true)) return null
        val comma = dataUri.indexOf(',')
        if (comma <= "data:".length || comma >= dataUri.lastIndex) return null
        val meta = dataUri.substring("data:".length, comma)
        val params = meta.split(';')
        val rawPayload = dataUri.substring(comma + 1)
        // base64 inflates ~4/3 over the raw playlist (and percent-encoding up to 3x); cap up front.
        if (rawPayload.length.toLong() > HLS_PLAYLIST_MAX_BYTES * 2) return null
        val text = if (params.any { it.trim().equals("base64", ignoreCase = true) }) {
            // Strip any URI fragment (never valid in base64) and percent-decode %3D/%2F/%2B
            // like ExoPlayer's Uri.getSchemeSpecificPart() does before base64 decoding.
            val payload = rawPayload.substringBefore('#')
            val normalizedPayload = if ('%' in payload) {
                percentDecodeDataUriPayload(payload)?.let { String(it, Charsets.US_ASCII) }
                    ?: return null
            } else {
                payload
            }
            val bytes = normalizedPayload.decodeBase64()?.toByteArray() ?: return null
            String(bytes, Charsets.UTF_8)
        } else {
            percentDecodeDataUriPayload(rawPayload)?.let { String(it, Charsets.UTF_8) } ?: return null
        }
        val normalized = text.trimStart { it <= ' ' || it == '\uFEFF' }
        return normalized.takeIf { it.startsWith("#EXTM3U") }
    }

    /**
     * Minimal percent-decoder for `data:` URI payloads. Only %XX escapes are expanded;
     * '+' is left untouched (it is a literal plus in data URIs and base64, not a space).
     */
    private fun percentDecodeDataUriPayload(payload: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream(payload.length)
        var i = 0
        while (i < payload.length) {
            val c = payload[i]
            if (c == '%') {
                if (i + 2 >= payload.length) return null
                val value = payload.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                out.write(value)
                i += 3
            } else {
                if (c.code > 0x7F) return null
                out.write(c.code)
                i++
            }
        }
        return out.toByteArray()
    }

    private fun looksLikeHlsPlaylistText(text: String): Boolean {
        return text.trimStart { it <= ' ' || it == '\uFEFF' }.startsWith("#EXTM3U")
    }

    private fun fileStartsWithHlsPlaylist(file: java.io.File): Boolean {
        if (!file.exists() || file.length() < 7L) return false
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(32)
                val read = raf.read(bytes)
                if (read <= 0) return false
                looksLikeHlsPlaylistText(String(bytes, 0, read, Charsets.UTF_8))
            }
        }.getOrDefault(false)
    }

    private fun readPlaylistTextIfPlaylist(file: java.io.File): String? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val length = file.length().coerceAtMost(HLS_PLAYLIST_MAX_BYTES)
            java.io.RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(length.toInt())
                raf.readFully(bytes)
                String(bytes, Charsets.UTF_8).takeIf {
                    looksLikeHlsPlaylistText(it)
                }
            }
        }.getOrNull()
    }

    /**
     * Range GET returning raw bytes (unlike [fetchHttpRangeToFile] which streams to disk).
     * A server that ignores Range (HTTP 200) is only acceptable when the requested range
     * starts at 0 — the response body is then the file prefix we wanted anyway.
     */
    private fun fetchHttpRangeBytes(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String,
        maxBytes: Long,
        isCancelled: () -> Boolean
    ): ByteArray? {
        if (isCancelled()) return null
        val rangeStart = rangeHeader.substringAfter("bytes=", "")
            .substringBefore('-').toLongOrNull() ?: return null
        val request = try {
            val requestBuilder = okhttp3.Request.Builder()
                .url(url)
                .header("Range", rangeHeader)
            if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                requestBuilder.header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
            headers.forEach { (k, v) ->
                if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                    requestBuilder.header(k, v)
                }
            }
            requestBuilder.build()
        } catch (_: Exception) {
            return null
        }
        val call = probeHttpClient.newCall(request)
        return try {
            call.execute().use { response ->
                val acceptable = response.code == 206 || (response.code == 200 && rangeStart == 0L)
                if (!acceptable) return null
                val body = response.body ?: return null
                body.byteStream().use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (total < maxBytes) {
                        if (isCancelled()) {
                            call.cancel()
                            return null
                        }
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), maxBytes - total).toInt())
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
            }
        } catch (e: Exception) {
            call.cancel()
            null
        }
    }

    private fun fetchHttpGetBytes(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        isCancelled: () -> Boolean = NEVER_CANCELLED
    ): ByteArray? {
        if (isCancelled()) return null
        val request = try {
            val requestBuilder = okhttp3.Request.Builder().url(url)
            if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                requestBuilder.header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
            headers.forEach { (k, v) ->
                if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                    requestBuilder.header(k, v)
                }
            }
            requestBuilder.build()
        } catch (_: Exception) {
            return null
        }
        val call = probeHttpClient.newCall(request)
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "fetchHttpGetBytes server returned ${response.code} for host=${parseUriHost(url)}")
                    return null
                }
                val body = response.body ?: return null
                body.byteStream().use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (total < maxBytes) {
                        if (isCancelled()) {
                            call.cancel()
                            return null
                        }
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), maxBytes - total).toInt())
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
            }
        } catch (e: Exception) {
            call.cancel()
            Log.w(TAG, "fetchHttpGetBytes failed for host=${parseUriHost(url)}: ${e.message}")
            null
        }
    }

    internal fun resolvePlaylistUri(base: String, ref: String): String {
        if (ref.startsWith("http://", ignoreCase = true) ||
            ref.startsWith("https://", ignoreCase = true)
        ) {
            return ref
        }
        if (ref.startsWith("//")) {
            // Protocol-relative ref. URI.resolve against an opaque base (e.g. a data:
            // playlist) returns "//host/path" unchanged, which no fetcher can use.
            val scheme = if (base.startsWith("http://", ignoreCase = true)) "http" else "https"
            return "$scheme:$ref"
        }
        return try {
            val resolved = java.net.URI(base).resolve(ref).toString()
            if (resolved.isNotBlank()) resolved else fallbackResolvePlaylistUri(base, ref)
        } catch (_: Exception) {
            fallbackResolvePlaylistUri(base, ref)
        }
    }

    private fun fallbackResolvePlaylistUri(base: String, ref: String): String {
        return when {
            ref.startsWith("//") -> {
                val scheme = base.substringBefore("://", missingDelimiterValue = "https")
                "$scheme:$ref"
            }
            ref.startsWith('/') -> {
                val schemeEnd = base.indexOf("://")
                if (schemeEnd > 0) base.substring(0, schemeEnd + 3) +
                    base.substring(schemeEnd + 3).substringBefore('/') + ref
                else ref
            }
            else -> base.substringBeforeLast('/', missingDelimiterValue = "")
                .substringBefore('?') + "/" + ref
        }
    }

    internal fun isHlsMasterPlaylist(playlist: String): Boolean {
        return playlist.lineSequence().any {
            it.trimStart().startsWith("#EXT-X-STREAM-INF") ||
                it.trimStart().startsWith("#EXT-X-I-FRAME-STREAM-INF")
        }
    }

    internal data class HlsMasterVariant(
        val uri: String,
        val bandwidth: Long,
        val frameRate: Float?,
        val width: Int?,
        val height: Int?
    )

    internal fun parseHlsMasterVariant(playlist: String): HlsMasterVariant? {
        var bestBandwidth = -1L
        var best: HlsMasterVariant? = null
        var pendingBandwidth = -1L
        var pendingFrameRate: Float? = null
        var pendingWidth: Int? = null
        var pendingHeight: Int? = null
        var hasPendingVariant = false
        for (rawLine in playlist.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                pendingBandwidth = Regex("(?<![A-Z-])BANDWIDTH=(\\d+)")
                    .find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
                pendingFrameRate = Regex("(?<![A-Z-])FRAME-RATE=([0-9]+(?:\\.[0-9]+)?)")
                    .find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull()
                val resolution = Regex("(?<![A-Z-])RESOLUTION=(\\d+)x(\\d+)")
                    .find(line)?.groupValues
                pendingWidth = resolution?.getOrNull(1)?.toIntOrNull()
                pendingHeight = resolution?.getOrNull(2)?.toIntOrNull()
                hasPendingVariant = true
            } else if (line.startsWith("#")) {
                continue
            } else if (hasPendingVariant) {
                val candidate = HlsMasterVariant(
                    uri = line,
                    bandwidth = pendingBandwidth,
                    frameRate = pendingFrameRate,
                    width = pendingWidth,
                    height = pendingHeight
                )
                if (pendingBandwidth > bestBandwidth || best == null) {
                    bestBandwidth = pendingBandwidth
                    best = candidate
                }
                hasPendingVariant = false
                pendingBandwidth = -1L
                pendingFrameRate = null
                pendingWidth = null
                pendingHeight = null
            }
        }
        return best
    }

    internal fun parseHlsMasterVariantUri(playlist: String): String? {
        return parseHlsMasterVariant(playlist)?.uri
    }

    internal fun parseHlsMediaPlaylist(playlist: String): HlsMediaPlaylist? {
        if (!playlist.trimStart().startsWith("#EXTM3U")) return null
        var initUri: String? = null
        var initByteRangeStart: Long? = null
        var initByteRangeLength: Long? = null
        var mediaSequence = 0L
        var segmentIndex = 0L
        var endList = false
        var vodPlaylist = false
        var keyMethod: String? = null
        var keyUri: String? = null
        var keyIv: String? = null
        var pendingByteRangeLength: Long? = null
        var pendingByteRangeOffset: Long? = null
        val byteRangeEndByUri = HashMap<String, Long>()
        val segments = ArrayList<HlsMediaSegment>()
        val uriAttribute = Regex("URI=\"([^\"]+)\"")
        val ivAttribute = Regex("IV=0x([0-9a-fA-F]+)")
        val byteRangePattern = Regex("(\\d+)(?:@(\\d+))?")
        val keyMethodPattern = Regex("METHOD=([A-Za-z0-9-]+)")
        val mediaSequencePattern = Regex("MEDIA-SEQUENCE:(\\d+)")

        for (rawLine in playlist.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-I-FRAMES-ONLY") -> return null
                line.startsWith("#EXT-X-ENDLIST") -> endList = true
                line.startsWith("#EXT-X-PLAYLIST-TYPE") ->
                    vodPlaylist = line.substringAfter(':').trim().equals("VOD", ignoreCase = true)
                line.startsWith("#EXT-X-MEDIA-SEQUENCE") -> {
                    mediaSequence = mediaSequencePattern.find(line)
                        ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: mediaSequence
                }
                line.startsWith("#EXT-X-MAP") -> {
                    if (initUri == null) {
                        initUri = uriAttribute.find(line)?.groupValues?.getOrNull(1)
                        val mapRange = Regex("BYTERANGE=\"(\\d+)(?:@(\\d+))?\"").find(line)
                        if (mapRange != null) {
                            initByteRangeLength = mapRange.groupValues[1].toLongOrNull()
                            initByteRangeStart = mapRange.groupValues.getOrNull(2)?.toLongOrNull()
                        }
                    }
                }
                line.startsWith("#EXT-X-KEY") -> {
                    val method = keyMethodPattern.find(line)
                        ?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
                    if (method == null) continue
                    keyMethod = method
                    if (method == "NONE") {
                        keyUri = null
                        keyIv = null
                    } else {
                        keyUri = uriAttribute.find(line)?.groupValues?.getOrNull(1)
                        keyIv = ivAttribute.find(line)?.groupValues?.getOrNull(1)
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE") -> {
                    val spec = line.substringAfter(':').trim()
                    val match = byteRangePattern.find(spec)
                    pendingByteRangeLength = match?.groupValues?.getOrNull(1)
                        ?.toLongOrNull()?.takeIf { it > 0 }
                    pendingByteRangeOffset = match?.groupValues?.getOrNull(2)?.toLongOrNull()
                }
                line.startsWith("#") -> Unit
                else -> {
                    val rangeLength = pendingByteRangeLength
                    val explicitOffset = pendingByteRangeOffset
                    pendingByteRangeLength = null
                    pendingByteRangeOffset = null
                    var rangeStart: Long? = null
                    if (rangeLength != null) {
                        // RFC 8216: a BYTERANGE without @offset continues where the previous
                        // byte-range segment of the same URI ended.
                        val start = explicitOffset ?: byteRangeEndByUri[line]
                        if (start == null) {
                            segmentIndex++
                            continue
                        }
                        rangeStart = start
                        byteRangeEndByUri[line] = start + rangeLength
                    }
                    segments += HlsMediaSegment(
                        uri = line,
                        byteRangeStart = rangeStart,
                        byteRangeLength = rangeLength,
                        sequenceNumber = mediaSequence + segmentIndex,
                        keyMethod = keyMethod,
                        keyUri = keyUri,
                        keyIv = keyIv
                    )
                    segmentIndex++
                }
            }
        }
        if (segments.isEmpty()) return null
        return HlsMediaPlaylist(
            segments = segments,
            initUri = initUri,
            initByteRangeStart = initByteRangeStart,
            initByteRangeLength = initByteRangeLength,
            live = !endList && !vodPlaylist
        )
    }

    private fun detectFrameRateFromHlsPlaylist(
        context: Context,
        playlistUrl: String,
        headers: Map<String, String>,
        playlistFile: java.io.File?,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        var currentUrl = playlistUrl
        val isInlineDataUri = parseUriScheme(playlistUrl) == "data"
        var playlistText: String = playlistFile?.let(::readPlaylistTextIfPlaylist)
            ?: if (isInlineDataUri) {
                decodeInlineHlsPlaylist(playlistUrl) ?: run {
                    Log.d(TAG, "HLS probe: failed to decode inline data: playlist")
                    return null
                }
            } else {
                fetchHttpGetBytes(currentUrl, headers, HLS_PLAYLIST_MAX_BYTES, isCancelled)
                    ?.toString(Charsets.UTF_8)
                    ?: run {
                        Log.d(TAG, "HLS probe: failed to fetch initial playlist")
                        return null
                    }
            }
        if (!looksLikeHlsPlaylistText(playlistText)) {
            Log.d(TAG, "HLS probe: initial payload is not #EXTM3U (inline=$isInlineDataUri)")
            return null
        }

        // Master playlists can nest (master -> variant master -> media playlist); follow up
        // to two hops before giving up. Keep any RESOLUTION from the selected variant so
        // segment-based measurements (which lack dimensions on TS) still support resolution
        // matching when FRAME-RATE is absent.
        var masterHops = 0
        var resolvedWidth: Int? = null
        var resolvedHeight: Int? = null
        while (isHlsMasterPlaylist(playlistText) && masterHops < 2) {
            val variant = parseHlsMasterVariant(playlistText) ?: run {
                Log.d(TAG, "HLS probe: master playlist hop $masterHops had no selectable variant")
                return null
            }
            val variantWidth = variant.width?.takeIf { it > 0 }
            val variantHeight = variant.height?.takeIf { it > 0 }
            if (variantWidth != null && variantHeight != null) {
                resolvedWidth = variantWidth
                resolvedHeight = variantHeight
            }
            // Declared variant attributes are authoritative enough to skip the segment probe;
            // they also carry the resolution the segment measurement cannot provide.
            variant.frameRate?.takeIf(::isValidVideoFrameRate)?.let { declared ->
                Log.d(TAG, "HLS probe: master attributes fps=$declared size=${resolvedWidth}x${resolvedHeight}")
                return FrameRateDetection(
                    raw = declared,
                    snapped = snapToStandardRate(declared),
                    videoWidth = resolvedWidth,
                    videoHeight = resolvedHeight
                )
            }
            currentUrl = resolvePlaylistUri(currentUrl, variant.uri)
            val variantScheme = parseUriScheme(currentUrl)
            if (variantScheme != "http" && variantScheme != "https") {
                Log.d(TAG, "HLS probe: master variant resolved to unsupported scheme=$variantScheme")
                return null
            }
            playlistText = fetchHttpGetBytes(currentUrl, headers, HLS_PLAYLIST_MAX_BYTES, isCancelled)
                ?.toString(Charsets.UTF_8)
                ?: run {
                    Log.d(TAG, "HLS probe: failed to fetch variant playlist (hop=$masterHops)")
                    return null
                }
            if (!looksLikeHlsPlaylistText(playlistText)) {
                Log.d(TAG, "HLS probe: variant playlist response is not #EXTM3U (hop=$masterHops)")
                return null
            }
            masterHops++
        }
        if (isHlsMasterPlaylist(playlistText)) {
            Log.d(TAG, "HLS probe: exceeded max master playlist hops ($masterHops)")
            return null
        }

        val media = parseHlsMediaPlaylist(playlistText) ?: run {
            Log.d(TAG, "HLS probe: media playlist had no probeable segments (or I-FRAMES-ONLY)")
            return null
        }
        val initUrl = media.initUri?.let { resolvePlaylistUri(currentUrl, it) }

        var attemptedSegments = 0
        for (segment in media.segmentsToProbe()) {
            if (isCancelled()) return null
            val segmentUrl = resolvePlaylistUri(currentUrl, segment.uri)
            val segmentScheme = parseUriScheme(segmentUrl)
            if (segmentScheme != "http" && segmentScheme != "https") {
                Log.d(TAG, "HLS probe: skipping segment with unsupported scheme=$segmentScheme")
                continue
            }
            attemptedSegments++
            detectFrameRateFromHlsSegment(
                context = context,
                segmentUrl = segmentUrl,
                headers = headers,
                byteRangeStart = segment.byteRangeStart,
                byteRangeLength = segment.byteRangeLength,
                sequenceNumber = segment.sequenceNumber,
                keyMethod = segment.keyMethod,
                keyUri = segment.keyUri?.let { resolvePlaylistUri(currentUrl, it) },
                keyIv = segment.keyIv,
                initUrl = initUrl,
                initByteRangeStart = media.initByteRangeStart,
                initByteRangeLength = media.initByteRangeLength,
                isCancelled = isCancelled
            )?.let { detection ->
                return detection.withFallbackVideoSize(resolvedWidth, resolvedHeight)
            }
        }
        Log.d(TAG, "HLS probe: exhausted $attemptedSegments segment(s) without FPS detection (hasInit=${initUrl != null} live=${media.live})")
        return null
    }

    private fun detectFrameRateFromHlsSegment(
        context: Context,
        segmentUrl: String,
        headers: Map<String, String>,
        byteRangeStart: Long?,
        byteRangeLength: Long?,
        sequenceNumber: Long,
        keyMethod: String?,
        keyUri: String?,
        keyIv: String?,
        initUrl: String?,
        initByteRangeStart: Long?,
        initByteRangeLength: Long?,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        if (byteRangeLength != null && byteRangeStart == null) {
            Log.d(TAG, "HLS probe: skipping segment with unresolved byte range")
            return null
        }
        val maxBytes = if (byteRangeLength != null && byteRangeLength > 0) {
            byteRangeLength.coerceAtMost(HLS_SEGMENT_PROBE_MAX_BYTES)
        } else {
            HLS_SEGMENT_PROBE_MAX_BYTES
        }
        val rangeBase = byteRangeStart ?: 0L
        val fallbackMaxBytes = hlsPrefixFallbackMaxBytes(hlsProbeLowRam(context))

        if (keyMethod == "AES-128") {
            if (byteRangeLength != null) {
                Log.d(TAG, "HLS probe: skipping AES-128 byte-ranged segment")
                return null
            }
            return probeEncryptedHlsSegment(
                context = context,
                segmentUrl = segmentUrl,
                headers = headers,
                maxBytes = maxBytes,
                keyUri = keyUri,
                keyIv = keyIv,
                sequenceNumber = sequenceNumber,
                initUrl = initUrl,
                initByteRangeStart = initByteRangeStart,
                initByteRangeLength = initByteRangeLength,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            )
        }

        // Peek the first chunk to classify the payload, then either stream-parse the
        // MPEG-TS PES timestamps (stops as soon as enough samples are collected) or fetch
        // the rest of the fMP4 segment to a temp file.
        val firstChunkBytes = minOf(HLS_TS_CHUNK_BYTES, maxBytes)
        val firstChunk = fetchHlsSegmentPrefix(
            url = segmentUrl,
            headers = headers,
            rangeBase = rangeBase,
            length = firstChunkBytes,
            fallbackMaxBytes = fallbackMaxBytes,
            isCancelled = isCancelled
        ) ?: run {
            Log.d(TAG, "HLS probe: segment prefix fetch failed")
            return null
        }
        if (firstChunk.isEmpty()) {
            Log.d(TAG, "HLS probe: segment prefix fetch returned 0 bytes")
            return null
        }

        if (tsSyncOffset(firstChunk) != null) {
            val detection = probeHlsTsSegmentStreaming(
                segmentUrl = segmentUrl,
                headers = headers,
                rangeBase = rangeBase,
                maxBytes = maxBytes,
                firstChunk = firstChunk,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            )
            if (detection == null) {
                Log.d(TAG, "HLS probe: TS PES streaming probe yielded no FPS")
            }
            return detection
        }

        if (looksLikeFragmentedMp4(firstChunk)) {
            val detection = probeHlsFmp4SegmentRemote(
                context = context,
                segmentUrl = segmentUrl,
                headers = headers,
                rangeBase = rangeBase,
                maxBytes = maxBytes,
                firstChunk = firstChunk,
                firstChunkBytes = firstChunkBytes,
                initUrl = initUrl,
                initByteRangeStart = initByteRangeStart,
                initByteRangeLength = initByteRangeLength,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            )
            if (detection == null) {
                Log.d(TAG, "HLS probe: fMP4 segment probe yielded no FPS (hasInit=${initUrl != null})")
            }
            return detection
        }

        val magicHex = firstChunk.take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        Log.d(TAG, "HLS probe: unrecognized segment payload (size=${firstChunk.size}B, head=0x$magicHex)")
        return null
    }

    private fun hlsProbeLowRam(context: Context): Boolean = runCatching {
        com.nuvio.tv.core.player.thumbnail.MemoryGovernor.init(context)
        com.nuvio.tv.core.player.thumbnail.MemoryGovernor.isLowRam
    }.getOrDefault(true)

    /** How far into a file a plain GET may read when the server ignores Range. */
    internal fun hlsPrefixFallbackMaxBytes(lowRam: Boolean): Long =
        if (lowRam) HLS_SEGMENT_PROBE_MAX_BYTES else HLS_PROBE_PREFIX_FALLBACK_MAX_BYTES

    private fun probeHlsTsSegmentStreaming(
        segmentUrl: String,
        headers: Map<String, String>,
        rangeBase: Long,
        maxBytes: Long,
        firstChunk: ByteArray,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        val sampler = HlsTsPesSampler()
        sampler.feed(firstChunk)
        var downloaded = firstChunk.size.toLong()
        while (sampler.result == null && !sampler.failed &&
            downloaded < maxBytes && !isCancelled()
        ) {
            val want = minOf(HLS_TS_CHUNK_BYTES, maxBytes - downloaded)
            val absStart = rangeBase + downloaded
            val chunk = fetchHttpRangeBytes(
                url = segmentUrl,
                headers = headers,
                rangeHeader = "bytes=$absStart-${absStart + want - 1}",
                maxBytes = want,
                isCancelled = isCancelled
            )
            if (chunk == null) {
                // Range rejected mid-stream (server ignores Range): read the segment again
                // with a plain GET and restart the sampler on it.
                return probeHlsTsSegmentPrefixFallback(
                    segmentUrl = segmentUrl,
                    headers = headers,
                    rangeBase = rangeBase,
                    maxBytes = maxBytes,
                    fallbackMaxBytes = fallbackMaxBytes,
                    isCancelled = isCancelled
                )
            }
            if (chunk.isEmpty()) break
            downloaded += chunk.size
            sampler.feed(chunk)
        }
        return sampler.finish()
    }

    private fun probeHlsTsSegmentPrefixFallback(
        segmentUrl: String,
        headers: Map<String, String>,
        rangeBase: Long,
        maxBytes: Long,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        if (isCancelled() || rangeBase + maxBytes > fallbackMaxBytes) return null
        val sampler = HlsTsPesSampler()
        streamHlsBody(
            url = segmentUrl,
            headers = headers,
            rangeHeader = null,
            skipBytes = rangeBase,
            maxBytes = maxBytes,
            isCancelled = isCancelled
        ) { buffer, count ->
            sampler.feed(buffer.copyOf(count))
            sampler.result == null && !sampler.failed
        } ?: return null
        return sampler.finish()
    }

    /**
     * Streams an HTTP body through [sink] in small chunks, never holding the body in memory.
     * With [rangeHeader] the server must answer 206, or 200 when the range starts at 0. Without
     * it a plain GET is sent and the first [skipBytes] bytes are read and dropped. [sink]
     * returns false to stop early. Returns the bytes handed to [sink], or null when the server
     * refused, nothing arrived before an error, or the probe was cancelled.
     */
    internal fun streamHlsBody(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String?,
        skipBytes: Long,
        maxBytes: Long,
        isCancelled: () -> Boolean,
        sink: (ByteArray, Int) -> Boolean
    ): Long? {
        if (isCancelled() || maxBytes <= 0L) return null
        val rangeStart = rangeHeader?.let {
            it.substringAfter("bytes=", "").substringBefore('-').toLongOrNull() ?: return null
        }
        val request = try {
            val requestBuilder = okhttp3.Request.Builder().url(url)
            if (rangeHeader != null) requestBuilder.header("Range", rangeHeader)
            if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                requestBuilder.header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
            headers.forEach { (k, v) ->
                if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                    requestBuilder.header(k, v)
                }
            }
            requestBuilder.build()
        } catch (_: Exception) {
            return null
        }
        val call = probeHttpClient.newCall(request)
        var delivered = 0L
        return try {
            call.execute().use { response ->
                val acceptable = if (rangeStart != null) {
                    response.code == 206 || (response.code == 200 && rangeStart == 0L)
                } else {
                    response.isSuccessful
                }
                if (!acceptable) return null
                val body = response.body ?: return null
                body.byteStream().use { input ->
                    val buffer = ByteArray(HLS_STREAM_BUFFER_BYTES)
                    var skipped = 0L
                    while (delivered < maxBytes) {
                        if (isCancelled()) {
                            call.cancel()
                            return null
                        }
                        val want = if (skipped < skipBytes) {
                            minOf(buffer.size.toLong(), skipBytes - skipped)
                        } else {
                            minOf(buffer.size.toLong(), maxBytes - delivered)
                        }
                        val read = input.read(buffer, 0, want.toInt())
                        if (read <= 0) break
                        if (skipped < skipBytes) {
                            skipped += read
                            continue
                        }
                        val keepGoing = sink(buffer, read)
                        delivered += read
                        if (!keepGoing) break
                    }
                    delivered
                }
            }
        } catch (e: Exception) {
            call.cancel()
            if (delivered > 0L && !isCancelled()) delivered else null
        }
    }

    /**
     * Fetches up to [length] bytes from [rangeBase] of an HLS segment into memory, for small
     * reads only (the classification peek). Tries a Range request first; if the server ignores
     * Range, reads the file with a plain GET, dropping the bytes before [rangeBase]. The plain
     * GET is skipped when it would read past [fallbackMaxBytes].
     */
    private fun fetchHlsSegmentPrefix(
        url: String,
        headers: Map<String, String>,
        rangeBase: Long,
        length: Long,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): ByteArray? {
        val out = java.io.ByteArrayOutputStream(minOf(length, HLS_TS_CHUNK_BYTES).toInt())
        val sink: (ByteArray, Int) -> Boolean = { buffer, count ->
            out.write(buffer, 0, count)
            true
        }
        val ranged = streamHlsBody(url, headers, "bytes=$rangeBase-${rangeBase + length - 1}", 0L, length, isCancelled, sink)
        if (ranged != null && ranged > 0L) return out.toByteArray()
        if (isCancelled() || rangeBase + length > fallbackMaxBytes) return null
        out.reset()
        val plain = streamHlsBody(url, headers, null, rangeBase, length, isCancelled, sink) ?: return null
        return if (plain > 0L) out.toByteArray() else null
    }

    /**
     * Appends up to [length] bytes from [rangeBase] of an HLS segment to [targetFile], streaming
     * straight to disk. Same Range and plain-GET rules as [fetchHlsSegmentPrefix]. On failure the
     * file is cut back to its old length. Returns the bytes written, 0 when none.
     */
    internal fun fetchHlsSegmentToFile(
        url: String,
        headers: Map<String, String>,
        rangeBase: Long,
        length: Long,
        targetFile: java.io.File,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): Long {
        if (length <= 0L || isCancelled()) return 0L
        return try {
            java.io.RandomAccessFile(targetFile, "rw").use { raf ->
                val start = raf.length()
                val sink: (ByteArray, Int) -> Boolean = { buffer, count ->
                    raf.write(buffer, 0, count)
                    true
                }
                raf.seek(start)
                val ranged = streamHlsBody(url, headers, "bytes=$rangeBase-${rangeBase + length - 1}", 0L, length, isCancelled, sink)
                if (ranged != null && ranged > 0L) return@use ranged
                raf.setLength(start)
                raf.seek(start)
                if (isCancelled() || rangeBase + length > fallbackMaxBytes) return@use 0L
                val plain = streamHlsBody(url, headers, null, rangeBase, length, isCancelled, sink)
                if (plain != null && plain > 0L) {
                    plain
                } else {
                    raf.setLength(start)
                    0L
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "HLS probe: segment write failed for host=${parseUriHost(url)}: ${e.message}")
            0L
        }
    }

    private fun probeHlsFmp4SegmentRemote(
        context: Context,
        segmentUrl: String,
        headers: Map<String, String>,
        rangeBase: Long,
        maxBytes: Long,
        firstChunk: ByteArray,
        firstChunkBytes: Long,
        initUrl: String?,
        initByteRangeStart: Long?,
        initByteRangeLength: Long?,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        // If the classification peek already reached EOF (returned fewer bytes than requested)
        // or already covered maxBytes, nothing more needs fetching.
        val complete = firstChunk.size.toLong() < firstChunkBytes ||
            firstChunk.size.toLong() >= maxBytes
        return probeHlsFmp4Segment(
            context = context,
            initUrl = initUrl,
            initByteRangeStart = initByteRangeStart,
            initByteRangeLength = initByteRangeLength,
            headers = headers,
            fallbackMaxBytes = fallbackMaxBytes,
            isCancelled = isCancelled
        ) { probeFile ->
            probeFile.appendBytes(firstChunk)
            if (complete) {
                true
            } else {
                val rest = fetchHlsSegmentToFile(
                    url = segmentUrl,
                    headers = headers,
                    rangeBase = rangeBase + firstChunk.size,
                    length = maxBytes - firstChunk.size,
                    targetFile = probeFile,
                    fallbackMaxBytes = fallbackMaxBytes,
                    isCancelled = isCancelled
                )
                if (rest <= 0L) Log.d(TAG, "HLS probe: fMP4 segment fetch failed")
                rest > 0L
            }
        }
    }

    private fun probeEncryptedHlsSegment(
        context: Context,
        segmentUrl: String,
        headers: Map<String, String>,
        maxBytes: Long,
        keyUri: String?,
        keyIv: String?,
        sequenceNumber: Long,
        initUrl: String?,
        initByteRangeStart: Long?,
        initByteRangeLength: Long?,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        val segmentFile = try {
            java.io.File.createTempFile("afr_hls_seg_", ".tmp", context.cacheDir)
        } catch (e: Exception) {
            return null
        }
        try {
            val fetched = fetchHlsSegmentToFile(
                url = segmentUrl,
                headers = headers,
                rangeBase = 0L,
                length = maxBytes,
                targetFile = segmentFile,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            )
            if (fetched <= 0L) {
                Log.d(TAG, "HLS probe: AES-128 segment fetch failed")
                return null
            }
            if (!decryptHlsAes128SegmentFile(segmentFile, keyUri, keyIv, sequenceNumber, headers, isCancelled)) {
                Log.d(TAG, "HLS probe: AES-128 segment decryption failed")
                return null
            }
            return probeHlsSegmentFile(
                context = context,
                segmentFile = segmentFile,
                initUrl = initUrl,
                initByteRangeStart = initByteRangeStart,
                initByteRangeLength = initByteRangeLength,
                headers = headers,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            )
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { segmentFile.delete() }
        }
    }

    private fun probeHlsSegmentFile(
        context: Context,
        segmentFile: java.io.File,
        initUrl: String?,
        initByteRangeStart: Long?,
        initByteRangeLength: Long?,
        headers: Map<String, String>,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean
    ): FrameRateDetection? {
        val head = readFileHead(segmentFile, HLS_TS_CHUNK_BYTES.toInt())
        if (head.isEmpty()) return null
        if (tsSyncOffset(head) != null) {
            val sampler = HlsTsPesSampler()
            segmentFile.inputStream().use { input ->
                val buffer = ByteArray(HLS_STREAM_BUFFER_BYTES)
                while (sampler.result == null && !sampler.failed && !isCancelled()) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    sampler.feed(buffer.copyOf(read))
                }
            }
            return sampler.finish()
        }
        if (looksLikeFragmentedMp4(head)) {
            return probeHlsFmp4Segment(
                context = context,
                initUrl = initUrl,
                initByteRangeStart = initByteRangeStart,
                initByteRangeLength = initByteRangeLength,
                headers = headers,
                fallbackMaxBytes = fallbackMaxBytes,
                isCancelled = isCancelled
            ) { probeFile ->
                java.io.FileOutputStream(probeFile, true).use { out ->
                    segmentFile.inputStream().use { it.copyTo(out, HLS_STREAM_BUFFER_BYTES) }
                }
                true
            }
        }
        val magicHex = head.take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        Log.d(TAG, "HLS probe: unrecognized decrypted segment payload (size=${segmentFile.length()}B, head=0x$magicHex)")
        return null
    }

    private fun readFileHead(file: java.io.File, maxBytes: Int): ByteArray =
        file.inputStream().use { input ->
            val buffer = ByteArray(minOf(maxBytes.toLong(), file.length()).toInt())
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            if (total == buffer.size) buffer else buffer.copyOf(total)
        }

    /**
     * Builds the probe file (init segment, then whatever [writeSegment] appends) in the cache
     * dir and measures it. The file is deleted on every exit, cancel included.
     */
    private fun probeHlsFmp4Segment(
        context: Context,
        initUrl: String?,
        initByteRangeStart: Long?,
        initByteRangeLength: Long?,
        headers: Map<String, String>,
        fallbackMaxBytes: Long,
        isCancelled: () -> Boolean,
        writeSegment: (java.io.File) -> Boolean
    ): FrameRateDetection? {
        val probeFile = try {
            java.io.File.createTempFile("afr_hls_fmp4_", ".mp4", context.cacheDir)
        } catch (e: Exception) {
            return null
        }
        try {
            if (!initUrl.isNullOrBlank() && !isCancelled()) {
                val initScheme = parseUriScheme(initUrl)
                if (initScheme != "http" && initScheme != "https") {
                    Log.d(TAG, "HLS probe: fMP4 init URI has unsupported scheme=$initScheme")
                    return null
                }
                val initLength = initByteRangeLength?.takeIf { it > 0 }
                val initWritten = fetchHlsSegmentToFile(
                    url = initUrl,
                    headers = headers,
                    rangeBase = if (initLength != null) initByteRangeStart ?: 0L else 0L,
                    length = initLength?.coerceAtMost(HLS_INIT_SEGMENT_MAX_BYTES) ?: HLS_INIT_SEGMENT_MAX_BYTES,
                    targetFile = probeFile,
                    fallbackMaxBytes = fallbackMaxBytes,
                    isCancelled = isCancelled
                )
                if (initWritten <= 0L) {
                    // No usable init segment: the concatenated file would lack moov and the
                    // extractor cannot parse it anyway.
                    Log.d(TAG, "HLS probe: failed to fetch fMP4 init segment")
                    return null
                }
            }
            if (isCancelled() || !writeSegment(probeFile) || isCancelled()) return null
            return detectFrameRateFromLocalFile(
                context = context,
                file = probeFile,
                allowTimestampSampling = true,
                isCancelled = isCancelled
            )
        } catch (e: Exception) {
            Log.d(TAG, "HLS probe: fMP4 probe file failed: ${e.message}")
            return null
        } finally {
            runCatching { probeFile.delete() }
        }
    }

    /**
     * Decrypts an AES-128 (full-file) HLS segment in place, block by block, so the segment never
     * sits in memory. The IV comes from the playlist's EXT-X-KEY IV attribute, or defaults to the
     * segment's media sequence number as a 128-bit big-endian value per RFC 8216.
     */
    private fun decryptHlsAes128SegmentFile(
        file: java.io.File,
        keyUri: String?,
        keyIv: String?,
        sequenceNumber: Long,
        headers: Map<String, String>,
        isCancelled: () -> Boolean
    ): Boolean {
        if (keyUri.isNullOrBlank() || isCancelled()) return false
        val keyScheme = parseUriScheme(keyUri)
        if (keyScheme != "http" && keyScheme != "https") {
            Log.d(TAG, "HLS probe: AES-128 key URI has unsupported scheme=$keyScheme")
            return false
        }
        val length = file.length()
        val usable = length - (length % 16)
        if (usable <= 0L) return false
        val keyBytes = fetchHttpGetBytes(keyUri, headers, 64L, isCancelled)
            ?.takeIf { it.size == 16 || it.size == 24 || it.size == 32 }
            ?: return false
        val iv = hlsAes128Iv(keyIv, sequenceNumber) ?: return false
        return runCatching {
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
                javax.crypto.spec.IvParameterSpec(iv)
            )
            java.io.RandomAccessFile(file, "rw").use { raf ->
                val input = ByteArray(HLS_STREAM_BUFFER_BYTES)
                val output = ByteArray(HLS_STREAM_BUFFER_BYTES + 16)
                var readPosition = 0L
                var writePosition = 0L
                while (readPosition < usable) {
                    if (isCancelled()) return false
                    val count = minOf(input.size.toLong(), usable - readPosition).toInt()
                    raf.seek(readPosition)
                    raf.readFully(input, 0, count)
                    readPosition += count
                    val produced = cipher.update(input, 0, count, output, 0)
                    raf.seek(writePosition)
                    raf.write(output, 0, produced)
                    writePosition += produced
                }
                val tail = cipher.doFinal()
                raf.seek(writePosition)
                raf.write(tail)
                raf.setLength(writePosition + tail.size)
            }
            true
        }.getOrDefault(false)
    }

    internal fun hlsAes128Iv(keyIv: String?, sequenceNumber: Long): ByteArray? {
        if (!keyIv.isNullOrBlank()) {
            val hex = keyIv.removePrefix("0x").removePrefix("0X")
            if (hex.length == 32) {
                return runCatching {
                    ByteArray(16) { i ->
                        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                    }
                }.getOrNull()
            }
            return null
        }
        val iv = ByteArray(16)
        var value = sequenceNumber
        for (i in 15 downTo 8) {
            iv[i] = (value and 0xFF).toByte()
            value = value ushr 8
        }
        return iv
    }

    /**
     * Sniffs the leading ISO-BMFF box type of an HLS fMP4 segment. CMAF segments can open with
     * any of these top-level boxes before the first moof (styp is common but not guaranteed).
     */
    internal fun looksLikeFragmentedMp4(data: ByteArray): Boolean {
        if (data.size < 8) return false
        val type = String(data, 4, 4, Charsets.US_ASCII)
        return type == "styp" || type == "ftyp" || type == "moof" || type == "free" ||
            type == "skip" || type == "sidx" || type == "prft" || type == "emsg"
    }

    private fun tsSyncOffset(data: ByteArray): Int? {
        val limit = minOf(TS_PACKET_SIZE, data.size)
        for (candidate in 0 until limit) {
            var ok = true
            for (packet in 0 until 3) {
                val index = candidate + packet * TS_PACKET_SIZE
                if (index >= data.size || (data[index].toInt() and 0xFF) != TS_SYNC_BYTE) {
                    ok = false
                    break
                }
            }
            if (ok) return candidate
        }
        return null
    }

    /**
     * Measures the frame rate of an MPEG-TS segment from video PES PTS timestamps.
     * Encoders emit one PES per frame, so PES count over the PTS span gives the frame rate.
     * PES headers stay cleartext even under SAMPLE-AES encryption.
     */
    internal fun measureFrameRateFromTransportStream(data: ByteArray): FrameRateDetection? {
        val start = tsSyncOffset(data) ?: return null
        var pmtPid = -1
        var videoPid = -1
        val ptsList = ArrayList<Long>(HLS_MAX_PES_SAMPLES)

        var offset = start
        while (offset + TS_PACKET_SIZE <= data.size && ptsList.size < HLS_MAX_PES_SAMPLES) {
            val packetStart = offset
            offset += TS_PACKET_SIZE
            if ((data[packetStart].toInt() and 0xFF) != TS_SYNC_BYTE) break
            val pusi = (data[packetStart + 1].toInt() and 0x40) != 0
            val pid = ((data[packetStart + 1].toInt() and 0x1F) shl 8) or
                (data[packetStart + 2].toInt() and 0xFF)
            val adaptation = (data[packetStart + 3].toInt() shr 4) and 0x3
            if (adaptation == 0 || adaptation == 2) continue
            var payload = packetStart + 4
            if (adaptation == 3) {
                val adaptationLength = data[payload].toInt() and 0xFF
                payload += 1 + adaptationLength
            }
            val packetEnd = packetStart + TS_PACKET_SIZE
            if (payload >= packetEnd) continue

            when {
                pid == 0 && pusi -> {
                    pmtPid = parseTsPatPmtPid(data, payload, packetEnd) ?: pmtPid
                }
                pid == pmtPid && pmtPid >= 0 && pusi -> {
                    videoPid = parseTsPmtVideoPid(data, payload, packetEnd) ?: videoPid
                }
                pid == videoPid && videoPid >= 0 && pusi -> {
                    parseTsPesPts(data, payload, packetEnd)?.let { ptsList.add(it) }
                }
            }
        }

        if (ptsList.size < HLS_MIN_PES_SAMPLES) return null
        val ptsTimestampsUs = ptsList.map { it * 1_000_000L / 90_000L }
        val averageFrameDurationUs =
            averageSampleDurationUs(ptsTimestampsUs, skipFirst = 2, skipLast = 4) ?: return null
        val measured = 1_000_000f / averageFrameDurationUs
        if (!isValidVideoFrameRate(measured)) return null
        return FrameRateDetection(
            raw = measured,
            snapped = snapProbeRateByFrameDuration(measured, averageFrameDurationUs)
        )
    }

    /**
     * Incremental MPEG-TS PES sampler for chunked HLS segment downloads. feed() accepts
     * arbitrary chunk boundaries: it buffers the trailing partial TS packet and keeps the
     * PAT/PMT/video-PID state across calls. Once [HLS_TS_PES_TARGET_SAMPLES] video PES
     * timestamps are known, [result] is populated and callers can stop downloading.
     */
    internal class HlsTsPesSampler {
        private var carry = ByteArray(0)
        private var syncStart = -1
        private var pmtPid = -1
        private var videoPid = -1
        private val ptsList = ArrayList<Long>(HLS_MAX_PES_SAMPLES)
        var result: FrameRateDetection? = null
            private set
        var failed = false
            private set
        private var completed = false

        fun feed(chunk: ByteArray) {
            if (failed || completed || chunk.isEmpty()) return
            val combined = if (carry.isEmpty()) chunk else carry + chunk
            var packetStart: Int
            if (syncStart < 0) {
                if (combined.size < TS_PACKET_SIZE * 4) {
                    carry = combined
                    return
                }
                val found = tsSyncOffset(combined)
                if (found == null || found < 0) {
                    failed = true
                    carry = ByteArray(0)
                    return
                }
                syncStart = found
                packetStart = found
            } else {
                // carry always begins on a TS packet boundary, so in the new combined
                // buffer the next packet starts at index 0 — syncStart was an offset
                // into the previous buffer and must not be reused here.
                packetStart = 0
            }
            var consumedEnd = packetStart
            while (packetStart + TS_PACKET_SIZE <= combined.size) {
                if (!parsePacket(combined, packetStart)) {
                    failed = true
                    break
                }
                packetStart += TS_PACKET_SIZE
                consumedEnd = packetStart
                if (ptsList.size >= HLS_TS_PES_TARGET_SAMPLES) break
            }
            carry = if (failed) {
                ByteArray(0)
            } else {
                combined.copyOfRange(consumedEnd, combined.size)
            }
            if (ptsList.size >= HLS_TS_PES_TARGET_SAMPLES) {
                completed = true
                result = buildDetection()
            }
        }

        fun finish(): FrameRateDetection? {
            if (result != null || failed) return result
            return buildDetection()
        }

        private fun parsePacket(data: ByteArray, packetStart: Int): Boolean {
            if ((data[packetStart].toInt() and 0xFF) != TS_SYNC_BYTE) return false
            val pusi = (data[packetStart + 1].toInt() and 0x40) != 0
            val pid = ((data[packetStart + 1].toInt() and 0x1F) shl 8) or
                (data[packetStart + 2].toInt() and 0xFF)
            val adaptation = (data[packetStart + 3].toInt() shr 4) and 0x3
            if (adaptation == 0 || adaptation == 2) return true
            var payload = packetStart + 4
            if (adaptation == 3) {
                val adaptationLength = data[payload].toInt() and 0xFF
                payload += 1 + adaptationLength
            }
            val packetEnd = packetStart + TS_PACKET_SIZE
            if (payload >= packetEnd) return true
            when {
                pid == 0 && pusi -> {
                    pmtPid = parseTsPatPmtPid(data, payload, packetEnd) ?: pmtPid
                }
                pid == pmtPid && pmtPid >= 0 && pusi -> {
                    videoPid = parseTsPmtVideoPid(data, payload, packetEnd) ?: videoPid
                }
                pid == videoPid && videoPid >= 0 && pusi &&
                    ptsList.size < HLS_MAX_PES_SAMPLES -> {
                    parseTsPesPts(data, payload, packetEnd)?.let { ptsList.add(it) }
                }
            }
            return true
        }

        private fun buildDetection(): FrameRateDetection? {
            if (ptsList.size < HLS_MIN_PES_SAMPLES) return null
            val ptsTimestampsUs = ptsList.map { it * 1_000_000L / 90_000L }
            val averageFrameDurationUs =
                averageSampleDurationUs(ptsTimestampsUs, skipFirst = 2, skipLast = 4) ?: return null
            val measured = 1_000_000f / averageFrameDurationUs
            if (!isValidVideoFrameRate(measured)) return null
            return FrameRateDetection(
                raw = measured,
                snapped = snapProbeRateByFrameDuration(measured, averageFrameDurationUs)
            )
        }
    }

    private fun tsSectionBounds(data: ByteArray, payload: Int, end: Int): Pair<Int, Int>? {
        val section = payload + 1 + (data[payload].toInt() and 0xFF)
        if (section + 3 > end) return null
        val sectionLength = ((data[section + 1].toInt() and 0x0F) shl 8) or
            (data[section + 2].toInt() and 0xFF)
        val sectionEnd = section + 3 + sectionLength - 4
        if (sectionEnd > end) return null
        return section to sectionEnd
    }

    private fun parseTsPatPmtPid(data: ByteArray, payload: Int, end: Int): Int? {
        val (section, sectionEnd) = tsSectionBounds(data, payload, end) ?: return null
        if ((data[section].toInt() and 0xFF) != 0x00) return null
        var i = section + 8
        while (i + 4 <= sectionEnd) {
            val programNumber = ((data[i].toInt() and 0xFF) shl 8) or
                (data[i + 1].toInt() and 0xFF)
            if (programNumber != 0) {
                return ((data[i + 2].toInt() and 0x1F) shl 8) or
                    (data[i + 3].toInt() and 0xFF)
            }
            i += 4
        }
        return null
    }

    private fun parseTsPmtVideoPid(data: ByteArray, payload: Int, end: Int): Int? {
        val (section, sectionEnd) = tsSectionBounds(data, payload, end) ?: return null
        if ((data[section].toInt() and 0xFF) != 0x02 || section + 12 > sectionEnd) return null
        val programInfoLength = ((data[section + 10].toInt() and 0x0F) shl 8) or
            (data[section + 11].toInt() and 0xFF)
        var i = section + 12 + programInfoLength
        while (i + 5 <= sectionEnd) {
            val streamType = data[i].toInt() and 0xFF
            val pid = ((data[i + 1].toInt() and 0x1F) shl 8) or
                (data[i + 2].toInt() and 0xFF)
            // 0xDB: H.264 under SAMPLE-AES encryption (PMT stream_type per H.222.0)
            if (streamType == 0x02 || streamType == 0x1B || streamType == 0x24 ||
                streamType == 0xEA || streamType == 0xDB
            ) {
                return pid
            }
            val esInfoLength = ((data[i + 3].toInt() and 0x0F) shl 8) or
                (data[i + 4].toInt() and 0xFF)
            i += 5 + esInfoLength
        }
        return null
    }

    private fun parseTsPesPts(data: ByteArray, payload: Int, end: Int): Long? {
        if (payload + 14 > end) return null
        if (data[payload].toInt() != 0 ||
            data[payload + 1].toInt() != 0 ||
            data[payload + 2].toInt() != 1
        ) {
            return null
        }
        val streamId = data[payload + 3].toInt() and 0xFF
        if (streamId !in 0xE0..0xEF) return null
        val ptsDtsFlags = (data[payload + 7].toInt() shr 6) and 0x3
        if (ptsDtsFlags < 2) return null
        val ptsStart = payload + 9
        if (ptsStart + 5 > end) return null
        // PTS is a 33-bit value; each term must be widened to Long before shifting or bits
        // above 31 overflow the Int sign and corrupt timestamps past 2^31.
        return (((data[ptsStart].toInt() and 0x0E).toLong()) shl 29) or
            ((data[ptsStart + 1].toInt() and 0xFF).toLong() shl 22) or
            ((data[ptsStart + 2].toInt() and 0xFE).toLong() shl 14) or
            ((data[ptsStart + 3].toInt() and 0xFF).toLong() shl 7) or
            ((data[ptsStart + 4].toInt() and 0xFE).toLong() shr 1)
    }

    /**
     * Whether NextLib MediaInfo probe should run for this source.
     * Exposed as internal for regression tests (0.7.10 parity + header bypass).
     */
    internal fun shouldUseNextLibProbe(
        sourceUrl: String,
        headers: Map<String, String>,
        mimeType: String? = null,
        filename: String? = null
    ): Boolean {
        if (sourceUrl.isBlank()) return false
        if (isLiveStreamUrl(sourceUrl)) return false

        // Bypass NextLib when auth/custom headers are present: MediaInfoBuilder cannot forward them.
        if (hasNextLibBlockingHeaders(headers)) return false

        if (isMkvSource(sourceUrl, mimeType, filename)) return true

        val scheme = parseUriScheme(sourceUrl)
        return when (scheme) {
            in NEXTLIB_HTTP_SCHEMES -> true
            "file", "content" -> true
            null -> true
            else -> false
        }
    }

    internal fun isLiveStreamUrl(sourceUrl: String): Boolean {
        val normalized = sourceUrl.substringBefore('?').lowercase(Locale.ROOT)
        return LIVE_STREAM_EXTENSIONS.any { ext -> normalized.endsWith(ext) }
    }

    internal fun isMkvSource(
        sourceUrl: String,
        mimeType: String? = null,
        filename: String? = null
    ): Boolean {
        if (mimeType?.equals(MimeTypes.VIDEO_MATROSKA, ignoreCase = true) == true ||
            mimeType?.equals("video/mkv", ignoreCase = true) == true ||
            mimeType?.equals("video/x-matroska", ignoreCase = true) == true) return true
        if (filename?.endsWith(MKV_EXTENSION, ignoreCase = true) == true) return true
        val normalized = sourceUrl.substringBefore('?').lowercase(Locale.ROOT)
        return normalized.endsWith(MKV_EXTENSION)
    }

    /** Scheme extraction that tolerates missing/stub Android Uri in JVM unit tests. */
    internal fun parseUriScheme(sourceUrl: String): String? {
        val fromUri = try {
            Uri.parse(sourceUrl).scheme?.lowercase(Locale.ROOT)
        } catch (_: Throwable) {
            null
        }
        if (!fromUri.isNullOrBlank()) return fromUri
        val colon = sourceUrl.indexOf(':')
        if (colon <= 1) return null
        val candidate = sourceUrl.substring(0, colon)
        // RFC 3986 scheme = ALPHA *( ALPHA / DIGIT / "+" / "-" / "." )
        if (!candidate[0].isLetter() ||
            candidate.any { !it.isLetterOrDigit() && it != '+' && it != '-' && it != '.' }
        ) {
            return null
        }
        return candidate.lowercase(Locale.ROOT)
    }

    /** Host extraction that tolerates missing/stub Android Uri in JVM unit tests. */
    private fun parseUriHost(url: String): String {
        val fromUri = try {
            Uri.parse(url).host
        } catch (_: Throwable) {
            null
        }
        if (!fromUri.isNullOrBlank()) return fromUri
        // https://host/path or https://user@host/path
        val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
        if (afterScheme.isEmpty()) return ""
        val authority = afterScheme.substringBefore('/').substringBefore('?')
        return authority.substringAfter('@')
    }

    private fun isResolveProxyUrl(sourceUrl: String): Boolean {
        val normalized = sourceUrl.substringBefore('?').lowercase(Locale.ROOT)
        return "/resolve/" in normalized
    }

    private fun extractEmbeddedResolveUrl(sourceUrl: String): String? {
        val marker = "/resolve/"
        val markerIndex = sourceUrl.indexOf(marker, ignoreCase = true)
        if (markerIndex < 0) return null

        val afterResolve = sourceUrl.substring(markerIndex + marker.length)
        val nestedEncoded = afterResolve.substringAfter('/', missingDelimiterValue = "")
            .substringAfter('/', missingDelimiterValue = "")
        if (nestedEncoded.isBlank()) return null

        val decoded = runCatching {
            URLDecoder.decode(nestedEncoded, StandardCharsets.UTF_8.name())
        }.getOrNull() ?: return null

        if (decoded.startsWith("http://", ignoreCase = true) ||
            decoded.startsWith("https://", ignoreCase = true)
        ) {
            return decoded
        }
        return null
    }
}

/** One frame rate request: the mode asked for, the one active before it, and how far the switch got. */
data class AfrRequest(
    val modeId: Int,
    val refreshHz: Float,
    val width: Int,
    val height: Int,
    val videoFps: Float,
    val fromModeId: Int,
    val result: String
) {
    companion object {
        const val KEPT = "kept"
        const val ASKED = "asked"
        const val REACHED = "reached"
        const val TIMED_OUT = "timed_out"
    }
}

private fun Float.roundForNote(): String = String.format(java.util.Locale.US, "%.3f", this)
