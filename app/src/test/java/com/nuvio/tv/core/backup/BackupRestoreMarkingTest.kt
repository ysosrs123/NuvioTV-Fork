package com.nuvio.tv.core.backup

import com.nuvio.tv.core.sync.AccountSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRestoreMarkingTest {
    @Test
    fun onlyTheRestoredProfilesAreSentToTheAccount() {
        val restored = setOf(
            RestoredProfileStore("addon_preferences", 1, BackupPart.SECRETS),
            RestoredProfileStore("collections", 1, BackupPart.SETTINGS)
        )

        assertEquals(
            setOf(AccountSurface.ADDONS to 1, AccountSurface.COLLECTIONS to 1),
            restoredAccountSurfaces(restored)
        )
    }

    @Test
    fun aSettingsOnlyRestoreLeavesAddonsAndKeysAlone() {
        val restored = setOf(
            RestoredProfileStore("debrid_settings", 1, BackupPart.SETTINGS),
            RestoredProfileStore("layout_settings", 1, BackupPart.SETTINGS),
            RestoredProfileStore("plugin_settings", 1, BackupPart.SETTINGS),
            RestoredProfileStore("player_settings", 1, BackupPart.SETTINGS)
        )

        assertEquals(
            setOf(AccountSurface.HOME_LAYOUT to 1, AccountSurface.PLUGINS to 1),
            restoredAccountSurfaces(restored)
        )
    }

    @Test
    fun restoredKeysAreSentForTheirOwnProfile() {
        val restored = setOf(
            RestoredProfileStore("debrid_settings", 3, BackupPart.SECRETS),
            RestoredProfileStore("mdblist_settings", 3, BackupPart.SECRETS),
            RestoredProfileStore("trakt_auth_store", 3, BackupPart.SECRETS)
        )

        assertEquals(setOf(AccountSurface.PROVIDER_KEYS to 3), restoredAccountSurfaces(restored))
    }

    @Test
    fun aWriteIsRecordedWithItsProfileAndPart() {
        val entry = BackupEntry(BackupStoreKind.PROFILE_STORE, "addon_preferences", profileId = 4)

        assertEquals(
            RestoredProfileStore("addon_preferences", 4, BackupPart.SECRETS),
            restoredProfileStore(BackupPart.SECRETS, entry, written = true)
        )
    }

    @Test
    fun aWriteThatDidNothingIsNotRecorded() {
        val entry = BackupEntry(BackupStoreKind.PROFILE_STORE, "collections", profileId = 2)

        assertNull(restoredProfileStore(BackupPart.SETTINGS, entry, written = false))
    }

    @Test
    fun onlyProfileStoresWithAProfileAreRecorded() {
        assertNull(restoredProfileStore(BackupPart.SETTINGS, BackupEntry(BackupStoreKind.BOX_STORE, "appearance_v2"), true))
        assertNull(restoredProfileStore(BackupPart.SECRETS, BackupEntry(BackupStoreKind.PREFS, "real_debrid_tokens"), true))
        assertNull(restoredProfileStore(BackupPart.SETTINGS, BackupEntry(BackupStoreKind.PROFILE_STORE, "collections"), true))
    }

    @Test
    fun aRestoreWithNobodySignedInMarksNothing() {
        val restored = setOf(RestoredProfileStore("addon_preferences", 1, BackupPart.SECRETS))

        assertTrue(restoreMarks(restored, null).isEmpty())
        assertTrue(restoreMarks(restored, "").isEmpty())
        assertEquals(setOf(AccountSurface.ADDONS to 1), restoreMarks(restored, "user-1"))
    }

    @Test
    fun everyAccountSurfaceHasAProfileStoreInTheBackup() {
        val restored = (listOf("addon_preferences") + providerKeyStores).map { RestoredProfileStore(it, 1, BackupPart.SECRETS) } +
            listOf("collections", "plugin_settings", "layout_settings").map { RestoredProfileStore(it, 1, BackupPart.SETTINGS) }

        restored.forEach { assertNotNull(it.store, BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, it.store)) }
        assertEquals(AccountSurface.entries.toSet(), restoredAccountSurfaces(restored.toSet()).map { it.first }.toSet())
    }

    @Test
    fun nothingRestoredMarksNothing() {
        assertTrue(restoredAccountSurfaces(emptySet()).isEmpty())
    }

    @Test
    fun theAccountDataSitsInThePartsTheMarkingExpects() {
        fun part(store: String, key: String) =
            BackupCatalog.partFor(BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, store)!!, key)

        assertEquals(BackupPart.SECRETS, part("addon_preferences", "installed_addon_urls_ordered"))
        assertEquals(BackupPart.SECRETS, part("debrid_settings", "torbox_api_key"))
        assertEquals(BackupPart.SECRETS, part("mdblist_settings", "mdblist_api_key"))
        assertEquals(BackupPart.SECRETS, part("animeskip_settings", "animeskip_client_id"))
        assertEquals(BackupPart.SETTINGS, part("collections", "collections_json"))
        assertEquals(BackupPart.SETTINGS, part("plugin_settings", "repositories"))
        assertEquals(BackupPart.SETTINGS, part("layout_settings", "selected_layout"))
    }
}
