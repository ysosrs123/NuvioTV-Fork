package com.nuvio.tv.core.atmosphere

import android.view.KeyEvent
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A theme shown on Home for a short while from its settings row. It only ever lives here in memory: the
 * profile's own settings are read, never written, and come back as they were when it ends.
 */
@Singleton
class AtmosphereTryOut(private val scope: CoroutineScope, private val millis: Long) {
    @Inject constructor() : this(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), SECONDS * 1000L)

    data class Trial(val theme: AtmosphereTheme, val moment: LocalDateTime?)

    private val current = MutableStateFlow<Trial?>(null)
    val trial: StateFlow<Trial?> get() = current

    private val returning = MutableStateFlow(false)

    /**
     * True from the end of a trial until the held row has the focus back, the viewer presses a key or a short
     * time has passed, whichever is first. Settings leaves the focus to that row for just that long.
     */
    val focusReturning: StateFlow<Boolean> get() = returning

    private var timer: Job? = null
    private var returnCap: Job? = null
    private var reachedHome = false
    private var returnOwed = false
    private var okHeld = false
    private var backHeld = false
    private var rowToFocus: AtmosphereTheme? = null

    /** Fresh key presses seen so far, so a focus return can tell that the viewer has taken over. */
    var keyPresses = 0
        private set

    fun start(theme: AtmosphereTheme, today: LocalDate = AtmosphereClock.now().toLocalDate()) {
        timer?.cancel()
        reachedHome = false
        returnOwed = false
        okHeld = true
        focusReturnDone()
        current.value = Trial(theme, AtmosphereSamples.moment(theme, today))
        timer = scope.launch {
            delay(millis)
            end(goBack = true)
        }
    }

    private fun end(goBack: Boolean) {
        val ended = current.value ?: return
        timer?.cancel()
        timer = null
        returnOwed = goBack
        current.value = null
        if (!goBack) return
        rowToFocus = ended.theme
        returning.value = true
        returnCap = scope.launch {
            delay(RETURN_CAP_MILLIS)
            focusReturnDone()
        }
    }

    /** The return is over, whether the row took the focus or not: nothing stays behind for a later visit. */
    fun focusReturnDone() {
        returnCap?.cancel()
        returnCap = null
        rowToFocus = null
        returning.value = false
    }

    /** The row the trial was started from, once, for the settings page to put the focus back on. */
    fun takeRowToFocus(): AtmosphereTheme? = rowToFocus.also { rowToFocus = null }

    /** True while that row still waits for the focus: the page it is on leaves its own first focus alone. */
    val rowWaiting: Boolean get() = rowToFocus != null

    /** True once after a trial that ran out or was ended with Back: the viewer goes back to where it started. */
    fun takeReturn(): Boolean = returnOwed.also { returnOwed = false }

    /** Leaving Home for another page ends the trial where the viewer went. */
    fun onPage(home: Boolean) {
        if (current.value == null) return
        if (home) reachedHome = true else if (reachedHome) end(goBack = false)
    }

    /** The rest of the OK press that started the trial and the one Back press that ends it stay with the trial. */
    fun takesKey(keyCode: Int, up: Boolean, repeat: Int): Boolean {
        if (!up && repeat == 0) {
            keyPresses++
            if (current.value == null && returning.value) focusReturnDone()
        }
        if (okHeld && keyCode in OK_KEYS) {
            if (up || repeat == 0) okHeld = false
            return up || repeat > 0
        }
        if (keyCode != KeyEvent.KEYCODE_BACK) return false
        if (!up) {
            if (repeat == 0) backHeld = current.value != null
            return backHeld
        }
        if (!backHeld) return false
        backHeld = false
        end(goBack = true)
        return true
    }

    /**
     * Frame by frame, what to do to get the focus back on the held row: ask while the row does not have it, then
     * watch that it keeps it. A key press hands over to the viewer; the time limit stops a row that never comes.
     */
    class FocusReturn(private val steadyFrames: Int = 8, private val limitMillis: Long = 3_000L) {
        enum class Step { ASK, WATCH, TOOK, GAVE_UP, VIEWER_MOVED }

        private var steady = 0

        fun frame(rowFocused: Boolean, viewerPressed: Boolean, elapsedMillis: Long): Step = when {
            viewerPressed -> Step.VIEWER_MOVED
            rowFocused -> if (++steady >= steadyFrames) Step.TOOK else Step.WATCH
            elapsedMillis >= limitMillis -> Step.GAVE_UP
            else -> Step.ASK.also { steady = 0 }
        }
    }

    companion object {
        const val SECONDS = 25
        const val RETURN_CAP_MILLIS = 3_500L
        private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

        /** What Home resolves while [theme] is tried; null hands back [own] untouched. */
        fun settingsFor(own: AtmosphereSettings, theme: AtmosphereTheme?): AtmosphereSettings =
            if (theme == null) own else own.copy(mode = AtmosphereMode.ALWAYS, alwaysTheme = theme)
    }
}
