package com.nuvio.tv.core.streamrules

enum class FormatSection { VIDEO, SOUND, PICTURE, FILE }

/** One line on the Formats page. A line can cover several traits; a choice is set on all of them. */
enum class FormatLine(val section: FormatSection, val traits: List<Trait>) {
    AV1(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.AV1))),
    HEVC(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.HEVC))),
    AVC(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.AVC))),
    VC1(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.VC1))),
    VP9(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.VP9))),
    MPEG2(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.MPEG2))),
    XVID_DIVX(FormatSection.VIDEO, listOf(Trait.Codec(VideoCodec.XVID_DIVX))),

    TRUEHD_ATMOS(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.TRUEHD), Trait.Audio(AudioFormat.ATMOS))),
    DTS_HD_X(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.DTS_HD_MA), Trait.Audio(AudioFormat.DTS_X))),
    DTS(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.DTS))),
    DDP(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.DDP))),
    DD(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.DD))),
    AAC_OPUS(FormatSection.SOUND, listOf(Trait.Audio(AudioFormat.AAC), Trait.Audio(AudioFormat.OPUS))),
    STEREO(FormatSection.SOUND, listOf(Trait.Stereo)),

    HDR10_PLUS(FormatSection.PICTURE, listOf(Trait.Hdr(HdrFormat.HDR10_PLUS))),
    HI10P(FormatSection.PICTURE, listOf(Trait.Hi10p)),
    INTERLACED(FormatSection.PICTURE, listOf(Trait.Interlaced)),
    THREE_D(FormatSection.PICTURE, listOf(Trait.Flag(StreamFlag.THREE_D))),
    HIGH_FRAME_RATE(FormatSection.PICTURE, listOf(Trait.HighFrameRate)),
    AI_UPSCALE(FormatSection.PICTURE, listOf(Trait.Flag(StreamFlag.AI_UPSCALE))),
    IMAX_OPEN_MATTE(FormatSection.PICTURE, listOf(Trait.Flag(StreamFlag.IMAX), Trait.Flag(StreamFlag.OPEN_MATTE))),

    CAM(FormatSection.FILE, listOf(Trait.Source(SourceType.CAM), Trait.Source(SourceType.TELESYNC), Trait.Source(SourceType.SCREENER))),
    DISC_IMAGE(FormatSection.FILE, listOf(Trait.Flag(StreamFlag.DISC_IMAGE))),
    HARDCODED_SUBS(FormatSection.FILE, listOf(Trait.Flag(StreamFlag.HARDCODED_SUBS))),
    SAMPLE(FormatSection.FILE, listOf(Trait.Flag(StreamFlag.SAMPLE))),
    ORIGINAL_LANGUAGE(FormatSection.FILE, listOf(Trait.OriginalLanguage)),
    EXTENDED(FormatSection.FILE, listOf(Trait.Flag(StreamFlag.EXTENDED)));

    val isSafety: Boolean get() = traits.all { it in FormatsCompiler.SAFETY_TRAITS }

    companion object {
        fun of(section: FormatSection): List<FormatLine> = entries.filter { it.section == section }
    }
}

/** What this TV did with a format in the Format check, shown under the line. */
enum class DeviceNote { PLAYS, PLAYS_SLOWLY, FAILS, NOT_CHECKED, PASSES_THROUGH, DECODED, PLAYS_AS_HDR10, NONE }

/** How Arc already treats a format on this TV, before any choice. */
enum class TvHandling { NORMAL, LOWER_FOR_TV, HIDDEN_FOR_TV }

data class FormatVerdict(val note: DeviceNote, val handling: TvHandling) {
    /** Choices a line can step through; a format this TV can't play takes none, one it plays slowly can't be preferred. */
    val allowed: List<Choice>
        get() = when (handling) {
            TvHandling.HIDDEN_FOR_TV -> emptyList()
            TvHandling.LOWER_FOR_TV -> listOf(Choice.DONT_MIND, Choice.NEVER)
            TvHandling.NORMAL -> Choice.entries
        }
}

object FormatVerdicts {
    fun of(line: FormatLine, device: DeviceFacts): FormatVerdict = when (line.section) {
        FormatSection.VIDEO -> codec((line.traits.single() as Trait.Codec).codec, device)
        FormatSection.SOUND -> sound(line, device)
        FormatSection.PICTURE -> picture(line, device)
        FormatSection.FILE -> FormatVerdict(DeviceNote.NONE, TvHandling.NORMAL)
    }

    private fun verdictNote(verdict: CodecVerdict): FormatVerdict = when (verdict) {
        CodecVerdict.PLAYS -> FormatVerdict(DeviceNote.PLAYS, TvHandling.NORMAL)
        CodecVerdict.SLOW -> FormatVerdict(DeviceNote.PLAYS_SLOWLY, TvHandling.LOWER_FOR_TV)
        CodecVerdict.FAILS -> FormatVerdict(DeviceNote.FAILS, TvHandling.HIDDEN_FOR_TV)
        CodecVerdict.NOT_CHECKED -> FormatVerdict(DeviceNote.NOT_CHECKED, TvHandling.NORMAL)
    }

    private fun codec(codec: VideoCodec, device: DeviceFacts): FormatVerdict = verdictNote(device.verdict(codec))

    private fun sound(line: FormatLine, device: DeviceFacts): FormatVerdict {
        if (line == FormatLine.STEREO) return FormatVerdict(DeviceNote.NONE, TvHandling.NORMAL)
        if (!device.known) return FormatVerdict(DeviceNote.NOT_CHECKED, TvHandling.NORMAL)
        val formats = line.traits.map { (it as Trait.Audio).format }
        val passes = formats.any { it in device.passthrough }
        return FormatVerdict(if (passes) DeviceNote.PASSES_THROUGH else DeviceNote.DECODED, TvHandling.NORMAL)
    }

    private fun picture(line: FormatLine, device: DeviceFacts): FormatVerdict = when (line) {
        FormatLine.HDR10_PLUS -> when {
            !device.known -> FormatVerdict(DeviceNote.NOT_CHECKED, TvHandling.NORMAL)
            HdrFormat.HDR10_PLUS in device.hdr -> FormatVerdict(DeviceNote.PLAYS, TvHandling.NORMAL)
            else -> FormatVerdict(DeviceNote.PLAYS_AS_HDR10, TvHandling.NORMAL)
        }
        FormatLine.HI10P -> verdictNote(device.hi10p)
        else -> FormatVerdict(DeviceNote.NONE, TvHandling.NORMAL)
    }
}

/** The value a line shows and the next one OK steps to. */
object FormatChoices {
    fun lineChoice(line: FormatLine, style: ViewingStyle, formats: FormatsSettings): Choice =
        traitsChoice(line.traits, style, formats)

    fun traitsChoice(traits: List<Trait>, style: ViewingStyle, formats: FormatsSettings): Choice {
        val each = traits.map { FormatsCompiler.effectiveChoice(it, style, formats) }
        return each.firstOrNull { it != Choice.DONT_MIND } ?: Choice.DONT_MIND
    }

    fun next(current: Choice, allowed: List<Choice> = Choice.entries): Choice? {
        if (allowed.isEmpty()) return null
        val at = allowed.indexOf(current)
        return allowed[(at + 1).mod(allowed.size)]
    }

    /** Saves a line's new choice; a choice equal to what the style gives is not stored, so later style changes still apply. */
    fun set(traits: List<Trait>, choice: Choice, style: ViewingStyle, formats: FormatsSettings): FormatsSettings =
        traits.fold(formats) { settings, trait ->
            val fromStyle = FormatsCompiler.effectiveChoice(trait, style, settings.withChoice(trait, null))
            settings.withChoice(trait, if (choice == fromStyle) null else choice)
        }
}
