@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.SubtitleDecoder
import androidx.media3.extractor.text.cea.Cea608Decoder
import androidx.media3.extractor.text.cea.Cea708Decoder
import com.nuvio.tv.core.aitranslate.SourceLine
import com.nuvio.tv.core.aitranslate.TranslateLanguages
import com.nuvio.tv.core.aitranslate.TranslationMemory
import java.io.EOFException
import java.lang.ref.WeakReference

/** Text formats inside a file whose lines can be translated; picture subtitles and styled ASS are not. */
private val TRANSLATABLE_EMBEDDED_CODECS = setOf("SRT", "VTT", "TTML", "TX3G")
private val CLOSED_CAPTION_CODECS = setOf("CEA-608", "CEA-708")

internal fun isClosedCaptionTrack(track: TrackInfo): Boolean = track.codec in CLOSED_CAPTION_CODECS

/** Closed captions often carry no language; the first lines are checked for English before anything is sent. */
internal fun isTranslatableEmbeddedTrack(track: TrackInfo): Boolean = when (track.codec) {
    in TRANSLATABLE_EMBEDDED_CODECS -> TranslateLanguages.isEnglish(track.language)
    in CLOSED_CAPTION_CODECS -> track.language.isNullOrBlank() || track.language == C.LANGUAGE_UNDETERMINED ||
        TranslateLanguages.isEnglish(track.language)
    else -> false
}

/** The English text track inside the file to translate from: the selected one, else a full track before a forced one. */
internal fun embeddedEnglishSource(tracks: List<TrackInfo>, selectedIndex: Int): TrackInfo? {
    val usable = tracks.filter(::isTranslatableEmbeddedTrack)
    usable.firstOrNull { it.index == selectedIndex }?.let { return it }
    return usable.sortedWith(compareBy({ it.isForced }, { it.role == TrackRole.COMMENTARY }, { it.isSdh }, { it.index })).firstOrNull()
}

/**
 * Lines of the English text tracks inside the playing file, collected while the player reads the file, so a
 * translation sees them as far ahead as the player buffers. Kept as text and start time only.
 */
internal object EmbeddedTextLines {
    private const val MAX_TRACKS = 4
    private const val MAX_LINES_PER_TRACK = 8_000

    private class TrackLines(val language: String?) {
        val lines = LinkedHashMap<String, SourceLine>()
        var sorted: List<SourceLine> = emptyList()
        var sortedVersion = -1
        var version = 0
    }

    private val lock = Any()
    private val tracks = LinkedHashMap<String, TrackLines>()

    /** A new stream starts: what the last one left is dropped. */
    fun reset() = synchronized(lock) { tracks.clear() }

    fun wants(format: Format?): Boolean {
        val language = format?.language
        return language == null || language == C.LANGUAGE_UNDETERMINED || TranslateLanguages.isEnglish(language)
    }

    fun record(trackKey: String, language: String?, startMs: Long, text: CharSequence) {
        val key = TranslationMemory.keyOf(text)
        if (key.isEmpty() || startMs < 0) return
        synchronized(lock) {
            val track = tracks[trackKey] ?: run {
                if (tracks.size >= MAX_TRACKS) return
                TrackLines(language).also { tracks[trackKey] = it }
            }
            if (track.lines.size >= MAX_LINES_PER_TRACK) return
            if (track.lines.put("$startMs|$key", SourceLine(startMs, key)) == null) track.version++
        }
    }

    /** Lines of [trackId] in time order and a version that changes when lines were added, or null if none yet. */
    fun linesOf(trackId: String?, language: String?): Pair<Int, List<SourceLine>>? = synchronized(lock) {
        val track = trackId?.let { tracks[it] }
            ?: tracks.values.singleOrNull { TranslateLanguages.isEnglish(it.language) || it.language == language }
            ?: return null
        if (track.sortedVersion != track.version) {
            track.sorted = track.lines.values.sortedBy { it.startMs }
            track.sortedVersion = track.version
        }
        if (track.sorted.isEmpty()) null else track.version to track.sorted
    }
}

/** Wraps the player's extractors so English text tracks inside the file feed [EmbeddedTextLines]. */
internal object EmbeddedTextTap {
    /** The same tap for HLS segments, where closed captions and WebVTT renditions mostly come from. */
    fun hls(delegate: HlsExtractorFactory): HlsExtractorFactory = TapHlsExtractorFactory(delegate)

    fun wrap(delegate: ExtractorsFactory): ExtractorsFactory = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = wrapAll(delegate.createExtractors())
        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            wrapAll(delegate.createExtractors(uri, responseHeaders))
    }

    private fun wrapAll(extractors: Array<Extractor>): Array<Extractor> =
        Array(extractors.size) { TextTapExtractor(extractors[it]) }
}

private class TapHlsExtractorFactory(private var delegate: HlsExtractorFactory) : HlsExtractorFactory {
    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId
    ): HlsMediaChunkExtractor = TapHlsChunkExtractor(
        delegate.createExtractor(uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId)
    )

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): HlsExtractorFactory {
        delegate = delegate.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    override fun experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction: Boolean): HlsExtractorFactory {
        delegate = delegate.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction)
        return this
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): HlsExtractorFactory {
        delegate = delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        return this
    }

    override fun getOutputTextFormat(sourceFormat: Format): Format = delegate.getOutputTextFormat(sourceFormat)
}

private class TapHlsChunkExtractor(private val delegate: HlsMediaChunkExtractor) : HlsMediaChunkExtractor {
    override fun init(extractorOutput: ExtractorOutput) = delegate.init(TextTapOutput(extractorOutput))
    override fun read(extractorInput: ExtractorInput): Boolean = delegate.read(extractorInput)
    override fun isPackedAudioExtractor(): Boolean = delegate.isPackedAudioExtractor
    override fun isReusable(): Boolean = delegate.isReusable
    override fun recreate(): HlsMediaChunkExtractor = TapHlsChunkExtractor(delegate.recreate())
    override fun onTruncatedSegmentParsed() = delegate.onTruncatedSegmentParsed()
}

private class TextTapExtractor(private val delegate: Extractor) : RewrappableExtractor {
    override val wrappedExtractor: Extractor get() = delegate
    override fun rewrap(inner: Extractor): Extractor = TextTapExtractor(inner)
    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)
    override fun getSniffFailureDetails(): List<SniffFailure> = delegate.sniffFailureDetails
    override fun init(output: ExtractorOutput) = delegate.init(TextTapOutput(output))
    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = delegate.read(input, seekPosition)
    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)
    override fun release() = delegate.release()
    override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
}

private class TextTapOutput(private val delegate: ExtractorOutput) : ExtractorOutput {
    private val textOutputs = HashMap<Int, TrackOutput>()

    override fun track(id: Int, type: Int): TrackOutput {
        val output = delegate.track(id, type)
        if (type != C.TRACK_TYPE_TEXT) return output
        return textOutputs.getOrPut(id) { TextTapTrackOutput(output, id) }
    }

    override fun endTracks() = delegate.endTracks()
    override fun seekMap(seekMap: SeekMap) = delegate.seekMap(seekMap)
}

/** Cue samples are decoded, raw text samples (subtitles decoded at render time) are parsed; others pass through. */
private class TextTapTrackOutput(private val delegate: TrackOutput, private val trackNumber: Int) : TrackOutput {
    private var format: Format? = null
    private var mode = Mode.OFF
    private var parser: SubtitleParser? = null
    private val cueDecoder = CueDecoder()
    private var buffered = ByteArray(0)
    private var start = 0
    private var end = 0

    private var captions: CaptionReplay? = null

    private enum class Mode { OFF, CUES, RAW, CAPTIONS }

    override fun format(format: Format) {
        this.format = format
        parser = null
        captions?.release()
        captions = null
        mode = when {
            !EmbeddedTextLines.wants(format) -> Mode.OFF
            closedCaptionName(format.sampleMimeType) != null -> Mode.CAPTIONS
            format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES && format.codecs !in UNTRANSLATABLE -> Mode.CUES
            format.sampleMimeType in RAW_TEXT && runCatching { PARSERS.supportsFormat(format) }.getOrDefault(false) -> Mode.RAW
            else -> Mode.OFF
        }
        start = 0
        end = 0
        delegate.format(format)
    }

    override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (mode == Mode.OFF || sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN) {
            return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
        }
        val bytes = ByteArray(length)
        val read = input.read(bytes, 0, length)
        if (read == C.RESULT_END_OF_INPUT) {
            return if (allowEndOfInput) C.RESULT_END_OF_INPUT else throw EOFException()
        }
        if (read > 0) {
            append(bytes, 0, read)
            delegate.sampleData(ParsableByteArray(bytes, read), read, sampleDataPart)
        }
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (mode != Mode.OFF && sampleDataPart == TrackOutput.SAMPLE_DATA_PART_MAIN) append(data.data, data.position, length)
        delegate.sampleData(data, length, sampleDataPart)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (mode != Mode.OFF) {
            val sampleStart = end - offset - size
            if (timeUs != C.TIME_UNSET && size > 0 && sampleStart >= start && sampleStart + size <= end) {
                runCatching { observe(timeUs, sampleStart, size) }
            }
            start = (end - offset).coerceIn(start, end)
            if (start == end) {
                start = 0
                end = 0
            }
        }
        delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
    }

    private fun observe(timeUs: Long, sampleStart: Int, size: Int) {
        val currentFormat = format ?: return
        val key = currentFormat.id ?: "#$trackNumber"
        when (mode) {
            Mode.CUES -> {
                val decoded = cueDecoder.decode(timeUs, buffered, sampleStart, size)
                val startUs = decoded.startTimeUs.takeIf { it != C.TIME_UNSET } ?: timeUs
                decoded.cues.forEach { cue -> cue.text?.let { EmbeddedTextLines.record(key, currentFormat.language, startUs / 1_000L, it) } }
            }
            Mode.RAW -> {
                val sampleParser = parser ?: PARSERS.create(currentFormat).also { parser = it }
                sampleParser.parse(buffered, sampleStart, size, SubtitleParser.OutputOptions.allCues()) { parsed ->
                    val cueStartUs = if (parsed.startTimeUs == C.TIME_UNSET) 0L else parsed.startTimeUs
                    parsed.cues.forEach { cue ->
                        cue.text?.let { EmbeddedTextLines.record(key, currentFormat.language, (timeUs + cueStartUs) / 1_000L, it) }
                    }
                }
            }
            Mode.CAPTIONS -> {
                val replay = captions ?: CaptionReplay(currentFormat).also { captions = it }
                replay.sample(timeUs, buffered, sampleStart, size) { startUs, row ->
                    EmbeddedTextLines.record(key, currentFormat.language, startUs / 1_000L, row)
                }
            }
            Mode.OFF -> Unit
        }
    }

    private fun append(data: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        val retained = end - start
        if (buffered.size - end < length) {
            buffered.copyInto(buffered, 0, start, end)
            start = 0
            end = retained
            val required = retained + length
            if (required > MAX_BUFFERED) {
                start = 0
                end = 0
                return
            }
            if (buffered.size < required) buffered = buffered.copyOf(maxOf(required, buffered.size * 2, 512))
        }
        data.copyInto(buffered, end, offset, offset + length)
        end += length
    }

    private companion object {
        const val MAX_BUFFERED = 1 shl 20
        val PARSERS = DefaultSubtitleParserFactory()
        val RAW_TEXT = setOf(MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_TTML, MimeTypes.APPLICATION_TX3G)
        val UNTRANSLATABLE = setOf(
            "application/pgs", MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS,
            MimeTypes.TEXT_SSA
        )
    }
}

/** Each finished batch asks for the line on screen again; most of them hold no news for it. */
internal fun sameCueTexts(shown: List<Cue>, next: List<Cue>): Boolean =
    shown.size == next.size && shown.indices.all { i ->
        shown[i] === next[i] || (shown[i].text != null && shown[i].text.toString() == next[i].text?.toString())
    }

/**
 * Swaps the text of embedded subtitle cues for their translation as the text renderer hands them over. The player
 * sets [transform] while a translation of a track inside the file runs. Main thread.
 */
internal object AiEmbeddedCueSwap {
    @Volatile var transform: ((List<Cue>) -> List<Cue>)? = null
    private var latest: WeakReference<SwappingTextOutput>? = null

    fun wrap(delegate: TextOutput): TextOutput = SwappingTextOutput(delegate).also { latest = WeakReference(it) }

    /** Shows the cues on screen again, so a translation that just arrived replaces the English line at once. */
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        latest?.get()?.reemit()
    }

    private class SwappingTextOutput(private val delegate: TextOutput) : TextOutput {
        private var last: CueGroup = CueGroup.EMPTY_TIME_ZERO
        private var shown: CueGroup = CueGroup.EMPTY_TIME_ZERO

        override fun onCues(cueGroup: CueGroup) {
            last = cueGroup
            show(swap(cueGroup))
        }

        @Suppress("DEPRECATION")
        override fun onCues(cues: List<Cue>) {
            delegate.onCues(transform?.invoke(cues) ?: cues)
        }

        fun reemit() {
            val next = swap(last)
            if (!sameCueTexts(shown.cues, next.cues)) show(next)
        }

        private fun show(group: CueGroup) {
            shown = group
            delegate.onCues(group)
        }

        private fun swap(group: CueGroup): CueGroup {
            val change = transform ?: return group
            return CueGroup(change(group.cues), group.presentationTimeUs)
        }
    }
}

/**
 * Runs closed captions through a decoder of their own while the file is read, the same decoder the player uses
 * later, so each caption row reads the same as on screen. A row is kept once it is complete: when the next state
 * of the captions no longer grows it. Roll-up rows that are still being typed are not kept.
 */
internal class CaptionReplay(format: Format) {
    private val decoder: SubtitleDecoder = captionDecoder(format)
    private val rows = CaptionRows()

    fun sample(timeUs: Long, data: ByteArray, offset: Int, size: Int, complete: (Long, String) -> Unit) {
        val input = decoder.dequeueInputBuffer() ?: return
        input.timeUs = timeUs
        input.ensureSpaceForWrite(size)
        input.data!!.put(data, offset, size)
        input.flip()
        decoder.queueInputBuffer(input)
        decoder.setPositionUs(timeUs)
        while (true) {
            val output = decoder.dequeueOutputBuffer() ?: break
            try {
                if (!output.isEndOfStream && output.eventTimeCount > 0) {
                    val at = output.getEventTime(0)
                    rows.next(at, output.getCues(at).mapNotNull { it.text?.toString() }, complete)
                }
            } finally {
                output.release()
            }
        }
    }

    fun release() = runCatching { decoder.release() }

    private companion object {
        fun captionDecoder(format: Format): SubtitleDecoder {
            val channel = format.accessibilityChannel.coerceAtLeast(1)
            if (format.sampleMimeType == MimeTypes.APPLICATION_CEA708) {
                return Cea708Decoder(channel, format.initializationData)
            }
            val mime = format.sampleMimeType ?: MimeTypes.APPLICATION_CEA608
            return Cea608Decoder(mime, channel, Cea608Decoder.MIN_DATA_CHANNEL_TIMEOUT_MS)
        }
    }
}

/** Tells complete caption rows from rows still being typed, across the states a caption decoder hands out. */
internal class CaptionRows {
    private var shown: List<String> = emptyList()
    private val since = HashMap<String, Long>()

    fun next(timeUs: Long, texts: List<String>, complete: (Long, String) -> Unit) {
        val now = texts.map { it.trim() }.filter { it.isNotEmpty() }
        for (row in shown) {
            if (now.none { it != row && it.startsWith(row) } && row !in now) since.remove(row)?.let { complete(it, row) }
        }
        for (row in now) {
            if (row !in since) since[row] = shown.firstOrNull { row.startsWith(it) }?.let { since[it] } ?: timeUs
        }
        since.keys.retainAll(now.toSet() + shown.toSet())
        shown = now
    }
}
