package com.nuvio.tv.core.player

import android.graphics.SurfaceTexture
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter

/** Set on a player when its screen is left, before stop() and release(). */
class VideoCodecClose {
    @Volatile
    var leaving = false
}

/**
 * Releases video codecs of a player that is leaving the screen on a background thread. MediaCodec.release() of a 4K
 * decoder (flush state, stop, destroy) runs on the player thread, which release() waits for on the screen thread.
 *
 * A box may have one instance of a decoder (the Amlogic Dolby Vision decoder), so every new video codec first waits
 * in [awaitPending] until no old one is still being released, for at most [WAIT_MS].
 */
class VideoCodecReleaseGate(
    private val background: ((Runnable) -> Unit)? = null,
    private val onLongWait: (waitedMs: Long, released: Boolean, who: String) -> Unit = { _, _, _ -> },
    private val onMainThread: () -> Boolean = {
        val main = android.os.Looper.getMainLooper()
        main != null && android.os.Looper.myLooper() == main
    }
) {
    private val lock = Object()
    private var pending = 0

    /** Runs [release] on the background thread; false when there is none and the caller releases in place. */
    fun releaseLater(release: () -> Unit): Boolean {
        val run = background ?: return false
        synchronized(lock) { pending++ }
        try {
            run(Runnable {
                try {
                    release()
                } catch (error: Throwable) {
                    Log.w(TAG, "video codec release failed", error)
                } finally {
                    done()
                }
            })
        } catch (error: Throwable) {
            done()
            return false
        }
        return true
    }

    /** Never waits on the screen thread: there it only says whether an old codec is still being released. */
    fun awaitPending(timeoutMs: Long = WAIT_MS, who: String = "player"): Boolean {
        if (onMainThread()) return pendingCount() == 0
        val startedAt = System.nanoTime()
        val deadline = startedAt + timeoutMs * 1_000_000L
        val released = synchronized(lock) {
            var interrupted = false
            while (pending > 0 && !interrupted) {
                val leftMs = (deadline - System.nanoTime()) / 1_000_000L
                if (leftMs <= 0L) break
                try {
                    lock.wait(leftMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    interrupted = true
                }
            }
            pending == 0
        }
        val waitedMs = (System.nanoTime() - startedAt) / 1_000_000L
        if (waitedMs >= LONG_WAIT_MS) onLongWait(waitedMs, released, who)
        return released
    }

    fun pendingCount(): Int = synchronized(lock) { pending }

    private fun done() {
        synchronized(lock) {
            pending--
            lock.notifyAll()
        }
    }

    companion object {
        private const val TAG = "VideoCodecRelease"
        private const val WAIT_MS = 2_000L
        internal const val LONG_WAIT_MS = 50L

        private val executor by lazy {
            java.util.concurrent.Executors.newSingleThreadExecutor { work ->
                Thread(work, "VideoCodecRelease").apply { isDaemon = true }
            }
        }

        val shared = VideoCodecReleaseGate(
            background = { work -> executor.execute(work) },
            onLongWait = { waitedMs, released, who ->
                Log.i(TAG, "video_codec_wait who=$who ms=$waitedMs released=$released")
            }
        )
    }
}

/** Wraps the video codec adapters of one player, see [VideoCodecReleaseGate]. */
@UnstableApi
class LeavingScreenCodecAdapterFactory(
    private val inner: MediaCodecAdapter.Factory,
    private val close: VideoCodecClose,
    private val gate: VideoCodecReleaseGate = VideoCodecReleaseGate.shared,
    private val placeholder: () -> CodecStandIn? = PlaceholderOutput::create,
    private val who: String = "player"
) : MediaCodecAdapter.Factory {

    override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter {
        val video = configuration.format.sampleMimeType?.startsWith("video/") == true ||
            configuration.codecInfo.mimeType.startsWith("video/")
        if (!video) return inner.createAdapter(configuration)
        return createVideoAdapter(configuration, configuration.crypto != null, configuration.mediaFormat.isTunnelled())
    }

    internal fun createVideoAdapter(
        configuration: MediaCodecAdapter.Configuration,
        secure: Boolean,
        tunnelled: Boolean
    ): MediaCodecAdapter {
        val released = gate.awaitPending(who = who)
        val adapter = try {
            inner.createAdapter(configuration)
        } catch (error: Exception) {
            // The old decoder outlasted the wait: one more go once it is out of the way, before Media3 moves on to
            // the next decoder in its list (for Dolby Vision that is HEVC, HDR10 without a word).
            if (released && gate.pendingCount() == 0) throw error
            Log.i(TAG, "video_codec_retry who=$who after=${error.javaClass.simpleName}")
            gate.awaitPending(timeoutMs = RETRY_WAIT_MS, who = who)
            inner.createAdapter(configuration)
        }
        if (!releasableLater(secure, tunnelled)) return adapter
        return LeavingScreenCodecAdapter(adapter, configuration.surface, close, gate, placeholder)
    }

    private fun MediaFormat.isTunnelled(): Boolean = try {
        tunnelledFormat(
            hasAudioSession = containsKey(MediaFormat.KEY_AUDIO_SESSION_ID),
            tunnelFeature = if (containsKey(TUNNELED_FEATURE)) getInteger(TUNNELED_FEATURE) else null
        )
    } catch (_: Exception) {
        true
    }

    companion object {
        private const val TAG = "VideoCodecRelease"
        private const val TUNNELED_FEATURE = "feature-tunneled-playback"
        private const val RETRY_WAIT_MS = 1_000L

        /** Media3 sets the audio session id on a tunnelled video format, and the tunnel feature when it asks for one. */
        internal fun tunnelledFormat(hasAudioSession: Boolean, tunnelFeature: Int?): Boolean =
            hasAudioSession || (tunnelFeature != null && tunnelFeature != 0)

        /** A secure or tunnelled codec is released in place, as Media3 does it. */
        internal fun releasableLater(secure: Boolean, tunnelled: Boolean): Boolean = !secure && !tunnelled
    }
}

/** A surface the codec holds while it is released after the player's own surface has gone. */
interface CodecStandIn {
    val surface: Surface
    fun release()
}

/** A surface nothing draws. */
class PlaceholderOutput private constructor(private val texture: SurfaceTexture, override val surface: Surface) :
    CodecStandIn {
    override fun release() {
        surface.release()
        texture.release()
    }

    companion object {
        fun create(): PlaceholderOutput? = if (android.os.Build.VERSION.SDK_INT < 26) null else try {
            val texture = SurfaceTexture(false)
            PlaceholderOutput(texture, Surface(texture))
        } catch (_: Exception) {
            null
        }
    }
}

@UnstableApi
internal class LeavingScreenCodecAdapter(
    private val inner: MediaCodecAdapter,
    initialSurface: Surface?,
    private val close: VideoCodecClose,
    private val gate: VideoCodecReleaseGate,
    private val placeholder: () -> CodecStandIn?
) : MediaCodecAdapter by inner {
    @Volatile
    private var surface: Surface? = initialSurface

    /** Set where Media3 does not trust setOutputSurface on this device (its own workaround list). */
    @Volatile
    var releaseInPlace = false

    override fun registerOnBufferAvailableListener(
        listener: MediaCodecAdapter.OnBufferAvailableListener
    ): Boolean = inner.registerOnBufferAvailableListener(listener)

    override fun setOutputSurface(surface: Surface) {
        inner.setOutputSurface(surface)
        this.surface = surface
    }

    override fun detachOutputSurface() {
        inner.detachOutputSurface()
        surface = null
    }

    override fun release() {
        if (!close.leaving || releaseInPlace) {
            inner.release()
            return
        }
        // The player's surface goes with the screen: the codec moves off it before it is released later.
        val stand = if (surface != null) placeholder() ?: return inner.release() else null
        if (stand != null) {
            try {
                inner.setOutputSurface(stand.surface)
            } catch (error: Exception) {
                stand.release()
                inner.release()
                return
            }
        }
        val handedOver = gate.releaseLater {
            try {
                inner.release()
            } finally {
                stand?.release()
            }
        }
        if (!handedOver) {
            try {
                inner.release()
            } finally {
                stand?.release()
            }
        }
    }
}
