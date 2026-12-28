package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.formatcheck.FormatFamily
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.domain.model.DebridStreamAudioChannel
import com.nuvio.tv.domain.model.DebridStreamAudioTag
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.domain.model.DebridStreamLanguage
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.DebridStreamVisualTag
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState

/** Reads every fact the rules need from one stream, once. Builds on the debrid fact parser so badges and rules agree. */
object StreamReader {
    private const val CACHE_SIZE = 4096
    private val neutral = DebridStreamPreferences()
    private val cache = object : LinkedHashMap<Stream, StreamTraits>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Stream, StreamTraits>?) = size > CACHE_SIZE
    }

    fun read(stream: Stream, runtimeMs: Long? = null): StreamTraits {
        val base = synchronized(cache) { cache[stream] } ?: compute(stream).also { synchronized(cache) { cache[stream] = it } }
        val runtime = runtimeMs ?: stream.durationMs
        val bitrate = if (runtime != null && runtime > 0 && base.sizeBytes != null) base.sizeBytes * 8.0 / (runtime / 1000.0) / 1_000_000.0 else null
        return if (bitrate == base.bitrateMbps) base else base.copy(bitrateMbps = bitrate)
    }

    internal fun clearCache() = synchronized(cache) { cache.clear() }

    private val NO_LANGUAGE = setOf(DebridStreamLanguage.MULTI.code, DebridStreamLanguage.UNKNOWN.code)

    private fun compute(stream: Stream): StreamTraits {
        val facts = DirectDebridStreamFilter.factsFor(stream, neutral)
        val text = DirectDebridStreamFilter.streamSearchText(stream)
        val spoken = SpokenLanguageReader.read(stream)
        val languages = facts.languages.map { it.code }.toSet() + MoreLanguages.read(stream) + spoken.named
        return StreamTraits(
            resolution = facts.resolution.takeIf { it != DebridStreamResolution.UNKNOWN }?.value,
            source = sourceOf(facts.quality, text),
            hdr = hdrOf(facts.visualTags),
            videoCodec = codecOf(facts.encode, text),
            hi10p = FormatFamily.HI10P.pattern!!.containsMatchIn(text),
            interlaced = INTERLACED.containsMatchIn(text),
            highFrameRate = HIGH_FPS.containsMatchIn(text),
            audio = audioOf(facts.audioTags, text),
            channels = channelsOf(facts.audioChannels, stream, text),
            languages = languages,
            group = facts.releaseGroup.takeIf { it.isNotBlank() },
            sizeBytes = facts.size,
            bitrateMbps = null,
            flags = flagsOf(facts.visualTags, text),
            readiness = readinessOf(stream),
            origin = originOf(stream),
            legacy = facts,
            flagLanguages = if (languages.all { it in NO_LANGUAGE }) FlagLanguages.read(stream) else emptySet(),
            severalAudio = SeveralAudio.read(stream),
            spoken = spoken
        )
    }

    private fun sourceOf(quality: DebridStreamQuality, text: String): SourceType = when (quality) {
        DebridStreamQuality.BLURAY_REMUX -> SourceType.REMUX
        DebridStreamQuality.BLURAY -> SourceType.BLURAY
        DebridStreamQuality.WEB_DL -> SourceType.WEB_DL
        DebridStreamQuality.WEBRIP, DebridStreamQuality.HDRIP, DebridStreamQuality.HD_RIP -> SourceType.WEBRIP
        DebridStreamQuality.DVDRIP -> SourceType.DVD
        DebridStreamQuality.HDTV -> SourceType.HDTV
        DebridStreamQuality.CAM -> SourceType.CAM
        DebridStreamQuality.TS, DebridStreamQuality.TC -> SourceType.TELESYNC
        DebridStreamQuality.SCR -> SourceType.SCREENER
        DebridStreamQuality.UNKNOWN -> when {
            CAM.containsMatchIn(text) -> SourceType.CAM
            TELESYNC.containsMatchIn(text) -> SourceType.TELESYNC
            WEB.containsMatchIn(text) -> SourceType.WEB_DL
            else -> SourceType.UNKNOWN
        }
    }

    private fun hdrOf(tags: List<DebridStreamVisualTag>): Set<HdrFormat> {
        val out = HashSet<HdrFormat>()
        if (DebridStreamVisualTag.HDR_DV in tags) out += HdrFormat.DV_HDR10
        if (DebridStreamVisualTag.DV_ONLY in tags) out += HdrFormat.DV_ONLY
        if (DebridStreamVisualTag.HDR10_PLUS in tags) out += HdrFormat.HDR10_PLUS
        if (DebridStreamVisualTag.HDR10 in tags || DebridStreamVisualTag.HDR_ONLY in tags || DebridStreamVisualTag.HDR_DV in tags) out += HdrFormat.HDR10
        if (DebridStreamVisualTag.HLG in tags) out += HdrFormat.HLG
        return out
    }

    private fun codecOf(encode: DebridStreamEncode, text: String): VideoCodec = when (encode) {
        DebridStreamEncode.AV1 -> VideoCodec.AV1
        DebridStreamEncode.HEVC -> VideoCodec.HEVC
        DebridStreamEncode.AVC -> if (FormatFamily.VC1.pattern!!.containsMatchIn(text)) VideoCodec.VC1 else VideoCodec.AVC
        DebridStreamEncode.XVID, DebridStreamEncode.DIVX -> VideoCodec.XVID_DIVX
        DebridStreamEncode.UNKNOWN -> when {
            // "H.265" and "H.264" with a dot, which the token parser splits apart.
            FormatFamily.HEVC.pattern!!.containsMatchIn(text) -> VideoCodec.HEVC
            AVC_DOTTED.containsMatchIn(text) -> VideoCodec.AVC
            FormatFamily.VC1.pattern!!.containsMatchIn(text) -> VideoCodec.VC1
            FormatFamily.VP9.pattern!!.containsMatchIn(text) -> VideoCodec.VP9
            FormatFamily.MPEG2.pattern!!.containsMatchIn(text) -> VideoCodec.MPEG2
            FormatFamily.HI10P.pattern!!.containsMatchIn(text) -> VideoCodec.AVC
            else -> VideoCodec.UNKNOWN
        }
    }

    private fun audioOf(tags: List<DebridStreamAudioTag>, text: String): Set<AudioFormat> {
        val out = HashSet<AudioFormat>()
        for (tag in tags) when (tag) {
            DebridStreamAudioTag.ATMOS -> out += AudioFormat.ATMOS
            DebridStreamAudioTag.DD_PLUS -> out += AudioFormat.DDP
            DebridStreamAudioTag.DD -> out += AudioFormat.DD
            DebridStreamAudioTag.DTS_X -> out += AudioFormat.DTS_X
            DebridStreamAudioTag.DTS_HD_MA -> out += AudioFormat.DTS_HD_MA
            DebridStreamAudioTag.DTS_HD, DebridStreamAudioTag.DTS_ES, DebridStreamAudioTag.DTS -> out += AudioFormat.DTS
            DebridStreamAudioTag.TRUEHD -> out += AudioFormat.TRUEHD
            DebridStreamAudioTag.OPUS -> out += AudioFormat.OPUS
            DebridStreamAudioTag.FLAC -> out += AudioFormat.FLAC
            DebridStreamAudioTag.AAC -> out += AudioFormat.AAC
            DebridStreamAudioTag.UNKNOWN -> Unit
        }
        if (PCM.containsMatchIn(text)) out += AudioFormat.PCM
        for (name in JOINED_SOUND.findAll(text)) when (name.groupValues[2]) {
            "aac" -> out += AudioFormat.AAC
            "flac" -> out += AudioFormat.FLAC
            "opus" -> out += AudioFormat.OPUS
            "dts" -> out += AudioFormat.DTS
        }
        val dtsHd = DTS_HD_MA.containsMatchIn(text)
        val dtsX = DTS_X.containsMatchIn(text)
        if (dtsHd) out += AudioFormat.DTS_HD_MA
        if (dtsX) out += AudioFormat.DTS_X
        // The core inside DTS-HD MA or DTS:X is not a separate track unless plain DTS is named as well.
        if ((dtsHd || dtsX) && !PLAIN_DTS.containsMatchIn(DTS_X.replace(DTS_HD_ANY.replace(text, " "), " "))) out -= AudioFormat.DTS
        // "DD+" also contains "DD", and "EAC3" "AC3"; keep plain DD only when it is named on its own.
        if (EAC3.containsMatchIn(text)) out += AudioFormat.DDP
        if (PLAIN_DD.containsMatchIn(EAC3.replace(text, " "))) out += AudioFormat.DD
        else if (AudioFormat.DDP in out) out -= AudioFormat.DD
        return out
    }

    private fun channelsOf(channels: List<DebridStreamAudioChannel>, stream: Stream, text: String): Float? {
        stream.serverAudioChannels?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if ('.' in value) value.toFloatOrNull()?.let { return it }
            value.toIntOrNull()?.takeIf { it > 0 }?.let { return serverChannels(it) }
        }
        return when {
            DebridStreamAudioChannel.CH_7_1 in channels -> 7.1f
            DebridStreamAudioChannel.CH_6_1 in channels -> 6.1f
            DebridStreamAudioChannel.CH_5_1 in channels -> 5.1f
            DebridStreamAudioChannel.CH_2_0 in channels -> 2.0f
            // "DDP5.1" and "AAC2.0" join the layout to the codec, which the token parser skips.
            else -> CHANNELS.findAll(text).mapNotNull { "${it.groupValues[1]}.${it.groupValues[2]}".toFloatOrNull() }.maxOrNull()
        }
    }

    private fun serverChannels(count: Int): Float = when {
        count >= 8 -> 7.1f
        count == 7 -> 6.1f
        count == 6 -> 5.1f
        count <= 2 -> 2.0f
        else -> count.toFloat()
    }

    private fun flagsOf(tags: List<DebridStreamVisualTag>, text: String): Set<StreamFlag> {
        val out = HashSet<StreamFlag>()
        if (DebridStreamVisualTag.THREE_D in tags || DebridStreamVisualTag.H_OU in tags || DebridStreamVisualTag.H_SBS in tags) out += StreamFlag.THREE_D
        if (DebridStreamVisualTag.AI in tags || UPSCALE.containsMatchIn(text)) out += StreamFlag.AI_UPSCALE
        if (DebridStreamVisualTag.IMAX in tags) out += StreamFlag.IMAX
        if (OPEN_MATTE.containsMatchIn(text)) out += StreamFlag.OPEN_MATTE
        if (HARDCODED.containsMatchIn(text)) out += StreamFlag.HARDCODED_SUBS
        if (SAMPLE.containsMatchIn(text)) out += StreamFlag.SAMPLE
        if (DISC_IMAGE.containsMatchIn(text)) out += StreamFlag.DISC_IMAGE
        if (EXTENDED.containsMatchIn(text)) out += StreamFlag.EXTENDED
        if (REPACK.containsMatchIn(text)) out += StreamFlag.REPACK
        if (DUBBED.containsMatchIn(text)) out += StreamFlag.DUBBED
        if (MULTI.containsMatchIn(text) || DUAL.containsMatchIn(text)) out += StreamFlag.MULTI
        return out
    }

    /** On its own for a caller that needs nothing else read. */
    internal fun readinessOf(stream: Stream): Readiness {
        if (stream.serverTarget != null) return Readiness.READY
        if (stream.clientResolve?.isCached == true) return Readiness.READY
        when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CACHED -> return Readiness.READY
            StreamDebridCacheState.NOT_CACHED -> return Readiness.NEEDS_DOWNLOAD
            StreamDebridCacheState.CHECKING -> return Readiness.CHECKING
            else -> Unit
        }
        if (stream.clientResolve?.isCached == false) return Readiness.NEEDS_DOWNLOAD
        if (stream.isUsenet() || stream.builtInUsenetRank != null) return Readiness.UNKNOWN
        if (stream.isTorrent()) return Readiness.NEEDS_DOWNLOAD
        if (stream.debridResolved) return Readiness.READY
        return CacheMarks.read(stream)
    }

    // Ids match the Source priority list: a server by its connection (its streams carry a per-version label),
    // built-in Usenet by its group name (an add-on's own Usenet results stay that add-on's).
    private fun originOf(stream: Stream): SourceKey {
        stream.serverTarget?.let { return SourceKey(SourceKind.MEDIA_SERVER, it.item.connectionId) }
        return when {
            stream.builtInUsenetRank != null -> SourceKey(SourceKind.USENET, BuiltInUsenetService.GROUP_NAME)
            DirectDebridStreamFilter.isDirectDebridSourceName(stream.addonName) -> SourceKey(SourceKind.DEBRID, stream.addonName)
            stream.pluginSourceName != null -> SourceKey(SourceKind.PLUGIN, stream.pluginSourceName)
            else -> SourceKey(SourceKind.ADDON, stream.addonName)
        }
    }

    private fun token(body: String) = Regex("(^|[^a-z0-9])($body)([^a-z0-9]|$)")
    private val INTERLACED = token("1080i|576i|480i|interlaced")
    private val HIGH_FPS = token("50fps|60fps|50 fps|60 fps|hfr|120fps")
    private val CAM = token("hdcam|camrip|cam-rip|hqcam|newcam")
    private val TELESYNC = token("telesync|hdts|hd-ts|telecine")
    private val WEB = token("web")
    private val PCM = token("lpcm|pcm")
    private val AVC_DOTTED = token("h[ ._]?264|x264|avc")
    private val DTS_HD_MA = Regex("dts[ ._-]?hd[ ._-]?ma")
    private val DTS_HD_ANY = Regex("dts[ ._-]?hd([ ._-]?ma)?")
    private val DTS_X = Regex("dts[ ._:-]?x([^a-z0-9]|$)")
    private val PLAIN_DTS = token("dts")
    private val CHANNELS = Regex("(?<![0-9.])([2567])\\.([01])(?![0-9])")
    private const val JOINED_LAYOUT = "[12567][ ._]?[01]"
    private val PLAIN_DD = Regex("(^|[^a-z0-9+])(dd|ac-?3)($JOINED_LAYOUT)?([^a-z0-9+]|$)")
    private val EAC3 = Regex("(?<![a-z0-9])e-?ac-?3")
    /** "AAC2.0" and "FLAC5.1": the layout joined to the name, which the token parser skips. */
    private val JOINED_SOUND = Regex("(^|[^a-z0-9])(aac|flac|opus|dts)$JOINED_LAYOUT(?![a-z0-9])")
    private val UPSCALE = token("upscaled?|upscale|regrade")
    private val OPEN_MATTE = token("open[ ._-]?matte")
    private val HARDCODED = token("hc|hardcoded|hardsub|hardsubs|korsub")
    private val SAMPLE = token("sample")
    private val DISC_IMAGE = Regex("(\\.iso([^a-z0-9]|$))|(^|[^a-z0-9])(bdmv|full[ ._-]?disc|complete[ ._-]?bluray|bd25|bd50|bd66|bd100|video_ts)([^a-z0-9]|$)")
    private val EXTENDED = token("extended|director'?s[ ._-]?cut|dc|uncut|unrated")
    private val REPACK = token("repack|proper|rerip")
    private val DUBBED = token("dubbed|dub")
    private val MULTI = token("multi(?![ ._-]*subs?)|dual[ ._-]?audio")
    /** "DUAL" without "audio", only beside a year, a source or a format: it is a word in titles as well. */
    private val DUAL = Regex(
        "(?:(?:19|20)\\d\\d|web-?dl|web-?rip|bluray|blu-ray|remux|hevc|[hx][ ._]?26[45]|10bit|aac|e?ac-?3|ddp?|dts|[257][ ._][01])[ ._)\\]\\[(-]+dual(?![a-z0-9])(?![ ._(-]*(?:19|20)\\d\\d)" +
            "|(?<![a-z0-9])dual[ ._)\\]\\[(-]+(?:aac|e?ac-?3|ddp?|dts|truehd|flac|opus|[257][ ._][01]|[hx][ ._]?26[45]|hevc|web-?dl|bluray|remux|10bit)"
    )
}
