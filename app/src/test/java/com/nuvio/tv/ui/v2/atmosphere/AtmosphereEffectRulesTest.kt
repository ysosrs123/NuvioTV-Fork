package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class AtmosphereEffectRulesTest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets/atmosphere")

    @Test
    fun `art loaded for one theme is never used to draw another`() {
        AtmosphereTheme.entries.forEach { loaded ->
            listOf(true, false).forEach { southern ->
                val folder = AtmosMotions.assetFolder(loaded, southern)
                AtmosphereTheme.entries.forEach { wanted ->
                    val sameArt = AtmosMotions.assetFolder(wanted, southern) == folder
                    assertEquals("$loaded as $wanted", sameArt, atmosArtFits(folder, wanted, southern))
                    if (wanted != loaded && !sameArt) assertFalse(atmosArtFits(folder, wanted, southern))
                }
            }
        }
        assertTrue(atmosArtFits(AtmosMotions.assetFolder(AtmosphereTheme.SAKURA), AtmosphereTheme.EASTER, southern = false))
        assertFalse(atmosArtFits(AtmosMotions.assetFolder(AtmosphereTheme.SAKURA), AtmosphereTheme.EASTER, southern = true))
        assertFalse(atmosArtFits(AtmosMotions.assetFolder(AtmosphereTheme.NEW_YEAR), AtmosphereTheme.COSY, southern = true))
    }

    @Test
    fun `a slow settings sample never switches a theme off on Home`() {
        atmosForgetSession()
        try {
            assertFalse(atmosSwitchOff(AtmosphereTheme.STORM, countsForSession = false))
            assertFalse(atmosOffForSession(AtmosphereTheme.STORM, countsForSession = true))
            assertTrue(atmosSwitchOff(AtmosphereTheme.STORM, countsForSession = true))
            assertTrue(atmosOffForSession(AtmosphereTheme.STORM, countsForSession = true))
            assertFalse(atmosOffForSession(AtmosphereTheme.STORM, countsForSession = false))
            assertFalse(atmosOffForSession(AtmosphereTheme.COSY, countsForSession = true))
        } finally {
            atmosForgetSession()
        }
    }

    @Test
    fun `smooth frames never step the effects down`() {
        val steps = AtmosStepDown()
        repeat(60 * 60) { assertFalse(steps.frame(1f / 60f)) }
        assertEquals(1f, steps.scale, 0f)
    }

    @Test
    fun `a few late frames are forgiven`() {
        val steps = AtmosStepDown()
        repeat(60 * 30) { frame -> steps.frame(if (frame % 10 == 0) 0.033f else 1f / 60f) }
        assertEquals(1f, steps.scale, 0f)
    }

    @Test
    fun `frames that keep coming late halve the effects, rest them and only then give up`() {
        val steps = AtmosStepDown()
        val scales = ArrayList<Float>()
        var seconds = 0f
        while (!steps.off && seconds < 600f) {
            if (steps.frame(0.033f)) scales += steps.scale
            seconds += 0.033f
        }
        assertEquals(listOf(0.5f, 0f, 0.5f, 0f, 0.5f, 0f), scales)
        assertTrue(steps.off)
        assertTrue(seconds > 120f)
        assertFalse(steps.frame(0.033f))
    }

    @Test
    fun `a slow display is not mistaken for late frames`() {
        val film = AtmosStepDown(frameSeconds = 1f / 24f)
        repeat(24 * 60) { assertFalse(film.frame(1f / 24f)) }
        assertEquals(1f, film.scale, 0f)
        val half = AtmosStepDown(frameSeconds = 1f / 30f)
        repeat(30 * 60) { assertFalse(half.frame(1f / 30f)) }
        var changed = false
        repeat(200) { if (half.frame(0.066f)) changed = true }
        assertTrue(changed)
    }

    @Test
    fun `the first step only halves, after the page has settled and two late windows`() {
        val steps = AtmosStepDown()
        var frames = 0
        while (!steps.frame(0.033f)) frames++
        assertEquals(0.5f, steps.scale, 0f)
        assertFalse(steps.off)
        assertTrue("$frames", frames * 0.033f in 7.9f..8.5f)
    }

    @Test
    fun `one bad window is forgiven and a covered page starts the count again`() {
        val steps = AtmosStepDown()
        repeat(60 * 2 + 10) { steps.frame(1f / 60f) }
        repeat(100) { assertFalse(steps.frame(0.033f)) }
        repeat(60 * 10) { assertFalse(steps.frame(1f / 60f)) }
        assertEquals(1f, steps.scale, 0f)

        val covered = AtmosStepDown()
        repeat(40) {
            repeat(150) { assertFalse(covered.frame(0.05f)) }
            covered.settle()
        }
        assertEquals(1f, covered.scale, 0f)
    }

    @Test
    fun `one move of the page leaves the effects be and pressing through the rows rests them`() {
        val dt = 1f / 60f
        fun run(watch: AtmosMoveWatch, moving: Boolean, seconds: Float): Boolean {
            var resting = false
            repeat((seconds / dt).toInt()) { resting = watch.frame(moving, dt) }
            return resting
        }
        val single = AtmosMoveWatch()
        assertFalse(run(single, true, 0.45f))
        assertFalse(run(single, false, 3f))
        assertFalse(run(single, true, 0.45f))

        val pressing = AtmosMoveWatch()
        assertFalse(run(pressing, true, 0.3f))
        assertFalse(run(pressing, false, 0.2f))
        assertTrue(run(pressing, true, 0.3f))
        assertTrue(run(pressing, false, 0.2f))
        assertTrue(run(pressing, true, 0.3f))
        assertTrue(run(pressing, false, 0.6f))
        assertFalse(run(pressing, false, 0.2f))

        val held = AtmosMoveWatch()
        assertTrue(run(held, true, 0.6f))
        held.reset()
        assertFalse(held.resting)

        val longMoves = AtmosMoveWatch()
        assertTrue(run(longMoves, true, 0.9f))
        assertTrue(run(longMoves, false, 0.5f))
        assertTrue(longMoves.frame(true, 0f))
        assertTrue(run(longMoves, false, 0.6f))
        assertFalse(run(longMoves, false, 0.2f))
    }

    @Test
    fun `4K panels move the effects on every other frame, and the switch can say otherwise`() {
        assertFalse(atmosEveryOtherFrame("", 1920, 60f))
        assertTrue(atmosEveryOtherFrame("", 3840, 60f))
        assertTrue(atmosEveryOtherFrame("", 3840, 50f))
        assertFalse(atmosEveryOtherFrame("", 3840, 24f))
        assertFalse(atmosEveryOtherFrame("", 3840, 30f))
        assertFalse(atmosEveryOtherFrame("full60", 3840, 60f))
        assertTrue(atmosEveryOtherFrame("30", 1920, 60f))
        assertTrue(atmosEveryOtherFrame("half30", 1920, 60f))
        assertFalse(atmosHalfSize(""))
        assertFalse(atmosHalfSize("full"))
        assertTrue(atmosHalfSize("half"))
        assertTrue(atmosHalfSize("half30"))
        assertFalse(atmosHalfSize("30"))
    }

    @Test
    fun `a mood is never the same twice running and strong keeps to its day`() {
        val names = listOf("gentle", "flurry", "stillNight", "strong")
        val random = Random(4)
        var last = ""
        repeat(200) {
            val mood = AtmosMoodPicker.pick(AtmosphereTheme.CHRISTMAS, names, strong = false, random)
            assertNotEquals(last, mood)
            assertNotEquals("strong", mood)
            last = mood
        }
        assertEquals("strong", AtmosMoodPicker.pick(AtmosphereTheme.CHRISTMAS, names, strong = true, random))
        assertEquals("downpour", AtmosMoodPicker.pick(AtmosphereTheme.COSY, listOf("downpour"), strong = true, random))
    }

    @Test
    fun `looking at a theme in settings does not change the mood Home picks next`() {
        val names = listOf("downpour", "drizzle", "passing")
        val home = AtmosMoodPicker.pick(AtmosphereTheme.STORM, names, strong = false, Random(1))
        val seen = HashSet<String>()
        repeat(60) {
            AtmosMoodPicker.pick(AtmosphereTheme.STORM, names, strong = false, Random(it), onHome = false)
            seen += AtmosMoodPicker.pick(AtmosphereTheme.STORM, names, strong = false, Random(it + 100))
                .also { next -> AtmosMoodPicker.pick(AtmosphereTheme.STORM, listOf(home), strong = false, Random(0)) }
        }
        assertEquals(names.toSet() - home, seen)
    }

    @Test
    fun `every shipped theme folder has a readable tint for both styles`() {
        val folders = assets.listFiles().orEmpty().filter { it.isDirectory }
        assertTrue(folders.isNotEmpty())
        folders.forEach { folder ->
            val grade = parseAtmosGrade(File(folder, "grade.json").readText())
            assertNotNull(folder.name, grade)
            assertEquals(1f, grade!!.cinematicGlass[18], 0f)
            assertEquals(1f, grade.pureLiquidDark[18], 0f)
            assertTrue(File(folder, "atlas.webp").length() in 1..400_000)
            assertTrue(File(folder, "manifest.json").isFile)
        }
    }

    @Test
    fun `a broken tint file is ignored`() {
        assertNull(parseAtmosGrade("{}"))
        assertNull(parseAtmosGrade("not json"))
        assertNull(parseAtmosGrade("""{"cinematicGlass":[1,2],"pureLiquidDark":[1,2]}"""))
    }

    @Test
    fun `the tint eases from the untouched picture to the full tint`() {
        val target = FloatArray(20) { 0.5f }
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        assertArrayEquals(identity, gradeAt(target, 0f), 0f)
        assertArrayEquals(target, gradeAt(target, 1f), 0f)
        assertEquals(0.75f, gradeAt(target, 0.5f)[0], 1e-6f)
    }
}
