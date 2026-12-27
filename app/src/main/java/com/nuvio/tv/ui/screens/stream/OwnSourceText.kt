package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.debrid.DebridStreamFormatterDefaults
import com.nuvio.tv.core.streamrules.Aggregators
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.SourceChipItem

/** A layout the viewer made for the text of Arc's own debrid, Usenet and, if they asked for it, server results. */
internal data class OwnSourceLayout(val set: Boolean = false, val servers: Boolean = false) {
    fun writes(stream: Stream): Boolean = set &&
        (stream.isDirectDebrid() || stream.debridCacheStatus != null || stream.builtInUsenetRank != null || servers && stream.serverTarget != null)

    companion object {
        fun of(settings: DebridSettings) = OwnSourceLayout(
            set = settings.streamNameTemplate != DebridStreamFormatterDefaults.NAME_TEMPLATE ||
                settings.streamDescriptionTemplate != DebridStreamFormatterDefaults.DESCRIPTION_TEMPLATE,
            servers = settings.formatServerResults
        )
    }
}

/**
 * Whose text stays on its card until the viewer chooses between the cards: a layout made in Arc, and [addons] that write
 * their own, which are AIOStreams under any name and those set to decide for themselves, whatever the viewing style.
 */
internal data class OwnSourceText(val layout: OwnSourceLayout = OwnSourceLayout(), val addons: Set<String> = emptySet()) {
    fun keeps(stream: Stream): Boolean = keeps(stream.addonName) || layout.writes(stream)
    fun keeps(addon: String): Boolean = addon in addons || Aggregators.isAioStreams(addon)
}

/**
 * Whether the page is laid out for tidy cards: when any source asked, whatever it finds, would get one. Null until the
 * sources are known. The page keeps its first answer for the visit, so a source that finds nothing can't change it.
 * With a layout made in Arc only the sources themselves tell: a name such as "TorBox" doesn't show that its text stays.
 */
internal fun pageHasTidyCards(own: OwnSourceText, all: List<Stream>, chips: List<SourceChipItem>): Boolean? =
    when {
        all.isEmpty() && (own.layout.set || chips.isEmpty()) -> null
        own.layout.set -> all.any { !own.keeps(it) }
        else -> chips.any { !own.keeps(it.name) } || all.any { !own.keeps(it) }
    }
