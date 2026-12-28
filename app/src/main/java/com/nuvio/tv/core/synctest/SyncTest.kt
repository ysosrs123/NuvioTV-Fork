package com.nuvio.tv.core.synctest

import android.content.Context
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.ui.screens.player.AudioDelayFormatClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.GZIPInputStream

/** The clips differ in their sound only: a dial that flashes once a round, with a beep that starts in the same picture. */
enum class SyncTestClip(val file: String, val kind: AudioDelayFormatClass) {
    DOLBY("dolby", AudioDelayFormatClass.DOLBY_DIGITAL),
    TRUEHD("truehd", AudioDelayFormatClass.HD),
    DTS("dts", AudioDelayFormatClass.HD),
    DECODED("pcm", AudioDelayFormatClass.PCM);

    companion object {
        /**
         * One clip for each kind of sound this output can get, in the order they are offered. [sent] is what it takes
         * undecoded, null when that isn't known: then every kind is offered and the test shows what really goes out.
         */
        fun offered(sent: Set<AudioFormat>?): List<SyncTestClip> {
            if (sent == null) return listOf(DOLBY, TRUEHD, DECODED)
            return listOfNotNull(
                DOLBY.takeIf { AudioFormat.DD in sent || AudioFormat.DDP in sent },
                when {
                    AudioFormat.TRUEHD in sent -> TRUEHD
                    AudioFormat.DTS in sent || AudioFormat.DTS_HD_MA in sent -> DTS
                    else -> null
                },
                DECODED
            )
        }
    }
}

sealed interface SyncTestStep {
    data object Closed : SyncTestStep
    /** The list of kinds; focus starts on [last]. */
    data class Choosing(val last: AudioDelayFormatClass?) : SyncTestStep
    data class Playing(val clip: SyncTestClip) : SyncTestStep
}

/** The sync test of Settings, Playback, Audio. The player shows the test page and repeats the clip while it runs. */
object SyncTest {
    private const val FOLDER = "sync_test"

    private val _step = MutableStateFlow<SyncTestStep>(SyncTestStep.Closed)
    val step: StateFlow<SyncTestStep> = _step.asStateFlow()

    val playing: SyncTestClip? get() = (_step.value as? SyncTestStep.Playing)?.clip
    val active: Boolean get() = playing != null

    fun open() {
        _step.value = SyncTestStep.Choosing(null)
    }

    fun close() {
        _step.value = SyncTestStep.Closed
    }

    internal fun start(clip: SyncTestClip) {
        _step.value = SyncTestStep.Playing(clip)
    }

    /** The test page is left, by Done or by Back: the list comes back. */
    internal fun finished() {
        val clip = playing ?: return
        _step.value = SyncTestStep.Choosing(clip.kind)
    }

    /** The test page is gone without either, for example because a link opened another page: nothing comes back. */
    internal fun left() {
        if (active) close()
    }

    /** The clip that runs, when [streamUrl] is that clip and not a film. */
    internal fun clipAt(streamUrl: String): SyncTestClip? =
        playing?.takeIf { isClip(streamUrl) && streamUrl.endsWith("/${it.file}.mkv") }

    internal fun isClip(streamUrl: String): Boolean =
        streamUrl.startsWith("file:") && SyncTestClip.entries.any { streamUrl.endsWith("/$FOLDER/${it.file}.mkv") }

    /** The clip as a plain file, which both players open. */
    internal suspend fun unpack(context: Context, clip: SyncTestClip): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, FOLDER).apply { mkdirs() }
        val target = File(folder, "${clip.file}.mkv")
        val part = File(folder, "${clip.file}.part")
        GZIPInputStream(context.assets.open("$FOLDER/${clip.file}.bin")).use { packed ->
            part.outputStream().use { packed.copyTo(it) }
        }
        check(part.renameTo(target)) { "sync test clip not written" }
        target
    }

    internal suspend fun deleteClips(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, FOLDER).deleteRecursively()
        Unit
    }
}
