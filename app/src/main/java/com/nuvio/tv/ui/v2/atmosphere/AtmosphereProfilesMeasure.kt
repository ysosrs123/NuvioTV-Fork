package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import com.nuvio.tv.core.atmosphere.motion.AtmosBox
import com.nuvio.tv.core.atmosphere.motion.AtmosMath
import com.nuvio.tv.core.atmosphere.motion.STAGE_W

/** Tells the Who's watching effects where the title, avatars, buttons and hint really are. */
class AtmosphereProfilesMeasure internal constructor() {
    private val avatars = HashMap<Any, Rect>()
    private var stagePerPx = 0f

    fun title(c: LayoutCoordinates) = AtmosMath.profiles.title.setFrom(c)
    fun buttons(c: LayoutCoordinates) = AtmosMath.profiles.buttons.setFrom(c)
    fun hint(c: LayoutCoordinates) = AtmosMath.profiles.hint.setFrom(c)

    fun avatar(key: Any, c: LayoutCoordinates) {
        stagePerPx = stagePerPx(c)
        avatars[key] = c.boundsInRoot()
        unite()
    }

    fun avatarGone(key: Any) {
        if (avatars.remove(key) != null && (writer == null || writer === this)) unite()
    }

    private fun unite() {
        var union: Rect? = null
        for (r in avatars.values) if (!r.isEmpty) union = union?.let { u ->
            Rect(minOf(u.left, r.left), minOf(u.top, r.top), maxOf(u.right, r.right), maxOf(u.bottom, r.bottom))
        } ?: r
        val u = union
        writer = this
        if (u == null || stagePerPx <= 0f) AtmosMath.profiles.avatars.clear()
        else AtmosMath.profiles.avatars.set(u.left * stagePerPx, u.top * stagePerPx, u.right * stagePerPx, u.bottom * stagePerPx)
    }

    internal fun dispose() {
        if (writer === this) {
            AtmosMath.profiles.clear()
            writer = null
        }
    }

    private fun AtmosBox.setFrom(c: LayoutCoordinates) {
        writer = this@AtmosphereProfilesMeasure
        val k = stagePerPx(c)
        val r = c.boundsInRoot()
        if (k <= 0f || r.isEmpty) clear() else set(r.left * k, r.top * k, r.right * k, r.bottom * k)
    }

    private fun stagePerPx(c: LayoutCoordinates): Float {
        val width = c.findRootCoordinates().size.width
        return if (width > 0) STAGE_W / width else 0f
    }

    private companion object {
        /** The screen that wrote last; one leaving during a transition must not wipe the one arriving. */
        var writer: AtmosphereProfilesMeasure? = null
    }
}

/** Null while no moving theme is on, so nothing is measured for nothing. */
@Composable
fun rememberAtmosphereProfilesMeasure(): AtmosphereProfilesMeasure? {
    if (LocalAtmosphere.current?.active?.moving != true) return null
    val measure = remember { AtmosphereProfilesMeasure() }
    DisposableEffect(measure) { onDispose { measure.dispose() } }
    return measure
}

fun Modifier.atmosphereMeasure(measure: AtmosphereProfilesMeasure?, onPlaced: AtmosphereProfilesMeasure.(LayoutCoordinates) -> Unit): Modifier =
    if (measure == null) this else onGloballyPositioned { measure.onPlaced(it) }
