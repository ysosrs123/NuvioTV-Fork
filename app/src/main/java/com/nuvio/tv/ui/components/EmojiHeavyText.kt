package com.nuvio.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Text full of colour emoji (an add-on's row of language flags) is expensive to draw on weak TV GPUs every frame of
 * a scrolling list. Such text is drawn once into a picture off the main thread and that picture is shown instead;
 * until it is ready, and for text with few emoji, it is ordinary text. The layout is the same either way.
 */
@Composable
fun EmojiHeavyText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    val overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis
    if (EmojiPicture.flagCount(text) < EmojiPicture.MIN_FLAGS) {
        Text(text = text, modifier = modifier, style = style, color = color, maxLines = maxLines, overflow = overflow)
        return
    }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(modifier) {
        if (!constraints.hasBoundedWidth) {
            Text(text = text, style = style, color = color, maxLines = maxLines, overflow = overflow)
            return@BoxWithConstraints
        }
        val width = constraints.maxWidth
        val key = remember(text, width, style, color, density.density, density.fontScale, direction, maxLines) {
            EmojiPicture.Key(text, width, style, color, density.density, density.fontScale, direction, maxLines)
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        var picture by remember(key) { mutableStateOf(EmojiPicture.cached(key)) }
        LaunchedEffect(key) {
            if (picture == null) {
                EmojiPicture.watchMemory(context)
                // Measuring stays on the main thread (TextMeasurer is not thread safe); only the drawing moves off it.
                val layout = measurer.measure(
                    text = key.text, style = key.style.copy(color = key.color), maxLines = key.maxLines, overflow = overflow,
                    constraints = Constraints(maxWidth = key.width), layoutDirection = direction, density = density
                )
                picture = withContext(Dispatchers.Default) {
                    runCatching { EmojiPicture.render(key, layout, density, direction) }.getOrNull()
                }
            }
        }
        val ready = picture
        if (ready == null) {
            Text(text = text, style = style, color = color, maxLines = maxLines, overflow = overflow)
        } else {
            Image(
                bitmap = ready,
                contentDescription = text,
                modifier = Modifier.size(with(density) { ready.width.toDp() }, with(density) { ready.height.toDp() })
            )
        }
    }
}

internal object EmojiPicture {
    /** Below this many flags the text is cheap enough to draw as text. */
    const val MIN_FLAGS = 6
    /** Pictures kept for rows scrolled away and back: 6 MB at 1080p, scaled with the pixel count for the 4K interface. */
    private const val MAX_BYTES_1080P = 6L * 1024 * 1024
    @Volatile private var maxBytes = MAX_BYTES_1080P
    @Volatile private var watching = false

    /** Drop every kept picture when Android asks Arc to give memory back. */
    fun watchMemory(context: android.content.Context) {
        if (watching) return
        watching = true
        context.applicationContext.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) clear()
            }
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            @Deprecated("Deprecated in Java") override fun onLowMemory() = clear()
        })
    }

    @Synchronized fun clear() {
        cache.clear()
        bytes = 0L
    }

    data class Key(
        val text: String, val width: Int, val style: TextStyle, val color: Color,
        val density: Float, val fontScale: Float, val direction: LayoutDirection, val maxLines: Int = Int.MAX_VALUE
    )

    private val cache = object : LinkedHashMap<Key, ImageBitmap>(16, .75f, true) {}
    private var bytes = 0L

    /** Flags are pairs of regional indicator letters (U+1F1E6..U+1F1FF). */
    fun flagCount(text: String): Int {
        var indicators = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp in 0x1F1E6..0x1F1FF) indicators++
            i += Character.charCount(cp)
        }
        return indicators / 2
    }

    @Synchronized fun cached(key: Key): ImageBitmap? = cache[key]

    fun render(key: Key, layout: TextLayoutResult, density: Density, direction: LayoutDirection): ImageBitmap {
        maxBytes = (MAX_BYTES_1080P * (density.density / 2f).let { it * it }).toLong().coerceAtLeast(MAX_BYTES_1080P)
        val w = layout.size.width.coerceAtLeast(1)
        val h = layout.size.height.coerceAtLeast(1)
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, direction, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
            drawText(layout)
        }
        keep(key, bitmap)
        return bitmap
    }

    @Synchronized private fun keep(key: Key, bitmap: ImageBitmap) {
        cache.put(key, bitmap)?.let { bytes -= sizeOf(it) }
        bytes += sizeOf(bitmap)
        val it = cache.entries.iterator()
        while (bytes > maxBytes && it.hasNext()) {
            val oldest = it.next()
            if (oldest.key == key) continue
            bytes -= sizeOf(oldest.value)
            it.remove()
        }
    }

    private fun sizeOf(bitmap: ImageBitmap) = bitmap.width.toLong() * bitmap.height * 4
}
