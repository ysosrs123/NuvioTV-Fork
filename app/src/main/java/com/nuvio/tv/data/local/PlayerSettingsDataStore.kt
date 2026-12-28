package com.nuvio.tv.data.local

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.model.SubtitleFont
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.player.ImportedSubtitleFonts
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.player.BufferAhead
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import javax.inject.Inject
import javax.inject.Singleton
import com.nuvio.tv.ui.util.languageCodeToName
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.nuvio.tv.ui.screens.player.NuvioExoPlayerPerformanceHelper
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import java.io.IOException

/**
 * Available subtitle languages
 */
data class SubtitleLanguage(
    val code: String,
    val name: String
)

val SubtitleLanguage.displayName: String
    get() = languageCodeToName(code)

const val SUBTITLE_LANGUAGE_FORCED = "forced"

object SubtitleLanguageOption {
    const val DEVICE = "device"
}

val AVAILABLE_SUBTITLE_LANGUAGES = listOf(
    SubtitleLanguage("af", "Afrikaans"),
    SubtitleLanguage("sq", "Albanian"),
    SubtitleLanguage("am", "Amharic"),
    SubtitleLanguage("ar", "Arabic"),
    SubtitleLanguage("hy", "Armenian"),
    SubtitleLanguage("az", "Azerbaijani"),
    SubtitleLanguage("eu", "Basque"),
    SubtitleLanguage("be", "Belarusian"),
    SubtitleLanguage("bn", "Bengali"),
    SubtitleLanguage("bs", "Bosnian"),
    SubtitleLanguage("bg", "Bulgarian"),
    SubtitleLanguage("my", "Burmese"),
    SubtitleLanguage("ca", "Catalan"),
    SubtitleLanguage("zh", "Chinese"),
    SubtitleLanguage("zh-CN", "Chinese (Simplified)"),
    SubtitleLanguage("zh-TW", "Chinese (Traditional)"),
    SubtitleLanguage("hr", "Croatian"),
    SubtitleLanguage("cs", "Czech"),
    SubtitleLanguage("da", "Danish"),
    SubtitleLanguage("nl", "Dutch"),
    SubtitleLanguage("en", "English"),
    SubtitleLanguage("et", "Estonian"),
    SubtitleLanguage("tl", "Filipino"),
    SubtitleLanguage("fi", "Finnish"),
    SubtitleLanguage("fr", "French"),
    SubtitleLanguage("gl", "Galician"),
    SubtitleLanguage("ka", "Georgian"),
    SubtitleLanguage("de", "German"),
    SubtitleLanguage("el", "Greek"),
    SubtitleLanguage("gu", "Gujarati"),
    SubtitleLanguage("he", "Hebrew"),
    SubtitleLanguage("hi", "Hindi"),
    SubtitleLanguage("hu", "Hungarian"),
    SubtitleLanguage("is", "Icelandic"),
    SubtitleLanguage("id", "Indonesian"),
    SubtitleLanguage("ga", "Irish"),
    SubtitleLanguage("it", "Italian"),
    SubtitleLanguage("ja", "Japanese"),
    SubtitleLanguage("kn", "Kannada"),
    SubtitleLanguage("kk", "Kazakh"),
    SubtitleLanguage("km", "Khmer"),
    SubtitleLanguage("ko", "Korean"),
    SubtitleLanguage("lo", "Lao"),
    SubtitleLanguage("lv", "Latvian"),
    SubtitleLanguage("lt", "Lithuanian"),
    SubtitleLanguage("mk", "Macedonian"),
    SubtitleLanguage("ms", "Malay"),
    SubtitleLanguage("ml", "Malayalam"),
    SubtitleLanguage("mt", "Maltese"),
    SubtitleLanguage("mr", "Marathi"),
    SubtitleLanguage("mn", "Mongolian"),
    SubtitleLanguage("ne", "Nepali"),
    SubtitleLanguage("no", "Norwegian"),
    SubtitleLanguage("pa", "Punjabi"),
    SubtitleLanguage("fa", "Persian"),
    SubtitleLanguage("pl", "Polish"),
    SubtitleLanguage("pt", "Portuguese (Portugal)"),
    SubtitleLanguage("pt-br", "Portuguese (Brazil)"),
    SubtitleLanguage("ro", "Romanian"),
    SubtitleLanguage("ru", "Russian"),
    SubtitleLanguage("sr", "Serbian"),
    SubtitleLanguage("si", "Sinhala"),
    SubtitleLanguage("sk", "Slovak"),
    SubtitleLanguage("sl", "Slovenian"),
    SubtitleLanguage("es", "Spanish"),
    SubtitleLanguage("es-419", "Spanish (Latin America)"),
    SubtitleLanguage("sw", "Swahili"),
    SubtitleLanguage("sv", "Swedish"),
    SubtitleLanguage("ta", "Tamil"),
    SubtitleLanguage("te", "Telugu"),
    SubtitleLanguage("th", "Thai"),
    SubtitleLanguage("tr", "Turkish"),
    SubtitleLanguage("uk", "Ukrainian"),
    SubtitleLanguage("ur", "Urdu"),
    SubtitleLanguage("uz", "Uzbek"),
    SubtitleLanguage("vi", "Vietnamese"),
    SubtitleLanguage("cy", "Welsh"),
    SubtitleLanguage("zu", "Zulu")
)

val AVAILABLE_TMDB_LANGUAGES = AVAILABLE_SUBTITLE_LANGUAGES + listOf(
    SubtitleLanguage("en-AU", "English (Australia)"),
    SubtitleLanguage("en-CA", "English (Canada)"),
    SubtitleLanguage("en-GB", "English (United Kingdom)"),
)

private fun isSubtitleLanguageChoice(language: String?): Boolean {
    val normalized = language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
    return normalized != "none" && normalized != SUBTITLE_LANGUAGE_FORCED
}

/**
 * Data class representing subtitle style settings
 */
data class SubtitleStyleSettings(
    val preferredLanguage: String = "en",
    val isPreferredLanguageSystemDefault: Boolean = true,
    val secondaryPreferredLanguage: String? = null,
    val tertiaryPreferredLanguage: String? = null,
    val preferredLanguageBeforeOff: String? = null,
    val useForcedSubtitles: Boolean = false,
    val preferAddonSubtitles: Boolean = false,
    val showOnlyPreferredLanguages: Boolean = false,
    val stripSdh: Boolean = false,
    val preferSdhSubtitles: Boolean = false,
    val size: Int = 100, // Percentage (50-200)
    val verticalOffset: Int = 5, // Percentage from bottom (-20 to 50)
    val bold: Boolean = false,
    val textColor: Int = Color.White.toArgb(),
    val backgroundColor: Int = Color.Transparent.toArgb(),
    val outlineEnabled: Boolean = true,
    val outlineColor: Int = Color.Black.toArgb(),
    val outlineWidth: Int = 2, // 1-5
    val bitmapSize: Int = 100, // Independent image-subtitle scale (50-200)
    val assSize: Int = 100, // ASS/SSA scale (50-200); these tracks keep their own font and colours
    val font: SubtitleFont? = null, // null retains each renderer's existing default
    val edgeStyle: SubtitleEdgeStyle? = null, // null preserves the legacy outline toggle
    val outlineSize: SubtitleOutlineSize? = null, // null follows the legacy edge choice
    val shadowEnabled: Boolean? = null, // null follows the legacy edge choice
    val shadowOpacity: Int = DEFAULT_SUBTITLE_SHADOW_OPACITY, // 10-100 in steps of 10
    val shadowSize: Int = DEFAULT_SUBTITLE_SHADOW_SIZE, // 1-8, 2 = the shadow earlier builds drew
    /** An imported font, drawn instead of [font] while its file is on this device. */
    val importedFontId: String? = null,
    val hdrStyleEnabled: Boolean = false,
    val hdrTextColor: Int = Color.White.toArgb(),
    val hdrBrightness: Int = HDR_BRIGHTNESS_DEFAULT, // 0-100, see hdrBrightnessFactor
    val hdrDimPlayerControls: Boolean = false
) {
    /** What the players use: Prefer SDH sets Strip SDH aside without changing its saved value. */
    val effectiveStripSdh: Boolean
        get() = stripSdh && !preferSdhSubtitles

    val effectiveEdgeStyle: SubtitleEdgeStyle
        get() = edgeStyle ?: if (outlineEnabled) SubtitleEdgeStyle.OUTLINE else SubtitleEdgeStyle.NONE

    val effectiveOutlineSize: SubtitleOutlineSize
        get() = outlineSize ?: effectiveEdgeStyle.toOutlineSize()

    val effectiveShadowEnabled: Boolean
        get() = shadowEnabled ?: effectiveEdgeStyle.hasShadow()

    val hasPreferredSubtitleLanguage: Boolean
        get() = isSubtitleLanguageChoice(preferredLanguage) || isSubtitleLanguageChoice(secondaryPreferredLanguage) ||
            isSubtitleLanguageChoice(tertiaryPreferredLanguage)

    val filtersToPreferredLanguages: Boolean
        get() = showOnlyPreferredLanguages && hasPreferredSubtitleLanguage

    /**
     * The style to render with: on HDR/Dolby Vision video with the override enabled, the HDR text
     * color replaces the text color and every subtitle color is dimmed by the HDR brightness.
     */
    fun forVideo(isHdrVideo: Boolean): SubtitleStyleSettings {
        if (!isHdrVideo || !hdrStyleEnabled) return this
        val factor = hdrBrightnessFactor(hdrBrightness)
        return copy(
            textColor = scaleColorBrightness(hdrTextColor, factor),
            backgroundColor = scaleColorBrightness(backgroundColor, factor),
            outlineColor = scaleColorBrightness(outlineColor, factor)
        )
    }

    /**
     * Brightness factor for the player controls and menus drawn over the video: the HDR brightness
     * on HDR/Dolby Vision video when both HDR options are enabled, otherwise full brightness.
     */
    fun playerControlsBrightness(isHdrVideo: Boolean): Float {
        if (!isHdrVideo || !hdrStyleEnabled || !hdrDimPlayerControls) return 1f
        return hdrBrightnessFactor(hdrBrightness)
    }

    /** The style the in-player editors show: on HDR video with the override enabled, its text color is the HDR one. */
    fun editableForVideo(isHdrVideo: Boolean): SubtitleStyleSettings {
        if (!isHdrVideo || !hdrStyleEnabled) return this
        return copy(textColor = hdrTextColor)
    }

    companion object {
        const val HDR_BRIGHTNESS_MIN = 0
        const val HDR_BRIGHTNESS_MAX = 100
        /** 58 ends white at 180/255, the level the HDR control dimming uses. */
        const val HDR_BRIGHTNESS_DEFAULT = 58

        /** Maps the 0-100 setting onto 30%-100% of full brightness, so 0 still leaves readable text. */
        private fun hdrBrightnessFactor(brightness: Int): Float =
            (0.7f * brightness.coerceIn(HDR_BRIGHTNESS_MIN, HDR_BRIGHTNESS_MAX) + 30f) / 100f

        private fun scaleColorBrightness(color: Int, factor: Float): Int {
            val alpha = (color ushr 24) and 0xFF
            val red = (((color shr 16) and 0xFF) * factor).toInt()
            val green = (((color shr 8) and 0xFF) * factor).toInt()
            val blue = ((color and 0xFF) * factor).toInt()
            return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
}

/**
 * Data class representing buffer settings
 */
data class BufferSettings(
    val minBufferMs: Int = DEFAULT_MIN_BUFFER_MS,
    val maxBufferMs: Int = DEFAULT_MAX_BUFFER_MS,
    val bufferForPlaybackMs: Int = DEFAULT_BUFFER_FOR_PLAYBACK_MS,
    val bufferForPlaybackAfterRebufferMs: Int = DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    val targetBufferSizeMb: Int = DEFAULT_TARGET_BUFFER_SIZE_MB,
    val backBufferDurationMs: Int = DEFAULT_BACK_BUFFER_DURATION_MS,
    val retainBackBufferFromKeyframe: Boolean = false
) {
    /** The Buffer ahead setting. Min and Max are both still stored, for sync and older builds. */
    val bufferAheadMs: Int get() = BufferAhead.fromStored(minBufferMs, maxBufferMs)

    companion object {
        const val DEFAULT_MIN_BUFFER_MS = 15_000
        const val DEFAULT_MAX_BUFFER_MS = 45_000
        const val DEFAULT_BUFFER_FOR_PLAYBACK_MS = 5_000
        const val DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_000
        const val DEFAULT_TARGET_BUFFER_SIZE_MB: Int = 150
        // Back-buffer bytes are charged against the SAME allocator budget as the
        // forward buffer: SampleQueue holds already-played samples until
        // discardBuffer() releases them, and DefaultLoadControl compares
        // allocator.getTotalBytesAllocated() (forward + back) against the byte
        // target. The reserve is therefore backBufferMs x BITRATE, not a
        // fraction of targetBufferBytes.
        //
        // At remux bitrates a 15s back buffer takes 150-190 MB, which on a
        // 150-250 MB target leaves little or no forward cushion -- the load control
        // then refuses to load with the buffer nearly empty. 5s keeps the reserve
        // near 56 MB at 90 Mbps, sits on the settings slider's 5s grid, and still
        // covers one 5s seek-back press.
        const val DEFAULT_BACK_BUFFER_DURATION_MS = 5_000
    }
}

/**
 * Available audio language options
 */
object AudioLanguageOption {
    const val DEFAULT = "default"  // Use media file default
    const val DEVICE = "device"    // Use device locale
    const val ORIGINAL = "original"  // Use content's original language (from TMDB)
}

enum class AudioOutputChannels(
    val settingValue: String,
    val displayLabel: String,
    val channelCount: Int,
    val ffmpegLayoutName: String
) {
    CHANNELS_2_0("2.0", "2.0", 2, "stereo"),
    CHANNELS_2_1("2.1", "2.1", 3, "2.1"),
    CHANNELS_3_0("3.0", "3.0", 3, "3.0"),
    CHANNELS_3_1("3.1", "3.1", 4, "3.1"),
    CHANNELS_4_0("4.0", "4.0", 4, "4.0"),
    CHANNELS_4_1("4.1", "4.1", 5, "4.1"),
    CHANNELS_5_0("5.0", "5.0", 5, "5.0"),
    CHANNELS_5_1("5.1", "5.1", 6, "5.1"),
    CHANNELS_7_0("7.0", "7.0", 7, "7.0"),
    CHANNELS_7_1("7.1", "7.1", 8, "7.1");

    companion object {
        val default = CHANNELS_7_1

        fun fromSettingValue(value: String?): AudioOutputChannels {
            return entries.firstOrNull { it.settingValue == value } ?: default
        }
    }
}

internal fun playbackReportsSwitch(stored: Boolean?, reportsAvailable: Boolean): Boolean = stored ?: reportsAvailable

/**
 * Data class representing player settings
 */
data class PlayerSettings(
    val playerPreference: PlayerPreference = PlayerPreference.INTERNAL,
    val controlLayout: PlayerControlLayout? = null,
    val internalPlayerEngine: InternalPlayerEngine = InternalPlayerEngine.EXOPLAYER,
    val autoSwitchInternalPlayerOnError: Boolean = false,
    val useLibass: Boolean = false,
    val libassRenderType: LibassRenderType = LibassRenderType.OVERLAY_OPEN_GL,
    val libassRenderScale: LibassRenderScale = LibassRenderScale.FULL,
    val libassRenderMode: LibassRenderMode = LibassRenderMode.DEFAULT,
    val subtitleStyle: SubtitleStyleSettings = SubtitleStyleSettings(),
    val bufferSettings: BufferSettings = BufferSettings(),
    // Audio settings
    val decoderPriority: Int = 1, // EXTENSION_RENDERER_MODE_ON (0=off, 1=on, 2=prefer)
    val downmixEnabled: Boolean = false,
    val audioOutputChannels: AudioOutputChannels = AudioOutputChannels.default,
    val maintainOriginalAudioOnDownmix: Boolean = true,
    val tunnelingEnabled: Boolean = false,
    val forceOpticalPassthrough: Boolean = false,
    val useSystemPassthrough: Boolean = false,
    val dtsHdTvPassthrough: Boolean = false,
    val surroundFormatMode: SurroundFormatMode = SurroundFormatMode.AUTO,
    val surroundChannelTarget: SurroundChannelTarget = SurroundChannelTarget.AUTO,
    val surroundTvArcSoundbar: Boolean = false,
    val allowAc3Passthrough: Boolean = true,
    val allowEac3Passthrough: Boolean = true,
    val allowTruehdPassthrough: Boolean = true,
    val allowDtsPassthrough: Boolean = true,
    val allowDtshdPassthrough: Boolean = true,
    val deniedCodecHandling: DeniedCodecHandling = DeniedCodecHandling.DECODE_PCM,
    val audioRejectionsSeen: Set<String> = emptySet(),
    val audioRejectionsConfirmed: Set<String> = emptySet(),
    val tunnelDeadAudioClasses: Set<String> = emptySet(),
    val tunnelDeadAudioSignature: String? = null,
    val skipSilence: Boolean = false,
    val audioAmplificationDb: Int = 0,
    val centerMixLevelDb: Int = 0,
    val persistAudioAmplification: Boolean = false,
    val nightMode: NightModeLevel = NightModeLevel.OFF,
    val nightModeLastOn: NightModeLevel = NightModeLevel.DEFAULT_ON,
    val nightSchedule: NightModeSchedule = NightModeSchedule(),
    val nightOverrideLevel: NightModeLevel? = null,
    val nightOverrideUntilMillis: Long = 0L,
    val rememberAudioDelayPerDevice: Boolean = true,
    val preferredAudioLanguage: String = AudioLanguageOption.DEVICE,
    val secondaryPreferredAudioLanguage: String? = null,
    val loadingOverlayEnabled: Boolean = true,
    val showPlayerLoadingStatus: Boolean = true,
    val showPlayerLoadingSource: Boolean = true,
    val playbackIssueReportsEnabled: Boolean = com.nuvio.tv.core.build.IssueReports.available,
    val reportRecorderEnabled: Boolean = true,
    val pauseOverlayEnabled: Boolean = false,
    val dimHdrOverlays: Boolean = false,
    val osdClockEnabled: Boolean = true,
    val controlsHideSeconds: Int = PlayerControlsHide.DEFAULT_SECONDS,
    val statsPanelCorner: StatsPanelCorner = StatsPanelCorner.DEFAULT,
    val skipBarEnabled: Boolean = true,
    val skipIntroEnabled: Boolean = true,
    val chaptersEnabled: Boolean = true,
    val seekingMode: SeekingMode = SeekingMode.BALANCED,
    val parentalGuideEnabled: Boolean = true,
    val autoSkipSegmentTypes: Set<AutoSkipSegmentType> = emptySet(),
    // Dolby Vision settings (libdovi conversion). dv7HandlingMode == HDR10_BASE_LAYER
    // replaces the legacy mapDV7ToHevc boolean (strip DV7, play HEVC base layer).
    val dv5ToDv81Enabled: Boolean = false,
    val dv7HandlingMode: Dv7HandlingMode = Dv7HandlingMode.AUTO,
    // AM9 FEL kernel: the box renders Dolby Vision to HDR10 instead of sending DV to the TV.
    val dvOutputBoxHdr10: Boolean = false,
    // Experimental libdovi conversion-mode override. -1 = auto (use the
    // profile-driven auto-pick); 0..4 = force that exact libdovi mode
    // (0 no change, 1 MEL, 2 and 3 8.1, 4 static 8.4).
    // Only honored when dv7HandlingMode is OFF or DV81_LIBDOVI.
    val dv7LibdoviModeOverride: Int = -1,
    val stripHdr10PlusSei: Boolean = false,
    // On the DV strip path, inject HDR10 static-metadata SEI (MDCV/CLLI)
    // derived from the source RPU so non-DV HDR10 sinks tone-map correctly.
    // Default off; only affects P7/P8.1 strip output.
    val injectHdr10MetadataOnStrip: Boolean = false,
    val mpvHi10pGnextSoftwareFallbackEnabled: Boolean = false,
    val mpvHardwareDecodeMode: MpvHardwareDecodeMode = MpvHardwareDecodeMode.AUTO_SAFE,
    val mpvDirectDecodeMode: MpvDirectDecodeMode = MpvDirectDecodeMode.AUTOMATIC,
    // Display settings
    val frameRateMatchingMode: FrameRateMatchingMode = FrameRateMatchingMode.OFF,
    val resolutionMatchingEnabled: Boolean = false,
    /** With resolution matching off: another size of the same shape when this size has no clean rate. */
    val afrAllowOtherSizes: Boolean = false,
    /** Extra wait after a refresh rate change, in seconds; 0 = Auto (two seconds, then until HDMI audio is back). */
    val afrSettleDelaySeconds: Int = 0,
    /** Let a TV with QMS change rate without a mode change; off = always a real mode change. */
    val afrAllowSeamlessSwitch: Boolean = false,
    /** Play 25 and 30 fps at 25 and 30 Hz when the TV has them; off = 50 and 60 Hz. */
    val afrAllowLowRates: Boolean = false,
    // Stream selection settings
    val streamAutoPlayMode: StreamAutoPlayMode = StreamAutoPlayMode.MANUAL,
    val streamAutoPlaySource: StreamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
    val streamAutoPlaySelectedAddons: Set<String> = emptySet(),
    val streamAutoPlaySelectedPlugins: Set<String> = emptySet(),
    val streamAutoPlayRegex: String = "",
    val streamListSort: StreamListSort = StreamListSort.SOURCE_ORDER,
    // Fork: default OFF until validated against the passthrough audio lifecycle.
    val postPlayRecommendationsEnabled: Boolean = false,
    val postPlayMovieThresholdPercent: Int = DEFAULT_POST_PLAY_MOVIE_THRESHOLD_PERCENT,
    val streamAutoPlayNextEpisodeEnabled: Boolean = false,
    val streamAutoPlayNextEpisodeFallbackEnabled: Boolean = true,
    val streamAutoPlayFallbackOnFailure: Boolean = false,
    val streamAutoPlayFallbackMaxSources: Int = DEFAULT_SOURCE_FALLBACK_MAX_SOURCES,
    val streamAutoPlayFallbackStartupTimeoutSeconds: Int = DEFAULT_SOURCE_STARTUP_TIMEOUT_SECONDS,
    val streamAutoPlayPreferBingeGroupForNextEpisode: Boolean = true,
    val streamAutoPlayReuseBingeGroup: Boolean = false,
    val streamAutoPlayTimeoutSeconds: Int = 3,
    /**
     * When true, the details-page/CW prefetch stops waiting for slow
     * sources once the auto-play timeout has elapsed, rather than blocking on
     * the slowest addon (a bridge can take 6-9s to return 2-3 streams).
     * The prefetch ranks and pre-resolves on whatever arrived by then, so the
     * hero source line and press-time readiness do not wait on the tail.
     * Default on.
     */
    val streamAutoPlayEagerReadyEnabled: Boolean = true,
    /** How long each addon gets to return streams before it is abandoned. */
    val addonStreamTimeoutSeconds: Int = DEFAULT_ADDON_STREAM_TIMEOUT_SECONDS,
    val pluginSearchTimeoutSeconds: Int = DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS,
    val speculativeStreamSearchEnabled: Boolean = false,
    val showSourceLineBadges: Boolean = true,
    val showSourceLineReleaseGroup: Boolean = true,
    val preloadNextEpisodeSources: Boolean = false,
    val stillWatchingEnabled: Boolean = false,
    val stillWatchingEpisodeThreshold: Int = DEFAULT_STILL_WATCHING_EPISODE_THRESHOLD,
    val nextEpisodeThresholdMode: NextEpisodeThresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
    val nextEpisodeThresholdPercent: Float = 99f,
    val nextEpisodeThresholdMinutesBeforeEnd: Float = 2f,
    val streamReuseLastLinkEnabled: Boolean = false,
    val streamReuseLastLinkCacheHours: Int = 24,
    val externalPlayerForwardSubtitles: Boolean = false,
    val externalPlayerSendSkipSegments: Boolean = false,
    val addonSubtitlesEnabled: Boolean = true,
    val subtitleOrganizationMode: SubtitleOrganizationMode = SubtitleOrganizationMode.NONE,

    // Networking
    val bufferEngineEnabled: Boolean = false,
    val parallelNetworkEnabled: Boolean = false,
    val autoSpeedupEnabled: Boolean = true,
    /** When true the device memory budget caps the buffer; when false Target Buffer Size drives it. */
    val bufferBudgetManaged: Boolean = DEFAULT_BUFFER_BUDGET_MANAGED,
    /** When true, target buffer slider max is raised to 2GB regardless of device memory. */
    val allowLargeTargetBuffer: Boolean = DEFAULT_ALLOW_LARGE_TARGET_BUFFER,
    val vodCacheEnabled: Boolean = DEFAULT_VOD_CACHE_ENABLED,
    val vodCacheSizeMode: VodCacheSizeMode = DEFAULT_VOD_CACHE_SIZE_MODE,
    val vodCacheSizeMb: Int = DEFAULT_VOD_CACHE_SIZE_MB,
    val useParallelConnections: Boolean = DEFAULT_USE_PARALLEL_CONNECTIONS,
    val parallelConnectionCount: Int = DEFAULT_PARALLEL_CONNECTION_COUNT,
    val parallelChunkSizeKb: Int = DEFAULT_PARALLEL_CHUNK_SIZE_KB,
    val enableHttp2: Boolean = DEFAULT_ENABLE_HTTP2,
    val enableBufferLogs: Boolean = false,
    val resizeMode: Int = 0,
    // Nuvio ExoPlayer Performance Mode
    val nuvioPerformanceModeEnabled: Boolean = DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED
) {
    /**
     * Prefetch completion cap in milliseconds, or null to wait for full
     * scrape completion. Non-null only when eager ready is
     * enabled and the auto-play timeout is a bounded value: instant (0) and
     * unlimited are treated as "no prefetch cap", matching the press path.
     */
    fun eagerReadyCapMs(): Long? =
        if (streamAutoPlayEagerReadyEnabled && isBoundedTimeout(streamAutoPlayTimeoutSeconds)) {
            streamAutoPlayTimeoutSeconds * 1000L
        } else {
            null
        }

    /** Prefer FFmpeg/extension audio decoder (EXTENSION_RENDERER_MODE_PREFER). */
    val isPreferAppDecoder: Boolean
        get() = decoderPriority == 2

    /**
     * Falling back to the next matching source applies only while auto source selection picks the
     * stream and the internal player plays it.
     */
    val streamAutoPlayFallbackActive: Boolean
        get() = streamAutoPlayFallbackOnFailure &&
            streamAutoPlayMode != StreamAutoPlayMode.MANUAL &&
            playerPreference != PlayerPreference.EXTERNAL

    /**
     * Kodi model: passthrough wins, downmix applies only to what the app
     * decodes. Armed whenever the FFmpeg renderer exists (decoderPriority
     * != 0) - the same condition as softwareDecodersAvailable. Under
     * EXTENSION_RENDERER_MODE_ON the FFmpeg renderer only receives formats
     * MediaCodec abstained from (policy-denied, or native channel count
     * unsupported by the sink as PCM), so chain-claimed passthrough
     * formats still bitstream untouched.
     */
    val effectiveDownmixEnabled: Boolean
        get() = downmixEnabled && decoderPriority != 0

    /**
     * Tunneled playback cannot share the FFmpeg audio path. Prefer-app decoder
     * (required for downmix) plus tunneling races at startup and playback never begins.
     */
    val isTunnelingCompatible: Boolean
        get() = !isPreferAppDecoder

    val effectiveTunnelingEnabled: Boolean
        get() = tunnelingEnabled && isTunnelingCompatible

    /** Tunneled playback bypasses the video effects pipeline, so overlay is the only option. */
    val effectiveLibassRenderMode: LibassRenderMode
        get() = if (effectiveTunnelingEnabled) LibassRenderMode.OVERLAY else libassRenderMode

    companion object {
        /** How many further sources falling back may try after the auto-selected one fails. */
        const val DEFAULT_SOURCE_FALLBACK_MAX_SOURCES = 3
        const val MIN_SOURCE_FALLBACK_MAX_SOURCES = 1
        const val MAX_SOURCE_FALLBACK_MAX_SOURCES = 10
        /** How long a source may take to start before falling back treats it as failed, in seconds. */
        const val DEFAULT_SOURCE_STARTUP_TIMEOUT_SECONDS = 15
        const val MIN_SOURCE_STARTUP_TIMEOUT_SECONDS = 5
        const val MAX_SOURCE_STARTUP_TIMEOUT_SECONDS = 45
        const val SOURCE_STARTUP_TIMEOUT_SECONDS_STEP = 5
        const val DEFAULT_STILL_WATCHING_EPISODE_THRESHOLD = 3
        const val MIN_STILL_WATCHING_EPISODE_THRESHOLD = 2
        const val MAX_STILL_WATCHING_EPISODE_THRESHOLD = 6
        const val DEFAULT_POST_PLAY_MOVIE_THRESHOLD_PERCENT = 90
        const val MIN_POST_PLAY_MOVIE_THRESHOLD_PERCENT = 80
        const val MAX_POST_PLAY_MOVIE_THRESHOLD_PERCENT = 100

        const val STREAM_AUTOPLAY_TIMEOUT_UNLIMITED = Int.MAX_VALUE

        val STREAM_AUTOPLAY_TIMEOUT_VALUES: List<Int> =
            listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 15, 20, 25, 30, STREAM_AUTOPLAY_TIMEOUT_UNLIMITED)

        fun applyLegacyTimeoutSentinelMigration(stored: Int?): Int {
            val raw = stored ?: 3
            if (raw == 11) return STREAM_AUTOPLAY_TIMEOUT_UNLIMITED
            if (raw in STREAM_AUTOPLAY_TIMEOUT_VALUES) return raw
            return STREAM_AUTOPLAY_TIMEOUT_VALUES
                .filter { it != STREAM_AUTOPLAY_TIMEOUT_UNLIMITED }
                .minBy { kotlin.math.abs(it.toLong() - raw.toLong()) }
        }

        const val DEFAULT_ADDON_STREAM_TIMEOUT_SECONDS = 60

        val ADDON_STREAM_TIMEOUT_VALUES: List<Int> = listOf(10, 15, 20, 30, 45, 60)

        /** Missing or off-list stored values snap to the nearest allowed timeout. */
        fun sanitizeAddonStreamTimeout(stored: Int?): Int {
            val raw = stored ?: return DEFAULT_ADDON_STREAM_TIMEOUT_SECONDS
            return ADDON_STREAM_TIMEOUT_VALUES.minBy { kotlin.math.abs(it.toLong() - raw.toLong()) }
        }

        const val DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS = 45

        val PLUGIN_SEARCH_TIMEOUT_VALUES: List<Int> = listOf(20, 30, 45, 60, 90, 120)

        fun sanitizePluginSearchTimeout(stored: Int?): Int {
            val raw = stored ?: return DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS
            return PLUGIN_SEARCH_TIMEOUT_VALUES.minBy { kotlin.math.abs(it.toLong() - raw.toLong()) }
        }

        fun isBoundedTimeout(timeoutSeconds: Int): Boolean =
            timeoutSeconds > 0 && timeoutSeconds != STREAM_AUTOPLAY_TIMEOUT_UNLIMITED

        const val DEFAULT_BUFFER_BUDGET_MANAGED = true
        const val DEFAULT_ALLOW_LARGE_TARGET_BUFFER = false
        const val LARGE_TARGET_BUFFER_MAX_MB = 2048
        const val DEFAULT_VOD_CACHE_ENABLED = false
        const val DEFAULT_VOD_CACHE_SIZE_MB = 500
        const val MIN_VOD_CACHE_SIZE_MB = 100
        const val MAX_VOD_CACHE_SIZE_MB = 65_536
        val DEFAULT_VOD_CACHE_SIZE_MODE: VodCacheSizeMode = VodCacheSizeMode.AUTO
        const val DEFAULT_USE_PARALLEL_CONNECTIONS = false
        const val DEFAULT_PARALLEL_CONNECTION_COUNT = 2
        const val DEFAULT_PARALLEL_CHUNK_SIZE_KB = 16 * 1024
        const val MIN_PARALLEL_CONNECTION_COUNT = 2
        const val MAX_PARALLEL_CONNECTION_COUNT = 8
        const val MAX_PARALLEL_CONNECTION_COUNT_NATIVE_MEMORY = 16
        const val MIN_PARALLEL_CHUNK_SIZE_KB = 256
        const val MAX_PARALLEL_CHUNK_SIZE_KB = 128 * 1024

        fun maxParallelConnectionCount(nativeMemory: Boolean): Int =
            if (nativeMemory) MAX_PARALLEL_CONNECTION_COUNT_NATIVE_MEMORY else MAX_PARALLEL_CONNECTION_COUNT
        const val DEFAULT_ENABLE_HTTP2 = false
        const val DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED = false
    }
}

enum class StreamAutoPlayMode {
    MANUAL, FIRST_STREAM, REGEX_MATCH, QUALITY_RANK
}

enum class StreamListSort {
    SOURCE_ORDER, BEST_QUALITY_FIRST, RESOLUTION_THEN_SIZE
}

enum class StreamAutoPlaySource {
    ALL_SOURCES, INSTALLED_ADDONS_ONLY, ENABLED_PLUGINS_ONLY
}

enum class VodCacheSizeMode {
    AUTO, MANUAL
}

/**
 * How a held seek key speeds up and how long a seek waits on the thumbnail while the film plays. CONFIRM glides like
 * BALANCED but only seeks on OK, paused or playing, with or without thumbnails.
 */
enum class SeekingMode {
    GENTLE, BALANCED, FAST, CONFIRM
}

const val AFR_SETTLE_DELAY_MAX_SECONDS = 10

enum class FrameRateMatchingMode {
    OFF, START, START_STOP
}

enum class NextEpisodeThresholdMode {
    PERCENTAGE, MINUTES_BEFORE_END
}

enum class SubtitleOrganizationMode {
    NONE, BY_LANGUAGE, BY_ADDON
}


enum class MpvHardwareDecodeMode {
    LEGACY_DIRECT_COPY, AUTO_SAFE, HARDWARE_COPY, HARDWARE_DIRECT, DISABLED
}

/** Whether MPV hands decoded video straight to the graphics chip (checked, with a fallback), always, or never. */
enum class MpvDirectDecodeMode {
    AUTOMATIC, ALWAYS, OFF
}

enum class AutoSkipSegmentType(val storedValue: String) {
    INTRO("intro"),
    RECAP("recap"),
    OUTRO("outro"),
    MOVIE_CREDITS("movie-credits");

    companion object {
        fun fromStoredValue(value: String): AutoSkipSegmentType? =
            values().firstOrNull { it.storedValue == value }

        fun fromSkipIntervalType(type: String): AutoSkipSegmentType? = when (type.trim().lowercase()) {
            "op", "opening", "mixed-op", "intro" -> INTRO
            "recap" -> RECAP
            "ed", "ending", "mixed-ed", "outro", "credits" -> OUTRO
            "movie-credits" -> MOVIE_CREDITS
            else -> null
        }
    }
}

enum class PlayerPreference {
    INTERNAL, EXTERNAL, ASK_EVERY_TIME
}

enum class InternalPlayerEngine {
    EXOPLAYER,
    MVP_PLAYER,
    AUTO
}

enum class LibassRenderType {
    // Legacy values kept for backward compatibility with persisted preferences.
    // The new libass module always uses the SurfaceView atlas pipeline.
    CUES, EFFECTS_CANVAS, EFFECTS_OPEN_GL, OVERLAY_CANVAS, OVERLAY_OPEN_GL;

    companion object {
        val DEFAULT = OVERLAY_OPEN_GL
    }
}

/**
 * Subtitle render resolution for the libass atlas pipeline. Lowering the scale
 * reduces rasterization cost (proportional to pixel area) at the expense of
 * sharpness - GL upscales the result to the full surface. Useful on weak TV
 * hardware where heavy typesetting exceeds the frame budget at full resolution.
 */
enum class LibassRenderScale(val scale: Float, val label: String) {
    FULL(1.0f, "1:1"),
    THREE_QUARTER(0.75f, "\u00BE"),
    HALF(0.5f, "\u00BD"),
    THIRD(0.33f, "\u2153"),
    QUARTER(0.25f, "\u00BC")
}

/**
 * How libass subtitles are rendered relative to the video surface.
 *
 * setVideoEffects forces DefaultVideoFrameProcessor into the ExoPlayer pipeline.
 * On devices that support HDR output (e.g. TCL MediaTek API 34), this processor
 * tone-maps HDR to SDR. Skipping setVideoEffects keeps the default video path
 * and preserves HDR passthrough.
 *
 * - VIDEO_EFFECT: subtitles drawn onto each video frame (frame-accurate timing).
 *   HDR content is tone-mapped to SDR because DefaultVideoFrameProcessor is active.
 * - OVERLAY: subtitles rendered on a separate SurfaceView layer. HDR passthrough
 *   is preserved but subtitle timing may not be perfectly accurate on some TVs.
 */
enum class LibassRenderMode {
    /** Preserves HDR output; subtitles may have a timing offset on TV hardware. */
    OVERLAY,
    /** Frame-accurate subtitles; HDR tone-mapped to SDR. */
    VIDEO_EFFECT;

    companion object {
        val DEFAULT = OVERLAY

        fun fromStoredString(value: String?): LibassRenderMode = when (value) {
            VIDEO_EFFECT.name -> VIDEO_EFFECT
            OVERLAY.name -> OVERLAY
            else -> DEFAULT
        }
    }
}
/**
 * How DV7 streams should be handled at playback time.
 *
 * AUTO is the recommended default; it queries display capabilities and
 * routes via [com.nuvio.tv.core.player.DolbyVisionBaseLayerPolicy].
 *
 * The other three values bypass the policy and apply unconditionally:
 * - HDR10_BASE_LAYER: ignore DV metadata, play HEVC base layer
 * - DV81_LIBDOVI: libdovi DV7 to DV8.1 conversion
 *   STRIP_DV: libdovi DV stripping
 * - OFF: pass DV7 through untouched (may glitch on hardware lacking DV7 support)
 */
enum class SurroundFormatMode {
    AUTO,
    MANUAL;

    companion object {
        fun fromStoredString(value: String?): SurroundFormatMode =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

enum class SurroundChannelTarget {
    AUTO,
    CH_2_0,
    CH_5_1,
    CH_7_1;

    companion object {
        fun fromStoredString(value: String?): SurroundChannelTarget =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

enum class DeniedCodecHandling {
    DECODE_PCM,
    TRANSCODE_AC3;

    companion object {
        fun fromStoredString(value: String?): DeniedCodecHandling =
            entries.firstOrNull { it.name == value } ?: DECODE_PCM
    }
}

internal const val TUNNEL_STALL_MAX_AGE_MS: Long = 14L * 24 * 60 * 60 * 1000

/** A saved tunnel stall list lasts 14 days and ends with the next app update. */
internal fun tunnelStallsExpired(
    savedAtMs: Long?,
    savedAppVersion: Int?,
    nowMs: Long,
    currentAppVersion: Int,
): Boolean {
    if (savedAtMs == null || savedAppVersion == null) return true
    if (savedAppVersion != currentAppVersion) return true
    return kotlin.math.abs(nowMs - savedAtMs) > TUNNEL_STALL_MAX_AGE_MS
}

internal const val IEC_PLAIN_WRITER_ROUTES_KEPT = 8

/** One saved plain-writer output: when, on which app build and firmware, and the route key last. */
internal fun iecPlainWriterEntry(routeKey: String, fingerprint: String, savedAtMs: Long, appVersion: Int): String =
    "$savedAtMs;$appVersion;$fingerprint;$routeKey"

internal fun iecPlainWriterRouteOf(entry: String): String? = entry.split(';', limit = 4).getOrNull(3)

/** Entries still valid: same firmware, and within the tunnel memo's rules (14 days, same app build). */
internal fun liveIecPlainWriterEntries(
    entries: Set<String>,
    fingerprint: String,
    nowMs: Long,
    appVersion: Int,
): Set<String> = entries.filterTo(LinkedHashSet()) { entry ->
    val parts = entry.split(';', limit = 4)
    parts.size == 4 && parts[3].isNotEmpty() && parts[2] == fingerprint && !tunnelStallsExpired(
        savedAtMs = parts[0].toLongOrNull(),
        savedAppVersion = parts[1].toIntOrNull(),
        nowMs = nowMs,
        currentAppVersion = appVersion,
    )
}

/** Saves [routeKey] as needing the plain writer, replacing its old entry and keeping the newest few. */
internal fun withIecPlainWriterRoute(
    entries: Set<String>,
    routeKey: String,
    fingerprint: String,
    nowMs: Long,
    appVersion: Int,
): Set<String> {
    val kept = liveIecPlainWriterEntries(entries, fingerprint, nowMs, appVersion)
        .filter { iecPlainWriterRouteOf(it) != routeKey }
        .sortedBy { it.substringBefore(';').toLongOrNull() ?: 0L }
        .takeLast(IEC_PLAIN_WRITER_ROUTES_KEPT - 1)
    return LinkedHashSet(kept + iecPlainWriterEntry(routeKey, fingerprint, nowMs, appVersion))
}

/**
 * Surround mode as stored. An install that never chose a mode but has a format switch
 * off, or transcodes denied formats, reads as MANUAL so those choices keep applying.
 */
internal fun storedSurroundFormatMode(
    storedMode: String?,
    allowSwitches: List<Boolean?>,
    storedDeniedCodecHandling: String?
): SurroundFormatMode {
    if (storedMode != null) return SurroundFormatMode.fromStoredString(storedMode)
    val hasManualChoice = allowSwitches.any { it == false } ||
        storedDeniedCodecHandling == DeniedCodecHandling.TRANSCODE_AC3.name
    return if (hasManualChoice) SurroundFormatMode.MANUAL else SurroundFormatMode.AUTO
}

enum class Dv7HandlingMode {
    AUTO,
    HDR10_BASE_LAYER,
    DV81_LIBDOVI,
    STRIP_DV,
    OFF,
    /**
     * AM9: Dolby Vision Profile 7 (FEL and MEL) through the Amlogic dual-layer amstream port
     * (core/player/amlfel), with the enhancement layer handled by the SoC.
     * Other DV profiles, HDR10/SDR and boxes without the port use the AUTO path.
     */
    NATIVE_FEL;

    companion object {
        /** Tolerant string parser used by the DataStore. */
        fun fromStoredString(value: String?): Dv7HandlingMode = when (value) {
            AUTO.name -> AUTO
            HDR10_BASE_LAYER.name -> HDR10_BASE_LAYER
            DV81_LIBDOVI.name -> DV81_LIBDOVI
            STRIP_DV.name -> STRIP_DV
            OFF.name -> OFF
            NATIVE_FEL.name -> NATIVE_FEL
            else -> AUTO
        }
    }
}
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PlayerSettingsDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val FEATURE = "player_settings"
        internal const val DIAGNOSTICS_FEATURE = "playback_diagnostics"
        private const val AUDIO_AMPLIFICATION_DB_MIN = 0
        private const val AUDIO_AMPLIFICATION_DB_MAX = 10
        private const val CENTER_MIX_LEVEL_DB_MIN = 0
        private const val CENTER_MIX_LEVEL_DB_MAX = 12
    }

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private fun diagnosticsStore(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, DIAGNOSTICS_FEATURE)

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Keys
    private val playerPreferenceKey = stringPreferencesKey("player_preference")
    private val controlLayoutKey = stringPreferencesKey("player_control_layout")
    private val internalPlayerEngineKey = stringPreferencesKey("internal_player_engine")
    private val autoSwitchInternalPlayerOnErrorKey = booleanPreferencesKey("auto_switch_internal_player_on_error")
    private val useLibassKey = booleanPreferencesKey("use_libass")
    private val libassRenderTypeKey = stringPreferencesKey("libass_render_type")
    private val libassRenderScaleKey = stringPreferencesKey("libass_render_scale")
    private val libassRenderModeKey = stringPreferencesKey("libass_render_mode")
    private val decoderPriorityKey = intPreferencesKey("decoder_priority")
    private val downmixEnabledKey = booleanPreferencesKey("downmix_enabled")
    private val audioOutputChannelsKey = stringPreferencesKey("audio_output_channels")
    private val maintainOriginalAudioOnDownmixKey =
        booleanPreferencesKey("maintain_original_audio_on_downmix")
    private val downmixNormalizationEnabledLegacyKey =
        booleanPreferencesKey("downmix_normalization_enabled")
    private val tunnelingEnabledKey = booleanPreferencesKey("tunneling_enabled")
    private val forceOpticalPassthroughKey = booleanPreferencesKey("force_optical_passthrough")
    private val allowAc3PassthroughKey = booleanPreferencesKey("allow_ac3_passthrough")
    private val allowEac3PassthroughKey = booleanPreferencesKey("allow_eac3_passthrough")
    private val allowTruehdPassthroughKey = booleanPreferencesKey("allow_truehd_passthrough")
    private val allowDtsPassthroughKey = booleanPreferencesKey("allow_dts_passthrough")
    private val allowDtshdPassthroughKey = booleanPreferencesKey("allow_dtshd_passthrough")
    private val allowDtshdPassthroughLegacyKey = booleanPreferencesKey("allow_dts_hd_passthrough")
    private val useSystemPassthroughKey = booleanPreferencesKey("use_system_passthrough")
    private val dtsHdTvPassthroughKey = booleanPreferencesKey("dts_hd_tv_passthrough")
    private val surroundFormatModeKey = stringPreferencesKey("surround_format_mode")
    private val surroundChannelTargetKey = stringPreferencesKey("surround_channel_target")
    private val surroundTvArcSoundbarKey = booleanPreferencesKey("surround_tv_arc_soundbar")
    private val deniedCodecHandlingKey = stringPreferencesKey("denied_codec_handling")
    private val audioRejectionsSeenKey = stringSetPreferencesKey("audio_rejections_seen")
    private val audioRejectionsConfirmedKey = stringSetPreferencesKey("audio_rejections_confirmed")
    private val audioRefusalEvidenceKey = stringSetPreferencesKey("audio_refusal_evidence")
    private val iecPlainWriterRoutesKey = stringSetPreferencesKey("iec_plain_writer_routes")
    private val tunnelDeadAudioClassesKey = stringSetPreferencesKey("tunnel_dead_audio_classes")
    private val tunnelDeadAudioSignatureKey = stringPreferencesKey("tunnel_dead_audio_signature")
    private val tunnelDeadAudioSavedAtKey = longPreferencesKey("tunnel_dead_audio_saved_at_ms")
    private val tunnelDeadAudioAppVersionKey = intPreferencesKey("tunnel_dead_audio_app_version")
    internal var tunnelStallClock: () -> Long = System::currentTimeMillis
    internal var tunnelStallAppVersion: () -> Int = { BuildConfig.VERSION_CODE }
    internal var iecPlainWriterFingerprint: () -> String = { android.os.Build.FINGERPRINT.orEmpty() }
    private val skipSilenceKey = booleanPreferencesKey("skip_silence")
    private val audioAmplificationDbKey = intPreferencesKey("audio_amplification_db")
    private val centerMixLevelDbKey = intPreferencesKey("center_mix_level_db")
    private val persistAudioAmplificationKey = booleanPreferencesKey("persist_audio_amplification")
    private val nightModeKey = stringPreferencesKey("night_mode")
    private val nightModeLastOnKey = stringPreferencesKey("night_mode_last_on")
    private val nightScheduleEnabledKey = booleanPreferencesKey("night_schedule_enabled")
    private val nightScheduleLevelKey = stringPreferencesKey("night_schedule_level")
    private val nightScheduleFromKey = intPreferencesKey("night_schedule_from_minute")
    private val nightScheduleUntilKey = intPreferencesKey("night_schedule_until_minute")
    private val nightOverrideLevelKey = stringPreferencesKey("night_override_level")
    private val nightOverrideUntilKey = longPreferencesKey("night_override_until_ms")
    private val rememberAudioDelayPerDeviceKey = booleanPreferencesKey("remember_audio_delay_per_device")
    private val preferredAudioLanguageKey = stringPreferencesKey("preferred_audio_language")
    private val secondaryPreferredAudioLanguageKey = stringPreferencesKey("secondary_preferred_audio_language")
    private val loadingOverlayEnabledKey = booleanPreferencesKey("loading_overlay_enabled")
    private val showPlayerLoadingStatusKey = booleanPreferencesKey("show_player_loading_status")
    private val showPlayerLoadingSourceKey = booleanPreferencesKey("show_player_loading_source")
    private val playbackIssueReportsEnabledKey = booleanPreferencesKey("playback_issue_reports_enabled")
    private val reportRecorderEnabledKey = booleanPreferencesKey("report_recorder_enabled")
    private val dimHdrOverlaysKey = booleanPreferencesKey("dim_hdr_overlays")
    private val pauseOverlayEnabledKey = booleanPreferencesKey("pause_overlay_enabled")
    private val osdClockEnabledKey = booleanPreferencesKey("osd_clock_enabled")
    private val controlsHideSecondsKey = intPreferencesKey("player_controls_hide_seconds")
    private val statsPanelCornerKey = stringPreferencesKey("player_stats_panel_corner")
    private val skipBarEnabledKey = booleanPreferencesKey("player_skip_bar_enabled")
    private val skipIntroEnabledKey = booleanPreferencesKey("skip_intro_enabled")
    private val chaptersEnabledKey = booleanPreferencesKey("player_chapters_enabled")
    private val seekingModeKey = stringPreferencesKey("player_seeking_mode")
    private val parentalGuideEnabledKey = booleanPreferencesKey("parental_guide_enabled")
    private val autoSkipSegmentTypesKey = stringSetPreferencesKey("auto_skip_segment_types")

    // DV Keys
    // NOTE: pref-key STRINGS retain the legacy `experimental_*` names so users upgrading
    // from older versions don't lose their saved DV5/preserve-mapping toggle state. Only
    // the Kotlin var names here and the PlayerSettings field names were de-experimentalized.
    private val dv5ToDv81EnabledKey = booleanPreferencesKey("experimental_dv5_to_dv81_enabled")
    private val dvOutputBoxHdr10Key = booleanPreferencesKey("dv_output_box_hdr10")
    private val dv7HandlingModeKey = stringPreferencesKey("dv7_handling_mode")
    // Legacy "DV7 - HEVC" boolean, read only to migrate existing users to HDR10_BASE_LAYER.
    private val legacyMapDv7ToHevcKey = booleanPreferencesKey("map_dv7_to_hevc")
    private val dv7LibdoviModeOverrideKey = intPreferencesKey("dv7_libdovi_mode_override")
    private val stripHdr10PlusSeiKey = booleanPreferencesKey("strip_hdr10plus_sei")
    private val injectHdr10MetadataOnStripKey = booleanPreferencesKey("inject_hdr10_metadata_on_strip")
    private val mpvHi10pGnextSoftwareFallbackEnabledKey =
        booleanPreferencesKey("mpv_hi10p_gnext_software_fallback_enabled")
    private val mpvHardwareDecodeModeKey = stringPreferencesKey("mpv_hardware_decode_mode")
    private val mpvDirectDecodeModeKey = stringPreferencesKey("mpv_direct_decode_mode")
    private val frameRateMatchingKey = booleanPreferencesKey("frame_rate_matching")
    private val frameRateMatchingModeKey = stringPreferencesKey("frame_rate_matching_mode")
    private val resolutionMatchingEnabledKey = booleanPreferencesKey("resolution_matching_enabled")
    private val afrAllowOtherSizesKey = booleanPreferencesKey("afr_allow_other_sizes")
    private val afrSettleDelaySecondsKey = intPreferencesKey("afr_settle_delay_seconds")
    private val afrAllowSeamlessSwitchKey = booleanPreferencesKey("afr_allow_seamless_switch")
    private val afrAllowLowRatesKey = booleanPreferencesKey("afr_allow_25_30_hz")
    private val streamAutoPlayModeKey = stringPreferencesKey("stream_auto_play_mode")
    private val streamAutoPlaySourceKey = stringPreferencesKey("stream_auto_play_source")
    private val streamAutoPlaySelectedAddonsKey = stringSetPreferencesKey("stream_auto_play_selected_addons")
    private val streamAutoPlayKnownServersKey = stringSetPreferencesKey("stream_auto_play_known_servers")
    private val streamAutoPlaySelectedPluginsKey = stringSetPreferencesKey("stream_auto_play_selected_plugins")
    private val streamAutoPlayRegexKey = stringPreferencesKey("stream_auto_play_regex")
    private val streamListSortKey = stringPreferencesKey("stream_list_sort")
    private val postPlayRecommendationsEnabledKey = booleanPreferencesKey("post_play_recommendations_enabled")
    private val postPlayMovieThresholdPercentKey = intPreferencesKey("post_play_movie_threshold_percent")
    private val streamAutoPlayNextEpisodeEnabledKey = booleanPreferencesKey("stream_auto_play_next_episode_enabled")
    private val streamAutoPlayNextEpisodeFallbackEnabledKey = booleanPreferencesKey("stream_auto_play_next_episode_fallback_enabled")
    private val streamAutoPlayFallbackOnFailureKey = booleanPreferencesKey("stream_auto_play_fallback_on_failure")
    private val streamAutoPlayFallbackMaxSourcesKey = intPreferencesKey("stream_auto_play_fallback_max_sources")
    private val streamAutoPlayFallbackStartupTimeoutSecondsKey =
        intPreferencesKey("stream_auto_play_fallback_startup_timeout_seconds")
    private val streamAutoPlayPreferBingeGroupForNextEpisodeKey = booleanPreferencesKey("stream_auto_play_prefer_bingegroup_next_episode")
    private val streamAutoPlayReuseBingeGroupKey = booleanPreferencesKey("stream_auto_play_reuse_binge_group")
    private val streamAutoPlayTimeoutSecondsKey = intPreferencesKey("stream_auto_play_timeout_seconds")
    private val speculativeStreamSearchEnabledKey = booleanPreferencesKey("speculative_stream_search_enabled")
    private val addonStreamTimeoutSecondsKey = intPreferencesKey("addon_stream_timeout_seconds")
    private val pluginSearchTimeoutSecondsKey = intPreferencesKey("plugin_search_timeout_seconds")
    private val showSourceLineBadgesKey = booleanPreferencesKey("show_source_line_badges")
    private val showSourceLineReleaseGroupKey = booleanPreferencesKey("show_source_line_release_group")
    private val streamAutoPlayEagerReadyEnabledKey = booleanPreferencesKey("stream_auto_play_eager_ready_enabled")
    private val preloadNextEpisodeSourcesKey = booleanPreferencesKey("preload_next_episode_sources")
    private val stillWatchingEnabledKey = booleanPreferencesKey("still_watching_enabled")
    private val stillWatchingEpisodeThresholdKey = intPreferencesKey("still_watching_episode_threshold")
    private val nextEpisodeThresholdModeKey = stringPreferencesKey("next_episode_threshold_mode")
    private val nextEpisodeThresholdPercentLegacyKey = intPreferencesKey("next_episode_threshold_percent")
    private val nextEpisodeThresholdMinutesBeforeEndLegacyKey = intPreferencesKey("next_episode_threshold_minutes_before_end")
    private val nextEpisodeThresholdPercentKey = floatPreferencesKey("next_episode_threshold_percent_v2")
    private val nextEpisodeThresholdMinutesBeforeEndKey = floatPreferencesKey("next_episode_threshold_minutes_before_end_v2")
    private val streamReuseLastLinkEnabledKey = booleanPreferencesKey("stream_reuse_last_link_enabled")
    private val streamReuseLastLinkCacheHoursKey = intPreferencesKey("stream_reuse_last_link_cache_hours")
    private val externalPlayerForwardSubtitlesKey = booleanPreferencesKey("external_player_forward_subtitles")
    private val externalPlayerSendSkipSegmentsKey = booleanPreferencesKey("external_player_send_skip_segments")
    private val addonSubtitlesEnabledKey = booleanPreferencesKey("addon_subtitles_enabled")
    private val subtitleOrganizationModeKey = stringPreferencesKey("subtitle_organization_mode")

    // Network Keys
    private val vodCacheEnabledKey = booleanPreferencesKey("vod_cache_enabled")
    private val vodCacheSizeModeKey = stringPreferencesKey("vod_cache_size_mode")
    private val vodCacheSizeMbKey = intPreferencesKey("vod_cache_size_mb")
    private val useParallelConnectionsKey = booleanPreferencesKey("use_parallel_connections")
    private val bufferEngineEnabledKey = booleanPreferencesKey("buffer_engine_enabled")
    private val parallelNetworkEnabledKey = booleanPreferencesKey("parallel_network_enabled")
    private val autoSpeedupEnabledKey = booleanPreferencesKey("auto_speedup_enabled")
    private val allowLargeTargetBufferKey = booleanPreferencesKey("allow_large_target_buffer")
    private val bufferBudgetManagedKey = booleanPreferencesKey("buffer_budget_managed")
    private val parallelConnectionCountKey = intPreferencesKey("parallel_connection_count")
    private val parallelChunkSizeMbKey = intPreferencesKey("parallel_chunk_size_mb")
    private val parallelChunkSizeKbKey = intPreferencesKey("parallel_chunk_size_kb")
    private val enableHttp2Key = booleanPreferencesKey("enable_http2")
    private val lastPlaybackDiagnosticsKey = stringPreferencesKey("last_playback_diagnostics_json")

    private val enableBufferLogsKey = booleanPreferencesKey("enable_buffer_logs")
    private val resizeModeKey = intPreferencesKey("resize_mode")

    // Subtitle style keys
    private val subtitlePreferredLanguageKey = stringPreferencesKey("subtitle_preferred_language")
    private val subtitleSecondaryLanguageKey = stringPreferencesKey("subtitle_secondary_language")
    private val subtitleTertiaryLanguageKey = stringPreferencesKey("subtitle_tertiary_language")
    private val subtitlePreferredLanguageBeforeOffKey = stringPreferencesKey("subtitle_preferred_language_before_off")
    private val subtitleUseForcedSubtitlesKey = booleanPreferencesKey("subtitle_use_forced_subtitles")
    private val subtitleShowOnlyPreferredLanguagesKey = booleanPreferencesKey("subtitle_show_only_preferred_languages")
    private val subtitlePreferAddonKey = booleanPreferencesKey("subtitle_prefer_addon")
    private val subtitleStripSdhKey = booleanPreferencesKey("subtitle_strip_sdh")
    private val subtitlePreferSdhKey = booleanPreferencesKey("subtitle_prefer_sdh")
    private val subtitleSizeKey = intPreferencesKey("subtitle_size")
    private val subtitleBitmapSizeKey = intPreferencesKey("subtitle_bitmap_size")
    private val subtitleAssSizeKey = intPreferencesKey("subtitle_ass_size")
    private val subtitleVerticalOffsetKey = intPreferencesKey("subtitle_vertical_offset")
    private val subtitleBoldKey = booleanPreferencesKey("subtitle_bold")
    private val subtitleTextColorKey = intPreferencesKey("subtitle_text_color")
    private val subtitleBackgroundColorKey = intPreferencesKey("subtitle_background_color")
    private val subtitleOutlineEnabledKey = booleanPreferencesKey("subtitle_outline_enabled")
    private val subtitleOutlineColorKey = intPreferencesKey("subtitle_outline_color")
    private val subtitleOutlineWidthKey = intPreferencesKey("subtitle_outline_width")
    private val subtitleFontKey = stringPreferencesKey("subtitle_font")
    private val subtitleEdgeStyleKey = stringPreferencesKey("subtitle_edge_style")
    private val subtitleOutlineSizeKey = stringPreferencesKey("subtitle_outline_size")
    private val subtitleShadowEnabledKey = booleanPreferencesKey("subtitle_shadow_enabled")
    private val subtitleShadowOpacityKey = intPreferencesKey("subtitle_shadow_opacity")
    private val subtitleShadowSizeKey = intPreferencesKey("subtitle_shadow_size")
    private val subtitleImportedFontKey = stringPreferencesKey("subtitle_font_id")
    private val subtitleHdrStyleEnabledKey = booleanPreferencesKey("subtitle_hdr_style_enabled")
    private val subtitleHdrTextColorKey = intPreferencesKey("subtitle_hdr_text_color")
    private val subtitleHdrBrightnessKey = intPreferencesKey("subtitle_hdr_brightness")
    private val subtitleHdrDimPlayerControlsKey = booleanPreferencesKey("subtitle_hdr_dim_player_controls")

    // Buffer settings keys
    private val minBufferMsKey = intPreferencesKey("min_buffer_ms")
    private val maxBufferMsKey = intPreferencesKey("max_buffer_ms")
    private val bufferForPlaybackMsKey = intPreferencesKey("buffer_for_playback_ms")
    private val bufferForPlaybackAfterRebufferMsKey = intPreferencesKey("buffer_for_playback_after_rebuffer_ms")
    private val targetBufferSizeMbKey = intPreferencesKey("target_buffer_size_mb")
    private val backBufferDurationMsKey = intPreferencesKey("back_buffer_duration_ms")
    private val retainBackBufferFromKeyframeKey = booleanPreferencesKey("retain_back_buffer_from_keyframe")
    private val nuvioPerformanceModeEnabledKey = booleanPreferencesKey("nuvio_performance_mode_enabled")
    private val assessmentRevertSnapshotKey = stringPreferencesKey("assessment_revert_snapshot")

    private val migrationLoadControlDefaultsAlignedDoneKey = booleanPreferencesKey("migration_load_control_defaults_aligned_done")
    private val migrationLoadControlDefaultsRetunedDoneKey = booleanPreferencesKey("migration_load_control_defaults_retuned_done")
    private val migrationLoadControlMinBufferRetunedDoneKey = booleanPreferencesKey("migration_load_control_min_buffer_retuned_done")
    private val migrationVodCacheSplitDoneKey = booleanPreferencesKey("migration_vod_cache_split_done")
    private val migrationBackBufferDurationBumpedDoneKey = booleanPreferencesKey("migration_back_buffer_duration_bumped_done")
    private val migrationMaxBufferBumpedDoneKey = booleanPreferencesKey("migration_max_buffer_bumped_done")
    private val migrationTargetBufferSizeBumpedDoneKey = booleanPreferencesKey("migration_target_buffer_size_bumped_done")
    private val migrationAfterRebufferLoweredDoneKey = booleanPreferencesKey("migration_after_rebuffer_lowered_done")
    private val migrationBackBufferDurationReducedDoneKey = booleanPreferencesKey("migration_back_buffer_duration_reduced_done")
    private val migrationBackBufferBudgetDoneKey = booleanPreferencesKey("migration_back_buffer_budget_done")
    private val migrationTargetBufferSizeReducedDoneKey = booleanPreferencesKey("migration_target_buffer_size_reduced_done")
    private val migrationAllowLargeTargetBufferOffDoneKey = booleanPreferencesKey("migration_allow_large_target_buffer_off_done")
    private val migrationBufferBudgetManagedExoDoneKey = booleanPreferencesKey("migration_buffer_budget_managed_exo_done")
    private val migrationVodCacheBackBufferZeroedDoneKey = booleanPreferencesKey("migration_vod_cache_back_buffer_zeroed_done")
    init {
        com.nuvio.tv.core.stream.StreamPrefetchCache.bindProfile { profileManager.activeProfileId.value }
        ioScope.launch {
            com.nuvio.tv.core.stream.StreamPrefetchCache.sizeFor(com.nuvio.tv.core.player.BufferSizing.isOneGbBox(context))
        }
        ioScope.launch {
            profileManager.activeProfileId.flatMapLatest { pid ->
                com.nuvio.tv.core.stream.StreamPrefetchCache.updatePolicy(pid, false)
                store(pid).data.map { prefs -> pid to (prefs.typed(speculativeStreamSearchEnabledKey) ?: false) }
            }.collect { (pid, enabled) ->
                if (pid == profileManager.activeProfileId.value) {
                    com.nuvio.tv.core.stream.StreamPrefetchCache.updatePolicy(pid, enabled)
                }
            }
        }
        ioScope.launch {
            profileManager.activeProfileId.collect { pid ->
                migrateProfile(pid)
                migrateLegacyDiagnostics(pid)
            }
        }
    }

    /** Builds before the separate diagnostics store kept the last playback in the settings store: move it once. */
    internal suspend fun migrateLegacyDiagnostics(profileId: Int) {
        val legacy = factory.get(profileId, FEATURE).data.first().typed(lastPlaybackDiagnosticsKey) ?: return
        factory.get(profileId, DIAGNOSTICS_FEATURE).edit { prefs ->
            if (prefs.typed(lastPlaybackDiagnosticsKey).isNullOrBlank()) prefs[lastPlaybackDiagnosticsKey] = legacy
        }
        factory.get(profileId, FEATURE).edit { it.remove(lastPlaybackDiagnosticsKey) }
    }

    private suspend fun migrateProfile(profileId: Int) {
        factory.get(profileId, FEATURE).edit { prefs ->
                val loadControlMigrated = prefs.typed(migrationLoadControlDefaultsAlignedDoneKey) ?: false
                if (!loadControlMigrated) {
                    val currentMin = prefs.typed(minBufferMsKey)
                    val currentMax = prefs.typed(maxBufferMsKey)
                    val legacyDefaultsDetected = (currentMin == null && currentMax == null) || (currentMin == 15_000 && currentMax == 25_000)
                    if (legacyDefaultsDetected) {
                        prefs[minBufferMsKey] = BufferSettings.DEFAULT_MIN_BUFFER_MS
                        prefs[maxBufferMsKey] = BufferSettings.DEFAULT_MAX_BUFFER_MS
                    }
                    prefs[migrationLoadControlDefaultsAlignedDoneKey] = true
                }

                val loadControlRetuned = prefs.typed(migrationLoadControlDefaultsRetunedDoneKey) ?: false
                if (!loadControlRetuned) {
                    val currentMin = prefs.typed(minBufferMsKey)
                    val currentMax = prefs.typed(maxBufferMsKey)
                    val currentPlayback = prefs.typed(bufferForPlaybackMsKey)
                    val currentPlaybackAfterRebuffer = prefs.typed(bufferForPlaybackAfterRebufferMsKey)
                    val currentTargetBuffer = prefs.typed(targetBufferSizeMbKey)

                    val previousDefaultsDetected = currentMin == 50_000 && currentMax == 50_000 && currentPlayback == 2_500 && currentPlaybackAfterRebuffer == 5_000 && currentTargetBuffer == 0
                    val olderDefaultsDetected = currentMin == 15_000 && currentMax == 25_000

                    if (previousDefaultsDetected || olderDefaultsDetected) {
                        prefs[minBufferMsKey] = BufferSettings.DEFAULT_MIN_BUFFER_MS
                        prefs[maxBufferMsKey] = BufferSettings.DEFAULT_MAX_BUFFER_MS
                        prefs[bufferForPlaybackMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_MS
                        prefs[bufferForPlaybackAfterRebufferMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                        prefs[targetBufferSizeMbKey] = BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB
                    }
                    prefs[migrationLoadControlDefaultsRetunedDoneKey] = true
                }

                val minBufferRetuned = prefs.typed(migrationLoadControlMinBufferRetunedDoneKey) ?: false
                if (!minBufferRetuned) {
                    val currentMin = prefs.typed(minBufferMsKey)
                    val currentMax = prefs.typed(maxBufferMsKey)
                    val currentPlayback = prefs.typed(bufferForPlaybackMsKey)
                    val currentPlaybackAfterRebuffer = prefs.typed(bufferForPlaybackAfterRebufferMsKey)
                    val currentTargetBuffer = prefs.typed(targetBufferSizeMbKey)
                    val currentBackBuffer = prefs.typed(backBufferDurationMsKey)
                    val currentRetainBackBuffer = prefs.typed(retainBackBufferFromKeyframeKey)

                    // Clauses below deliberately test LITERALS, not BufferSettings
                    // constants: this predicate must keep detecting the defaults that were
                    // current when the migration was authored. Comparing against a live
                    // constant means any later default change silently narrows the match
                    // and strands users on legacy values.
                    val previousRetunedDefaultsDetected = currentMin == 50_000 && currentMax == 50_000 && currentPlayback == BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_MS && currentPlaybackAfterRebuffer == BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS && currentTargetBuffer == BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB && (currentBackBuffer == null || currentBackBuffer == 15_000) && (currentRetainBackBuffer == null || !currentRetainBackBuffer)

                    if (previousRetunedDefaultsDetected) prefs[minBufferMsKey] = BufferSettings.DEFAULT_MIN_BUFFER_MS
                    prefs[migrationLoadControlMinBufferRetunedDoneKey] = true
                }

                // VOD cache split: previously the disk cache was implicitly on with the
                // parallel-network section. Now it has its own toggle, defaulting to on.
                val vodCacheSplitMigrated = prefs.typed(migrationVodCacheSplitDoneKey) ?: false
                if (!vodCacheSplitMigrated) {
                    if (prefs.typed(vodCacheEnabledKey) == null) {
                        prefs[vodCacheEnabledKey] = PlayerSettings.DEFAULT_VOD_CACHE_ENABLED
                    }
                    prefs[migrationVodCacheSplitDoneKey] = true
                }

                // Back buffer bump from prior 10s default.
                val backBufferBumped = prefs.typed(migrationBackBufferDurationBumpedDoneKey) ?: false
                if (!backBufferBumped) {
                    val currentBackBuffer = prefs.typed(backBufferDurationMsKey)
                    if (currentBackBuffer == null || currentBackBuffer == 10_000) {
                        prefs[backBufferDurationMsKey] = BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS
                    }
                    prefs[migrationBackBufferDurationBumpedDoneKey] = true
                }

                // Max buffer bump from prior 30s default.
                val maxBufferBumped = prefs.typed(migrationMaxBufferBumpedDoneKey) ?: false
                if (!maxBufferBumped) {
                    val currentMax = prefs.typed(maxBufferMsKey)
                    if (currentMax == null || currentMax == 30_000) {
                        prefs[maxBufferMsKey] = BufferSettings.DEFAULT_MAX_BUFFER_MS
                    }
                    prefs[migrationMaxBufferBumpedDoneKey] = true
                }

                // Target buffer bump from prior 100MB default.
                val targetBufferBumped = prefs.typed(migrationTargetBufferSizeBumpedDoneKey) ?: false
                if (!targetBufferBumped) {
                    val currentTarget = prefs.typed(targetBufferSizeMbKey)
                    if (currentTarget == null || currentTarget == 100) {
                        prefs[targetBufferSizeMbKey] = BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB
                    }
                    prefs[migrationTargetBufferSizeBumpedDoneKey] = true
                }

                // After-rebuffer threshold lowered from prior 5s default for faster resume.
                val afterRebufferLowered = prefs.typed(migrationAfterRebufferLoweredDoneKey) ?: false
                if (!afterRebufferLowered) {
                    val currentAfter = prefs.typed(bufferForPlaybackAfterRebufferMsKey)
                    if (currentAfter == null || currentAfter == 5_000) {
                        prefs[bufferForPlaybackAfterRebufferMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                    }
                    prefs[migrationAfterRebufferLoweredDoneKey] = true
                }

                // Back buffer reduced from interim 30s due to heap pressure on high-bitrate content.
                val backBufferReduced = prefs.typed(migrationBackBufferDurationReducedDoneKey) ?: false
                if (!backBufferReduced) {
                    val currentBack = prefs.typed(backBufferDurationMsKey)
                    if (currentBack == null || currentBack == 30_000) {
                        prefs[backBufferDurationMsKey] = BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS
                    }
                    prefs[migrationBackBufferDurationReducedDoneKey] = true
                }

                // Back buffer reduced 15s -> 5s: back-buffer bytes compete with the
                // forward buffer inside one allocator budget, so at remux bitrates the
                // 15s value could consume the entire byte target. Value-gated on the
                // exact prior default, so a deliberately chosen value is left alone.
                val backBufferBudgetFixed = prefs.typed(migrationBackBufferBudgetDoneKey) ?: false
                if (!backBufferBudgetFixed) {
                    val currentBackBudget = prefs.typed(backBufferDurationMsKey)
                    if (currentBackBudget == null || currentBackBudget == 15_000) {
                        prefs[backBufferDurationMsKey] = BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS
                    }
                    prefs[migrationBackBufferBudgetDoneKey] = true
                }

                // Corrects users from a 125 interim build back to the 150 default.
                val targetBufferCorrected = prefs.typed(migrationTargetBufferSizeReducedDoneKey) ?: false
                if (!targetBufferCorrected) {
                    val currentTarget = prefs.typed(targetBufferSizeMbKey)
                    if (currentTarget == 125) {
                        prefs[targetBufferSizeMbKey] = BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB
                    }
                    prefs[migrationTargetBufferSizeReducedDoneKey] = true
                }

                // Large buffer, managed budget and back buffer are user and Device Assessment
                // choices here, so these one-off passes never rewrite a stored value. A profile
                // without a stored managed-budget choice keeps the previous default (on).
                prefs[migrationAllowLargeTargetBufferOffDoneKey] = true
                if (prefs.typed(migrationBufferBudgetManagedExoDoneKey) != true) {
                    if (prefs.typed(bufferBudgetManagedKey) == null) prefs[bufferBudgetManagedKey] = true
                    prefs[migrationBufferBudgetManagedExoDoneKey] = true
                }
                prefs[migrationVodCacheBackBufferZeroedDoneKey] = true
                // The HDR subtitle style started out as part of "Dim controls in HDR": it is copied once, then set apart.
                if (prefs.typed(subtitleHdrStyleEnabledKey) == null) {
                    prefs[subtitleHdrStyleEnabledKey] = prefs.typed(dimHdrOverlaysKey) ?: false
                }

                val min = prefs.typed(minBufferMsKey)
                val max = prefs.typed(maxBufferMsKey)
                if (min != null && max != null && max < min) prefs[maxBufferMsKey] = min

                prefs.typed(vodCacheSizeMbKey)?.let { current ->
                    val normalized = current.coerceIn(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, PlayerSettings.MAX_VOD_CACHE_SIZE_MB)
                    if (normalized != current) prefs[vodCacheSizeMbKey] = normalized
                }
                prefs.typed(vodCacheSizeModeKey)?.let { raw ->
                    val normalized = runCatching { VodCacheSizeMode.valueOf(raw) }.getOrDefault(PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MODE).name
                    if (normalized != raw) prefs[vodCacheSizeModeKey] = normalized
                }

                val preferredAudioLanguage = prefs.typed(preferredAudioLanguageKey)
                if (preferredAudioLanguage != null) {
                    val normalizedPreferredAudioLanguage = normalizeSelectableLanguageCode(preferredAudioLanguage)
                    if (normalizedPreferredAudioLanguage != preferredAudioLanguage) {
                        prefs[preferredAudioLanguageKey] = normalizedPreferredAudioLanguage
                    }
                }

                val secondaryPreferredAudioLanguage = prefs.typed(secondaryPreferredAudioLanguageKey)
                if (secondaryPreferredAudioLanguage != null) {
                    val normalizedSecondaryPreferredAudioLanguage = normalizeSecondaryAudioLanguageCode(secondaryPreferredAudioLanguage)
                    if (normalizedSecondaryPreferredAudioLanguage != secondaryPreferredAudioLanguage) {
                        if (normalizedSecondaryPreferredAudioLanguage != null) prefs[secondaryPreferredAudioLanguageKey] = normalizedSecondaryPreferredAudioLanguage
                        else prefs.remove(secondaryPreferredAudioLanguageKey)
                    }
                }

            val preferredSubtitleLanguage = prefs.typed(subtitlePreferredLanguageKey)
            if (preferredSubtitleLanguage != null) {
                val normalizedPreferredSubtitleLanguage =
                    normalizeSelectableLanguageCode(preferredSubtitleLanguage)
                if (normalizedPreferredSubtitleLanguage != preferredSubtitleLanguage) {
                    prefs[subtitlePreferredLanguageKey] = normalizedPreferredSubtitleLanguage
                }
            }

            val secondarySubtitleLanguage = prefs.typed(subtitleSecondaryLanguageKey)
            if (secondarySubtitleLanguage != null) {
                val normalizedSecondarySubtitleLanguage =
                    normalizeSelectableLanguageCode(secondarySubtitleLanguage)
                if (normalizedSecondarySubtitleLanguage != secondarySubtitleLanguage) {
                    prefs[subtitleSecondaryLanguageKey] = normalizedSecondarySubtitleLanguage
                }
            }

            val tertiarySubtitleLanguage = prefs.typed(subtitleTertiaryLanguageKey)
            if (tertiarySubtitleLanguage != null) {
                val normalizedTertiarySubtitleLanguage =
                    normalizeSelectableLanguageCode(tertiarySubtitleLanguage)
                if (normalizedTertiarySubtitleLanguage == SUBTITLE_LANGUAGE_FORCED) {
                    prefs[subtitleUseForcedSubtitlesKey] = true
                    prefs.remove(subtitleTertiaryLanguageKey)
                } else if (normalizedTertiarySubtitleLanguage != tertiarySubtitleLanguage) {
                    prefs[subtitleTertiaryLanguageKey] = normalizedTertiarySubtitleLanguage
                }
            }

            val normalizedPreferredSubtitleLanguage =
                preferredSubtitleLanguage?.let(::normalizeSelectableLanguageCode)
            val normalizedSecondarySubtitleLanguage =
                secondarySubtitleLanguage?.let(::normalizeSelectableLanguageCode)
            when {
                normalizedPreferredSubtitleLanguage == SUBTITLE_LANGUAGE_FORCED -> {
                    prefs[subtitleUseForcedSubtitlesKey] = true
                    val migratedPreferred = normalizedSecondarySubtitleLanguage
                        ?.takeUnless { it == SUBTITLE_LANGUAGE_FORCED || it == "none" }
                        ?: SubtitleLanguageOption.DEVICE
                    prefs[subtitlePreferredLanguageKey] = migratedPreferred
                    prefs.remove(subtitleSecondaryLanguageKey)
                }
                normalizedSecondarySubtitleLanguage == SUBTITLE_LANGUAGE_FORCED -> {
                    prefs[subtitleUseForcedSubtitlesKey] = true
                    prefs.remove(subtitleSecondaryLanguageKey)
                }
            }
        }
    }

    /**
     * Flow of current player settings
     */
    internal val activeProfileId: Int get() = profileManager.activeProfileId.value

    /** The editor must capture this combined emission, rather than pair separate profile flows. */
    val controlLayoutSnapshot: Flow<PlayerControlLayoutSnapshot> = profileManager.activeProfileId.flatMapLatest { pid ->
        store(pid).data.map { prefs ->
            val raw = prefs.typed(controlLayoutKey)
            PlayerControlLayoutSnapshot(pid, raw, PlayerControlLayout.decode(raw))
        }
    }

    /** null resets this layout only. Profile/revision rejection leaves all preferences untouched. */
    suspend fun saveControlLayout(snapshot: PlayerControlLayoutSnapshot, layout: PlayerControlLayout?): Boolean {
        var saved = false
        store(snapshot.profileId).edit { prefs ->
            if (profileManager.activeProfileId.value == snapshot.profileId && prefs.typed(controlLayoutKey) == snapshot.serialized) {
                if (layout == null) prefs.remove(controlLayoutKey) else prefs[controlLayoutKey] = layout.encode()
                saved = true
            }
        }
        return saved
    }


    /** Capture profile identity inside its store flow; never pair separately sampled flows. */
    internal val runtimePlayerSettings: Flow<PlayerRuntimeSettingsSnapshot> =
        profileManager.activeProfileId.flatMapLatest { pid ->
            readPlayerSettings(factory.get(pid, FEATURE).data.onStart { migrateProfile(pid) })
                .map { PlayerRuntimeSettingsSnapshot(pid, it) }
        }

    val playerSettings: Flow<PlayerSettings> = readPlayerSettings(
        profileManager.activeProfileId.flatMapLatest { pid ->
            factory.get(pid, FEATURE).data.onStart { migrateProfile(pid) }
        }
    )

    internal fun playerSettingsForProfile(profileId: Int): Flow<PlayerSettings> = readPlayerSettings(
        factory.get(profileId, FEATURE).data.onStart { migrateProfile(profileId) }
    )

    private fun readPlayerSettings(data: Flow<androidx.datastore.preferences.core.Preferences>): Flow<PlayerSettings> = data.map { prefs ->
        try {
            val tunnelStallsRunOut = tunnelDeadAudioClassesExpired(prefs)
            PlayerSettings(
                controlLayout = PlayerControlLayout.decode(prefs.typed(controlLayoutKey)),
                playerPreference = prefs.typed(playerPreferenceKey)?.let {
                    runCatching { PlayerPreference.valueOf(it) }.getOrDefault(PlayerPreference.INTERNAL)
                } ?: PlayerPreference.INTERNAL,
                internalPlayerEngine = prefs.typed(internalPlayerEngineKey)?.let {
                    runCatching { InternalPlayerEngine.valueOf(it) }.getOrDefault(InternalPlayerEngine.EXOPLAYER)
                } ?: InternalPlayerEngine.EXOPLAYER,
                autoSwitchInternalPlayerOnError = prefs.typed(autoSwitchInternalPlayerOnErrorKey) ?: false,
                useLibass = prefs.typed(useLibassKey) ?: false,
                libassRenderType = prefs.typed(libassRenderTypeKey)?.let {
                    try { LibassRenderType.valueOf(it) } catch (e: Exception) { LibassRenderType.OVERLAY_OPEN_GL }
                } ?: LibassRenderType.OVERLAY_OPEN_GL,
                libassRenderScale = prefs.typed(libassRenderScaleKey)?.let {
                    try { LibassRenderScale.valueOf(it) } catch (e: Exception) { LibassRenderScale.FULL }
                } ?: LibassRenderScale.FULL,
                libassRenderMode = LibassRenderMode.fromStoredString(prefs.typed(libassRenderModeKey)),
                decoderPriority = prefs.typed(decoderPriorityKey) ?: 1,
                downmixEnabled =
                    prefs.typed(downmixEnabledKey)
                        ?: (
                            prefs.typed(audioOutputChannelsKey) != null ||
                                prefs.typed(maintainOriginalAudioOnDownmixKey) != null ||
                                prefs.typed(downmixNormalizationEnabledLegacyKey) != null
                            ),
                audioOutputChannels = AudioOutputChannels.fromSettingValue(
                    prefs.typed(audioOutputChannelsKey)
                ),
                maintainOriginalAudioOnDownmix =
                    prefs.typed(maintainOriginalAudioOnDownmixKey)
                        ?: !(prefs.typed(downmixNormalizationEnabledLegacyKey) ?: false),
                tunnelingEnabled = prefs.typed(tunnelingEnabledKey) ?: false,
                forceOpticalPassthrough = prefs.typed(forceOpticalPassthroughKey) ?: false,
                useSystemPassthrough = prefs.typed(useSystemPassthroughKey) ?: false,
                dtsHdTvPassthrough = prefs.typed(dtsHdTvPassthroughKey) ?: false,
                surroundFormatMode = storedSurroundFormatMode(
                    storedMode = prefs.typed(surroundFormatModeKey),
                    allowSwitches = listOf(
                        prefs.typed(allowAc3PassthroughKey),
                        prefs.typed(allowEac3PassthroughKey),
                        prefs.typed(allowTruehdPassthroughKey),
                        prefs.typed(allowDtsPassthroughKey),
                        prefs.typed(allowDtshdPassthroughKey) ?: prefs.typed(allowDtshdPassthroughLegacyKey)
                    ),
                    storedDeniedCodecHandling = prefs.typed(deniedCodecHandlingKey)
                ),
                surroundChannelTarget = SurroundChannelTarget.fromStoredString(prefs.typed(surroundChannelTargetKey)),
                surroundTvArcSoundbar = prefs.typed(surroundTvArcSoundbarKey) ?: false,
                allowAc3Passthrough = prefs.typed(allowAc3PassthroughKey) ?: true,
                allowEac3Passthrough = prefs.typed(allowEac3PassthroughKey) ?: true,
                allowTruehdPassthrough = prefs.typed(allowTruehdPassthroughKey) ?: true,
                allowDtsPassthrough = prefs.typed(allowDtsPassthroughKey) ?: true,
                allowDtshdPassthrough = prefs.typed(allowDtshdPassthroughKey)
                    ?: prefs.typed(allowDtshdPassthroughLegacyKey)
                    ?: true,
                deniedCodecHandling = DeniedCodecHandling.fromStoredString(prefs.typed(deniedCodecHandlingKey)),
                audioRejectionsSeen = prefs.typed(audioRejectionsSeenKey) ?: emptySet(),
                audioRejectionsConfirmed = prefs.typed(audioRejectionsConfirmedKey) ?: emptySet(),
                tunnelDeadAudioClasses = if (tunnelStallsRunOut) emptySet() else prefs.typed(tunnelDeadAudioClassesKey) ?: emptySet(),
                tunnelDeadAudioSignature = if (tunnelStallsRunOut) null else prefs.typed(tunnelDeadAudioSignatureKey),
                skipSilence = prefs.typed(skipSilenceKey) ?: false,
                audioAmplificationDb = (prefs.typed(audioAmplificationDbKey) ?: 0).coerceIn(
                    AUDIO_AMPLIFICATION_DB_MIN,
                    AUDIO_AMPLIFICATION_DB_MAX
                ),
                centerMixLevelDb = (prefs.typed(centerMixLevelDbKey) ?: 0).coerceIn(
                    CENTER_MIX_LEVEL_DB_MIN,
                    CENTER_MIX_LEVEL_DB_MAX
                ),
                persistAudioAmplification = prefs.typed(persistAudioAmplificationKey) ?: false,
                nightMode = NightModeLevel.fromKey(prefs.typed(nightModeKey)),
                nightModeLastOn = NightModeLevel.lastOnFromKey(prefs.typed(nightModeLastOnKey)),
                nightSchedule = NightModeSchedule(
                    enabled = prefs.typed(nightScheduleEnabledKey) ?: false,
                    level = NightModeLevel.fromKey(prefs.typed(nightScheduleLevelKey))
                        .takeIf { it != NightModeLevel.OFF } ?: NIGHT_SCHEDULE_DEFAULT_LEVEL,
                    fromMinute = snapNightScheduleMinute(prefs.typed(nightScheduleFromKey) ?: NIGHT_SCHEDULE_DEFAULT_FROM_MINUTE),
                    untilMinute = snapNightScheduleMinute(prefs.typed(nightScheduleUntilKey) ?: NIGHT_SCHEDULE_DEFAULT_UNTIL_MINUTE)
                ),
                nightOverrideLevel = prefs.typed(nightOverrideLevelKey)?.let { NightModeLevel.fromKey(it) },
                nightOverrideUntilMillis = prefs.typed(nightOverrideUntilKey) ?: 0L,
                rememberAudioDelayPerDevice = prefs.typed(rememberAudioDelayPerDeviceKey) ?: true,
                preferredAudioLanguage = normalizeSelectableLanguageCode(
                    prefs.typed(preferredAudioLanguageKey) ?: AudioLanguageOption.DEVICE
                ),
                secondaryPreferredAudioLanguage = prefs.typed(secondaryPreferredAudioLanguageKey)
                    ?.let(::normalizeSecondaryAudioLanguageCode),
                loadingOverlayEnabled = prefs.typed(loadingOverlayEnabledKey) ?: true,
                showPlayerLoadingStatus = prefs.typed(showPlayerLoadingStatusKey) ?: true,
                showPlayerLoadingSource = prefs.typed(showPlayerLoadingSourceKey) ?: true,
                playbackIssueReportsEnabled = playbackReportsSwitch(prefs.typed(playbackIssueReportsEnabledKey), com.nuvio.tv.core.build.IssueReports.available),
                reportRecorderEnabled = prefs.typed(reportRecorderEnabledKey) ?: true,
                pauseOverlayEnabled = prefs.typed(pauseOverlayEnabledKey) ?: false,
                dimHdrOverlays = prefs.typed(dimHdrOverlaysKey) ?: false,
                osdClockEnabled = prefs.typed(osdClockEnabledKey) ?: true,
                controlsHideSeconds = PlayerControlsHide.sanitize(prefs.typed(controlsHideSecondsKey)),
                statsPanelCorner = StatsPanelCorner.fromKey(prefs.typed(statsPanelCornerKey)),
                skipBarEnabled = prefs.typed(skipBarEnabledKey) ?: true,
                skipIntroEnabled = prefs.typed(skipIntroEnabledKey) ?: true,
                chaptersEnabled = prefs.typed(chaptersEnabledKey) ?: true,
                seekingMode = prefs.typed(seekingModeKey)?.let { v -> SeekingMode.entries.firstOrNull { it.name == v } }
                    ?: SeekingMode.BALANCED,
                parentalGuideEnabled = prefs.typed(parentalGuideEnabledKey) ?: true,
                autoSkipSegmentTypes = prefs.typed(autoSkipSegmentTypesKey)
                    ?.mapNotNull(AutoSkipSegmentType::fromStoredValue)
                    ?.toSet()
                    ?: emptySet(),
                dv5ToDv81Enabled = prefs.typed(dv5ToDv81EnabledKey) ?: false,
                dvOutputBoxHdr10 = prefs.typed(dvOutputBoxHdr10Key) ?: false,
                dv7HandlingMode = when {
                    prefs.typed(dv7HandlingModeKey) != null ->
                        Dv7HandlingMode.fromStoredString(prefs.typed(dv7HandlingModeKey))
                    prefs.typed(legacyMapDv7ToHevcKey) == true -> Dv7HandlingMode.HDR10_BASE_LAYER
                    else -> Dv7HandlingMode.AUTO
                },
                dv7LibdoviModeOverride = (prefs.typed(dv7LibdoviModeOverrideKey) ?: -1).coerceIn(-1, 4),
                stripHdr10PlusSei = prefs.typed(stripHdr10PlusSeiKey) ?: false,
                injectHdr10MetadataOnStrip = prefs.typed(injectHdr10MetadataOnStripKey) ?: false,
                mpvHi10pGnextSoftwareFallbackEnabled =
                    prefs.typed(mpvHi10pGnextSoftwareFallbackEnabledKey) ?: false,
                mpvHardwareDecodeMode = parseMpvHardwareDecodeMode(prefs.typed(mpvHardwareDecodeModeKey)),
                mpvDirectDecodeMode = prefs.typed(mpvDirectDecodeModeKey)
                    ?.let { stored -> MpvDirectDecodeMode.entries.firstOrNull { it.name == stored } }
                    ?: MpvDirectDecodeMode.AUTOMATIC,
                frameRateMatchingMode = prefs.typed(frameRateMatchingModeKey)?.let {
                    runCatching { FrameRateMatchingMode.valueOf(it) }.getOrNull()
                } ?: if (prefs.typed(frameRateMatchingKey) == true) FrameRateMatchingMode.START_STOP else FrameRateMatchingMode.OFF,
                resolutionMatchingEnabled = prefs.typed(resolutionMatchingEnabledKey) ?: false,
                afrAllowOtherSizes = prefs.typed(afrAllowOtherSizesKey) ?: false,
                afrSettleDelaySeconds = (prefs.typed(afrSettleDelaySecondsKey) ?: 0).coerceIn(0, AFR_SETTLE_DELAY_MAX_SECONDS),
                afrAllowSeamlessSwitch = prefs.typed(afrAllowSeamlessSwitchKey) ?: false,
                afrAllowLowRates = prefs.typed(afrAllowLowRatesKey) ?: false,
                streamAutoPlayMode = prefs.typed(streamAutoPlayModeKey)?.let {
                    runCatching { StreamAutoPlayMode.valueOf(it) }.getOrDefault(StreamAutoPlayMode.MANUAL)
                } ?: StreamAutoPlayMode.MANUAL,
                streamAutoPlaySource = prefs.typed(streamAutoPlaySourceKey)?.let {
                    runCatching { StreamAutoPlaySource.valueOf(it) }.getOrDefault(StreamAutoPlaySource.ALL_SOURCES)
                } ?: StreamAutoPlaySource.ALL_SOURCES,
                streamAutoPlaySelectedAddons = prefs.typed(streamAutoPlaySelectedAddonsKey) ?: emptySet(),
                streamAutoPlaySelectedPlugins = prefs.typed(streamAutoPlaySelectedPluginsKey) ?: emptySet(),
                streamAutoPlayRegex = prefs.typed(streamAutoPlayRegexKey) ?: "",
                streamListSort = prefs.typed(streamListSortKey)?.let {
                    runCatching { StreamListSort.valueOf(it) }.getOrNull()
                } ?: StreamListSort.SOURCE_ORDER,
                postPlayRecommendationsEnabled = prefs.typed(postPlayRecommendationsEnabledKey) ?: false,
                postPlayMovieThresholdPercent = (prefs.typed(postPlayMovieThresholdPercentKey)
                    ?: PlayerSettings.DEFAULT_POST_PLAY_MOVIE_THRESHOLD_PERCENT).coerceIn(
                    PlayerSettings.MIN_POST_PLAY_MOVIE_THRESHOLD_PERCENT,
                    PlayerSettings.MAX_POST_PLAY_MOVIE_THRESHOLD_PERCENT
                ),
                streamAutoPlayNextEpisodeEnabled = prefs.typed(streamAutoPlayNextEpisodeEnabledKey) ?: false,
                streamAutoPlayNextEpisodeFallbackEnabled = prefs.typed(streamAutoPlayNextEpisodeFallbackEnabledKey) ?: true,
                streamAutoPlayFallbackOnFailure = prefs.typed(streamAutoPlayFallbackOnFailureKey) ?: false,
                streamAutoPlayFallbackMaxSources = prefs.typed(streamAutoPlayFallbackMaxSourcesKey)
                    ?.coerceIn(
                        PlayerSettings.MIN_SOURCE_FALLBACK_MAX_SOURCES,
                        PlayerSettings.MAX_SOURCE_FALLBACK_MAX_SOURCES
                    )
                    ?: PlayerSettings.DEFAULT_SOURCE_FALLBACK_MAX_SOURCES,
                streamAutoPlayFallbackStartupTimeoutSeconds = prefs.typed(streamAutoPlayFallbackStartupTimeoutSecondsKey)
                    ?.coerceIn(
                        PlayerSettings.MIN_SOURCE_STARTUP_TIMEOUT_SECONDS,
                        PlayerSettings.MAX_SOURCE_STARTUP_TIMEOUT_SECONDS
                    )
                    ?: PlayerSettings.DEFAULT_SOURCE_STARTUP_TIMEOUT_SECONDS,
                streamAutoPlayPreferBingeGroupForNextEpisode =
                    prefs.typed(streamAutoPlayPreferBingeGroupForNextEpisodeKey) ?: true,
                streamAutoPlayReuseBingeGroup =
                    prefs.typed(streamAutoPlayReuseBingeGroupKey) ?: false,
                streamAutoPlayTimeoutSeconds = PlayerSettings.applyLegacyTimeoutSentinelMigration(
                    prefs.typed(streamAutoPlayTimeoutSecondsKey)
                ),
                speculativeStreamSearchEnabled = prefs.typed(speculativeStreamSearchEnabledKey) ?: false,
                addonStreamTimeoutSeconds = PlayerSettings.sanitizeAddonStreamTimeout(prefs.typed(addonStreamTimeoutSecondsKey)),
                pluginSearchTimeoutSeconds = PlayerSettings.sanitizePluginSearchTimeout(prefs.typed(pluginSearchTimeoutSecondsKey)),
                showSourceLineBadges = prefs.typed(showSourceLineBadgesKey) ?: true,
                showSourceLineReleaseGroup = prefs.typed(showSourceLineReleaseGroupKey) ?: true,
                streamAutoPlayEagerReadyEnabled = prefs.typed(streamAutoPlayEagerReadyEnabledKey) ?: true,
                preloadNextEpisodeSources = prefs.typed(preloadNextEpisodeSourcesKey) ?: false,
                stillWatchingEnabled = prefs.typed(stillWatchingEnabledKey) ?: false,
                stillWatchingEpisodeThreshold = prefs.typed(stillWatchingEpisodeThresholdKey)
                    ?.coerceIn(
                        PlayerSettings.MIN_STILL_WATCHING_EPISODE_THRESHOLD,
                        PlayerSettings.MAX_STILL_WATCHING_EPISODE_THRESHOLD
                    )
                    ?: PlayerSettings.DEFAULT_STILL_WATCHING_EPISODE_THRESHOLD,
                nextEpisodeThresholdMode = prefs.typed(nextEpisodeThresholdModeKey)?.let {
                    runCatching { NextEpisodeThresholdMode.valueOf(it) }.getOrDefault(NextEpisodeThresholdMode.PERCENTAGE)
                } ?: NextEpisodeThresholdMode.PERCENTAGE,
                nextEpisodeThresholdPercent = normalizeHalfStep(
                    value = prefs.typed(nextEpisodeThresholdPercentKey)
                        ?: prefs.typed(nextEpisodeThresholdPercentLegacyKey)?.toFloat()
                        ?: 99f,
                    min = 97f,
                    max = 100f
                ),
                nextEpisodeThresholdMinutesBeforeEnd = normalizeHalfStep(
                    value = prefs.typed(nextEpisodeThresholdMinutesBeforeEndKey)
                        ?: prefs.typed(nextEpisodeThresholdMinutesBeforeEndLegacyKey)?.toFloat()
                        ?: 2f,
                    min = 0f,
                    max = 3.5f
                ),
                streamReuseLastLinkEnabled = prefs.typed(streamReuseLastLinkEnabledKey) ?: false,
                streamReuseLastLinkCacheHours = (prefs.typed(streamReuseLastLinkCacheHoursKey) ?: 24).coerceIn(1, 168),
                externalPlayerForwardSubtitles = prefs.typed(externalPlayerForwardSubtitlesKey) ?: false,
                externalPlayerSendSkipSegments = prefs.typed(externalPlayerSendSkipSegmentsKey) ?: false,
                addonSubtitlesEnabled = prefs.typed(addonSubtitlesEnabledKey) ?: true,
                subtitleOrganizationMode = parseSubtitleOrganizationMode(prefs.typed(subtitleOrganizationModeKey)),
                vodCacheEnabled = prefs.typed(vodCacheEnabledKey) ?: PlayerSettings.DEFAULT_VOD_CACHE_ENABLED,
                vodCacheSizeMode = prefs.typed(vodCacheSizeModeKey)?.let {
                    runCatching { VodCacheSizeMode.valueOf(it) }.getOrDefault(PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MODE)
                } ?: PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MODE,
                vodCacheSizeMb = (prefs.typed(vodCacheSizeMbKey) ?: PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MB).coerceIn(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, PlayerSettings.MAX_VOD_CACHE_SIZE_MB),
                useParallelConnections = prefs.typed(useParallelConnectionsKey) ?: PlayerSettings.DEFAULT_USE_PARALLEL_CONNECTIONS,
                bufferEngineEnabled = prefs.typed(bufferEngineEnabledKey) ?: false,
                parallelNetworkEnabled = prefs.typed(parallelNetworkEnabledKey) ?: false,
                autoSpeedupEnabled = prefs.typed(autoSpeedupEnabledKey) ?: true,
                allowLargeTargetBuffer = prefs.typed(allowLargeTargetBufferKey) ?: PlayerSettings.DEFAULT_ALLOW_LARGE_TARGET_BUFFER,
                bufferBudgetManaged = prefs.typed(bufferBudgetManagedKey) ?: PlayerSettings.DEFAULT_BUFFER_BUDGET_MANAGED,
                parallelConnectionCount = run {
                    val isNativeMemory = isNativeMemoryActive(prefs)
                    val defaultConnectionCount = BufferSizing.defaultConnectionCount(
                        NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context),
                        isNativeMemory,
                        PlayerSettings.DEFAULT_PARALLEL_CONNECTION_COUNT
                    )
                    val maxConnectionCount = PlayerSettings.maxParallelConnectionCount(isNativeMemory)
                    (prefs.typed(parallelConnectionCountKey) ?: defaultConnectionCount).coerceIn(PlayerSettings.MIN_PARALLEL_CONNECTION_COUNT, maxConnectionCount)
                },
                parallelChunkSizeKb = run {
                    val savedKb = prefs.typed(parallelChunkSizeKbKey)
                    if (savedKb != null) {
                        savedKb.coerceIn(PlayerSettings.MIN_PARALLEL_CHUNK_SIZE_KB, PlayerSettings.MAX_PARALLEL_CHUNK_SIZE_KB)
                    } else {
                        val savedMb = (prefs.typed(parallelChunkSizeMbKey) ?: 16).coerceIn(8, 128)
                        savedMb * 1024
                    }
                },
                enableBufferLogs = prefs.typed(enableBufferLogsKey) ?: false,
                resizeMode = (prefs.typed(resizeModeKey) ?: 0).coerceIn(0, 4),
                enableHttp2 = prefs.typed(enableHttp2Key) ?: PlayerSettings.DEFAULT_ENABLE_HTTP2,
                nuvioPerformanceModeEnabled = (prefs.typed(nuvioPerformanceModeEnabledKey) ?: PlayerSettings.DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED) &&
                        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O,
                subtitleStyle = run {
                    val resolvedPreferredLanguage = resolveSubtitlePreferredLanguage(
                        storedSubtitlePreferredLanguage(prefs),
                        prefs.typed(subtitleSecondaryLanguageKey)
                    )
                    SubtitleStyleSettings(
                        preferredLanguage = resolvedPreferredLanguage.languageCode,
                        isPreferredLanguageSystemDefault = resolvedPreferredLanguage.isSystemDefault,
                        secondaryPreferredLanguage = prefs.typed(subtitleSecondaryLanguageKey)
                            ?.let(::normalizeSelectableLanguageCode)
                            ?.takeUnless { it == SUBTITLE_LANGUAGE_FORCED },
                        tertiaryPreferredLanguage = prefs.typed(subtitleTertiaryLanguageKey)
                            ?.let(::normalizeSelectableLanguageCode)
                            ?.takeUnless { it == SUBTITLE_LANGUAGE_FORCED },
                        preferredLanguageBeforeOff = prefs.typed(subtitlePreferredLanguageBeforeOffKey)
                            ?.takeIf { resolvedPreferredLanguage.languageCode == "none" }
                            ?.let { resolveSubtitlePreferredLanguage(it, prefs.typed(subtitleSecondaryLanguageKey)).languageCode }
                            ?.takeUnless { it == "none" },
                        useForcedSubtitles = (prefs.typed(subtitleUseForcedSubtitlesKey)
                            ?: (prefs.typed(subtitlePreferredLanguageKey) == null)) ||
                            prefs.typed(subtitlePreferredLanguageKey)?.let(::normalizeSelectableLanguageCode) == SUBTITLE_LANGUAGE_FORCED ||
                            prefs.typed(subtitleSecondaryLanguageKey)?.let(::normalizeSelectableLanguageCode) == SUBTITLE_LANGUAGE_FORCED ||
                            prefs.typed(subtitleTertiaryLanguageKey)?.let(::normalizeSelectableLanguageCode) == SUBTITLE_LANGUAGE_FORCED,
                        preferAddonSubtitles = prefs.typed(subtitlePreferAddonKey) ?: false,
                        showOnlyPreferredLanguages = prefs.typed(subtitleShowOnlyPreferredLanguagesKey) ?: false,
                        stripSdh = prefs.typed(subtitleStripSdhKey) ?: false,
                        preferSdhSubtitles = prefs.typed(subtitlePreferSdhKey) ?: false,
                        size = prefs.typed(subtitleSizeKey) ?: SubtitleStyleSettings().size,
                        bitmapSize = (prefs.typed(subtitleBitmapSizeKey) ?: 100).coerceIn(50, 200),
                        assSize = (prefs.typed(subtitleAssSizeKey) ?: 100).coerceIn(50, 200),
                        verticalOffset = prefs.typed(subtitleVerticalOffsetKey) ?: 5,
                        bold = prefs.typed(subtitleBoldKey) ?: false,
                        textColor = prefs.typed(subtitleTextColorKey) ?: Color.White.toArgb(),
                        backgroundColor = prefs.typed(subtitleBackgroundColorKey) ?: Color.Transparent.toArgb(),
                        outlineEnabled = prefs.typed(subtitleOutlineEnabledKey) ?: true,
                        outlineColor = prefs.typed(subtitleOutlineColorKey) ?: Color.Black.toArgb(),
                        outlineWidth = prefs.typed(subtitleOutlineWidthKey) ?: 2,
                        font = parseSubtitleFont(prefs.typed(subtitleFontKey)),
                        edgeStyle = resolveSubtitleEdgeStyle(prefs.typed(subtitleEdgeStyleKey), prefs.typed(subtitleOutlineEnabledKey)),
                        outlineSize = parseSubtitleOutlineSize(prefs.typed(subtitleOutlineSizeKey)),
                        shadowEnabled = prefs.typed(subtitleShadowEnabledKey),
                        shadowOpacity = normalizeSubtitleShadowOpacity(
                            prefs.typed(subtitleShadowOpacityKey) ?: DEFAULT_SUBTITLE_SHADOW_OPACITY
                        ),
                        shadowSize = normalizeSubtitleShadowSize(prefs.typed(subtitleShadowSizeKey) ?: DEFAULT_SUBTITLE_SHADOW_SIZE),
                        importedFontId = prefs.typed(subtitleImportedFontKey)?.takeIf(ImportedSubtitleFonts::isImportedId),
                        hdrStyleEnabled = prefs.typed(subtitleHdrStyleEnabledKey) ?: (prefs.typed(dimHdrOverlaysKey) ?: false),
                        hdrTextColor = prefs.typed(subtitleHdrTextColorKey) ?: Color.White.toArgb(),
                        hdrBrightness = prefs.typed(subtitleHdrBrightnessKey) ?: SubtitleStyleSettings.HDR_BRIGHTNESS_DEFAULT,
                        hdrDimPlayerControls = prefs.typed(subtitleHdrDimPlayerControlsKey) ?: false
                    )
                },
                bufferSettings = BufferSettings(
                    minBufferMs = prefs.typed(minBufferMsKey) ?: BufferSettings.DEFAULT_MIN_BUFFER_MS,
                    maxBufferMs = prefs.typed(maxBufferMsKey) ?: BufferSettings.DEFAULT_MAX_BUFFER_MS,
                    bufferForPlaybackMs = prefs.typed(bufferForPlaybackMsKey) ?: BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
                    bufferForPlaybackAfterRebufferMs = prefs.typed(bufferForPlaybackAfterRebufferMsKey) ?: BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                    targetBufferSizeMb = prefs.typed(targetBufferSizeMbKey)?.coerceAtLeast(0) ?: BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB,
                    backBufferDurationMs = prefs.typed(backBufferDurationMsKey) ?: BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS,
                    retainBackBufferFromKeyframe = prefs.typed(retainBackBufferFromKeyframeKey) ?: false
                )
            )
        } catch (e: ClassCastException) {
            Log.w("PlayerSettingsDataStore", "Corrupt preference value, using defaults", e)
            PlayerSettings()
        }
        }

    val useLibass: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.onStart { migrateProfile(pid) }
    }.map { prefs ->
        prefs.typed(useLibassKey) ?: false
    }

    val libassRenderType: Flow<LibassRenderType> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.onStart { migrateProfile(pid) }
    }.map { prefs ->
        prefs.typed(libassRenderTypeKey)?.let {
            try { LibassRenderType.valueOf(it) } catch (e: Exception) { LibassRenderType.OVERLAY_OPEN_GL }
        } ?: LibassRenderType.OVERLAY_OPEN_GL
    }
    // Settings and diagnostics live in separate stores; a write between the two reads makes the caller see a stale pair.
    internal fun assessmentInputValuesForProfile(profileId: Int): Flow<Pair<PlayerSettings, LastPlaybackDiagnostics>> =
        factory.get(profileId, FEATURE).data.map { prefs ->
            readPlayerSettings(flowOf(prefs)).first() to lastPlaybackDiagnosticsForProfile(profileId).first()
        }

    internal fun lastPlaybackDiagnosticsForProfile(profileId: Int): Flow<LastPlaybackDiagnostics> =
        factory.get(profileId, DIAGNOSTICS_FEATURE).data
            .onStart { migrateLegacyDiagnostics(profileId) }
            .catch { e ->
                if (e is IOException) {
                    Log.w("PlayerSettingsDataStore", "Failed to read playback diagnostics, using EMPTY", e)
                    emit(emptyPreferences())
                } else {
                    throw e
                }
            }
            .map { prefs ->
                val json = prefs.typed(lastPlaybackDiagnosticsKey)
                if (json.isNullOrBlank()) LastPlaybackDiagnostics.EMPTY
                else LastPlaybackDiagnostics.fromJson(json)
            }
    val lastPlaybackDiagnostics: Flow<LastPlaybackDiagnostics> = profileManager.activeProfileId.flatMapLatest {
        lastPlaybackDiagnosticsForProfile(it)
    }

    // Player preference setter

    suspend fun setPlayerPreference(preference: PlayerPreference) {
        store().edit { prefs ->
            prefs[playerPreferenceKey] = preference.name
        }
    }

    suspend fun setInternalPlayerEngine(engine: InternalPlayerEngine) {
        store().edit { prefs ->
            prefs[internalPlayerEngineKey] = engine.name
        }
    }

    suspend fun setAutoSwitchInternalPlayerOnError(enabled: Boolean) {
        store().edit { prefs ->
            prefs[autoSwitchInternalPlayerOnErrorKey] = enabled
        }
    }

    // Audio settings setters

    suspend fun setDecoderPriority(priority: Int) {
        store().edit { prefs ->
            prefs[decoderPriorityKey] = priority.coerceIn(0, 2)
        }
    }

    suspend fun setDownmixEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[downmixEnabledKey] = enabled
        }
    }

    suspend fun setAudioOutputChannels(channels: AudioOutputChannels) {
        store().edit { prefs ->
            prefs[downmixEnabledKey] = true
            prefs[audioOutputChannelsKey] = channels.settingValue
        }
    }

    suspend fun setMaintainOriginalAudioOnDownmix(enabled: Boolean) {
        store().edit { prefs ->
            prefs[downmixEnabledKey] = true
            prefs[maintainOriginalAudioOnDownmixKey] = enabled
        }
    }

    suspend fun setTunnelingEnabled(enabled: Boolean) {
        store().edit { prefs ->
            if ((prefs.typed(tunnelingEnabledKey) ?: false) != enabled) {
                removeTunnelDeadAudioClasses(prefs)
            }
            prefs[tunnelingEnabledKey] = enabled
        }
    }

    suspend fun recordTunnelDeadAudioClass(audioClass: String, signature: String) {
        store().edit { prefs ->
            val sameChain = prefs.typed(tunnelDeadAudioSignatureKey) == signature
            val keep = sameChain && !tunnelDeadAudioClassesExpired(prefs)
            val current = if (keep) prefs.typed(tunnelDeadAudioClassesKey) ?: emptySet() else emptySet()
            prefs[tunnelDeadAudioClassesKey] = current + audioClass
            prefs[tunnelDeadAudioSignatureKey] = signature
            prefs[tunnelDeadAudioSavedAtKey] = tunnelStallClock()
            prefs[tunnelDeadAudioAppVersionKey] = tunnelStallAppVersion()
        }
    }

    suspend fun clearTunnelDeadAudioClasses() {
        store().edit { prefs -> removeTunnelDeadAudioClasses(prefs) }
    }

    /** Removes a saved stall list that has run out and returns the sound types it held. */
    suspend fun expireTunnelDeadAudioClasses(): Set<String> {
        val prefs = store().data.first()
        if (!tunnelDeadAudioClassesExpired(prefs)) return emptySet()
        var expired = emptySet<String>()
        store().edit { current ->
            if (tunnelDeadAudioClassesExpired(current)) {
                expired = current[tunnelDeadAudioClassesKey] ?: emptySet()
                removeTunnelDeadAudioClasses(current)
            }
        }
        return expired
    }

    private fun tunnelDeadAudioClassesExpired(prefs: androidx.datastore.preferences.core.Preferences): Boolean =
        !prefs.typed(tunnelDeadAudioClassesKey).isNullOrEmpty() && tunnelStallsExpired(
            savedAtMs = prefs.typed(tunnelDeadAudioSavedAtKey),
            savedAppVersion = prefs.typed(tunnelDeadAudioAppVersionKey),
            nowMs = tunnelStallClock(),
            currentAppVersion = tunnelStallAppVersion(),
        )

    private fun removeTunnelDeadAudioClasses(prefs: MutablePreferences) {
        prefs.remove(tunnelDeadAudioClassesKey)
        prefs.remove(tunnelDeadAudioSignatureKey)
        prefs.remove(tunnelDeadAudioSavedAtKey)
        prefs.remove(tunnelDeadAudioAppVersionKey)
    }

    suspend fun setForceOpticalPassthrough(enabled: Boolean) = setForceOpticalPassthrough(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setForceOpticalPassthrough(enabled: Boolean, profileId: Int) {
        store(profileId).edit { prefs ->
            prefs[forceOpticalPassthroughKey] = enabled
        }
    }

    suspend fun setUseSystemPassthrough(enabled: Boolean) {
        store().edit { prefs ->
            prefs[useSystemPassthroughKey] = enabled
        }
    }

    suspend fun setDtsHdTvPassthrough(enabled: Boolean) {
        store().edit { prefs ->
            prefs[dtsHdTvPassthroughKey] = enabled
        }
    }

    suspend fun setSurroundFormatMode(mode: SurroundFormatMode) {
        store().edit { prefs ->
            prefs[surroundFormatModeKey] = mode.name
        }
    }

    suspend fun setSurroundChannelTarget(target: SurroundChannelTarget) {
        store().edit { prefs ->
            prefs[surroundChannelTargetKey] = target.name
        }
    }

    suspend fun setSurroundTvArcSoundbar(enabled: Boolean) {
        store().edit { prefs ->
            prefs[surroundTvArcSoundbarKey] = enabled
        }
    }

    // Keeps the mode an older install reads as MANUAL once its switches change.
    private fun pinSurroundFormatMode(prefs: MutablePreferences) {
        if (prefs.typed(surroundFormatModeKey) != null) return
        prefs[surroundFormatModeKey] = storedSurroundFormatMode(
            storedMode = null,
            allowSwitches = listOf(
                prefs.typed(allowAc3PassthroughKey),
                prefs.typed(allowEac3PassthroughKey),
                prefs.typed(allowTruehdPassthroughKey),
                prefs.typed(allowDtsPassthroughKey),
                prefs.typed(allowDtshdPassthroughKey) ?: prefs.typed(allowDtshdPassthroughLegacyKey)
            ),
            storedDeniedCodecHandling = prefs.typed(deniedCodecHandlingKey)
        ).name
    }

    suspend fun setAllowAc3Passthrough(enabled: Boolean) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[allowAc3PassthroughKey] = enabled
        }
    }

    suspend fun setAllowEac3Passthrough(enabled: Boolean) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[allowEac3PassthroughKey] = enabled
        }
    }

    suspend fun setAllowTruehdPassthrough(enabled: Boolean) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[allowTruehdPassthroughKey] = enabled
        }
    }

    suspend fun setAllowDtsPassthrough(enabled: Boolean) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[allowDtsPassthroughKey] = enabled
        }
    }

    suspend fun setAllowDtshdPassthrough(enabled: Boolean) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[allowDtshdPassthroughKey] = enabled
            prefs.remove(allowDtshdPassthroughLegacyKey)
        }
    }

    suspend fun recordAudioRejection(routeKey: String, formatGroup: String) {
        val entry = "$routeKey::$formatGroup"
        store().edit { prefs ->
            val confirmed = prefs.typed(audioRejectionsConfirmedKey) ?: emptySet()
            prefs[audioRejectionsConfirmedKey] = confirmed + entry
            prefs.remove(audioRejectionsSeenKey)
        }
    }

    suspend fun audioRefusalEvidence(): Set<String> = store().data.first()[audioRefusalEvidenceKey] ?: emptySet()

    suspend fun saveAudioRefusalEvidence(records: Set<String>) {
        store().edit { prefs ->
            if (records.isEmpty()) prefs.remove(audioRefusalEvidenceKey) else prefs[audioRefusalEvidenceKey] = records
        }
    }

    /** Outputs on which IEC TrueHD had to be written without the keep-alive, still valid on this build. */
    suspend fun iecPlainWriterRoutes(): Set<String> =
        liveIecPlainWriterEntries(
            store().data.first()[iecPlainWriterRoutesKey] ?: emptySet(),
            iecPlainWriterFingerprint(),
            tunnelStallClock(),
            tunnelStallAppVersion(),
        ).mapNotNullTo(LinkedHashSet()) { iecPlainWriterRouteOf(it) }

    suspend fun rememberIecPlainWriterRoute(routeKey: String) {
        store().edit { prefs ->
            prefs[iecPlainWriterRoutesKey] = withIecPlainWriterRoute(
                prefs[iecPlainWriterRoutesKey] ?: emptySet(),
                routeKey,
                iecPlainWriterFingerprint(),
                tunnelStallClock(),
                tunnelStallAppVersion(),
            )
        }
    }

    /** Drops saved plain-writer outputs from another firmware, another app build or older than 14 days. */
    suspend fun expireIecPlainWriterRoutes() {
        val saved = store().data.first()[iecPlainWriterRoutesKey] ?: return
        val live = liveIecPlainWriterEntries(
            saved,
            iecPlainWriterFingerprint(),
            tunnelStallClock(),
            tunnelStallAppVersion(),
        )
        if (live == saved) return
        store().edit { prefs ->
            if (live.isEmpty()) prefs.remove(iecPlainWriterRoutesKey) else prefs[iecPlainWriterRoutesKey] = live
        }
    }

    suspend fun clearIecPlainWriterRoutes() {
        store().edit { prefs -> prefs.remove(iecPlainWriterRoutesKey) }
    }

    suspend fun clearAudioRejection(entry: String) {
        store().edit { prefs ->
            val confirmed = prefs.typed(audioRejectionsConfirmedKey) ?: emptySet()
            if (entry in confirmed) prefs[audioRejectionsConfirmedKey] = confirmed - entry
        }
    }

    /** Clears the learned rejections once per token; the token comes from a device setting. */
    suspend fun consumeAudioRejectionReset(token: String): Boolean {
        if (token.isBlank() || token == "0" || token.length > 64) return false
        var consumed = false
        val key = stringPreferencesKey("audio_rejection_reset_token")
        store().edit { prefs ->
            if (prefs[key] != token) {
                prefs.removeLearnedAudioRejections()
                prefs[key] = token
                consumed = true
            }
        }
        return consumed
    }

    /** Lets every format the receiver was learned to refuse be tried for passthrough again. */
    suspend fun clearLearnedAudioRejections() {
        store().edit { prefs -> prefs.removeLearnedAudioRejections() }
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.removeLearnedAudioRejections() {
        remove(audioRejectionsSeenKey)
        remove(audioRejectionsConfirmedKey)
        remove(audioRefusalEvidenceKey)
        remove(iecPlainWriterRoutesKey)
    }

    suspend fun setSkipSilence(enabled: Boolean) {
        store().edit { prefs ->
            prefs[skipSilenceKey] = enabled
        }
    }

    suspend fun setAudioAmplificationDb(db: Int) {
        store().edit { prefs ->
            prefs[audioAmplificationDbKey] = db.coerceIn(
                AUDIO_AMPLIFICATION_DB_MIN,
                AUDIO_AMPLIFICATION_DB_MAX
            )
        }
    }

    suspend fun setNightMode(level: NightModeLevel) {
        store().edit { prefs ->
            val current = NightModeLevel.fromKey(prefs.typed(nightModeKey))
            val lastOn = NightModeLevel.lastOnFromKey(prefs.typed(nightModeLastOnKey))
            prefs[nightModeKey] = level.key
            prefs[nightModeLastOnKey] = rememberedNightModeLevel(current, level, lastOn).key
        }
    }

    suspend fun setNightScheduleEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[nightScheduleEnabledKey] = enabled
            clearNightOverride(prefs)
        }
    }

    suspend fun setNightScheduleLevel(level: NightModeLevel) {
        if (level == NightModeLevel.OFF) return
        store().edit { prefs ->
            prefs[nightScheduleLevelKey] = level.key
            clearNightOverride(prefs)
        }
    }

    suspend fun setNightScheduleFrom(minute: Int) {
        store().edit { prefs ->
            prefs[nightScheduleFromKey] = snapNightScheduleMinute(minute)
            clearNightOverride(prefs)
        }
    }

    suspend fun setNightScheduleUntil(minute: Int) {
        store().edit { prefs ->
            prefs[nightScheduleUntilKey] = snapNightScheduleMinute(minute)
            clearNightOverride(prefs)
        }
    }

    /** A level the viewer set by hand while the schedule was on; it holds until [untilMillis]. */
    suspend fun setNightOverride(level: NightModeLevel, untilMillis: Long) {
        store().edit { prefs ->
            prefs[nightOverrideLevelKey] = level.key
            prefs[nightOverrideUntilKey] = untilMillis
        }
    }

    private fun clearNightOverride(prefs: MutablePreferences) {
        prefs.remove(nightOverrideLevelKey)
        prefs.remove(nightOverrideUntilKey)
    }

    suspend fun setCenterMixLevelDb(db: Int) {
        store().edit { prefs ->
            prefs[centerMixLevelDbKey] = db.coerceIn(
                CENTER_MIX_LEVEL_DB_MIN,
                CENTER_MIX_LEVEL_DB_MAX
            )
        }
    }

    suspend fun setPersistAudioAmplification(
        enabled: Boolean,
        dbToPersist: Int? = null,
        centerMixDbToPersist: Int? = null
    ) {
        store().edit { prefs ->
            prefs[persistAudioAmplificationKey] = enabled
            if (enabled && dbToPersist != null) {
                prefs[audioAmplificationDbKey] = dbToPersist.coerceIn(
                    AUDIO_AMPLIFICATION_DB_MIN,
                    AUDIO_AMPLIFICATION_DB_MAX
                )
            }
            if (enabled && centerMixDbToPersist != null) {
                prefs[centerMixLevelDbKey] = centerMixDbToPersist.coerceIn(
                    CENTER_MIX_LEVEL_DB_MIN,
                    CENTER_MIX_LEVEL_DB_MAX
                )
            }
        }
    }

    suspend fun setRememberAudioDelayPerDevice(enabled: Boolean) {
        store().edit { prefs ->
            prefs[rememberAudioDelayPerDeviceKey] = enabled
        }
    }

    suspend fun setPreferredAudioLanguage(language: String) {
        store().edit { it[preferredAudioLanguageKey] = normalizeSelectableLanguageCode(language.ifBlank { AudioLanguageOption.DEVICE }) }
    }

    /** True while this profile has no player settings saved or synced in, so it is a new profile. */
    suspend fun isUntouched(): Boolean = store().data.first().asMap().isEmpty()

    /** A new viewer hears a film in its own language first, then [deviceLanguage]; a saved choice is never replaced. */
    suspend fun seedOriginalAudioFirst(deviceLanguage: String?) {
        store().edit { prefs ->
            if (prefs[preferredAudioLanguageKey] != null) return@edit
            prefs[preferredAudioLanguageKey] = AudioLanguageOption.ORIGINAL
            val second = deviceLanguage?.takeIf { it.isNotBlank() }?.let(::normalizeSecondaryAudioLanguageCode)
            if (second != null && prefs[secondaryPreferredAudioLanguageKey] == null) prefs[secondaryPreferredAudioLanguageKey] = second
        }
    }

    suspend fun setSecondaryPreferredAudioLanguage(language: String?) {
        store().edit { prefs ->
            val normalizedLanguage = language?.takeIf { it.isNotBlank() }?.let(::normalizeSecondaryAudioLanguageCode)
            if (normalizedLanguage != null) prefs[secondaryPreferredAudioLanguageKey] = normalizedLanguage
            else prefs.remove(secondaryPreferredAudioLanguageKey)
        }
    }

    suspend fun setDimHdrOverlays(enabled: Boolean) {
        store().edit { prefs ->
            if (prefs.typed(subtitleHdrStyleEnabledKey) == null) {
                prefs[subtitleHdrStyleEnabledKey] = prefs.typed(dimHdrOverlaysKey) ?: false
            }
            prefs[dimHdrOverlaysKey] = enabled
        }
    }

    suspend fun setPauseOverlayEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[pauseOverlayEnabledKey] = enabled
        }
    }

    suspend fun setOsdClockEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[osdClockEnabledKey] = enabled
        }
    }

    suspend fun setControlsHideSeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[controlsHideSecondsKey] = PlayerControlsHide.sanitize(seconds)
        }
    }

    suspend fun setStatsPanelCorner(corner: StatsPanelCorner) {
        store().edit { prefs ->
            prefs[statsPanelCornerKey] = corner.name
        }
    }

    suspend fun setSkipBarEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[skipBarEnabledKey] = enabled
        }
    }

    suspend fun setSkipIntroEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[skipIntroEnabledKey] = enabled
        }
    }

    suspend fun setChaptersEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[chaptersEnabledKey] = enabled
        }
    }

    suspend fun setSeekingMode(mode: SeekingMode) {
        store().edit { prefs ->
            prefs[seekingModeKey] = mode.name
        }
    }

    suspend fun setParentalGuideEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[parentalGuideEnabledKey] = enabled
        }
    }

    suspend fun setAutoSkipSegmentTypeEnabled(segmentType: AutoSkipSegmentType, enabled: Boolean) {
        store().edit { prefs ->
            val current = prefs.typed(autoSkipSegmentTypesKey)
                ?.mapNotNull(AutoSkipSegmentType::fromStoredValue)
                ?.toSet()
                ?: emptySet()
            val updated = if (enabled) current + segmentType else current - segmentType
            prefs[autoSkipSegmentTypesKey] = updated.map { it.storedValue }.toSet()
        }
    }

    suspend fun setLoadingOverlayEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[loadingOverlayEnabledKey] = enabled
        }
    }

    suspend fun setShowPlayerLoadingSource(enabled: Boolean) {
        store().edit { it[showPlayerLoadingSourceKey] = enabled }
    }

    suspend fun setShowPlayerLoadingStatus(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showPlayerLoadingStatusKey] = enabled
        }
    }

    suspend fun setPlaybackIssueReportsEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[playbackIssueReportsEnabledKey] = enabled
        }
    }

    suspend fun setReportRecorderEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[reportRecorderEnabledKey] = enabled
        }
    }

    suspend fun setFrameRateMatchingMode(mode: FrameRateMatchingMode) = setFrameRateMatchingMode(mode, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setFrameRateMatchingMode(mode: FrameRateMatchingMode, profileId: Int) {
        store(profileId).edit { prefs ->
            prefs[frameRateMatchingModeKey] = mode.name
            prefs[frameRateMatchingKey] = mode != FrameRateMatchingMode.OFF
        }
    }

    suspend fun setEnableBufferLogs(enabled: Boolean) {
        store().edit { prefs ->
            prefs[enableBufferLogsKey] = enabled
        }
    }

    suspend fun setResolutionMatchingEnabled(enabled: Boolean) = setResolutionMatchingEnabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setResolutionMatchingEnabled(enabled: Boolean, profileId: Int) {
        store(profileId).edit { prefs ->
            prefs[resolutionMatchingEnabledKey] = enabled
        }
    }

    suspend fun setAfrSettleDelaySeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[afrSettleDelaySecondsKey] = seconds.coerceIn(0, AFR_SETTLE_DELAY_MAX_SECONDS)
        }
    }

    suspend fun setAfrAllowSeamlessSwitch(enabled: Boolean) {
        store().edit { prefs ->
            prefs[afrAllowSeamlessSwitchKey] = enabled
        }
    }

    suspend fun setAfrAllowOtherSizes(enabled: Boolean) {
        store().edit { prefs ->
            prefs[afrAllowOtherSizesKey] = enabled
        }
    }

    suspend fun setAfrAllowLowRates(enabled: Boolean) {
        store().edit { prefs ->
            prefs[afrAllowLowRatesKey] = enabled
        }
    }

    suspend fun setFrameRateMatching(enabled: Boolean) {
        setFrameRateMatchingMode(
            if (enabled) FrameRateMatchingMode.START_STOP else FrameRateMatchingMode.OFF
        )
    }

    suspend fun setStreamAutoPlayMode(mode: StreamAutoPlayMode) {
        store().edit { prefs ->
            prefs[streamAutoPlayModeKey] = mode.name
        }
    }

    suspend fun setStreamListSort(sort: StreamListSort) {
        store().edit { prefs ->
            prefs[streamListSortKey] = sort.name
        }
    }

    suspend fun setStreamAutoPlaySource(source: StreamAutoPlaySource) {
        store().edit { prefs ->
            prefs[streamAutoPlaySourceKey] = source.name
        }
    }

    suspend fun setStreamAutoPlaySelectedAddons(addons: Set<String>) {
        store().edit { prefs ->
            prefs[streamAutoPlaySelectedAddonsKey] = addons
        }
    }

    internal suspend fun tickNewServersInAllowedSources(profileId: Int, serverLabels: Set<String>) {
        val store = store(profileId)
        val prefs = store.data.first()
        val selected = prefs[streamAutoPlaySelectedAddonsKey] ?: emptySet()
        val known = prefs[streamAutoPlayKnownServersKey]
        val result = com.nuvio.tv.core.player.AllowedSourcesServers.next(selected, known, serverLabels)
        if (result.selected == selected && result.known == known) return
        store.edit { latest ->
            val again = com.nuvio.tv.core.player.AllowedSourcesServers.next(
                selected = latest[streamAutoPlaySelectedAddonsKey] ?: emptySet(),
                known = latest[streamAutoPlayKnownServersKey],
                current = serverLabels
            )
            latest[streamAutoPlaySelectedAddonsKey] = again.selected
            again.known?.let { latest[streamAutoPlayKnownServersKey] = it }
        }
    }

    suspend fun setStreamAutoPlaySelectedPlugins(plugins: Set<String>) {
        store().edit { prefs ->
            prefs[streamAutoPlaySelectedPluginsKey] = plugins
        }
    }

    suspend fun setStreamAutoPlayRegex(regex: String) {
        store().edit { prefs ->
            prefs[streamAutoPlayRegexKey] = regex.trim()
        }
    }

    suspend fun setPostPlayRecommendationsEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[postPlayRecommendationsEnabledKey] = enabled
        }
    }

    suspend fun setPostPlayMovieThresholdPercent(percent: Int) {
        store().edit { prefs ->
            prefs[postPlayMovieThresholdPercentKey] = percent.coerceIn(
                PlayerSettings.MIN_POST_PLAY_MOVIE_THRESHOLD_PERCENT,
                PlayerSettings.MAX_POST_PLAY_MOVIE_THRESHOLD_PERCENT
            )
        }
    }

    suspend fun setStreamAutoPlayNextEpisodeEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayNextEpisodeEnabledKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayNextEpisodeFallbackEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayNextEpisodeFallbackEnabledKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayFallbackOnFailure(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayFallbackOnFailureKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayFallbackMaxSources(count: Int) {
        store().edit { prefs ->
            prefs[streamAutoPlayFallbackMaxSourcesKey] = count.coerceIn(
                PlayerSettings.MIN_SOURCE_FALLBACK_MAX_SOURCES,
                PlayerSettings.MAX_SOURCE_FALLBACK_MAX_SOURCES
            )
        }
    }

    suspend fun setStreamAutoPlayFallbackStartupTimeoutSeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[streamAutoPlayFallbackStartupTimeoutSecondsKey] = seconds.coerceIn(
                PlayerSettings.MIN_SOURCE_STARTUP_TIMEOUT_SECONDS,
                PlayerSettings.MAX_SOURCE_STARTUP_TIMEOUT_SECONDS
            )
        }
    }

    suspend fun setStreamAutoPlayPreferBingeGroupForNextEpisode(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayPreferBingeGroupForNextEpisodeKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayReuseBingeGroup(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayReuseBingeGroupKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayTimeoutSeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[streamAutoPlayTimeoutSecondsKey] = PlayerSettings.applyLegacyTimeoutSentinelMigration(seconds)
        }
    }

    suspend fun setAddonStreamTimeoutSeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[addonStreamTimeoutSecondsKey] = PlayerSettings.sanitizeAddonStreamTimeout(seconds)
        }
    }

    suspend fun setPluginSearchTimeoutSeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[pluginSearchTimeoutSecondsKey] = PlayerSettings.sanitizePluginSearchTimeout(seconds)
        }
    }

    suspend fun setSpeculativeStreamSearchEnabled(enabled: Boolean) {
        val pid = profileManager.activeProfileId.value
        if (!enabled) com.nuvio.tv.core.stream.StreamPrefetchCache.updatePolicy(pid, false)
        store(pid).edit { it[speculativeStreamSearchEnabledKey] = enabled }
    }

    suspend fun setShowSourceLineBadges(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showSourceLineBadgesKey] = enabled
        }
    }

    suspend fun setShowSourceLineReleaseGroup(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showSourceLineReleaseGroupKey] = enabled
        }
    }

    suspend fun setStreamAutoPlayEagerReadyEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamAutoPlayEagerReadyEnabledKey] = enabled
        }
    }

    suspend fun setPreloadNextEpisodeSources(enabled: Boolean) {
        store().edit { prefs ->
            prefs[preloadNextEpisodeSourcesKey] = enabled
        }
    }

    suspend fun setStillWatchingEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[stillWatchingEnabledKey] = enabled
        }
    }

    suspend fun setStillWatchingEpisodeThreshold(threshold: Int) {
        store().edit { prefs ->
            prefs[stillWatchingEpisodeThresholdKey] = threshold.coerceIn(
                PlayerSettings.MIN_STILL_WATCHING_EPISODE_THRESHOLD,
                PlayerSettings.MAX_STILL_WATCHING_EPISODE_THRESHOLD
            )
        }
    }

    suspend fun setNextEpisodeThresholdMode(mode: NextEpisodeThresholdMode) {
        store().edit { prefs ->
            prefs[nextEpisodeThresholdModeKey] = mode.name
        }
    }

    suspend fun setNextEpisodeThresholdPercent(percent: Float) {
        store().edit { prefs ->
            prefs[nextEpisodeThresholdPercentKey] = normalizeHalfStep(
                value = percent,
                min = 97f,
                max = 100f
            )
        }
    }

    suspend fun setNextEpisodeThresholdMinutesBeforeEnd(minutes: Float) {
        store().edit { prefs ->
            prefs[nextEpisodeThresholdMinutesBeforeEndKey] = normalizeHalfStep(
                value = minutes,
                min = 0f,
                max = 3.5f
            )
        }
    }

    private fun normalizeHalfStep(value: Float, min: Float, max: Float): Float {
        return (value.coerceIn(min, max) * 2f).roundToInt() / 2f
    }

    suspend fun setStreamReuseLastLinkEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[streamReuseLastLinkEnabledKey] = enabled
        }
    }

    suspend fun setStreamReuseLastLinkCacheHours(hours: Int) {
        store().edit { prefs ->
            prefs[streamReuseLastLinkCacheHoursKey] = hours.coerceIn(1, 168)
        }
    }

    suspend fun setExternalPlayerForwardSubtitles(enabled: Boolean) {
        store().edit { prefs ->
            prefs[externalPlayerForwardSubtitlesKey] = enabled
        }
    }

    suspend fun setExternalPlayerSendSkipSegments(enabled: Boolean) {
        store().edit { prefs ->
            prefs[externalPlayerSendSkipSegmentsKey] = enabled
        }
    }

    suspend fun setAddonSubtitlesEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[addonSubtitlesEnabledKey] = enabled
        }
    }

    suspend fun setSubtitleOrganizationMode(mode: SubtitleOrganizationMode) {
        store().edit { prefs ->
            prefs[subtitleOrganizationModeKey] = mode.name
        }
    }
    suspend fun setResizeMode(mode: Int) {
        store().edit { prefs ->
            prefs[resizeModeKey] = mode.coerceIn(0, 4)
        }
    }

    private fun parseSubtitleOrganizationMode(value: String?): SubtitleOrganizationMode {
        return when (value) { "BY_LANGUAGE" -> SubtitleOrganizationMode.BY_LANGUAGE; "BY_ADDON" -> SubtitleOrganizationMode.BY_ADDON; else -> SubtitleOrganizationMode.NONE }
    }
    private fun parseMpvHardwareDecodeMode(value: String?): MpvHardwareDecodeMode {
        return when (value) { "HARDWARE_COPY" -> MpvHardwareDecodeMode.HARDWARE_COPY; "HARDWARE_DIRECT" -> MpvHardwareDecodeMode.HARDWARE_DIRECT; "DISABLED" -> MpvHardwareDecodeMode.DISABLED; "LEGACY_DIRECT_COPY" -> MpvHardwareDecodeMode.LEGACY_DIRECT_COPY; else -> MpvHardwareDecodeMode.AUTO_SAFE }
    }

    /**
     * The preferred subtitle language as stored, except that an off saved by the player in earlier versions
     * counts as the language it kept aside. Turning subtitles off in the player no longer changes this setting.
     */
    private fun storedSubtitlePreferredLanguage(prefs: androidx.datastore.preferences.core.Preferences): String? {
        val stored = prefs.typed(subtitlePreferredLanguageKey)
        if (stored?.let(::normalizeSelectableLanguageCode) != "none") return stored
        return prefs.typed(subtitlePreferredLanguageBeforeOffKey)
            ?.takeIf { it.isNotBlank() }
            ?.let(::normalizeSelectableLanguageCode)
            ?.takeUnless { it == "none" }
            ?: stored
    }

    private fun normalizeSelectableLanguageCode(language: String): String {
        val code = language.trim().lowercase()
        return when (code) {
            "pt-br", "pt_br", "br", "pob" -> "pt-br"
            "pt-pt", "pt_pt", "por" -> "pt"
            "forced", "force", "forc" -> SUBTITLE_LANGUAGE_FORCED
            "iw", "heb", "hbo" -> "he"
            "zh-cn", "zh_cn" -> "zh-CN"
            "zh-tw", "zh_tw" -> "zh-TW"
            "en-au", "en_au" -> "en-AU"
            "en-ca", "en_ca" -> "en-CA"
            "en-gb", "en_gb" -> "en-GB"
            else -> code
        }
    }

    private fun normalizeSecondaryAudioLanguageCode(language: String): String? {
        val normalized = normalizeSelectableLanguageCode(language)
        return when (normalized) {
            AudioLanguageOption.DEFAULT,
            AudioLanguageOption.DEVICE,
            SUBTITLE_LANGUAGE_FORCED -> null
            else -> normalized
        }
    }

    private data class ResolvedSubtitlePreferredLanguage(
        val languageCode: String,
        val isSystemDefault: Boolean
    )

    private fun resolveDeviceSubtitleLanguage(): String {
        val locale = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                android.content.res.Resources.getSystem().configuration.locales[0]
            } else {
                @Suppress("DEPRECATION")
                android.content.res.Resources.getSystem().configuration.locale
            }
        }.getOrNull()
        
        val rawLanguage = locale?.language.orEmpty()
        val legacyMapped = when (rawLanguage) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> rawLanguage
        }
        val country = locale?.country.orEmpty()

        if (country.isNotBlank()) {
            val regionSpecific = normalizeSelectableLanguageCode("$legacyMapped-$country")
            if (AVAILABLE_SUBTITLE_LANGUAGES.any { it.code == regionSpecific }) {
                return regionSpecific
            }
        }

        val candidate = normalizeSelectableLanguageCode(legacyMapped)
        val isSupported = candidate.isNotBlank() && AVAILABLE_SUBTITLE_LANGUAGES.any { it.code == candidate }
        return if (isSupported) candidate else "en"
    }

    private fun resolveSubtitlePreferredLanguage(
        preferredLanguage: String?,
        secondaryLanguage: String?
    ): ResolvedSubtitlePreferredLanguage {
        val preferred = preferredLanguage?.let(::normalizeSelectableLanguageCode)
            // No saved preference: the device language. With the forced-subtitles rule on by default for
            // this case, subtitles then appear by themselves only when the audio is in another language.
            ?: return ResolvedSubtitlePreferredLanguage(resolveDeviceSubtitleLanguage(), isSystemDefault = true)
        if (preferred == SubtitleLanguageOption.DEVICE) {
            return ResolvedSubtitlePreferredLanguage(resolveDeviceSubtitleLanguage(), isSystemDefault = true)
        }
        if (preferred != SUBTITLE_LANGUAGE_FORCED) {
            return ResolvedSubtitlePreferredLanguage(preferred, isSystemDefault = false)
        }

        val migratedFromForced = secondaryLanguage
            ?.let(::normalizeSelectableLanguageCode)
            ?.takeUnless { it == SUBTITLE_LANGUAGE_FORCED || it == "none" }
        return if (migratedFromForced != null) {
            ResolvedSubtitlePreferredLanguage(migratedFromForced, isSystemDefault = false)
        } else {
            ResolvedSubtitlePreferredLanguage(resolveDeviceSubtitleLanguage(), isSystemDefault = true)
        }
    }

    suspend fun setMpvHardwareDecodeMode(mode: MpvHardwareDecodeMode) {
        store().edit { prefs ->
            prefs[mpvHardwareDecodeModeKey] = mode.name
        }
    }

    suspend fun setMpvDirectDecodeMode(mode: MpvDirectDecodeMode) {
        store().edit { prefs ->
            prefs[mpvDirectDecodeModeKey] = mode.name
        }
    }

    suspend fun setMpvHi10pGnextSoftwareFallbackEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[mpvHi10pGnextSoftwareFallbackEnabledKey] = enabled
        }
    }

    /**
     * Set whether to use libass for ASS/SSA subtitle rendering
     */
    suspend fun setUseLibass(enabled: Boolean) {
        store().edit { prefs ->
            prefs[useLibassKey] = enabled
        }
    }

    /**
     * Set the libass render type
     */
    suspend fun setLibassRenderType(renderType: LibassRenderType) {
        store().edit { prefs ->
            prefs[libassRenderTypeKey] = renderType.name
        }
    }

    /**
     * Set the libass subtitle render scale (resolution reduction for performance).
     */
    suspend fun setLibassRenderScale(scale: LibassRenderScale) {
        store().edit { prefs ->
            prefs[libassRenderScaleKey] = scale.name
        }
    }

    /**
     * Set the libass subtitle render mode (video effect vs overlay).
     */
    suspend fun setLibassRenderMode(mode: LibassRenderMode) {
        store().edit { prefs ->
            prefs[libassRenderModeKey] = mode.name
        }
    }

    // Dolby Vision setters (libdovi conversion)
    suspend fun setDv5ToDv81Enabled(enabled: Boolean) = setDv5ToDv81Enabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setDv5ToDv81Enabled(enabled: Boolean, profileId: Int) { store(profileId).edit { it[dv5ToDv81EnabledKey] = enabled } }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun setDvOutputBoxHdr10(enabled: Boolean) { store(profileManager.activeProfileId.value).edit { it[dvOutputBoxHdr10Key] = enabled } }
    suspend fun setDv7HandlingMode(mode: Dv7HandlingMode) = setDv7HandlingMode(mode, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setDv7HandlingMode(mode: Dv7HandlingMode, profileId: Int) { store(profileId).edit { it[dv7HandlingModeKey] = mode.name } }
    suspend fun setDeniedCodecHandling(handling: DeniedCodecHandling) {
        store().edit { prefs ->
            pinSurroundFormatMode(prefs)
            prefs[deniedCodecHandlingKey] = handling.name
        }
    }
    suspend fun setDv7LibdoviModeOverride(mode: Int) { store().edit { it[dv7LibdoviModeOverrideKey] = mode.coerceIn(-1, 4) } }
    suspend fun setStripHdr10PlusSei(enabled: Boolean) = setStripHdr10PlusSei(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setStripHdr10PlusSei(enabled: Boolean, profileId: Int) { store(profileId).edit { it[stripHdr10PlusSeiKey] = enabled } }
    suspend fun setInjectHdr10MetadataOnStrip(enabled: Boolean) { store().edit { it[injectHdr10MetadataOnStripKey] = enabled } }

    /** The selectable subtitle language for a track or addon language code, or null when it is not one. */
    fun selectableSubtitleLanguage(language: String?): String? {
        if (language.isNullOrBlank()) return null
        val code = normalizeSelectableLanguageCode(language)
        if (code == "none" || code == SUBTITLE_LANGUAGE_FORCED || code == SubtitleLanguageOption.DEVICE) return null
        return AVAILABLE_SUBTITLE_LANGUAGES.firstOrNull { it.code.equals(code, ignoreCase = true) }?.code
            ?: AVAILABLE_SUBTITLE_LANGUAGES
                .firstOrNull { it.code.equals(code.substringBefore('-'), ignoreCase = true) }?.code
    }

    /**
     * A subtitle language picked in the player becomes the profile's preferred subtitle language. The
     * forced-subtitles rule in force is stored with it, so storing a language does not change that rule. A
     * language that is already one of the three preferred ones leaves them as they are, any other goes first
     * and moves the three down one place. A language an earlier version kept aside when subtitles were turned
     * off in the player comes back first.
     */
    suspend fun rememberPlayerSubtitleChoice(language: String) {
        store().edit { prefs ->
            if (prefs.typed(subtitleUseForcedSubtitlesKey) == null) {
                prefs[subtitleUseForcedSubtitlesKey] = prefs.typed(subtitlePreferredLanguageKey) == null
            }
            val current = prefs.typed(subtitlePreferredLanguageKey)?.let(::normalizeSelectableLanguageCode)
            val chosen = normalizeSelectableLanguageCode(language)
            val restoring = current == "none"
            val base = if (restoring) {
                prefs.typed(subtitlePreferredLanguageBeforeOffKey)?.let(::normalizeSelectableLanguageCode)
                    ?.takeUnless { it == "none" }
            } else {
                current ?: SubtitleLanguageOption.DEVICE
            }
            prefs.remove(subtitlePreferredLanguageBeforeOffKey)
            val secondary = prefs.typed(subtitleSecondaryLanguageKey)?.let(::normalizeSelectableLanguageCode)
            val tertiary = prefs.typed(subtitleTertiaryLanguageKey)?.let(::normalizeSelectableLanguageCode)
            val ranking = subtitleLanguagesAfterPlayerChoice(
                first = base?.let { resolveSubtitlePreferredLanguage(it, secondary).languageCode },
                second = secondary,
                third = tertiary,
                chosen = chosen
            )
            when {
                ranking != null -> {
                    if (listOf(base, secondary, tertiary).any { it == SUBTITLE_LANGUAGE_FORCED }) {
                        prefs[subtitleUseForcedSubtitlesKey] = true
                    }
                    prefs[subtitlePreferredLanguageKey] = ranking.first
                    ranking.second?.let { prefs[subtitleSecondaryLanguageKey] = it }
                        ?: prefs.remove(subtitleSecondaryLanguageKey)
                    ranking.third?.let { prefs[subtitleTertiaryLanguageKey] = it }
                        ?: prefs.remove(subtitleTertiaryLanguageKey)
                }
                restoring && base != null -> prefs[subtitlePreferredLanguageKey] = base
            }
        }
    }

    // Subtitle styles
    suspend fun setSubtitlePreferredLanguage(language: String) {
        store().edit { prefs ->
            prefs[subtitlePreferredLanguageKey] = normalizeSelectableLanguageCode(language.ifBlank { SubtitleLanguageOption.DEVICE })
            prefs.remove(subtitlePreferredLanguageBeforeOffKey)
            clearShowOnlyPreferredWithoutLanguage(prefs)
        }
    }
    suspend fun setSubtitleSecondaryLanguage(language: String?) {
        store().edit { prefs ->
            val normalizedLanguage = language?.takeIf { it.isNotBlank() }?.let(::normalizeSelectableLanguageCode)
            if (normalizedLanguage != null) prefs[subtitleSecondaryLanguageKey] = normalizedLanguage
            else prefs.remove(subtitleSecondaryLanguageKey)
            clearShowOnlyPreferredWithoutLanguage(prefs)
        }
    }

    private fun clearShowOnlyPreferredWithoutLanguage(prefs: MutablePreferences) {
        if (!isSubtitleLanguageChoice(prefs[subtitlePreferredLanguageKey] ?: SubtitleLanguageOption.DEVICE) &&
            !isSubtitleLanguageChoice(prefs[subtitleSecondaryLanguageKey])
        ) {
            prefs[subtitleShowOnlyPreferredLanguagesKey] = false
        }
    }
    suspend fun setSubtitleTertiaryLanguage(language: String?) {
        store().edit { prefs ->
            val normalizedLanguage = language?.takeIf { it.isNotBlank() }?.let(::normalizeSelectableLanguageCode)
            if (normalizedLanguage != null) prefs[subtitleTertiaryLanguageKey] = normalizedLanguage
            else prefs.remove(subtitleTertiaryLanguageKey)
        }
    }
    suspend fun setSubtitleBitmapSize(size: Int) { store().edit { it[subtitleBitmapSizeKey] = size.coerceIn(50, 200) } }
    suspend fun setSubtitleAssSize(size: Int) { store().edit { it[subtitleAssSizeKey] = size.coerceIn(50, 200) } }
    suspend fun setSubtitleSize(size: Int) { store().edit { it[subtitleSizeKey] = size.coerceIn(50, 200) } }
    suspend fun setSubtitleVerticalOffset(offset: Int) { store().edit { it[subtitleVerticalOffsetKey] = offset.coerceIn(-20, 50) } }
    suspend fun setSubtitleBold(bold: Boolean) { store().edit { it[subtitleBoldKey] = bold } }
    suspend fun setSubtitleTextColor(color: Int) { store().edit { it[subtitleTextColorKey] = color } }
    suspend fun setSubtitleBackgroundColor(color: Int) { store().edit { it[subtitleBackgroundColorKey] = color } }
    suspend fun setSubtitleFont(font: SubtitleFont?) {
        store().edit { prefs ->
            if (font == null) prefs.remove(subtitleFontKey) else prefs[subtitleFontKey] = font.name
            prefs.remove(subtitleImportedFontKey)
        }
    }
    suspend fun setSubtitleImportedFont(id: String) {
        if (!ImportedSubtitleFonts.isImportedId(id)) return
        store().edit { it[subtitleImportedFontKey] = id }
    }
    suspend fun forgetSubtitleImportedFont(id: String) {
        store().edit { prefs -> if (prefs.typed(subtitleImportedFontKey) == id) prefs.remove(subtitleImportedFontKey) }
    }
    suspend fun setSubtitleShadowSize(size: Int) {
        store().edit { it[subtitleShadowSizeKey] = normalizeSubtitleShadowSize(size) }
    }
    suspend fun setSubtitleOutlineSize(size: SubtitleOutlineSize) {
        store().edit { prefs -> writeSubtitleEdges(prefs, size, currentSubtitleShadow(prefs)) }
    }
    suspend fun setSubtitleShadowEnabled(enabled: Boolean) {
        store().edit { prefs -> writeSubtitleEdges(prefs, currentSubtitleOutline(prefs), enabled) }
    }
    suspend fun setSubtitleShadowOpacity(opacity: Int) {
        store().edit { it[subtitleShadowOpacityKey] = normalizeSubtitleShadowOpacity(opacity) }
    }
    private fun currentSubtitleOutline(prefs: androidx.datastore.preferences.core.Preferences): SubtitleOutlineSize =
        parseSubtitleOutlineSize(prefs.typed(subtitleOutlineSizeKey))
            ?: legacySubtitleEdgeStyle(prefs.typed(subtitleEdgeStyleKey), prefs.typed(subtitleOutlineEnabledKey)).toOutlineSize()
    private fun currentSubtitleShadow(prefs: androidx.datastore.preferences.core.Preferences): Boolean =
        prefs.typed(subtitleShadowEnabledKey)
            ?: legacySubtitleEdgeStyle(prefs.typed(subtitleEdgeStyleKey), prefs.typed(subtitleOutlineEnabledKey)).hasShadow()
    private fun writeSubtitleEdges(prefs: MutablePreferences, outline: SubtitleOutlineSize, shadow: Boolean) {
        prefs[subtitleOutlineSizeKey] = outline.name
        prefs[subtitleShadowEnabledKey] = shadow
        // Older builds and profile readers only know the single edge choice.
        val legacy = legacySubtitleEdgeStyle(outline, shadow)
        prefs[subtitleEdgeStyleKey] = legacy.name
        prefs[subtitleOutlineEnabledKey] = legacy == SubtitleEdgeStyle.OUTLINE
    }
    suspend fun resetSubtitleAppearance() {
        val defaults = SubtitleStyleSettings()
        store().edit { prefs ->
            prefs.remove(subtitleFontKey)
            prefs.remove(subtitleImportedFontKey)
            prefs[subtitleShadowSizeKey] = DEFAULT_SUBTITLE_SHADOW_SIZE
            writeSubtitleEdges(prefs, DEFAULT_SUBTITLE_EDGE_STYLE.toOutlineSize(), DEFAULT_SUBTITLE_EDGE_STYLE.hasShadow())
            prefs[subtitleShadowOpacityKey] = DEFAULT_SUBTITLE_SHADOW_OPACITY
            prefs[subtitleSizeKey] = defaults.size
            prefs[subtitleBitmapSizeKey] = defaults.bitmapSize
            prefs[subtitleAssSizeKey] = defaults.assSize
            prefs[subtitleTextColorKey] = defaults.textColor
            prefs[subtitleBoldKey] = defaults.bold
            prefs[subtitleOutlineColorKey] = defaults.outlineColor
            prefs[subtitleOutlineWidthKey] = defaults.outlineWidth
            prefs[subtitleVerticalOffsetKey] = defaults.verticalOffset
            prefs[subtitleBackgroundColorKey] = defaults.backgroundColor
            prefs.remove(subtitleHdrTextColorKey)
            prefs.remove(subtitleHdrBrightnessKey)
        }
    }
    suspend fun setSubtitleOutlineColor(color: Int) { store().edit { it[subtitleOutlineColorKey] = color } }
    suspend fun setSubtitleOutlineWidth(width: Int) { store().edit { it[subtitleOutlineWidthKey] = width.coerceIn(1, 5) } }
    suspend fun setSubtitleHdrStyleEnabled(enabled: Boolean) { store().edit { it[subtitleHdrStyleEnabledKey] = enabled } }
    suspend fun setSubtitleHdrTextColor(color: Int) { store().edit { it[subtitleHdrTextColorKey] = color } }
    suspend fun setSubtitleHdrDimPlayerControls(enabled: Boolean) {
        store().edit { it[subtitleHdrDimPlayerControlsKey] = enabled }
    }
    suspend fun setSubtitleHdrBrightness(brightness: Int) {
        store().edit {
            it[subtitleHdrBrightnessKey] = brightness.coerceIn(
                SubtitleStyleSettings.HDR_BRIGHTNESS_MIN,
                SubtitleStyleSettings.HDR_BRIGHTNESS_MAX
            )
        }
    }

    suspend fun setUseForcedSubtitles(enabled: Boolean) {
        store().edit { prefs ->
            prefs[subtitleUseForcedSubtitlesKey] = enabled
        }
    }

    suspend fun setPreferAddonSubtitles(enabled: Boolean) {
        store().edit { prefs ->
            prefs[subtitlePreferAddonKey] = enabled
        }
    }

    suspend fun setSubtitleShowOnlyPreferredLanguages(enabled: Boolean) {
        store().edit { prefs ->
            prefs[subtitleShowOnlyPreferredLanguagesKey] = enabled &&
                (isSubtitleLanguageChoice(prefs[subtitlePreferredLanguageKey] ?: SubtitleLanguageOption.DEVICE) ||
                    isSubtitleLanguageChoice(prefs[subtitleSecondaryLanguageKey]))
        }
    }

    suspend fun setPreferSdhSubtitles(enabled: Boolean) {
        store().edit { prefs ->
            prefs[subtitlePreferSdhKey] = enabled
        }
    }

    suspend fun setSubtitleStripSdh(enabled: Boolean) {
        store().edit { prefs ->
            prefs[subtitleStripSdhKey] = enabled
        }
    }

    // Buffer settings functions

    suspend fun setBufferAheadMs(ms: Int) = setBufferAheadMs(ms, profileManager.activeProfileId.value)

    /** Min and Max both take the value, so synced profiles and older builds see the same buffer. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferAheadMs(ms: Int, profileId: Int) {
        store(profileId).edit { prefs ->
            val value = ms.coerceIn(BufferAhead.MIN_MS, BufferAhead.limitMs(isNativeMemoryActive(prefs)))
            prefs[minBufferMsKey] = value
            prefs[maxBufferMsKey] = value
        }
    }

    suspend fun setBufferMinBufferMs(ms: Int) = setBufferMinBufferMs(ms, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferMinBufferMs(ms: Int, profileId: Int) {
        store(profileId).edit { prefs ->
            val isNativeMemory = isNativeMemoryActive(prefs)
            val maxLimit = if (isNativeMemory) 1_200_000 else 120_000
            val newMin = ms.coerceIn(5_000, maxLimit)
            prefs[minBufferMsKey] = newMin
            val currentMax = prefs.typed(maxBufferMsKey) ?: BufferSettings.DEFAULT_MAX_BUFFER_MS
            if (currentMax < newMin) prefs[maxBufferMsKey] = newMin
        }
    }
    suspend fun setBufferMaxBufferMs(ms: Int) = setBufferMaxBufferMs(ms, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferMaxBufferMs(ms: Int, profileId: Int) {
        store(profileId).edit { prefs ->
            val isNativeMemory = isNativeMemoryActive(prefs)
            val maxLimit = if (isNativeMemory) 1_200_000 else 120_000
            val currentMin = prefs.typed(minBufferMsKey) ?: BufferSettings.DEFAULT_MIN_BUFFER_MS
            prefs[maxBufferMsKey] = ms.coerceIn(currentMin, maxLimit)
        }
    }
    suspend fun setBufferForPlaybackMs(ms: Int) = setBufferForPlaybackMs(ms, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferForPlaybackMs(ms: Int, profileId: Int) { store(profileId).edit { it[bufferForPlaybackMsKey] = ms.coerceIn(1_000, 30_000) } }
    suspend fun setBufferForPlaybackAfterRebufferMs(ms: Int) = setBufferForPlaybackAfterRebufferMs(ms, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferForPlaybackAfterRebufferMs(ms: Int, profileId: Int) { store(profileId).edit { it[bufferForPlaybackAfterRebufferMsKey] = ms.coerceIn(1_000, 60_000) } }
    suspend fun setBufferTargetSizeMb(mb: Int) = setBufferTargetSizeMb(mb, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferTargetSizeMb(mb: Int, profileId: Int) { store(profileId).edit { it[targetBufferSizeMbKey] = mb.coerceAtLeast(0) } }
    suspend fun setBufferBackBufferDurationMs(ms: Int) = setBufferBackBufferDurationMs(ms, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferBackBufferDurationMs(ms: Int, profileId: Int) {
        store(profileId).edit { prefs ->
            val isNativeMemory = isNativeMemoryActive(prefs)
            val maxLimit = if (isNativeMemory) 240_000 else 120_000
            prefs[backBufferDurationMsKey] = ms.coerceIn(0, maxLimit)
        }
    }
    suspend fun setBufferRetainBackBufferFromKeyframe(retain: Boolean) { store().edit { it[retainBackBufferFromKeyframeKey] = retain } }

    suspend fun resetBufferSettingsToDefaults() {
        store().edit { prefs ->
            // Native exo installs its own buffer profile when it is turned on, so resetting to the
            // exo custom values here would leave the mode running on settings it never chose.
            val nativeEnabled = prefs.typed(nuvioPerformanceModeEnabledKey) ?: false
            prefs[minBufferMsKey] = BufferSettings.DEFAULT_MIN_BUFFER_MS
            prefs[maxBufferMsKey] = BufferSettings.DEFAULT_MAX_BUFFER_MS
            prefs[bufferForPlaybackMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_MS
            prefs[bufferForPlaybackAfterRebufferMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            // The app sizes the buffer again; a Target buffer size set earlier stays for when Managed is turned off.
            prefs[backBufferDurationMsKey] = if (nativeEnabled) {
                NuvioExoPlayerPerformanceHelper.DEFAULT_NUVIO_BACK_BUFFER_MS
            } else {
                BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS
            }
            prefs[allowLargeTargetBufferKey] = false
            capTargetToStandardRange(prefs)
            prefs[bufferBudgetManagedKey] = true
            prefs[retainBackBufferFromKeyframeKey] = false
            // VOD cache is grouped with the playback buffer section in the UI
            // (both extend seek-back smoothness), so reset its values here too.
            prefs[vodCacheEnabledKey] = PlayerSettings.DEFAULT_VOD_CACHE_ENABLED
            prefs[vodCacheSizeModeKey] = PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MODE.name
            prefs[vodCacheSizeMbKey] = PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MB
        }
    }

    suspend fun resetNetworkSettingsToDefaults() {
        store().edit { prefs ->
            prefs[useParallelConnectionsKey] = PlayerSettings.DEFAULT_USE_PARALLEL_CONNECTIONS
            prefs.remove(parallelConnectionCountKey)
            prefs[parallelChunkSizeKbKey] = PlayerSettings.DEFAULT_PARALLEL_CHUNK_SIZE_KB
            prefs.remove(parallelChunkSizeMbKey)
            prefs[enableHttp2Key] = PlayerSettings.DEFAULT_ENABLE_HTTP2
        }
    }

    suspend fun setVodCacheEnabled(enabled: Boolean) = setVodCacheEnabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setVodCacheEnabled(enabled: Boolean, profileId: Int) { store(profileId).edit { it[vodCacheEnabledKey] = enabled } }
    suspend fun setVodCacheSizeMode(mode: VodCacheSizeMode) = setVodCacheSizeMode(mode, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setVodCacheSizeMode(mode: VodCacheSizeMode, profileId: Int) { store(profileId).edit { it[vodCacheSizeModeKey] = mode.name } }
    suspend fun setVodCacheSizeMb(mb: Int) { store().edit { it[vodCacheSizeMbKey] = mb.coerceIn(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, PlayerSettings.MAX_VOD_CACHE_SIZE_MB) } }
    suspend fun setUseParallelConnections(enabled: Boolean) = setUseParallelConnections(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setUseParallelConnections(enabled: Boolean, profileId: Int) { store(profileId).edit { it[useParallelConnectionsKey] = enabled } }
    suspend fun setBufferEngineEnabled(enabled: Boolean) = setBufferEngineEnabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferEngineEnabled(enabled: Boolean, profileId: Int) {
        store(profileId).edit { it[bufferEngineEnabledKey] = enabled }
    }

    suspend fun setParallelNetworkEnabled(enabled: Boolean) = setParallelNetworkEnabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setParallelNetworkEnabled(enabled: Boolean, profileId: Int) {
        store(profileId).edit { it[parallelNetworkEnabledKey] = enabled }
    }

    suspend fun setAutoSpeedupEnabled(enabled: Boolean) {
        store().edit { it[autoSpeedupEnabledKey] = enabled }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun setAllowLargeTargetBuffer(enabled: Boolean) = setAllowLargeTargetBuffer(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setAllowLargeTargetBuffer(enabled: Boolean, profileId: Int) {
        store(profileId).edit { prefs ->
            prefs[allowLargeTargetBufferKey] = enabled
            if (!enabled) capTargetToStandardRange(prefs)
        }
    }

    /** Without "Allow larger target buffer" a stored Target buffer size above the box's limit comes down to it. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun capTargetToStandardRange(prefs: androidx.datastore.preferences.core.MutablePreferences) {
        val isNativeMemory = isNativeMemoryActive(prefs)
        val safeLimitMb = if (isNativeMemory) {
            NuvioExoPlayerPerformanceHelper.getSafeNativeMemoryLimitMb(context)
        } else {
            val parallelNetworkEnabled = prefs.typed(parallelNetworkEnabledKey) ?: false
            val useParallelConnections = prefs.typed(useParallelConnectionsKey) ?: false
            val connectionCount = prefs.typed(parallelConnectionCountKey) ?: 2
            val chunkSizeKb = prefs.typed(parallelChunkSizeKbKey) ?: ((prefs.typed(parallelChunkSizeMbKey) ?: 16) * 1024)
            val chunkSizeMb = Math.ceil(chunkSizeKb / 1024.0).toInt()
            val parallelOverheadMb = if (parallelNetworkEnabled && useParallelConnections) {
                MemoryBudget.parallelOverheadMb(connectionCount, chunkSizeMb)
            } else {
                0
            }
            MemoryBudget.maxBufferMb(parallelOverheadMb)
        }
        val currentSize = prefs.typed(targetBufferSizeMbKey) ?: BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB
        if (currentSize > safeLimitMb) {
            prefs[targetBufferSizeMbKey] = safeLimitMb
        }
    }
    suspend fun setBufferBudgetManaged(enabled: Boolean) = setBufferBudgetManaged(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setBufferBudgetManaged(enabled: Boolean, profileId: Int) {
        store(profileId).edit { it[bufferBudgetManagedKey] = enabled }
    }
    suspend fun setLastPlaybackDiagnostics(diagnostics: LastPlaybackDiagnostics) {
        if (com.nuvio.tv.core.formatcheck.FormatCheckSession.active) return
        diagnosticsStore().edit { it[lastPlaybackDiagnosticsKey] = diagnostics.toJson() }
    }
    suspend fun setParallelConnectionCount(count: Int) = setParallelConnectionCount(count, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setParallelConnectionCount(count: Int, profileId: Int) {
        store(profileId).edit { prefs ->
            prefs[parallelConnectionCountKey] = count.coerceIn(
                PlayerSettings.MIN_PARALLEL_CONNECTION_COUNT,
                PlayerSettings.maxParallelConnectionCount(isNativeMemoryActive(prefs))
            )
        }
    }
    suspend fun setParallelChunkSizeKb(kb: Int) = setParallelChunkSizeKb(kb, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setParallelChunkSizeKb(kb: Int, profileId: Int) { store(profileId).edit { prefs -> prefs[parallelChunkSizeKbKey] = kb.coerceIn(PlayerSettings.MIN_PARALLEL_CHUNK_SIZE_KB, PlayerSettings.MAX_PARALLEL_CHUNK_SIZE_KB); prefs.remove(parallelChunkSizeMbKey) } }

    suspend fun updateMemorySettings(
        targetBufferSizeMb: Int? = null,
        useParallelConnections: Boolean? = null,
        parallelConnectionCount: Int? = null,
        parallelChunkSizeKb: Int? = null
    ) {
        store().edit { prefs ->
            targetBufferSizeMb?.let { prefs[targetBufferSizeMbKey] = it.coerceAtLeast(0) }
            useParallelConnections?.let { prefs[useParallelConnectionsKey] = it }
            parallelConnectionCount?.let {
                prefs[parallelConnectionCountKey] = it.coerceIn(
                    PlayerSettings.MIN_PARALLEL_CONNECTION_COUNT,
                    PlayerSettings.maxParallelConnectionCount(isNativeMemoryActive(prefs))
                )
            }
            parallelChunkSizeKb?.let {
                prefs[parallelChunkSizeKbKey] = it.coerceIn(PlayerSettings.MIN_PARALLEL_CHUNK_SIZE_KB, PlayerSettings.MAX_PARALLEL_CHUNK_SIZE_KB)
                prefs.remove(parallelChunkSizeMbKey)
            }
        }
    }

    // Nuvio ExoPlayer Performance Mode

    val nuvioPerformanceModeEnabled: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { prefs ->
            (prefs.typed(nuvioPerformanceModeEnabledKey) ?: PlayerSettings.DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED) &&
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
        }
    }

    /** Per-profile JSON snapshot captured by the Device Assessment apply step. */
    val assessmentRevertSnapshot: Flow<String?> = profileManager.activeProfileId.flatMapLatest { pid ->
        assessmentRevertSnapshotForProfile(pid)
    }

    internal fun assessmentRevertSnapshotForProfile(profileId: Int): Flow<String?> =
        store(profileId).data.map { prefs -> prefs.typed(assessmentRevertSnapshotKey) }

    suspend fun setAssessmentRevertSnapshot(json: String?) = setAssessmentRevertSnapshot(json, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setAssessmentRevertSnapshot(json: String?, profileId: Int) {
        store(profileId).edit { prefs ->
            if (json == null) prefs.remove(assessmentRevertSnapshotKey)
            else prefs[assessmentRevertSnapshotKey] = json
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun setNuvioPerformanceModeEnabled(enabled: Boolean) = setNuvioPerformanceModeEnabled(enabled, profileManager.activeProfileId.value)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun setNuvioPerformanceModeEnabled(enabled: Boolean, profileId: Int) {
        val actualEnabled = enabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
        store(profileId).edit { prefs ->
            prefs[nuvioPerformanceModeEnabledKey] = actualEnabled
            if (actualEnabled) {
                val presetConnections = BufferSizing.defaultConnectionCount(
                    NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context),
                    nativeMemory = true,
                    fallback = PlayerSettings.DEFAULT_PARALLEL_CONNECTION_COUNT
                )
                prefs[minBufferMsKey] = 200_000
                prefs[maxBufferMsKey] = 280_000
                prefs[bufferForPlaybackMsKey] = 1_500
                prefs[bufferForPlaybackAfterRebufferMsKey] = 1_500
                prefs[backBufferDurationMsKey] = 12_000
                prefs[useParallelConnectionsKey] = true
                prefs[parallelConnectionCountKey] = presetConnections
                prefs[parallelChunkSizeKbKey] = 16 * 1024
                prefs.remove(parallelChunkSizeMbKey)
                // The app sizes the buffer from free memory; a size the user set stays for when Managed is turned off.
                prefs[allowLargeTargetBufferKey] = false
                capTargetToStandardRange(prefs)
                prefs[bufferBudgetManagedKey] = true
            } else {
                prefs[minBufferMsKey] = BufferSettings.DEFAULT_MIN_BUFFER_MS
                prefs[maxBufferMsKey] = BufferSettings.DEFAULT_MAX_BUFFER_MS
                prefs[bufferForPlaybackMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_MS
                prefs[bufferForPlaybackAfterRebufferMsKey] = BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                prefs[targetBufferSizeMbKey] = BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB
                prefs[backBufferDurationMsKey] = BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS
                prefs[allowLargeTargetBufferKey] = false
                prefs[useParallelConnectionsKey] = false
                prefs[parallelConnectionCountKey] = PlayerSettings.DEFAULT_PARALLEL_CONNECTION_COUNT
                prefs[parallelChunkSizeKbKey] = PlayerSettings.DEFAULT_PARALLEL_CHUNK_SIZE_KB
                prefs.remove(parallelChunkSizeMbKey)
                prefs[bufferBudgetManagedKey] = true
            }
        }
    }

    private fun isNativeMemoryActive(prefs: androidx.datastore.preferences.core.Preferences): Boolean {
        val isEnabled = prefs.typed(nuvioPerformanceModeEnabledKey) ?: PlayerSettings.DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED
        return isEnabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
    }

    // ---- Usenet backup (ported from ReSeq Live TV sync) ----
    private val streamAutoPlayAddonsEnabledKey = booleanPreferencesKey("stream_auto_play_addons_enabled")
    private val streamAutoPlayPluginsEnabledKey = booleanPreferencesKey("stream_auto_play_plugins_enabled")
    private val streamAutoPlayPlaylistsEnabledKey = booleanPreferencesKey("stream_auto_play_playlists_enabled")
    private val directUsenetAutoPlayKey = stringPreferencesKey("stream_auto_play_direct_usenet")
    private val streamAutoPlayImmediateEnabledKey = booleanPreferencesKey("stream_auto_play_immediate_enabled")
    private val streamAutoPlayImmediateAddonsKey = stringSetPreferencesKey("stream_auto_play_immediate_addons")
    private val streamAutoPlayAnySourceFallbackEnabledKey = booleanPreferencesKey("stream_auto_play_any_source_fallback_enabled")
    private val streamAutoPlayAnySourceFallbackSecondsKey = intPreferencesKey("stream_auto_play_any_source_fallback_seconds")

    private val usenetBackupAutoplayKeys by lazy {
        listOf(
            streamAutoPlayModeKey,
            streamAutoPlayAddonsEnabledKey,
            streamAutoPlayPluginsEnabledKey,
            streamAutoPlayPlaylistsEnabledKey,
            directUsenetAutoPlayKey,
            streamAutoPlaySourceKey,
            streamAutoPlaySelectedAddonsKey,
            streamAutoPlaySelectedPluginsKey,
            streamAutoPlayRegexKey,
            streamAutoPlayNextEpisodeEnabledKey,
            streamAutoPlayNextEpisodeFallbackEnabledKey,
            streamAutoPlayPreferBingeGroupForNextEpisodeKey,
            streamAutoPlayReuseBingeGroupKey,
            streamAutoPlayTimeoutSecondsKey,
            streamAutoPlayImmediateEnabledKey,
            streamAutoPlayImmediateAddonsKey,
            streamAutoPlayAnySourceFallbackEnabledKey,
            streamAutoPlayAnySourceFallbackSecondsKey,
            preloadNextEpisodeSourcesKey,
            streamReuseLastLinkEnabledKey,
            streamReuseLastLinkCacheHoursKey
        ).associateBy { it.name }
    }

    internal suspend fun exportUsenetAutoplay(profileId: Int): Map<String, kotlinx.serialization.json.JsonElement> =
        store(profileId).data.first().asMap().filterKeys { it.name in usenetBackupAutoplayKeys }.mapKeys { it.key.name }
            .mapValues { (_, value) ->
                when (value) {
                    is Boolean -> kotlinx.serialization.json.JsonPrimitive(value)
                    is Int -> kotlinx.serialization.json.JsonPrimitive(value)
                    is String -> kotlinx.serialization.json.JsonPrimitive(value)
                    is Set<*> -> kotlinx.serialization.json.JsonArray(value.filterIsInstance<String>().sorted().map(::JsonPrimitive))
                    else -> error("Invalid autoplay preference")
                }
            }

    internal fun decodeUsenetAutoplay(values: Map<String, kotlinx.serialization.json.JsonElement>): Map<Preferences.Key<*>, Any> =
        values.mapNotNull { (name, value) ->
            val key = usenetBackupAutoplayKeys[name] ?: return@mapNotNull null
            val decoded: Any = when (key.name) {
                streamAutoPlayAddonsEnabledKey.name,
                streamAutoPlayPluginsEnabledKey.name,
                streamAutoPlayPlaylistsEnabledKey.name,
                streamAutoPlayNextEpisodeEnabledKey.name,
                streamAutoPlayNextEpisodeFallbackEnabledKey.name,
                streamAutoPlayPreferBingeGroupForNextEpisodeKey.name,
                streamAutoPlayReuseBingeGroupKey.name,
                streamAutoPlayImmediateEnabledKey.name,
                streamAutoPlayAnySourceFallbackEnabledKey.name,
                preloadNextEpisodeSourcesKey.name,
                streamReuseLastLinkEnabledKey.name -> requireNotNull((value as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull)
                streamAutoPlayTimeoutSecondsKey.name,
                streamAutoPlayAnySourceFallbackSecondsKey.name,
                streamReuseLastLinkCacheHoursKey.name -> requireNotNull((value as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull)
                streamAutoPlaySelectedAddonsKey.name,
                streamAutoPlaySelectedPluginsKey.name,
                streamAutoPlayImmediateAddonsKey.name -> (value as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).also { item -> require(item.isString) }.content }.toSet()
                streamAutoPlayModeKey.name,
                directUsenetAutoPlayKey.name,
                streamAutoPlaySourceKey.name,
                streamAutoPlayRegexKey.name -> (value as kotlinx.serialization.json.JsonPrimitive).also { require(it.isString) }.content
                else -> error("Invalid autoplay preference")
            }
            if (key == directUsenetAutoPlayKey) {
                val preference = kotlinx.serialization.json.Json.decodeFromString<com.nuvio.tv.core.player.DirectUsenetAutoPlay>(decoded as String)
                require(listOf(preference.immediateOrder, preference.approvedOrder, preference.fallbackOrder)
                    .all { it.size <= 1000 && it.distinct().size == it.size && it.none(String::isBlank) })
            }
            key to decoded
        }.toMap()

    internal suspend fun restoreUsenetAutoplay(profileId: Int, values: Map<Preferences.Key<*>, Any>) {
        store(profileId).edit { preferences ->
            usenetBackupAutoplayKeys.values.forEach { preferences.remove(it) }
            values.forEach { (key, value) ->
                @Suppress("UNCHECKED_CAST")
                preferences[key as Preferences.Key<Any>] = value
            }
        }
    }

    suspend fun setDirectUsenetAutoPlay(value: com.nuvio.tv.core.player.DirectUsenetAutoPlay) {
        store().edit {
            it[directUsenetAutoPlayKey] = kotlinx.serialization.json.Json.encodeToString(
                com.nuvio.tv.core.player.DirectUsenetAutoPlay.serializer(), value)
        }
    }

}

private inline fun <reified T : Any> Preferences.typed(key: Preferences.Key<T>): T? = asMap()[key] as? T
