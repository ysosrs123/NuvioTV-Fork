package com.nuvio.tv.core.tracking

import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.LibraryListTab
import com.nuvio.tv.domain.model.ListMembershipChanges
import com.nuvio.tv.domain.model.ListMembershipSnapshot
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

fun interface LibraryMembershipLookup {
    fun contains(itemId: String, itemType: String): Boolean
}

fun libraryMembershipLookupOf(entries: List<LibraryEntry>): LibraryMembershipLookup {
    val keys = entries.mapTo(HashSet()) { entry -> entry.type.lowercase() to entry.id }
    return LibraryMembershipLookup { itemId, itemType -> (itemType.lowercase() to itemId) in keys }
}

interface TrackingLibraryProvider {
    val listManager: TrackingListManager? get() = null
    val listSorter: TrackingLibrarySorter? get() = null
    val providerId: TrackingProviderId
    val isAuthenticated: Flow<Boolean>
    val isRefreshing: Flow<Boolean>
    val items: Flow<List<LibraryEntry>>
    val tabs: Flow<List<LibraryListTab>>

    fun recognizesListKey(key: String): Boolean
    /** Whether being in this list shows the title as in the library; read-only lists the toggle cannot change do not. */
    fun countsAsInLibrary(listKey: String): Boolean = true
    fun observeMembership(itemId: String, itemType: String): Flow<Set<String>>
    fun observeMembershipLookup(): Flow<LibraryMembershipLookup> = items.map { entries ->
        libraryMembershipLookupOf(entries.filter { entry -> entry.listKeys.isEmpty() || entry.listKeys.any(::countsAsInLibrary) })
    }
    fun toggledDefaultMembership(currentMembership: Map<String, Boolean>): Map<String, Boolean>
    suspend fun getMembershipSnapshot(item: LibraryEntryInput): ListMembershipSnapshot
    /** Membership for the one-press library toggle; may use the cached library without refreshing it first. */
    suspend fun getDefaultMembershipSnapshot(item: LibraryEntryInput): ListMembershipSnapshot = getMembershipSnapshot(item)
    suspend fun membershipRemovalConfirmation(
        item: LibraryEntryInput,
        changes: ListMembershipChanges
    ): TrackingMembershipRemovalConfirmation? = null
    suspend fun applyMembershipChanges(
        item: LibraryEntryInput,
        changes: ListMembershipChanges,
        destructiveRemovalConfirmed: Boolean = false
    )
    suspend fun refresh(intent: TrackingRefreshIntent)

    /** Library entries already cached for [profileId], without asking the tracker. Null when none are held. */
    suspend fun cachedItems(profileId: Int): List<LibraryEntry>? = null
}

@Singleton
class TrackingLibraryProviderRegistry @Inject constructor(
    providers: Set<@JvmSuppressWildcards TrackingLibraryProvider>
) {
    private val providersById = providers.associateBy(TrackingLibraryProvider::providerId)

    init {
        require(providersById.size == providers.size)
    }

    fun providers(): List<TrackingLibraryProvider> =
        providersById.values.sortedBy { it.providerId.ordinal }

    fun provider(id: TrackingProviderId): TrackingLibraryProvider? = providersById[id]
}
