package com.nuvio.tv.ui.screens.stream

import androidx.compose.runtime.Composable
import com.nuvio.tv.core.streamrules.RankedList
import com.nuvio.tv.core.streamrules.RankedStream
import com.nuvio.tv.core.streamrules.RecentStreamFacts
import com.nuvio.tv.ui.screens.settings.streamchoice.StreamCardRulesMenu

/**
 * What a long press on a stream card opens ("Prefer this group", "Never this group"). While [menu] is null a long
 * press does nothing and OK keeps working as before.
 */
internal object StreamCardLongPress {
    val menu: (@Composable (ranked: RankedStream, onDismiss: () -> Unit) -> Unit)? =
        { ranked, onDismiss -> StreamCardRulesMenu(ranked, onDismiss) }

    /** Told about every ranking of a title's whole list, newest last. */
    val onRanked: ((RankedList) -> Unit)? = RecentStreamFacts::record
}
