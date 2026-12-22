package com.nuvio.tv.ui.screens.player.speechsubs

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import com.nuvio.tv.ui.screens.player.audiosync.SyncLog
import com.nuvio.tv.ui.screens.player.audiosync.asr.AsrModelFiles
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class SpeechModelState(
    /** The box can run the model beside a film (memory and a fast core). */
    val supported: Boolean,
    val sizeMb: Int,
    val downloaded: Boolean,
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    /** Set once the box turned out too slow while playing. */
    val tooSlow: Boolean = false,
    /** The viewer switched subtitles from speech on in Settings; off, nothing is offered, loaded or tapped. */
    val switchedOn: Boolean = false,
)

/**
 * NVIDIA Parakeet TDT 0.6B v2 (English, CC-BY-4.0) in the int8 sherpa-onnx export, kept in app storage.
 * Downloaded only when the viewer agrees; every file is pinned by size and SHA-256, so the host does not
 * have to be trusted.
 */
internal object ParakeetModel {
    const val DOWNLOAD_MB = 661

    /** The most this model took on the AM9 Pro. Measure it again whenever the model changes. */
    const val PEAK_MEMORY_BYTES = 940_400L * 1024
    const val TOKENS = "tokens.txt"
    private const val VERSION = "parakeet-tdt-0.6b-v2-int8"
    private const val HOST =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/"
    private const val PREFS = "speech_subtitles"
    private const val KEY_TOO_SLOW = "too_slow"
    private const val KEY_SWITCHED_ON = "switched_on"

    val files = listOf(
        AsrModelFiles.Asset("encoder.int8.onnx", 652_282_309L, "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b"),
        AsrModelFiles.Asset("decoder.int8.onnx", 7_257_753L, "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41"),
        AsrModelFiles.Asset("joiner.int8.onnx", 1_739_080L, "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428"),
        AsrModelFiles.Asset(TOKENS, 9_384L, "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"),
    )

    private val downloading = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val _state = MutableStateFlow(SpeechModelState(supported = false, sizeMb = DOWNLOAD_MB, downloaded = false))
    val state: StateFlow<SpeechModelState> = _state.asStateFlow()

    fun directory(context: Context): File = File(context.filesDir, "speechsubs/$VERSION")

    fun isDownloaded(context: Context): Boolean = AsrModelFiles.isComplete(directory(context), files)

    fun isReady(context: Context): Boolean = isSwitchedOn(context) && isDownloaded(context) && canRun(context)

    fun isSwitchedOn(context: Context): Boolean =
        SpeechRelease.available && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SWITCHED_ON, false)

    fun setSwitchedOn(context: Context, on: Boolean) {
        if (!SpeechRelease.available) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SWITCHED_ON, on).apply()
        if (!on) cancel()
        publish(context)
    }

    /** Memory and processor are enough to run beside a film, and the box has not been found too slow. */
    fun canRun(context: Context): Boolean = SpeechHardware.isCapable(context) && !isTooSlow(context)

    fun isTooSlow(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TOO_SLOW, false)

    fun markTooSlow(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TOO_SLOW, true).apply()
        publish(context)
    }

    fun isUnmetered(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return !manager.isActiveNetworkMetered
    }

    fun publish(context: Context, progress: Float = 0f, error: String? = null) {
        _state.value = SpeechModelState(
            supported = SpeechHardware.isCapable(context),
            sizeMb = DOWNLOAD_MB,
            downloaded = isDownloaded(context),
            downloading = downloading.get(),
            progress = progress,
            error = error,
            tooSlow = isTooSlow(context),
            switchedOn = isSwitchedOn(context),
        )
    }

    fun startDownload(context: Context) {
        val app = context.applicationContext
        if (downloading.get() || !isSwitchedOn(app)) return
        cancelRequested.set(false)
        Thread({ download(app) }, "NuvioSpeechModelDownload").apply { isDaemon = true }.start()
    }

    fun cancel() = cancelRequested.set(true)

    fun delete(context: Context) {
        if (downloading.get()) return
        directory(context).deleteRecursively()
        publish(context)
    }

    /** Blocking; returns true when the model is complete afterwards. */
    @Synchronized
    fun download(context: Context): Boolean {
        if (!SpeechRelease.available || !SpeechHardware.isCapable(context)) {
            publish(context)
            return false
        }
        if (isDownloaded(context)) {
            publish(context)
            return true
        }
        if (!downloading.compareAndSet(false, true)) return false
        var error: String? = null
        try {
            publish(context)
            val directory = directory(context)
            if (!directory.isDirectory && !directory.mkdirs()) {
                error = "could not create model directory"
                return false
            }
            val total = files.sumOf { it.size }
            var done = 0L
            for (asset in files) {
                val file = File(directory, asset.name)
                if (!file.isFile || file.length() != asset.size) {
                    if (cancelRequested.get()) {
                        error = "cancelled"
                        return false
                    }
                    val failure = fetch(HOST + asset.name, directory, asset) { bytes ->
                        if (cancelRequested.get()) throw IOException("cancelled")
                        publish(context, progress = (done + bytes).toFloat() / total)
                    }
                    if (failure != null) {
                        error = failure
                        return false
                    }
                }
                done += asset.size
            }
            return isDownloaded(context).also { if (!it) error = "downloaded files are incomplete" }
        } finally {
            downloading.set(false)
            publish(context, error = error)
        }
    }

    private fun fetch(url: String, directory: File, asset: AsrModelFiles.Asset, onBytes: (Long) -> Unit): String? {
        var connection: HttpURLConnection? = null
        return try {
            var location = URL(url)
            var redirects = 0
            var resumeFrom = AsrModelFiles.partialBytes(directory, asset)
            while (true) {
                val current = (location.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    if (resumeFrom > 0L) {
                        setRequestProperty("Range", "bytes=$resumeFrom-")
                        setRequestProperty("Accept-Encoding", "identity")
                    }
                }
                connection = current
                val code = current.responseCode
                if (code == 416 && resumeFrom > 0L) {
                    current.disconnect()
                    AsrModelFiles.discardPartial(directory, asset)
                    resumeFrom = 0L
                    continue
                }
                if (code !in 300..399) break
                if (++redirects > 5) return "too many redirects"
                val next = current.getHeaderField("Location") ?: return "missing redirect location"
                location = URL(location, next)
                current.disconnect()
            }
            val response = checkNotNull(connection)
            val code = response.responseCode
            if (code != 200 && code != 206) return "HTTP $code"
            if (code == 200) resumeFrom = 0L
            response.inputStream.use { input ->
                AsrModelFiles.saveVerified(input, directory, asset, resumeFrom, onBytes)
            }
            null
        } catch (failure: Exception) {
            SyncLog.w("speech model download failed for $url: ${failure.message}")
            failure.message ?: failure.javaClass.simpleName
        } finally {
            connection?.disconnect()
        }
    }
}

/**
 * Whether a box can run the large speech model while a film plays. Measured beside a 4K film: the AM9 Pro (four
 * Cortex-A510 at 2.4 GHz) decodes at about a third of real time; the Fire Stick 4K Max (Cortex-A55 only, 2 GB)
 * could not keep up even with the small model.
 */
internal object SpeechHardware {
    private const val MIN_TOTAL_MEMORY_BYTES = 3_400L * 1024 * 1024

    /** Cortex-A75 and newer big cores (and their Neoverse/X relatives). */
    private val FAST_PARTS = setOf(
        0xd0a, 0xd0b, 0xd0d, 0xd0e, 0xd40, 0xd41, 0xd44, 0xd47, 0xd48, 0xd4b, 0xd4d, 0xd4e, 0xd80, 0xd81, 0xd85, 0xd87,
    )

    /** Also the small core of many chips, so it only counts with enough of them at close to the AM9 Pro's clock. */
    private const val CORTEX_A510 = 0xd46
    private const val MIN_A510_CORES = 4
    private const val MIN_A510_KHZ = 2_300_000L

    @Volatile
    private var capable: Boolean? = null

    fun isCapable(context: Context): Boolean = capable ?: run {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = manager?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
        val memoryOk = manager != null && !manager.isLowRamDevice && (info?.totalMem ?: 0L) >= MIN_TOTAL_MEMORY_BYTES
        val cpuOk = runCatching { fastEnough(File("/proc/cpuinfo").readText(), coreClocksKhz()) }.getOrDefault(false)
        (memoryOk && cpuOk).also { capable = it }
    }

    /** True with a Cortex-A75 class core or newer, or with four Cortex-A510 clocked like the AM9 Pro's. */
    fun fastEnough(cpuinfo: String, clocksKhz: List<Long>): Boolean {
        val parts = cpuinfo.lineSequence()
            .filter { it.trimStart().startsWith("CPU part") }
            .mapNotNull { line -> line.substringAfter(':').trim().removePrefix("0x").toIntOrNull(16) }
            .toList()
        if (parts.any { it in FAST_PARTS }) return true
        return parts.count { it == CORTEX_A510 } >= MIN_A510_CORES &&
            clocksKhz.count { it >= MIN_A510_KHZ } >= MIN_A510_CORES
    }

    private fun coreClocksKhz(): List<Long> =
        File("/sys/devices/system/cpu").listFiles { file -> file.name.matches(Regex("cpu[0-9]+")) }.orEmpty()
            .mapNotNull { core ->
                runCatching { File(core, "cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
            }
}
