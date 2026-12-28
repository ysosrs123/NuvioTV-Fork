package com.nuvio.tv.livetv.home

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.launcher.TvFeed
import com.nuvio.tv.launcher.TvTile

internal const val RECENT_CHANNELS_FEED = "recently-watched-channels"

@Composable
internal fun rememberRecentlyWatchedChannels(viewModel: LiveTvHomeRowViewModel = hiltViewModel()): TvFeed? {
    val channels by viewModel.recentChannels.collectAsStateWithLifecycle(initialValue = emptyList())
    val title = stringResource(R.string.tv_layout_home_recent_channels)
    val ownPackage = LocalContext.current.packageName
    return remember(channels, title, ownPackage) {
        if (channels.isEmpty()) null else TvFeed(
            key = RECENT_CHANNELS_FEED,
            title = title,
            tiles = channels.map { channel ->
                val uri = Uri.parse("nuvio://livetv/channel/" + Uri.encode(channel.key))
                TvTile(channel.key, channel.name, "", Intent(Intent.ACTION_VIEW, uri).setPackage(ownPackage), art = channel.logo)
            }
        )
    }
}
