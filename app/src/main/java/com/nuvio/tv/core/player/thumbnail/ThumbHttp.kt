package com.nuvio.tv.core.player.thumbnail

import com.nuvio.tv.ui.screens.player.PlaybackConnectionEventListener
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import com.nuvio.tv.ui.screens.player.ServerLinkInterceptor
import okhttp3.OkHttpClient

/** Playback's client (HTTP/1.1); thumbnail reads may reuse its idle connections but never share one at the same time. */
internal fun thumbnailHttpClient(headers: Map<String, String>): OkHttpClient {
    val playback = PlayerPlaybackNetworking.createHttpClient(headers)
    return playback.newBuilder()
        .eventListenerFactory { call -> playback.eventListenerFactory.create(call).also { (it as? PlaybackConnectionEventListener)?.blames = false } }
        .apply { interceptors().replaceAll { if (it is ServerLinkInterceptor) ServerLinkInterceptor(background = true) else it } }
        .build()
}
