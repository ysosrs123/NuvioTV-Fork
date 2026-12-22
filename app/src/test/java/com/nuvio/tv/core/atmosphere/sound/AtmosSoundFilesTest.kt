package com.nuvio.tv.core.atmosphere.sound

import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToLong

class AtmosSoundFilesTest {
    private val root = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets/atmosphere")

    private fun shipped(extension: String): List<String> =
        root.walkTopDown().filter { it.isFile && it.extension == extension }
            .map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()

    private val clips: Map<String, AtmosClip> = AtmosSoundCatalog.clips.associateBy { it.file }

    private val beds: Map<String, Float> = mapOf(
        "storm/bed_drizzle.ogg" to 31.36f, "storm/bed_downpour.ogg" to 20.48f,
        "cosy/bed_fire.ogg" to 31.36f, "cosy/bed_embers.ogg" to 20.48f,
        "spooky/bed_gale.ogg" to 31.36f, "spooky/bed_breeze.ogg" to 20.48f,
        "cinema/bed_room.ogg" to 31.36f, "cinema/bed_mechanism.ogg" to 512_000f / 48_000f,
        "bioluminescent/bed_deep.ogg" to 20.48f
    )

    @Test
    fun `every sound in the build is one the themes know`() {
        val known = AtmosphereTheme.entries.flatMap { AtmosSoundCatalog.homeFiles(it, southern = true) }.toSet()
        assertEquals(emptyList<String>(), shipped("ogg").filter { it !in known })
        assertEquals(clips.keys + beds.keys, known)
        val openings = AtmosphereTheme.entries.map { AtmosSoundCatalog.opening(it, southern = true) }.toSet()
        assertEquals(AtmosphereTheme.entries.size, openings.size)
        assertEquals(emptyList<String>(), shipped("m4a").filter { it !in openings })
        for (extension in listOf("mp3", "wav", "aac", "opus", "flac")) assertEquals(emptyList<String>(), shipped(extension))
    }

    @Test
    fun `the background sound switch shows exactly when a background layer is in the build`() {
        val layers = shipped("ogg").filter { it in beds.keys }
        assertEquals("layers in the build: $layers", layers.isNotEmpty(), AtmosMotions.backgroundSoundReady())
    }

    private val heldBackFiles = emptySet<String>()
    private val heldBack: (String) -> Boolean = { it in heldBackFiles }

    @Test
    fun `everything a theme with sound asks for is in the build, but for what is held back`() {
        val inBuild = shipped("ogg").toSet()
        for (theme in AtmosphereTheme.entries) {
            for (southern in listOf(true, false)) {
                val missing = AtmosSoundCatalog.homeFiles(theme, southern).filterNot(heldBack).filter { it !in inBuild }
                assertEquals("$theme southern=$southern", emptyList<String>(), missing)
            }
        }
        assertEquals(emptyList<String>(), shipped("ogg").filter(heldBack))
    }

    @Test
    fun `Easter gets the wind kept with Spooky in both hemispheres`() {
        val inBuild = shipped("ogg").toSet()
        val breeze = listOf(AtmosBed("spooky/bed_breeze.ogg"))
        val autumn = AtmosSoundCatalog.background(AtmosphereTheme.EASTER, southern = true)!!
        for (mood in listOf("stillDay", "gusty", "strong")) {
            val mix = autumn.mix(mood)!!
            assertEquals(breeze, mix.beds)
            assertEquals(
                listOf("spooky/detail_gust.ogg", "spooky/detail_leaves_1.ogg", "spooky/detail_leaves_2.ogg", "spooky/detail_leaves_3.ogg"),
                mix.extras.map { it.file }
            )
        }
        val spring = AtmosSoundCatalog.background(AtmosphereTheme.EASTER, southern = false)!!
        for (mood in listOf("slowDrift", "gusts", "petalShower")) {
            val mix = spring.mix(mood)!!
            assertEquals(breeze, mix.beds)
            assertEquals(listOf("spooky/detail_gust.ogg"), mix.extras.map { it.file })
        }
        for (southern in listOf(true, false)) {
            val files = AtmosSoundCatalog.homeFiles(AtmosphereTheme.EASTER, southern)
            assertTrue(files.isNotEmpty())
            assertTrue(files.all { it.startsWith("spooky/") && it in inBuild })
            assertTrue(files.none { "wolf" in it || "door" in it || "gale" in it })
        }
        assertNull(AtmosSoundCatalog.background(AtmosphereTheme.SAKURA, southern = false))
    }

    @Test
    fun `a decoded layer is cut to its exact length, end padding and lead-in gone`() {
        var checked = 0
        for ((name, seconds) in beds) {
            val file = File(root, name).takeIf { it.isFile }?.readBytes() ?: continue
            val info = OggOpusInfo.read(file)!!
            val ogg = OggOpusPackets.read(file)!!
            val nominal = (seconds * 48_000f).roundToLong().toInt()
            assertTrue("$name packets ${ogg.frames}", ogg.frames - info.preSkip >= nominal)
            assertEquals(name, 0 to nominal, OggOpusInfo.keep(ogg.frames - info.preSkip, ogg.frames, info.preSkip, info.endGranule))
            assertEquals(name, info.preSkip to nominal, OggOpusInfo.keep(ogg.frames, ogg.frames, info.preSkip, info.endGranule))
            checked++
        }
        assertEquals(beds.size, checked)
        assertEquals(0 to 1_505_280, OggOpusInfo.keep(1_507_200, 1_517_112, 9_912, 1_515_192L))
    }

    @Test
    fun `the cinema room layer, whose tail is trimmed by the file itself, decodes to exactly one period`() {
        val file = File(root, "cinema/bed_room.ogg").readBytes()
        val info = OggOpusInfo.read(file)!!
        val ogg = OggOpusPackets.read(file)!!
        assertEquals(1_505_280L, info.frames)
        val pastTheEnd = ogg.frames - info.endGranule
        assertTrue("frames in the packets after the end: $pastTheEnd", pastTheEnd >= 1_920L)
        val trimmedByDecoder = OggOpusInfo.keep((info.endGranule - info.preSkip).toInt(), ogg.frames, info.preSkip, info.endGranule)
        val leadInDropped = OggOpusInfo.keep(ogg.frames - info.preSkip, ogg.frames, info.preSkip, info.endGranule)
        val nothingDropped = OggOpusInfo.keep(ogg.frames, ogg.frames, info.preSkip, info.endGranule)
        assertEquals(0 to 1_505_280, trimmedByDecoder)
        assertEquals(0 to 1_505_280, leadInDropped)
        assertEquals(info.preSkip to 1_505_280, nothingDropped)
    }

    @Test
    fun `the opening is the theme's own and Easter in the north takes the blossom one`() {
        assertEquals("storm/opening.m4a", AtmosSoundCatalog.opening(AtmosphereTheme.STORM, southern = false))
        assertEquals("new_year/opening.m4a", AtmosSoundCatalog.opening(AtmosphereTheme.NEW_YEAR, southern = true))
        assertEquals("easter/opening.m4a", AtmosSoundCatalog.opening(AtmosphereTheme.EASTER, southern = true))
        assertEquals("sakura/opening.m4a", AtmosSoundCatalog.opening(AtmosphereTheme.EASTER, southern = false))
    }

    @Test
    fun `all sound together stays inside its share of the app`() {
        val bytes = (shipped("ogg") + shipped("m4a")).sumOf { File(root, it).length() }
        assertTrue("sound bytes: $bytes", bytes <= 3_700_000L)
    }

    @Test
    fun `each file in the build is stereo Opus of the length the themes count on`() {
        for (name in shipped("ogg")) {
            val file = File(root, name).readBytes()
            val info = OggOpusInfo.read(file)
            assertNotNull(name, info)
            assertEquals(name, 2, info!!.channels)
            val bed = beds[name]
            if (bed != null) {
                assertEquals(name, (bed * 48_000f).roundToLong(), info.frames)
                assertTrue(name, info.preSkip >= 9_600)
            } else {
                assertEquals(name, clips.getValue(name).seconds, info.frames / 48_000f, 0.02f)
            }
        }
    }

    @Test
    fun `the Ogg reader hands over every packet of each file in the build`() {
        for (name in shipped("ogg")) {
            val file = File(root, name).readBytes()
            val info = OggOpusInfo.read(file)!!
            val ogg = OggOpusPackets.read(file)
            assertNotNull(name, ogg)
            assertEquals(name, 2, ogg!!.channels)
            assertEquals(name, 3, ogg.setup.size)
            assertTrue(name, ogg.packets.size > 10)
            val spare = ogg.frames - info.endGranule
            assertTrue("$name: $spare", spare in 0L until 2_880L)
        }
    }

    @Test
    fun `a file that is not Ogg Opus is turned away`() {
        assertNull(OggOpusInfo.read(ByteArray(0)))
        assertNull(OggOpusInfo.read(ByteArray(4_000) { (it % 7).toByte() }))
        assertNull(OggOpusPackets.read(ByteArray(4_000) { (it % 7).toByte() }))
        val head = "OggS".toByteArray() + ByteArray(24) + "OpusHead".toByteArray() + byteArrayOf(1, 2, 56, 1)
        assertNull("no end page with a length", OggOpusInfo.read(head))
    }

    @Test
    fun `a layer keeps exactly one period whether or not the decoder dropped the lead-in`() {
        val preSkip = 9_912
        val end = 1_515_192L
        val packets = 1_579 * 960
        assertEquals(0 to 1_505_280, OggOpusInfo.keep(packets - preSkip, packets, preSkip, end))
        assertEquals(preSkip to 1_505_280, OggOpusInfo.keep(packets, packets, preSkip, end))
        assertEquals(31.36f, 1_505_280 / 48_000f, 0f)
        assertEquals(0 to 710_400, OggOpusInfo.keep(710_688, 711_000, 312, 710_712L))
        assertEquals(0 to 500, OggOpusInfo.keep(500, 711_000, 312, 710_712L))
        assertEquals(0 to 0, OggOpusInfo.keep(0, 960, 312, 0L))
    }
}
