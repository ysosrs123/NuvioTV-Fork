package com.nuvio.tv.data.repository

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryDetailFormatTest {
    private val stats = mapOf(
        "summary.graphics" to "114688",
        "summary.native-heap" to "286720",
        "summary.code" to "100352",
        "summary.total-pss" to "921600",
        "summary.total-swap" to "242688",
        "summary.java-heap" to "88064",
        "summary.stack" to "3072",
        "summary.private-other" to "235520",
        "summary.system" to "40960",
    )

    @After
    fun tearDown() {
        WebViewUse.resetForTest()
    }

    @Test
    fun theOldPartsComeFirstUnchangedThenTheSplit() {
        assertEquals(
            "Memory detail: graphics 112 MB, native 280 MB, code 98 MB, total 900 MB, swapped 237 MB, " +
                "address space 3066 MB of 4096 MB, java 86 MB, stack 3 MB, other 230 MB, system 40 MB",
            MemoryDetail.format(stats::get, 3066, "4096", null)
        )
    }

    @Test
    fun aMissingValueIsAQuestionMarkAndA64BitBoxHasNoLimit() {
        val line = MemoryDetail.format({ if (it == "summary.private-other") null else stats[it] }, 5200, null, null)
        assertEquals(true, line.contains("address space 5200 MB, java 86 MB"))
        assertEquals(true, line.contains("other ? MB"))
    }

    @Test
    fun theExitReaderStillFindsTheTotal() {
        val line = MemoryDetail.format(stats::get, 3066, "4096", "web view made 2, last 14 min ago")
        val match = Regex("""\btotal (\d+) MB, swapped (\d+) MB""").find(line)!!
        assertEquals(listOf("900", "237"), match.groupValues.drop(1))
        assertEquals(true, line.endsWith(", system 40 MB, web view made 2, last 14 min ago"))
    }

    @Test
    fun theWebViewNoteCountsAndAgesOnlyOnceOneWasMade() {
        assertNull(WebViewUse.note(1_000_000))
        WebViewUse.made(1_000_000)
        WebViewUse.made(2_000_000)
        assertEquals("web view made 2, last 15 min ago", WebViewUse.note(2_000_000 + 15 * 60_000 + 5_000))
    }
}
