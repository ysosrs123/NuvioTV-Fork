package com.nuvio.tv.core.sync.androidtv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.tvprovider.media.tv.TvContractCompat
import com.nuvio.tv.core.voice.NuvioCommandService

class TvChannelBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                if (AndroidTvChannelManager.isSupported(context)) {
                    TvChannelRefreshJobService.scheduleImmediate(context, afterAppStart = true)
                }
                // Alexa voice control: bring the command service back up after boot so the
                // remote voice connection survives restarts. Best effort only.
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, NuvioCommandService::class.java),
                    )
                }
            }
            TvContractCompat.ACTION_INITIALIZE_PROGRAMS -> {
                if (AndroidTvChannelManager.isSupported(context)) {
                    TvChannelRefreshJobService.scheduleImmediate(context, afterAppStart = true)
                }
            }
        }
    }
}