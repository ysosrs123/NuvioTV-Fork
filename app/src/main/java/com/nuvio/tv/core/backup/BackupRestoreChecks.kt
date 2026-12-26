package com.nuvio.tv.core.backup

import com.nuvio.tv.core.sync.AccountSurface
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** One part of one profile's store that a restore wrote. */
data class RestoredProfileStore(val store: String, val profileId: Int, val part: BackupPart)

data class BackupApplyResult(val written: Int, val failed: Int, val restored: Set<RestoredProfileStore> = emptySet())

internal val providerKeyStores = setOf("debrid_settings", "mdblist_settings", "animeskip_settings")

/** The profile store part a write rewrote, or null when the write did nothing or the store is not a profile's. */
internal fun restoredProfileStore(part: BackupPart, entry: BackupEntry, written: Boolean): RestoredProfileStore? =
    if (written && entry.kind == BackupStoreKind.PROFILE_STORE && !lacksPluginList(entry)) {
        entry.profileId?.let { RestoredProfileStore(entry.store, it, part) }
    } else null

/** Without its PIN a backup may have left the plugin list out. The account's own list then stays as it is. */
private fun lacksPluginList(entry: BackupEntry) = entry.store == "plugin_settings" && "repositories" !in entry.values

/** What a restore sends to [ownerUserId] at the next sync; nothing when nobody is signed in. */
internal fun restoreMarks(restored: Set<RestoredProfileStore>, ownerUserId: String?): Set<Pair<AccountSurface, Int>> =
    if (ownerUserId.isNullOrEmpty()) emptySet() else restoredAccountSurfaces(restored)

private fun RestoredProfileStore.accountSurface(): AccountSurface? = when {
    part == BackupPart.SECRETS && store == "addon_preferences" -> AccountSurface.ADDONS
    part == BackupPart.SECRETS && store in providerKeyStores -> AccountSurface.PROVIDER_KEYS
    part == BackupPart.SETTINGS && store == "collections" -> AccountSurface.COLLECTIONS
    store == "plugin_settings" -> AccountSurface.PLUGINS
    part == BackupPart.SETTINGS && store == "layout_settings" -> AccountSurface.HOME_LAYOUT
    else -> null
}

/** The account data a restore rewrote, by profile; only that is sent to the account instead of the account's copy. */
internal fun restoredAccountSurfaces(restored: Set<RestoredProfileStore>): Set<Pair<AccountSurface, Int>> =
    restored.mapNotNull { store -> store.accountSurface()?.let { it to store.profileId } }.toSet()

internal object BackupRestoreChecks {
    /** Throws before anything is written when an entry of the chosen [parts] could not be restored as saved. */
    fun validate(entries: Map<BackupPart, List<BackupEntry>>, parts: Set<BackupPart>) {
        parts.forEach { part ->
            entries[part].orEmpty().forEach { entry ->
                val spec = BackupCatalog.spec(entry.kind, entry.store) ?: return@forEach
                when (entry.kind) {
                    BackupStoreKind.PROFILE_STORE -> requireProfile(entry)
                    BackupStoreKind.PROTECTED, BackupStoreKind.FILE, BackupStoreKind.USENET_SOURCES -> {
                        if (!spec.boxWide || entry.profileId != 0) requireProfile(entry)
                        if (entry.text == null) throw BackupFormatException("no text in ${spec.name}")
                    }
                    BackupStoreKind.BOX_STORE, BackupStoreKind.PREFS, BackupStoreKind.SECTION -> Unit
                }
                (entry.values["profiles_json"] as? BackupValue.Text)?.let { profiles ->
                    val parsed = runCatching { Json.parseToJsonElement(profiles.value) }.getOrNull()
                    if (parsed !is JsonArray) throw BackupFormatException("bad profiles")
                }
            }
        }
    }

    fun isPartial(written: Int, failed: Int): Boolean = written > 0 && failed > 0

    /** The old file stays whole until the new one is complete. */
    fun writeWhole(file: File, text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.part")
        try {
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) throw IOException("could not replace ${file.name}")
            }
        } finally {
            temp.delete()
        }
    }

    private fun requireProfile(entry: BackupEntry) {
        if ((entry.profileId ?: 0) < 1) throw BackupFormatException("no profile for ${entry.store}")
    }
}
