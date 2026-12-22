package com.nuvio.tv.core.streamrules

import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus

internal object StreamRulesFixtures {
    private var counter = 0

    fun stream(
        name: String,
        addon: String = "AIOStreams",
        filename: String? = null,
        sizeBytes: Long? = null,
        cache: StreamDebridCacheState? = StreamDebridCacheState.CACHED,
        bingeGroup: String? = null,
        server: Boolean = false,
        url: String? = "https://example.com/${++counter}.mkv",
        infoHash: String? = null,
        durationMs: Long? = null
    ): Stream = Stream(
        name = name,
        title = null,
        description = null,
        url = url,
        ytId = null,
        infoHash = infoHash,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = bingeGroup, countryWhitelist = null, proxyHeaders = null,
            filename = filename, videoSize = sizeBytes
        ),
        addonName = addon,
        addonLogo = null,
        debridCacheStatus = cache?.takeIf { !server }?.let { StreamDebridCacheStatus("torbox", "TorBox", it) },
        serverTarget = if (server) ServerPlaybackTarget(ServerItemRef("c$counter", "i$counter"), "ms$counter") else null,
        durationMs = durationMs
    )

    const val GB = 1_000_000_000L

    /** A typical film list: remux, 4K web, DV-only, AV1, 1080p remux, 1080p web, stereo, cam. */
    fun filmList(addon: String = "AIOStreams"): List<Stream> = listOf(
        stream("Film.2016.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1-FraMeSToR", addon, sizeBytes = 68 * GB),
        stream("Film.2016.2160p.WEB-DL.DV.HDR10.DDP5.1.Atmos.H.265-FLUX", addon, sizeBytes = 21 * GB),
        stream("Film.2016.2160p.WEB-DL.DV.DDP5.1.H.265-NTb", addon, sizeBytes = 18 * GB),
        stream("Film.2016.2160p.WEB-DL.AV1.10bit.HDR10.DDP5.1-GRP", addon, sizeBytes = 9 * GB),
        stream("Film.2016.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-FraMeSToR", addon, sizeBytes = 30 * GB),
        stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX", addon, sizeBytes = 7 * GB),
        stream("Film.2016.1080p.WEB-DL.AAC2.0.H.264-GRP", addon, sizeBytes = 3 * GB),
        stream("Film.2016.1080p.HDCAM.x264-NoGrp", addon, sizeBytes = 2 * GB)
    )
}
