package com.nuvio.tv.core.aitranslate

/** Where one profile's spend is kept: the day it belongs to and the amount, in millionths of a US dollar. */
interface SpendStore {
    fun read(): Pair<String?, Long>
    fun write(day: String, microUsd: Long)
    /** Today's limit in US cents; null is no limit. */
    fun limitCents(): Int?
}

/**
 * Today's spend for one profile. A new local day starts at zero; a limit of null lets everything through.
 * Meters that share [lock] reserve one at a time, so two requests cannot both slip under the limit.
 */
class SpendMeter(private val store: SpendStore, private val lock: Any = Any(), private val today: () -> String) : TranslateMeter {
    fun spentToday(): Long {
        val (day, spent) = store.read()
        return if (day == today()) spent else 0L
    }

    fun allows(microUsd: Long): Boolean = withinLimit(spentToday(), microUsd, store.limitCents())

    override fun tryReserve(microUsd: Long): Boolean = synchronized(lock) {
        val spent = spentToday()
        if (!withinLimit(spent, microUsd, store.limitCents())) return false
        store.write(today(), spent + microUsd.coerceAtLeast(0L))
        true
    }

    override fun add(microUsd: Long) = synchronized(lock) {
        store.write(today(), (spentToday() + microUsd).coerceAtLeast(0L))
    }
}
