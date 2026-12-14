package com.nuvio.tv.core.report

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.BuildConfig
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reports Arc held back because it proved the cause is outside Arc, counted per cause for this build only, so every
 * report that is sent shows whether one of them jumped after a release. One small preferences file, written only
 * when something is held back.
 */
object ProvenOutsideTally {
    private const val FILE = "proven_outside_tally"
    private const val KEY_BUILD = "build"
    @Volatile private var lastOnce: String? = null

    /** Counts [cause] once; the same [once] key in a row (one link's card shown again) counts only the first time. */
    fun count(context: Context, cause: String, once: String? = null) {
        if (once != null) {
            synchronized(this) {
                if (once == lastOnce) return
                lastOnce = once
            }
        }
        runCatching {
            val prefs = prefs(context)
            val sameBuild = prefs.getInt(KEY_BUILD, -1) == BuildConfig.VERSION_CODE
            val edit = prefs.edit()
            if (!sameBuild) edit.clear().putInt(KEY_BUILD, BuildConfig.VERSION_CODE)
            edit.putInt(cause, (if (sameBuild) prefs.getInt(cause, 0) else 0) + 1).apply()
        }
    }

    fun line(context: Context): String? = runCatching {
        val prefs = prefs(context)
        if (prefs.getInt(KEY_BUILD, -1) != BuildConfig.VERSION_CODE) return@runCatching null
        format(prefs.all.filterKeys { it != KEY_BUILD }.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap())
    }.getOrNull()

    /** "server_refused 3, box_low_memory 1", most first. */
    internal fun format(counts: Map<String, Int>): String? =
        counts.filterValues { it > 0 }.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .joinToString(", ") { "${it.key} ${it.value}" }.takeIf { it.isNotEmpty() }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    const val FACT_KEY = "Held back (proven outside, this build)"
}

@Singleton
class ProvenOutsideFacts @Inject constructor(@ApplicationContext private val context: Context) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> =
        ProvenOutsideTally.line(context)?.let { mapOf(ProvenOutsideTally.FACT_KEY to it) } ?: emptyMap()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProvenOutsideFactsModule {
    @Binds
    @IntoSet
    abstract fun provenOutside(facts: ProvenOutsideFacts): ReportFactsProvider
}
