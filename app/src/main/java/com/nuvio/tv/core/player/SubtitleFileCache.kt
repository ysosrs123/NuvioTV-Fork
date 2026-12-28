package com.nuvio.tv.core.player

import android.content.Context
import android.net.Uri
import android.util.Log
import com.nuvio.tv.core.logging.redactedUrlForLog
import com.nuvio.tv.core.network.withStreamTrust
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Downloads subtitle files from remote URLs to local cache and provides
 * content:// URIs via FileProvider so external players can read them.
 */
@Singleton
class SubtitleFileCache @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("addonPermissive") addonClient: OkHttpClient
) {
    /** The add-ons' own client, but with the check their films get. */
    private val okHttpClient: OkHttpClient by lazy { addonClient.newBuilder().withStreamTrust().build() }

    private val cacheDir: File
        get() = File(context.cacheDir, SUBTITLE_CACHE_DIR).also { it.mkdirs() }

    /**
     * Downloads subtitle files and returns updated [SubtitleInput] list with
     * content:// URIs instead of HTTP URLs.
     *
     * Subtitles that fail to download are silently skipped (not included in result).
     * Returns null if no subtitles could be downloaded.
     */
    suspend fun cacheSubtitles(
        subtitles: List<SubtitleInput>,
        episode: SubtitleEpisode? = null,
    ): List<SubtitleInput>? {
        if (subtitles.isEmpty()) return null

        // Clean old cached subtitles before downloading new ones
        withContext(Dispatchers.IO) { clearCache() }

        val slots = Semaphore(MAX_PARALLEL_DOWNLOADS)
        val cached = coroutineScope {
            subtitles.mapIndexed { index, input ->
                async<SubtitleInput?> {
                    if (com.nuvio.tv.core.usenet.UsenetSidecar.isSubtitleUrl(input.url)) return@async input
                    slots.withPermit {
                        try {
                            val file = downloadToCache(input, index, episode)
                            if (file != null) {
                                input.copy(url = contentUriFor(file).toString(), sharedPath = file.path)
                            } else {
                                Log.w(TAG, "Failed to download subtitle: ${input.name}")
                                null
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Error caching subtitle: ${input.name}", e)
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (cached.isEmpty()) return null
        // Players that take a single subtitle get the first one, so only that one needs a shared copy.
        val firstPath = cached.first().sharedPath?.let { path ->
            withContext(Dispatchers.IO) { sharedDir()?.let { shareSubtitleFile(File(path), it) } }
        }
        return cached.mapIndexed { index, input -> input.copy(sharedPath = firstPath.takeIf { index == 0 }) }
    }

    private fun contentUriFor(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    @Suppress("DEPRECATION")
    private fun sharedDir(): File? =
        context.externalMediaDirs.firstOrNull { it != null }?.let { File(it, SUBTITLE_CACHE_DIR) }

    /**
     * Downloads a single subtitle file into the cache.
     */
    private suspend fun downloadToCache(
        input: SubtitleInput,
        index: Int,
        episode: SubtitleEpisode?,
    ): File? = withContext(Dispatchers.IO) {
        val filename = subtitleCacheFileName(index, input.lang, input.name, guessExtension(input.url))
        val file = File(cacheDir, filename)

        val request = Request.Builder()
            .url(input.url)
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "HTTP ${response.code} downloading subtitle: ${input.url.redactedUrlForLog()}")
                    return@withContext null
                }

                val body = response.body ?: return@withContext null
                val normalizedText = SubtitleDownloadBody.decode(
                    body,
                    input.lang,
                    maxBytes = MAX_SUBTITLE_BYTES,
                    episode = episode,
                )
                val sanitizedText = com.nuvio.tv.ui.screens.player.SubtitleMojibakeSanitizer.sanitize(normalizedText).toString()
                file.writeText(sanitizedText, Charsets.UTF_8)
            }

            file
        } catch (e: Exception) {
            Log.w(TAG, "Failed to download subtitle file: ${input.url.redactedUrlForLog()}", e)
            file.delete()
            null
        }
    }

    /**
     * Removes all cached subtitle files.
     */
    fun clearCache() {
        try {
            cacheDir.listFiles()?.forEach { it.delete() }
            sharedDir()?.listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clear subtitle cache", e)
        }
    }

    private fun guessExtension(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').trimEnd('/')
        return when {
            path.endsWith(".vtt", ignoreCase = true) -> "vtt"
            path.endsWith(".ass", ignoreCase = true) -> "ass"
            path.endsWith(".ssa", ignoreCase = true) -> "ssa"
            path.endsWith(".ttml", ignoreCase = true) -> "ttml"
            path.endsWith(".dfxp", ignoreCase = true) -> "dfxp"
            else -> "srt"
        }
    }

    companion object {
        private const val TAG = "SubtitleFileCache"
        private const val SUBTITLE_CACHE_DIR = "subtitles"
        private const val MAX_PARALLEL_DOWNLOADS = 4
        private const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024
    }
}

/** One file per subtitle: add-ons often return several with the same language and name. */
internal fun subtitleCacheFileName(index: Int, lang: String, name: String, extension: String): String {
    val base = "${index}_${lang}_$name".replace(Regex("[^a-zA-Z0-9._\\-]"), "_").take(100)
    return "$base.$extension"
}

/** Copies [source] into [dir] and returns its path, or null when the shared storage can't be written. */
internal fun shareSubtitleFile(source: File, dir: File): String? = try {
    dir.mkdirs()
    val target = File(dir, source.name)
    source.copyTo(target, overwrite = true)
    target.absolutePath
} catch (e: Exception) {
    Log.w("SubtitleFileCache", "Could not copy the subtitle for the external player", e)
    null
}

internal const val MPV_SUBTITLE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

/** MPV's subtitle files share this folder but are only ever replaced, so the ones from earlier days pile up. */
internal fun sweepOldMpvSubtitleFiles(dir: File, nowMs: Long = System.currentTimeMillis()): Int {
    var removed = 0
    dir.listFiles { f -> f.isFile && f.name.startsWith("mpv_") && nowMs - f.lastModified() > MPV_SUBTITLE_MAX_AGE_MS }
        ?.forEach { if (it.delete()) removed++ }
    return removed
}

private val mpvSubtitleSweepDone = java.util.concurrent.atomic.AtomicBoolean(false)

internal fun sweepOldMpvSubtitleFilesOnce(dir: File) {
    if (!mpvSubtitleSweepDone.compareAndSet(false, true)) return
    try {
        sweepOldMpvSubtitleFiles(dir)
    } catch (e: Exception) {
        Log.w("SubtitleFileCache", "Old MPV subtitle sweep failed", e)
    }
}
