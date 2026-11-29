package com.nuvio.tv.core.torrent

import androidx.compose.runtime.Immutable

@Immutable
sealed class TorrentState {
    data object Idle : TorrentState()

    data class Connecting(
        val phase: String = "starting_engine",
        val downloadSpeed: Long = 0L,
        val uploadSpeed: Long = 0L,
        val peers: Int = 0,
        val seeds: Int = 0
    ) : TorrentState()

    data class Streaming(
        val localUrl: String,
        val downloadSpeed: Long,
        val uploadSpeed: Long,
        val peers: Int,
        val seeds: Int,
        val bufferProgress: Float,
        val totalProgress: Float,
        val downloadedBytes: Long = 0L,
        val verifiedBytes: Long = 0L,
        val deliveredBytes: Long = 0L,
        /** The engine is working on this torrent alone, so its download total is this torrent's. */
        val soleActiveTorrent: Boolean = false
    ) : TorrentState() {
        val loadedBytes: Long
            get() = maxOf(downloadedBytes, deliveredBytes)

        /** This stream's own data: the engine-wide download total only counts while no other torrent is active. */
        val ownLoadedBytes: Long
            get() = maxOf(verifiedBytes, deliveredBytes, if (soleActiveTorrent) downloadedBytes else 0L)
    }

    data class Error(val message: String) : TorrentState()
}
