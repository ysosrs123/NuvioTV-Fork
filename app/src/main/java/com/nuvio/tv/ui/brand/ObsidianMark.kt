package com.nuvio.tv.ui.brand

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The lit Arc mark in Obsidian: the plate's own shading turned into black polished stone with silver on the brightest
 * folds, and the cut edge (cool rim, white core, warm inner line) round its outline, lit from the upper left. The
 * strike inside the slit keeps the accent's recolour. Made once while the intro is prepared; nothing per frame.
 */
internal object ObsidianMark {
    private const val BODY_DARK = 0x040405
    private const val BODY_LIGHT = 0x26292F
    private const val SPEC = 0xC6CCD6
    private const val EDGE_COOL = 0x6FA8FF
    private const val EDGE_WARM = 0xFFB060
    private const val INSIDE = 0.06f
    private const val SLIT = 0.45f
    /** Inside the slit only the strike and the dark around it keep the accent's grey; shading stays stone. */
    private const val DARK = 0.15f
    private const val BOLT = 0.45f

    /** The intro lands on the black stone mark with the Obsidian style, whatever the accent, and with the Obsidian accent. */
    fun stoneFor(style: com.nuvio.tv.domain.model.VisualStyle?, palette: ArcPalette): Boolean =
        style == com.nuvio.tv.domain.model.VisualStyle.OBSIDIAN || palette == ArcPalette.Obsidian

    /** Black stone for a pixel of normalised plate brightness [yn]: dark body, silver only near the top of the range. */
    fun body(yn: Float): Int {
        val t = yn.coerceIn(0f, 1f).pow(2f)
        val spec = ((yn - .86f) / .14f).coerceIn(0f, 1f).pow(1.8f) * .85f
        return mix(mix(BODY_DARK, BODY_LIGHT, t), SPEC, spec)
    }

    /** The three edge lines at [depth] pixels inside the outline, [scale] pixels per line, [light] from 0.25 to 1. */
    fun edge(depth: Float, scale: Float, light: Float, out: FloatArray = FloatArray(3)): FloatArray {
        fun bell(c: Float) = exp(-((depth - c * scale) / (0.7f * scale)).let { it * it })
        val cool = bell(0.9f) * .95f
        val core = bell(2.1f)
        val warm = bell(3.3f) * .85f
        out[0] = light * (cool * r(EDGE_COOL) + core + warm * r(EDGE_WARM))
        out[1] = light * (cool * g(EDGE_COOL) + core + warm * g(EDGE_WARM))
        out[2] = light * (cool * b(EDGE_COOL) + core + warm * b(EDGE_WARM))
        return out
    }

    /** The Obsidian mark, or the accent's ordinary recolour if making it fails: the intro never goes without its mark. */
    fun makeOrRecolour(pixels: IntArray, w: Int, h: Int, palette: ArcPalette): IntArray {
        val copy = pixels.copyOf()
        return try {
            make(copy, w, h, palette)
            copy
        } catch (failure: Exception) {
            android.util.Log.w("ObsidianMark", "mark not made, ordinary recolour used", failure)
            palette.mapPixels(pixels)
            pixels
        }
    }

    /**
     * The mark kept from an earlier start when there is one for this size and app version, otherwise made now (strike
     * grey whatever the accent) and kept in [folder]. Making it takes seconds on a slow box; reading it back does not.
     */
    fun cachedOrMade(folder: java.io.File?, pixels: IntArray, w: Int, h: Int, bands: () -> android.graphics.Bitmap? = { null }): IntArray {
        val file = folder?.let { java.io.File(it, "obsidian-mark-${com.nuvio.tv.BuildConfig.VERSION_CODE}-b-${w}x$h.png") }
        if (file != null && file.isFile) runCatching {
            val options = android.graphics.BitmapFactory.Options().apply {
                inScaled = false; inPremultiplied = false; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val kept = android.graphics.BitmapFactory.decodeFile(file.path, options)
            if (kept != null && kept.width == w && kept.height == h) {
                val out = IntArray(w * h)
                kept.getPixels(out, 0, w, 0, 0, w, h)
                kept.recycle()
                return out
            }
            kept?.recycle()
        }
        val made = pixels.copyOf()
        try {
            make(made, w, h, ArcPalette.Obsidian, bands()?.let { tile ->
                val tw = tile.width; val th = tile.height
                val strength = IntArray(tw * th).also { tile.getPixels(it, 0, tw, 0, 0, tw, th) }
                tile.recycle()
                Bands(strength, tw, th)
            })
        } catch (failure: Exception) {
            android.util.Log.w("ObsidianMark", "mark not made, ordinary recolour used", failure)
            ArcPalette.Obsidian.mapPixels(pixels)
            return pixels
        }
        if (file != null) runCatching {
            folder.listFiles { f -> f.name.startsWith("obsidian-mark-") && f.name != file.name }?.forEach { it.delete() }
            val bitmap = android.graphics.Bitmap.createBitmap(made, w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val part = java.io.File(folder, file.name + ".part")
            part.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            if (!part.renameTo(file)) part.delete()
        }
        return made
    }

    /** The stone texture's flow bands: its alpha is the band strength, repeated across the mark. */
    class Bands(internal val alpha: IntArray, internal val width: Int, internal val height: Int) {
        fun at(x: Int, y: Int): Float = (alpha[(y % height) * width + (x % width)] ushr 24) / 255f
    }

    /** How much the stone bands lighten the body at full band strength: faint, like the panes. */
    internal const val BAND = .07f

    fun make(pixels: IntArray, w: Int, h: Int, palette: ArcPalette, bands: Bands? = null) {
        val n = w * h
        val brightest = IntArray(n) { val c = pixels[it]; max((c shr 16) and 0xFF, max((c shr 8) and 0xFF, c and 0xFF)) }
        val inside = filledShape(BooleanArray(n) { brightest[it] > INSIDE * 255 }, w, h)
        val luma = FloatArray(n) {
            val c = pixels[it]
            (.2126f * ((c shr 16) and 0xFF) + .7152f * ((c shr 8) and 0xFF) + .0722f * (c and 0xFF)) / 255f
        }
        val top = percentile99(luma, inside)
        val slit = darkNeighbourhood(brightest, w, h, max(4, w / 26))
        val depth = depthInside(inside, w, h)
        val scale = max(1f, w / 300f)
        val edgeBuffer = FloatArray(3)
        for (i in 0 until n) {
            if (!inside[i]) continue
            val x = i % w
            val y = i / w
            if (slit[i] && (brightest[i] < DARK * 255 || brightest[i] > BOLT * 255)) {
                pixels[i] = palette.map(pixels[i])
                continue
            }
            var c = body(luma[i] / max(top, 1e-3f))
            if (bands != null) c = mix(c, 0xE8E4DE, bands.at(x, y) * BAND)
            val light = (1.15f - (x + y).toFloat() / (w + h) * 1.4f).coerceIn(.25f, 1f)
            val e = edge(depth[i], scale, light, edgeBuffer)
            c = add(c, e)
            pixels[i] = (pixels[i] and 0xFF000000.toInt()) or c
        }
    }

    /** The 99th percentile of [values] where [mask] is set, from a 256-step histogram (no sort on a busy start). */
    internal fun percentile99(values: FloatArray, mask: BooleanArray): Float {
        val bins = IntArray(256)
        var count = 0
        for (i in values.indices) if (mask[i]) { bins[(values[i] * 255f).toInt().coerceIn(0, 255)]++; count++ }
        if (count == 0) return 1f
        var seen = 0
        val want = (count * .99f).toInt()
        for (b in 0 until 256) { seen += bins[b]; if (seen > want) return (b + 1) / 256f }
        return 1f
    }

    /** True where the surrounding area is mostly dark: the slit the strike runs through. */
    private fun darkNeighbourhood(level: IntArray, w: Int, h: Int, radius: Int): BooleanArray {
        val sum = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += level[y * w + x]
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        return BooleanArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val x0 = max(0, x - radius); val x1 = min(w, x + radius + 1)
            val y0 = max(0, y - radius); val y1 = min(h, y + radius + 1)
            val total = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]
            total.toFloat() / ((x1 - x0) * (y1 - y0)) < SLIT * 255
        }
    }

    /** The mark with its holes filled: everything not reachable from the border through dark pixels (the slit too). */
    internal fun filledShape(lit: BooleanArray, w: Int, h: Int): BooleanArray {
        val outside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun seed(i: Int) { if (!lit[i] && !outside[i]) { outside[i] = true; queue[tail++] = i } }
        for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
        for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            if (x > 0) seed(i - 1)
            if (x < w - 1) seed(i + 1)
            if (i >= w) seed(i - w)
            if (i < w * (h - 1)) seed(i + w)
        }
        return BooleanArray(w * h) { !outside[it] }
    }

    /** Distance in pixels from each inside pixel to the outline (two-pass chamfer). */
    internal fun depthInside(inside: BooleanArray, w: Int, h: Int): FloatArray {
        val big = 1e6f
        val d = FloatArray(w * h) { if (inside[it]) big else 0f }
        val diag = sqrt(2f)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (d[i] == 0f) continue
            var v = d[i]
            if (x > 0) v = min(v, d[i - 1] + 1f) else v = min(v, 1f)
            if (y > 0) v = min(v, d[i - w] + 1f) else v = min(v, 1f)
            if (x > 0 && y > 0) v = min(v, d[i - w - 1] + diag)
            if (x < w - 1 && y > 0) v = min(v, d[i - w + 1] + diag)
            d[i] = v
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            if (d[i] == 0f) continue
            var v = d[i]
            if (x < w - 1) v = min(v, d[i + 1] + 1f) else v = min(v, 1f)
            if (y < h - 1) v = min(v, d[i + w] + 1f) else v = min(v, 1f)
            if (x < w - 1 && y < h - 1) v = min(v, d[i + w + 1] + diag)
            if (x > 0 && y < h - 1) v = min(v, d[i + w - 1] + diag)
            d[i] = v
        }
        return d
    }

    private fun r(c: Int) = ((c shr 16) and 0xFF) / 255f
    private fun g(c: Int) = ((c shr 8) and 0xFF) / 255f
    private fun b(c: Int) = (c and 0xFF) / 255f

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) + ((((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * t)).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun add(c: Int, e: FloatArray): Int {
        fun ch(s: Int, v: Float) = (((c shr s) and 0xFF) + v * 255f).toInt().coerceIn(0, 255)
        return (ch(16, e[0]) shl 16) or (ch(8, e[1]) shl 8) or ch(0, e[2])
    }
}
