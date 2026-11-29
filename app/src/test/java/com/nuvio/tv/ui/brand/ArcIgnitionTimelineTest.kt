package com.nuvio.tv.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ArcIgnitionTimelineTest {

    @Test
    fun `the charge is empty early and full at the strike`() {
        assertEquals(0f, ArcIgnitionTimeline.charge(2.18f), 0f)
        assertEquals(1f, ArcIgnitionTimeline.charge(3.65f), 0f)
    }

    @Test
    fun `a bolt strikes, dips, restrikes and is gone within its time`() {
        assertEquals(0f, ArcIgnitionTimeline.boltLevel(-0.01f), 0f)
        assertEquals(1f, ArcIgnitionTimeline.boltLevel(0.05f), 0f)
        assertTrue(ArcIgnitionTimeline.boltLevel(0.149f) < 0.3f)
        assertEquals(1f, ArcIgnitionTimeline.boltLevel(0.17f), 0f)
        assertTrue(ArcIgnitionTimeline.boltLevel(0.5f) < 0.03f)
        assertEquals(0f, ArcIgnitionTimeline.boltLevel(0.56f), 0f)
    }

    @Test
    fun `the packed bolts read as three bolts that start at the charge point and stay near the stage`() {
        val bolts = ArcIgnitionTimeline.readBolts(File("src/main/res/raw/arc_intro_bolts.bin").readBytes())
        assertEquals(3, bolts.size)
        for (bolt in bolts) {
            assertTrue(bolt.delay in 0f..0.1f)
            val main = bolt.branches[0]
            assertEquals(0, main.level)
            assertEquals(0f, main.startAt, 0f)
            assertEquals(1026.4f, main.points[0], 0.5f)
            assertEquals(257.1f, main.points[1], 0.5f)
            for (branch in bolt.branches) {
                assertTrue(branch.count >= 2)
                assertTrue(branch.startAt in 0f..1f)
                assertTrue(branch.level in 0..2)
                for (i in 0 until branch.count) {
                    assertTrue(branch.points[i * 2] in -600f..2500f)
                    assertTrue(branch.points[i * 2 + 1] in -600f..1700f)
                }
            }
        }
    }
}
