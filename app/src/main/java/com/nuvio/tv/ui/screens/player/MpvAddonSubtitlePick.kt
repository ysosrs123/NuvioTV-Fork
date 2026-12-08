package com.nuvio.tv.ui.screens.player

/**
 * An add-on subtitle picked on MPV is downloaded before mpv gets it, which a slow add-on can stretch to a
 * minute. Picking the same subtitle again meanwhile, by hand or by the automatic choice on each progress tick,
 * keeps that download instead of starting it over, so it can finish.
 */
internal object MpvAddonSubtitlePick {
    /** The subtitle and the file it was picked for: the same subtitle on a new file is a new load. */
    fun key(subtitleKey: String, media: MpvMediaToken?): String = "$subtitleKey|${media?.core}:${media?.media}"

    fun keepsLoading(loadingKey: String?, loadActive: Boolean, pickedKey: String): Boolean =
        loadActive && loadingKey == pickedKey
}
