package com.nuvio.tv.core.player

import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Test

class PausedCacheReleaseTest {

    private class Row(val storedAtMs: Long)

    @Test
    fun `rows past the 90 second limit go, fresh ones stay`() {
        val now = 10_000_000L
        val rows: MutableMap<String, Row> = Collections.synchronizedMap(LinkedHashMap())
        rows["fresh"] = Row(now - 30_000L)
        rows["edge"] = Row(now - 90_000L)
        rows["stale"] = Row(now - 90_001L)
        rows["old"] = Row(now - 14 * 60_000L)
        assertEquals(2, PausedCacheRelease.dropOlderThan(rows, now, 90_000L) { it.storedAtMs })
        assertEquals(setOf("fresh", "edge"), rows.keys)
    }

    @Test
    fun `an empty cache drops nothing`() {
        assertEquals(0, PausedCacheRelease.dropOlderThan(mutableMapOf<String, Row>(), 0L, 90_000L) { it.storedAtMs })
    }
}
