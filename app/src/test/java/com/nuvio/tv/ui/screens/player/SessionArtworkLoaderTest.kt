package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.Disposable
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.google.common.util.concurrent.Futures
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutionException

class SessionArtworkLoaderTest {
    private val request = slot<ImageRequest>()
    private val load = mockk<Disposable>(relaxed = true)
    private val pictures = mockk<ImageLoader> { every { enqueue(capture(request)) } returns load }
    private val embedded = mockk<BitmapLoader>()
    private val loader = SessionArtworkLoader(mockk<Context>(relaxed = true), { pictures }, embedded)
    private val poster = mockk<Uri> { every { this@mockk.toString() } returns ADDRESS }

    @Test fun `the poster comes from the app's own picture client`() {
        val picture = mockk<Bitmap>(relaxed = true)
        val result = loader.loadBitmap(poster)

        assertEquals(ADDRESS, request.captured.data)
        assertFalse(result.isDone)
        request.captured.listener!!.onSuccess(
            request.captured, SuccessResult(picture.asImage(), request.captured, DataSource.NETWORK)
        )
        assertSame(picture, result.get())
        verify(exactly = 0) { embedded.loadBitmap(any()) }
    }

    @Test fun `a poster that fails is not asked for another way`() {
        val result = loader.loadBitmap(poster)
        request.captured.listener!!.onError(request.captured, ErrorResult(null, request.captured, IOException("refused")))
        assertThrows(ExecutionException::class.java) { result.get() }
        verify(exactly = 1) { pictures.enqueue(any()) }
        verify(exactly = 0) { embedded.loadBitmap(any()) }
    }

    @Test fun `a session that is gone stops the load`() {
        loader.loadBitmap(poster).cancel(true)
        verify { load.dispose() }
    }

    @Test fun `a picture inside the file is decoded as before`() {
        val picture = mockk<Bitmap>()
        val bytes = byteArrayOf(1, 2, 3)
        every { embedded.decodeBitmap(bytes) } returns Futures.immediateFuture(picture)
        assertSame(picture, loader.decodeBitmap(bytes).get())
        verify(exactly = 0) { pictures.enqueue(any()) }
    }

    @Test fun `every media session has this loader`() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val sessions = main.walkTopDown().filter { it.extension == "kt" }
            .flatMap { it.readText().split("MediaSession.Builder(").drop(1) }.toList()
        assertTrue(sessions.isNotEmpty())
        sessions.forEach { assertTrue("setBitmapLoader(SessionArtworkLoader" in it.substringBefore(".build()")) }
    }

    private companion object {
        const val ADDRESS = "https://pictures.example.test/poster.jpg"
    }
}
