package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.core.atmosphere.AtmospherePhase
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fireworks and confetti. A shell is a ball of stars spread over a sphere, slowed by drag and then pulled down,
 * cooling as it burns; the picture takes the shell's colour for a moment and a little smoke hangs after.
 * On 1 Jan there are no fireworks, only confetti.
 */
class NewYearMotion(
    tier: AtmosTier,
    sprites: AtmosSprites,
    seed: Int,
    val mode: Mode = Mode.EVE,
    mood: String? = null,
    private val lessFlashing: Boolean = false
) : AtmosMotion {
    enum class Mode { EVE, MIDNIGHT, DAY }

    override val env = AtmosEnv()
    override val homeReach = 410f
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: if (mode == Mode.EVE) "eveLively" else "strong")
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    /** Counts rockets leaving the ground and shells bursting, for the firework sounds. */
    var launches = 0
        private set
    var bursts = 0
        private set

    /** The strongest colour wash over the picture this frame (0..1, before the app's fade) and its colour, an index into [COLOUR_NAMES]. */
    var washAlpha = 0f
        private set
    var washColour = GOLD
        private set

    private val enhanced = tier == AtmosTier.ENHANCED
    private val shellCount = if (enhanced) 4 else 2
    private val starCount = if (enhanced) 120 else 60
    private val confettiCount = if (enhanced) 50 else 22

    private val spark = Array(COLOUR_NAMES.size) { c -> sprites.run("spark" + COLOUR_NAMES[c], 4) }
    private val tint = Array(COLOUR_NAMES.size) { c -> sprites["tint" + COLOUR_NAMES[c]] }
    private val sprGlitter = sprites.run("glitter", 2)
    private val sprSmoke = sprites.run("smoke", 2)
    private val sprTail = sprites.run("tail", 2)
    private val sprFlash = sprites["flash"]
    private val sprConf = Array(12) { sprites["confetti" + (it / 2) + (if (it % 2 == 0) "a" else "b")] }

    private val phase = IntArray(shellCount)
    private val age = FloatArray(shellCount)
    private val rise = FloatArray(shellCount)
    private val x0 = FloatArray(shellCount)
    private val bx = FloatArray(shellCount)
    private val by = FloatArray(shellCount)
    private val kind = IntArray(shellCount)
    private val col = IntArray(shellCount)
    private val col2 = IntArray(shellCount)
    private val smk = IntArray(shellCount)
    private val sway = FloatArray(shellCount)
    private val smx = FloatArray(shellCount)
    private val smy = FloatArray(shellCount)
    private val sma = FloatArray(shellCount) { 99f }

    private val total = shellCount * starCount
    private val sx = FloatArray(total)
    private val sy = FloatArray(total)
    private val svx = FloatArray(total)
    private val svy = FloatArray(total)
    private val slife = FloatArray(total)
    private val sbeat = FloatArray(total)
    private val scol = IntArray(total)
    private var nextLaunch = 1.5f

    private val qx = FloatArray(confettiCount)
    private val qy = FloatArray(confettiCount)
    private val qv = FloatArray(confettiCount)
    private val qph = FloatArray(confettiCount)
    private val qrate = FloatArray(confettiCount)
    private val qrot = FloatArray(confettiCount)
    private val qspin = FloatArray(confettiCount)
    private val qflip = FloatArray(confettiCount)
    private val qfr = FloatArray(confettiCount)
    private val qsz = FloatArray(confettiCount)
    private val qspr = IntArray(confettiCount)

    init {
        for (j in 0 until confettiCount) spawnConfetti(j, true)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun mask(mx: Float, my: Float): Float =
        if (env.home) AtmosMath.heroMaskX(mx, TEXT_SIDE_FLOOR) * AtmosMath.heroMaskY(my) else AtmosMath.profilesMask(mx, my)

    private fun launch(b: Int) {
        phase[b] = RISING
        age[b] = 0f
        rise[b] = RISE_MIN + rand.next() * (RISE_MAX - RISE_MIN)
        bx[b] = if (env.home) 420f + rand.next() * 470f else 110f + rand.next() * 740f
        by[b] = if (env.home) 78f + rand.next() * 46f else 110f + rand.next() * 150f
        x0[b] = bx[b] + (rand.next() - 0.5f) * 90f
        sway[b] = rand.next() * TWO_PI
        kind[b] = (rand.next() * 5).toInt()
        col[b] = when (kind[b]) {
            WILLOW -> GOLD
            CRACKLE -> if (rand.next() < 0.5f) SILVER else GOLD
            else -> (rand.next() * 5).toInt()
        }
        col2[b] = (col[b] + 1 + (rand.next() * 4).toInt()) % 6
        smk[b] = if (rand.next() < 0.5f) 0 else 1
        launches++
    }

    private fun burst(b: Int) {
        phase[b] = BURST
        age[b] = 0f
        smx[b] = bx[b]
        smy[b] = by[b]
        sma[b] = 0f
        bursts++
        val k = kind[b]
        val tiltC = cos(0.9f + rand.next() * 0.5f)
        val spin = rand.next() * TWO_PI
        for (q in 0 until starCount) {
            val s = b * starCount + q
            var dx: Float
            var dy: Float
            var speed = BURST_SPEED
            if (k == RING) {
                val a = TWO_PI * q / starCount + spin
                dx = cos(a)
                dy = sin(a) * tiltC
                val c = cos(spin * 0.5f)
                val n = sin(spin * 0.5f)
                val t = dx * c - dy * n
                dy = dx * n + dy * c
                dx = t
                speed *= 0.92f + 0.06f * rand.next()
            } else {
                val z = 2f * rand.next() - 1f
                val az = TWO_PI * rand.next()
                val r = sqrt(1f - z * z)
                dx = r * cos(az)
                dy = r * sin(az)
                speed *= 0.86f + 0.14f * rand.next()
                if (k == WILLOW) speed *= 0.62f
                if (k == TWO && (q and 1) == 1) speed *= 0.52f
            }
            sx[s] = bx[b]
            sy[s] = by[b]
            svx[s] = dx * speed
            svy[s] = dy * speed
            slife[s] = STAR_LIFE * (0.8f + 0.4f * rand.next()) * (if (k == WILLOW) 1.7f else 1f)
            sbeat[s] = rand.next()
            scol[s] = if (k == TWO && (q and 1) == 1) col2[b] else col[b]
        }
    }

    private fun spawnConfetti(q: Int, anywhere: Boolean) {
        qx[q] = -40f + rand.next() * (STAGE_W + 60f)
        qy[q] = if (anywhere) rand.next() * bottom() else -12f - rand.next() * 30f
        qv[q] = CONF_FALL + rand.next() * CONF_FALL_VAR
        qph[q] = rand.next() * TWO_PI
        qrate[q] = 1.6f + 1.6f * rand.next()
        qrot[q] = rand.next() * TWO_PI
        qspin[q] = (rand.next() - 0.5f) * 2.4f
        qflip[q] = rand.next() * TWO_PI
        qfr[q] = 2.5f + 4f * rand.next()
        qsz[q] = 10f + 6f * rand.next()
        qspr[q] = (rand.next() * 12).toInt()
    }

    override fun step(dt: Float) {
        moods.step(dt)
        if (mode == Mode.DAY) stepConfetti(dt) else stepShells(dt)
    }

    private fun stepShells(dt: Float) {
        nextLaunch -= dt
        for (b in 0 until shellCount) {
            sma[b] += dt
            if (phase[b] == WAITING) {
                if (nextLaunch <= 0f) {
                    launch(b)
                    nextLaunch = p[GAP_MIN] + rand.next() * (p[GAP_MAX] - p[GAP_MIN])
                }
                continue
            }
            age[b] += dt
            if (phase[b] == RISING) {
                if (age[b] >= rise[b]) burst(b)
                continue
            }
            val drag = exp(-DRAG * dt)
            val g = GRAVITY * (if (kind[b] == WILLOW) 1.25f else 1f) * dt
            val from = b * starCount
            for (s in from until from + starCount) {
                svx[s] *= drag
                svy[s] = svy[s] * drag + g
                sx[s] += svx[s] * dt
                sy[s] += svy[s] * dt
            }
            if (age[b] > STAR_LIFE * 1.2f * (if (kind[b] == WILLOW) 1.7f else 1f)) phase[b] = WAITING
        }

        washAlpha = 0f
        val peak = if (lessFlashing) SOFT_WASH_PEAK else WASH_PEAK
        val length = if (lessFlashing) SOFT_WASH_TIME else WASH_TIME
        for (b in 0 until shellCount) {
            if (phase[b] != BURST || age[b] >= length) continue
            val w = age[b] / length
            val a = peak * (if (lessFlashing) sin(w * PI) else (1f - w) * (1f - w))
            if (a > washAlpha) {
                washAlpha = a
                washColour = col[b]
            }
        }
    }

    private fun stepConfetti(dt: Float) {
        val bot = bottom()
        for (q in 0 until confettiCount) {
            qph[q] += qrate[q] * dt
            val c = cos(qph[q])
            qx[q] += (CONF_DRIFT + CONF_SWING * qrate[q] * c) * dt
            qy[q] += qv[q] * (0.65f + 0.7f * c * c) * dt
            qrot[q] += qspin[q] * dt
            qflip[q] += qfr[q] * dt
            if (qy[q] > bot + 10f || qx[q] > STAGE_W + 30f) spawnConfetti(q, false)
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        if (mode == Mode.DAY) drawConfetti(sink, master) else drawShells(sink, master)
        sink.additive(false)
    }

    private fun drawShells(sink: AtmosSink, master: Float) {
        sink.additive(false)
        for (b in 0 until shellCount) {
            if (sma[b] > SMOKE_TIME) continue
            val u = sma[b] / SMOKE_TIME
            val a = SMOKE_PEAK * AtmosMath.smooth(u / 0.18f) * (1f - u) * mask(smx[b], smy[b]) * master
            if (a <= 0.005f) continue
            val size = 110f + 130f * sqrt(u)
            sink.quad(sprSmoke[smk[b]], smx[b] + 14f * sma[b], smy[b] + 5f * sma[b], size, size, 0.2f * sma[b] + b, 1f, a)
        }

        sink.additive(true)
        val amount = env.amount
        val washPeak = if (lessFlashing) SOFT_WASH_PEAK else WASH_PEAK
        val washTime = if (lessFlashing) SOFT_WASH_TIME else WASH_TIME
        for (b in 0 until shellCount) {
            if (phase[b] == WAITING) continue
            if (phase[b] == RISING) {
                drawRocket(sink, b, master)
                continue
            }
            val m = mask(bx[b], by[b]) * master
            if (age[b] < washTime) {
                val w = age[b] / washTime
                val a = washPeak * (if (lessFlashing) sin(w * PI) else (1f - w) * (1f - w)) * master
                sink.quad(tint[col[b]], bx[b], by[b], 760f, 560f, 0f, 1f, a)
            }
            if (!lessFlashing && age[b] < FLASH_TIME) {
                sink.quad(sprFlash, bx[b], by[b], 170f, 170f, 0f, 1f, (1f - age[b] / FLASH_TIME) * m)
            }
            val crackle = kind[b] == CRACKLE && !lessFlashing
            val willow = kind[b] == WILLOW
            for (q in 0 until starCount) {
                val s = b * starCount + q
                val f = age[b] / slife[s]
                if (f >= 1f) continue
                val sm = mask(sx[s], sy[s]) * master * AtmosMath.share(amount, q, starCount)
                if (sm < 0.02f) continue
                val heat = if (f < HEAT_1) 0 else if (f < HEAT_2) 1 else if (f < HEAT_3) 2 else 3
                val a = (if (f < 0.7f) 1f else (1f - f) / 0.3f) * sm
                if (crackle && f > CRACKLE_FROM) {
                    val beat = (age[b] * CRACKLE_RATE + sbeat[s] * 7f) % 1f
                    if (beat >= 0.45f) continue
                    sink.quad(sprGlitter[if (col[b] == GOLD) 1 else 0], sx[s], sy[s], 11f, 11f, sbeat[s] * 3f, 1f, a)
                    continue
                }
                val v = sqrt(svx[s] * svx[s] + svy[s] * svy[s])
                val len = max(STAR_WIDTH * 2.2f, v * SMEAR * (if (willow) 2.2f else 1f))
                sink.quad(spark[scol[s]][heat], sx[s], sy[s], STAR_WIDTH, len, atan2(-svx[s], svy[s]),
                    if (sbeat[s] < 0.5f) -1f else 1f, a)
            }
        }
    }

    /** The rocket eases up to the burst point, weaving a little and shedding sparks. */
    private fun drawRocket(sink: AtmosSink, b: Int, master: Float) {
        for (q in 0 until 6) {
            val tt = max(0f, age[b] - q * 0.045f) / rise[b]
            val e = 1f - (1f - tt) * (1f - tt)
            val rx = x0[b] + (bx[b] - x0[b]) * e + sin(sway[b] + tt * 9f) * 2.2f * (1f - tt)
            val ry = LAUNCH_Y + (by[b] - LAUNCH_Y) * e
            val a = (if (q == 0) 0.95f else 0.6f * (1f - q / 6f)) * mask(rx, ry) * master
            if (a < 0.02f) continue
            if (q == 0) {
                sink.quad(spark[GOLD][1], rx, ry, STAR_WIDTH, 30f * (1f - tt) + 9f, PI, 1f, a)
            } else {
                val size = 5.5f - q * 0.5f
                sink.quad(sprTail[q and 1], rx + ((q * 5) % 3 - 1), ry, size, size, 0f, 1f, a)
            }
        }
    }

    private fun drawConfetti(sink: AtmosSink, master: Float) {
        sink.additive(false)
        val density = p[CONFETTI] * env.amount
        for (q in 0 until confettiCount) {
            val a = mask(qx[q], qy[q]) * master * AtmosMath.share(density, q, confettiCount)
            if (a < 0.02f) continue
            val face = cos(qflip[q])
            val squash = if (face < 0f) min(-0.12f, face) else max(0.12f, face)
            sink.quad(sprConf[qspr[q]], qx[q], qy[q], qsz[q], qsz[q] * 0.71f, qrot[q], squash, a * (0.78f + 0.22f * abs(face)))
        }
    }

    companion object {
        private const val PI = 3.1415927f
        private const val TWO_PI = 6.2831855f

        val COLOUR_NAMES = listOf("Gold", "Red", "Green", "Blue", "Violet", "Silver")
        private const val GOLD = 0
        private const val SILVER = 5

        private const val DRAG = 1.8f
        private const val GRAVITY = 70f
        private const val BURST_SPEED = 380f
        private const val STAR_LIFE = 1.9f
        private const val SMEAR = 0.21f
        private const val STAR_WIDTH = 9f
        private const val HEAT_1 = 0.10f
        private const val HEAT_2 = 0.55f
        private const val HEAT_3 = 0.82f
        private const val CRACKLE_FROM = 0.50f
        private const val CRACKLE_RATE = 16f

        private const val RISE_MIN = 0.85f
        private const val RISE_MAX = 1.25f
        private const val FLASH_TIME = 0.20f
        private const val WASH_PEAK = 0.34f
        private const val WASH_TIME = 0.75f
        private const val SOFT_WASH_PEAK = 0.16f
        private const val SOFT_WASH_TIME = 1.6f
        private const val SMOKE_TIME = 4.2f
        private const val SMOKE_PEAK = 0.13f
        private const val TEXT_SIDE_FLOOR = 0.45f
        private const val LAUNCH_Y = 300f

        private const val CONF_FALL = 34f
        private const val CONF_FALL_VAR = 22f
        private const val CONF_SWING = 14f
        private const val CONF_DRIFT = 10f

        private const val WILLOW = 1
        private const val RING = 2
        private const val CRACKLE = 3
        private const val TWO = 4

        private const val WAITING = 0
        private const val RISING = 1
        private const val BURST = 2

        private const val GAP_MIN = 0
        private const val GAP_MAX = 1
        private const val CONFETTI = 2

        val MOOD_NAMES = listOf("eveQuiet", "eveLively", "strong")

        // seconds between shells (shortest, longest), share of confetti out on 1 Jan
        private val MOODS = arrayOf(
            floatArrayOf(5.0f, 9.0f, 0.60f),
            floatArrayOf(2.4f, 4.5f, 0.85f),
            floatArrayOf(0.8f, 1.3f, 1.00f)
        )

        fun modeFor(phase: AtmospherePhase): Mode = when (phase) {
            AtmospherePhase.NEW_YEAR_MIDNIGHT -> Mode.MIDNIGHT
            AtmospherePhase.NEW_YEAR_DAY -> Mode.DAY
            else -> Mode.EVE
        }
    }
}
