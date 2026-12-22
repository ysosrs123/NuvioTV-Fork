package com.nuvio.tv.ui.brand

import android.graphics.Canvas

/** One entrance the intro surface can play, drawn on a 1920 x 1080 stage. */
interface IntroScene {
    var detail: Int
    var skip: Int
    var calm: Boolean

    /** The clock of the settled picture, shown as a still when animations are off. */
    val settledClock: Float

    /**
     * [alpha] fades the whole frame over whatever is behind the surface; [content] fades the lettering and light,
     * leaving the stage.
     */
    fun draw(canvas: Canvas, width: Int, height: Int, clock: Float, alpha: Float = 1f, content: Float = 1f, handoff: Boolean = false)
}
