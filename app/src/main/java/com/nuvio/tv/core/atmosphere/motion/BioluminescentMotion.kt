package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deep water at night. Fronds hang from the top, plankton drifts in the dark, and each time another card takes the
 * focus a ring of living light travels out from that card through them. Arc's own focus ring stays the only one on
 * the card. Everything already on screen only changes brightness: nothing new is drawn for the ripple but one soft ring.
 */
class BioluminescentMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: DEFAULT_MOOD)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name
    override val hasFocusDetail: Boolean get() = true
    override val drawsOnCard: Boolean get() = false
    override val followsCard: Boolean get() = true

    private val enhanced = tier == AtmosTier.ENHANCED
    private val sprFrond = sprites.run("frond", 4)
    private val sprWeed = sprites.run("weed", 3)
    private val sprMote = sprites["mote"]
    private val sprRing = sprites["ring"]

    /** Counts the ripples, so a listener can answer them with a swell. */
    var ripples = 0
        private set

    private var time = 0f
    private var lastSerial = -1
    private var newest = -1

    private val frondCount = if (enhanced) 16 else 10
    private val fx = FloatArray(frondCount)
    private val fs = FloatArray(frondCount)
    private val fp = FloatArray(frondCount)
    private val fk = IntArray(frondCount)
    private var frondsHome = true

    private val weedCount = if (enhanced) 10 else 6
    private val wx = FloatArray(weedCount)
    private val ws = FloatArray(weedCount)
    private val wp = FloatArray(weedCount)
    private val wk = IntArray(weedCount)

    private val moteCount = if (enhanced) 70 else 30
    private val mx = FloatArray(moteCount)
    private val my = FloatArray(moteCount)
    private val mp = FloatArray(moteCount)
    private val ms = FloatArray(moteCount)

    private val rx = FloatArray(MAX_RIPPLES)
    private val ry = FloatArray(MAX_RIPPLES)
    private val rAge = FloatArray(MAX_RIPPLES) { -1f }

    init {
        for (j in 0 until weedCount) {
            wx[j] = 20f + (j + rand.next() * 0.6f) * (STAGE_W - 40f) / weedCount
            ws[j] = 0.8f + rand.next() * 0.6f
            wp[j] = rand.next() * TWO_PI
            wk[j] = (rand.next() * 3).toInt().coerceIn(0, 2)
        }
        for (j in 0 until moteCount) {
            mx[j] = rand.next() * STAGE_W
            my[j] = rand.next() * STAGE_H
            mp[j] = rand.next() * TWO_PI
            ms[j] = 2f + 3f * rand.next() * rand.next()
        }
        placeFronds(true)
    }

    private fun placeFronds(home: Boolean) {
        frondsHome = home
        val left = if (home) FRONDS_LEFT_HOME else 10f
        for (j in 0 until frondCount) {
            fx[j] = left + (j + rand.next() * 0.7f) * (STAGE_W - left) / frondCount
            fs[j] = 0.75f + rand.next() * 0.6f
            fp[j] = rand.next() * TWO_PI
            fk[j] = (rand.next() * 4).toInt().coerceIn(0, 3)
        }
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun mask(x: Float, y: Float): Float =
        if (env.home) AtmosMath.heroMaskY(y) * AtmosMath.heroMaskX(x, TEXT_SIDE_FLOOR) else AtmosMath.profilesMask(x, y)

    /**
     * Starts a ring of light now. On Home it rises from the top of the card that just took the focus, held up to where
     * the picture ends so it shows at once; until that card is measured it starts mid-screen there. Who's watching
     * starts it low in the middle.
     */
    fun ripple() {
        var slot = 0
        for (k in 1 until MAX_RIPPLES) if (rAge[k] < 0f || rAge[k] > rAge[slot] && rAge[slot] >= 0f) slot = k
        newest = slot
        rAge[slot] = 0f
        placeRipple(slot)
        ripples++
    }

    private fun placeRipple(k: Int) {
        if (!env.home) {
            rx[k] = STAGE_W / 2f
            ry[k] = STAGE_H - 60f
        } else if (env.placeKnown && env.placeW > 0f) {
            rx[k] = env.placeX + env.placeW / 2f
            ry[k] = min(env.placeY, HOME_SOURCE_Y)
        } else {
            rx[k] = HOME_SOURCE_X
            ry[k] = AtmosMath.HERO_FADE_END
        }
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        if (env.home != frondsHome) placeFronds(env.home)
        if (env.hasFocus && env.focusSerial != lastSerial) {
            if (lastSerial >= 0) ripple()
            lastSerial = env.focusSerial
        }
        // A row may still be sliding the new card into place, so the newest ring keeps to it for a moment.
        if (newest >= 0 && rAge[newest] in 0f..FOLLOW_SECONDS) placeRipple(newest)
        for (k in 0 until MAX_RIPPLES) {
            if (rAge[k] < 0f) continue
            rAge[k] += dt
            if (rAge[k] > RIPPLE_SECONDS) rAge[k] = -1f
        }
        val bot = bottom()
        for (j in 0 until moteCount) {
            mp[j] += dt * 0.35f
            mx[j] += (3f * sin(mp[j]) + 1.2f) * dt
            my[j] += (2f * sin(mp[j] * 0.7f + 1f) - 1.5f) * dt
            if (my[j] < -6f) my[j] = bot + 4f
            if (my[j] > bot + 6f) my[j] = -4f
            if (mx[j] > STAGE_W + 6f) mx[j] = -6f
        }
    }

    /** How much the rings light a point now, 0 to 1. */
    fun lightAt(x: Float, y: Float): Float {
        var light = 0f
        for (k in 0 until MAX_RIPPLES) {
            val age = rAge[k]
            if (age < 0f) continue
            val dx = x - rx[k]
            val dy = y - ry[k]
            val off = sqrt(dx * dx + dy * dy) - age * RIPPLE_SPEED
            light += exp(-off * off / (2f * RIPPLE_WIDTH * RIPPLE_WIDTH)) * (1f - age / RIPPLE_SECONDS)
        }
        return min(1f, light * p[RIPPLE])
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        sink.additive(true)
        drawRings(sink, master)
        drawFronds(sink, master)
        if (!env.home) drawWeeds(sink, master)
        drawMotes(sink, master)
        sink.additive(false)
    }

    private fun drawRings(sink: AtmosSink, master: Float) {
        for (k in 0 until MAX_RIPPLES) {
            val age = rAge[k]
            if (age < 0f) continue
            val r = age * RIPPLE_SPEED
            if (r < 4f) continue
            val a = RING_ALPHA * p[RIPPLE] * (1f - age / RIPPLE_SECONDS) * master
            if (a < 0.005f) continue
            val d = 2f * r / RING_AT
            sink.quad(sprRing, rx[k], ry[k], d, d, 0f, 1f, min(1f, a))
        }
    }

    private fun drawFronds(sink: AtmosSink, master: Float) {
        for (j in 0 until frondCount) {
            val w = FROND_W * fs[j]
            val h = FROND_H * fs[j]
            val cy = h * 0.55f
            val m = mask(fx[j], cy) * master
            if (m < 0.01f) continue
            val a = (p[GLOW] + FROND_LIT * lightAt(fx[j], cy)) * m
            if (a < 0.006f) continue
            val sway = 0.05f * sin(time * 0.45f + fp[j])
            sink.quad(sprFrond[fk[j]], fx[j], -2f, w, h, sway, 1f, min(1f, a))
        }
    }

    private fun drawWeeds(sink: AtmosSink, master: Float) {
        for (j in 0 until weedCount) {
            val h = WEED_H * ws[j]
            val cy = STAGE_H - h * 0.5f
            val m = AtmosMath.profilesMask(wx[j], cy) * master
            if (m < 0.01f) continue
            val a = (p[GLOW] + FROND_LIT * lightAt(wx[j], cy)) * m
            if (a < 0.006f) continue
            val sway = 0.06f * sin(time * 0.5f + wp[j])
            sink.quad(sprWeed[wk[j]], wx[j], STAGE_H + 2f, WEED_W * ws[j], h, sway, 1f, min(1f, a))
        }
    }

    private fun drawMotes(sink: AtmosSink, master: Float) {
        val share = p[PLANKTON] * env.amount
        val left = if (env.home) MOTES_LEFT_HOME else 0f
        for (j in 0 until moteCount) {
            if (mx[j] < left) continue
            val out = AtmosMath.share(share, j, moteCount)
            if (out <= 0f) continue
            val lit = lightAt(mx[j], my[j])
            val a = (MOTE_DARK + MOTE_LIT * lit) * (0.7f + 0.3f * sin(mp[j] * 3f)) * mask(mx[j], my[j]) * out * master
            if (a < 0.01f) continue
            val s = ms[j] * (1f + 0.8f * lit)
            sink.quad(sprMote, mx[j], my[j], s, s, 0f, 1f, min(1f, a))
        }
    }

    companion object {
        private const val TWO_PI = 6.2831855f
        private const val MAX_RIPPLES = 3
        const val RIPPLE_SECONDS = 3.2f
        const val RIPPLE_SPEED = 260f
        private const val RIPPLE_WIDTH = 26f
        private const val RING_ALPHA = 0.16f
        private const val RING_AT = 0.82f
        private const val HOME_SOURCE_X = 640f
        private const val HOME_SOURCE_Y = AtmosMath.HERO_FADE_END + 16f
        private const val FOLLOW_SECONDS = 0.4f
        private const val FRONDS_LEFT_HOME = 330f
        private const val MOTES_LEFT_HOME = 360f
        private const val TEXT_SIDE_FLOOR = 0.3f
        private const val FROND_W = 48f
        private const val FROND_H = 75f
        private const val FROND_LIT = 0.8f
        private const val WEED_W = 40f
        private const val WEED_H = 65f
        private const val MOTE_DARK = 0.07f
        private const val MOTE_LIT = 0.9f

        private const val PLANKTON = 0
        private const val RIPPLE = 1
        private const val GLOW = 2

        private const val DEFAULT_MOOD = "calm"
        val MOOD_NAMES = listOf("calm", "lively", "deep")

        // share of plankton out, strength of the rings, resting glow of the fronds
        private val MOODS = arrayOf(
            floatArrayOf(0.75f, 1.0f, 0.16f),
            floatArrayOf(1.00f, 1.2f, 0.20f),
            floatArrayOf(0.50f, 0.85f, 0.11f)
        )
    }
}
