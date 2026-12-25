package com.nuvio.tv.data.remote.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class PlaybackIssueReportRequestDto(
    @Json(name = "schemaVersion") val schemaVersion: Int,
    @Json(name = "createdAtMs") val createdAtMs: Long,
    @Json(name = "app") val app: PlaybackIssueAppDto,
    @Json(name = "device") val device: PlaybackIssueDeviceDto,
    @Json(name = "display") val display: PlaybackIssueDisplayDto? = null,
    @Json(name = "content") val content: PlaybackIssueContentDto,
    @Json(name = "stream") val stream: PlaybackIssueStreamDto,
    @Json(name = "player") val player: PlaybackIssuePlayerDto,
    @Json(name = "loading") val loading: PlaybackIssueLoadingDto,
    @Json(name = "error") val error: PlaybackIssueErrorDto,
    @Json(name = "diagnostics") val diagnostics: PlaybackIssueDiagnosticsDto,
    @Json(name = "playbackSettings") val playbackSettings: PlaybackIssuePlaybackSettingsDto? = null,
    @Json(name = "playbackAnalytics") val playbackAnalytics: PlaybackIssuePlaybackAnalyticsDto? = null,
    @Json(name = "viewer") val viewer: PlaybackIssueViewerDto? = null,
    @Json(name = "recorder") val recorder: PlaybackIssueRecorderDto? = null,
    @Json(name = "network") val network: PlaybackIssueNetworkDto? = null,
    @Json(name = "box") val box: PlaybackIssueBoxDto? = null,
    @Json(name = "extra") val extra: Map<String, String>? = null
)

/** The screen mode while the report is built, and how the film's frame rate fits it. */
@JsonClass(generateAdapter = true)
data class PlaybackIssueDisplayDto(
    @Json(name = "modeId") val modeId: Int? = null,
    @Json(name = "refreshHz") val refreshHz: Float?,
    @Json(name = "width") val width: Int?,
    @Json(name = "height") val height: Int?,
    @Json(name = "refreshRatesAtThisSize") val refreshRatesAtThisSize: List<Float> = emptyList(),
    /** Every mode the box offers, "WxH 23.976Hz", the active one ending in "*"; at most 40. */
    @Json(name = "allModes") val allModes: List<String> = emptyList(),
    /** How many modes Android listed, not capped. */
    @Json(name = "modeCount") val modeCount: Int? = null,
    @Json(name = "hdrTypes") val hdrTypes: List<String> = emptyList(),
    @Json(name = "systemMatchFrameRate") val systemMatchFrameRate: String = "unknown",
    @Json(name = "arcFrameRateMatching") val arcFrameRateMatching: String? = null,
    @Json(name = "filmFps") val filmFps: Float? = null,
    @Json(name = "measuredHz") val measuredHz: Float? = null,
    @Json(name = "cadence") val cadence: String = "unknown",
    @Json(name = "arcTarget") val arcTarget: PlaybackIssueAfrTargetDto? = null,
    /** Rates the screen reaches from this mode without a mode change (a QMS or seamless switch). */
    @Json(name = "seamlessRates") val seamlessRates: List<Float> = emptyList(),
    /** True on a box that sets the TV's output itself (Realtek): width and height are its menu's, not the TV's. */
    @Json(name = "boxSetsOwnOutput") val boxSetsOwnOutput: Boolean? = null
)

/** The mode Arc's frame rate matching asked for, and whether the screen reports that mode now. */
@JsonClass(generateAdapter = true)
data class PlaybackIssueAfrTargetDto(
    @Json(name = "modeId") val modeId: Int,
    @Json(name = "refreshHz") val refreshHz: Float,
    @Json(name = "width") val width: Int,
    @Json(name = "height") val height: Int,
    @Json(name = "videoFps") val videoFps: Float,
    @Json(name = "fromModeId") val fromModeId: Int,
    @Json(name = "result") val result: String,
    @Json(name = "displayOnTarget") val displayOnTarget: Boolean?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueRecorderDto(
    @Json(name = "enabled") val enabled: Boolean,
    @Json(name = "sampleCount") val sampleCount: Int,
    @Json(name = "coveredMs") val coveredMs: Long,
    @Json(name = "samples") val samples: PlaybackIssueRecorderSamplesDto?,
    @Json(name = "eventLines") val eventLines: List<String>,
    @Json(name = "recording") val recording: PlaybackIssueRecordingDto? = null,
    @Json(name = "marks") val marks: List<PlaybackIssueMarkDto> = emptyList(),
    @Json(name = "trimmedSamples") val trimmedSamples: Int = 0,
    @Json(name = "trimmedEventLines") val trimmedEventLines: Int = 0,
    @Json(name = "settings") val settings: Map<String, String>? = null,
    @Json(name = "route") val route: Map<String, String>? = null,
    @Json(name = "logLines") val logLines: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueRecordingDto(
    @Json(name = "startedAtMs") val startedAtMs: Long,
    @Json(name = "lengthMs") val lengthMs: Long,
    @Json(name = "endedBy") val endedBy: String?,
    @Json(name = "logBytes") val logBytes: Long = 0L,
    @Json(name = "logCapped") val logCapped: Boolean = false,
    @Json(name = "frameBucketEdgesMs") val frameBucketEdgesMs: List<Int>
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueMarkDto(
    @Json(name = "wallMs") val wallMs: Long,
    @Json(name = "positionMs") val positionMs: Long?,
    @Json(name = "elapsedMs") val elapsedMs: Long
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueRecorderSamplesDto(
    @Json(name = "ageMs") val ageMs: List<Long>,
    @Json(name = "readyAheadMs") val readyAheadMs: List<Int?>,
    @Json(name = "droppedFrames") val droppedFrames: List<Int?>,
    @Json(name = "audioUnderruns") val audioUnderruns: List<Int?>,
    @Json(name = "ownCpuTenthsOfPercent") val ownCpuTenthsOfPercent: List<Int?>,
    @Json(name = "rssKb") val rssKb: List<Int?>,
    @Json(name = "javaHeapKb") val javaHeapKb: List<Int?>,
    @Json(name = "nativeHeapKb") val nativeHeapKb: List<Int?>,
    @Json(name = "memAvailableKb") val memAvailableKb: List<Int?>,
    @Json(name = "bufferCapKb") val bufferCapKb: List<Int?>,
    @Json(name = "thermalStatus") val thermalStatus: List<Int?>,
    @Json(name = "loaderActive") val loaderActive: List<Int?>,
    @Json(name = "tunnelled") val tunnelled: List<Int?>,
    @Json(name = "playing") val playing: List<Int?>,
    @Json(name = "skippedFrames") val skippedFrames: List<Int?> = emptyList(),
    @Json(name = "frameLeadUs") val frameLeadUs: List<Int?> = emptyList(),
    @Json(name = "audioJitterAvgMs") val audioJitterAvgMs: List<Int?> = emptyList(),
    @Json(name = "audioJitterMaxMs") val audioJitterMaxMs: List<Int?> = emptyList(),
    @Json(name = "fillerCount") val fillerCount: List<Int?> = emptyList(),
    @Json(name = "audioPositionMs") val audioPositionMs: List<Int?> = emptyList(),
    @Json(name = "speedPercent") val speedPercent: List<Int?> = emptyList(),
    @Json(name = "connections") val connections: List<Int?> = emptyList(),
    @Json(name = "watchedMs") val watchedMs: List<Int?> = emptyList(),
    @Json(name = "swapFreeKb") val swapFreeKb: List<Int?> = emptyList(),
    @Json(name = "gcCount") val gcCount: List<Int?> = emptyList(),
    @Json(name = "gcMs") val gcMs: List<Int?> = emptyList(),
    @Json(name = "gcBlockingMs") val gcBlockingMs: List<Int?> = emptyList(),
    @Json(name = "audioQueueMs") val audioQueueMs: List<Int?> = emptyList(),
    @Json(name = "busyFlags") val busyFlags: List<Int?> = emptyList(),
    @Json(name = "subtitleCues") val subtitleCues: List<Int?> = emptyList(),
    @Json(name = "subtitlePictureCues") val subtitlePictureCues: List<Int?> = emptyList(),
    @Json(name = "audioHeadMs") val audioHeadMs: List<Int?> = emptyList(),
    @Json(name = "audioLatencyMs") val audioLatencyMs: List<Int?> = emptyList(),
    @Json(name = "audioClockSource") val audioClockSource: List<Int?> = emptyList(),
    @Json(name = "audioWriteStalls") val audioWriteStalls: List<Int?> = emptyList(),
    @Json(name = "videoPath") val videoPath: List<Int?> = emptyList(),
    @Json(name = "pictureHolds") val pictureHolds: List<Int?> = emptyList(),
    @Json(name = "videoClockCorrections") val videoClockCorrections: List<Int?> = emptyList(),
    @Json(name = "pictureOffsetMs") val pictureOffsetMs: List<Int?> = emptyList(),
    /** One row per sample; an empty row is a sample whose frame times could not be measured. */
    @Json(name = "frameBuckets") val frameBuckets: List<List<Int>> = emptyList(),
    @Json(name = "frameBucketEdgesMs") val frameBucketEdgesMs: List<Int> = emptyList(),
    /** Gaps between the times frames were due on screen, in film frame periods; one row per sample, empty when not timed. */
    @Json(name = "releaseGapBuckets") val releaseGapBuckets: List<List<Int>> = emptyList(),
    @Json(name = "releaseGapEdgesFramePeriods") val releaseGapEdgesFramePeriods: List<Float> = emptyList(),
    /** Frames handed over less than 12 ms before they were due, or late. */
    @Json(name = "tightFrames") val tightFrames: List<Int?> = emptyList(),
    /** Gaps between the times frames reached the screen, in the bands of [releaseGapBuckets]; empty when not timed. */
    @Json(name = "shownGapBuckets") val shownGapBuckets: List<List<Int>> = emptyList(),
    /** How long after its due time each frame reached the screen. */
    @Json(name = "shownDelayBuckets") val shownDelayBuckets: List<List<Int>> = emptyList(),
    @Json(name = "shownDelayEdgesMs") val shownDelayEdgesMs: List<Int> = emptyList(),
    /** Where the due times lay between two screen ticks, in tenths of a tick. */
    @Json(name = "duePhaseBuckets") val duePhaseBuckets: List<List<Int>> = emptyList(),
    /** Thousandths of a tick the screen moved off an even beat since the last sample. */
    @Json(name = "screenTickShift") val screenTickShift: List<Int?> = emptyList(),
    /** How far the sound position wandered against the system clock within the sample, in microseconds. */
    @Json(name = "soundClockWanderUs") val soundClockWanderUs: List<Int?> = emptyList(),
    /** 1 within five seconds of a start, seek, resume or track change. */
    @Json(name = "settling") val settling: List<Int?> = emptyList()
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueNetworkDto(
    @Json(name = "connection") val connection: String?,
    @Json(name = "viaVpn") val viaVpn: Boolean,
    @Json(name = "wifiGeneration") val wifiGeneration: Int? = null,
    @Json(name = "wifiBandGhz") val wifiBandGhz: String? = null,
    @Json(name = "wifiSignalDbm") val wifiSignalDbm: Int? = null,
    @Json(name = "wifiLinkMbps") val wifiLinkMbps: Int? = null,
    @Json(name = "ethernetSpeedMbps") val ethernetSpeedMbps: Int? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueBoxDto(
    @Json(name = "socModel") val socModel: String?,
    @Json(name = "totalMemoryMb") val totalMemoryMb: Long?,
    @Json(name = "lowRamDevice") val lowRamDevice: Boolean?,
    @Json(name = "freeStorageMb") val freeStorageMb: Long?,
    @Json(name = "uptimeSeconds") val uptimeSeconds: Long,
    @Json(name = "swapTotalMb") val swapTotalMb: Long? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueViewerDto(
    @Json(name = "problems") val problems: List<String>,
    @Json(name = "whenHappened") val whenHappened: String? = null,
    @Json(name = "note") val note: String? = null,
    @Json(name = "checkShown") val checkShown: String? = null,
    @Json(name = "checkCounted") val checkCounted: String? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueAppDto(
    @Json(name = "applicationId") val applicationId: String,
    @Json(name = "versionName") val versionName: String,
    @Json(name = "versionCode") val versionCode: Long,
    @Json(name = "debugBuild") val debugBuild: Boolean,
    @Json(name = "commit") val commit: String? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueDeviceDto(
    @Json(name = "manufacturer") val manufacturer: String,
    @Json(name = "brand") val brand: String,
    @Json(name = "model") val model: String,
    @Json(name = "product") val product: String,
    @Json(name = "androidRelease") val androidRelease: String,
    @Json(name = "sdkInt") val sdkInt: Int,
    @Json(name = "supportedAbis") val supportedAbis: List<String>,
    @Json(name = "fingerprint") val fingerprint: String? = null,
    @Json(name = "incremental") val incremental: String? = null,
    @Json(name = "securityPatch") val securityPatch: String? = null,
    @Json(name = "kernelRelease") val kernelRelease: String? = null,
    @Json(name = "kernelBuild") val kernelBuild: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueContentDto(
    @Json(name = "title") val title: String?,
    @Json(name = "contentName") val contentName: String?,
    @Json(name = "contentId") val contentId: String?,
    @Json(name = "contentType") val contentType: String?,
    @Json(name = "videoId") val videoId: String?,
    @Json(name = "season") val season: Int?,
    @Json(name = "episode") val episode: Int?,
    @Json(name = "episodeTitle") val episodeTitle: String?,
    @Json(name = "releaseYear") val releaseYear: String?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueStreamDto(
    @Json(name = "host") val host: String?,
    @Json(name = "scheme") val scheme: String?,
    @Json(name = "port") val port: Int?,
    @Json(name = "urlHash") val urlHash: String?,
    @Json(name = "urlWithoutQueryHash") val urlWithoutQueryHash: String?,
    @Json(name = "fileExtension") val fileExtension: String?,
    @Json(name = "mimeType") val mimeType: String?,
    @Json(name = "streamName") val streamName: String?,
    @Json(name = "addonName") val addonName: String?,
    @Json(name = "videoHash") val videoHash: String?,
    @Json(name = "videoSize") val videoSize: Long?,
    @Json(name = "requestHeaderNames") val requestHeaderNames: List<String>,
    @Json(name = "responseHeaderNames") val responseHeaderNames: List<String>,
    @Json(name = "filename") val filename: String? = null,
    @Json(name = "provider") val provider: String? = null,
    @Json(name = "sourceDetail") val sourceDetail: String? = null
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlayerDto(
    @Json(name = "engine") val engine: String,
    @Json(name = "positionMs") val positionMs: Long?,
    @Json(name = "durationMs") val durationMs: Long?,
    @Json(name = "bufferedPositionMs") val bufferedPositionMs: Long?,
    @Json(name = "audioTrack") val audioTrack: String?,
    @Json(name = "subtitleTrack") val subtitleTrack: String?,
    @Json(name = "isTorrentStream") val isTorrentStream: Boolean
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueErrorDto(
    @Json(name = "displayMessage") val displayMessage: String?,
    @Json(name = "errorCode") val errorCode: Int?,
    @Json(name = "errorCodeName") val errorCodeName: String?,
    @Json(name = "exceptionClass") val exceptionClass: String?,
    @Json(name = "causeClass") val causeClass: String?,
    @Json(name = "causeMessage") val causeMessage: String?,
    @Json(name = "httpStatus") val httpStatus: Int?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueLoadingDto(
    @Json(name = "phase") val phase: String,
    @Json(name = "message") val message: String?,
    @Json(name = "progress") val progress: Float?,
    @Json(name = "elapsedMs") val elapsedMs: Long,
    @Json(name = "phaseElapsedMs") val phaseElapsedMs: Long,
    @Json(name = "reportReason") val reportReason: String,
    @Json(name = "loadingOverlayVisible") val loadingOverlayVisible: Boolean,
    @Json(name = "loadingStatusVisible") val loadingStatusVisible: Boolean,
    @Json(name = "hasRenderedFirstFrame") val hasRenderedFirstFrame: Boolean,
    @Json(name = "exoPlayerCreated") val exoPlayerCreated: Boolean,
    @Json(name = "exoPlaybackState") val exoPlaybackState: Int?,
    @Json(name = "exoPlaybackStateName") val exoPlaybackStateName: String?,
    @Json(name = "exoIsLoading") val exoIsLoading: Boolean?,
    @Json(name = "exoPlayWhenReady") val exoPlayWhenReady: Boolean?,
    @Json(name = "mpvAttached") val mpvAttached: Boolean,
    @Json(name = "startupRetryCount") val startupRetryCount: Int,
    @Json(name = "errorRetryCount") val errorRetryCount: Int,
    @Json(name = "timeoutRecoveryAttempts") val timeoutRecoveryAttempts: Int,
    @Json(name = "isLoadingAddonSubtitles") val isLoadingAddonSubtitles: Boolean,
    @Json(name = "addonSubtitlesCount") val addonSubtitlesCount: Int,
    @Json(name = "isLoadingSourceStreams") val isLoadingSourceStreams: Boolean,
    @Json(name = "isLoadingEpisodeStreams") val isLoadingEpisodeStreams: Boolean,
    @Json(name = "torrentDownloadSpeed") val torrentDownloadSpeed: Long,
    @Json(name = "torrentPeers") val torrentPeers: Int,
    @Json(name = "torrentSeeds") val torrentSeeds: Int,
    @Json(name = "rawEventLines") val rawEventLines: List<String>,
    @Json(name = "events") val events: List<PlaybackIssueLoadingEventDto>
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueLoadingEventDto(
    @Json(name = "timeMs") val timeMs: Long,
    @Json(name = "elapsedMs") val elapsedMs: Long,
    @Json(name = "phase") val phase: String,
    @Json(name = "message") val message: String?,
    @Json(name = "progress") val progress: Float?,
    @Json(name = "detail") val detail: String?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueDiagnosticsDto(
    @Json(name = "timestampMs") val timestampMs: Long,
    @Json(name = "host") val host: String,
    @Json(name = "hdrCapsKnown") val hdrCapsKnown: Boolean,
    @Json(name = "displayDv") val displayDv: Boolean,
    @Json(name = "displayHdr10") val displayHdr10: Boolean,
    @Json(name = "displayHdr10Plus") val displayHdr10Plus: Boolean,
    @Json(name = "codecDv7Supported") val codecDv7Supported: Boolean,
    @Json(name = "dv81DecoderName") val dv81DecoderName: String?,
    @Json(name = "bridgeReady") val bridgeReady: Boolean,
    @Json(name = "bridgeVersion") val bridgeVersion: String?,
    @Json(name = "bridgeReason") val bridgeReason: String?,
    @Json(name = "dv7ModeRequested") val dv7ModeRequested: String,
    @Json(name = "dv7ModeEffective") val dv7ModeEffective: String,
    @Json(name = "dv7AutoDecision") val dv7AutoDecision: String?,
    @Json(name = "bufferEngineEnabled") val bufferEngineEnabled: Boolean,
    @Json(name = "parallelNetworkEnabled") val parallelNetworkEnabled: Boolean,
    @Json(name = "firstFrameMs") val firstFrameMs: Long,
    @Json(name = "dv7DoviCalls") val dv7DoviCalls: Int,
    @Json(name = "dv7DoviSuccess") val dv7DoviSuccess: Int,
    @Json(name = "dv7DoviSignalRewrites") val dv7DoviSignalRewrites: Int,
    @Json(name = "dvSourceProfile") val dvSourceProfile: String?,
    @Json(name = "videoResolution") val videoResolution: String?,
    @Json(name = "videoCodec") val videoCodec: String?,
    @Json(name = "videoHdrType") val videoHdrType: String?,
    @Json(name = "rebufferCount") val rebufferCount: Int,
    @Json(name = "rebufferTotalMs") val rebufferTotalMs: Long,
    @Json(name = "result") val result: String
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackSettingsDto(
    @Json(name = "playerPreference") val playerPreference: String,
    @Json(name = "internalPlayerEngine") val internalPlayerEngine: String,
    @Json(name = "resolvedInternalPlayerEngine") val resolvedInternalPlayerEngine: String,
    @Json(name = "autoSwitchInternalPlayerOnError") val autoSwitchInternalPlayerOnError: Boolean,
    @Json(name = "decoderPriority") val decoderPriority: Int,
    @Json(name = "decoderPriorityName") val decoderPriorityName: String,
    @Json(name = "effectiveDecoderPriority") val effectiveDecoderPriority: Int,
    @Json(name = "effectiveDecoderPriorityName") val effectiveDecoderPriorityName: String,
    @Json(name = "downmixEnabled") val downmixEnabled: Boolean,
    @Json(name = "audioOutputChannels") val audioOutputChannels: String,
    @Json(name = "maintainOriginalAudioOnDownmix") val maintainOriginalAudioOnDownmix: Boolean,
    @Json(name = "tunnelingEnabled") val tunnelingEnabled: Boolean,
    @Json(name = "tunnelingEffective") val tunnelingEffective: Boolean,
    @Json(name = "forceOpticalPassthrough") val forceOpticalPassthrough: Boolean,
    @Json(name = "skipSilence") val skipSilence: Boolean,
    @Json(name = "audioAmplificationDb") val audioAmplificationDb: Int,
    @Json(name = "centerMixLevelDb") val centerMixLevelDb: Int,
    @Json(name = "persistAudioAmplification") val persistAudioAmplification: Boolean,
    @Json(name = "rememberAudioDelayPerDevice") val rememberAudioDelayPerDevice: Boolean,
    @Json(name = "preferredAudioLanguage") val preferredAudioLanguage: String,
    @Json(name = "secondaryPreferredAudioLanguage") val secondaryPreferredAudioLanguage: String?,
    @Json(name = "preferredSubtitleLanguage") val preferredSubtitleLanguage: String,
    @Json(name = "secondaryPreferredSubtitleLanguage") val secondaryPreferredSubtitleLanguage: String?,
    @Json(name = "tertiaryPreferredSubtitleLanguage") val tertiaryPreferredSubtitleLanguage: String? = null,
    @Json(name = "useForcedSubtitles") val useForcedSubtitles: Boolean,
    @Json(name = "preferSdhSubtitles") val preferSdhSubtitles: Boolean = false,
    @Json(name = "stripSdhEffective") val stripSdhEffective: Boolean = false,
    @Json(name = "showOnlyPreferredSubtitleLanguages") val showOnlyPreferredSubtitleLanguages: Boolean,
    @Json(name = "useLibass") val useLibass: Boolean,
    @Json(name = "activePlayerUsesLibass") val activePlayerUsesLibass: Boolean,
    @Json(name = "libassRenderType") val libassRenderType: String,
    @Json(name = "addonSubtitleStartupMode") val addonSubtitleStartupMode: String = "SIDECAR",
    @Json(name = "externalPlayerForwardSubtitles") val externalPlayerForwardSubtitles: Boolean,
    @Json(name = "subtitleOrganizationMode") val subtitleOrganizationMode: String,
    @Json(name = "loadingOverlayEnabled") val loadingOverlayEnabled: Boolean,
    @Json(name = "showPlayerLoadingStatus") val showPlayerLoadingStatus: Boolean,
    @Json(name = "playbackIssueReportsEnabled") val playbackIssueReportsEnabled: Boolean,
    @Json(name = "dv5ToDv81Enabled") val dv5ToDv81Enabled: Boolean,
    @Json(name = "dv7HandlingMode") val dv7HandlingMode: String,
    @Json(name = "dv7LibdoviModeOverride") val dv7LibdoviModeOverride: Int,
    @Json(name = "stripHdr10PlusSei") val stripHdr10PlusSei: Boolean,
    @Json(name = "mpvHardwareDecodeMode") val mpvHardwareDecodeMode: String,
    @Json(name = "frameRateMatchingMode") val frameRateMatchingMode: String,
    @Json(name = "resolutionMatchingEnabled") val resolutionMatchingEnabled: Boolean,
    @Json(name = "resizeMode") val resizeMode: Int,
    @Json(name = "aspectMode") val aspectMode: String,
    @Json(name = "bufferEngineEnabled") val bufferEngineEnabled: Boolean,
    @Json(name = "minBufferMs") val minBufferMs: Int,
    @Json(name = "maxBufferMs") val maxBufferMs: Int,
    @Json(name = "bufferForPlaybackMs") val bufferForPlaybackMs: Int,
    @Json(name = "bufferForPlaybackAfterRebufferMs") val bufferForPlaybackAfterRebufferMs: Int,
    @Json(name = "targetBufferSizeMb") val targetBufferSizeMb: Int,
    @Json(name = "backBufferDurationMs") val backBufferDurationMs: Int,
    @Json(name = "effectiveBackBufferDurationMs") val effectiveBackBufferDurationMs: Int,
    @Json(name = "retainBackBufferFromKeyframe") val retainBackBufferFromKeyframe: Boolean,
    @Json(name = "parallelNetworkEnabled") val parallelNetworkEnabled: Boolean,
    @Json(name = "bufferBudgetManaged") val bufferBudgetManaged: Boolean,
    @Json(name = "allowLargeTargetBuffer") val allowLargeTargetBuffer: Boolean,
    @Json(name = "vodCacheEnabled") val vodCacheEnabled: Boolean,
    @Json(name = "vodCacheSizeMode") val vodCacheSizeMode: String,
    @Json(name = "vodCacheSizeMb") val vodCacheSizeMb: Int,
    @Json(name = "useParallelConnections") val useParallelConnections: Boolean,
    @Json(name = "parallelConnectionCount") val parallelConnectionCount: Int,
    @Json(name = "parallelChunkSizeKb") val parallelChunkSizeKb: Int,
    @Json(name = "enableHttp2") val enableHttp2: Boolean,
    @Json(name = "nuvioPerformanceModeEnabled") val nuvioPerformanceModeEnabled: Boolean,
    @Json(name = "streamAutoPlayMode") val streamAutoPlayMode: String,
    @Json(name = "streamAutoPlaySource") val streamAutoPlaySource: String,
    @Json(name = "streamAutoPlayNextEpisodeEnabled") val streamAutoPlayNextEpisodeEnabled: Boolean,
    @Json(name = "streamAutoPlayPreferBingeGroupForNextEpisode") val streamAutoPlayPreferBingeGroupForNextEpisode: Boolean,
    @Json(name = "streamAutoPlayReuseBingeGroup") val streamAutoPlayReuseBingeGroup: Boolean,
    @Json(name = "streamAutoPlayTimeoutSeconds") val streamAutoPlayTimeoutSeconds: Int,
    @Json(name = "stillWatchingEnabled") val stillWatchingEnabled: Boolean,
    @Json(name = "stillWatchingEpisodeThreshold") val stillWatchingEpisodeThreshold: Int,
    @Json(name = "nextEpisodeThresholdMode") val nextEpisodeThresholdMode: String,
    @Json(name = "nextEpisodeThresholdPercent") val nextEpisodeThresholdPercent: Float,
    @Json(name = "nextEpisodeThresholdMinutesBeforeEnd") val nextEpisodeThresholdMinutesBeforeEnd: Float,
    @Json(name = "streamReuseLastLinkEnabled") val streamReuseLastLinkEnabled: Boolean,
    @Json(name = "streamReuseLastLinkCacheHours") val streamReuseLastLinkCacheHours: Int
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackAnalyticsDto(
    @Json(name = "schemaVersion") val schemaVersion: Int,
    @Json(name = "sessionStartedAtMs") val sessionStartedAtMs: Long,
    @Json(name = "capturedAtMs") val capturedAtMs: Long,
    @Json(name = "elapsedMs") val elapsedMs: Long,
    @Json(name = "clickToFirstFrameMs") val clickToFirstFrameMs: Long?,
    @Json(name = "initToFirstFrameMs") val initToFirstFrameMs: Long?,
    @Json(name = "startPositionMs") val startPositionMs: Long?,
    @Json(name = "eventCount") val eventCount: Int,
    @Json(name = "lastEventElapsedMs") val lastEventElapsedMs: Long?,
    @Json(name = "playbackState") val playbackState: Int?,
    @Json(name = "playbackStateName") val playbackStateName: String?,
    @Json(name = "playWhenReady") val playWhenReady: Boolean?,
    @Json(name = "isPlaying") val isPlaying: Boolean?,
    @Json(name = "isLoading") val isLoading: Boolean?,
    @Json(name = "playbackSpeed") val playbackSpeed: Float?,
    @Json(name = "playbackPitch") val playbackPitch: Float?,
    @Json(name = "positionMs") val positionMs: Long?,
    @Json(name = "bufferedPositionMs") val bufferedPositionMs: Long?,
    @Json(name = "durationMs") val durationMs: Long?,
    @Json(name = "bufferedPercentage") val bufferedPercentage: Int?,
    @Json(name = "firstFrameElapsedMs") val firstFrameElapsedMs: Long?,
    @Json(name = "renderedFirstFrameCount") val renderedFirstFrameCount: Int,
    @Json(name = "rebufferCount") val rebufferCount: Int,
    @Json(name = "rebufferTotalMs") val rebufferTotalMs: Long,
    @Json(name = "currentRebufferMs") val currentRebufferMs: Long,
    @Json(name = "positionStallCount") val positionStallCount: Int,
    @Json(name = "longestPositionStallMs") val longestPositionStallMs: Long,
    @Json(name = "droppedFrames") val droppedFrames: Int,
    @Json(name = "maxDroppedFramesInEvent") val maxDroppedFramesInEvent: Int,
    @Json(name = "videoDecoderName") val videoDecoderName: String?,
    @Json(name = "videoDecoderInitMs") val videoDecoderInitMs: Long?,
    @Json(name = "videoDecoderReleaseCount") val videoDecoderReleaseCount: Int,
    @Json(name = "videoRenderedOutputBuffers") val videoRenderedOutputBuffers: Int?,
    @Json(name = "videoDroppedBuffers") val videoDroppedBuffers: Int?,
    @Json(name = "videoMaxConsecutiveDroppedBuffers") val videoMaxConsecutiveDroppedBuffers: Int?,
    @Json(name = "videoFrameProcessingOffsetAverageUs") val videoFrameProcessingOffsetAverageUs: Long?,
    @Json(name = "videoFormat") val videoFormat: PlaybackIssuePlaybackFormatDto?,
    @Json(name = "audioDecoderName") val audioDecoderName: String?,
    @Json(name = "audioDecoderInitMs") val audioDecoderInitMs: Long?,
    @Json(name = "audioDecoderReleaseCount") val audioDecoderReleaseCount: Int,
    @Json(name = "audioUnderrunCount") val audioUnderrunCount: Int,
    @Json(name = "audioUnderrunBufferSize") val audioUnderrunBufferSize: Int?,
    @Json(name = "audioUnderrunBufferSizeMs") val audioUnderrunBufferSizeMs: Long?,
    @Json(name = "audioUnderrunElapsedSinceLastFeedMs") val audioUnderrunElapsedSinceLastFeedMs: Long?,
    @Json(name = "audioFormat") val audioFormat: PlaybackIssuePlaybackFormatDto?,
    @Json(name = "bandwidthEstimateBps") val bandwidthEstimateBps: Long?,
    @Json(name = "bandwidthTransferDurationMs") val bandwidthTransferDurationMs: Int?,
    @Json(name = "bandwidthBytesTransferred") val bandwidthBytesTransferred: Long?,
    @Json(name = "loadStartedCount") val loadStartedCount: Int,
    @Json(name = "loadCompletedCount") val loadCompletedCount: Int,
    @Json(name = "loadCanceledCount") val loadCanceledCount: Int,
    @Json(name = "loadErrorCount") val loadErrorCount: Int,
    @Json(name = "totalBytesLoaded") val totalBytesLoaded: Long,
    @Json(name = "lastLoad") val lastLoad: PlaybackIssuePlaybackLoadDto?,
    @Json(name = "lastLoadError") val lastLoadError: PlaybackIssuePlaybackLoadErrorDto?,
    @Json(name = "rawEventLines") val rawEventLines: List<String>,
    @Json(name = "events") val events: List<PlaybackIssuePlaybackEventDto>,
    @Json(name = "rawEvents") val rawEvents: List<String>,
    @Json(name = "deepExoEvents") val deepExoEvents: List<PlaybackIssuePlaybackEventDto>,
    @Json(name = "exoEvents") val exoEvents: List<PlaybackIssuePlaybackEventDto>,
    @Json(name = "stutterSignals") val stutterSignals: List<PlaybackIssuePlaybackEventDto>,
    @Json(name = "healthSnapshots") val healthSnapshots: List<PlaybackIssuePlaybackHealthSnapshotDto>,
    @Json(name = "startupStages") val startupStages: List<PlaybackIssueLoadingEventDto>
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackHealthSnapshotDto(
    @Json(name = "timeMs") val timeMs: Long,
    @Json(name = "elapsedMs") val elapsedMs: Long,
    @Json(name = "playbackState") val playbackState: String?,
    @Json(name = "playWhenReady") val playWhenReady: Boolean?,
    @Json(name = "isPlaying") val isPlaying: Boolean?,
    @Json(name = "isLoading") val isLoading: Boolean?,
    @Json(name = "playbackSpeed") val playbackSpeed: Float?,
    @Json(name = "playbackPitch") val playbackPitch: Float?,
    @Json(name = "positionMs") val positionMs: Long?,
    @Json(name = "bufferedPositionMs") val bufferedPositionMs: Long?,
    @Json(name = "durationMs") val durationMs: Long?,
    @Json(name = "bufferedPercentage") val bufferedPercentage: Int?,
    @Json(name = "droppedFrames") val droppedFrames: Int,
    @Json(name = "audioUnderrunCount") val audioUnderrunCount: Int,
    @Json(name = "rebufferCount") val rebufferCount: Int,
    @Json(name = "rebufferTotalMs") val rebufferTotalMs: Long,
    @Json(name = "bandwidthEstimateBps") val bandwidthEstimateBps: Long?,
    @Json(name = "totalBytesLoaded") val totalBytesLoaded: Long,
    @Json(name = "loadStartedCount") val loadStartedCount: Int,
    @Json(name = "loadCompletedCount") val loadCompletedCount: Int,
    @Json(name = "loadCanceledCount") val loadCanceledCount: Int,
    @Json(name = "loadErrorCount") val loadErrorCount: Int
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackFormatDto(
    @Json(name = "trackType") val trackType: String?,
    @Json(name = "sampleMimeType") val sampleMimeType: String?,
    @Json(name = "containerMimeType") val containerMimeType: String?,
    @Json(name = "codecs") val codecs: String?,
    @Json(name = "id") val id: String?,
    @Json(name = "label") val label: String?,
    @Json(name = "language") val language: String?,
    @Json(name = "width") val width: Int?,
    @Json(name = "height") val height: Int?,
    @Json(name = "frameRate") val frameRate: Float?,
    @Json(name = "bitrate") val bitrate: Int?,
    @Json(name = "channelCount") val channelCount: Int?,
    @Json(name = "sampleRate") val sampleRate: Int?,
    @Json(name = "colorTransfer") val colorTransfer: Int?,
    @Json(name = "selectionFlags") val selectionFlags: Int?,
    @Json(name = "roleFlags") val roleFlags: Int?,
    @Json(name = "support") val support: String?,
    @Json(name = "decoderReuseResult") val decoderReuseResult: String?,
    @Json(name = "decoderDiscardReasons") val decoderDiscardReasons: Int?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackLoadDto(
    @Json(name = "host") val host: String?,
    @Json(name = "scheme") val scheme: String?,
    @Json(name = "dataType") val dataType: String?,
    @Json(name = "trackType") val trackType: String?,
    @Json(name = "httpMethod") val httpMethod: String?,
    @Json(name = "position") val position: Long?,
    @Json(name = "length") val length: Long?,
    @Json(name = "durationMs") val durationMs: Long?,
    @Json(name = "bytesLoaded") val bytesLoaded: Long?,
    @Json(name = "responseHeaderNames") val responseHeaderNames: List<String>
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackLoadErrorDto(
    @Json(name = "host") val host: String?,
    @Json(name = "dataType") val dataType: String?,
    @Json(name = "trackType") val trackType: String?,
    @Json(name = "exceptionClass") val exceptionClass: String?,
    @Json(name = "message") val message: String?,
    @Json(name = "httpStatus") val httpStatus: Int?,
    @Json(name = "wasCanceled") val wasCanceled: Boolean,
    @Json(name = "bytesLoaded") val bytesLoaded: Long?,
    @Json(name = "durationMs") val durationMs: Long?
)

@JsonClass(generateAdapter = true)
data class PlaybackIssuePlaybackEventDto(
    @Json(name = "timeMs") val timeMs: Long,
    @Json(name = "elapsedMs") val elapsedMs: Long,
    @Json(name = "name") val name: String,
    @Json(name = "playbackState") val playbackState: String?,
    @Json(name = "positionMs") val positionMs: Long?,
    @Json(name = "bufferedPositionMs") val bufferedPositionMs: Long?,
    @Json(name = "details") val details: Map<String, String>
)

@JsonClass(generateAdapter = true)
data class PlaybackIssueReportResponseDto(
    @Json(name = "reportId") val reportId: String? = null,
    @Json(name = "id") val id: String? = null,
    @Json(name = "followUrl") val followUrl: String? = null
)
