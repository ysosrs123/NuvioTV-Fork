package com.nuvio.tv.ui.screens.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFieldLeaveTest {
    @Test
    fun `closing the keyboard is not the viewer leaving the field`() {
        val leave = SearchFieldLeave()
        leave.keyPressed(1_000)
        leave.fieldFocusChanged(true, 1_010)
        leave.fieldFocusChanged(false, 9_000)
        assertTrue(leave.wasNotTheViewer(9_020))
    }

    @Test
    fun `an arrow out of the field is the viewer`() {
        val leave = SearchFieldLeave()
        leave.fieldFocusChanged(true, 1_000)
        leave.keyPressed(9_000)
        leave.fieldFocusChanged(false, 9_005)
        assertFalse(leave.wasNotTheViewer(9_010))
    }

    @Test
    fun `focus from elsewhere, or long after the field was left, is let through`() {
        val leave = SearchFieldLeave()
        assertFalse(leave.wasNotTheViewer(500))
        leave.fieldFocusChanged(true, 1_000)
        leave.fieldFocusChanged(false, 9_000)
        assertFalse(leave.wasNotTheViewer(12_000))
    }
}
