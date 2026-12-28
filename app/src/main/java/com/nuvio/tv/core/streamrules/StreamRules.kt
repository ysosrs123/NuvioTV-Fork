package com.nuvio.tv.core.streamrules

import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamPreferences

enum class Choice { DONT_MIND, PREFER, MUST, NEVER }

sealed interface Trait {
    data class Resolution(val p: Int) : Trait
    data class Source(val type: SourceType) : Trait
    data class Hdr(val format: HdrFormat) : Trait
    data object Sdr : Trait
    data class Codec(val codec: VideoCodec) : Trait
    data object Hi10p : Trait
    data object Interlaced : Trait
    data object HighFrameRate : Trait
    data class Audio(val format: AudioFormat) : Trait
    data object Stereo : Trait
    data class Flag(val flag: StreamFlag) : Trait
    data class Group(val name: String) : Trait
    data object UnknownGroup : Trait
    data class Word(val text: String) : Trait
    /** Expert line: a regular expression; one that does not compile never matches. */
    data class Pattern(val regex: String) : Trait
    data class Language(val code: String) : Trait
    /** The title's original language, given to [StreamChoice.rank] per title. */
    data object OriginalLanguage : Trait
    data object ReadyToPlay : Trait
}

enum class ViewingStyle { RECOMMENDED, HOME_CINEMA, STREAMING_4K, HD_1080, DATA_SAVER, LOW_POWER, QUICK_START, ANIME, CUSTOM }

enum class SoundSystem { AUTOMATIC, TV_SPEAKERS, SOUNDBAR, AV_RECEIVER }

enum class AggregatorMode { ADDON_DECIDES, BLEND, ARC_DECIDES }

enum class ListSort { BEST_MATCH, SOURCE_ORDER, RESOLUTION_THEN_SIZE, QUICKEST }

data class SourcePriority(val order: List<SourceKey>, val byKind: Boolean = false, val waitMs: Long = 0L) {
    fun rankOf(key: SourceKey): Int {
        val index = if (byKind) order.indexOfFirst { it.kind == key.kind } else order.indexOf(key)
        return if (index < 0) order.size else index
    }
}

/** Today's auto play settings, carried unchanged so every style keeps the same scope and allowed lists. */
data class AutoPlayRules(
    val mode: StreamAutoPlayMode = StreamAutoPlayMode.MANUAL,
    val regex: String = "",
    val scope: StreamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
    val installedAddonNames: Set<String> = emptySet(),
    val selectedAddons: Set<String> = emptySet(),
    val selectedPlugins: Set<String> = emptySet(),
    val listSort: StreamListSort = StreamListSort.SOURCE_ORDER
) {
    companion object {
        fun from(settings: PlayerSettings, installedAddonNames: Set<String>): AutoPlayRules = AutoPlayRules(
            mode = settings.streamAutoPlayMode,
            regex = settings.streamAutoPlayRegex,
            scope = settings.streamAutoPlaySource,
            installedAddonNames = installedAddonNames,
            selectedAddons = settings.streamAutoPlaySelectedAddons,
            selectedPlugins = settings.streamAutoPlaySelectedPlugins,
            listSort = settings.streamListSort
        )
    }
}

enum class CodecVerdict { PLAYS, SLOW, FAILS, NOT_CHECKED }

data class DeviceFacts(
    val hdr: Set<HdrFormat> = emptySet(),
    val dolbyVisionPlaysAsHdr10: Boolean = true,
    val codecs: Map<VideoCodec, CodecVerdict> = emptyMap(),
    val hi10p: CodecVerdict = CodecVerdict.NOT_CHECKED,
    val passthrough: Set<AudioFormat> = emptySet(),
    val outputChannels: Int? = null,
    val speedMbps: Double? = null,
    val steady: Boolean = true,
    val lowMemory: Boolean = false,
    val checkedAtMs: Long? = null
) {
    val known: Boolean get() = checkedAtMs != null

    fun verdict(codec: VideoCodec): CodecVerdict = codecs[codec] ?: CodecVerdict.NOT_CHECKED

    companion object {
        val UNKNOWN = DeviceFacts()
    }
}

/** The sound the viewer set under Playback, before a title is known. */
data class ListensTo(val languages: Set<String>, val original: Boolean, val device: String?) {
    /** For one title: the original language where it is asked for, and the box's own while that is not known. */
    fun forTitle(originalLanguage: String?): Set<String> = when {
        !original -> languages
        originalLanguage != null -> languages + originalLanguage
        else -> languages + listOfNotNull(device)
    }

    companion object {
        fun from(settings: PlayerSettings, deviceLanguage: String?): ListensTo {
            val device = deviceLanguage?.let(::spokenCode)?.takeIf { it.isNotEmpty() }
            val chosen = listOfNotNull(settings.preferredAudioLanguage, settings.secondaryPreferredAudioLanguage).map { it.trim().lowercase() }
            val languages = chosen.filter { it.isNotEmpty() }.mapNotNullTo(LinkedHashSet()) {
                when (it) {
                    AudioLanguageOption.ORIGINAL -> null
                    AudioLanguageOption.DEFAULT, AudioLanguageOption.DEVICE -> device
                    else -> spokenCode(it)
                }
            }
            return ListensTo(languages, AudioLanguageOption.ORIGINAL in chosen, device)
        }
    }
}

data class StreamRules(
    val style: ViewingStyle = ViewingStyle.CUSTOM,
    val sound: SoundSystem = SoundSystem.AUTOMATIC,
    val choices: Map<Trait, Choice> = emptyMap(),
    val sourcePriority: SourcePriority? = null,
    val aggregators: Map<String, AggregatorMode> = emptyMap(),
    val listSort: ListSort? = null,
    val autoPlay: AutoPlayRules = AutoPlayRules(),
    val legacy: DebridStreamPreferences? = null,
    val device: DeviceFacts = DeviceFacts.UNKNOWN,
    val speedCeiling: Double = DEFAULT_CEILING,
    /** Streams that may need more than the measured speed go under the others; off only marks them. */
    val stayWithinSpeed: Boolean = true,
    val trusted: TrustedSettings = TrustedSettings(),
    /** What SeaDex lists as best for the title being chosen for; null when it lists nothing or hasn't answered. */
    val best: BestReleases? = null,
    /** The list without Play best, Sort, Filter, headings and reasons. Never changes the order or a pick. */
    val plainList: Boolean = false,
    /** Null leaves the languages out of it: Custom, and code without the settings. */
    val listensTo: ListensTo? = null,
    /** The names of the title being chosen for; null when none is known. */
    val titles: TitleNames? = null
) {
    /**
     * Changes whenever anything that could change a pick changes; a prefetched pick made under another version is dropped.
     * The names of the title may still be coming in, so they stay out and the pick itself is checked against them.
     */
    val version: Long by lazy { (if (titles == null) this else copy(titles = null)).hashCode().toLong() and 0xFFFFFFFFL }

    val isCustom: Boolean get() = style == ViewingStyle.CUSTOM

    /** SeaDex goes with the Anime line under Trusted release groups; Custom keeps today's order. */
    val usesSeaDex: Boolean get() = !isCustom && trusted.enabled && !trusted.switchedOff.containsAll(TrustedLine.ANIME.lists)

    /** Top release groups first: needs a style and Trusted release groups on. */
    val topGroupsFirst: Boolean get() = !isCustom && trusted.enabled && trusted.topGroupsFirst

    fun choiceFor(trait: Trait): Choice = choices[trait] ?: Choice.DONT_MIND

    companion object {
        const val DEFAULT_CEILING = 0.6

        /** Every existing viewer: today's auto play settings and Quality rules, used exactly as today. */
        fun custom(autoPlay: AutoPlayRules, legacy: DebridStreamPreferences?): StreamRules =
            StreamRules(style = ViewingStyle.CUSTOM, autoPlay = autoPlay, legacy = legacy)
    }
}
