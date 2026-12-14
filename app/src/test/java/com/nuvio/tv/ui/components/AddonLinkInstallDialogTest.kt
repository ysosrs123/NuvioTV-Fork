package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class AddonLinkInstallDialogTest {
    @Test fun showsTheSiteTheAddonComesFrom() {
        assertEquals("example.org", addonLinkHost("https://www.example.org/abc/manifest.json"))
        assertEquals("addon.example.net", addonLinkHost("https://addon.example.net/manifest.json"))
    }

    @Test fun anAddressWithoutASiteIsShownAsItIs() {
        assertEquals("not a link", addonLinkHost("not a link"))
    }
}
