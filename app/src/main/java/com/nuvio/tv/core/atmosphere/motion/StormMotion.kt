package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Rain, water on the glass and lightning. Rain comes in waves, a streak's length follows its speed, drops on
 * the glass stick and run, and a strike is two to four strokes down one channel that light everything else.
 * Never more than two flashes start inside [FLASH_WINDOW], whatever falls when.
 */
class StormMotion(
    tier: AtmosTier,
    sprites: AtmosSprites,
    seed: Int,
    mood: String? = null,
    private val lessFlashing: Boolean = false
) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    /** Counts full strikes, so a listener can answer each one with thunder. */
    var strikes = 0
        private set

    /** Counts the soft flashes far behind the rain. */
    var farFlashes = 0
        private set

    private val enhanced = tier == AtmosTier.ENHANCED
    private val sheetCount = if (enhanced) 46 else 22
    private val midCount = if (enhanced) 80 else 30
    private val nearCount = if (enhanced) 36 else 14
    private val splashCount = if (enhanced) 8 else 4
    private val dropCount = if (enhanced) 10 else 5

    private val sprSheet = sprites.run("sheet", 3)
    private val sprMid = sprites.run("streakMid", 3)
    private val sprNear = sprites.run("streakNear", 3)
    private val sprDrop = sprites.run("drop", 4)
    private val sprBead = sprites.run("bead", 2)
    private val sprSplash = sprites.run("splash", 3)
    private val sprGlow = sprites.run("glow", 2)
    private val sprTrail = sprites["trail"]
    private val sprDropFlash = sprites["dropFlash"]
    private val sprBolt = sprites["bolt"]

    private var time = 0f
    private var firstStep = true
    private var strikePace = 1f
    private var gustPos = 0f
    private var flash = 0f
    private var splashSerial = -1

    private val hx = FloatArray(sheetCount)
    private val hy = FloatArray(sheetCount)
    private val hs = FloatArray(sheetCount)
    private val hv = FloatArray(sheetCount)
    private val ha = FloatArray(sheetCount)
    private val hk = IntArray(sheetCount)
    private val hflip = FloatArray(sheetCount)

    private val streakCount = midCount + nearCount
    private val x = FloatArray(streakCount)
    private val y = FloatArray(streakCount)
    private val speed = FloatArray(streakCount)
    private val alpha = FloatArray(streakCount)
    private val spr = IntArray(streakCount)

    private val px = FloatArray(splashCount)
    private val pt = FloatArray(splashCount)
    private val pw = FloatArray(splashCount)

    private val gx = FloatArray(dropCount)
    private val gy = FloatArray(dropCount)
    private val gs = FloatArray(dropCount)
    private val gvy = FloatArray(dropCount)
    private val gvx = FloatArray(dropCount)
    private val gtarget = FloatArray(dropCount)
    private val gtimer = FloatArray(dropCount)
    private val gage = FloatArray(dropCount)
    private val gfade = FloatArray(dropCount)
    private val gstate = IntArray(dropCount)
    private val gspr = IntArray(dropCount)
    private val gnodes = IntArray(dropCount)
    private val nx = FloatArray(dropCount * NODES)
    private val ny = FloatArray(dropCount * NODES)

    private val sx0 = FloatArray(MAX_SEG)
    private val sy0 = FloatArray(MAX_SEG)
    private val sx1 = FloatArray(MAX_SEG)
    private val sy1 = FloatArray(MAX_SEG)
    private val sw = FloatArray(MAX_SEG)
    private val sb = FloatArray(MAX_SEG)
    private var segs = 0
    private var strikeAge = 99f
    private var strikeKind = 0
    private var glowX = 600f
    private var glowY = 30f
    private var glowRot = 0f
    private var glowK = 0
    private var strikeAt = Float.POSITIVE_INFINITY
    private var nextFar = 0f

    private val strokeAt = FloatArray(MAX_STROKES)
    private val strokeLevel = FloatArray(MAX_STROKES)
    private val strokeHold = FloatArray(MAX_STROKES)
    private var strokeCount = 0
    private var onsetLast = -99f
    private var onsetBefore = -99f

    /** Every stroke that was let through, counted for the tests that watch them on screen. */
    internal var strokesLit = 0
        private set

    /** How strongly the current flash lights the scene, 0 when dark. */
    internal val light: Float get() = flash

    init {
        for (j in 0 until sheetCount) spawnSheet(j, true)
        for (j in 0 until streakCount) spawnStreak(j, true)
        for (j in 0 until splashCount) spawnSplash(j)
        for (j in 0 until dropCount) spawnDrop(j, true)
        nextFar = FAR_MIN + rand.next() * (FAR_MAX - FAR_MIN)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    /**
     * Seconds before the next full strike at the earliest. A change of mood never brings it sooner, a change of
     * amount brings it no sooner than [STRIKE_RESUME_MIN] from then, and a mood without strikes says infinity while
     * strikes come back no sooner than [STRIKE_RESUME_MIN] after it ends. Whatever relies on it, such as a far
     * thunder, has to be over within [STRIKE_RESUME_MIN].
     */
    val quietFor: Float get() = strikeAt - time

    /**
     * The next strike is set in seconds when the last one falls, so a change of mood moves the one after it and
     * [quietFor] stays true. The mean gap is [STRIKE_MEAN] over the mood's rate and the viewer's pace, never
     * under [STRIKE_GAP_MIN]. Strikes that come back after a mood without them wait [STRIKE_RESUME_MIN] to 36 s, not
     * a gap worked out from a rate that is still easing up from nothing.
     */
    private fun scheduleStrike() {
        val rate = p[STRIKE_RATE] * env.pace
        if (rate <= 0f) {
            strikeAt = Float.POSITIVE_INFINITY
            return
        }
        val gap = (STRIKE_MEAN / rate) * (0.5f + rand.next())
        strikeAt = time + when {
            firstStep -> FIRST_STRIKE_MIN + rand.next() * FIRST_STRIKE_SPREAD
            strikeAt == Float.POSITIVE_INFINITY -> STRIKE_RESUME_MIN + rand.next() * STRIKE_RESUME_SPREAD
            else -> maxOf(STRIKE_GAP_MIN, gap)
        }
        strikePace = env.pace
    }

    /** A new Amount shows within seconds: the wait left is scaled, but never brought under what [quietFor] said. */
    private fun retime() {
        val scaled = time + (strikeAt - time) * strikePace / env.pace
        strikeAt = if (scaled >= strikeAt) scaled else maxOf(scaled, minOf(strikeAt, time + STRIKE_RESUME_MIN))
        strikePace = env.pace
    }

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun mask(mx: Float, my: Float): Float =
        if (env.home) AtmosMath.heroMaskX(mx, TEXT_SIDE_FLOOR) * AtmosMath.heroMaskY(my) else AtmosMath.profilesMask(mx, my)

    private fun gust(at: Float): Float {
        var s = sin((at - gustPos) * (PI / GUST_LENGTH))
        s *= s
        return s * s * (0.6f + 0.4f * sin(time * 0.13f + 0.7f))
    }

    private fun spawnSheet(j: Int, anywhere: Boolean) {
        hs[j] = 100f + 40f * rand.next()
        hx[j] = -120f + rand.next() * (STAGE_W + 160f)
        hy[j] = if (anywhere) rand.next() * (bottom() + hs[j]) - hs[j] else -hs[j] * (0.5f + rand.next())
        hv[j] = SHEET_SPEED * (0.8f + 0.4f * rand.next()) * (hs[j] / 120f)
        ha[j] = 0.85f + 0.35f * rand.next()
        hk[j] = (rand.next() * 3).toInt()
        hflip[j] = if (rand.next() < 0.5f) -1f else 1f
    }

    private fun spawnStreak(j: Int, anywhere: Boolean) {
        val near = j >= midCount
        speed[j] = (if (near) NEAR_SPEED else MID_SPEED) * (0.8f + 0.4f * rand.next())
        alpha[j] = if (near) 0.70f + 0.45f * rand.next() else 0.65f + 0.50f * rand.next()
        x[j] = -150f + rand.next() * (STAGE_W + 170f)
        y[j] = if (anywhere) rand.next() * bottom() else -rand.next() * 80f
        spr[j] = (rand.next() * 3).toInt()
    }

    private fun spawnSplash(j: Int) {
        px[j] = env.focusX + 8f + rand.next() * (env.focusW - 16f)
        pt[j] = -(0.03f + rand.next() * 0.35f)
        pw[j] = 20f + 8f * rand.next()
    }

    private fun spawnDrop(j: Int, first: Boolean) {
        gx[j] = if (env.home) 330f + rand.next() * 600f else 40f + rand.next() * 880f
        gy[j] = 14f + rand.next() * (if (env.home) 120f else 200f)
        gs[j] = 9f + 8f * rand.next()
        gstate[j] = if (first && rand.next() < 0.6f) SIT else WAIT
        gtimer[j] = if (gstate[j] == SIT) rand.next() * SIT_MAX else 0.3f + rand.next() * 2.5f
        gage[j] = if (gstate[j] == SIT) 1f else 0f
        gvy[j] = 0f
        gvx[j] = 0f
        gfade[j] = 1f
        gnodes[j] = 0
        gspr[j] = (rand.next() * 4).toInt()
    }

    private fun pushNode(j: Int) {
        var k = gnodes[j]
        val base = j * NODES
        if (k >= NODES) {
            for (q in 1 until NODES) {
                nx[base + q - 1] = nx[base + q]
                ny[base + q - 1] = ny[base + q]
            }
            k = NODES - 1
        }
        nx[base + k] = gx[j]
        ny[base + k] = gy[j]
        gnodes[j] = k + 1
    }

    private fun addSeg(ax: Float, ay: Float, bx: Float, by: Float, width: Float, bright: Float) {
        if (segs >= MAX_SEG) return
        sx0[segs] = ax
        sy0[segs] = ay
        sx1[segs] = bx
        sy1[segs] = by
        sw[segs] = width
        sb[segs] = bright
        segs++
    }

    /** Short legs that head down but wander, with thinner, dimmer forks peeling off. The trunk always reaches the fade. */
    private fun channel(startX: Float, startY: Float, startDir: Float, legs: Int, legLen: Float, width: Float, bright: Float, depth: Int) {
        var cx = startX
        var cy = startY
        var dir = startDir
        var k = 0
        while (k < legs || (depth == 0 && cy < bottom() && k < 24)) {
            dir += (rand.next() - 0.5f) * 0.95f
            dir *= 0.82f
            val l = legLen * (0.6f + 0.8f * rand.next())
            val qx = cx + sin(dir) * l
            val qy = cy + cos(dir) * l
            addSeg(cx, cy, qx, qy, width, bright * (1f - 0.25f * min(1f, k.toFloat() / legs)))
            val forkChance = if (depth > 0) 0.25f else 0.42f
            val mayFork = depth == 0 || k < legs - 1
            if (depth < 2 && k > 0 && mayFork && forkChance > rand.next()) {
                val side = if (rand.next() < 0.5f) -1f else 1f
                val lean = 0.5f + 0.5f * rand.next()
                val forkLegs = 2 + (rand.next() * 4).toInt()
                channel(qx, qy, dir + side * lean, forkLegs, legLen * 0.8f, width * 0.58f, bright * 0.5f, depth + 1)
            }
            cx = qx
            cy = qy
            k++
        }
    }

    /** A stroke [at] seconds into the flash, dropped when it would be the third start inside [FLASH_WINDOW]. */
    private fun addStroke(at: Float, level: Float, hold: Float) {
        val t = time + at
        if (strokeCount >= MAX_STROKES || t - onsetBefore < FLASH_WINDOW || t < onsetLast) return
        strokeAt[strokeCount] = at
        strokeLevel[strokeCount] = level
        strokeHold[strokeCount] = hold
        strokeCount++
        onsetBefore = onsetLast
        onsetLast = t
        strokesLit++
    }

    private fun strokes(kind: Int) {
        strokeCount = 0
        if (lessFlashing) {
            addStroke(0f, 1f, 0f)
            return
        }
        if (kind == FAR) {
            addStroke(0f, 1f, STROKE_HOLD)
            if (rand.next() < FAR_DOUBLE) addStroke(STROKE_GAP + rand.next() * STROKE_GAP_SPREAD, 0.4f + 0.25f * rand.next(), STROKE_HOLD)
            return
        }
        val n = 2 + min(2, (rand.next() * 3f).toInt())
        val second = STROKE_GAP + rand.next() * STROKE_GAP_SPREAD
        addStroke(0f, 1f, FIRST_HOLD)
        addStroke(second, 0.72f + 0.18f * rand.next(), STROKE_HOLD)
        if (n < 3) return
        val third = RESTRIKE_AT + rand.next() * RESTRIKE_SPREAD
        addStroke(third, 0.55f + 0.2f * rand.next(), STROKE_HOLD)
        if (n < 4) return
        addStroke(maxOf(third + STROKE_GAP + rand.next() * STROKE_GAP_SPREAD, second + RESTRIKE_AT), 0.45f + 0.2f * rand.next(), STROKE_HOLD)
    }

    private fun strike(kind: Int) {
        strikeKind = kind
        strikeAge = 0f
        strokes(kind)
        segs = 0
        glowX = if (env.home) 440f + rand.next() * 440f else 120f + rand.next() * 720f
        glowY = 20f + rand.next() * 30f
        glowRot = (rand.next() - 0.5f) * 0.6f
        glowK = if (rand.next() < 0.5f) 0 else 1
        if (kind == FAR) farFlashes++
        if (kind == FULL) {
            strikes++
            if (!lessFlashing) {
                val startX = glowX + (rand.next() - 0.5f) * 60f
                val startDir = (rand.next() - 0.5f) * 0.5f
                channel(startX, -8f, startDir, 9 + (rand.next() * 4).toInt(), 19f, 9f, 1f, 0)
            }
        }
    }

    /**
     * Each stroke is full at once, holds for at least a frame at 30 a second, then falls to nothing before the
     * next one, so the dark between them shows. Less flashing keeps one slow swell instead.
     */
    private fun envelope(a: Float): Float {
        if (strokeCount == 0) return 0f
        if (lessFlashing) {
            val u = a / SOFT_LENGTH
            if (u >= 1f || u < 0f) return 0f
            val s = sin(u * PI)
            return s * s
        }
        var e = 0f
        for (k in 0 until strokeCount) {
            val b = a - strokeAt[k]
            if (b < 0f) break
            val f = b - strokeHold[k]
            val v = strokeLevel[k] * (if (f < 0f) 1f else if (f < FALL_LENGTH) exp(-f / FALL_TAU) else 0f)
            if (v > e) e = v
        }
        return e
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        gustPos += p[GUST_SPEED] * dt
        val bot = bottom()
        val slantBase = p[SLANT_BASE]
        val slantGust = p[SLANT_GUST]
        val speedScale = p[SPEED_SCALE]

        strikeAge += dt
        if (p[STRIKE_RATE] <= 0f) strikeAt = Float.POSITIVE_INFINITY
        else if (strikeAt == Float.POSITIVE_INFINITY) scheduleStrike()
        else if (env.pace != strikePace) retime()
        firstStep = false
        nextFar -= dt * p[FAR_RATE] * env.pace
        if (time >= strikeAt) {
            strike(FULL)
            scheduleStrike()
        } else if (nextFar <= 0f && strikeAge > FAR_SPACING && strikeAt - time > 4f) {
            strike(FAR)
            nextFar = FAR_MIN + rand.next() * (FAR_MAX - FAR_MIN)
        }
        val e = envelope(strikeAge)
        flash = when {
            lessFlashing -> e * SOFT_ON_RAIN
            strikeKind == FULL -> e
            else -> e * FAR_ON_RAIN
        }

        for (j in 0 until sheetCount) {
            val g = gust(hx[j])
            val th = slantBase + slantGust * g
            val v = hv[j] * speedScale * (1f + GUST_FASTER * g)
            hx[j] += sin(th) * v * dt
            hy[j] += cos(th) * v * dt
            if (hy[j] - hs[j] * 0.5f > bot || hx[j] > STAGE_W + 90f) spawnSheet(j, false)
        }

        for (j in 0 until streakCount) {
            val g = gust(x[j])
            val th = slantBase + slantGust * g
            val v = speed[j] * speedScale * (1f + GUST_FASTER * g)
            x[j] += sin(th) * v * dt
            y[j] += cos(th) * v * dt
            if (y[j] - speed[j] * EXPOSURE > bot || x[j] > STAGE_W + 40f) spawnStreak(j, false)
        }

        if (env.hasFocus) {
            splashSerial = env.focusSerial
            for (j in 0 until splashCount) {
                pt[j] += dt * (if (pt[j] < 0f) p[SPLASH_RATE] else 1f) * (1f + 0.8f * gust(px[j]))
                if (pt[j] > 3f * SPLASH_FRAME || px[j] < env.focusX || px[j] > env.focusX + env.focusW) spawnSplash(j)
            }
        }

        val glassBottom = bot - 26f
        for (j in 0 until dropCount) {
            when (gstate[j]) {
                WAIT -> {
                    gtimer[j] -= dt * p[DROP_RATE]
                    if (gtimer[j] <= 0f) {
                        gstate[j] = SIT
                        gtimer[j] = SIT_MIN + rand.next() * (SIT_MAX - SIT_MIN)
                        gage[j] = 0f
                    }
                }
                SIT -> {
                    gage[j] += dt
                    gtimer[j] -= dt
                    if (gtimer[j] <= 0f) {
                        gstate[j] = RUN
                        gtimer[j] = 0f
                        gtarget[j] = 0f
                        pushNode(j)
                    }
                }
                RUN -> {
                    gtimer[j] -= dt
                    if (gtimer[j] <= 0f) {
                        if (gtarget[j] > 0f) {
                            gtarget[j] = 0f
                            pushNode(j)
                        } else {
                            gtarget[j] = RUN_SPEED + rand.next() * RUN_SPEED_VAR
                            gvx[j] = (rand.next() - 0.5f) * 2f * RUN_DRIFT
                        }
                        gtimer[j] = STICK_MIN + rand.next() * (STICK_MAX - STICK_MIN)
                    }
                    gvy[j] += (gtarget[j] - gvy[j]) * min(1f, dt * 14f)
                    gy[j] += gvy[j] * dt
                    gx[j] += gvx[j] * (gvy[j] / (RUN_SPEED + RUN_SPEED_VAR)) * dt
                    gs[j] -= gvy[j] * dt * 0.012f
                    if (gy[j] > glassBottom || gs[j] < 5f) {
                        gstate[j] = DRY
                        gfade[j] = 1f
                        pushNode(j)
                    }
                }
                else -> {
                    gfade[j] -= dt / TRACK_FADE
                    if (gfade[j] <= 0f) spawnDrop(j, false)
                }
            }
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawSky(sink, master)
        sink.additive(false)

        val lit = 1f + FLASH_ON_RAIN * flash
        val slantBase = p[SLANT_BASE]
        val slantGust = p[SLANT_GUST]
        val rainAlpha = p[RAIN_ALPHA]
        val density = p[DENSITY] * env.amount
        val speedScale = p[SPEED_SCALE]

        for (j in 0 until sheetCount) {
            val g = gust(hx[j])
            val a = ha[j] * rainAlpha * AtmosMath.share(density, j, sheetCount) * (1f - GUST_THICKER * 0.5f + GUST_THICKER * g) *
                lit * mask(hx[j], hy[j] + hs[j] * 0.5f) * master
            if (a < 0.01f) continue
            sink.quad(sprSheet[hk[j]], hx[j], hy[j], hs[j], hs[j], -(slantBase + slantGust * g), hflip[j], min(1f, a))
        }

        for (j in 0 until streakCount) {
            val near = j >= midCount
            val g = gust(x[j])
            val len = speed[j] * speedScale * (1f + GUST_FASTER * g) * EXPOSURE
            val out = if (near) AtmosMath.share(density, j - midCount, nearCount) else AtmosMath.share(density, j, midCount)
            val a = alpha[j] * rainAlpha * out * (1f - GUST_THICKER * 0.5f + GUST_THICKER * g) * lit * mask(x[j], y[j]) * master
            if (a < 0.01f) continue
            sink.quad(if (near) sprNear[spr[j]] else sprMid[spr[j]], x[j], y[j] - len * 0.5f,
                if (near) NEAR_WIDTH else MID_WIDTH, len, -(slantBase + slantGust * g), 1f, min(1f, a))
        }

        drawGlass(sink, master)
    }

    override val hasFocusDetail: Boolean get() = true

    override fun drawFocus(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f || !env.home || !env.hasFocus || env.amount <= 0f || env.focusSerial != splashSerial) return
        sink.additive(false)
        val a = min(1f, 0.95f * (1f + FLASH_ON_RAIN * 0.5f * flash)) * master * min(1f, env.amount * 2f)
        for (j in 0 until splashCount) {
            if (pt[j] < 0f) continue
            val f = min(2, (pt[j] / SPLASH_FRAME).toInt())
            sink.quad(sprSplash[f], px[j], env.focusY, pw[j], pw[j] * 0.75f, 0f, 1f, a)
        }
    }

    private fun drawSky(sink: AtmosSink, master: Float) {
        val e = envelope(strikeAge)
        if (e < 0.01f) return
        val far = strikeKind == FAR
        sink.additive(true)
        val peak = when {
            lessFlashing -> SOFT_PEAK * (if (far) 0.7f else 1f)
            far -> FAR_PEAK
            else -> GLOW_PEAK
        }
        val ga = min(1f, peak * e * master)
        if (!lessFlashing && env.home) {
            val lift = min(1f, (if (far) LIFT_FAR else LIFT_PEAK) * e * master)
            sink.quad(sprGlow[0], (glowX + LIFT_X) * 0.5f, LIFT_Y, LIFT_W, LIFT_H, 0f, 1f, lift)
        }
        sink.quad(sprGlow[glowK], glowX, glowY, 640f, 400f, glowRot, 1f, ga)
        sink.quad(sprGlow[1 - glowK], glowX + 90f, glowY + 10f, 420f, 300f, glowRot + 2.2f, 1f, ga * 0.7f)
        if (!lessFlashing && !far) {
            for (k in 0 until segs) {
                val dx = sx1[k] - sx0[k]
                val dy = sy1[k] - sy0[k]
                val len = sqrt(dx * dx + dy * dy)
                val a = sb[k] * e * AtmosMath.heroMaskY(sy1[k]) * master
                if (a < 0.02f || len <= 0f) continue
                sink.quad(sprBolt, sx0[k] - dx / len * 1.5f, sy0[k] - dy / len * 1.5f, len + 3f, sw[k], atan2(dy, dx), 1f, min(1f, a))
            }
        }
        sink.additive(false)
    }

    private fun drawGlass(sink: AtmosSink, master: Float) {
        for (j in 0 until dropCount) {
            val st = gstate[j]
            if (st == WAIT) continue
            if (AtmosMath.share(env.amount, j, dropCount) <= 0f) continue
            val m = (if (env.home) AtmosMath.heroMaskY(gy[j] + 10f) else AtmosMath.profilesMask(gx[j], gy[j])) * master
            val live = if (st == DRY) gfade[j] else 1f
            val cnt = gnodes[j]
            val base = j * NODES
            for (k in 0 until cnt) {
                val x0 = nx[base + k]
                val y0 = ny[base + k]
                val x1 = if (k + 1 < cnt) nx[base + k + 1] else gx[j]
                val y1 = if (k + 1 < cnt) ny[base + k + 1] else gy[j]
                val dx = x1 - x0
                val dy = y1 - y0
                val len = sqrt(dx * dx + dy * dy)
                if (len < 1f) continue
                val a = 0.9f * live * m * (0.45f + 0.55f * (k + 1) / cnt)
                sink.quad(sprTrail, x1, y1, gs[j] * 0.62f, len + 1f, atan2(-dx, dy), 1f, a)
                if (k > 0) sink.quad(sprBead[k and 1], x0 + ((k * 7) % 3 - 1), y0, 3.2f, 3.6f, 0f, 1f, a)
            }
            if (st == DRY) continue
            val pop = if (st == SIT) 0.72f + 0.28f * AtmosMath.smooth(gage[j] / 0.12f) else 1f
            val stretch = 1f + 0.25f * (gvy[j] / (RUN_SPEED + RUN_SPEED_VAR))
            sink.quad(sprDrop[gspr[j]], gx[j], gy[j], gs[j] * pop, gs[j] * 1.17f * pop * stretch, 0f, 1f,
                min(1f, gage[j] * 12f + (if (st == RUN) 1f else 0f)) * m)
        }
        if (flash > 0.03f) {
            sink.additive(true)
            for (j in 0 until dropCount) {
                if (gstate[j] == WAIT || gstate[j] == DRY) continue
                if (AtmosMath.share(env.amount, j, dropCount) <= 0f) continue
                sink.quad(sprDropFlash, gx[j] - gs[j] * 0.1f, gy[j] - gs[j] * 0.22f, gs[j] * 0.9f, gs[j] * 0.9f, 0f, 1f, min(1f, flash) * master)
            }
            sink.additive(false)
        }
    }

    companion object {
        private const val PI = 3.1415927f
        private const val GUST_LENGTH = 1300f
        private const val GUST_FASTER = 0.25f
        private const val GUST_THICKER = 0.45f
        private const val SHEET_SPEED = 330f
        private const val MID_SPEED = 600f
        private const val NEAR_SPEED = 900f
        private const val EXPOSURE = 0.036f
        private const val MID_WIDTH = 2.2f
        private const val NEAR_WIDTH = 3.6f
        private const val TEXT_SIDE_FLOOR = 0.30f
        private const val FLASH_ON_RAIN = 1.5f

        /** Mean seconds between full strikes at a mood rate of 1 and Normal amount. */
        const val STRIKE_MEAN = 35f
        /** No two full strikes closer than this, so every one can be answered by its own thunder. */
        const val STRIKE_GAP_MIN = 10f
        const val STRIKE_RESUME_MIN = 21f
        private const val STRIKE_RESUME_SPREAD = 15f
        private const val FIRST_STRIKE_MIN = 4f
        private const val FIRST_STRIKE_SPREAD = 10f
        private const val FAR_MIN = 11f
        private const val FAR_MAX = 26f
        /** No more than two flashes start inside this many seconds: under three in any second, with room for frame timing. */
        const val FLASH_WINDOW = 1.1f
        const val FIRST_HOLD = 0.06f
        const val STROKE_HOLD = 0.045f
        const val FALL_TAU = 0.025f
        const val FALL_LENGTH = 0.075f
        const val STROKE_GAP = 0.22f
        private const val STROKE_GAP_SPREAD = 0.08f
        const val RESTRIKE_AT = 1.15f
        private const val RESTRIKE_SPREAD = 0.25f
        private const val MAX_STROKES = 4
        private const val FAR_DOUBLE = 0.6f
        /** Far flickers follow the amount too, but never come closer than this to another flash. */
        const val FAR_SPACING = 6f
        private const val GLOW_PEAK = 0.95f
        private const val FAR_PEAK = 0.34f
        private const val FAR_ON_RAIN = 0.30f
        private const val SOFT_ON_RAIN = 0.22f
        private const val LIFT_PEAK = 0.42f
        private const val LIFT_FAR = 0.12f
        private const val LIFT_X = 760f
        private const val LIFT_Y = 60f
        private const val LIFT_W = 1500f
        private const val LIFT_H = 400f
        private const val SOFT_PEAK = 0.26f
        private const val SOFT_LENGTH = 1.7f
        private const val MAX_SEG = 56
        private const val FULL = 1
        private const val FAR = 2

        private const val SPLASH_FRAME = 0.07f
        private const val NODES = 6
        private const val SIT_MIN = 1.2f
        private const val SIT_MAX = 5.5f
        private const val RUN_SPEED = 120f
        private const val RUN_SPEED_VAR = 90f
        private const val STICK_MIN = 0.10f
        private const val STICK_MAX = 0.55f
        private const val RUN_DRIFT = 16f
        private const val TRACK_FADE = 2.6f
        private const val WAIT = 0
        private const val SIT = 1
        private const val RUN = 2
        private const val DRY = 3

        private const val SLANT_BASE = 0
        private const val SLANT_GUST = 1
        private const val GUST_SPEED = 2
        private const val SPEED_SCALE = 3
        private const val DENSITY = 4
        private const val RAIN_ALPHA = 5
        private const val STRIKE_RATE = 6
        private const val FAR_RATE = 7
        private const val DROP_RATE = 8
        private const val SPLASH_RATE = 9

        val MOOD_NAMES = listOf("downpour", "drizzle", "passing")

        // lean, extra lean in a gust, gust front speed, fall speed, share of rain out, rain strength,
        // then how often as a multiple of the base rate: strikes, far flickers, drops on glass, splashes
        private val MOODS = arrayOf(
            floatArrayOf(0.19f, 0.24f, 300f, 1.15f, 1.00f, 1.10f, 1.4f, 0.6f, 1.4f, 1.3f),
            floatArrayOf(0.06f, 0.05f, 140f, 0.72f, 0.45f, 0.75f, 0.0f, 0.4f, 0.5f, 0.4f),
            floatArrayOf(0.14f, 0.14f, 220f, 0.95f, 0.75f, 0.90f, 0.6f, 2.2f, 1.0f, 0.8f)
        )
    }
}
