package com.nuvio.tv.core.ratinglimit

import android.content.SharedPreferences

/** The rating limits a sign-out took off this box, kept here under the account they belong to. Nothing goes to a server. */
internal class LimitsSetAside(private val prefs: SharedPreferences) {
    private fun of(account: String): Map<Int, String> = prefs.all.mapNotNull { (key, value) ->
        val id = key.substringAfter("$account|p", "").toIntOrNull() ?: return@mapNotNull null
        id to value.toString()
    }.toMap()

    /** What is still waiting for [account] stays, unless [codes] has a newer one for the same profile. As they were saved, also those this Arc doesn't know. */
    fun keep(account: String, codes: Map<Int, String>): Boolean {
        if (codes.isEmpty()) return true
        return prefs.edit().apply { codes.forEach { (id, code) -> putString("$account|p$id", code) } }.commit()
    }

    /** The limits of [account] for the profiles it still has; the others are of no use any more. */
    fun waiting(account: String, profileIds: Set<Int>): Map<Int, String> = of(account).filterKeys { it in profileIds }

    fun done(account: String) {
        val keys = prefs.all.keys.filter { it.startsWith("$account|p") }
        if (keys.isNotEmpty()) prefs.edit().apply { keys.forEach { remove(it) } }.commit()
    }
}
