package com.nuvio.tv.ui.brand

/**
 * The start window is one plain colour, the stage's own, and it stays up until the entrance draws: the whole frame
 * fades in over it, so no step shows between the two.
 */
object ArcStartHandoff {
    const val CrossfadeSeconds = 0.3f
    private const val PlateFadeSeconds = 0.9f

    /** Opacity of the whole frame [elapsed] seconds after the first one. */
    fun frameAlpha(elapsed: Float, handoff: Boolean, reducedMotion: Boolean): Float =
        if (handoff || reducedMotion) ArcIgnitionScene.smooth(elapsed / CrossfadeSeconds) else 1f

    /** Strength of the logo plate at intro time [clock]. */
    fun plateFade(clock: Float): Float = ArcIgnitionScene.smooth(clock / PlateFadeSeconds)
}
