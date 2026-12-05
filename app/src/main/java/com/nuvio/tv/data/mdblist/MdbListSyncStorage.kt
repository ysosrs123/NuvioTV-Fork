package com.nuvio.tv.data.mdblist

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

interface MdbListSyncStorage {
    suspend fun load(profileId: Int): String?
    suspend fun save(profileId: Int, payload: String, checkScope: () -> Unit)

    /** The saved history handed to [decode] as a stream; null when none is saved or [decode] gives null. */
    suspend fun <T : Any> loadStream(profileId: Int, decode: (InputStream) -> T?): T? =
        load(profileId)?.let { decode(it.byteInputStream()) }

    /** Saves the history [encode] writes, without the whole text built first where the storage allows. */
    suspend fun saveStream(profileId: Int, checkScope: () -> Unit, encode: (OutputStream) -> Unit) {
        val text = ByteArrayOutputStream().also(encode).toString(Charsets.UTF_8.name())
        save(profileId, text, checkScope)
    }

    suspend fun remove(profileId: Int, checkScope: () -> Unit)
    suspend fun loadPlayback(profileId: Int): String? = null
    suspend fun savePlayback(profileId: Int, payload: String, checkScope: () -> Unit) {}
    suspend fun clearPlayback(profileId: Int, checkScope: () -> Unit) {}
}

@Singleton
class AndroidMdbListSyncStorage internal constructor(
    private val factory: ProfileDataStoreFactory,
    folder: File
) : MdbListSyncStorage {
    @Inject
    constructor(factory: ProfileDataStoreFactory, @ApplicationContext context: Context) :
        this(factory, File(context.filesDir, "datastore"))

    private val snapshots = MdbListSnapshotStore(
        folder = folder,
        store = { factory.get(it, FEATURE) },
        isProfileDeleted = factory::isProfileDeleted
    )

    override suspend fun load(profileId: Int): String? = loadStream(profileId) { it.reader().readText() }

    override suspend fun save(profileId: Int, payload: String, checkScope: () -> Unit) =
        saveStream(profileId, checkScope) { output -> output.writer().also { it.write(payload) }.flush() }

    override suspend fun <T : Any> loadStream(profileId: Int, decode: (InputStream) -> T?): T? =
        snapshots.load(profileId, decode)

    override suspend fun saveStream(profileId: Int, checkScope: () -> Unit, encode: (OutputStream) -> Unit) {
        snapshots.save(profileId, checkScope, encode)
        clearPlaybackBestEffort(profileId, checkScope)
    }

    override suspend fun remove(profileId: Int, checkScope: () -> Unit) {
        snapshots.remove(profileId, checkScope)
        clearPlaybackBestEffort(profileId, checkScope)
    }

    override suspend fun loadPlayback(profileId: Int): String? {
        val current = factory.get(profileId, PLAYBACK_FEATURE).data.first()[PLAYBACK]
        if (current != null) return current.ifEmpty { null }
        return factory.get(profileId, FEATURE).data.first()[PLAYBACK]
    }

    override suspend fun savePlayback(profileId: Int, payload: String, checkScope: () -> Unit) {
        factory.get(profileId, PLAYBACK_FEATURE).edit { preferences ->
            checkScope()
            if (factory.isProfileDeleted(profileId)) throw CancellationException("MDBList profile removed")
            preferences[PLAYBACK] = payload
        }
    }

    override suspend fun clearPlayback(profileId: Int, checkScope: () -> Unit) {
        factory.get(profileId, PLAYBACK_FEATURE).edit { preferences ->
            checkScope()
            preferences[PLAYBACK] = ""
        }
    }

    private suspend fun clearPlaybackBestEffort(profileId: Int, checkScope: () -> Unit) {
        try {
            clearPlayback(profileId, checkScope)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The new snapshot revision already makes the old playback override unusable.
        }
    }

    private companion object {
        const val FEATURE = MdbListSnapshotStore.FEATURE
        const val PLAYBACK_FEATURE = "mdblist_playback"
        val PLAYBACK = MdbListSnapshotStore.PLAYBACK
    }
}
