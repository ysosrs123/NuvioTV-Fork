package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ArcNoticeTest {
    @Test
    fun `a newer message replaces the one on screen and only its own dismissal clears it`() {
        val first = ArcNotice.post("First", long = false)
        val second = ArcNotice.post("Second", long = true)
        assertEquals(second, ArcNotice.current.value)
        ArcNotice.dismiss(first.id)
        assertEquals(second, ArcNotice.current.value)
        ArcNotice.dismiss(second.id)
        assertNull(ArcNotice.current.value)
    }

    @Test
    fun `the newest host on screen is the one that draws`() {
        val main = Any(); val dialog = Any()
        ArcNotice.hosts.add(main); ArcNotice.hosts.add(dialog)
        assertTrue(ArcNotice.hosts.last() === dialog)
        ArcNotice.hosts.remove(dialog)
        assertTrue(ArcNotice.hosts.last() === main)
        ArcNotice.hosts.remove(main)
        assertTrue(ArcNotice.hosts.isEmpty())
    }

    @Test
    fun `short and long last as long as Android's toasts`() {
        assertEquals(2000L, ArcNotice.durationMs(ArcNotice.Notice(1, "a", long = false)))
        assertEquals(3500L, ArcNotice.durationMs(ArcNotice.Notice(2, "b", long = true)))
    }

    @Test
    fun `no screen shows a plain Android toast any more`() {
        val roots = listOf("main", "full").map { set ->
            listOf(File("src/$set/java"), File("app/src/$set/java")).first { it.isDirectory }
        }
        val stragglers = roots.asSequence().flatMap { it.walkTopDown() }
            .filter { it.isFile && it.extension == "kt" && it.name != "ArcNotice.kt" }
            .filter { "Toast.makeText(" in it.readText().replace("ArcNotice.makeText(", "") }
            .map { it.name }
            .toList()
        assertTrue("Use ArcNotice.makeText: $stragglers", stragglers.isEmpty())
    }
}
