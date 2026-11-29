package com.nuvio.tv.core.report

import android.content.Context
import android.media.AudioManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton

/** The box's media volume and mute state when the report is sent, for reports of no sound. */
@Singleton
class SoundVolumeFacts @Inject constructor(
    @ApplicationContext private val context: Context
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> {
        val audio = context.getSystemService(AudioManager::class.java) ?: return emptyMap()
        val volume = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val max = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val muted = runCatching { audio.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrNull()
        return volumeText(volume, max, muted)?.let { mapOf("Media volume" to it) } ?: emptyMap()
    }

    internal companion object {
        fun volumeText(volume: Int?, max: Int?, muted: Boolean?): String? {
            if (volume == null || volume < 0) return null
            val level = if (max != null && max > 0) "$volume of $max" else "$volume"
            val mute = when (muted) {
                true -> ", muted"
                false -> ", not muted"
                null -> ""
            }
            return level + mute
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SoundVolumeFactsModule {
    @Binds
    @IntoSet
    abstract fun soundVolume(facts: SoundVolumeFacts): ReportFactsProvider
}
