package com.nuvio.tv.core.backup

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TraktAppRestoreTest {
    private val spec = BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, BackupBox.TRAKT_STORE)!!
    private val token = stringPreferencesKey("access_token")
    private val app = stringPreferencesKey("client_id")

    @Test
    fun `the app travels with the sign-in`() {
        val saved = mutablePreferencesOf(token to "a", app to "new-app").toBackupValues()
        val box = mutablePreferencesOf(token to "b", app to "other-app")
        box.replacePart(spec, BackupPart.SECRETS, saved)
        assertEquals("a", box[token])
        assertEquals("new-app", box[app])
    }

    @Test
    fun `an older backup brings back a sign-in without an app`() {
        val box = mutablePreferencesOf(token to "b", app to "new-app")
        box.replacePart(spec, BackupPart.SECRETS, mapOf("access_token" to BackupValue.Text("older")))
        assertEquals("older", box[token])
        assertNull(box[app])
    }
}
