package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.hardware.display.DisplayManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import kotlin.math.roundToInt
import com.nuvio.tv.core.report.FRAME_BUCKET_COUNT
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.core.report.FRAME_BUCKET_EDGES_MS
import com.nuvio.tv.core.report.RECORDER_UNKNOWN
import com.nuvio.tv.core.report.RELEASE_BUCKET_COUNT
import com.nuvio.tv.core.report.SCREEN_TIMING_COUNT
import com.nuvio.tv.core.report.SHOWN_DELAY_EDGES_MS
import com.nuvio.tv.core.report.SHOWN_GAP_BANDS
import com.nuvio.tv.core.report.PHASE_BANDS
import com.nuvio.tv.core.report.TIMING_PHASE
import com.nuvio.tv.core.report.TIMING_SHOWN_DELAY
import com.nuvio.tv.core.report.TIMING_SHOWN_GAP
import com.nuvio.tv.core.report.TIMING_SOUND_PUSH
import com.nuvio.tv.core.report.TIMING_TICK_SHIFT
import com.nuvio.tv.core.report.RELEASE_GAP_EDGES_PERIODS
import com.nuvio.tv.core.report.RELEASE_TIGHT_INDEX
import com.nuvio.tv.core.report.RecorderSnapshot
import com.nuvio.tv.core.player.AfrRequest
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.data.remote.dto.PlaybackIssueAfrTargetDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueBoxDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueDisplayDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueMarkDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueNetworkDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueRecordingDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueRecorderDto
import com.nuvio.tv.data.remote.dto.PlaybackIssueRecorderSamplesDto
import java.io.File

internal const val RECORDER_LINE_MAX_CHARS = 300
internal const val RECORDER_LINES_MAX_CHARS = 150_000

internal const val RECORDING_EVENT_LINES_MAX_CHARS = 400_000
internal const val RELAY_MAX_GZIP_BYTES = 1_400_000

internal fun RecorderSnapshot.toDto(
    settings: Map<String, String>? = null,
    route: Map<String, String>? = null
): PlaybackIssueRecorderDto {
    val kept = samples?.takeIf { it.count > 0 }
    val lines = events.mapNotNull { ReportText.eventLine(it.text, RECORDER_LINE_MAX_CHARS) }
    val recorded = recording != null
    return PlaybackIssueRecorderDto(
        enabled = enabled,
        sampleCount = kept?.count ?: 0,
        coveredMs = kept?.coveredMs ?: 0L,
        samples = kept?.let {
            PlaybackIssueRecorderSamplesDto(
                ageMs = it.ageMs.toList(),
                readyAheadMs = it.readyAheadMs.known(),
                droppedFrames = it.droppedFrames.known(),
                audioUnderruns = it.audioUnderruns.known(),
                ownCpuTenthsOfPercent = it.ownCpuTenths.known(),
                rssKb = it.rssKb.known(),
                javaHeapKb = it.javaHeapKb.known(),
                nativeHeapKb = it.nativeHeapKb.known(),
                memAvailableKb = it.memAvailableKb.known(),
                bufferCapKb = it.bufferCapKb.known(),
                thermalStatus = it.thermalStatus.known(),
                loaderActive = it.loaderActive.known(),
                tunnelled = it.tunnelled.known(),
                playing = it.playing.known(),
                skippedFrames = it.skippedFrames.known(),
                frameLeadUs = it.frameLeadUs.known(),
                audioJitterAvgMs = it.audioJitterAvgMs.known(),
                audioJitterMaxMs = it.audioJitterMaxMs.known(),
                fillerCount = it.fillerCount.known(),
                audioPositionMs = it.audioPositionMs.known(),
                speedPercent = it.speedPercent.known(),
                connections = it.connections.known(),
                watchedMs = it.watchedMs.known(),
                swapFreeKb = it.swapFreeKb.known(),
                gcCount = it.gcCount.known(),
                gcMs = it.gcMs.known(),
                gcBlockingMs = it.gcBlockingMs.known(),
                audioQueueMs = it.audioQueueMs.known(),
                busyFlags = it.busyFlags.known(),
                audioHeadMs = it.audioHeadMs.known(),
                audioLatencyMs = it.audioLatencyMs.known(),
                audioClockSource = it.audioClockSource.known(),
                audioWriteStalls = it.audioWriteStalls.known(),
                subtitleCues = it.subtitleCues.known(),
                subtitlePictureCues = it.subtitlePictureCues.known(),
                videoPath = it.videoPath.known(),
                pictureHolds = it.pictureHolds.known(),
                videoClockCorrections = it.clockCorrections.known(),
                pictureOffsetMs = it.pictureOffsetMs.known(),
                frameBuckets = it.frameBuckets?.let { flat -> frameBucketRows(flat, it.count) }.orEmpty(),
                frameBucketEdgesMs = if (it.frameBuckets != null) FRAME_BUCKET_EDGES_MS.toList() else emptyList(),
                releaseGapBuckets = it.releaseBuckets?.let { flat -> releaseGapRows(flat, it.count) }.orEmpty(),
                releaseGapEdgesFramePeriods = if (it.releaseBuckets != null) RELEASE_GAP_EDGES_PERIODS else emptyList(),
                tightFrames = it.releaseBuckets?.let { flat -> tightFrameColumn(flat, it.count) }.orEmpty(),
                shownGapBuckets = it.screenTiming?.let { flat -> timingRows(flat, it.count, TIMING_SHOWN_GAP, SHOWN_GAP_BANDS) }.orEmpty(),
                shownDelayBuckets = it.screenTiming?.let { flat -> timingRows(flat, it.count, TIMING_SHOWN_DELAY, SHOWN_DELAY_EDGES_MS.size + 1) }.orEmpty(),
                shownDelayEdgesMs = if (it.screenTiming != null) SHOWN_DELAY_EDGES_MS else emptyList(),
                duePhaseBuckets = it.screenTiming?.let { flat -> timingRows(flat, it.count, TIMING_PHASE, PHASE_BANDS) }.orEmpty(),
                screenTickShift = it.screenTiming?.let { flat -> timingColumn(flat, it.count, TIMING_TICK_SHIFT) }.orEmpty(),
                soundClockWanderUs = it.screenTiming?.let { flat -> timingColumn(flat, it.count, TIMING_SOUND_PUSH) }.orEmpty(),
                settling = it.settling.known()
            )
        },
        eventLines = if (recorded) newestWithinBudget(lines, RECORDING_EVENT_LINES_MAX_CHARS) else newestWithinBudget(lines),
        recording = recording?.let {
            PlaybackIssueRecordingDto(
                startedAtMs = it.startedAtWallMs,
                lengthMs = it.lengthMs,
                endedBy = it.end?.label,
                frameBucketEdgesMs = FRAME_BUCKET_EDGES_MS.toList()
            )
        },
        marks = marks.map {
            PlaybackIssueMarkDto(
                wallMs = it.wallMs,
                positionMs = it.positionMs.takeIf { position -> position >= 0L },
                elapsedMs = it.elapsedMs
            )
        },
        settings = settings,
        route = route
    )
}

/** Lines of the audio capability text the Diagnostics card shows, as one fact each. */
internal fun routeFactsFromCapabilities(text: String?): Map<String, String> {
    if (text.isNullOrBlank()) return emptyMap()
    val facts = LinkedHashMap<String, String>()
    for (line in text.lineSequence()) {
        val name = line.substringBefore(": ", "").trim()
        val value = line.substringAfter(": ", "").trim()
        if (name.isEmpty() || value.isEmpty() || name.length > 40) continue
        val key = name.split(' ', '-').map { part -> part.filter { it.isLetterOrDigit() }.lowercase() }.filter { it.isNotEmpty() }
            .mapIndexed { index, part -> if (index == 0) part else part.replaceFirstChar { c -> c.uppercase() } }
            .joinToString("")
        if (key.isEmpty()) continue
        ReportText.clean(value, 240)?.let { facts[key] = it }
    }
    return facts
}

/** The settings that decide how sound and picture are sent, as they are while the report is built. */
internal fun recorderSettingsFacts(settings: PlayerSettings, audioDelayMs: Int): Map<String, String> = cleanedFacts(
    linkedMapOf(
        "audioDelayMs" to audioDelayMs.toString(),
        "surroundFormatMode" to settings.surroundFormatMode.name,
        "arcSoundbar" to settings.surroundTvArcSoundbar.toString(),
        "systemPassthrough" to settings.useSystemPassthrough.toString(),
        "dvMode" to settings.dv7HandlingMode.name,
        "frameRateMatching" to settings.frameRateMatchingMode.name,
        "resolutionMatching" to settings.resolutionMatchingEnabled.toString(),
        "otherResolutionIfNeeded" to settings.afrAllowOtherSizes.toString(),
        "rateChangeWithoutBlank" to settings.afrAllowSeamlessSwitch.toString(),
        "allow25And30Hz" to settings.afrAllowLowRates.toString(),
        "delayAfterRateChangeS" to if (settings.afrSettleDelaySeconds == 0) "auto" else settings.afrSettleDelaySeconds.toString(),
        "customBuffers" to if (settings.bufferEngineEnabled) {
            "on min=${settings.bufferSettings.minBufferMs} max=${settings.bufferSettings.maxBufferMs} start=${settings.bufferSettings.bufferForPlaybackMs} " +
                "restart=${settings.bufferSettings.bufferForPlaybackAfterRebufferMs} targetMb=${settings.bufferSettings.targetBufferSizeMb} " +
                "backMs=${settings.bufferSettings.backBufferDurationMs}"
        } else {
            "off"
        },
        "diskCache" to if (settings.vodCacheEnabled) {
            "on mode=${settings.vodCacheSizeMode.name} mb=${settings.vodCacheSizeMb}"
        } else {
            "off"
        }
    )
)

internal fun cleanedFacts(facts: Map<String, String?>): Map<String, String> =
    facts.mapNotNull { (key, value) -> ReportText.clean(value, 240)?.let { key to it } }.toMap()

internal fun PlaybackIssueRecorderSamplesDto.dropOldest(count: Int): PlaybackIssueRecorderSamplesDto {
    if (count <= 0) return this
    fun <T> List<T>.rest() = if (isEmpty()) this else drop(count)
    return copy(
        ageMs = ageMs.rest(), readyAheadMs = readyAheadMs.rest(), droppedFrames = droppedFrames.rest(),
        audioUnderruns = audioUnderruns.rest(), ownCpuTenthsOfPercent = ownCpuTenthsOfPercent.rest(),
        rssKb = rssKb.rest(), javaHeapKb = javaHeapKb.rest(), nativeHeapKb = nativeHeapKb.rest(),
        memAvailableKb = memAvailableKb.rest(), bufferCapKb = bufferCapKb.rest(), thermalStatus = thermalStatus.rest(),
        loaderActive = loaderActive.rest(), tunnelled = tunnelled.rest(), playing = playing.rest(),
        skippedFrames = skippedFrames.rest(), frameLeadUs = frameLeadUs.rest(),
        audioJitterAvgMs = audioJitterAvgMs.rest(), audioJitterMaxMs = audioJitterMaxMs.rest(),
        fillerCount = fillerCount.rest(), audioPositionMs = audioPositionMs.rest(), speedPercent = speedPercent.rest(),
        connections = connections.rest(), watchedMs = watchedMs.rest(),
        swapFreeKb = swapFreeKb.rest(), gcCount = gcCount.rest(), gcMs = gcMs.rest(), gcBlockingMs = gcBlockingMs.rest(), audioQueueMs = audioQueueMs.rest(), busyFlags = busyFlags.rest(),
        subtitleCues = subtitleCues.rest(), subtitlePictureCues = subtitlePictureCues.rest(),
        audioHeadMs = audioHeadMs.rest(), audioLatencyMs = audioLatencyMs.rest(),
        audioClockSource = audioClockSource.rest(), audioWriteStalls = audioWriteStalls.rest(),
        videoPath = videoPath.rest(), pictureHolds = pictureHolds.rest(),
        videoClockCorrections = videoClockCorrections.rest(), pictureOffsetMs = pictureOffsetMs.rest(),
        frameBuckets = frameBuckets.rest(), releaseGapBuckets = releaseGapBuckets.rest(), tightFrames = tightFrames.rest(),
        shownGapBuckets = shownGapBuckets.rest(), shownDelayBuckets = shownDelayBuckets.rest(), duePhaseBuckets = duePhaseBuckets.rest(),
        screenTickShift = screenTickShift.rest(), soundClockWanderUs = soundClockWanderUs.rest(),
        settling = settling.rest()
    )
}

/**
 * Drops the oldest samples and event lines, a quarter at a time, until [fits] says the report is small enough.
 * Marks and the newest data stay; with nothing left to drop the marks alone are returned.
 */
internal fun fitRecorderToBudget(
    recorder: PlaybackIssueRecorderDto,
    fits: (PlaybackIssueRecorderDto) -> Boolean
): PlaybackIssueRecorderDto {
    var current = recorder
    while (!fits(current)) {
        val samples = current.samples
        val sampleCount = samples?.ageMs?.size ?: 0
        val lineCount = current.eventLines.size
        if (sampleCount == 0 && lineCount == 0) return current
        val dropSamples = if (sampleCount == 0) 0 else maxOf(1, sampleCount / 4)
        val dropLines = if (lineCount == 0) 0 else maxOf(1, lineCount / 4)
        val trimmed = samples?.dropOldest(dropSamples)
        val remaining = trimmed?.ageMs.orEmpty()
        current = current.copy(
            samples = trimmed?.takeIf { remaining.isNotEmpty() },
            sampleCount = remaining.size,
            coveredMs = if (remaining.size > 1) remaining.first() - remaining.last() else 0L,
            eventLines = current.eventLines.drop(dropLines),
            trimmedSamples = current.trimmedSamples + dropSamples,
            trimmedEventLines = current.trimmedEventLines + dropLines
        )
    }
    return current
}

internal fun frameBucketRows(flat: IntArray, count: Int): List<List<Int>> = List(count) { row ->
    val start = row * FRAME_BUCKET_COUNT
    if (flat[start] == RECORDER_UNKNOWN) emptyList() else List(FRAME_BUCKET_COUNT) { flat[start + it] }
}

internal fun releaseGapRows(flat: IntArray, count: Int): List<List<Int>> = List(count) { row ->
    val start = row * RELEASE_BUCKET_COUNT
    if (flat[start] == RECORDER_UNKNOWN) emptyList() else List(RELEASE_TIGHT_INDEX) { flat[start + it] }
}

/** One kind of screen number per sample; a row with nothing counted is empty. */
internal fun timingRows(flat: IntArray, count: Int, from: Int, size: Int): List<List<Int>> = List(count) { row ->
    val start = row * SCREEN_TIMING_COUNT + from
    val values = List(size) { flat[start + it] }
    if (values.any { it == RECORDER_UNKNOWN } || values.all { it == 0 }) emptyList() else values
}

internal fun timingColumn(flat: IntArray, count: Int, at: Int): List<Int?> = List(count) { row ->
    flat[row * SCREEN_TIMING_COUNT + at].takeIf { it != RECORDER_UNKNOWN }
}

internal fun tightFrameColumn(flat: IntArray, count: Int): List<Int?> = List(count) { row ->
    flat[row * RELEASE_BUCKET_COUNT + RELEASE_TIGHT_INDEX].takeUnless { it == RECORDER_UNKNOWN }
}

private fun IntArray.known(): List<Int?> = map { value -> value.takeUnless { it == RECORDER_UNKNOWN } }

private fun ByteArray.known(): List<Int?> = map { value -> value.toInt().takeUnless { it == RECORDER_UNKNOWN } }

internal fun newestWithinBudget(lines: List<String>, maxChars: Int = RECORDER_LINES_MAX_CHARS): List<String> {
    var used = 0
    var first = lines.size
    while (first > 0 && used + lines[first - 1].length <= maxChars) {
        first -= 1
        used += lines[first].length
    }
    return lines.subList(first, lines.size)
}

internal fun wifiGeneration(standard: Int): Int? = when (standard) {
    4 -> 4
    5 -> 5
    6 -> 6
    8 -> 7
    else -> null
}

internal fun wifiBandGhz(frequencyMhz: Int): String? = when (frequencyMhz) {
    in 2400..2499 -> "2.4"
    in 4900..5924 -> "5"
    in 5925..7125 -> "6"
    else -> null
}

internal fun connectionKind(vpn: Boolean, wifi: Boolean, ethernet: Boolean): String = when {
    wifi -> "wifi"
    ethernet -> "ethernet"
    vpn -> "vpn"
    else -> "other"
}

internal fun swapTotalMb(meminfo: String?): Long? =
    meminfo?.lineSequence()?.firstOrNull { it.startsWith("SwapTotal:") }
        ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.div(1024L)

/**
 * Arc's own log lines worth sending: slow memory clean-ups, its own sound output, Usenet failures and the torrent
 * engine's lines (the last few once-a-second samples and the steps and errors around them). Nothing with a title or a link.
 */
internal object PlaybackReportLog {
    private const val READ_LINES = 4_000
    private const val KEEP_LINES = 200
    internal const val TORRENT_STEP_LINES = 30
    internal const val TORRENT_SAMPLE_LINES = 10
    private const val WAIT_MS = 1_500L
    private val MARKERS = listOf(
        " GC freed ", "WaitForGcToComplete", "IecPassthrough", "IecAudioTrack",
        "USENET_ENGINE_EXIT", "USENET_LIVE", "USENET_PREPARE",
        "frame hand-over lead", "4K pace", "AFR_RESTORE",
        "4K session:", "deferred (x", "4K pause cap on", "4K-E reserve", "4K-F natural funding", "lattice done:",
        "BUFFER_MEMORY: budget", "BUFFER_MEMORY: address space"
    )
    private val TORRENT_SAMPLE = Regex("""\): (sample|startupSample) """)

    fun keep(lines: List<String>): List<String> {
        val torrent = lines.indices.filter { TorrentLogScrub.isTorrentLine(lines[it]) }
        val (samples, steps) = torrent.partition { TORRENT_SAMPLE.containsMatchIn(lines[it]) }
        val other = lines.indices.filter { index ->
            !TorrentLogScrub.isTorrentLine(lines[index]) && MARKERS.any { it in lines[index] }
        }
        return (other.takeLast(KEEP_LINES) + steps.takeLast(TORRENT_STEP_LINES) + samples.takeLast(TORRENT_SAMPLE_LINES))
            .sorted()
            .mapNotNull { reportLogLine(lines[it]) }
    }

    fun read(): List<String> = runCatching { keep(ArcLogTail.read(READ_LINES, WAIT_MS)) }.getOrDefault(emptyList())
}

private fun rateLabel(value: Float): String =
    String.format(java.util.Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')

/**
 * How the film's frames land on the screen's ticks: "matched", an even multiple, a near match that slips one frame
 * every so many seconds, 3:2 pulldown, or uneven. "unknown" when either rate is missing.
 */
internal fun cadenceLabel(filmFps: Float?, screenHz: Float?): String {
    if (filmFps == null || screenHz == null || filmFps < 5f || screenHz < 5f) return "unknown"
    val rates = "${rateLabel(filmFps)}p on ${rateLabel(screenHz)} Hz"
    val ratio = screenHz / filmFps
    val whole = Math.round(ratio)
    if (whole >= 1 && kotlin.math.abs(ratio - whole) / whole <= 0.0004f) {
        return if (whole == 1) "matched" else "even multiple x$whole ($rates)"
    }
    if (whole >= 1 && kotlin.math.abs(ratio - whole) / whole <= 0.01f) {
        val slipSeconds = 1f / kotlin.math.abs(screenHz / whole - filmFps)
        return "near match, one frame repeated or dropped every ${Math.round(slipSeconds)} s ($rates)"
    }
    if (kotlin.math.abs(ratio - 2.5f) / 2.5f <= 0.01f) return "3:2 pulldown ($rates)"
    return "uneven ($rates)"
}

/** Android's own "match content frame rate" choice: the DisplayManager value on 12+, the setting before that. */
internal fun systemMatchLabel(value: Int?): String = when (value) {
    0 -> "never"
    1 -> "seamless only"
    2 -> "always"
    else -> "unknown"
}

/** Arc's frame rate request beside the mode the screen reports now. */
internal fun afrTarget(request: AfrRequest?, currentModeId: Int?, currentHz: Float?): PlaybackIssueAfrTargetDto? {
    request ?: return null
    val onTarget = if (currentModeId == null || currentHz == null) {
        null
    } else {
        FrameRateUtils.switchReported(currentModeId, currentHz, request.modeId, request.refreshHz, request.fromModeId)
    }
    return PlaybackIssueAfrTargetDto(
        modeId = request.modeId,
        refreshHz = request.refreshHz,
        width = request.width,
        height = request.height,
        videoFps = request.videoFps,
        fromModeId = request.fromModeId,
        result = request.result,
        displayOnTarget = onTarget
    )
}

internal data class DisplayModeFact(val modeId: Int, val width: Int, val height: Int, val refreshHz: Float)

internal const val REPORT_DISPLAY_MODE_LIMIT = 40

/** Every mode the box offers as "WxH 23.976Hz", largest size first, the active one ending in "*". Capped, active kept. */
internal fun displayModeLabels(
    modes: List<DisplayModeFact>,
    activeModeId: Int?,
    limit: Int = REPORT_DISPLAY_MODE_LIMIT
): List<String> {
    val active = modes.firstOrNull { it.modeId == activeModeId }
    // No "@": the report cleaner takes "WxH@23.976" for an email address.
    fun label(mode: DisplayModeFact) = "${mode.width}x${mode.height} ${rateLabel(mode.refreshHz)}Hz"
    val activeLabel = active?.let(::label)
    val labels = modes
        .sortedWith(
            compareByDescending<DisplayModeFact> { it.width.toLong() * it.height }
                .thenByDescending { it.width }
                .thenBy { it.refreshHz }
        )
        .map(::label)
        .distinct()
    val kept = if (labels.size <= limit || activeLabel == null || activeLabel in labels.take(limit)) {
        labels.take(limit)
    } else {
        labels.take(limit - 1) + activeLabel
    }
    return kept.map { if (it == activeLabel) "$it*" else it }
}

internal fun hdrTypeName(type: Int): String = when (type) {
    1 -> "DolbyVision"
    2 -> "HDR10"
    3 -> "HLG"
    4 -> "HDR10+"
    else -> "type$type"
}

internal fun parseEthernetSpeedMbps(text: String?): Int? =
    text?.trim()?.toIntOrNull()?.takeIf { it in 1..400_000 }

internal fun networkKindForRecorder(capabilities: NetworkCapabilities): String = connectionKind(
    vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
    wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
    ethernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
)

/** Read once, when the viewer sends a report. Only numbers and kinds: never the network name or any address. */
internal object PlaybackReportFacts {
    private const val ETHERNET_SPEED_FILE = "/sys/class/net/eth0/speed"
    private const val MB = 1024L * 1024L
    private const val MEMINFO_FILE = "/proc/meminfo"

    fun network(context: Context): PlaybackIssueNetworkDto? = runCatching {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching null
        val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
            ?: return@runCatching PlaybackIssueNetworkDto(connection = "none", viaVpn = false)
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val viaVpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val wifi = if (isWifi) wifiLink(context) else null
        PlaybackIssueNetworkDto(
            connection = connectionKind(viaVpn, isWifi, isEthernet),
            viaVpn = viaVpn,
            wifiGeneration = wifi?.generation,
            wifiBandGhz = wifi?.bandGhz,
            wifiSignalDbm = wifi?.signalDbm,
            wifiLinkMbps = wifi?.linkMbps,
            ethernetSpeedMbps = if (isEthernet) readEthernetSpeedMbps() else null
        )
    }.getOrNull()

    fun box(context: Context): PlaybackIssueBoxDto? = runCatching {
        val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo().also { activity?.getMemoryInfo(it) }
        PlaybackIssueBoxDto(
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL.takeUnless { it.isNullOrBlank() || it.equals(Build.UNKNOWN, ignoreCase = true) }
            } else {
                null
            },
            totalMemoryMb = memory.totalMem.takeIf { it > 0L }?.div(MB),
            lowRamDevice = activity?.isLowRamDevice,
            freeStorageMb = runCatching { StatFs(context.filesDir.path).availableBytes / MB }.getOrNull(),
            uptimeSeconds = SystemClock.elapsedRealtime() / 1000L,
            swapTotalMb = swapTotalMb(runCatching { File(MEMINFO_FILE).readText() }.getOrNull())
        )
    }.getOrNull()

    /** The screen mode as Android has it now. [measuredHz] is the tick count after the last switch, when it can be trusted. */
    @Suppress("DEPRECATION")
    fun display(
        context: Context,
        filmFps: Float?,
        arcMatching: String?,
        measuredHz: Float?,
        arcRequest: AfrRequest? = null
    ): PlaybackIssueDisplayDto? = runCatching {
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = manager?.getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        val supported = display?.supportedModes.orEmpty()
        val rates = mode?.let { current ->
            supported
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .map { (it.refreshRate * 1000f).roundToInt() / 1000f }
                .distinct()
                .sorted()
        }.orEmpty()
        val modeFacts = supported.map { DisplayModeFact(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val systemMatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager?.matchContentFrameRateUserPreference
        } else {
            runCatching { Settings.Secure.getInt(context.contentResolver, "match_content_frame_rate") }.getOrNull()
        }
        val fps = filmFps?.takeIf { it > 0f }
        val screenHz = measuredHz ?: mode?.refreshRate
        PlaybackIssueDisplayDto(
            modeId = mode?.modeId,
            refreshHz = mode?.refreshRate,
            width = mode?.physicalWidth,
            height = mode?.physicalHeight,
            refreshRatesAtThisSize = rates,
            allModes = displayModeLabels(modeFacts, mode?.modeId),
            modeCount = modeFacts.size,
            hdrTypes = display?.hdrCapabilities?.supportedHdrTypes?.map(::hdrTypeName).orEmpty(),
            systemMatchFrameRate = systemMatchLabel(systemMatch),
            arcFrameRateMatching = arcMatching,
            boxSetsOwnOutput = com.nuvio.tv.core.player.BoxOwnOutput.on(context).takeIf { it },
            filmFps = fps,
            measuredHz = measuredHz,
            cadence = cadenceLabel(fps, screenHz),
            arcTarget = afrTarget(arcRequest, mode?.modeId, mode?.refreshRate),
            seamlessRates = if (mode != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mode.alternativeRefreshRates.map { (it * 1000f).roundToInt() / 1000f }.distinct().sorted()
            } else {
                emptyList()
            }
        )
    }.getOrNull()

    private class WifiLink(val generation: Int?, val bandGhz: String?, val signalDbm: Int?, val linkMbps: Int?)

    @Suppress("DEPRECATION")
    private fun wifiLink(context: Context): WifiLink? {
        val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val info = manager.connectionInfo ?: return null
        return WifiLink(
            generation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wifiGeneration(info.wifiStandard) else null,
            bandGhz = wifiBandGhz(info.frequency),
            signalDbm = info.rssi.takeIf { it in -126..-1 },
            linkMbps = info.linkSpeed.takeIf { it > 0 }
        )
    }

    private fun readEthernetSpeedMbps(): Int? =
        parseEthernetSpeedMbps(runCatching { File(ETHERNET_SPEED_FILE).readText() }.getOrNull())
}
