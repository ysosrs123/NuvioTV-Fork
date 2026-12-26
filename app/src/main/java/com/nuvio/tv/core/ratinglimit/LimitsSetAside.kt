package com.nuvio.tv.core.ratinglimit

import android.content.SharedPreferences

/** The rating limits a sign-out took off this box, kept here under the account they belong to. Nothing goes to a server. */
internal class LimitsSetAside(private val prefs: SharedPreferences) {
    private fun of(account: String): Map<Int, RatingLimit> = prefs.all.mapNotNull { (key, value) ->
        val id = key.substringAfter("$account|p", "").toIntOrNull() ?: return@mapNotNull null
        RatingLimit.fromCode(value as? String)?.let { id to it }
    }.toMap()

    /** What is still waiting for [account] stays, unless [limits] has a newer one for the same profile. */
    fun keep(account: String, limits: Map<Int, RatingLimit>): Boolean {
        if (limits.isEmpty()) return true
        return prefs.edit().apply { limits.forEach { (id, limit) -> putString("$account|p$id", limit.code) } }.commit()
    }

    /** The limits of [account] for the profiles it still has; the others are of no use any more. */
    fun waiting(account: String, profileIds: Set<Int>): Map<Int, RatingLimit> = of(account).filterKeys { it in profileIds }

    fun done(account: String) {
        val keys = prefs.all.keys.filter { it.startsWith("$account|p") }
        if (keys.isNotEmpty()) prefs.edit().apply { keys.forEach { remove(it) } }.commit()
    }
}
