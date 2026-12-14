package com.nuvio.tv.core.backup

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.V2AppearancePreferenceStore
import com.nuvio.tv.domain.model.GlintRing
import com.nuvio.tv.domain.model.VisualStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupAppearanceDefaultsTest {
    private val spec = BackupCatalog.stores.first { it.name == "appearance_v2" }

    private fun restore(values: Map<String, BackupValue>) = mutablePreferencesOf(
        stringPreferencesKey("visual_style") to "PURE_BLACK",
        stringPreferencesKey("glint_ring") to "STREAK"
    ).also {
        it.replacePart(spec, spec.part, values)
        V2AppearancePreferenceStore.keepOlderBackupLook(it, values.keys)
    }.let(V2AppearancePreferenceStore::decode)

    @Test
    fun `an older backup without the look or ring brings back what not set used to mean`() {
        val looks = restore(mapOf("focus_style" to BackupValue.Text("GLINT")))
        assertEquals(VisualStyle.CINEMATIC_GLASS, looks.visualStyle)
        assertNull(looks.glintRing)
    }

    @Test
    fun `an older backup keeps the look it did store`() {
        val looks = restore(mapOf("visual_style" to BackupValue.Text("OBSIDIAN")))
        assertEquals(VisualStyle.OBSIDIAN, looks.visualStyle)
        assertNull(looks.glintRing)
    }

    @Test
    fun `a new backup of an untouched box restores Liquid Glass with the Prism ring`() {
        val listed = V2AppearancePreferenceStore.backupDefaults.mapValues { BackupValue.Text(it.value) }
        val looks = restore(listed)
        assertEquals(VisualStyle.LIQUID_GLASS, looks.visualStyle)
        assertEquals(GlintRing.PRISM, looks.glintRing)
    }

    @Test
    fun `a new backup keeps a ring that follows the look`() {
        val looks = restore(mapOf(
            "visual_style" to BackupValue.Text("PURE_BLACK"),
            "glint_ring" to BackupValue.Text("FOLLOW_LOOK")
        ))
        assertEquals(VisualStyle.PURE_BLACK, looks.visualStyle)
        assertNull(looks.glintRing)
    }
}
