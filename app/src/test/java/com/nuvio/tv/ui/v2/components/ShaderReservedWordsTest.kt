package com.nuvio.tv.ui.v2.components

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShaderReservedWordsTest {
    @After fun reset() {
        LiquidLens.resetForTest()
        ObsidianLive.resetForTest()
    }

    // Words the Android shader compiler keeps for itself; a name from this list only fails on the device.
    private val reserved = ("active asm atomic_uint attribute buffer cast centroid class coherent common double " +
        "dvec2 dvec3 dvec4 enum extern external filter fixed flat fvec2 fvec3 fvec4 goto hvec2 hvec3 hvec4 inline " +
        "input interface invariant long namespace noinline noperspective output packed partition patch precise " +
        "precision public readonly resource restrict sample sampler1D sampler3D samplerCube shared sizeof static " +
        "subroutine superp template this typedef union unsigned using varying volatile workgroup writeonly")
        .split(" ").toSet()

    private fun shaders(): List<Pair<String, String>> {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        return root.walkTopDown()
            .filter { it.extension == "kt" || it.extension == "java" }
            .map { it.name to it.readText() }
            .filter { (_, text) -> "RuntimeShader(" in text }
            .flatMap { (name, text) ->
                Regex("\"\"\"(.*?)\"\"\"", RegexOption.DOT_MATCHES_ALL).findAll(text)
                    .map { it.groupValues[1] }
                    .filter { "main(" in it }
                    .map { name to it }
            }
            .toList()
    }

    private fun reservedIn(source: String): Set<String> {
        val code = source.replace(Regex("//.*|/\\*[\\s\\S]*?\\*/"), " ")
        return Regex("(?<![.\\w])[A-Za-z_]\\w*").findAll(code).map { it.value }.filter { it in reserved }.toSet()
    }

    @Test
    fun `no shader uses a reserved word as a name`() {
        val found = shaders()
        assertTrue(found.map { it.first }.containsAll(listOf("LiquidGlass.kt", "ObsidianLive.kt")))
        assertEquals(emptyList<String>(), found.flatMap { (name, source) -> reservedIn(source).map { "$name: $it" } })
    }

    @Test
    fun `the scan sees a reserved name but not a comment or a member`() {
        assertEquals(setOf("cast"), reservedIn("uniform float cast; // output\n float a = face.sample;"))
    }

    @Test
    fun `a shader that does not compile turns its effect off at once`() {
        assertThrows(IllegalArgumentException::class.java) {
            LiquidLens.compiled<Unit> { throw IllegalArgumentException("error") }
        }
        assertFalse(LiquidLens.allowed())
        assertThrows(IllegalArgumentException::class.java) {
            ObsidianLive.compiled<Unit> { throw IllegalArgumentException("error") }
        }
        assertFalse(ObsidianLive.allowed())
    }
}
