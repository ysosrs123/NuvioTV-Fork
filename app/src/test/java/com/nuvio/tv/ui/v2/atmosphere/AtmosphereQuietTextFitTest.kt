package com.nuvio.tv.ui.v2.atmosphere

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtmosphereQuietTextFitTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun everyQuietReasonFitsTheSampleCaptionInEveryLanguage() {
        val pattern = Regex("""name="(atmosphere_quiet_\w+)">(.*?)</string>""")
        val files = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()
            .map { File(it, "atmosphere.xml") }.filter { it.isFile }
        assertTrue(files.size > 20)
        files.forEach { file ->
            pattern.findAll(file.readText()).forEach { match ->
                val text = match.groupValues[2]
                assertTrue("${file.parentFile.name} ${match.groupValues[1]}: ${text.length} characters", text.length <= MAX_CHARACTERS)
            }
        }
    }

    private companion object {
        const val MAX_CHARACTERS = 100
    }
}
