package com.nuvio.tv.data.mdblist

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.StorageFullException
import com.nuvio.tv.data.local.TRACKER_HISTORY_FILE_SUFFIX
import com.nuvio.tv.data.local.isDiskFull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The MDBList history as a file beside its settings store, written and read as a stream, so the whole text is never
 * held in memory. The store names the current file; a save writes a new file, points the store at it, then removes
 * the older ones, so the file the store names is always complete. A history saved in the store itself moves to a
 * file on its first load.
 */
internal class MdbListSnapshotStore(
    private val folder: File,
    private val store: (profileId: Int) -> DataStore<Preferences>,
    private val isProfileDeleted: (profileId: Int) -> Boolean = { false }
) {
    private val mutex = Mutex()

    /**
     * [decode] gets the saved history as a stream and returns null for damaged content. A history in the old place
     * wins over the file: only an older version of the app writes it there after the move, so it is the newer one.
     */
    suspend fun <T : Any> load(profileId: Int, decode: (InputStream) -> T?): T? = mutex.withLock {
        val preferences = store(profileId).data.first()
        val fileId = preferences[SNAPSHOT_FILE]
        val earlier = preferences[SNAPSHOT]
        val decoded = earlier?.let {
            try {
                decode(it.byteInputStream())
            } catch (error: OutOfMemoryError) {
                null
            }
        }
        if (earlier == null || decoded == null) {
            return@withLock fileId?.let { read(file(storeName(profileId), it), decode) }
        }
        try {
            write(profileId, {}, dropPlayback = false) { output -> output.writer().also { it.write(earlier) }.flush() }
        } catch (error: StorageFullException) {
            runCatching { Log.w(TAG, "history stays in the settings store: storage full") }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runCatching { Log.w(TAG, "history stays in the settings store: ${error.javaClass.simpleName}") }
        }
        decoded
    }

    suspend fun save(profileId: Int, checkScope: () -> Unit, encode: (OutputStream) -> Unit) {
        mutex.withLock { write(profileId, checkScope, dropPlayback = true, encode) }
    }

    suspend fun remove(profileId: Int, checkScope: () -> Unit) {
        mutex.withLock {
            store(profileId).edit { preferences ->
                checkScope()
                preferences.remove(SNAPSHOT)
                preferences.remove(SNAPSHOT_FILE)
                preferences.remove(PLAYBACK)
            }
            deleteExcept(storeName(profileId), null)
        }
    }

    // A file whose pointer was not saved is left alone after a cancellation: that edit may still land. The next save
    // that completes removes it. Any other failure means the edit did not happen, and the file only takes room.
    // The move keeps a playback override saved beside the old history: it still belongs to the same history.
    private suspend fun write(
        profileId: Int,
        checkScope: () -> Unit,
        dropPlayback: Boolean,
        encode: (OutputStream) -> Unit
    ) {
        checkScope()
        if (isProfileDeleted(profileId)) throw CancellationException("MDBList profile removed")
        val name = storeName(profileId)
        val fileId = UUID.randomUUID().toString()
        writeFile(file(name, fileId), encode)
        try {
            store(profileId).edit { preferences ->
                checkScope()
                if (isProfileDeleted(profileId)) throw CancellationException("MDBList profile removed")
                preferences[SNAPSHOT_FILE] = fileId
                preferences.remove(SNAPSHOT)
                if (dropPlayback) preferences.remove(PLAYBACK)
            }
        } catch (error: StorageFullException) {
            file(name, fileId).delete()
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            file(name, fileId).delete()
            throw error
        }
        deleteExcept(name, fileId)
    }

    private fun writeFile(target: File, encode: (OutputStream) -> Unit) {
        folder.mkdirs()
        val part = File(folder, target.name + PART_SUFFIX)
        try {
            FileOutputStream(part).use { output ->
                val buffered = output.buffered(BUFFER_BYTES)
                encode(buffered)
                buffered.flush()
                output.fd.sync()
            }
            if (!part.renameTo(target)) throw IOException("MDBList history not saved")
        } catch (error: IOException) {
            if (error.isDiskFull()) throw StorageFullException(FEATURE, error)
            throw error
        } finally {
            part.delete()
        }
    }

    // A file that cannot be read reads as none, so the next sync fetches the history again from MDBList.
    private fun <T : Any> read(source: File, decode: (InputStream) -> T?): T? {
        if (!source.isFile) return null
        return try {
            source.inputStream().buffered(BUFFER_BYTES).use(decode)
        } catch (error: OutOfMemoryError) {
            runCatching { Log.w(TAG, "history file too large to read, fetching it again") }
            null
        } catch (error: IOException) {
            runCatching { Log.w(TAG, "history file not readable, fetching it again: ${error.javaClass.simpleName}") }
            null
        }
    }

    private fun deleteExcept(name: String, keepId: String?) {
        val keep = keepId?.let { file(name, it).name }
        folder.listFiles()?.forEach { candidate ->
            val base = candidate.name.removeSuffix(PART_SUFFIX)
            if (base.startsWith("$name.") && base.endsWith(TRACKER_HISTORY_FILE_SUFFIX) && base != keep) candidate.delete()
        }
    }

    private fun file(name: String, id: String) = File(folder, "$name.$id$TRACKER_HISTORY_FILE_SUFFIX")

    internal companion object {
        const val FEATURE = "mdblist_sync"
        val SNAPSHOT = stringPreferencesKey("snapshot")
        val SNAPSHOT_FILE = stringPreferencesKey("snapshot_file")
        val PLAYBACK = stringPreferencesKey("playback")
        private const val PART_SUFFIX = ".part"
        private const val BUFFER_BYTES = 64 * 1024
        private const val TAG = "MdbListSync"

        fun storeName(profileId: Int) = if (profileId == 1) FEATURE else "${FEATURE}_p$profileId"
    }
}
