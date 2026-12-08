package com.nuvio.tv.data.local

/** Where the player stats panel sits. Start and end follow the layout direction, so the default stays where it is today. */
enum class StatsPanelCorner {
    TOP_END,
    TOP_START,
    BOTTOM_END,
    BOTTOM_START,
    ACROSS_TOP;

    val isTop: Boolean get() = this == TOP_END || this == TOP_START || this == ACROSS_TOP
    val isStrip: Boolean get() = this == ACROSS_TOP
    val isStart: Boolean get() = this == TOP_START || this == BOTTOM_START

    /** The corner as the viewer sees it, for its name in settings. */
    fun isOnLeft(rightToLeft: Boolean): Boolean = isStart != rightToLeft

    companion object {
        val DEFAULT = TOP_END

        fun fromKey(key: String?): StatsPanelCorner = entries.firstOrNull { it.name == key } ?: DEFAULT
    }
}
