package com.nuvio.tv.core.streamrules

/** Scores for each viewing style. Choices on top of these come from the preset tables and the viewer. */
data class StyleWeights(
    val resolution: Map<Int, Int>,
    val source: Map<SourceType, Int>,
    val dolbyVision: Int,
    val hdr10: Int,
    val sdr: Int,
    val lossless: Int,
    val surround: Int,
    val stereo: Int,
    val atmos: Int,
    val ready: Int,
    val sizePenaltyPerGb: Double = 0.0,
    val efficientCodec: Int = 0,
    val maxMbps: Double? = null,
    val ceiling: Double = StreamRules.DEFAULT_CEILING
) {
    fun resolutionScore(p: Int?): Int = when {
        p == null -> resolution[0] ?: 0
        p >= 2160 -> resolution[2160] ?: 0
        p >= 1080 -> resolution[1080] ?: 0
        p >= 720 -> resolution[720] ?: 0
        else -> resolution[480] ?: 0
    }
}

object StylePresets {
    private val sourceDefault = mapOf(
        SourceType.REMUX to 16, SourceType.BLURAY to 18, SourceType.WEB_DL to 16, SourceType.WEBRIP to 6,
        SourceType.HDTV to 4, SourceType.DVD to 2, SourceType.UNKNOWN to 4,
        SourceType.CAM to -40, SourceType.TELESYNC to -40, SourceType.SCREENER to -30
    )

    fun weights(style: ViewingStyle): StyleWeights = when (style) {
        ViewingStyle.RECOMMENDED, ViewingStyle.CUSTOM -> StyleWeights(
            resolution = mapOf(2160 to 40, 1080 to 28, 720 to 10, 480 to 2), source = sourceDefault,
            dolbyVision = 14, hdr10 = 10, sdr = 0, lossless = 12, surround = 8, stereo = 2, atmos = 6, ready = 8
        )
        ViewingStyle.HOME_CINEMA -> StyleWeights(
            resolution = mapOf(2160 to 40, 1080 to 22, 720 to 0, 480 to 0),
            source = sourceDefault + mapOf(SourceType.REMUX to 30, SourceType.WEB_DL to 8, SourceType.WEBRIP to 0),
            dolbyVision = 16, hdr10 = 12, sdr = 0, lossless = 22, surround = 6, stereo = 0, atmos = 8, ready = 4, ceiling = 0.8
        )
        ViewingStyle.STREAMING_4K -> StyleWeights(
            resolution = mapOf(2160 to 40, 1080 to 22, 720 to 5, 480 to 0),
            source = sourceDefault + mapOf(SourceType.REMUX to 6, SourceType.BLURAY to 14, SourceType.WEB_DL to 18),
            dolbyVision = 16, hdr10 = 12, sdr = 0, lossless = 8, surround = 10, stereo = 2, atmos = 8, ready = 8, maxMbps = 40.0
        )
        ViewingStyle.HD_1080 -> StyleWeights(
            resolution = mapOf(2160 to 14, 1080 to 40, 720 to 18, 480 to 4),
            source = sourceDefault + mapOf(SourceType.REMUX to 8),
            dolbyVision = 2, hdr10 = 2, sdr = 6, lossless = 6, surround = 9, stereo = 4, atmos = 2, ready = 8, maxMbps = 20.0
        )
        ViewingStyle.DATA_SAVER -> StyleWeights(
            resolution = mapOf(2160 to 0, 1080 to 30, 720 to 24, 480 to 8),
            source = sourceDefault + mapOf(SourceType.REMUX to 0, SourceType.BLURAY to 10, SourceType.WEBRIP to 8),
            dolbyVision = 0, hdr10 = 0, sdr = 4, lossless = 0, surround = 6, stereo = 8, atmos = 0, ready = 8,
            sizePenaltyPerGb = 1.0, efficientCodec = 10, maxMbps = 8.0
        )
        ViewingStyle.LOW_POWER -> StyleWeights(
            resolution = mapOf(2160 to 30, 1080 to 32, 720 to 12, 480 to 4),
            source = sourceDefault + mapOf(SourceType.REMUX to 2),
            dolbyVision = 10, hdr10 = 10, sdr = 4, lossless = -2, surround = 10, stereo = 6, atmos = 2, ready = 8, maxMbps = 40.0
        )
        ViewingStyle.QUICK_START -> StyleWeights(
            resolution = mapOf(2160 to 24, 1080 to 26, 720 to 4, 480 to 0),
            source = sourceDefault + mapOf(SourceType.REMUX to 4, SourceType.BLURAY to 12, SourceType.WEB_DL to 14),
            dolbyVision = 4, hdr10 = 4, sdr = 2, lossless = 2, surround = 4, stereo = 4, atmos = 0, ready = 30, sizePenaltyPerGb = 0.6
        )
        ViewingStyle.ANIME -> StyleWeights(
            resolution = mapOf(2160 to 30, 1080 to 34, 720 to 14, 480 to 2),
            source = sourceDefault + mapOf(SourceType.REMUX to 10, SourceType.WEBRIP to 10),
            dolbyVision = 6, hdr10 = 6, sdr = 4, lossless = 6, surround = 6, stereo = 6, atmos = 2, ready = 8
        )
    }

    /** Choices every non-custom style starts with; the viewer's own choices are laid over them. */
    fun defaultChoices(style: ViewingStyle): Map<Trait, Choice> {
        if (style == ViewingStyle.CUSTOM) return emptyMap()
        val base = mutableMapOf<Trait, Choice>(
            Trait.Source(SourceType.CAM) to Choice.NEVER,
            Trait.Source(SourceType.TELESYNC) to Choice.NEVER,
            Trait.Source(SourceType.SCREENER) to Choice.NEVER,
            Trait.Flag(StreamFlag.SAMPLE) to Choice.NEVER,
            Trait.Flag(StreamFlag.DISC_IMAGE) to Choice.NEVER,
            // Half-SBS and fake 4K made from a smaller copy: never what a viewer means by the best picture.
            Trait.Flag(StreamFlag.THREE_D) to Choice.NEVER,
            Trait.Flag(StreamFlag.AI_UPSCALE) to Choice.NEVER
        )
        when (style) {
            ViewingStyle.LOW_POWER -> base[Trait.Hi10p] = Choice.NEVER
            ViewingStyle.DATA_SAVER -> base[Trait.Source(SourceType.REMUX)] = Choice.NEVER
            ViewingStyle.QUICK_START -> base[Trait.ReadyToPlay] = Choice.PREFER
            ViewingStyle.ANIME -> base[Trait.Flag(StreamFlag.MULTI)] = Choice.PREFER
            else -> Unit
        }
        return base
    }
}
