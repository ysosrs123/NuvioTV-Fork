package com.nuvio.tv.core.streamrules

/** One line under "Lists in use". Anime covers both anime lists; the German and French lists follow the audio language. */
enum class TrustedLine(val lists: Set<TrustedList>) {
    REMUX(setOf(TrustedList.REMUX)),
    UHD_BLURAY(setOf(TrustedList.UHD_BLURAY)),
    HD_BLURAY(setOf(TrustedList.HD_BLURAY)),
    WEB(setOf(TrustedList.WEB)),
    ASIAN(setOf(TrustedList.ASIAN)),
    ANIME(setOf(TrustedList.ANIME_BLURAY, TrustedList.ANIME_WEB)),
    GOOD_SMALL_FILES(setOf(TrustedList.GOOD_SMALL_FILES));

    /** Asian and Anime join for the titles they fit, whatever the style. */
    val byTitle: Boolean get() = this == ASIAN || this == ANIME
}

data class TrustedLineState(val line: TrustedLine, val usedByStyle: Boolean, val on: Boolean)

/** A group as "See the groups" shows it: the line it belongs to and its tier there, 1 being the best. */
data class TrustedGroupEntry(val name: String, val line: TrustedLine, val list: TrustedList, val tier: Int)

object TrustedLines {
    fun states(style: ViewingStyle, settings: TrustedSettings): List<TrustedLineState> {
        val styleLists = TrustedGroups.styleLists(style)
        return TrustedLine.entries.map { line ->
            val used = style != ViewingStyle.CUSTOM && (line.byTitle || line.lists.any { it in styleLists })
            val switchedOff = line.lists.all { it in settings.switchedOff }
            TrustedLineState(line, used, settings.enabled && used && !switchedOff)
        }
    }

    /** Switching a line off switches off every list it covers; on switches them all back. */
    fun switchedOff(settings: TrustedSettings, line: TrustedLine, off: Boolean): Set<TrustedList> =
        if (off) settings.switchedOff + line.lists else settings.switchedOff - line.lists

    /** Every group of the lines in use, best tier first, each group once under its first line. */
    fun groups(states: List<TrustedLineState>): List<TrustedGroupEntry> {
        val seen = HashSet<String>()
        val out = ArrayList<TrustedGroupEntry>()
        states.filter { it.on }.forEach { state ->
            state.line.lists.forEach { list ->
                tiersOf(list).forEachIndexed { index, names ->
                    names.forEach { name -> if (seen.add(name.lowercase())) out += TrustedGroupEntry(name, state.line, list, index + 1) }
                }
            }
        }
        return out.sortedWith(compareBy<TrustedGroupEntry> { it.tier }.thenBy { it.line.ordinal }.thenBy { it.name.lowercase() })
    }

    val LOW_QUALITY_GROUPS: List<String> get() = TrustedGroupsData.LOW_QUALITY

    private fun tiersOf(list: TrustedList): List<List<String>> =
        if (list == TrustedList.GOOD_SMALL_FILES) TrustedGroupsData.GOOD_SMALL_FILES else TrustedGroupsData.TIERS[list].orEmpty()

    /** "Known for low quality" steps Push down, Hide, Don't mind. */
    fun nextLowQuality(current: Choice?): Choice? = when (current) {
        null, Choice.PREFER, Choice.MUST -> Choice.NEVER
        Choice.NEVER -> Choice.DONT_MIND
        Choice.DONT_MIND -> null
    }
}
