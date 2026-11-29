package com.nuvio.tv.data.local

/** Captured before suspended work; invalid after clear, deletion, recreation or reset. */
class WatchedItemsGeneration internal constructor(
    internal val profileId: Int,
    internal val owner: WatchedItemsOwner,
    internal val epoch: Long
) {
    /** Nothing cleared, deleted, recreated or reset the list between the two captures. */
    fun sameAs(other: WatchedItemsGeneration): Boolean =
        profileId == other.profileId && owner === other.owner && epoch == other.epoch
}
