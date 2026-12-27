package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture

/**
 * Loads the media session's artwork with the app's own picture client. Media3's own loader opens the address by
 * itself, without the app's DNS, saved pictures or routes.
 */
@UnstableApi
internal class SessionArtworkLoader(
    private val context: Context,
    private val pictures: () -> ImageLoader,
    private val embedded: BitmapLoader
) : BitmapLoader {

    override fun supportsMimeType(mimeType: String): Boolean = embedded.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = embedded.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val result = SettableFuture.create<Bitmap>()
        val request = ImageRequest.Builder(context)
            .data(uri.toString())
            .size(SIDE_PX, SIDE_PX)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .listener(
                onCancel = { result.cancel(false) },
                onError = { _, error -> result.setException(error.throwable) },
                onSuccess = { _, loaded -> result.set((loaded.image as? BitmapImage)?.bitmap ?: loaded.image.toBitmap()) }
            )
            .build()
        val load = pictures().enqueue(request)
        result.addListener({ if (result.isCancelled) load.dispose() }, MoreExecutors.directExecutor())
        return result
    }

    companion object {
        private const val SIDE_PX = 640

        fun forSession(context: Context): BitmapLoader {
            val app = context.applicationContext
            return CacheBitmapLoader(SessionArtworkLoader(app, { app.imageLoader }, DataSourceBitmapLoader(app)))
        }
    }
}
