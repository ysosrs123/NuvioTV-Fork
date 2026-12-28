package com.nuvio.tv.core.usenet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Whether built-in Usenet exists for the viewer: a build that carries the engine, on a box with
 * enough memory to run it beside the player. Everything that shows, searches or starts it asks here.
 */
object BuiltInUsenet {
    /** A 1 GB box reports about 0.9 GB in total and a 1.5 GB box about 1.4 GB: the limit sits between them. */
    const val MIN_TOTAL_MEMORY_BYTES = 1_200L * 1024 * 1024

    /** [totalBytes] of zero or less means the size is not known: the build alone decides then. */
    internal fun offered(inBuild: Boolean, totalBytes: Long): Boolean =
        inBuild && (totalBytes <= 0L || totalBytes >= MIN_TOTAL_MEMORY_BYTES)

    /** The MemTotal line of /proc/meminfo, which is also what Android reports as a device's total memory. */
    internal fun totalMemoryBytes(meminfo: Sequence<String>): Long =
        meminfo.firstOrNull { it.startsWith("MemTotal:") }
            ?.removePrefix("MemTotal:")?.trim()?.substringBefore(' ')?.toLongOrNull()?.times(1024) ?: 0L

    /** Read once per process and without a Context, so every caller gets the same answer. */
    val available: Boolean by lazy {
        BuildConfig.BUILT_IN_USENET && offered(true, runCatching {
            File("/proc/meminfo").useLines { totalMemoryBytes(it) }
        }.getOrDefault(0L))
    }
}

/** Profile-local credentials. Keystore ciphertext is never part of profile/cloud sync. */
@Singleton
class UsenetSourceSettings @Inject constructor(
    @ApplicationContext context: Context,
    private val profiles: Lazy<ProfileManager>
) : ProfileScopedCredentialStore {
    private val preferences by lazy { context.getSharedPreferences("usenet_sources", Context.MODE_PRIVATE) }
    /** Told every provider list read or saved, so a provider's statistics follow it through edits. */
    private val stats by lazy { UsenetSourceStats.get(context) }
    private val revision = MutableStateFlow(0)
    private val failures = MutableStateFlow(0)
    /** Increments when a change could not be written to storage and was taken back. */
    val saveFailures: StateFlow<Int> = failures.asStateFlow()
    private val writer by lazy {
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "usenet-sources").apply { isDaemon = true } }
    }
    private val json = Json { ignoreUnknownKeys = true }
    val snapshots get() = combine(profiles.get().activeProfileId, revision) { id, _ -> id to runCatching { read(id) } }

    // Decrypting takes a keystore round trip, and screens read the sources on the main thread:
    // each profile is decrypted once, and every later read is this copy. Guarded by this.
    private val decrypted = HashMap<Int, UsenetSourceConfiguration>()

    /** False in a build without the engine: nothing is read, saved or searched. */
    val available: Boolean get() = BuiltInUsenet.available

    @Synchronized
    fun read(profileId: Int = profiles.get().activeProfileId.value): UsenetSourceConfiguration {
        if (!available) return UsenetSourceConfiguration()
        decrypted[profileId]?.let { return it }
        val encrypted = preferences.getString("profile_$profileId", null) ?: return UsenetSourceConfiguration()
        // Do not silently overwrite credentials if the device keystore becomes unavailable.
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        // Without its key, or with another one, the saved copy can never be read again: the sources
        // start empty and can be entered again. A keystore that only fails for now still throws.
        val key = storedKey() ?: return unreadable(profileId)
        val text = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD("profile_$profileId".toByteArray())
            cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            return unreadable(profileId)
        } catch (_: KeyPermanentlyInvalidatedException) {
            return unreadable(profileId)
        }
        return json.decodeFromString<UsenetSourceConfiguration>(text).also {
            decrypted[profileId] = it
            stats.knowProviders(it.providers)
        }
    }

    private fun unreadable(profileId: Int): UsenetSourceConfiguration {
        runCatching { Log.w("UsenetSources", "saved sources of profile $profileId cannot be decrypted") }
        lost += profileId
        return UsenetSourceConfiguration().also { decrypted[profileId] = it }
    }

    // Guarded by this.
    private val lost = HashSet<Int>()

    /** True while a profile's saved sources could not be decrypted and nothing was saved in their place. */
    @Synchronized
    fun isUnreadable(profileId: Int): Boolean = profileId in lost

    /**
     * Takes effect at once for every reader; the keystore round trip and the write to storage follow
     * on one thread, in the order of the calls, so a screen never waits for them.
     */
    @Synchronized
    fun update(value: UsenetSourceConfiguration, profileId: Int = profiles.get().activeProfileId.value) {
        if (!available) return
        value.validate()
        decrypted[profileId] = value
        lost -= profileId
        stats.knowProviders(value.providers)
        revision.update { it + 1 }
        writer.execute { write(value, profileId) }
    }

    /**
     * Toggles the native usenet source from a stream-source list. The nzbIndex variant is accepted
     * for call-site compatibility but ignored: that integration was not ported.
     */
    @Synchronized
    internal fun setEnabled(enabled: Boolean, nzbIndex: Boolean = false) {
        if (nzbIndex || !available) return
        val id = profiles.get().activeProfileId.value
        val current = read(id)
        val next = current.copy(enabled = enabled)
        if (next != current && (!enabled || current.firstUseAccepted)) {
            update(next, id)
        }
    }

    private fun write(value: UsenetSourceConfiguration, profileId: Int) {
        val saved = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD("profile_$profileId".toByteArray())
            val bytes = cipher.iv + cipher.doFinal(json.encodeToString(value).toByteArray())
            check(preferences.edit().putString("profile_$profileId", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()) {
                "Could not save Usenet sources"
            }
        }.isSuccess
        if (saved) return
        // What storage holds is the truth again: readers go back to it and the screen says so.
        synchronized(this) { if (decrypted[profileId] === value) decrypted.remove(profileId) }
        failures.update { it + 1 }
        revision.update { it + 1 }
    }

    /** Waits until every change made so far has reached storage. */
    internal fun awaitWrites() {
        writer.submit(Runnable { }).get()
    }

    override fun removeProfile(profileId: Int) {
        if (!available) return
        // Dropped first: a failed write must not leave removed credentials readable.
        synchronized(this) { decrypted.remove(profileId); lost.remove(profileId) }
        // After any save still queued, which would otherwise write the profile back.
        check(writer.submit<Boolean> { preferences.edit().remove("profile_$profileId").commit() }.get())
        revision.update { it + 1 }
    }

    override fun clearAllProfiles() {
        if (!available) return
        synchronized(this) { decrypted.clear(); lost.clear() }
        check(writer.submit<Boolean> { preferences.edit().clear().commit() }.get())
        revision.update { it + 1 }
    }

    private fun storedKey(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun key(): SecretKey = storedKey()
        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()

    private companion object { const val KEY_ALIAS = "nuvio_usenet_sources_v1" }
}
