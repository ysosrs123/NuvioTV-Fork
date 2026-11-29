package com.nuvio.tv.core.assessment

import android.content.Context
import com.nuvio.tv.domain.model.Addon

/**
 * Whether this box is loading more add-on catalogues or stream add-ons than its memory comfortably holds.
 * Limits from the Fire Stick 4K Max measurement (2 GB), halved for boxes under 1.5 GB. Each listed catalogue costs
 * Arc about 0.1 to 0.2 MB of its own memory allowance, which does not grow with the box, so catalogues also have a
 * limit on every box: twice the allowance in MB.
 */
object HeavySetup {
    enum class Reason { CATALOGUES, STREAM_ADDONS }

    /** Which limit the catalogues went over: the box's memory, or Arc's own allowance on a bigger box. */
    enum class Ceiling { BOX, APP }

    data class Counts(val addons: Int, val catalogues: Int, val streamAddons: Int)

    data class Limits(val catalogues: Int, val streamAddons: Int)

    data class Check(
        val counts: Counts,
        val limits: Limits?,
        val reasons: Set<Reason>,
        val catalogueLimit: Int = limits?.catalogues ?: Int.MAX_VALUE,
        val ceiling: Ceiling = Ceiling.BOX
    ) {
        val heavy: Boolean get() = reasons.isNotEmpty()
        /** Twice over a limit: shown in the stronger warning colour. */
        val veryHeavy: Boolean get() =
            (Reason.CATALOGUES in reasons && counts.catalogues > 2L * catalogueLimit) ||
                (Reason.STREAM_ADDONS in reasons && limits != null && counts.streamAddons > 2 * limits.streamAddons)
    }

    private const val SMALL_BOX_MB = 1536L
    private const val MEDIUM_BOX_MB = 2560L
    private const val GROWTH_BEFORE_ASKING_AGAIN = 1.25
    private const val CATALOGUES_PER_ALLOWANCE_MB = 2

    @Volatile private var latest: Counts? = null

    fun limits(totalRamMb: Long): Limits? = when {
        totalRamMb <= 0L -> null
        totalRamMb < SMALL_BOX_MB -> Limits(catalogues = 150, streamAddons = 8)
        totalRamMb < MEDIUM_BOX_MB -> Limits(catalogues = 300, streamAddons = 15)
        else -> null
    }

    fun counts(installed: List<Addon>): Counts {
        val on = installed.filter { it.enabled }
        return Counts(
            addons = on.size,
            catalogues = on.sumOf { it.catalogs.size },
            streamAddons = on.count { addon -> addon.resources.any { it.name == "stream" } }
        )
    }

    fun appCatalogueLimit(allowanceMb: Long): Int? =
        if (allowanceMb <= 0L) null else (allowanceMb * CATALOGUES_PER_ALLOWANCE_MB).toInt()

    /** Arc's own memory allowance in MB (the large heap, which Arc asks for). */
    fun allowanceMb(): Long = Runtime.getRuntime().maxMemory() / (1024L * 1024L)

    fun check(counts: Counts, totalRamMb: Long, allowanceMb: Long = allowanceMb()): Check {
        val limits = limits(totalRamMb)
        val boxLimit = limits?.catalogues ?: Int.MAX_VALUE
        val appLimit = appCatalogueLimit(allowanceMb) ?: Int.MAX_VALUE
        val catalogueLimit = minOf(boxLimit, appLimit)
        val ceiling = if (appLimit < boxLimit) Ceiling.APP else Ceiling.BOX
        val reasons = buildSet {
            if (counts.catalogues > catalogueLimit) add(Reason.CATALOGUES)
            if (limits != null && counts.streamAddons > limits.streamAddons) add(Reason.STREAM_ADDONS)
        }
        return Check(counts, limits, reasons, catalogueLimit, ceiling)
    }

    fun note(installed: List<Addon>) {
        latest = counts(installed)
    }

    fun latest(): Counts? = latest

    /**
     * The Home notice shows once. It comes back only when the catalogues or stream add-ons have grown by another
     * quarter since it was last shown.
     */
    fun shouldShowNotice(check: Check, shownCatalogues: Int, shownStreamAddons: Int, shownBefore: Boolean): Boolean {
        if (!check.heavy) return false
        if (!shownBefore) return true
        return check.counts.catalogues >= shownCatalogues * GROWTH_BEFORE_ASKING_AGAIN && Reason.CATALOGUES in check.reasons ||
            check.counts.streamAddons >= shownStreamAddons * GROWTH_BEFORE_ASKING_AGAIN && Reason.STREAM_ADDONS in check.reasons
    }

    class NoticeStore(context: Context) {
        private val prefs = context.applicationContext.getSharedPreferences("heavy_setup_notice", Context.MODE_PRIVATE)

        val shownBefore: Boolean get() = prefs.getBoolean(KEY_SHOWN, false)
        val shownCatalogues: Int get() = prefs.getInt(KEY_CATALOGUES, 0)
        val shownStreamAddons: Int get() = prefs.getInt(KEY_STREAM, 0)

        fun markShown(counts: Counts) {
            prefs.edit()
                .putBoolean(KEY_SHOWN, true)
                .putInt(KEY_CATALOGUES, counts.catalogues)
                .putInt(KEY_STREAM, counts.streamAddons)
                .apply()
        }

        private companion object {
            const val KEY_SHOWN = "shown"
            const val KEY_CATALOGUES = "catalogues"
            const val KEY_STREAM = "stream_addons"
        }
    }
}
