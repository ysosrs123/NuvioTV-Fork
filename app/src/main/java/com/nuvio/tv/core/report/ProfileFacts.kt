package com.nuvio.tv.core.report

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.simkl.SimklStoredAuthMetadata
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * Which profiles exist and which trackers each one is signed in to, so a report can tell one profile's lists showing
 * on another apart from two profiles signed in to the same account. Never a name, a token or an account id.
 */
@Singleton
class ProfileFacts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val trakt: TraktAuthDataStore
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> = withContext(Dispatchers.IO) {
        runCatching {
            val profiles = profileManager.profiles.value
            val activeId = profileManager.activeProfileId.value
            val simkl = context.getSharedPreferences(SIMKL_PREFS, Context.MODE_PRIVATE)
            val limits = context.getSharedPreferences(RATING_LIMIT_PREFS, Context.MODE_PRIVATE)
            val signIns = profiles.sortedBy { it.id }.map { profile ->
                val simklSigned = !simkl.getString("access_token.p${profile.id}", null).isNullOrBlank()
                val simklAccount = if (!simklSigned) null else simkl.getString("metadata.p${profile.id}", null)
                    ?.let { runCatching { json.decodeFromString<SimklStoredAuthMetadata>(it) }.getOrNull() }
                    ?.let { it.accountId?.toString() ?: it.username }
                val traktState = if (hasTraktStore(profile.id)) runCatching { trakt.getCurrentState(profile.id) }.getOrNull() else null
                val traktSigned = traktState?.isAuthenticated == true
                ProfileSignIns(
                    id = profile.id,
                    simkl = simklSigned,
                    simklAccount = simklAccount?.let { ProfileFactsText.accountKey("simkl", it) },
                    trakt = traktSigned,
                    traktRefused = traktSigned && traktState?.appRefused == true,
                    traktAccount = if (!traktSigned) null else
                        (traktState?.userSlug ?: traktState?.username)?.let { ProfileFactsText.accountKey("trakt", it) },
                    limit = com.nuvio.tv.core.ratinglimit.RatingLimit.fromCode(limits.getString("p${profile.id}", null))?.code
                )
            }
            val usesMain = profiles.firstOrNull { it.id == activeId }?.usesPrimaryAddons == true
            mapOf("Profiles" to ProfileFactsText.profilesText(activeId, usesMain, signIns))
        }.getOrDefault(emptyMap())
    }

    private fun hasTraktStore(profileId: Int): Boolean {
        val name = if (profileId == 1) TRAKT_FEATURE else "${TRAKT_FEATURE}_p$profileId"
        return File(context.filesDir, "datastore/$name.preferences_pb").length() > 0L
    }

    companion object {
        private const val SIMKL_PREFS = "nuvio_simkl_auth"
        private const val RATING_LIMIT_PREFS = "arc_rating_limit"
        private const val TRAKT_FEATURE = "trakt_auth_store"
        private val json = Json { ignoreUnknownKeys = true }
    }
}

internal data class ProfileSignIns(
    val id: Int,
    val simkl: Boolean,
    val simklAccount: String?,
    val trakt: Boolean,
    val traktAccount: String?,
    val limit: String? = null,
    val traktRefused: Boolean = false
)

internal object ProfileFactsText {
    /** A short one-way key, compared only inside one report and never written out. */
    internal fun accountKey(service: String, raw: String): String =
        MessageDigest.getInstance("SHA-256").digest("$service:$raw".toByteArray()).take(8)
            .joinToString("") { "%02x".format(it) }

    internal fun profilesText(activeId: Int, activeUsesMainAddons: Boolean, profiles: List<ProfileSignIns>): String {
        val active = if (activeId == 1) "active 1 (main)" else
            "active $activeId (not main), uses main add-ons ${if (activeUsesMainAddons) "yes" else "no"}"
        val parts = mutableListOf("${profiles.size}, $active")
        profiles.mapNotNull { p -> p.limit?.let { "p${p.id} $it" } }.takeIf { it.isNotEmpty() }
            ?.let { parts += "rating limit ${it.joinToString(" ")}" }
        parts += tracker("Simkl", profiles) { it.simkl }
        parts += tracker("Trakt", profiles, { it.traktRefused }) { it.trakt }
        val simkl = sharing(profiles.filter { it.simkl }.map { it.simklAccount })
        val trakt = sharing(profiles.filter { it.trakt }.map { it.traktAccount })
        val shared = listOfNotNull("Simkl".takeIf { simkl == true }, "Trakt".takeIf { trakt == true })
        parts += when {
            shared.isNotEmpty() -> "shared account yes (${shared.joinToString(", ")})"
            simkl == null || trakt == null -> "shared account unknown"
            else -> "shared account no"
        }
        return parts.joinToString("; ")
    }

    private fun tracker(
        name: String,
        profiles: List<ProfileSignIns>,
        refused: (ProfileSignIns) -> Boolean = { false },
        signed: (ProfileSignIns) -> Boolean
    ): String =
        if (profiles.none(signed)) "$name none"
        else "$name " + profiles.joinToString(" ") { "p${it.id} ${if (refused(it)) "refused" else if (signed(it)) "yes" else "no"}" }

    /** True when two signed-in profiles hold one account, false when all differ, null when it can't be told. */
    private fun sharing(accounts: List<String?>): Boolean? {
        if (accounts.size < 2) return false
        val known = accounts.filterNotNull()
        if (known.size != known.toSet().size) return true
        return if (known.size == accounts.size) false else null
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileFactsModule {
    @Binds
    @IntoSet
    abstract fun profiles(facts: ProfileFacts): ReportFactsProvider
}
