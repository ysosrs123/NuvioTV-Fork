package com.nuvio.tv.core.backup

import com.nuvio.tv.core.ratinglimit.RatingLimit

/** The rating limits of the profiles, as RatingLimitGate keeps them: `p2` to a limit's code. */
internal object BackupRatingLimits {
    const val STORE = "arc_rating_limit"

    /**
     * What a restore leaves in the store. Signed in, the profiles are the account's own: a limit set here is never
     * changed or dropped, and only [profileIds] get a saved one. Signed out, the profiles come from the backup too.
     */
    fun restored(
        current: Map<String, *>,
        saved: Map<String, BackupValue>,
        signedIn: Boolean,
        profileIds: Set<Int>
    ): Map<String, BackupValue> {
        val valid = saved.filter { (key, value) ->
            val id = key.removePrefix("p").toIntOrNull()
            id != null && RatingLimit.fromCode((value as? BackupValue.Text)?.value) != null && (!signedIn || id in profileIds)
        }
        if (!signedIn) return valid
        return valid + current.mapNotNull { (key, raw) -> BackupValue.of(raw)?.let { key to it } }
    }
}
