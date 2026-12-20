package com.nuvio.tv.ui.v2

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.tv.ui.v2.atmosphere.atmosHotValue
import com.nuvio.tv.ui.v2.components.ObsidianGlass

/** The app-wide look values, collected once at the theme and handed down, so no surface keeps a collector of its own. */
@Immutable
internal data class AppWideLook(
    val inPlayer: Boolean,
    val stoneTile: Bitmap?,
    val stoneOnBody: Bitmap?,
    val atmosHot: Boolean
) {
    companion object {
        /** The values as they are now, for a composition outside the theme. It does not follow later changes. */
        fun now() = AppWideLook(
            inPlayer = ObsidianGlass.playerCount.value > 0,
            stoneTile = ObsidianGlass.stoneTileValue.value,
            stoneOnBody = ObsidianGlass.stoneBodyValue.value,
            atmosHot = atmosHotValue.value
        )
    }
}

internal val LocalAppWideLook = compositionLocalOf { AppWideLook.now() }

@Composable
internal fun rememberAppWideLook(): AppWideLook {
    val players by ObsidianGlass.playerCount.flow.collectAsState()
    val tile by ObsidianGlass.stoneTileValue.flow.collectAsState()
    val body by ObsidianGlass.stoneBodyValue.flow.collectAsState()
    val hot by atmosHotValue.flow.collectAsState()
    val inPlayer = players > 0
    return remember(inPlayer, tile, body, hot) { AppWideLook(inPlayer, tile, body, hot) }
}
