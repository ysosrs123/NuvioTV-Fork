package com.nuvio.tv.core.backup

/** One log line per backup step, so a report about a restore says how far it got. No names, contents or places. */
object BackupLog {
    const val TAG = "ArcBackup"

    fun listed(kinds: List<BackupKind>, unreadable: Int, storagePermissionMissing: Boolean): String =
        "list: ${kinds.size} backups (manual ${kinds.count { it == BackupKind.MANUAL }}, " +
            "safety ${kinds.count { it == BackupKind.SAFETY }}), unreadable $unreadable" +
            if (storagePermissionMissing) ", storage permission missing" else ""

    fun received(accepted: Boolean, chars: Int): String =
        if (accepted) "phone upload accepted ($chars chars)" else "phone upload refused, not an Arc backup ($chars chars)"

    fun restored(parts: List<String>, sections: Int, written: Int, failed: Int): String =
        "restore: parts ${parts.sorted().joinToString(",").ifEmpty { "none" }}, sections $sections, written $written, failed $failed"
}
