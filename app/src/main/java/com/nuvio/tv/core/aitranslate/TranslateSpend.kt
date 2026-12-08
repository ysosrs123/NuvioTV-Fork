package com.nuvio.tv.core.aitranslate

/** Where one profile's spend is kept: the day it belongs to and the amount, in millionths of a US dollar. */
interface SpendStore {
    fun read(): Pair<String?, Long>
    fun write(day: String, microUsd: Long)
    /** Today's limit in US cents; null is no limit. */
    fun limitCents(): Int?
}

/** Today's spend for one profile. A new local day starts at zero; a limit of null lets everything through. */
class SpendMeter(private val store: SpendStore, private val today: () -> String) : TranslateMeter {
    fun spentToday(): Long {
        val (day, spent) = store.read()
        return if (day == today()) spent else 0L
    }

    fun allows(microUsd: Long): Boolean = withinLimit(spentToday(), microUsd, store.limitCents())

    @Synchronized
    override fun tryReserve(microUsd: Long): Boolean {
        val spent = spentToday()
        if (!withinLimit(spent, microUsd, store.limitCents())) return false
        store.write(today(), spent + microUsd.coerceAtLeast(0L))
        return true
    }

    @Synchronized
    override fun add(microUsd: Long) {
        store.write(today(), (spentToday() + microUsd).coerceAtLeast(0L))
    }
}
