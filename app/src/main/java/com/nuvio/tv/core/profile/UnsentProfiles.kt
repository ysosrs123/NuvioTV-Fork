package com.nuvio.tv.core.profile

import com.nuvio.tv.domain.model.UserProfile

/**
 * A profile created, changed or deleted on this box that the account [owner] does not have yet. [base] is the entry the
 * account had before, null for a new profile. [entry] is what this box made of it; only [deleted] says it was deleted
 * here. [dataLeft] is true while a deleted profile's data is still on the account.
 */
internal data class UnsentProfile(
    val id: Int,
    val owner: String,
    val base: UserProfile?,
    val entry: UserProfile?,
    val deleted: Boolean,
    val dataLeft: Boolean = false
) {
    /**
     * False once the list lost or replaced the profile some other way: a restored backup, a damaged list, a change
     * made while signed out. The mark says nothing about such a list.
     */
    fun describes(local: UserProfile?): Boolean =
        if (deleted) local == null
        else local != null && entry != null && UnsentProfiles.sameContent(local, entry)
}

internal object UnsentProfiles {

    /** [ours] are the numbers whose entry in [profiles] is this box's own. */
    data class Merged(val profiles: List<UserProfile>, val removeDataOf: List<Int>, val ours: Set<Int>)

    /** The marks after profile [id] went from [before] to [after] on this box. Several changes keep the first base. */
    fun marked(unsent: List<UnsentProfile>, owner: String?, id: Int, before: UserProfile?, after: UserProfile?): List<UnsentProfile> {
        if (owner == null || before == after) return unsent
        val earlier = unsent.firstOrNull { it.id == id && it.owner == owner && it.describes(before) }
        val base = if (earlier != null) earlier.base else before
        val others = unsent.filterNot { it.id == id }
        if (after == null && base == null) return others
        return others + UnsentProfile(
            id = id,
            owner = owner,
            base = base,
            entry = after,
            deleted = after == null,
            dataLeft = earlier?.dataLeft == true || (after == null && before != null)
        )
    }

    /**
     * The account's list with this box's unsent changes in it. A change only goes in while the account still has the
     * entry it was made to and this box's list still shows it; otherwise the account's entry stays.
     */
    fun merged(account: List<UserProfile>, local: List<UserProfile>, unsent: List<UnsentProfile>): Merged {
        val result = account.toMutableList()
        val removeDataOf = mutableListOf<Int>()
        val kept = mutableSetOf<Int>()
        unsent.forEach { change ->
            val theirs = account.firstOrNull { it.id == change.id }
            val ours = local.firstOrNull { it.id == change.id }
            if (sameContent(theirs, ours)) kept += change.id
            if (change.id in kept || !change.describes(ours) || !sameProfile(theirs, change.base)) return@forEach
            kept += change.id
            val index = result.indexOfFirst { it.id == change.id }
            when {
                ours == null -> result.removeAt(index)
                index >= 0 -> result[index] = ours
                else -> result += ours
            }
            if (change.dataLeft && theirs != null) removeDataOf += change.id
        }
        return Merged(result.sortedBy { it.id }, removeDataOf, kept)
    }

    /**
     * The marks once the account has [sent]: gone where this box still has the same. A number in [ours] that changed
     * again meanwhile is based on what was sent.
     */
    fun afterSending(
        unsent: List<UnsentProfile>,
        owner: String,
        sent: List<UserProfile>,
        ours: Set<Int>,
        local: List<UserProfile>
    ): List<UnsentProfile> =
        unsent.mapNotNull { change ->
            if (change.owner != owner) return@mapNotNull change
            val theirs = sent.firstOrNull { it.id == change.id }
            if (sameContent(theirs, local.firstOrNull { it.id == change.id })) null
            else if (change.id !in ours) change
            else change.copy(base = theirs, dataLeft = change.dataLeft && theirs != null)
        }

    fun sameContent(a: UserProfile?, b: UserProfile?): Boolean = a?.asSent() == b?.asSent()

    private fun sameProfile(a: UserProfile?, b: UserProfile?): Boolean {
        if (a == null || b == null) return a == b
        val x = a.asSent()
        val y = b.asSent()
        return x.name == y.name && x.avatarColorHex == y.avatarColorHex && x.avatarId == y.avatarId && x.avatarUrl == y.avatarUrl
    }

    /** As the upload writes it: a picture of the viewer's own takes the place of a ready-made one. */
    private fun UserProfile.asSent(): UserProfile = copy(
        avatarId = avatarId?.takeIf { it.isNotBlank() && avatarUrl.isNullOrBlank() },
        avatarUrl = avatarUrl?.takeIf { it.isNotBlank() },
        profileBackgroundId = profileBackgroundId?.takeIf { it.isNotBlank() },
        profileBackgroundUrl = profileBackgroundUrl?.takeIf { it.isNotBlank() }
    )
}
