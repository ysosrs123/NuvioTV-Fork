package com.nuvio.tv.core.util

/**
 * The first time each start-up step was reached in this process, in ms since the process started, for the report of a
 * freeze or crash in the first seconds. Step names only; the details logged beside them stay in the log.
 */
object ColdSteps {
    const val MAX_STEPS = 32
    private val STEP_NAME = Regex("[a-z_]{1,32}")
    private val steps = LinkedHashMap<String, Long>()

    @Volatile var onStep: ((String) -> Unit)? = null

    fun note(name: String, msSinceStart: Long) {
        if (!STEP_NAME.matches(name)) return
        val added = synchronized(steps) {
            if (name in steps || steps.size >= MAX_STEPS) false else { steps[name] = msSinceStart; true }
        }
        if (added) runCatching { onStep?.invoke(name) }
    }

    fun snapshot(): List<Pair<String, Long>> = synchronized(steps) { steps.entries.map { it.key to it.value } }

    fun has(name: String): Boolean = synchronized(steps) { name in steps }

    /** One line, steps in the order reached: `Start steps: app_create 420 ms, app_injected 1180 ms`. */
    fun line(steps: List<Pair<String, Long>>): String? =
        steps.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Start steps: ") { (name, ms) -> "$name $ms ms" }

    internal fun clearForTest() = synchronized(steps) { steps.clear() }
}
