package com.nuvio.tv.data.local

import android.util.Log
import androidx.datastore.core.DataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import java.io.IOException

internal fun Throwable.isDiskFull(): Boolean =
    generateSequence(this) { it.cause }.take(8).any {
        val message = it.message ?: return@any false
        "ENOSPC" in message || "EDQUOT" in message
    }

/** The save did not happen. A cancellation, so the caller's next steps do not run and a bare launch ends quietly. */
internal class StorageFullException(store: String, cause: Throwable) :
    CancellationException("Storage full, $store not saved") {
    init {
        initCause(cause)
    }
}

/** A write that fails because storage is full stops its caller the way a retired profile store does. */
internal class DiskFullSafeDataStore<T>(
    private val delegate: DataStore<T>,
    private val name: String
) : DataStore<T> {
    override val data: Flow<T> get() = delegate.data

    override suspend fun updateData(transform: suspend (t: T) -> T): T = try {
        delegate.updateData(transform)
    } catch (error: IOException) {
        if (!error.isDiskFull()) throw error
        Log.w("ProfileDataStoreFactory", "Storage full, $name not saved")
        throw StorageFullException(name, error)
    }
}
