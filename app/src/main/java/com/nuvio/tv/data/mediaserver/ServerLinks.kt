package com.nuvio.tv.data.mediaserver

import okhttp3.HttpUrl

/**
 * Where the film behind the player's address [key] is read now. [replaced] is true once a new session took over
 * behind that address; [headers] are then the new session's.
 */
class ServerLink(val key: String, val url: HttpUrl, val headers: Map<String, String>, val replaced: Boolean)

interface ServerLinkSource {
    /** The link behind an address the player asks for; null when it is not a media server's plain file. */
    fun link(url: HttpUrl): ServerLink?

    /** Where a subtitle of a session that was replaced is now; null for any other address. */
    fun subtitleLink(url: HttpUrl): ServerLink?

    /**
     * The link of a new session after the server closed [link]'s; null when there is none to play on with. A
     * [background] read never opens one while the film is paused: it would hold a stream slot for nobody.
     */
    suspend fun renewedLink(link: ServerLink, background: Boolean = false): ServerLink?

    /** Notes the file's length as [link] answers it. False when it is not the file that was playing. */
    fun onLength(link: ServerLink, totalBytes: Long): Boolean
}

/** Gives the player's network client the media server sessions behind its links. */
object ServerLinks {
    @Volatile
    var source: ServerLinkSource? = null
}
