package com.nuvio.tv.data.mediaserver.silo

import com.nuvio.tv.data.mediaserver.ServerConnection

/**
 * Silo connections saved through Silo's Jellyfin-compatible address, the way Arc connected to Silo before it used
 * Silo's own sign-in. They stay in the list with their choices until the viewer switches them or removes them,
 * but nothing loads from them any more.
 */
object LegacySilo {
    const val ID = "silo"
    const val DISPLAY_NAME = "Silo"

    fun isLegacy(connection: ServerConnection): Boolean = connection.providerId == ID

    /** The notice shows once for each profile that still has such a connection. */
    fun needsNotice(connections: List<ServerConnection>, profileId: Int?, shownProfiles: Set<String>): Boolean =
        profileId != null && profileId.toString() !in shownProfiles && connections.any(::isLegacy)
}
