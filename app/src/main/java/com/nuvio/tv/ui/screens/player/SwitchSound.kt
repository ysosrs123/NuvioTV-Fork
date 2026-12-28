@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import com.nuvio.tv.core.player.AfrSettle
import com.nuvio.tv.core.player.FrameRateUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Whether the sound output may open while the film still waits for the TV. The soundbar's full second of silence then
 * runs beside that wait instead of after it. Only on an output that kept its HDMI sound through the last few switches,
 * and only once Android reports the new mode and the sound link has stayed up since.
 */
internal class SwitchSound(private val before: Set<Int>, private val steadySwitches: Int) {
    var dropped = false
        private set
    private var goodSinceMs = NONE

    /** One look at the output. [plug]: 1 up, 0 down, null when the box gives no report. True when the sound may open. */
    fun sample(nowMs: Long, plug: Int?, formats: Set<Int>, modeReported: Boolean): Boolean {
        if (plug == 0 || (before.isNotEmpty() && formats.isEmpty())) dropped = true
        if (dropped || !modeReported || plug != 1 || !formats.containsAll(before)) {
            goodSinceMs = NONE
            return false
        }
        if (goodSinceMs == NONE) goodSinceMs = nowMs
        return steadySwitches >= NEEDED && nowMs - goodSinceMs >= CONFIRM_MS
    }

    /** The count to remember after the switch; null when it was cut short and says nothing. */
    fun steadyAfter(watchedWhole: Boolean): Int? = when {
        dropped -> 0
        watchedWhole -> (steadySwitches + 1).coerceAtMost(NEEDED)
        else -> null
    }

    companion object {
        /** Off unless `setprop debug.arc.afr.sound 1`. */
        const val PROPERTY = "debug.arc.afr.sound"
        const val NEEDED = 3
        const val CONFIRM_MS = 200L
        const val POLL_MS = 100L
        private const val NONE = -1L
        private const val STORE = "arc_switch_sound"

        fun steady(context: Context, route: String): Int =
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getInt(route, 0)

        fun remember(context: Context, route: String, steady: Int) =
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putInt(route, steady).apply()
    }
}

/** Reads the output before the switch; null when the sound waits for the whole hold as before. */
internal suspend fun PlayerRuntimeController.switchSoundWatch(userDelayMs: Long): SwitchSound? {
    // A viewer who set a longer wait has a TV or receiver that needs it.
    if (userDelayMs > 0L || !FilmHeaderRate.enabled(am9SystemProperty(SwitchSound.PROPERTY))) return null
    val route = currentAudioOutputRoute?.key?.takeIf(PassthroughOutputReturn::isHdmiRoute) ?: return null
    return withContext(Dispatchers.IO) {
        SwitchSound(PassthroughOutputReturn.liveEncodings(context), SwitchSound.steady(context, route))
    }
}

/** Runs beside the switch until it is cancelled. The film itself stays held; only the output opens. */
internal suspend fun PlayerRuntimeController.openSoundInsideHold(
    watch: SwitchSound,
    generation: Int,
    modeReported: () -> Boolean
) {
    var opened = false
    while (true) {
        val (plug, formats) = withContext(Dispatchers.Default) {
            AfrSettle.hdmiPlugState(context) to PassthroughOutputReturn.liveEncodings(context)
        }
        if (afrTrackGeneration != generation) return
        val mayOpen = watch.sample(SystemClock.elapsedRealtime(), plug, formats, modeReported())
        if (mayOpen && !opened && afrAudioQuiesced) {
            opened = true
            noteSwitchSound("opened")
            returnSoundAfterSwitch()
        } else if (watch.dropped && opened && !afrAudioQuiesced) {
            noteSwitchSound("HDMI dropped, sound off again")
            takeSoundForSwitch()
        }
        delay(SwitchSound.POLL_MS)
    }
}

internal suspend fun PlayerRuntimeController.rememberSwitchSound(watch: SwitchSound, watchedWhole: Boolean) {
    val steady = watch.steadyAfter(watchedWhole) ?: return
    val route = currentAudioOutputRoute?.key ?: return
    withContext(Dispatchers.IO) { SwitchSound.remember(context, route, steady) }
}

/** Sound goes off for a display mode switch; [returnSoundAfterSwitch] puts it back. */
internal fun PlayerRuntimeController.takeSoundForSwitch() {
    val player = _exoPlayer ?: return
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
        .build()
    afrAudioQuiesced = true
}

private fun PlayerRuntimeController.noteSwitchSound(what: String) {
    val line = "AFR_SOUND: $what sinceRequestMs=${SystemClock.elapsedRealtime() - FrameRateUtils.lastSwitchRequestedAtElapsed}"
    Log.i(PlayerRuntimeController.TAG, line)
    queuePlaybackRawEventLine(line)
}
