package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Snow. The wind is a wave that crosses the screen, each flake has its own mass, flat crystals swing and
 * turn edge-on as they fall, clumps fall faster and straighter.
 */
class ChristmasMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    private val enhanced = tier == AtmosTier.ENHANCED
    private val fieldCount = if (enhanced) 22 else 12
    private val dotCount = if (enhanced) 22 else 5
    private val clumpCount = if (enhanced) 34 else 12
    private val crystalCount = if (enhanced) 37 else 13
    private val bigCount = if (enhanced) 6 else 3
    private val blobCount = if (enhanced) 3 else 1

    private val sprDot = sprites.run("dot", 8)
    private val sprClump = sprites.run("clump", 6)
    private val sprCrystal = sprites.run("crystal", 10)
    private val sprBig = sprites.run("crystalBig", 4)
    private val sprField = sprites.run("field", 2)
    private val sprBlob = sprites.run("close", 2)
    private val sprGlint = sprites["glint"]
    private val sprCapLeft = sprites["capLeft"]
    private val sprCapMid = sprites.run("capMid", 2)
    private val sprCapRight = sprites["capRight"]

    private val capRand = AtmosRandom(seed xor 0x2F6E2B1)
    private val landerCount = if (enhanced) 5 else 3
    private var capSerial = -1
    private var capDepth = 0f
    private val lx = FloatArray(landerCount)
    private val ly = FloatArray(landerCount)
    private val lv = FloatArray(landerCount)
    private val ls = FloatArray(landerCount)
    private val lage = FloatArray(landerCount)
    private val lwait = FloatArray(landerCount)
    private val lrot = FloatArray(landerCount)
    private val lspr = IntArray(landerCount)

    private var time = 0f
    private var gustPos = 0f

    private val fx = FloatArray(fieldCount)
    private val fy = FloatArray(fieldCount)
    private val fs = FloatArray(fieldCount)
    private val fv = FloatArray(fieldCount)
    private val fa = FloatArray(fieldCount)
    private val fvx = FloatArray(fieldCount)
    private val fk = IntArray(fieldCount)
    private val fflip = FloatArray(fieldCount)

    private val flakeCount = dotCount + clumpCount + crystalCount
    private val firstCrystal = dotCount + clumpCount
    private val x = FloatArray(flakeCount)
    private val y = FloatArray(flakeCount)
    private val vx = FloatArray(flakeCount)
    private val size = FloatArray(flakeCount)
    private val fall = FloatArray(flakeCount)
    private val alpha = FloatArray(flakeCount)
    private val lag = FloatArray(flakeCount)
    private val phase = FloatArray(flakeCount)
    private val rate = FloatArray(flakeCount)
    private val swing = FloatArray(flakeCount)
    private val rot = FloatArray(flakeCount)
    private val spin = FloatArray(flakeCount)
    private val turn = FloatArray(flakeCount)
    private val turnRate = FloatArray(flakeCount)
    private val cls = IntArray(flakeCount)
    private val spr = IntArray(flakeCount)

    private val closeCount = bigCount + blobCount
    private val cx = FloatArray(closeCount)
    private val cy = FloatArray(closeCount)
    private val cvx = FloatArray(closeCount)
    private val csz = FloatArray(closeCount)
    private val cfall = FloatArray(closeCount)
    private val cph = FloatArray(closeCount)
    private val crot = FloatArray(closeCount)
    private val cspin = FloatArray(closeCount)
    private val cturn = FloatArray(closeCount)
    private val cwait = FloatArray(closeCount)
    private val cspr = IntArray(closeCount)

    init {
        for (j in 0 until fieldCount) spawnField(j, true)
        for (j in 0 until flakeCount) {
            cls[j] = if (j < dotCount) DOT else if (j < firstCrystal) CLUMP else CRYSTAL
            spawnFlake(j, true)
        }
        for (j in 0 until closeCount) spawnClose(j, true)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun mask(px: Float, py: Float): Float =
        if (env.home) AtmosMath.heroMaskX(px, TEXT_SIDE_FLOOR) * AtmosMath.heroMaskY(py) else AtmosMath.profilesMask(px, py)

    /** 0..1: how hard the gust blows at x. A narrow crest, mostly calm between. */
    private fun gust(px: Float): Float {
        var s = sin((px - gustPos) * (PI / GUST_LENGTH))
        s *= s
        return s * s * (0.55f + 0.45f * sin(time * GUST_SLOW + 1.3f))
    }

    private fun spawnField(j: Int, anywhere: Boolean) {
        val nearer = j % 5 >= 3
        fs[j] = if (nearer) 170f + 40f * rand.next() else 105f + 30f * rand.next()
        fx[j] = -60f + rand.next() * (STAGE_W + 120f)
        fy[j] = if (anywhere) rand.next() * (bottom() + fs[j]) - fs[j] * 0.5f else -fs[j] * 0.5f
        fv[j] = (FIELD_FALL + FIELD_FALL_VAR * rand.next()) * (if (nearer) 1.9f else 1f)
        fa[j] = if (nearer) 0.85f + 0.15f * rand.next() else 0.6f + 0.3f * rand.next()
        fk[j] = if (rand.next() < 0.5f) 0 else 1
        fflip[j] = if (rand.next() < 0.5f) -1f else 1f
        fvx[j] = 0f
    }

    private fun spawnFlake(j: Int, anywhere: Boolean) {
        val k = cls[j]
        val c = CLASS[k]
        val u = rand.next()
        size[j] = c[0] + (c[1] - c[0]) * u
        fall[j] = (c[2] + (c[3] - c[2]) * sqrt(u)) * (0.9f + 0.2f * rand.next())
        alpha[j] = c[4] + (c[5] - c[4]) * rand.next()
        lag[j] = 0.35f + 1.5f * u + (if (k == CLUMP) 0.5f else 0f)
        x[j] = -120f + rand.next() * (STAGE_W + 160f)
        y[j] = if (anywhere) TOP + rand.next() * (bottom() - TOP) else TOP - rand.next() * 30f
        vx[j] = 0f
        phase[j] = rand.next() * TWO_PI
        rate[j] = FLUTTER_RATE * (0.7f + 0.6f * rand.next()) * (if (k == CRYSTAL) 18f / size[j] else 0.6f)
        swing[j] = if (k == CRYSTAL) size[j] * FLUTTER_SWING * (0.6f + 0.8f * rand.next()) else size[j] * 0.35f * rand.next()
        rot[j] = rand.next() * TWO_PI
        spin[j] = (rand.next() - 0.5f) * (if (k == CRYSTAL) 0.7f else 1.6f)
        turn[j] = rand.next() * TWO_PI
        turnRate[j] = if (k == CRYSTAL) 0.5f + 0.9f * rand.next() else 0f
        spr[j] = (rand.next() * (if (k == DOT) 8 else if (k == CLUMP) 6 else 10)).toInt()
    }

    private fun spawnClose(j: Int, first: Boolean) {
        val big = j < bigCount
        csz[j] = if (big) 28f + 18f * rand.next() else 36f + 16f * rand.next()
        cfall[j] = if (big) 34f + 14f * rand.next() else 70f + 34f * rand.next()
        cx[j] = 260f + rand.next() * (STAGE_W - 300f)
        cy[j] = if (first) rand.next() * bottom() * 0.8f else -csz[j]
        cwait[j] = if (first) 0f else rand.next() * CLOSE_GAP * p[CLOSE_GAP_SCALE]
        cvx[j] = 0f
        cph[j] = rand.next() * TWO_PI
        crot[j] = rand.next() * TWO_PI
        cspin[j] = (rand.next() - 0.5f) * 0.5f
        cturn[j] = rand.next() * TWO_PI
        cspr[j] = (rand.next() * (if (big) 4 else 2)).toInt()
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        stepCap(dt)
        gustPos += p[GUST_SPEED] * dt
        val bot = bottom()
        val windBase = p[WIND_BASE]
        val gustPeak = p[GUST_PEAK]
        val fallScale = p[FALL_SCALE]

        for (j in 0 until fieldCount) {
            fvx[j] += ((windBase + gustPeak * gust(fx[j])) * FIELD_WIND - fvx[j]) * dt * 0.8f
            fx[j] += fvx[j] * dt
            fy[j] += fv[j] * fallScale * dt
            if (fy[j] - fs[j] * 0.5f > bot) spawnField(j, false)
            if (fx[j] > STAGE_W + 90f) fx[j] -= STAGE_W + 180f
        }

        for (j in 0 until flakeCount) {
            val depth = CLASS[cls[j]][6]
            val g = gust(x[j])
            vx[j] += ((windBase + gustPeak * g) * depth - vx[j]) * dt / lag[j]
            phase[j] += rate[j] * dt
            val s = sin(phase[j])
            val c = cos(phase[j])
            x[j] += (vx[j] + swing[j] * rate[j] * c) * dt
            y[j] += fall[j] * fallScale * (1f - GUST_LIFT * g) * (1f - FLUTTER_SWOOP + 2f * FLUTTER_SWOOP * c * c) * dt
            rot[j] += spin[j] * dt
            turn[j] += turnRate[j] * (0.6f + 0.8f * s * s) * dt
            if (y[j] > bot + size[j] || x[j] > STAGE_W + 60f) spawnFlake(j, false)
        }

        for (j in 0 until closeCount) {
            if (cwait[j] > 0f) {
                cwait[j] -= dt
                continue
            }
            val big = j < bigCount
            val g = gust(cx[j])
            cvx[j] += ((windBase + gustPeak * g) * 1.25f - cvx[j]) * dt / (if (big) 1.6f else 2.4f)
            cph[j] += (if (big) 1.1f else 0.5f) * dt
            val c = cos(cph[j])
            cx[j] += (cvx[j] + (if (big) csz[j] * 0.8f * 1.1f * c else 6f * c)) * dt
            cy[j] += cfall[j] * (0.5f + 0.5f * fallScale) * (1f - GUST_LIFT * g) * (if (big) 0.72f + 0.56f * c * c else 1f) * dt
            crot[j] += cspin[j] * dt
            cturn[j] += 0.55f * dt
            if (cy[j] - csz[j] > bot || cx[j] > STAGE_W + 80f) spawnClose(j, false)
        }
    }

    private fun spawnLander(j: Int, first: Boolean) {
        ls[j] = 4.5f + 3.5f * capRand.next()
        lx[j] = env.focusX + CAP_INSET + 6f + capRand.next() * max(0f, env.focusW - 2f * CAP_INSET - 12f)
        ly[j] = env.focusY - 20f - capRand.next() * 8f
        lv[j] = 12f + 8f * capRand.next()
        lage[j] = 0f
        lwait[j] = if (first) capRand.next() * 3f else 0.4f + capRand.next() * 2.2f
        lspr[j] = (capRand.next() * 6f).toInt().coerceAtMost(5)
        lrot[j] = capRand.next() * 6.2831855f
    }

    private fun capHeight(): Float = CAP_H * (CAP_START + (1f - CAP_START) * AtmosMath.smooth(capDepth))

    /** Snow settles on the card that holds the focus and starts again on the next one. */
    private fun stepCap(dt: Float) {
        if (!env.hasFocus) return
        if (env.focusSerial != capSerial) {
            capSerial = env.focusSerial
            capDepth = 0f
            for (j in 0 until landerCount) spawnLander(j, true)
        }
        capDepth = min(1f, capDepth + dt / CAP_SECONDS)
        val surface = env.focusY - capHeight() * 0.43f
        for (j in 0 until landerCount) {
            if (lwait[j] > 0f) {
                lwait[j] -= dt
                continue
            }
            lage[j] += dt
            ly[j] += lv[j] * dt
            lx[j] += sin(lage[j] * 1.7f + j) * 5f * dt
            lrot[j] += 0.8f * dt
            if (ly[j] >= surface) spawnLander(j, false)
        }
    }

    override val hasFocusDetail: Boolean get() = true

    override fun drawFocus(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f || !env.home || !env.hasFocus || env.amount <= 0f || env.focusSerial != capSerial) return
        sink.additive(false)
        val a = min(1f, capDepth * 14f) * master
        if (a > 0.01f) {
            val h = capHeight()
            val left = env.focusX + CAP_INSET
            val right = env.focusX + env.focusW - CAP_INSET
            val middle = right - left - 2f * CAP_END_W
            if (middle > 0f) {
                val tiles = max(1, Math.round(middle / CAP_MID_W))
                val tile = middle / tiles
                sink.quad(sprCapLeft, left, env.focusY, CAP_END_W + 0.25f, h, 0f, 1f, a)
                for (t in 0 until tiles) {
                    sink.quad(sprCapMid[(t + capSerial) and 1], left + CAP_END_W + t * tile, env.focusY, tile + 0.25f, h, 0f, 1f, a)
                }
                sink.quad(sprCapRight, right, env.focusY, CAP_END_W, h, 0f, 1f, a)
            }
        }
        for (j in 0 until landerCount) {
            if (lwait[j] > 0f) continue
            sink.quad(sprClump[lspr[j]], lx[j], ly[j], ls[j], ls[j], lrot[j], 1f, 0.9f * min(1f, lage[j] * 2.2f) * master)
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        val amount = env.amount
        sink.additive(false)

        val fieldShare = p[FIELDS] * amount
        for (j in 0 until fieldCount) {
            val a = fa[j] * mask(fx[j], fy[j] + fs[j] * 0.5f) * master * AtmosMath.share(fieldShare, j, fieldCount)
            if (a < 0.01f) continue
            sink.quad(sprField[fk[j]], fx[j], fy[j], fs[j], fs[j], 0f, fflip[j], a)
        }

        val clumpShare = p[CLUMPS] * amount
        val crystalShare = p[CRYSTALS] * amount
        for (j in 0 until flakeCount) {
            val out = if (j < firstCrystal) AtmosMath.share(clumpShare, j, firstCrystal)
                else AtmosMath.share(crystalShare, j - firstCrystal, crystalCount)
            val m = mask(x[j], y[j]) * master * out
            if (m < 0.01f) continue
            val sz = size[j]
            when (cls[j]) {
                CRYSTAL -> {
                    val face = abs(cos(turn[j]))
                    val tilt = rot[j] + FLUTTER_TILT * sin(phase[j])
                    sink.quad(sprCrystal[spr[j]], x[j], y[j], sz, sz, tilt, 0.52f + 0.48f * face, alpha[j] * (0.72f + 0.28f * face) * m)
                }
                DOT -> sink.quad(sprDot[spr[j]], x[j], y[j], sz, sz, rot[j], 1f, alpha[j] * m)
                else -> sink.quad(sprClump[spr[j]], x[j], y[j], sz, sz, rot[j], 1f, alpha[j] * m)
            }
        }

        sink.additive(true)
        val glint = p[GLINT]
        for (j in firstCrystal until flakeCount) {
            val f = cos(turn[j] + spr[j])
            if (f < 0.9f) continue
            val a = (f.pow(GLINT_SHARPNESS) * mask(x[j], y[j]) * master * 0.85f * glint *
                AtmosMath.share(crystalShare, j - firstCrystal, crystalCount)).coerceAtMost(1f)
            if (a < 0.03f) continue
            sink.quad(sprGlint, x[j], y[j], size[j] * 0.9f, size[j] * 0.9f, 0f, 1f, a)
        }
        sink.additive(false)

        for (j in 0 until closeCount) {
            if (cwait[j] > 0f) continue
            if (AtmosMath.share(amount, j, closeCount) <= 0f) continue
            val big = j < bigCount
            val m = (if (env.home) AtmosMath.heroMaskX(cx[j], 0f) * AtmosMath.heroMaskY(cy[j] + csz[j] * 0.5f)
                else AtmosMath.profilesMask(cx[j], cy[j])) * master
            if (m < 0.01f) continue
            if (big) {
                val face = abs(cos(cturn[j]))
                sink.quad(sprBig[cspr[j]], cx[j], cy[j], csz[j], csz[j], crot[j] + 0.35f * sin(cph[j]),
                    0.55f + 0.45f * face, (0.70f + 0.25f * face) * m)
            } else {
                sink.quad(sprBlob[cspr[j]], cx[j], cy[j], csz[j], csz[j], crot[j], 1f, 0.85f * m)
            }
        }
    }

    companion object {
        private const val PI = 3.1415927f
        private const val TWO_PI = 6.2831855f
        private const val GUST_LENGTH = 1500f
        private const val GUST_SLOW = 0.071f
        private const val DOT = 0
        private const val CLUMP = 1
        private const val CRYSTAL = 2

        // sizeMin, sizeMax, fallMin, fallMax, alphaMin, alphaMax, share of the wind shown
        private val CLASS = arrayOf(
            floatArrayOf(2.0f, 4.5f, 11f, 19f, 0.40f, 0.70f, 0.35f),
            floatArrayOf(6.0f, 12f, 26f, 44f, 0.75f, 1.00f, 0.65f),
            floatArrayOf(14f, 26f, 19f, 31f, 0.88f, 1.00f, 0.85f)
        )
        private const val FLUTTER_SWING = 0.9f
        private const val FLUTTER_RATE = 1.5f
        private const val FLUTTER_TILT = 0.42f
        private const val FLUTTER_SWOOP = 0.30f
        private const val GUST_LIFT = 0.30f
        private const val CAP_SECONDS = 40f
        private const val CAP_INSET = 5f
        private const val CAP_END_W = 14f
        private const val CAP_MID_W = 44f
        private const val CAP_H = 11f
        private const val CAP_START = 0.25f
        private const val TEXT_SIDE_FLOOR = 0.34f
        private const val TOP = -26f
        private const val GLINT_SHARPNESS = 48
        private const val FIELD_FALL = 10f
        private const val FIELD_FALL_VAR = 8f
        private const val FIELD_WIND = 0.25f
        private const val CLOSE_GAP = 2.5f

        private const val WIND_BASE = 0
        private const val GUST_PEAK = 1
        private const val GUST_SPEED = 2
        private const val FALL_SCALE = 3
        private const val FIELDS = 4
        private const val CLUMPS = 5
        private const val CRYSTALS = 6
        private const val GLINT = 7
        private const val CLOSE_GAP_SCALE = 8

        val MOOD_NAMES = listOf("gentle", "flurry", "stillNight", "strong")

        // steady wind, gust crest, gust front speed, fall speed, share of fields, of dots and clumps, of crystals, glint, wait between close flakes
        private val MOODS = arrayOf(
            floatArrayOf(7f, 58f, 170f, 1.00f, 1.00f, 1.00f, 1.00f, 1.0f, 1.0f),
            floatArrayOf(34f, 150f, 300f, 1.45f, 1.00f, 1.00f, 0.70f, 0.8f, 0.6f),
            floatArrayOf(1f, 8f, 90f, 0.55f, 0.35f, 0.30f, 1.00f, 1.8f, 0.3f),
            floatArrayOf(10f, 70f, 180f, 1.12f, 1.00f, 1.00f, 1.00f, 1.3f, 0.4f)
        )
    }
}
