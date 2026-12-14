package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.repository.ArcBreadcrumbs
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Last check before keys reach a Home lazy list: a repeat there closes the app, so it gets a suffix and the
 * list and key kind go to the breadcrumbs once.
 */
internal object HomeLazyKeys {
    private val noted: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    fun unique(list: String, keys: List<String>, note: (String) -> Unit = ArcBreadcrumbs::note): List<String> {
        val seen = keys.toHashSet()
        if (seen.size == keys.size) return keys
        val counts = HashMap<String, Int>(keys.size)
        var repeat: String? = null
        val out = keys.map { key ->
            val earlier = counts.getOrDefault(key, 0)
            counts[key] = earlier + 1
            if (earlier == 0) return@map key
            if (repeat == null) repeat = key
            var n = earlier
            var next = "$key#$n"
            while (!seen.add(next)) next = "$key#${++n}"
            next
        }
        repeat?.let { key ->
            if (noted.add("$list|$key")) note("home repeated key list=$list kind=${kind(key)} tag=${rowKeyTag(key)} of=${keys.size}")
        }
        return out
    }

    fun kind(key: String): String {
        val head = key.substringBefore('_').take(16)
        val tail = key.substringAfterLast("__", "").take(10)
        return if (tail.isEmpty()) head else "$head..$tail"
    }

    internal fun forgetForTest() = noted.clear()
}
