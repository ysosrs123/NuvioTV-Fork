package com.nuvio.tv.core.torrent

import android.system.ErrnoException
import android.system.Os
import com.nuvio.engine.NuvioEngineConfig
import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import java.io.File

internal fun buildTorrentEngineConfig(
    stateDirectory: File,
    cacheDirectory: File,
    uploadEnabled: Boolean,
    torrentProfile: TorrentProfile,
    cacheSize: TorrentCacheSize,
    memoryStorageCapacityBytes: Long,
    diskCacheCapacityBytes: Long = cacheSize.bytes
): NuvioEngineConfig = NuvioEngineConfig(
    dataDirectory = stateDirectory,
    cacheDirectory = cacheDirectory,
    diskCacheCapacityBytes = diskCacheCapacityBytes,
    storageMode = if (cacheSize == TorrentCacheSize.MEMORY_ONLY) {
        NuvioStorageMode.Memory
    } else {
        NuvioStorageMode.Disk
    },
    memoryStorageCapacityBytes = memoryStorageCapacityBytes,
    torrentProfile = when (torrentProfile) {
        TorrentProfile.SOFT -> NuvioTorrentProfile.Soft
        TorrentProfile.BALANCED -> NuvioTorrentProfile.Balanced
        TorrentProfile.FAST -> NuvioTorrentProfile.Fast
    },
    uploadMode = if (uploadEnabled) {
        NuvioUploadMode.Unlimited
    } else {
        NuvioUploadMode.Disabled
    },
    streamInactivityTimeoutMilliseconds = 0
)

private const val MiB = 1024L * 1024L
internal const val MinTorrentMemoryStorageBytes = 128L * MiB
internal const val MaxTorrentMemoryStorageBytes = 512L * MiB

/**
 * Memory-only storage holds its pieces beside the film, outside Arc's memory referee: 1.5 GB boxes and up that Android
 * does not call low on memory. Under 2.5 GB it holds the smallest amount; there the disk path can cost more, as the
 * engine's own writes and reads run beside the film.
 */
internal fun torrentMemoryOnlyAllowed(totalMemoryBytes: Long, lowRamDevice: Boolean): Boolean =
    !lowRamDevice && totalMemoryBytes >= MemoryOnlyMinTotalBytes

@Volatile
private var memoryOnlyAllowedOnThisBox: Boolean? = null

/** Read once per process: total memory does not change, and settings ask on every recomposition. */
internal fun torrentMemoryOnlyAllowed(context: android.content.Context): Boolean = memoryOnlyAllowedOnThisBox ?: run {
    val manager = context.getSystemService(android.app.ActivityManager::class.java)
    val info = manager?.let { android.app.ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
    val allowed = manager != null && info != null && torrentMemoryOnlyAllowed(info.totalMem, manager.isLowRamDevice)
    memoryOnlyAllowedOnThisBox = allowed
    allowed
}

/** A smaller box keeps the disk path; NONE is the closest to memory-only that writes nothing lasting. */
internal fun TorrentCacheSize.forBox(memoryOnlyAllowed: Boolean): TorrentCacheSize =
    if (this == TorrentCacheSize.MEMORY_ONLY && !memoryOnlyAllowed) TorrentCacheSize.NONE else this

private const val MemoryOnlyMinTotalBytes = 1_536L * MiB
private const val FullMemoryStorageMinTotalBytes = 2_560L * MiB

internal fun torrentMemoryStorageCapacityBytes(totalMemoryBytes: Long, lowRamDevice: Boolean): Long =
    if (lowRamDevice || totalMemoryBytes < FullMemoryStorageMinTotalBytes) {
        MinTorrentMemoryStorageBytes
    } else {
        (totalMemoryBytes / 8).coerceIn(MinTorrentMemoryStorageBytes, MaxTorrentMemoryStorageBytes)
    }

internal fun measureTorrentPayloadBytes(
    cacheDirectory: File,
    storedBytes: (File) -> Long = ::allocatedFileBytes
): Long = File(cacheDirectory, "payload")
    .walkTopDown()
    .filter { it.isFile }
    .sumOf(storedBytes)

private fun allocatedFileBytes(file: File): Long = try {
    val stat = Os.lstat(file.path)
    minOf(stat.st_size, stat.st_blocks * 512L)
} catch (_: ErrnoException) {
    0L
}

internal fun migrateNestedPayloadDirectory(cacheDirectory: File) {
    val payloadDirectory = File(cacheDirectory, "payload")
    val nestedDirectory = File(payloadDirectory, "payload")
    val entries = nestedDirectory.listFiles() ?: return
    entries.forEach { entry ->
        val target = File(payloadDirectory, entry.name)
        if (target.exists() || !entry.renameTo(target)) {
            entry.deleteRecursively()
        }
    }
    nestedDirectory.deleteRecursively()
}

internal const val TorrentCacheFreeReserveBytes = 1024L * MiB

/** True when the setting already fits with the reserve to spare, so the cache's own size need not be measured. */
internal fun torrentCacheSettingFits(settingBytes: Long, usableBytes: Long): Boolean =
    settingBytes <= 0L || usableBytes < 0L || usableBytes >= settingBytes + TorrentCacheFreeReserveBytes

/**
 * The disk cache stays [TorrentCacheFreeReserveBytes] short of filling the storage, counting what it already
 * holds as its own. An unreadable free-space figure keeps the setting.
 */
internal fun torrentDiskCacheBytes(settingBytes: Long, usableBytes: Long, heldBytes: Long): Long {
    if (torrentCacheSettingFits(settingBytes, usableBytes)) return settingBytes
    val room = usableBytes + heldBytes.coerceAtLeast(0L) - TorrentCacheFreeReserveBytes
    return minOf(settingBytes, room.coerceAtLeast(0L))
}

/**
 * Messages of a cache file the engine could not find or read (Fire OS can empty the folder under it), or of a
 * torrent the engine refused as busy. Both clear with a fresh engine.
 */
internal fun isTorrentFileErrorMessage(message: String?): Boolean {
    val text = message?.lowercase() ?: return false
    return torrentFileErrors.any { it in text } || isTorrentBusyMessage(message)
}

/**
 * The engine's "Try again" (EAGAIN, worded by the box's C library). Seen when the next episode of a season pack
 * starts right after the previous one: the torrent stays refused until it is added to a fresh engine.
 */
internal fun isTorrentBusyMessage(message: String?): Boolean {
    val text = message?.trim()?.lowercase() ?: return false
    return text == "try again" || text.startsWith("try again (") || "resource temporarily unavailable" in text
}

private val torrentFileErrors = listOf(
    "no such file or directory",
    "file too short",
    "mismatching file size",
    "input/output error"
)

/**
 * Why the running engine must be started again before the next start, or null: its cache folder is gone, or a
 * file error came since it started (the folder can be emptied and left). A fresh engine clears the error, so a
 * file error that comes back moves the player on instead of looping.
 */
internal fun engineRestartReason(cacheFolderThere: Boolean, fileErrorSinceStart: Boolean): String? = when {
    !cacheFolderThere -> "cache folder missing"
    fileErrorSinceStart -> "file error"
    else -> null
}

internal const val TorrentStartRoomBytes = 64L * 1024L * 1024L
internal const val TorrentNoRoomMessage = "No space left on device"

/** What the engine could give back from its cache: everything but the pieces it protects for live and warm torrents. */
internal fun freeableCacheBytes(usedBytes: Long, protectedBytes: Long): Long =
    (usedBytes.coerceAtLeast(0L) - protectedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)

/** Null until the engine has reported its cache at least once. */
internal fun startRoomFreeableCacheBytes(statsReported: Boolean, usedBytes: Long, protectedBytes: Long): Long? =
    if (statsReported) freeableCacheBytes(usedBytes, protectedBytes) else null

/**
 * False only when the storage cannot take the first part of the file even if the engine gave up
 * everything it is free to evict. An unknown size, an unreadable free-space figure or a cache figure
 * the engine has not reported yet never blocks a start.
 */
internal fun torrentStartHasRoom(fileBytes: Long, usableBytes: Long, freeableCacheBytes: Long?): Boolean {
    if (fileBytes <= 0L || usableBytes < 0L || freeableCacheBytes == null) return true
    val room = usableBytes + freeableCacheBytes.coerceAtLeast(0L)
    return room >= minOf(fileBytes, TorrentStartRoomBytes)
}

internal fun unexpectedStreamStopError(
    requestId: Long,
    eventStreamId: String?,
    currentStreamId: String?,
    message: String?,
    fallbackMessage: String
): TorrentState.Error? {
    if (requestId != 0L || currentStreamId == null || eventStreamId != currentStreamId) {
        return null
    }
    return TorrentState.Error(message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage)
}

internal fun unexpectedTorrentError(
    eventTorrentId: String?,
    currentTorrentId: String?,
    message: String?,
    fallbackMessage: String
): TorrentState.Error? {
    if (eventTorrentId == null ||
        currentTorrentId == null ||
        eventTorrentId != currentTorrentId
    ) {
        return null
    }
    return TorrentState.Error(message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage)
}
