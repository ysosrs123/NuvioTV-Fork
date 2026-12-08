package com.nuvio.tv.core.backup

import java.security.MessageDigest

/**
 * Tells a restore onto the box that made the backup from one onto another box. Trakt hands out a new sign-in on every
 * refresh and ends the old one, so two boxes sharing one Trakt sign-in keep signing each other out: on another box the
 * Trakt sign-in is left out and the viewer signs in there once.
 */
internal object BackupBox {
    const val TRAKT_STORE = "trakt_auth_store"
    private val TRAKT_TOKEN_KEYS = setOf("access_token", "refresh_token")

    /** A one-way id for the box, so the file never holds the box's own id. */
    fun idOf(androidId: String?): String? {
        val raw = androidId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest("arc-backup-box:$raw".toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    /** Only a file that names this box counts as made here; older files without an id do not. */
    fun sameBox(saved: String?, current: String?): Boolean = saved != null && current != null && saved == current

    fun hasTraktSignIn(entries: List<BackupEntry>): Boolean = entries.any { entry ->
        entry.isTrakt && entry.values.keys.any { it in TRAKT_TOKEN_KEYS }
    }

    fun withoutTraktSignIn(entries: List<BackupEntry>): List<BackupEntry> = entries.filterNot { it.isTrakt }

    private val BackupEntry.isTrakt: Boolean
        get() = kind == BackupStoreKind.PROFILE_STORE && store == TRAKT_STORE
}
