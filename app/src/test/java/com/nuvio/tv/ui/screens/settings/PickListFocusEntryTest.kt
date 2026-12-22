package com.nuvio.tv.ui.screens.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickListFocusEntryTest {
    private val settingsFolder = File(
        listOf(File("src/main"), File("app/src/main")).first { it.isDirectory },
        "java/com/nuvio/tv/ui/screens/settings"
    )

    private data class PickList(
        val file: String,
        val function: String,
        val requester: String,
        val listEntry: Boolean
    )

    private val pickLists = listOf(
        PickList("SettingsDesignSystem.kt", "SettingsSingleChoiceDialog", "focusRequester", listEntry = true),
        PickList("SettingsDesignSystem.kt", "SettingsMultiChoiceDialog", "focusRequester", listEntry = true),
        PickList("SettingsPickerDialogs.kt", "ColorSelectionDialog", "focusRequester", listEntry = false),
        PickList("SubtitleFontPicker.kt", "SubtitleFontDialog", "initialFocus", listEntry = true),
        PickList("AppIconPicker.kt", "AppIconPickerDialog", "selectedFocusRequester", listEntry = false)
    )

    private fun body(file: String, function: String): String {
        val source = File(settingsFolder, file).readText()
        val start = Regex("""fun (<[^>]+> )?$function\(""").find(source)?.range?.first
            ?: error("$function not found in $file")
        val next = Regex("""\n(@Composable|(internal |private )?fun )""").find(source, start + 1)?.range?.first
            ?: source.length
        return source.substring(start, next)
    }

    @Test
    fun `selected row is asked for from inside the pop-up`() {
        pickLists.forEach { pick ->
            val body = body(pick.file, pick.function)
            val dialog = body.indexOf("NuvioDialog(")
            assertTrue("${pick.function} opens a NuvioDialog", dialog >= 0)
            val fallback = Regex("""PickListEntryFallback\(${pick.requester}\)""").find(body)?.range?.first ?: -1
            assertTrue("${pick.function} asks for its selected row inside the pop-up", fallback > dialog)
        }
    }

    @Test
    fun `no focus request before the pop-up exists`() {
        pickLists.forEach { pick ->
            val body = body(pick.file, pick.function)
            val beforeDialog = body.substring(0, body.indexOf("NuvioDialog("))
            assertFalse("${pick.function} requests focus outside its pop-up", "requestFocus" in beforeDialog)
            assertEquals(
                "${pick.function} requests its selected row only through the entry helper",
                0,
                Regex("""${pick.requester}\.requestFocus""").findAll(body).count()
            )
        }
    }

    @Test
    fun `lists enter on the selected row`() {
        pickLists.filter { it.listEntry }.forEach { pick ->
            val body = body(pick.file, pick.function)
            assertTrue(
                "${pick.function} sets the list's focus entry",
                "pickListEntry(${pick.requester})" in body
            )
        }
    }

    @Test
    fun `every settings pop-up list that opens at the selection also enters on it`() {
        val missing = settingsFolder.listFiles().orEmpty()
            .filter { it.extension == "kt" }
            .flatMap { file ->
                val source = file.readText()
                Regex("""fun (<[^>]+> )?(\w+Dialog)\(""").findAll(source).map { it.groupValues[2] to file.name }.toList()
            }
            .filter { (function, file) ->
                val body = body(file, function)
                "NuvioDialog(" in body && "initialFirstVisibleItemIndex" in body &&
                    "pickListEntry(" !in body && "settingsOptionRow(" !in body
            }
        assertEquals(emptyList<Pair<String, String>>(), missing)
    }

    @Test
    fun `autoplay add-on picker rows use the shared pick-list look`() {
        val row = body("PlaybackAutoPlaySettings.kt", "AutoPlayPickRow")
        listOf(
            ".settingsPickerRow(rowFocused, isSelected)",
            "settingsPickerRowColors(isSelected)",
            "settingsPickerRowBorder()",
            "settingsPickerText(",
            "settingsPickerTick("
        ).forEach { assertTrue("autoplay picker row uses $it", it in row) }
        assertFalse("no hand-made card colours", "CardDefaults.colors(" in row)
        val dialog = body("PlaybackAutoPlaySettings.kt", "StreamAutoPlayProviderSelectionDialog")
        assertFalse("no hand-made card colours", "CardDefaults.colors(" in dialog)
        assertEquals(2, Regex("""AutoPlayPickRow\(""").findAll(dialog).count())
    }

    @Test
    fun `second line and end text follow the focused row in both interfaces`() {
        mapOf("SettingsSingleChoiceDialog" to 2, "SettingsMultiChoiceDialog" to 1).forEach { (function, texts) ->
            val body = body("SettingsDesignSystem.kt", function)
            assertEquals(function, texts, Regex("""settingsPickerDetailText\(rowFocused\)""").findAll(body).count())
            assertFalse("$function keeps no fixed grey text", "color = NuvioTheme.colors.TextSecondary" in body)
        }
    }
}
