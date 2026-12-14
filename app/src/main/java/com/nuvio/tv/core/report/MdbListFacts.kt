package com.nuvio.tv.core.report

import com.nuvio.tv.data.mdblist.MdbListAuthState
import com.nuvio.tv.data.mdblist.MdbListAuthStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the active profile is signed in to MDBList, and the last time MDBList refused the sign-in. */
@Singleton
class MdbListFacts @Inject constructor(
    private val store: MdbListAuthStore
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> =
        mapOf("MDBList" to MdbListFactsText.text(store.state.value))
}

internal object MdbListFactsText {
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

    fun text(state: MdbListAuthState): String {
        val parts = mutableListOf("p${state.scope.profileId} signed in ${if (state.isAuthenticated) "yes" else "no"}")
        parts += state.lastSignOut?.let { signOut ->
            "last refused by MDBList ${time.format(Instant.ofEpochMilli(signOut.atEpochMs))} " +
                "(HTTP ${signOut.status}${signOut.code?.take(40)?.let { " $it" } ?: ""})"
        } ?: "no refusal by MDBList saved"
        state.disconnectedAtEpochMs?.let { parts += "disconnected in Arc ${time.format(Instant.ofEpochMilli(it))}" }
        return parts.joinToString("; ")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MdbListFactsModule {
    @Binds
    @IntoSet
    abstract fun mdbList(facts: MdbListFacts): ReportFactsProvider
}
