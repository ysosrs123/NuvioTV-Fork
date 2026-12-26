package com.nuvio.tv.core.sync

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.data.remote.supabase.SupabaseProviderCredential
import com.nuvio.tv.domain.model.DebridSettings
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val API_KEY_FIELD = "api_key"
private const val CLIENT_ID_FIELD = "client_id"

internal object ProviderCredentialIds {
    const val MDBLIST = "mdblist"
    const val ANIMESKIP = "animeskip"

    fun debrid(providerId: String): String = "debrid:$providerId"
}

internal data class ProviderCredentialValue(
    val provider: String,
    val field: String,
    val value: String
) {
    fun credentialJson() = buildJsonObject {
        put(field, value.trim())
    }
}

internal data class ProviderCredentialSnapshot(
    val profileId: Int,
    val values: List<ProviderCredentialValue>
) {
    init {
        require(values.map(ProviderCredentialValue::provider).distinct().size == values.size)
    }

    /** The services whose key differs from [other]. */
    fun changedSince(other: ProviderCredentialSnapshot): Set<String> {
        val before = other.values.associate { it.provider to it.value }
        return values.filter { before[it.provider] != it.value }.map { it.provider }.toSet()
    }

    /**
     * What to send for [changed]. An empty key overwrites the account's, so it only goes for a service named there, not
     * for a change that doesn't say what it was, such as a restored backup.
     */
    fun toSend(changed: Set<String>): ProviderCredentialSnapshot = copy(
        values = values.filter { key ->
            key.provider in changed || AccountPendingChanges.ANY_PART in changed && key.value.isNotBlank()
        }
    )

    fun mergeRemote(rows: List<SupabaseProviderCredential>): ProviderCredentialSnapshot {
        val remoteByProvider = rows.associateBy { it.provider.lowercase() }
        return copy(
            values = values.map { local ->
                val remote = remoteByProvider[local.provider] ?: return@map local
                val element = remote.credentialJson[local.field] as? JsonPrimitive
                    ?: error("Invalid credential payload for ${local.provider}")
                val value = element.contentOrNull
                    ?: error("Invalid credential value for ${local.provider}")
                local.copy(value = value.trim())
            }
        )
    }
}

internal fun shouldSeedProviderCredentials(
    snapshot: ProviderCredentialSnapshot,
    rows: List<SupabaseProviderCredential>
): Boolean {
    val remoteProviders = rows.mapTo(mutableSetOf()) { row -> row.provider.lowercase() }
    return snapshot.values.any { credential -> credential.provider.lowercase() !in remoteProviders }
}

/** The keys account sync carries. Real-Debrid and AllDebrid are left out: the server does not take them. */
internal fun localProviderCredentials(
    profileId: Int,
    debrid: DebridSettings,
    mdbListApiKey: String,
    animeSkipClientId: String
) = ProviderCredentialSnapshot(
    profileId = profileId,
    values = buildList {
        DebridProviders.syncedWithAccount().forEach { provider ->
            add(
                ProviderCredentialValue(
                    provider = ProviderCredentialIds.debrid(provider.id),
                    field = API_KEY_FIELD,
                    value = debrid.apiKeyFor(provider.id)
                )
            )
        }
        add(ProviderCredentialValue(ProviderCredentialIds.MDBLIST, API_KEY_FIELD, mdbListApiKey))
        add(ProviderCredentialValue(ProviderCredentialIds.ANIMESKIP, CLIENT_ID_FIELD, animeSkipClientId))
    }
)
