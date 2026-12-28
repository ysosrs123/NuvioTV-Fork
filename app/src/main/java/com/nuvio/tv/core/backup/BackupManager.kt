package com.nuvio.tv.core.backup

import android.content.Context
import android.util.Log
import java.io.IOException
import com.nuvio.tv.core.runtime.AppRestarter
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class BackupSaved(val file: SavedBackup, val document: BackupDocument, val supporter: Boolean = false)

@Singleton
class BackupManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val stores: BackupStores,
    val files: BackupFiles,
    private val restarter: AppRestarter,
    private val signInOffer: BackupSignInOffer,
    private val partialNotice: BackupPartialNotice,
    private val authNotices: AuthSessionNoticeDataStore,
    private val pendingChanges: com.nuvio.tv.core.sync.AccountPendingChanges,
    sections: Set<@JvmSuppressWildcards BackupSection>
) {
    val sections: List<BackupSection> = sections.sortedBy { it.id }

    private val prefs by lazy { context.getSharedPreferences("backup_restore", Context.MODE_PRIVATE) }

    private val _includeSecrets = MutableStateFlow(true)
    val includeSecrets: StateFlow<Boolean> = _includeSecrets.asStateFlow()

    private val _lastBackupMs = MutableStateFlow(0L)
    val lastBackupMs: StateFlow<Long> = _lastBackupMs.asStateFlow()

    /** A backup sent from a phone, waiting for the viewer to choose what to restore. */
    private val _received = MutableStateFlow<BackupDocument?>(null)
    val received: StateFlow<BackupDocument?> = _received.asStateFlow()

    init {
        _includeSecrets.value = prefs.getBoolean(KEY_SECRETS, true)
        _lastBackupMs.value = prefs.getLong(KEY_LAST, 0L)
    }

    fun setIncludeSecrets(include: Boolean) {
        _includeSecrets.value = include
        prefs.edit().putBoolean(KEY_SECRETS, include).apply()
    }

    /** A copy without passwords and keys, written before an unexpected sign-out empties the box. */
    suspend fun saveSafetyCopy() {
        withContext(Dispatchers.IO) {
            val sectionData = sections.associate { it.id to it.collect() }
            val kept = BackupSupporter.placed(BackupSections.merged(stores.collect(), sectionData), sealed = false)
                .filterKeys { it != BackupPart.SECRETS }
            if (kept.values.all { it.isEmpty() }) return@withContext
            val now = System.currentTimeMillis()
            val parts = kept.filterValues { it.isNotEmpty() }.keys
            val document = BackupDocument(stores.header(parts, now, BackupSections.summary(sectionData, false)), kept, null)
            files.save(BackupFormat.encode(document), now, BackupKind.SAFETY)
        }
    }

    /** [agreed]: the ids of the older backups the viewer lets go. No others are removed. */
    suspend fun backUp(pin: String?, agreed: Set<String> = emptySet()): BackupSaved = withContext(Dispatchers.IO) {
        val sectionData = sections.associate { it.id to it.collect() }
        val all = BackupSections.merged(stores.collect(), sectionData)
        val entries = BackupSupporter.placed(all, sealed = pin != null)
        val secrets = entries[BackupPart.SECRETS].orEmpty()
        val sealed = if (pin != null && secrets.isNotEmpty()) {
            BackupCrypto.seal(BackupFormat.encodeEntries(secrets).toString(), pin)
        } else null
        val kept = entries.filterKeys { it != BackupPart.SECRETS }
        val parts = kept.filterValues { it.isNotEmpty() }.keys + listOfNotNull(sealed?.let { BackupPart.SECRETS })
        val now = System.currentTimeMillis()
        val summary = BackupSections.summary(sectionData, sealed != null)
        val document = BackupDocument(stores.header(parts.toSet(), now, summary), kept, sealed)
        val saved = files.save(BackupFormat.encode(document), now, agreed = agreed)
        _lastBackupMs.value = now
        prefs.edit().putLong(KEY_LAST, now).apply()
        BackupSaved(saved, document, BackupSupporter.isSupporter(all))
    }

    /** The backups a new one would push out, newest first. Empty while there is room. */
    suspend fun pushedOutByNew(withPasswords: Boolean): List<Pair<SavedBackup, BackupDocument?>> = withContext(Dispatchers.IO) {
        val manual = files.list().filter { it.kind == BackupKind.MANUAL }
        if (manual.size < BackupKind.MANUAL.keep) return@withContext emptyList()
        val documents = manual.associate { it.id to read(it.id) }
        val coming = SavedBackup("", files.fileName(), Long.MAX_VALUE, 0L)
        backupsToTrim(manual + coming) { file ->
            if (file === coming) withPasswords else documents[file.id]?.let { it.sealedSecrets != null }
        }.takeLast(ASKED_AT_ONCE).map { it to documents[it.id] }
    }

    fun read(id: String): BackupDocument? = files.read(id)?.let { runCatching { BackupFormat.decode(it) }.getOrNull() }

    suspend fun keepsStricterLimit(document: BackupDocument): Boolean =
        withContext(Dispatchers.IO) { stores.keepsStricterLimit(document.entries[BackupPart.PROFILES].orEmpty()) }

    /** Takes a file sent from a phone. Returns false when it is not an Arc backup. */
    fun receive(text: String): Boolean {
        val document = runCatching { BackupFormat.decode(text) }.getOrNull()
        Log.i(BackupLog.TAG, BackupLog.received(document != null, text.length))
        document ?: return false
        _received.value = document
        return true
    }

    fun clearReceived() {
        _received.value = null
    }

    fun opens(document: BackupDocument, pin: String): Boolean {
        val box = document.sealedSecrets ?: return false
        return runCatching { BackupCrypto.open(box, pin) }.isSuccess
    }

    /**
     * Writes the chosen parts, then restarts Arc. Restored looks and languages rebuild the screen, so it can't be
     * cancelled. Returns true when some items failed and the viewer is being told before the restart, false when
     * everything was written but Arc could not restart itself.
     */
    suspend fun restore(document: BackupDocument, parts: Set<BackupPart>, chosenSections: Set<String>, pin: String?): Boolean =
        withContext(NonCancellable + Dispatchers.IO) {
            val entries = document.entries.toMutableMap()
            val box = document.sealedSecrets
            if (box != null && pin != null) {
                entries[BackupPart.SECRETS] = BackupFormat.decodeEntries(
                    kotlinx.serialization.json.Json.parseToJsonElement(BackupCrypto.open(box, pin))
                )
            }
            val secrets = entries[BackupPart.SECRETS]
            val traktLeftOut = secrets != null && !BackupBox.sameBox(document.header.boxId, stores.currentBoxId()) &&
                BackupBox.hasTraktSignIn(secrets)
            if (traktLeftOut) entries[BackupPart.SECRETS] = BackupBox.withoutTraktSignIn(secrets.orEmpty())
            val chosen = parts.filter { it in entries }.toSet()
            BackupRestoreChecks.validate(entries, chosen)
            val applied = stores.apply(entries, chosen)
            var written = applied.written
            var failed = applied.failed
            sections.filter { it.id in chosenSections }.forEach { section ->
                try {
                    section.restore(BackupSections.read(section.id, entries, withDevice = BackupPart.DEVICE in parts))
                    written++
                } catch (error: Exception) {
                    failed++
                    Log.w(BackupLog.TAG, "restore: section ${section.id} failed ${error.javaClass.simpleName}")
                }
            }
            Log.i(BackupLog.TAG, BackupLog.restored(chosen.map { it.name }, chosenSections.size, written, failed))
            markRestoredForAccount(applied.restored)
            if (written == 0 && !(traktLeftOut && failed == 0)) throw IOException("nothing restored, $failed failed")
            if (traktLeftOut && BackupPart.SECRETS in chosen) runCatching { authNotices.markTraktLeftOutOnRestore() }
            _received.value = null
            val offerSignIn = BackupPart.SETTINGS in parts && !stores.isSignedIn
            if (BackupRestoreChecks.isPartial(written, failed)) {
                partialNotice.show(offerSignIn)
                return@withContext true
            }
            if (offerSignIn) signInOffer.arm()
            restarter.restart()
        }

    /** What a restore wrote is sent to the signed-in account at the next sync, instead of being replaced by the account's copy. */
    private fun markRestoredForAccount(restored: Set<RestoredProfileStore>) {
        val owner = stores.signedInUserId
        restoreMarks(restored, owner).forEach { (surface, profileId) ->
            // The viewer chose this list, so it goes up whole. Keys are sent one by one and need no such mark.
            if (owner != null && surface != com.nuvio.tv.core.sync.AccountSurface.PROVIDER_KEYS) {
                pendingChanges.markAccountRead(surface, profileId, owner, writeNow = true)
                pendingChanges.setNotTakenOver(surface, profileId, emptySet())
            }
            pendingChanges.mark(surface, profileId, owner, writeNow = true)
        }
    }

    fun device(): BackupDevice = stores.currentDevice()

    val isSignedIn: Boolean get() = stores.isSignedIn

    private companion object {
        const val KEY_SECRETS = "include_secrets"
        const val KEY_LAST = "last_backup_ms"
        const val ASKED_AT_ONCE = 2
    }
}
