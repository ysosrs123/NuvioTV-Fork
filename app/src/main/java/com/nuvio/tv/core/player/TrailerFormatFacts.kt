package com.nuvio.tv.core.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.nuvio.tv.core.report.ReportFactsProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton

/** Where the last trailer came from and which picture format was picked, for problem reports. No address. */
@OptIn(UnstableApi::class)
internal object TrailerFormatNote {
    @Volatile var latest: String? = null
        private set

    fun record(host: String?, tracks: Tracks) {
        val videos = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val formats = videos.flatMap { group -> List(group.length) { group.getTrackFormat(it) } }
        val picked = videos.firstNotNullOfOrNull { group ->
            (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
        } ?: return
        latest = describe(host, picked, formats)
    }

    fun describe(host: String?, picked: Format, all: List<Format>): String = buildString {
        append(source(host))
        append(", ${picked.sampleMimeType ?: "unknown format"} ${picked.codecs.orEmpty()}".trimEnd())
        if (picked.height > 0) append(" ${picked.width}x${picked.height}")
        when (picked.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> append(", PQ")
            C.COLOR_TRANSFER_HLG -> append(", HLG")
        }
        append(", ${all.count(::isHdrTrailerTrack)} of ${all.size} versions HDR")
    }

    fun source(host: String?): String {
        val name = host?.lowercase().orEmpty()
        fun under(domain: String) = name == domain || name.endsWith(".$domain")
        return when {
            under("googlevideo.com") || under("youtube.com") -> "YouTube"
            under("imdb.com") || under("media-imdb.com") -> "IMDb"
            else -> "another link"
        }
    }
}

@Singleton
class TrailerFormatFacts @Inject constructor() : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> =
        buildMap {
            TrailerFormatNote.latest?.let { put("Last trailer", it) }
            com.nuvio.tv.data.trailer.TrailerTries.line()?.let { put("Trailer look-ups", it) }
        }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TrailerFormatFactsModule {
    @Binds
    @IntoSet
    abstract fun trailerFormat(facts: TrailerFormatFacts): ReportFactsProvider
}
