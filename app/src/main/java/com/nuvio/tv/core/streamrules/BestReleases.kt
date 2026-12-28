package com.nuvio.tv.core.streamrules

import com.nuvio.tv.domain.model.Stream

enum class BestMatch { RELEASE, GROUP }

/**
 * One release SeaDex lists as best for a title. [group] is null when only the exact release counts (no group name, or
 * a release that leaves episodes out). [needs] holds the picture formats without which it looks wrong.
 * [alternative] marks one SeaDex lists as a good alternative rather than the best.
 */
data class BestRelease(
    val group: String?,
    val infoHash: String?,
    val resolution: Int?,
    val source: SourceType,
    val needs: Set<HdrFormat> = emptySet(),
    val alternative: Boolean = false
)

/** What SeaDex lists as best for one title. [fileNames] are as [fileKey] writes them. */
class BestReleases(val releases: List<BestRelease>, private val fileNames: Map<String, BestRelease>) {
    private val hash = 31 * releases.hashCode() + fileNames.keys.hashCode()

    fun match(stream: Stream, traits: StreamTraits, device: DeviceFacts): BestMatch? = matchAmong(stream, traits, device, alternative = false)

    /** The same match against the releases SeaDex lists as alternatives. */
    fun alternativeMatch(stream: Stream, traits: StreamTraits, device: DeviceFacts): BestMatch? = matchAmong(stream, traits, device, alternative = true)

    /** Only what SeaDex lists as best; null when that is nothing. */
    fun withoutAlternatives(): BestReleases? {
        if (releases.none { it.alternative }) return this
        val best = releases.filter { !it.alternative }
        if (best.isEmpty()) return null
        return BestReleases(best, fileNames.filterValues { !it.alternative })
    }

    private fun matchAmong(stream: Stream, traits: StreamTraits, device: DeviceFacts, alternative: Boolean): BestMatch? {
        val among = releases.filter { it.alternative == alternative }
        if (among.isEmpty()) return null
        val exact = exactMatch(stream, among)
        if (exact != null) return BestMatch.RELEASE.takeIf { exact.suits(device) }
        val group = traits.group?.let(::groupKey) ?: return null
        return BestMatch.GROUP.takeIf {
            among.any { best ->
                best.group == group && best.suits(device) && sameResolution(best.resolution, traits.resolution) && sameKind(best.source, traits.source)
            }
        }
    }

    private fun exactMatch(stream: Stream, among: List<BestRelease>): BestRelease? {
        val infoHash = stream.getEffectiveInfoHash()?.lowercase()
        if (infoHash != null) among.firstOrNull { it.infoHash == infoHash }?.let { return it }
        val resolve = stream.clientResolve
        return sequenceOf(stream.behaviorHints?.filename, resolve?.filename, resolve?.stream?.raw?.filename)
            .filterNotNull().firstNotNullOfOrNull { name -> fileKey(name)?.let { fileNames[it] }?.takeIf { it in among } }
    }

    private fun BestRelease.suits(device: DeviceFacts): Boolean =
        needs.isEmpty() || !device.known || needs.any { it in device.hdr }

    private fun sameResolution(best: Int?, stream: Int?): Boolean = best == null || stream == null || best == stream

    private fun sameKind(best: SourceType, stream: SourceType): Boolean = when {
        best == SourceType.UNKNOWN || stream == SourceType.UNKNOWN -> true
        best == SourceType.WEB_DL -> stream == SourceType.WEB_DL || stream == SourceType.WEBRIP
        else -> best == stream
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is BestReleases && hash == other.hash && releases == other.releases && fileNames.keys == other.fileNames.keys

    override fun hashCode(): Int = hash

    companion object {
        private val EXTENSION = Regex("\\.[a-z0-9]{2,4}$")

        /** A group's name without the brackets and dashes sites write around it; null when nothing is left. */
        fun groupKey(name: String): String? = name.lowercase().filter { it.isLetterOrDigit() }.takeIf { it.isNotEmpty() }

        /** A file name without folder, extension and punctuation, so "A.B-C.mkv" and "A B C" are the same file. */
        fun fileKey(name: String): String? {
            val file = name.substringAfterLast('/').substringAfterLast('\\').trim().lowercase()
            return EXTENSION.replace(file, "").filter { it.isLetterOrDigit() }.takeIf { it.length >= MIN_FILE_KEY }
        }

        /** Shorter names ("01.mkv") are shared by unrelated releases. */
        private const val MIN_FILE_KEY = 12
    }
}

/** The title a stream is being chosen for, as the screens know it. */
data class TitleRef(
    val type: String?,
    val contentId: String?,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val anime: Boolean,
    /** As the screen shows it. */
    val name: String? = null,
    val originalLanguage: String? = null
) {
    companion object {
        /** [anime] also counts a Japanese animation, since many catalogues have no Anime genre; Simkl confirms it. */
        fun of(type: String?, contentId: String?, videoId: String?, season: Int?, episode: Int?, genres: Collection<String>?, language: String?,
               name: String? = null): TitleRef =
            TitleRef(
                type, contentId, videoId, season, episode,
                anime = TitleKind.isAnime(type, genres, videoId) || TitleKind.isAnime(null, null, contentId) || TitleKind.isJapaneseAnimation(genres, language),
                name = name,
                originalLanguage = language
            )
    }
}
