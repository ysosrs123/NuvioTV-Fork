package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvenOutsideTallyTest {
    @Test
    fun mostHeldBackCauseComesFirst() {
        assertEquals(
            "server_refused 3, box_low_memory 1, limit 1",
            ProvenOutsideTally.format(mapOf("limit" to 1, "server_refused" to 3, "box_low_memory" to 1, "torrent_dead" to 0))
        )
    }

    @Test
    fun nothingHeldBackAddsNoLine() {
        assertNull(ProvenOutsideTally.format(emptyMap()))
        assertNull(ProvenOutsideTally.format(mapOf("limit" to 0)))
    }

    @Test
    fun theFactKeyFitsTheReportLimit() {
        assertTrue(ProvenOutsideTally.FACT_KEY.length <= 50)
    }
}
