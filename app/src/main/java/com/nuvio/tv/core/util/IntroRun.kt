package com.nuvio.tv.core.util

/** How the latest entrance of this process went, for the crash snapshot. Set before the matching start step. */
object IntroRun {
    enum class Stage { Still, Surface, Playing, Stopped }

    data class State(val stage: Stage, val reason: String? = null, val ended: Boolean = false)

    @Volatile var state: State? = null
        private set

    fun still(reason: String?) {
        state = State(Stage.Still, reason)
    }

    fun surface() {
        state = State(Stage.Surface)
    }

    fun playing() {
        state = State(Stage.Playing)
    }

    fun stopped(reason: String, afterStart: Boolean) {
        state = State(Stage.Stopped, if (afterStart) "$reason after start" else reason)
    }

    fun ended() {
        state = state?.copy(ended = true)
    }

    internal fun clearForTest() {
        state = null
    }
}
