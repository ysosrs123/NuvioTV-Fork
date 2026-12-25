package com.nuvio.tv.core.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupRatingLimitsTest {
    private val pg = BackupValue.Text("pg")
    private val teen = BackupValue.Text("m")

    @Test
    fun `limits travel with the profiles`() {
        val spec = requireNotNull(BackupCatalog.spec(BackupStoreKind.PREFS, "arc_rating_limit"))
        assertEquals(mapOf(BackupPart.PROFILES to mapOf("p2" to pg)), BackupCatalog.split(spec, mapOf("p2" to pg)))
    }

    @Test
    fun `signed out the box ends up with the saved limits`() {
        assertEquals(
            mapOf("p2" to pg),
            BackupRatingLimits.restored(mapOf("p3" to "y"), mapOf("p2" to pg), signedIn = false, profileIds = setOf(1))
        )
    }

    @Test
    fun `signed in a limit set here is never changed or dropped`() {
        assertEquals(
            mapOf("p2" to pg, "p3" to pg),
            BackupRatingLimits.restored(
                mapOf("p2" to "pg"), mapOf("p2" to teen, "p3" to pg), signedIn = true, profileIds = setOf(1, 2, 3)
            )
        )
    }

    @Test
    fun `signed in a profile that is not there gets none`() {
        assertEquals(
            emptyMap<String, BackupValue>(),
            BackupRatingLimits.restored(emptyMap<String, Any?>(), mapOf("p4" to pg), signedIn = true, profileIds = setOf(1, 2))
        )
    }

    @Test
    fun `anything that is no limit is left out`() {
        assertEquals(
            emptyMap<String, BackupValue>(),
            BackupRatingLimits.restored(
                emptyMap<String, Any?>(), mapOf("p2" to BackupValue.Text("x"), "other" to pg), signedIn = false, profileIds = emptySet()
            )
        )
    }
}
