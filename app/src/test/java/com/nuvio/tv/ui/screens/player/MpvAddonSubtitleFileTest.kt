package com.nuvio.tv.ui.screens.player

import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvAddonSubtitleFileTest {

    @Test
    fun `the cleaned text is written to the subtitles folder`() = runBlocking<Unit> {
        val root = Files.createTempDirectory("cache").toFile()
        val file = writeMpvAddonSubtitleFile(root, "id-1", "https://host/a.srt", "1\n00:00:01,000 --> 00:00:02,000\nItâ€™s here\n")

        assertEquals("subtitles", file.parentFile?.name)
        assertEquals("mpv_${"id-1".hashCode()}.srt", file.name)
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nIt’s here\n", file.readText())
        root.deleteRecursively()
    }

    @Test
    fun `a vtt link keeps its extension and the same id replaces the file`() = runBlocking<Unit> {
        val root = Files.createTempDirectory("cache").toFile()
        writeMpvAddonSubtitleFile(root, "id-2", "https://host/b.VTT?x=1", "WEBVTT\n\nold")
        val file = writeMpvAddonSubtitleFile(root, "id-2", "https://host/b.VTT?x=1", "WEBVTT\n\nnew")

        assertTrue(file.name.endsWith(".vtt"))
        assertEquals("WEBVTT\n\nnew", file.readText())
        assertEquals(1, file.parentFile!!.listFiles()!!.size)
        root.deleteRecursively()
    }

    @Test
    fun `the write runs on the given dispatcher, not the caller's thread`() {
        val root = Files.createTempDirectory("cache").toFile()
        val executor = Executors.newSingleThreadExecutor()
        val inner = executor.asCoroutineDispatcher()
        val dispatches = AtomicInteger()
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                dispatches.incrementAndGet()
                inner.dispatch(context, block)
            }
        }
        runBlocking { writeMpvAddonSubtitleFile(root, "id-3", "https://host/c.srt", "x", io) }

        assertTrue(dispatches.get() > 0)
        executor.shutdown()
        root.deleteRecursively()
    }
}
