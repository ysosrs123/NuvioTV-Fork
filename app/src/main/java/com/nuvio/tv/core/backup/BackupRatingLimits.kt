package com.nuvio.tv.core.backup

import com.nuvio.tv.core.ratinglimit.RatingLimit

/** The rating limits of the profiles, as RatingLimitGate keeps them: `p2` to a limit's code. */
internal object BackupRatingLimits {
    const val STORE = "arc_rating_limit"

    /**
     * What a restore leaves in the store. Signed in, the profiles are the account's own: a limit set here is never
     * changed or dropped, and only [profileIds] get a saved one. Signed out, the profiles come from the backup too, and
     * the stricter limit counts: also one whose profile the backup doesn't have, so that restoring a second backup doesn't
     * bring the profile back without it. A code this Arc doesn't know stays as it is and counts as the strictest.
     */
    fun restored(
        current: Map<String, *>,
        saved: Map<String, BackupValue>,
        signedIn: Boolean,
        profileIds: Set<Int>
    ): Map<String, BackupValue> {
        val valid = saved.filter { (key, value) ->
            val id = key.removePrefix("p").toIntOrNull()
            id != null && !(value as? BackupValue.Text)?.value.isNullOrBlank() && (!signedIn || id in profileIds)
        }
        val here = current.mapNotNull { (key, raw) -> BackupValue.of(raw)?.let { key to it } }.toMap()
        if (signedIn) return valid + here
        return valid + here.filter { (key, limit) -> valid[key]?.let { saved -> highest(limit) <= highest(saved) } ?: true }
    }

    /** Whether a limit here is stricter than the backup's, or the backup has none, for one of [profileIds]. It stays then. */
    fun staysStricter(current: Map<String, *>, saved: Map<String, BackupValue>, profileIds: Set<Int>): Boolean =
        profileIds.any { id ->
            val here = current["p$id"]?.let(BackupValue::of) ?: return@any false
            id != 1 && (saved["p$id"]?.let { highest(here) < highest(it) } ?: true)
        }

    private fun highest(limit: BackupValue): Int = (RatingLimit.fromCode((limit as? BackupValue.Text)?.value) ?: RatingLimit.PRESCHOOL).highest
}
