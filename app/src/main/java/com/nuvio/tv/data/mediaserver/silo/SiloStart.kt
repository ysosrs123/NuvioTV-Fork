package com.nuvio.tv.data.mediaserver.silo

import java.util.concurrent.CopyOnWriteArrayList

internal object SiloStart {
    /** `adb shell setprop debug.arc.silostart 1` opens a listed film with one request; read again for every start. */
    val oneRequest: Boolean
        get() = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.silostart") as? String
        }.getOrNull() == "1"
}

/** What Silo said about the titles whose sources were listed last, so a press need not ask again. */
internal class SiloListedTitles(private val now: () -> Long) {
    private val titles = object : LinkedHashMap<List<String?>, Pair<Long, WatchStateWire>>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<String?>, Pair<Long, WatchStateWire>>?): Boolean = size > KEPT
    }

    @Synchronized
    fun keep(key: List<String?>, state: WatchStateWire) {
        titles[key] = now() to state
    }

    /** Null when nothing recent is kept or it does not know [fileId]. */
    @Synchronized
    fun get(key: List<String?>, fileId: String): WatchStateWire? {
        val (at, state) = titles[key] ?: return null
        if (now() - at >= MAX_AGE_MS) {
            titles -= key
            return null
        }
        return state.takeIf { kept -> kept.versions.any { it.fileId == fileId } }
    }

    @Synchronized
    fun clear() = titles.clear()

    companion object {
        const val KEPT = 6
        const val MAX_AGE_MS = 10 * 60_000L
    }
}

/** How long each request of one start took, for the log. */
internal class SiloStartSteps(private val nowNs: () -> Long = System::nanoTime) {
    private val steps = CopyOnWriteArrayList<String>()

    suspend fun <T> timed(name: String, ask: suspend () -> T): T {
        val from = nowNs()
        try {
            return ask()
        } finally {
            steps += "$name ${(nowNs() - from) / 1_000_000L} ms"
        }
    }

    fun note(name: String, what: String) {
        steps += "$name $what"
    }

    fun line(): String = "SILO_START ${steps.joinToString(", ")}"
}
