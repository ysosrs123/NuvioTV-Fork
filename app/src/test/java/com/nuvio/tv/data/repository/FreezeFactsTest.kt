package com.nuvio.tv.data.repository

import com.nuvio.tv.ui.screens.settings.IntegrationSettingsSection
import com.nuvio.tv.ui.screens.settings.SettingsCategory
import com.nuvio.tv.ui.screens.settings.settingsTrail
import org.junit.Assert.assertEquals
import org.junit.Test

class FreezeFactsTest {
    @Test
    fun `a freeze says how long the box was on and what the screen thread waited for`() {
        val dump = listOf(
            "----- dumping pid: 3088 at 84651",
            "DALVIK THREADS (52):",
            "\"main\" prio=5 tid=1 Native",
            "| sysTid=3088 nice=-10 cgrp=default sched=0/0 handle=0xf550646c",
            "| state=S schedstat=( 918844988 8898775372 2745 ) utm=26 stm=65 core=3 HZ=100",
            "\"worker\" daemon prio=5 tid=18 Runnable",
            "| state=R schedstat=( 50106246 772527923 210 ) utm=2 stm=2 core=0 HZ=100"
        )
        assertEquals(
            listOf(
                "Box up at the freeze: 84 s",
                "Screen thread since the start: ran 0.9 s, waited 8.9 s for a free processor"
            ),
            ExitFacts.freezeLines(dump)
        )
        assertEquals(emptyList<String>(), ExitFacts.freezeLines(dump.takeLast(2)))
        assertEquals(emptyList<String>(), ExitFacts.freezeLines(emptyList()))
    }

    @Test
    fun `the start line leaves out what Android does not tell`() {
        assertEquals("start: box up 75 s", ArcStartNote.line(75_300, null, null))
        assertEquals("start: box up 75 s, start took 8300 ms, jobs starting: none", ArcStartNote.line(75_300, 67_000, emptyList()))
        assertEquals("start: box up 75 s, jobs starting: TvChannelRefreshJobService 10010", ArcStartNote.line(75_300, 0, listOf("TvChannelRefreshJobService 10010")))
    }

    @Test
    fun `the trail names the open Settings page`() {
        assertEquals("settings playback", settingsTrail(SettingsCategory.PLAYBACK, null))
        assertEquals("settings integration hub", settingsTrail(SettingsCategory.INTEGRATION, IntegrationSettingsSection.Hub))
    }
}
