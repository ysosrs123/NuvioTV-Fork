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

    private fun signedOut(current: Map<String, *>, saved: Map<String, BackupValue>) =
        BackupRatingLimits.restored(current, saved, signedIn = false, profileIds = setOf(1))

    @Test
    fun `signed out an empty box ends up with the saved limits`() {
        assertEquals(mapOf("p2" to pg, "p3" to teen), signedOut(emptyMap<String, Any?>(), mapOf("p2" to pg, "p3" to teen)))
    }

    @Test
    fun `signed out a limit set since the backup stays`() {
        assertEquals(mapOf("p2" to pg, "p3" to BackupValue.Text("y")), signedOut(mapOf("p3" to "y"), mapOf("p2" to pg)))
    }

    @Test
    fun `signed out the stricter of the two stays`() {
        assertEquals("stricter here", mapOf("p2" to pg), signedOut(mapOf("p2" to "pg"), mapOf("p2" to teen)))
        assertEquals("stricter in the backup", mapOf("p2" to pg), signedOut(mapOf("p2" to "m"), mapOf("p2" to pg)))
    }

    @Test
    fun `signed out a limit this Arc doesn't know counts as the strictest and stays as it is`() {
        val newer = BackupValue.Text("m15")
        assertEquals(mapOf("p2" to newer), signedOut(mapOf("p2" to "m15"), mapOf("p2" to pg)))
        assertEquals(mapOf("p2" to newer), signedOut(mapOf("p2" to "pg"), mapOf("p2" to newer)))
    }

    @Test
    fun `the pop-up speaks of limits only when one here is stricter`() {
        fun stays(current: Map<String, *>, saved: Map<String, BackupValue>) = BackupRatingLimits.staysStricter(current, saved, setOf(1, 2, 3))
        assertEquals("not in the backup", true, stays(mapOf("p2" to "pg"), emptyMap()))
        assertEquals("looser in the backup", true, stays(mapOf("p2" to "pg"), mapOf("p2" to teen)))
        assertEquals("the same", false, stays(mapOf("p2" to "pg"), mapOf("p2" to pg)))
        assertEquals("stricter in the backup", false, stays(mapOf("p2" to "m"), mapOf("p2" to pg)))
        assertEquals("no limit here", false, stays(emptyMap<String, Any?>(), mapOf("p2" to pg)))
        assertEquals("a profile that is gone", false, stays(mapOf("p4" to "pg"), emptyMap()))
    }

    /** PINs are the account's. When Arc asks for them, and the limits a sign-out set aside, are this box's alone. */
    @Test
    fun `a restore has no way to a PIN, to when it is asked or to the limits kept for a sign-in`() {
        val names = BackupCatalog.stores.map { it.name }
        for (name in listOf("profile_lock_state", "arc_pin_ask", "arc_rating_limit_aside")) assertEquals(name, false, name in names)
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
    fun `a limit from a newer Arc stays one`() {
        val newer = mapOf("p2" to BackupValue.Text("m15"))
        assertEquals(newer, BackupRatingLimits.restored(emptyMap<String, Any?>(), newer, signedIn = true, profileIds = setOf(1, 2)))
    }

    @Test
    fun `anything that is no limit is left out`() {
        assertEquals(
            emptyMap<String, BackupValue>(),
            BackupRatingLimits.restored(
                emptyMap<String, Any?>(), mapOf("p2" to BackupValue.Text(""), "other" to pg), signedIn = false, profileIds = emptySet()
            )
        )
    }
}
