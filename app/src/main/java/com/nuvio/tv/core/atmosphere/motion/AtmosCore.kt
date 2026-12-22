package com.nuvio.tv.core.atmosphere.motion

/**
 * Stage units are dp on a 960 x 540 stage, seconds and radians. A motion keeps its pieces in arrays made once;
 * step and draw allocate nothing. Drawing is one textured quad at a time through [AtmosSink].
 */
const val STAGE_W = 960f
const val STAGE_H = 540f

enum class AtmosTier { PERFORMANCE, ENHANCED }

class AtmosSprite(val x: Int, val y: Int, val w: Int, val h: Int, val ax: Float, val ay: Float)

class AtmosSprites(private val byName: Map<String, AtmosSprite>) {
    operator fun get(name: String): AtmosSprite = byName[name] ?: error("Atmosphere sprite missing: $name")
    fun run(prefix: String, count: Int): Array<AtmosSprite> = Array(count) { get(prefix + it) }
}

interface AtmosSink {
    fun additive(on: Boolean)

    /** The sprite's anchor lands on (x, y); [sx] squashes it along its own x axis. */
    fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float)

    /** As [quad], with the 2 x 2 part of the transform given directly. */
    fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float)
}

/** What the app tells a motion each frame. */
class AtmosEnv {
    var home = true
    /** The app's own fade: down while the remote is held, back up after. */
    var master = 1f
    /** Share of the tier's pieces the viewer asked for. */
    var amount = 1f
    /** How often the rare moments come, from the viewer's Amount of effects alone; the step-down never changes it. */
    var pace = 1f
    var hasFocus = false
    var focusX = 0f
    var focusY = 0f
    var focusW = 0f
    var focusH = 0f
    /** Goes up each time another card takes the focus; the rectangle is in that card's own space. */
    var focusSerial = 0
    /** The focused card on the stage itself, for effects that start from it; [placeKnown] stays false until it is measured. */
    var placeKnown = false
    var placeX = 0f
    var placeY = 0f
    var placeW = 0f
    var placeH = 0f
}

interface AtmosMotion {
    val env: AtmosEnv
    val moodNames: List<String>
    val moodName: String
    fun setMood(name: String, seconds: Float)
    fun step(dt: Float)
    fun draw(sink: AtmosSink)

    /** The part that sits on the focused card, drawn by that card with its top left corner at (focusX, focusY). */
    fun drawFocus(sink: AtmosSink) {}

    val hasFocusDetail: Boolean get() = false

    /** False for an effect that only follows the focused card: the card then draws nothing of it. */
    val drawsOnCard: Boolean get() = hasFocusDetail

    /** True when [AtmosEnv.placeX] and the rest should be kept current while a card holds the focus. */
    val followsCard: Boolean get() = false

    /** How far down this effect draws on Home, in stage units: its strip is clipped there. */
    val homeReach: Float get() = AtmosMath.HERO_FADE_END + 24f
}

/** mulberry32, the same sequence as the reference motion, so a seed gives the same scene in both. */
class AtmosRandom(seed: Int) {
    private var s = seed

    fun next(): Float {
        s += 0x6D2B79F5
        var t = s
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return (((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0).toFloat()
    }
}

/** Named sets of numbers a motion reads from [p]; [set] eases every number to another set. */
class AtmosMood(val names: List<String>, private val table: Array<FloatArray>, start: String?) {
    private var to = table[names.indexOf(start).coerceAtLeast(0)]
    private val from = to.copyOf()
    val p = to.copyOf()
    private var t = 1f
    private var duration = 1f
    var name: String = names[names.indexOf(start).coerceAtLeast(0)]
        private set

    fun set(mood: String, seconds: Float) {
        val index = names.indexOf(mood)
        if (index < 0) return
        p.copyInto(from)
        to = table[index]
        name = mood
        duration = seconds
        t = if (seconds > 0f) 0f else 1f
        if (t == 1f) to.copyInto(p)
    }

    fun step(dt: Float) {
        if (t >= 1f) return
        t = (t + dt / duration).coerceAtMost(1f)
        val e = t * t * (3f - 2f * t)
        for (k in p.indices) p[k] = from[k] + (to[k] - from[k]) * e
    }
}

/** A box on the stage in stage units; [on] is false until it has been measured. */
class AtmosBox {
    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set
    var on = false
        private set

    fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
        on = right > left && bottom > top
    }

    fun clear() {
        on = false
    }

    /** How far (x, y) is from the box, 0 inside it. */
    fun distance(x: Float, y: Float): Float {
        val dx = maxOf(left - x, 0f, x - right)
        val dy = maxOf(top - y, 0f, y - bottom)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

/** Where Who's watching really put its title, avatars, buttons and hint, measured on screen. */
class AtmosProfilesLayout {
    val title = AtmosBox()
    val avatars = AtmosBox()
    val buttons = AtmosBox()
    val hint = AtmosBox()

    fun clear() {
        title.clear()
        avatars.clear()
        buttons.clear()
        hint.clear()
    }
}

object AtmosMath {
    const val HERO_FADE_TOP = 214f
    const val HERO_FADE_END = 262f
    private const val SCRIM_END = 0.65f * STAGE_W

    fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

    fun smooth(value: Float): Float {
        val v = clamp01(value)
        return v * v * (3f - 2f * v)
    }

    /** How much of the hero picture shows at x, the stops of the hero's own scrim; [floor] is kept over the text side. */
    fun heroMaskX(x: Float, floor: Float): Float {
        val f = x / SCRIM_END
        val a = when {
            f <= 0f -> 1f
            f < 0.22f -> 1f + (0.90f - 1f) * (f / 0.22f)
            f < 0.46f -> 0.90f + (0.80f - 0.90f) * ((f - 0.22f) / 0.24f)
            f < 0.76f -> 0.80f + (0.42f - 0.80f) * ((f - 0.46f) / 0.30f)
            f < 1f -> 0.42f * (1f - (f - 0.76f) / 0.24f)
            else -> 0f
        }
        return floor + (1f - floor) * (1f - a)
    }

    /** Full strength down the hero, gone above the first row's title. */
    fun heroMaskY(y: Float): Float = 1f - smooth((y - HERO_FADE_TOP) / (HERO_FADE_END - HERO_FADE_TOP))

    /** Filled in by Who's watching as it lays out; read on the main thread like the motions themselves. */
    val profiles = AtmosProfilesLayout()

    /**
     * Who's watching: over the poster wall, off the avatars, the buttons and the title. Follows the measured
     * [profiles] layout, so any number of profiles and any UI scale; the fixed shape is only for the first frame.
     */
    fun profilesMask(x: Float, y: Float): Float {
        val l = profiles
        if (l.avatars.on) {
            var m = clearOf(l.avatars, x, y, 10f, 48f)
            if (m > 0f) m *= clearOf(l.title, x, y, 8f, 36f)
            if (m > 0f) m *= clearOf(l.buttons, x, y, 8f, 32f)
            if (m > 0f) m *= clearOf(l.hint, x, y, 4f, 24f)
            return m
        }
        val dx = (x - 480f) / 300f
        val dy = (y - 350f) / 130f
        val bx = (x - 480f) / 210f
        val by = (y - 496f) / 34f
        val tx = (x - 480f) / 180f
        val ty = (y - 104f) / 28f
        return smooth((dx * dx + dy * dy - 0.75f) / 0.6f) *
            smooth((bx * bx + by * by - 0.8f) / 0.6f) *
            smooth((tx * tx + ty * ty - 0.8f) / 0.6f)
    }

    /** 0 within [margin] of the box, 1 from [margin] + [fade] out. */
    private fun clearOf(box: AtmosBox, x: Float, y: Float, margin: Float, fade: Float): Float =
        if (!box.on) 1f else smooth((box.distance(x, y) - margin) / fade)

    /** How much of piece j of n is out at this density; the piece at the boundary fades instead of popping. */
    fun share(density: Float, j: Int, n: Int): Float = clamp01(density * n - j)
}
