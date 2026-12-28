package com.nuvio.tv

import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import com.nuvio.tv.ui.navigation.Screen

/**
 * The launcher icons are subclasses of [MainActivity], and singleTop only reuses an activity of the
 * same class, so a TV channel card or a nuvio:// link can start a second main screen next to the
 * one already open. A new screen hands its intent to the open one and closes instead.
 */
internal class OpenScreen(val sameTask: Boolean, val taskRoot: Boolean, val enabled: Boolean)

internal sealed interface Handover {
    data object Keep : Handover
    data class SendTo(val index: Int) : Handover
    data class CloseOthers(val indexes: List<Int>) : Handover
}

internal fun planHandover(restored: Boolean, alreadyHandedOver: Boolean, open: List<OpenScreen>): Handover {
    if (restored || alreadyHandedOver || open.isEmpty()) return Handover.Keep
    val target = open.indexOfFirst { it.enabled && it.sameTask }.takeIf { it >= 0 }
        ?: open.indexOfFirst { it.enabled && it.taskRoot }.takeIf { it >= 0 }
    if (target != null) return Handover.SendTo(target)
    val stale = open.indices.filter { !open[it].enabled }
    return if (stale.isEmpty()) Handover.Keep else Handover.CloseOthers(stale)
}

internal const val EXTRA_HANDED_OVER = "com.nuvio.tv.extra.HANDED_OVER"

/**
 * A details link opens a new details page unless that same title is already on top. Navigating
 * single-top to the details route would only swap the arguments of an open details page, which
 * keeps showing its old title.
 */
internal fun detailLinkAlreadyShown(
    route: String?,
    itemId: String?,
    itemType: String?,
    linkId: String,
    linkType: String
): Boolean = route == com.nuvio.tv.ui.navigation.Screen.Detail.route &&
    itemId == linkId &&
    itemType.equals(linkType, ignoreCase = true)

internal fun NavHostController.playerOpen(): Boolean =
    runCatching { getBackStackEntry(Screen.Player.route) }.isSuccess

/**
 * A link from outside can arrive over an open film. Left underneath, that player keeps the box's sound output, and
 * the next film gets no Dolby, DTS or TrueHD; so it closes, as on every way from the player to another title in Arc.
 */
internal fun NavOptionsBuilder.closePlayer(open: Boolean) {
    if (open) popUpTo(Screen.Player.route) { inclusive = true }
}
