package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PictureBufferSizesTest {

    private val mb = 1024L * 1024L

    @Test
    fun `fdinfo size is read when the kernel shows it`() {
        assertEquals(8_294_400L, OpenFilesGuard.fdinfoSize("pos:\t0\nflags:\t02\nmnt_id:\t9\nsize:\t8294400\ncount:\t3\n"))
        assertNull(OpenFilesGuard.fdinfoSize("pos:\t0\nflags:\t02\nmnt_id:\t9\n"))
    }

    @Test
    fun `sizes split posters from HD and 4K frames`() {
        val sizes = listOf(512 * 1024L, 300 * 1024L, 3 * mb, 12 * mb, 24 * mb, null)
        assertEquals(
            "Picture buffers: 6, under 1 MB 2, 1-8 MB 1, 8 MB and up 2, total 39 MB, size unknown 1",
            OpenFilesGuard.pictureSizes(sizes)
        )
    }

    @Test
    fun `a box that shows no sizes says so`() {
        assertEquals("Picture buffers: 3, sizes not shown on this box", OpenFilesGuard.pictureSizes(listOf(null, null, null)))
    }
}
