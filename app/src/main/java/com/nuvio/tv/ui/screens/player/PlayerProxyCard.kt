package com.nuvio.tv.ui.screens.player

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.tv.core.network.ProxyProblem
import com.nuvio.tv.core.network.ProxySettings

internal object ProxyCardRule {
    /** Only a card that blames the connection gives way to the proxy card; a decoder or file card stays. */
    fun replaces(cause: PlayerErrorCause?): Boolean =
        cause == null || cause == PlayerErrorCause.ServerUnreachable || cause == PlayerErrorCause.ServerSilent
}

internal fun proxyFailedCard(
    context: Context,
    problem: ProxyProblem,
    settings: ProxySettings,
    source: String?,
    fromWatchdog: Boolean
): PlayerErrorCard {
    val address = "${settings.kind.label} ${settings.address}"
    val (title, message) = when (problem) {
        ProxyProblem.UNREACHABLE -> R.string.player_error_card_proxy_unreachable_title to
            context.getString(R.string.player_error_card_proxy_unreachable, address)
        ProxyProblem.REJECTED -> R.string.player_error_card_proxy_rejected_title to
            context.getString(R.string.player_error_card_proxy_rejected, address)
        ProxyProblem.MPV_SOCKS -> R.string.player_error_card_proxy_mpv_title to
            context.getString(R.string.player_error_card_proxy_mpv)
    }
    return PlayerErrorCard(
        PlayerErrorCause.ProxyFailed,
        context.getString(title),
        message,
        PlayerErrorCauses.factsLine(source, address),
        fromWatchdog
    )
}
