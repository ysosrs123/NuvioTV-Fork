package com.nuvio.tv.core.streamrules

enum class TrustedList {
    REMUX, UHD_BLURAY, HD_BLURAY, WEB, ASIAN, ANIME_BLURAY, ANIME_WEB,
    GERMAN_REMUX, GERMAN_BLURAY, GERMAN_WEB, FRENCH_REMUX, FRENCH_UHD_BLURAY, FRENCH_HD_BLURAY, FRENCH_WEB,
    GOOD_SMALL_FILES
}

/**
 * The viewer's trusted-groups settings: on or off, lists switched off by hand, and what happens to groups known
 * for low quality (DONT_MIND leaves them, PREFER is treated as DONT_MIND, NEVER hides them, anything else pushes
 * them down). [topGroupsFirst] plays the highest tier group any source has before anything else.
 */
data class TrustedSettings(
    val enabled: Boolean = true,
    val switchedOff: Set<TrustedList> = emptySet(),
    val lowQuality: Choice? = null,
    val topGroupsFirst: Boolean = false
)

data class TrustedVerdict(val list: TrustedList?, val tier: Int, val lowQuality: Boolean, val fallback: Boolean)

/** Which lists apply, and the tier a stream's group holds in the list for its own kind of release. */
object TrustedGroups {
    private val tierIndex: Map<TrustedList, Map<String, Int>> = buildMap {
        TrustedGroupsData.TIERS.forEach { (list, tiers) -> put(list, index(tiers)) }
        put(TrustedList.GOOD_SMALL_FILES, index(TrustedGroupsData.GOOD_SMALL_FILES))
    }
    private val lowQuality: Set<String> = TrustedGroupsData.LOW_QUALITY.mapTo(HashSet()) { it.lowercase() }
    private val fallback: Set<String> = TrustedGroupsData.FALLBACK_GROUPS.mapTo(HashSet()) { it.lowercase() }

    private fun index(tiers: List<List<String>>): Map<String, Int> {
        val out = HashMap<String, Int>()
        tiers.forEachIndexed { tier, groups -> groups.forEach { out.putIfAbsent(it.lowercase(), tier + 1) } }
        return out
    }

    /** The lists a style draws on, before language and title add theirs. */
    fun styleLists(style: ViewingStyle): Set<TrustedList> = when (style) {
        ViewingStyle.HOME_CINEMA -> setOf(TrustedList.REMUX, TrustedList.UHD_BLURAY)
        ViewingStyle.STREAMING_4K -> setOf(TrustedList.UHD_BLURAY, TrustedList.WEB)
        ViewingStyle.HD_1080 -> setOf(TrustedList.HD_BLURAY, TrustedList.WEB, TrustedList.GOOD_SMALL_FILES)
        ViewingStyle.DATA_SAVER, ViewingStyle.LOW_POWER -> setOf(TrustedList.GOOD_SMALL_FILES, TrustedList.WEB)
        ViewingStyle.ANIME -> setOf(TrustedList.ANIME_BLURAY, TrustedList.ANIME_WEB)
        ViewingStyle.RECOMMENDED, ViewingStyle.QUICK_START ->
            setOf(TrustedList.REMUX, TrustedList.UHD_BLURAY, TrustedList.HD_BLURAY, TrustedList.WEB)
        ViewingStyle.CUSTOM -> emptySet()
    }

    /** Every list in use for this title. [listensTo] are the viewer's languages, null when they are not known. */
    fun listsInUse(
        style: ViewingStyle,
        settings: TrustedSettings,
        originalLanguage: String?,
        anime: Boolean,
        listensTo: Set<String>? = null
    ): Set<TrustedList> {
        if (!settings.enabled || style == ViewingStyle.CUSTOM) return emptySet()
        val lists = styleLists(style).toMutableSet()
        if (anime) lists += setOf(TrustedList.ANIME_BLURAY, TrustedList.ANIME_WEB)
        if (originalLanguage in ASIAN_LANGUAGES) lists += TrustedList.ASIAN
        lists += regionalLists(listensTo)
        return lists - settings.switchedOff
    }

    /**
     * Every TRaSH list that fits the title, whatever the style uses, for Top release groups first. Arc's own good
     * small files list is not a TRaSH tier list and stays out; lists the viewer switched off stay off.
     */
    fun topLists(settings: TrustedSettings, originalLanguage: String?, anime: Boolean, listensTo: Set<String>? = null): Set<TrustedList> {
        val lists = mutableSetOf(TrustedList.REMUX, TrustedList.UHD_BLURAY, TrustedList.HD_BLURAY, TrustedList.WEB)
        if (anime) lists += setOf(TrustedList.ANIME_BLURAY, TrustedList.ANIME_WEB)
        if (originalLanguage in ASIAN_LANGUAGES) lists += TrustedList.ASIAN
        lists += regionalLists(listensTo)
        return lists - settings.switchedOff
    }

    /** Groups known for German or French sound say nothing to a viewer who listens to neither. */
    private fun regionalLists(listensTo: Set<String>?): Set<TrustedList> = buildSet {
        if (listensTo == null || "de" in listensTo) addAll(GERMAN_LISTS)
        if (listensTo == null || "fr" in listensTo) addAll(FRENCH_LISTS)
    }

    fun verdict(traits: StreamTraits, lists: Set<TrustedList>): TrustedVerdict {
        val group = traits.group?.lowercase() ?: return TrustedVerdict(null, 0, false, false)
        val low = group in lowQuality
        val candidates = candidateLists(traits).filter { it in lists }
        for (list in candidates) {
            val tier = tierIndex[list]?.get(group) ?: continue
            return TrustedVerdict(list, tier, low, false)
        }
        return TrustedVerdict(null, 0, low, group in fallback)
    }

    /** The lists that judge this kind of release, most specific first: regional, then anime and Asian, then the main one. */
    private fun candidateLists(traits: StreamTraits): List<TrustedList> {
        val out = ArrayList<TrustedList>(4)
        val german = "de" in traits.languages
        val french = "fr" in traits.languages
        val uhd = (traits.resolution ?: 0) >= 2160
        when (traits.source) {
            SourceType.REMUX -> {
                if (german) out += TrustedList.GERMAN_REMUX
                if (french) out += TrustedList.FRENCH_REMUX
                out += TrustedList.ANIME_BLURAY
                out += TrustedList.ASIAN
                out += TrustedList.REMUX
            }
            SourceType.BLURAY -> {
                if (german) out += TrustedList.GERMAN_BLURAY
                if (french) out += if (uhd) TrustedList.FRENCH_UHD_BLURAY else TrustedList.FRENCH_HD_BLURAY
                out += TrustedList.ANIME_BLURAY
                out += TrustedList.ASIAN
                out += if (uhd) TrustedList.UHD_BLURAY else TrustedList.HD_BLURAY
                out += TrustedList.GOOD_SMALL_FILES
            }
            SourceType.WEB_DL, SourceType.WEBRIP -> {
                if (german) out += TrustedList.GERMAN_WEB
                if (french) out += TrustedList.FRENCH_WEB
                out += TrustedList.ANIME_WEB
                out += TrustedList.ASIAN
                out += TrustedList.WEB
                out += TrustedList.GOOD_SMALL_FILES
            }
            else -> {
                out += TrustedList.ANIME_WEB
                out += TrustedList.GOOD_SMALL_FILES
            }
        }
        return out
    }

    private val GERMAN_LISTS = setOf(TrustedList.GERMAN_REMUX, TrustedList.GERMAN_BLURAY, TrustedList.GERMAN_WEB)
    private val FRENCH_LISTS =
        setOf(TrustedList.FRENCH_REMUX, TrustedList.FRENCH_UHD_BLURAY, TrustedList.FRENCH_HD_BLURAY, TrustedList.FRENCH_WEB)
    private val ASIAN_LANGUAGES = setOf("ja", "ko", "zh")
}
