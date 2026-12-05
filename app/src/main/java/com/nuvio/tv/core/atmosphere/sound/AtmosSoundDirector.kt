package com.nuvio.tv.core.atmosphere.sound

import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlin.math.roundToInt
import kotlin.random.Random

/** Where the director's choices go. Calls come from one thread and return at once. */
interface AtmosSoundOutput {
    fun wake()

    /** The layers that should be playing from now on; any other layer fades away. */
    fun beds(beds: List<AtmosBed>, fadeSeconds: Float)

    fun play(file: String, gainDb: Float, delayMs: Long)

    /** Fades everything out fast and drops what was still to come. [deep] also gives the memory back. */
    fun silence(deep: Boolean)
}

/** Picks from a pool, never the same one twice running. */
internal class NoRepeat {
    private var last: String? = null

    fun pick(pool: List<AtmosClip>, random: Random): AtmosClip? {
        if (pool.isEmpty()) return null
        val fresh = pool.filter { it.file != last }.ifEmpty { pool }
        return fresh[random.nextInt(fresh.size)].also { last = it.file }
    }
}

/**
 * Decides what Home sounds like for one theme: which layers follow the motion's mood, when a detail falls over
 * them, and which strike or burst gets a sound. It is silent until the first [frame] and after every [silence].
 */
class AtmosSoundDirector(
    private val theme: AtmosphereTheme,
    southern: Boolean,
    private val moments: Boolean,
    private val background: Boolean,
    has: (String) -> Boolean,
    private val out: AtmosSoundOutput,
    private val random: Random = Random.Default,
    private val debug: (String) -> Unit = {},
    private val log: (String) -> Unit = {}
) {
    private val cues = if (moments) AtmosSoundCatalog.cueClips(theme).filter { has(it.file) } else emptyList()
    private val farCues =
        if (moments && theme == AtmosphereTheme.STORM) AtmosSoundCatalog.farThunder.filter { has(it.file) } else emptyList()
    private val farLongestMs = farCues.maxOfOrNull { ((it.delay.endInclusive + it.seconds) * 1000f).toLong() } ?: 0L
    private val thinsLater = theme != AtmosphereTheme.STORM
    private val crackles =
        if (moments && theme == AtmosphereTheme.NEW_YEAR) AtmosSoundCatalog.crackles.filter { has(it.file) } else emptyList()
    private val cueRule = if (moments) AtmosSoundCatalog.cueRule(theme) else null
    private val timed = if (moments) AtmosSoundCatalog.timed(theme) else null
    private val timedClips = timed?.clips.orEmpty().filter { has(it.file) }
    private val scene = if (background) AtmosSoundCatalog.background(theme, southern) else null
    private val present = has

    private val cuePick = NoRepeat()
    private val cracklePick = NoRepeat()
    private val extraPick = NoRepeat()
    private val timedPick = NoRepeat()

    private var resumed = false
    private var restUntil = 0L
    private var audible = false
    private var lastFrameAt = 0L
    private var heardMs = 0L
    private var lastCount = 0
    private var lastFar = 0
    private var nextFarAt = 0L
    private var nextCueAt = 0L
    private var timedDueMs = -1L
    private var silentWhy = WHY_NOT_STARTED
    private var mood = ""
    private var mix: AtmosMix? = null
    private var beds: List<AtmosBed>? = null
    private var extras: List<AtmosClip> = emptyList()
    private var nextExtraAt = 0L
    private val momentEnds = LongArray(MAX_MOMENTS)

    private val hasLayers = scene?.bedFiles?.any(has) == true

    /** False when this theme has nothing to play with these switches and files. */
    val hasWork: Boolean = cues.isNotEmpty() || timedClips.isNotEmpty() || hasLayers

    init {
        log(
            "${theme.code}: sound ready, Moment sounds ${if (moments) "on" else "off"} (${cues.size + timedClips.size} files), " +
                "Background sound ${if (background) "on" else "off"} (layers ${if (hasLayers) "in the build" else "none"})"
        )
    }

    /**
     * [count] is the motion's running count of strikes, bursts or gust crests, [farCount] its count of flashes far
     * away and [quietMs] how long at least before its next strike (Storm only).
     */
    fun frame(nowMs: Long, mood: String, count: Int, farCount: Int = 0, quietMs: Long = Long.MAX_VALUE) {
        if (!hasWork || !resumed || nowMs < restUntil) return
        if (!audible) {
            val missed = count - lastCount
            if (silentWhy != WHY_NOT_STARTED && missed > 0) log("${theme.code}: $missed got no sound while silent: $silentWhy")
            audible = true
            lastCount = count
            lastFar = farCount
            lastFrameAt = nowMs
            mix = null
            beds = null
            momentEnds.fill(0L)
            nextExtraAt = nowMs + extraGap()
            this.mood = mood
            log("${theme.code}: sound awake, mood $mood")
            timed?.takeIf { timedClips.isNotEmpty() }?.let {
                timedDueMs = if (timedDueMs < 0L) heardMs + between(it.firstMs) else maxOf(timedDueMs, heardMs + TIMED_AFTER_WAKE_MS)
                log("${theme.code}: next moment from out of sight in ${(timedDueMs - heardMs) / 1000} s of sound")
            }
            out.wake()
        }
        if (mood != this.mood) {
            this.mood = mood
            log("${theme.code}: mood $mood")
        }
        heardMs += (nowMs - lastFrameAt).coerceIn(0L, 100L)
        lastFrameAt = nowMs
        followMood(mood)
        if (extras.isNotEmpty() && nowMs >= nextExtraAt) {
            val clip = extraPick.pick(extras, random)
            if (clip != null) {
                out.play(clip.file, -random.nextFloat() * EXTRA_QUIETEST_DB, 0L)
                nextExtraAt = nowMs + maxOf(extraGap(), (clip.seconds * 1000f).toLong())
            }
        }
        if (count < lastCount) lastCount = count
        if (count > lastCount) {
            lastCount = count
            cue(nowMs)
        }
        if (timedClips.isNotEmpty() && heardMs >= timedDueMs) outOfSight(nowMs)
        if (farCount < lastFar) lastFar = farCount
        if (farCount > lastFar) {
            lastFar = farCount
            far(nowMs, quietMs)
        }
    }

    /** Home in front or not. Leaving it is the deep kind of silence. */
    fun home(resumed: Boolean) {
        this.resumed = resumed
        if (!resumed) silence(deep = true, why = WHY_NOT_IN_FRONT)
    }

    /** The output was taken away from outside: deep silence, and nothing for a while. */
    fun rest(nowMs: Long, forMs: Long = REST_MS) {
        restUntil = nowMs + forMs
        silence(deep = true, why = WHY_RESTING)
    }

    fun silence(deep: Boolean = false, why: String = WHY_AWAY) {
        if (!audible && !deep) return
        if (audible) {
            silentWhy = why
            log("${theme.code}: silent, $why")
        }
        audible = false
        out.silence(deep)
    }

    private fun followMood(mood: String) {
        if (!hasLayers) return
        val wanted = scene?.mix(mood)
        if (wanted === mix && beds != null) return
        val first = beds == null
        mix = wanted
        val layers = wanted?.beds.orEmpty().filter { present(it.file) }
        extras = if (layers.isEmpty()) emptyList() else wanted?.extras.orEmpty().filter { present(it.file) }
        if (layers != beds) {
            beds = layers
            out.beds(layers, if (first) FIRST_FADE_SECONDS else MOOD_FADE_SECONDS)
        }
    }

    private fun cue(nowMs: Long) {
        if (cues.isEmpty()) return
        val rule = cueRule
        if (rule != null) {
            if (nowMs < nextCueAt) {
                debug("${theme.code}: not played, ${(nextCueAt - nowMs) / 1000} s left of the rest after the last one")
                return
            }
            if (random.nextFloat() >= rule.share) {
                debug("${theme.code}: not played, only one in ${(1f / rule.share).roundToInt()} is answered")
                return
            }
        } else if (thinsLater && heardMs > EVERY_CUE_MS && random.nextFloat() >= LATER_SHARE) {
            log("${theme.code}: not played, one in three after the first two minutes")
            return
        }
        val clip = cuePick.pick(cues, random) ?: return
        if (!start(clip, nowMs)) {
            log("${theme.code}: not played, two moments are already sounding")
            return
        }
        if (rule != null) nextCueAt = nowMs + rule.restMs
        nextFarAt = nowMs + FAR_GAP_MS
        if (crackles.isNotEmpty() && random.nextFloat() < CRACKLE_SHARE) {
            cracklePick.pick(crackles, random)?.let { start(it, nowMs) }
        }
    }

    /**
     * A flash far away rolls in as distant thunder, so a Storm without strikes overhead is not a silent one.
     * Far flashes come often: one in [FAR_GAP_MS] at most is answered, never over another thunder, and only when
     * it ends before the next strike can come, so every strike finds room for its own. Strikes and far flashes
     * share one memory of the last clip, so no thunder follows itself.
     */
    private fun far(nowMs: Long, quietMs: Long) {
        if (farCues.isEmpty() || nowMs < nextFarAt || momentEnds.any { it > nowMs }) return
        if (quietMs < farLongestMs) {
            log("${theme.code}: far thunder not played, a strike may come before it ends")
            return
        }
        nextFarAt = nowMs + FAR_GAP_MS
        val clip = cuePick.pick(farCues, random) ?: return
        start(clip, nowMs, FOR_FAR)
    }

    /**
     * Firecrackers a street away, sleigh bells far off: nothing in the picture, so they come after a stretch of sound
     * heard on Home. That stretch stands still while the sound is away or the effects are held, and goes on after.
     */
    private fun outOfSight(nowMs: Long) {
        val t = timed ?: return
        timedDueMs = heardMs + between(t.gapMs)
        val clip = timedPick.pick(timedClips, random) ?: return
        if (!start(clip, nowMs)) log("${theme.code}: out of sight moment not played, two moments are already sounding")
        log("${theme.code}: next moment from out of sight in ${(timedDueMs - heardMs) / 1000} s of sound")
    }

    private fun between(range: LongRange): Long = range.first + (random.nextFloat() * (range.last - range.first)).toLong()

    private fun start(clip: AtmosClip, nowMs: Long, why: String = ""): Boolean {
        val slot = momentEnds.indexOfFirst { it <= nowMs }
        if (slot < 0) return false
        val delayMs = ((clip.delay.start + random.nextFloat() * (clip.delay.endInclusive - clip.delay.start)) * 1000f).toLong()
        momentEnds[slot] = nowMs + delayMs + (clip.seconds * 1000f).toLong()
        log("${theme.code}: plays ${clip.file} in $delayMs ms$why")
        out.play(clip.file, clip.gainDb, delayMs)
        return true
    }

    private fun extraGap(): Long = EXTRA_GAP_MIN_MS + (random.nextFloat() * (EXTRA_GAP_MAX_MS - EXTRA_GAP_MIN_MS)).toLong()

    companion object {
        const val MAX_MOMENTS = 2
        /** After the sound wakes, a moment from out of sight waits at least this much sound, so none greets Home. */
        const val TIMED_AFTER_WAKE_MS = 10_000L
        const val FAR_GAP_MS = 45_000L
        const val WHY_AWAY = "the effects are away (trailer, screensaver, ambient mode, idle or a hot box)"
        const val WHY_NOT_IN_FRONT = "Home is not in front"
        const val WHY_RESTING = "resting after the sound output changed"
        private const val WHY_NOT_STARTED = "not started"
        const val FOR_FAR = ", for a far flash"
        const val REST_MS = 10_000L
        const val EVERY_CUE_MS = 120_000L
        const val LATER_SHARE = 1f / 3f
        const val CRACKLE_SHARE = 0.4f
        const val EXTRA_GAP_MIN_MS = 4_000L
        const val EXTRA_GAP_MAX_MS = 12_000L
        const val EXTRA_QUIETEST_DB = 6f
        const val FIRST_FADE_SECONDS = 2f
        const val MOOD_FADE_SECONDS = 8f
    }
}
