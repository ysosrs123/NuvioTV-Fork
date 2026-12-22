package com.nuvio.tv.ui.v2.atmosphere

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.core.atmosphere.ActiveAtmosphere
import com.nuvio.tv.core.atmosphere.motion.AtmosMotion
import com.nuvio.tv.core.atmosphere.motion.BioluminescentMotion
import com.nuvio.tv.core.atmosphere.motion.NewYearMotion
import com.nuvio.tv.core.atmosphere.motion.NoirMotion
import com.nuvio.tv.core.atmosphere.motion.StormMotion
import com.nuvio.tv.core.atmosphere.motion.ValentinesMotion
import com.nuvio.tv.core.atmosphere.sound.AtmosSoundCatalog
import com.nuvio.tv.core.atmosphere.sound.AtmosSoundDirector
import com.nuvio.tv.core.atmosphere.sound.AtmosSoundEngine
import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the effect layer talks to. It is there from the first frame and stays the same object; the sound behind it
 * comes and goes with the switches, the theme and the files in the build.
 */
class AtmosphereSound internal constructor() {
    private var director: AtmosSoundDirector? = null
    private var engine: AtmosSoundEngine? = null
    private var resumed = false
    private var windowFocused = true
    private var inFront = false

    /** Once a frame while the effects run: follows the mood and answers a new strike or burst. */
    fun frame(motion: AtmosMotion) {
        val count = when (motion) {
            is StormMotion -> motion.strikes
            is NewYearMotion -> motion.bursts
            is ValentinesMotion -> motion.strongGusts
            is NoirMotion -> motion.carPasses
            is BioluminescentMotion -> motion.ripples
            else -> 0
        }
        val far = if (motion is StormMotion) motion.farFlashes else 0
        val quietMs = if (motion is StormMotion) (motion.quietFor * 1000f).toLong() else Long.MAX_VALUE
        director?.frame(SystemClock.elapsedRealtime(), motion.moodName, count, far, quietMs)
    }

    /** The effects are away: a trailer, the screensaver, ambient mode, a hot box or nobody at the remote. */
    fun silence() {
        director?.silence(deep = true)
    }

    internal fun home(resumed: Boolean) {
        this.resumed = resumed
        front()
    }

    /** The Assistant, Alexa or a dialog over Home takes the window's focus, and the sound with it. */
    internal fun window(focused: Boolean) {
        windowFocused = focused
        front()
    }

    /** The sound output changed under the app. */
    internal fun outputLost() {
        director?.rest(SystemClock.elapsedRealtime())
    }

    private fun front() {
        val now = resumed && windowFocused
        if (now == inFront) return
        inFront = now
        director?.home(now)
    }

    internal fun attach(director: AtmosSoundDirector, engine: AtmosSoundEngine) {
        detach()
        this.director = director.also { it.home(inFront) }
        this.engine = engine
    }

    internal fun detach() {
        director?.silence(deep = true)
        engine?.release()
        director = null
        engine = null
    }
}

private fun filesInBuild(context: Context, theme: AtmosphereTheme, southern: Boolean): Set<String> {
    val wanted = AtmosSoundCatalog.homeFiles(theme, southern)
    val folders = wanted.map { it.substringBefore('/') }.toSet()
    val there = HashSet<String>()
    for (folder in folders) {
        val names = runCatching { context.assets.list("${AtmosSoundCatalog.ROOT}/$folder") }.getOrNull() ?: continue
        names.forEach { there += "$folder/$it" }
    }
    return wanted.filterTo(HashSet()) { it in there }
}

private const val SOUND_TAG = "AtmosphereSound"

/** Whether a layer gets a sound at all: only Home's own layer, only when asked for, only with a switch on. */
internal fun atmosphereSoundWanted(active: ActiveAtmosphere, home: Boolean, asked: Boolean): Boolean =
    home && asked && (active.momentSounds || active.backgroundSound)

/** Home's sound for the active theme. Every other layer gets an object that never plays. */
@Composable
internal fun rememberAtmosphereSound(active: ActiveAtmosphere, home: Boolean, asked: Boolean): AtmosphereSound {
    val sound = remember { AtmosphereSound() }
    if (!atmosphereSoundWanted(active, home, asked)) {
        if (home && asked) {
            LaunchedEffect(active.theme) {
                Log.i(SOUND_TAG, "${active.theme.code}: no sound, Moment sounds are off (their switch, or Intro sound) and so is Background sound")
            }
        }
        return sound
    }
    val context = LocalContext.current.applicationContext
    val theme = active.theme
    val southern = active.southern
    val files by produceState<Set<String>?>(null, theme, southern) {
        value = withContext(Dispatchers.IO) { filesInBuild(context, theme, southern) }
    }
    val present = files ?: return sound
    DisposableEffect(sound, present, theme, southern, active.momentSounds, active.backgroundSound) {
        val engine = AtmosSoundEngine(context)
        val director = AtmosSoundDirector(
            theme, southern, active.momentSounds, active.backgroundSound, present::contains, engine,
            debug = { Log.d(SOUND_TAG, it) },
            log = { Log.i(SOUND_TAG, it) }
        )
        if (director.hasWork) sound.attach(director, engine) else engine.release()
        onDispose { sound.detach() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(sound, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) sound.home(true) else if (event == Lifecycle.Event.ON_PAUSE) sound.home(false)
        }
        lifecycle.addObserver(observer)
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(from: Context?, intent: Intent?) = sound.outputLost()
        }
        val listening = runCatching {
            ContextCompat.registerReceiver(
                context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }.isSuccess
        onDispose {
            lifecycle.removeObserver(observer)
            if (listening) runCatching { context.unregisterReceiver(noisy) }
            sound.home(false)
        }
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    SideEffect { sound.window(windowFocused) }
    return sound
}
