package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The theme's tint for the backdrop picture, one matrix for each visual style. */
internal class AtmosGrade(val cinematicGlass: FloatArray, val pureLiquidDark: FloatArray, val easeInSeconds: Float)

internal fun parseAtmosGrade(json: String): AtmosGrade? = runCatching {
    val root = JSONObject(json)
    fun matrix(key: String): FloatArray {
        val list = root.getJSONArray(key)
        require(list.length() == 20)
        return FloatArray(20) { list.getDouble(it).toFloat() }
    }
    AtmosGrade(matrix("cinematicGlass"), matrix("pureLiquidDark"), root.optDouble("easeInSeconds", 1.0).toFloat())
}.getOrNull()

private val IDENTITY = floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f, 0f,
    0f, 0f, 1f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f
)

internal fun gradeAt(target: FloatArray, strength: Float): FloatArray =
    FloatArray(20) { IDENTITY[it] + (target[it] - IDENTITY[it]) * strength }

/** Null while no theme tints the picture; eases in and out, never switches. */
@Composable
fun rememberAtmosphereGrade(): ColorFilter? {
    val active = LocalAtmosphere.current?.active
    val theme = active?.theme
    val southern = active?.southern ?: true
    val context = LocalContext.current
    val loaded by produceState<AtmosGrade?>(null, theme, southern) {
        value = if (theme == null) null else withContext(Dispatchers.IO) {
            runCatching {
                context.applicationContext.assets.open(AtmosMotions.assetFolder(theme, southern) + "/grade.json")
                    .bufferedReader().use { it.readText() }
            }.getOrNull()?.let(::parseAtmosGrade)
        }
    }
    var shown by remember { mutableStateOf<AtmosGrade?>(null) }
    loaded?.let { shown = it }
    val ease = remember { Animatable(0f) }
    val easeMillis = ((shown?.easeInSeconds ?: 1f) * 1000).toInt()
    LaunchedEffect(loaded != null) { ease.animateTo(if (loaded != null) 1f else 0f, tween(easeMillis)) }
    val grade = shown ?: return null
    val step = (ease.value * 32f).toInt()
    if (step <= 0) return null
    val dark = LocalV2Appearance.current?.visualStyle == VisualStyle.PURE_LIQUID_DARK
    return remember(grade, dark, step) {
        ColorFilter.colorMatrix(ColorMatrix(gradeAt(if (dark) grade.pureLiquidDark else grade.cinematicGlass, step / 32f)))
    }
}
