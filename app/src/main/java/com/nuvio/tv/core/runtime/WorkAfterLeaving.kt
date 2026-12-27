package com.nuvio.tv.core.runtime

/** What goes on after the viewer leaves Arc, such as a film another device is watching. Arc must not end its process meanwhile. */
object WorkAfterLeaving {
    private val working = HashSet<Any>()

    @Synchronized fun begins(who: Any) { working += who }
    @Synchronized fun ends(who: Any) { working -= who }
    @Synchronized fun now(): Boolean = working.isNotEmpty()

    /** Leaving Arc ends the process to give small boxes their memory back, when "ask before leaving" is on. */
    fun leavingEndsArc(asksBeforeLeaving: Boolean): Boolean = asksBeforeLeaving && !now()
}
