package com.nuvio.tv.core.atmosphere.sound

import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.AtmosphereSurroundings
import com.nuvio.tv.core.atmosphere.motion.AtmosManifest
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.core.atmosphere.motion.AtmosTier
import com.nuvio.tv.core.atmosphere.motion.ChristmasMotion
import com.nuvio.tv.core.atmosphere.motion.CinemaMotion
import com.nuvio.tv.core.atmosphere.motion.CosyMotion
import com.nuvio.tv.core.atmosphere.motion.EasterMotion
import com.nuvio.tv.core.atmosphere.motion.NeonMotion
import com.nuvio.tv.core.atmosphere.motion.SpookyMotion
import com.nuvio.tv.core.atmosphere.motion.StormMotion
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import kotlin.random.Random

class AtmosSoundDirectorTest {
    private class Played(val file: String, val gainDb: Float, val delayMs: Long)

    private class Heard : AtmosSoundOutput {
        var wakes = 0
        var silences = 0
        var deepSilences = 0
        val layers = ArrayList<List<AtmosBed>>()
        val fades = ArrayList<Float>()
        val played = ArrayList<Played>()

        override fun wake() {
            wakes++
        }

        override fun beds(beds: List<AtmosBed>, fadeSeconds: Float) {
            layers += beds
            fades += fadeSeconds
        }

        override fun play(file: String, gainDb: Float, delayMs: Long) {
            played += Played(file, gainDb, delayMs)
        }

        override fun silence(deep: Boolean) {
            silences++
            if (deep) deepSilences++
        }

        fun moments(): List<Played> = played.filterNot { "detail_" in it.file }
        fun extras(): List<Played> = played.filter { "detail_" in it.file }
    }

    private fun director(
        theme: AtmosphereTheme,
        out: Heard,
        moments: Boolean = true,
        background: Boolean = true,
        southern: Boolean = true,
        seed: Int = 5,
        has: (String) -> Boolean = { true }
    ) = AtmosSoundDirector(theme, southern, moments, background, has, out, Random(seed)).also { it.home(true) }

    private fun layersFor(theme: AtmosphereTheme, mood: String): List<AtmosBed> {
        val out = Heard()
        director(theme, out).frame(0L, mood, 0)
        return out.layers.lastOrNull().orEmpty()
    }

    private val drizzle = listOf(AtmosBed("storm/bed_drizzle.ogg", 0f))
    private val downpour = listOf(AtmosBed("storm/bed_downpour.ogg", 0f), AtmosBed("storm/bed_drizzle.ogg", -4f))

    @Test
    fun `the background follows the mood of each theme`() {
        assertEquals(downpour, layersFor(AtmosphereTheme.STORM, "downpour"))
        assertEquals(drizzle, layersFor(AtmosphereTheme.STORM, "drizzle"))
        assertEquals(drizzle, layersFor(AtmosphereTheme.STORM, "passing"))
        assertEquals(downpour, layersFor(AtmosphereTheme.NEON, "rainyRush"))
        assertEquals(drizzle, layersFor(AtmosphereTheme.NEON, "afterRain"))
        assertEquals(emptyList<AtmosBed>(), layersFor(AtmosphereTheme.NEON, "lateNight"))
        assertEquals(listOf(AtmosBed("cosy/bed_embers.ogg")), layersFor(AtmosphereTheme.COSY, "lowEmbers"))
        val fire = listOf(AtmosBed("cosy/bed_fire.ogg"), AtmosBed("cosy/bed_embers.ogg", -6f))
        assertEquals(fire, layersFor(AtmosphereTheme.COSY, "steady"))
        assertEquals(fire, layersFor(AtmosphereTheme.COSY, "lively"))
        val breeze = listOf(AtmosBed("spooky/bed_breeze.ogg"))
        assertEquals(breeze, layersFor(AtmosphereTheme.SPOOKY, "thinMist"))
        assertEquals(breeze, layersFor(AtmosphereTheme.SPOOKY, "thickFog"))
        assertEquals(
            listOf(AtmosBed("spooky/bed_gale.ogg"), AtmosBed("spooky/bed_breeze.ogg", -6f)),
            layersFor(AtmosphereTheme.SPOOKY, "strong")
        )
        assertEquals(breeze, layersFor(AtmosphereTheme.EASTER, "gusty"))
        assertEquals(listOf(AtmosBed("cinema/bed_room.ogg")), layersFor(AtmosphereTheme.CINEMA, "cleanPrint"))
        val projector = listOf(AtmosBed("cinema/bed_mechanism.ogg"), AtmosBed("cinema/bed_room.ogg", -6f))
        assertEquals(projector, layersFor(AtmosphereTheme.CINEMA, "classic"))
        assertEquals(projector, layersFor(AtmosphereTheme.CINEMA, "oldPrint"))
    }

    @Test
    fun `every mood a motion can be in is known to its background`() {
        val moods = mapOf(
            AtmosphereTheme.STORM to StormMotion.MOOD_NAMES,
            AtmosphereTheme.COSY to CosyMotion.MOOD_NAMES,
            AtmosphereTheme.CINEMA to CinemaMotion.MOOD_NAMES,
            AtmosphereTheme.SPOOKY to SpookyMotion.MOOD_NAMES,
            AtmosphereTheme.EASTER to EasterMotion.MOOD_NAMES
        )
        for ((theme, names) in moods) {
            val scene = AtmosSoundCatalog.background(theme, southern = true)!!
            for (name in names) assertTrue("$theme $name", scene.mix(name) != null)
        }
        val neon = AtmosSoundCatalog.background(AtmosphereTheme.NEON, southern = true)!!
        assertEquals(listOf("rainyRush", "afterRain"), NeonMotion.MOOD_NAMES.filter { neon.mix(it) != null })
    }

    @Test
    fun `themes without a background sound play none`() {
        val quiet = listOf(
            AtmosphereTheme.CHRISTMAS, AtmosphereTheme.NEW_YEAR, AtmosphereTheme.LUNAR_NEW_YEAR,
            AtmosphereTheme.VALENTINES, AtmosphereTheme.SAKURA
        )
        for (theme in quiet) {
            assertNull("$theme", AtmosSoundCatalog.background(theme, southern = true))
            val out = Heard()
            val director = director(theme, out, moments = false)
            assertFalse("$theme", director.hasWork)
            ChristmasMotion.MOOD_NAMES.forEach { director.frame(0L, it, 0) }
            assertEquals(0, out.wakes)
        }
    }

    @Test
    fun `a change of mood crosses over slowly and the first layers come in quicker`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out)
        director.frame(0L, "downpour", 0)
        director.frame(16L, "downpour", 0)
        director.frame(32L, "drizzle", 0)
        assertEquals(listOf(downpour, drizzle), out.layers)
        assertEquals(listOf(AtmosSoundDirector.FIRST_FADE_SECONDS, AtmosSoundDirector.MOOD_FADE_SECONDS), out.fades)
        assertEquals(1, out.wakes)
    }

    @Test
    fun `the switches decide which kinds are heard`() {
        val noBackground = Heard()
        val a = director(AtmosphereTheme.STORM, noBackground, background = false)
        a.frame(0L, "downpour", 0)
        for (second in 1..60) a.frame(second * 1000L, "downpour", 0)
        a.frame(61_000L, "downpour", 1)
        assertTrue(noBackground.layers.isEmpty())
        assertTrue(noBackground.extras().isEmpty())
        assertEquals(1, noBackground.moments().size)

        val noMoments = Heard()
        val b = director(AtmosphereTheme.STORM, noMoments, moments = false)
        b.frame(0L, "downpour", 0)
        b.frame(16L, "downpour", 1)
        assertEquals(listOf(downpour), noMoments.layers)
        assertTrue(noMoments.moments().isEmpty())

        val nothing = Heard()
        val c = director(AtmosphereTheme.STORM, nothing, moments = false, background = false)
        assertFalse(c.hasWork)
        c.frame(0L, "downpour", 1)
        assertEquals(0, nothing.wakes)
    }

    @Test
    fun `thunder comes after the strike, later the further away it is`() {
        val delays = HashMap<String, MutableList<Long>>()
        for (seed in 1..60) {
            val out = Heard()
            val director = director(AtmosphereTheme.STORM, out, background = false, seed = seed)
            director.frame(0L, "downpour", 0)
            director.frame(16L, "downpour", 1)
            val thunder = out.moments().single()
            assertEquals(0f, thunder.gainDb, 0f)
            delays.getOrPut(thunder.file) { ArrayList() } += thunder.delayMs
        }
        assertEquals(AtmosSoundCatalog.thunder.map { it.file }.toSet(), delays.keys)
        for (clip in AtmosSoundCatalog.thunder) {
            val low = (clip.delay.start * 1000f).toLong()
            val high = (clip.delay.endInclusive * 1000f).toLong()
            assertTrue(clip.file, low >= 150L)
            for (delay in delays.getValue(clip.file)) assertTrue("${clip.file} $delay", delay in low..high)
        }
        assertTrue(delays.getValue("storm/thunder_distant.ogg").min() > delays.getValue("storm/thunder_overhead.ogg").max())
    }

    @Test
    fun `the same thunder, burst or detail never plays twice running`() {
        val storm = Heard()
        val a = director(AtmosphereTheme.STORM, storm)
        a.frame(0L, "downpour", 0)
        var strikes = 0
        for (step in 1..40_000) a.frame(step * 100L, "downpour", if (step % 250 == 0) ++strikes else strikes)
        val thunder = storm.moments().map { it.file }
        assertTrue("thunder: ${thunder.size}", thunder.size > 30)
        thunder.zipWithNext().forEach { (one, next) -> assertNotEquals(one, next) }
        val details = storm.extras().map { it.file }
        assertTrue("details: ${details.size}", details.size > 300)
        details.zipWithNext().forEach { (one, next) -> assertNotEquals(one, next) }
        assertEquals(6, details.toSet().size)

        val show = Heard()
        val b = director(AtmosphereTheme.NEW_YEAR, show)
        b.frame(0L, "eveLively", 0)
        for (burst in 1..300) b.frame(burst * 5000L, "eveLively", burst)
        val booms = show.played.filter { "boom_" in it.file }.map { it.file }
        assertTrue("booms: ${booms.size}", booms.size > 60)
        booms.zipWithNext().forEach { (one, next) -> assertNotEquals(one, next) }
        assertEquals(4, booms.toSet().size)
        val crackles = show.played.filter { "crackle_" in it.file }.map { it.file }
        assertTrue("crackles: ${crackles.size}", crackles.size > 10)
        crackles.zipWithNext().forEach { (one, next) -> assertNotEquals(one, next) }
    }

    @Test
    fun `every strike is heard for two minutes, then about one in three`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out, background = false)
        director.frame(0L, "downpour", 0)
        var strikes = 0
        var now = 0L
        while (now < 115_000L) {
            now += 50L
            if (now % 19_000L == 0L) strikes++
            director.frame(now, "downpour", strikes)
        }
        assertEquals(6, strikes)
        assertEquals(6, out.moments().size)
        var later = 0
        while (later < 600) {
            now += 50L
            if (now % 19_000L == 0L) later++
            director.frame(now, "downpour", strikes + later)
        }
        val share = (out.moments().size - 6) / 600f
        assertTrue("share $share", share in 0.25f..0.42f)
    }

    @Test
    fun `no more than two moments sound at once`() {
        val storm = Heard()
        val a = director(AtmosphereTheme.STORM, storm, background = false)
        a.frame(0L, "downpour", 0)
        for (strike in 1..8) a.frame(strike * 500L, "downpour", strike)
        assertEquals(2, storm.moments().size)
        a.frame(40_000L, "downpour", 9)
        assertEquals(3, storm.moments().size)

        val show = Heard()
        val b = director(AtmosphereTheme.NEW_YEAR, show)
        b.frame(0L, "strong", 0)
        var now = 0L
        val ends = ArrayList<Long>()
        val clips = AtmosSoundCatalog.bursts + AtmosSoundCatalog.crackles
        for (burst in 1..400) {
            now += 400L
            val before = show.played.size
            b.frame(now, "strong", burst)
            for (played in show.played.drop(before)) {
                val clip = clips.first { it.file == played.file }
                ends.removeAll { it <= now }
                ends += now + played.delayMs + (clip.seconds * 1000f).toLong()
                assertTrue("at $now: ${ends.size}", ends.size <= AtmosSoundDirector.MAX_MOMENTS)
            }
        }
        assertTrue("played: ${show.played.size}", show.played.size > 60)
    }

    @Test
    fun `a burst sounds at once and a crackle follows some of them`() {
        val out = Heard()
        val director = director(AtmosphereTheme.NEW_YEAR, out)
        assertTrue(director.hasWork)
        director.frame(0L, "eveQuiet", 0)
        for (burst in 1..200) director.frame(burst * 6000L, "eveQuiet", burst)
        assertTrue(out.layers.isEmpty())
        val booms = out.played.filter { "boom_" in it.file }
        val crackles = out.played.filter { "crackle_" in it.file }
        assertEquals(out.played.size, booms.size + crackles.size)
        assertTrue(booms.all { it.delayMs == 0L && it.gainDb == 0f })
        assertTrue(crackles.all { it.delayMs == 300L })
        assertTrue("crackles ${crackles.size} of ${booms.size}", crackles.size in 1 until booms.size)
    }

    @Test
    fun `details fall four to twelve seconds apart at changing levels, only over a background`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out, moments = false)
        val times = ArrayList<Long>()
        var now = 0L
        while (now < 3_600_000L) {
            val before = out.played.size
            director.frame(now, "drizzle", 0)
            if (out.played.size > before) times += now
            now += 50L
        }
        assertTrue(times.first() >= 4_000L)
        times.zipWithNext().forEach { (one, next) -> assertTrue("${next - one}", next - one in 4_000L..12_100L) }
        assertTrue(out.extras().all { it.gainDb <= 0f && it.gainDb >= -6f && it.delayMs == 0L })
        assertTrue(out.extras().map { it.gainDb }.toSet().size > 50)
        assertEquals(out.played.size, out.extras().size)

        val noRain = Heard()
        val neon = director(AtmosphereTheme.NEON, noRain)
        for (step in 0..2000) neon.frame(step * 50L, "lateNight", 0)
        assertTrue(noRain.played.isEmpty())

        val quietCinema = Heard()
        val cinema = director(AtmosphereTheme.CINEMA, quietCinema)
        for (step in 0..2000) cinema.frame(step * 50L, "cleanPrint", 0)
        assertTrue(quietCinema.played.isEmpty())
    }

    @Test
    fun `a trailer, the screensaver, ambient mode or a rest silences everything until the effects run again`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out)
        director.frame(0L, "downpour", 0)
        director.frame(16L, "downpour", 1)
        assertEquals(1, out.moments().size)
        director.silence()
        director.silence()
        assertEquals(1, out.silences)
        assertEquals(0, out.deepSilences)

        director.frame(60_000L, "downpour", 4)
        assertEquals(2, out.wakes)
        assertEquals(listOf(downpour, downpour), out.layers)
        assertEquals("strikes that fell in the silence get no thunder", 1, out.moments().size)
        director.frame(60_016L, "downpour", 5)
        assertEquals(2, out.moments().size)
    }

    @Test
    fun `leaving Home, for playback or anything else, silences everything and gives the memory back`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out)
        director.frame(0L, "downpour", 0)
        director.home(false)
        assertEquals(1, out.deepSilences)
        val heard = out.played.size
        for (step in 1..400) director.frame(step * 50L, "downpour", step)
        assertEquals(heard, out.played.size)
        assertEquals(1, out.wakes)
        assertEquals(1, out.layers.size)

        director.home(true)
        director.frame(30_000L, "drizzle", 400)
        assertEquals(2, out.wakes)
        assertEquals(drizzle, out.layers.last())
    }

    @Test
    fun `when the output is taken away the sound rests before it comes back`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out)
        director.frame(0L, "downpour", 0)
        director.rest(1_000L)
        assertEquals(1, out.deepSilences)
        var strikes = 0
        for (step in 1..180) director.frame(1_000L + step * 50L, "downpour", ++strikes)
        assertEquals(1, out.wakes)
        assertTrue(out.played.isEmpty())
        director.frame(1_000L + AtmosSoundDirector.REST_MS, "downpour", strikes)
        assertEquals(2, out.wakes)
        director.frame(1_016L + AtmosSoundDirector.REST_MS, "downpour", strikes + 1)
        assertEquals(1, out.moments().size)
    }

    @Test
    fun `a box without the room gets no background sound and keeps its moment sounds`() {
        val around = AtmosphereSurroundings(
            v2Interface = true, budget = AtmosphereBudget.PERFORMANCE, reducedMotion = false, calmDisplay = false,
            introAnimation = true, introSound = true, southern = true, roomForBackgroundSound = false
        )
        val day = LocalDateTime.of(2026, 7, 9, 20, 0)
        val storm = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.STORM, backgroundSound = true)
        val small = AtmosphereResolver.resolve(storm, day, around)!!
        assertFalse(small.backgroundSound)
        assertTrue(small.momentSounds)
        assertTrue(AtmosphereResolver.resolve(storm, day, around.copy(roomForBackgroundSound = true))!!.backgroundSound)

        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out, moments = small.momentSounds, background = small.backgroundSound)
        director.frame(0L, "downpour", 0)
        director.frame(16L, "downpour", 1)
        assertTrue(out.layers.isEmpty())
        assertEquals(1, out.moments().size)
    }

    @Test
    fun `a storm with no strikes overhead still rolls with distant thunder`() {
        for (mood in listOf("passing", "drizzle", "downpour")) {
            val out = Heard()
            val director = director(AtmosphereTheme.STORM, out, background = false)
            director.frame(0L, mood, 0, 0)
            val times = ArrayList<Long>()
            var far = 0
            var now = 0L
            while (now < 110_000L) {
                now += 100L
                if (now % 8_000L == 0L) far++
                val before = out.played.size
                director.frame(now, mood, 0, far)
                if (out.played.size > before) times += now
            }
            assertEquals("$mood: $times", listOf(8_000L, 56_000L, 104_000L), times)
            assertTrue(out.played.all { it.file == "storm/thunder_distant.ogg" && it.gainDb == 0f })
            assertTrue(out.played.all { it.delayMs in 2_500L..4_500L })
        }
    }

    @Test
    fun `distant thunder waits for a strike's thunder to end and a strike never repeats it`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out, background = false)
        director.frame(0L, "downpour", 0, 0)
        director.frame(1_000L, "downpour", 1, 0)
        assertEquals(1, out.played.size)
        for (step in 1..400) director.frame(1_000L + step * 100L, "downpour", 1, step / 20)
        assertEquals("far flashes within 45 s of a strike are left alone", 1, out.played.size)
        director.frame(50_000L, "downpour", 1, 30)
        assertEquals("storm/thunder_distant.ogg", out.played.last().file)
        director.frame(70_000L, "downpour", 2, 30)
        assertEquals(3, out.played.size)
        assertNotEquals("storm/thunder_distant.ogg", out.played.last().file)
    }

    @Test
    fun `far flashes are silent with Moment sounds off and in every other theme`() {
        val off = Heard()
        val storm = director(AtmosphereTheme.STORM, off, moments = false)
        for (step in 0..600) storm.frame(step * 100L, "passing", 0, step / 10)
        assertTrue(off.moments().isEmpty())

        val other = Heard()
        val neon = director(AtmosphereTheme.NEON, other)
        for (step in 0..600) neon.frame(step * 100L, "rainyRush", 0, step / 10)
        assertTrue(other.moments().isEmpty())

        val gone = Heard()
        val noFile = director(AtmosphereTheme.STORM, gone, background = false, has = { "distant" !in it })
        for (step in 0..600) noFile.frame(step * 100L, "passing", 0, step / 10)
        assertTrue(gone.played.isEmpty())
    }

    @Test
    fun `the log tells what the director did and what it left out, a line each`() {
        val lines = ArrayList<String>()
        val out = Heard()
        val director = AtmosSoundDirector(AtmosphereTheme.STORM, true, true, false, { true }, out, Random(5)) { lines += it }
        assertEquals(
            "storm: sound ready, Moment sounds on (5 files), Background sound off (layers none)",
            lines.single()
        )
        director.home(true)
        director.frame(0L, "drizzle", 0, 0)
        assertEquals("storm: sound awake, mood drizzle", lines.last())
        director.frame(100L, "downpour", 0, 0)
        assertEquals("storm: mood downpour", lines.last())
        for (step in 2..50) director.frame(step * 100L, "downpour", 0, 0)
        assertEquals("nothing is logged for a frame", 3, lines.size)

        director.frame(6_000L, "downpour", 1, 0)
        assertTrue(lines.last(), Regex("storm: plays storm/thunder_\\w+\\.ogg in \\d+ ms").matches(lines.last()))
        director.frame(6_100L, "downpour", 2, 0)
        director.frame(6_200L, "downpour", 3, 0)
        assertEquals("storm: not played, two moments are already sounding", lines.last())

        director.silence(deep = true)
        assertEquals("storm: silent, " + AtmosSoundDirector.WHY_AWAY, lines.last())
        director.frame(40_000L, "downpour", 5, 0)
        assertEquals("storm: sound awake, mood downpour", lines.last())
        assertEquals("storm: 2 got no sound while silent: " + AtmosSoundDirector.WHY_AWAY, lines[lines.size - 2])

        director.home(false)
        assertEquals("storm: silent, " + AtmosSoundDirector.WHY_NOT_IN_FRONT, lines.last())
        director.home(true)
        director.frame(41_000L, "downpour", 5, 0)
        director.rest(42_000L)
        assertEquals("storm: silent, " + AtmosSoundDirector.WHY_RESTING, lines.last())

        var now = 60_000L
        var strikes = 5
        director.frame(now, "downpour", strikes, 0)
        while (lines.none { "one in three" in it } && now < 3_600_000L) {
            now += 100L
            if (now % 20_000L == 0L) strikes++
            director.frame(now, "downpour", strikes, 0)
        }
        assertTrue(lines.any { it == "storm: not played, one in three after the first two minutes" })

        val quiet = ArrayList<String>()
        AtmosSoundDirector(AtmosphereTheme.COSY, true, false, true, { true }, Heard(), Random(1)) { quiet += it }
        assertEquals("cosy: sound ready, Moment sounds off (0 files), Background sound on (layers in the build)", quiet.single())
    }

    @Test
    fun `nothing is heard before Home is in front`() {
        val out = Heard()
        val director = AtmosSoundDirector(AtmosphereTheme.STORM, true, true, true, { true }, out, Random(1))
        director.frame(0L, "downpour", 0)
        director.frame(16L, "downpour", 1)
        assertEquals(0, out.wakes)
        assertTrue(out.played.isEmpty())
    }

    @Test
    fun `a file that is not in the build is left out without harm`() {
        val none = Heard()
        val empty = director(AtmosphereTheme.STORM, none, has = { false })
        assertFalse(empty.hasWork)
        empty.frame(0L, "downpour", 0)
        empty.frame(16L, "downpour", 1)
        empty.silence()
        assertEquals(0, none.wakes + none.silences + none.played.size + none.layers.size)

        val one = Heard()
        val single = director(AtmosphereTheme.STORM, one, has = { it == "storm/thunder_mid.ogg" })
        single.frame(0L, "downpour", 0)
        single.frame(16L, "downpour", 1)
        single.frame(30_000L, "downpour", 2)
        assertEquals(listOf("storm/thunder_mid.ogg", "storm/thunder_mid.ogg"), one.played.map { it.file })
        assertTrue(one.layers.isEmpty())

        val half = Heard()
        val noDownpour = director(AtmosphereTheme.STORM, half, moments = false, has = { "bed_downpour" !in it && "detail_" !in it })
        for (step in 0..600) noDownpour.frame(step * 50L, "downpour", 0)
        assertEquals(listOf(listOf(AtmosBed("storm/bed_drizzle.ogg", -4f))), half.layers)
        assertTrue(half.played.isEmpty())

        val bedless = Heard()
        val onlyDetails = director(AtmosphereTheme.STORM, bedless, moments = false, has = { "detail_" in it })
        for (step in 0..600) onlyDetails.frame(step * 50L, "downpour", 0)
        assertEquals(0, bedless.wakes + bedless.played.size + bedless.layers.size)
    }

    @Test
    fun `a motion that starts again does not set off old strikes`() {
        val out = Heard()
        val director = director(AtmosphereTheme.STORM, out, background = false)
        director.frame(0L, "downpour", 7)
        director.frame(16L, "downpour", 0)
        assertTrue(out.played.isEmpty())
        director.frame(32L, "downpour", 1)
        assertEquals(1, out.played.size)
    }

    @Test
    fun `less flashing keeps the thunder`() {
        val around = AtmosphereSurroundings(
            v2Interface = true, budget = AtmosphereBudget.PERFORMANCE, reducedMotion = false, calmDisplay = false,
            introAnimation = true, introSound = true, southern = true
        )
        val day = LocalDateTime.of(2026, 7, 9, 20, 0)
        val settings = AtmosphereSettings(
            mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.STORM, lessFlashing = true, backgroundSound = true
        )
        val active = AtmosphereResolver.resolve(settings, day, around)!!
        assertTrue(active.lessFlashing)
        assertTrue(active.momentSounds)
        assertTrue(active.backgroundSound)
        assertTrue(active.openingSound)
        assertTrue(AtmosphereResolver.resolve(settings.copy(lessFlashing = false), day, around.copy(calmDisplay = true))!!.momentSounds)

        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val manifest = File(main, "assets/" + AtmosMotions.assetFolder(AtmosphereTheme.STORM) + "/manifest.json")
        val storm = StormMotion(AtmosTier.PERFORMANCE, AtmosManifest.parse(manifest.readText()), 11, mood = "downpour", lessFlashing = true)
        repeat(60 * 100) { storm.step(1f / 60f) }
        assertTrue("strikes: ${storm.strikes}", storm.strikes >= 1)
        assertEquals("downpour", storm.moodName)
    }

    @Test
    fun `moment and opening sounds follow the intro sound switch and background sound starts off`() {
        val around = AtmosphereSurroundings(
            v2Interface = true, budget = AtmosphereBudget.PERFORMANCE, reducedMotion = false, calmDisplay = false,
            introAnimation = true, introSound = false, southern = true
        )
        val day = LocalDateTime.of(2026, 7, 9, 20, 0)
        val storm = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.STORM)
        assertFalse(storm.backgroundSound)
        val muted = AtmosphereResolver.resolve(storm.copy(backgroundSound = true), day, around)!!
        assertFalse(muted.openingSound)
        assertFalse(muted.momentSounds)
        assertTrue(muted.backgroundSound)
        val heard = AtmosphereResolver.resolve(storm, day, around.copy(introSound = true))!!
        assertTrue(heard.openingSound)
        assertTrue(heard.momentSounds)
        assertFalse(heard.backgroundSound)
    }
}
