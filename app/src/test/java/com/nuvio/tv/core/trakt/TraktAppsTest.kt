package com.nuvio.tv.core.trakt

import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceTokenRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceTokenRequestDtoJsonAdapter
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktAppsTest {
    @Test
    fun `without a previous app every older sign-in belongs to the current one`() {
        val apps = TraktApps.of("now", "secret", "", "")
        assertNull(apps.previous)
        assertEquals(TraktApp("now", "secret"), apps.of(null))
        assertEquals(apps.current, apps.of("now"))
        assertNull(TraktApps.of("now", "secret", "now", "secret").previous)
    }

    @Test
    fun `with a previous app a sign-in without a note belongs to it`() {
        val apps = TraktApps.of("now", "", "before", "older")
        assertEquals(TraktApp("before", "older"), apps.of(null))
        assertEquals(TraktApp("before", "older"), apps.of("before"))
        assertEquals(TraktApp("now", null), apps.of("now"))
        assertEquals(TraktApp("third", null), apps.of("third"))
    }

    @Test
    fun `an app without a secret sends none`() {
        val json = TraktDeviceTokenRequestDtoJsonAdapter(Moshi.Builder().build())
            .toJson(TraktDeviceTokenRequestDto("code", "now", null))
        assertFalse(json.contains("client_secret"))
    }

    @Test
    fun `only Trakt's own refusal counts as the app being refused`() {
        assertTrue(isTraktAppRefusal(403, "Forbidden\n"))
        assertFalse(isTraktAppRefusal(403, "error code: 1010"))
        assertFalse(isTraktAppRefusal(403, "<html><h1>403 Forbidden</h1></html>"))
        assertFalse(isTraktAppRefusal(403, null))
        assertFalse(isTraktAppRefusal(401, "Forbidden"))
    }
}
