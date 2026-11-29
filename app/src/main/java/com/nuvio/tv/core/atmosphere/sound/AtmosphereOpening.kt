package com.nuvio.tv.core.atmosphere.sound

import android.content.Context
import android.net.Uri
import com.nuvio.tv.core.atmosphere.ActiveAtmosphere

object AtmosphereOpening {
    /**
     * The theme's own opening sound for the intro to play in place of its usual one, or null to keep the usual
     * one: no theme, the switch off, or no file for this theme in the build. Same length and hit as the usual sound.
     */
    fun soundUri(context: Context, active: ActiveAtmosphere?): Uri? {
        if (active == null || !active.openingSound) return null
        val path = "${AtmosSoundCatalog.ROOT}/${AtmosSoundCatalog.opening(active.theme, active.southern)}"
        val there = runCatching { context.assets.open(path).close() }.isSuccess
        return if (there) Uri.parse("asset:///$path") else null
    }
}
