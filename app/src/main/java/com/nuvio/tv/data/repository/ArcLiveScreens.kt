package com.nuvio.tv.data.repository

import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Collections
import java.util.WeakHashMap

/** Copies of the app's main screen alive in this process. More than one is worth a line in a report. */
object ArcLiveScreens {
    private val screens: MutableSet<ComponentActivity> = Collections.newSetFromMap(WeakHashMap())

    fun track(activity: ComponentActivity) {
        synchronized(screens) { screens += activity }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                synchronized(screens) { screens -= activity }
            }
        })
    }

    fun others(activity: ComponentActivity): List<ComponentActivity> = synchronized(screens) {
        screens.filter { it !== activity && !it.isFinishing && !it.isDestroyed }
    }

    fun line(): String? = runCatching {
        describe(synchronized(screens) { screens.toList() }.map { it.javaClass.simpleName to it.lifecycle.currentState.name })
    }.getOrNull()

    internal fun describe(screens: List<Pair<String, String>>): String? {
        if (screens.size < 2) return null
        return "Screens alive: ${screens.size} (${screens.joinToString(", ") { "${it.first} ${it.second}" }})"
    }
}
