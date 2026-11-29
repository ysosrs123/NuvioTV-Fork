package com.nuvio.tv.data.wetrakr

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.StorageFullException
import com.nuvio.tv.data.local.TRACKER_HISTORY_FILE_SUFFIX
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

internal val weTrakrSnapshotJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * The saved history as files, written and read as a stream so a large history is never held as one text.
 * A file belongs to a store ([name]) and carries the id the store points at.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class WeTrakrSnapshotFiles(private val folder: File, private val json: Json = weTrakrSnapshotJson) {
    fun write(name: String, id: String, snapshot: WeTrakrSnapshot) {
        folder.mkdirs()
        val target = file(name, id)
        val part = File(folder, target.name + PART_SUFFIX)
        try {
            FileOutputStream(part).use { output ->
                val buffered = output.buffered(BUFFER_BYTES)
                json.encodeToStream(WeTrakrSnapshot.serializer(), snapshot, buffered)
                buffered.flush()
                output.fd.sync()
            }
            if (!part.renameTo(target)) throw java.io.IOException("WeTrakr history not saved")
        } finally {
            part.delete()
        }
    }

    /** Null when there is no file or its content is damaged. A file that cannot be read right now throws. */
    fun read(name: String, id: String): WeTrakrSnapshot? {
        val source = file(name, id)
        if (!source.isFile) return null
        return try {
            source.inputStream().buffered(BUFFER_BYTES).use { json.decodeFromStream(WeTrakrSnapshot.serializer(), it) }
        } catch (error: SerializationException) {
            null
        } catch (error: OutOfMemoryError) {
            throw IOException("WeTrakr history too large to read")
        }
    }

    fun delete(name: String, id: String) {
        file(name, id).delete()
    }

    fun deleteExcept(name: String, keepId: String?) {
        val keep = keepId?.let { file(name, it).name }
        folder.listFiles()?.forEach { candidate ->
            val base = candidate.name.removeSuffix(PART_SUFFIX)
            if (base.startsWith("$name.") && base.endsWith(SUFFIX) && base != keep) candidate.delete()
        }
    }

    private fun file(name: String, id: String) = File(folder, "$name.$id$SUFFIX")

    private companion object {
        const val SUFFIX = TRACKER_HISTORY_FILE_SUFFIX
        const val PART_SUFFIX = ".part"
        const val BUFFER_BYTES = 64 * 1024
    }
}

/**
 * Where the history lives: the settings store names the current file. A save writes a new file, then points the
 * store at it, then removes the older files, so the file the store names is always complete.
 */
internal class WeTrakrSnapshotStore(
    private val files: WeTrakrSnapshotFiles,
    private val store: (profileId: Int) -> DataStore<Preferences>,
    private val isProfileDeleted: (profileId: Int) -> Boolean = { false }
) {
    private val mutex = Mutex()

    suspend fun load(profileId: Int): WeTrakrSnapshot? = mutex.withLock {
        val preferences = store(profileId).data.first()
        val fileId = preferences[SNAPSHOT_FILE]
        if (fileId != null) return@withLock files.read(storeName(profileId), fileId)
        val earlier = preferences[SNAPSHOT]
            ?.let { runCatching { weTrakrSnapshotJson.decodeFromString(WeTrakrSnapshot.serializer(), it) }.getOrNull() }
            ?: return@withLock null
        try {
            write(profileId, earlier) {}
        } catch (error: StorageFullException) {
            runCatching { Log.w(TAG, "history stays in the settings store: storage full") }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runCatching { Log.w(TAG, "history stays in the settings store: ${error.javaClass.simpleName}") }
        }
        earlier
    }

    suspend fun save(profileId: Int, snapshot: WeTrakrSnapshot, checkScope: () -> Unit) {
        mutex.withLock { write(profileId, snapshot, checkScope) }
    }

    suspend fun remove(profileId: Int, checkScope: () -> Unit) {
        mutex.withLock {
            store(profileId).edit { preferences ->
                checkScope()
                preferences.remove(SNAPSHOT)
                preferences.remove(SNAPSHOT_FILE)
            }
            files.deleteExcept(storeName(profileId), null)
        }
    }

    // A file whose pointer was not saved is left alone here: a cancelled edit may still land. The next save
    // that completes removes it. A full disk is different: that edit failed for good, and the file only takes room.
    private suspend fun write(profileId: Int, snapshot: WeTrakrSnapshot, checkScope: () -> Unit) {
        checkScope()
        if (isProfileDeleted(profileId)) throw WeTrakrAccountChangedException("WeTrakr profile removed")
        val name = storeName(profileId)
        val fileId = UUID.randomUUID().toString()
        files.write(name, fileId, snapshot)
        try {
            store(profileId).edit { preferences ->
                checkScope()
                if (isProfileDeleted(profileId)) throw WeTrakrAccountChangedException("WeTrakr profile removed")
                preferences[SNAPSHOT_FILE] = fileId
                preferences.remove(SNAPSHOT)
            }
        } catch (error: StorageFullException) {
            files.delete(name, fileId)
            throw error
        }
        files.deleteExcept(name, fileId)
    }

    internal companion object {
        const val FEATURE = "wetrakr_sync"
        val SNAPSHOT = stringPreferencesKey("snapshot")
        val SNAPSHOT_FILE = stringPreferencesKey("snapshot_file")
        private const val TAG = "WeTrakrSync"

        fun storeName(profileId: Int) = if (profileId == 1) FEATURE else "${FEATURE}_p$profileId"
    }
}
