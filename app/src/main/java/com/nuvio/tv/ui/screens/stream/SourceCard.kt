package com.nuvio.tv.ui.screens.stream

import android.content.res.Resources
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.StreamTraits
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.ui.streamchoice.ReasonText
import java.util.Locale

/** The facts one source card shows, read once with the ranking. Words are added by [SourceCardText]. */
data class SourceCard(
    val resolution: Int?,
    val hdr: HdrFormat?,
    val sound: AudioFormat?,
    val channels: Float?,
    val source: SourceType,
    val flags: List<StreamFlag>,
    val languages: List<String>,
    val fileName: String?,
    val sizeBytes: Long?,
    val ready: Boolean,
    val needsDownload: Boolean = false
) {
    companion object {
        private val PICTURE = listOf(HdrFormat.DV_HDR10, HdrFormat.DV_ONLY, HdrFormat.HDR10_PLUS, HdrFormat.HDR10, HdrFormat.HLG)
        private val SOUND = listOf(
            AudioFormat.ATMOS, AudioFormat.DTS_X, AudioFormat.TRUEHD, AudioFormat.DTS_HD_MA, AudioFormat.FLAC, AudioFormat.PCM,
            AudioFormat.DDP, AudioFormat.DTS, AudioFormat.DD, AudioFormat.OPUS, AudioFormat.AAC
        )
        private val FLAGS = listOf(
            StreamFlag.SAMPLE, StreamFlag.THREE_D, StreamFlag.HARDCODED_SUBS, StreamFlag.AI_UPSCALE, StreamFlag.DUBBED, StreamFlag.IMAX
        )
        private val NOT_A_LANGUAGE = setOf("multi", "unknown")

        /** Null when the source says nothing about its picture, sound or kind: such a card keeps the add-on's own text. */
        fun of(stream: Stream, traits: StreamTraits): SourceCard? {
            val hdr = PICTURE.firstOrNull { it in traits.hdr }
            val sound = SOUND.firstOrNull { it in traits.audio }
            val resolution = StreamCap.bucket(traits.resolution)
            if (resolution == null && hdr == null && sound == null && traits.source == SourceType.UNKNOWN) return null
            return SourceCard(
                resolution = resolution,
                hdr = hdr,
                sound = sound,
                channels = traits.channels,
                source = traits.source,
                flags = FLAGS.filter { it in traits.flags },
                languages = (traits.languages + traits.flagLanguages - NOT_A_LANGUAGE).sorted(),
                fileName = SourceFileName.of(stream),
                sizeBytes = traits.sizeBytes?.takeIf { it > 0 },
                ready = knownReady(stream),
                needsDownload = knownToNeedDownload(stream)
            )
        }

        /**
         * Only what the source has confirmed: a media server's file, or a debrid copy known to be cached. Ranking calls
         * any link with an address ready, which is no promise to a viewer. Arc's own check is newer than the add-on's word.
         */
        fun knownReady(stream: Stream): Boolean = stream.serverTarget != null || cached(stream) == true

        private fun knownToNeedDownload(stream: Stream): Boolean = stream.serverTarget == null && cached(stream) == false

        private fun cached(stream: Stream): Boolean? = when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CACHED -> true
            StreamDebridCacheState.NOT_CACHED -> false
            else -> stream.clientResolve?.isCached
        }
    }
}

/** The release's file name: the one the source states, else the line of the add-on's text that reads like one. */
internal object SourceFileName {
    private val VIDEO = Regex("\\.(mkv|mp4|m4v|avi|ts|m2ts|mov|wmv|webm|iso)$", RegexOption.IGNORE_CASE)
    private val DOTTED = Regex("[\\p{L}\\p{N}\\[(][^\\s/]*(?:[._-][^\\s/._-]+){4,}")

    fun of(stream: Stream): String? {
        val raw = stream.clientResolve?.stream?.raw
        val stated = listOf(stream.behaviorHints?.filename, stream.clientResolve?.filename, raw?.filename, raw?.torrentName, stream.clientResolve?.torrentName)
            .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
        if (stated != null) return stated.substringAfterLast('/')
        return listOf(stream.description, stream.title, stream.name).firstNotNullOfOrNull { text ->
            text?.lineSequence()?.map { line -> line.trim().dropWhile { !it.isLetterOrDigit() && it != '[' && it != '(' } }
                ?.firstOrNull { VIDEO.containsMatchIn(it) || DOTTED.matches(it) }
        }
    }
}

internal data class SourceCardText(val facts: String, val kind: String) {
    companion object {
        private const val GAP = "\u2002 "
        private const val NAMED_LANGUAGES = 2
        private val LOSSLESS = setOf(AudioFormat.FLAC, AudioFormat.PCM, AudioFormat.TRUEHD, AudioFormat.DTS_HD_MA)

        fun of(res: Resources, card: SourceCard, locale: Locale = res.configuration.locales[0]): SourceCardText = SourceCardText(
            facts = listOfNotNull(resolution(res, card.resolution), picture(card.hdr), sound(res, card, locale)).joinToString(GAP),
            kind = (listOfNotNull(
                if (card.needsDownload) res.getString(R.string.stream_reason_needs_download).capitalised(locale) else null, source(res, card.source)
            ) + card.flags.mapNotNull { flag(res, it) } +
                listOfNotNull(languages(card.languages, locale))).joinToString(" · ")
        )

        fun resolutionName(res: Resources, card: SourceCard): String? = resolution(res, card.resolution)

        private fun resolution(res: Resources, value: Int?): String? = when (value) {
            null -> null
            2160 -> res.getString(R.string.stream_list_res_4k)
            480 -> res.getString(R.string.stream_list_res_sd)
            else -> "${value}p"
        }

        private fun picture(hdr: HdrFormat?): String? = when (hdr) {
            null -> null
            HdrFormat.DV_HDR10, HdrFormat.DV_ONLY -> "Dolby Vision"
            HdrFormat.HDR10_PLUS -> "HDR10+"
            HdrFormat.HDR10 -> "HDR10"
            HdrFormat.HLG -> "HLG"
        }

        private fun sound(res: Resources, card: SourceCard, locale: Locale): String? {
            val channels = card.channels?.takeIf { it > 0f }
            if (channels != null && channels <= 2f && card.sound != AudioFormat.ATMOS && card.sound !in LOSSLESS) return res.getString(R.string.stream_reason_stereo).capitalised(locale)
            val layout = channels?.let { String.format(Locale.ROOT, "%.1f", it) }
            return listOfNotNull(card.sound?.let(ReasonText::audioName), layout).joinToString(" ").ifEmpty { null }
        }

        private fun flag(res: Resources, flag: StreamFlag): String? = when (flag) {
            StreamFlag.THREE_D -> res.getString(R.string.stream_trait_three_d)
            StreamFlag.IMAX -> "IMAX"
            StreamFlag.SAMPLE -> res.getString(R.string.source_card_sample)
            StreamFlag.HARDCODED_SUBS -> res.getString(R.string.source_card_burnt_in)
            StreamFlag.AI_UPSCALE -> res.getString(R.string.source_card_upscale)
            StreamFlag.DUBBED -> res.getString(R.string.source_card_dubbed)
            else -> null
        }

        private fun source(res: Resources, source: SourceType): String? = when (source) {
            SourceType.REMUX -> res.getString(R.string.source_card_remux)
            SourceType.BLURAY -> res.getString(R.string.source_card_bluray)
            SourceType.WEB_DL, SourceType.WEBRIP -> res.getString(R.string.source_card_web)
            SourceType.HDTV -> res.getString(R.string.stream_list_source_hdtv)
            SourceType.DVD -> res.getString(R.string.stream_list_source_dvd)
            SourceType.CAM, SourceType.TELESYNC, SourceType.SCREENER -> res.getString(R.string.stream_list_source_cinema)
            SourceType.UNKNOWN -> null
        }

        /** "English, French +3": the viewer's own language first, then English, then by name. */
        internal fun languages(codes: List<String>, locale: Locale): String? {
            if (codes.isEmpty()) return null
            val names = codes.map { it to LanguageNames.of(it, locale) }.distinctBy { it.second }
                .sortedWith(compareBy({ if (it.first == LanguageNames.modern(locale.language)) 0 else if (it.first == "en") 1 else 2 }, { it.second }))
                .map { it.second }
            val more = names.size - NAMED_LANGUAGES
            return names.take(NAMED_LANGUAGES).joinToString(", ") + if (more > 0) " +$more" else ""
        }
    }
}

private fun String.capitalised(locale: Locale): String = replaceFirstChar { it.titlecase(locale) }

/** Language names in the interface's language, looked up once each. */
private object LanguageNames {
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Android still reports Hebrew and Indonesian by their old codes. */
    fun modern(code: String): String = when (code) {
        "iw" -> "he"
        "in" -> "id"
        else -> code
    }

    fun of(code: String, locale: Locale): String = names.getOrPut("$code|${locale.toLanguageTag()}") {
        // The rules' own code for Latin American Spanish.
        val tag = if (code == "la") "es-419" else code
        Locale.forLanguageTag(tag).getDisplayName(locale).ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
    }
}

/** What the block on the left says about the highlighted source. */
internal data class HighlightedSource(
    val stream: Stream,
    val info: StreamRowInfo?,
    val formatWarning: Boolean = false,
    val largeFile: LargeFileKind? = null,
    /** The highlight is on the Play button, which has said its share of the reasons. */
    val onPlayButton: Boolean = false
) {
    /** What the block still has to say: neither the button nor the card says it. */
    fun reasons(): List<Reason> = info?.takeIf { it.tier == Tier.BEST && !it.ofAnotherTitle }?.reasons.orEmpty().filter { it.kind != ReasonKind.MAY_BUFFER && (onPlayButton || it.kind !in ON_CARD) }

    /** The first thing said is a release group, whose name is written as the group writes it: playBD, iFT. */
    val beginsWithName: Boolean get() = reasons().firstOrNull()?.let { it.kind == ReasonKind.TRUSTED_GROUP || it.kind == ReasonKind.LOW_QUALITY_GROUP && !it.arg.isNullOrBlank() } == true

    companion object {
        /** A group's rank, a picture that plays differently here and a cut sound track are on no card. */
        private val ON_CARD = setOf(
            ReasonKind.RESOLUTION, ReasonKind.REMUX, ReasonKind.DOLBY_VISION, ReasonKind.HDR10_PLUS, ReasonKind.HDR10,
            ReasonKind.ATMOS, ReasonKind.LOSSLESS, ReasonKind.STEREO, ReasonKind.READY_TO_PLAY, ReasonKind.NEEDS_DOWNLOAD
        )
    }
}

/** An add-on's text around a block at its end: the first [lines] stand beside the block, the rest has the whole width. */
internal fun textAround(text: String, lines: Int): Pair<String, String?> {
    val all = text.lines()
    return if (all.size <= lines) text to null else all.take(lines).joinToString("\n") to all.drop(lines).joinToString("\n").ifBlank { null }
}

/** What the Play button leaves to the block on the left, with what the source's own [row] in the list warns of. */
internal fun playBestSource(best: PlayBest, row: HighlightedSource?): HighlightedSource {
    val slow = if (row?.info?.warnsOfSpeed == true && best.reasons.none { it.kind == ReasonKind.MAY_BUFFER }) listOf(Reason(ReasonKind.MAY_BUFFER)) else emptyList()
    val info = StreamRowInfo(Tier.BEST, PlayBestWords.of(best.reasons).beside + slow, alsoOn = row?.info?.alsoOn ?: 0)
    return HighlightedSource(best.stream, info, row?.formatWarning == true, row?.largeFile, onPlayButton = true)
}

/** The add-on's own words for a source, name first, without saying the same thing twice. */
internal fun addonText(stream: Stream): String {
    val name = stream.getDisplayNameOrNull()?.trim().orEmpty()
    val text = stream.getDisplayDescription()?.trim().orEmpty()
    return if (text.isEmpty() || text == name) name else if (name.isEmpty()) text else "$name\n$text"
}

/** Several lines of add-on text as one, for a card that keeps its height. */
internal fun oneLine(text: String): String = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ")
