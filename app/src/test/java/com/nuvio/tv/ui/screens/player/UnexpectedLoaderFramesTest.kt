package com.nuvio.tv.ui.screens.player

import androidx.media3.exoplayer.upstream.Loader
import com.nuvio.tv.data.repository.ReportText
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnexpectedLoaderFramesTest {

    private fun crash(vararg frames: StackTraceElement): Loader.UnexpectedLoaderException =
        Loader.UnexpectedLoaderException(IllegalArgumentException().apply { stackTrace = arrayOf(*frames) })

    private fun frame(className: String, method: String, line: Int) =
        StackTraceElement(className, method, "SourceFile", line)

    @Test
    fun `the first frames of the cause are listed innermost first`() {
        val error = crash(
            frame("a.b", "c", 34),
            frame("a.d", "e", 461),
            frame("a.f", "g", 304),
            frame("a.h", "i", 12),
            frame("a.j", "k", 99)
        )

        assertEquals("a#b#c(34) < a#d#e(461) < a#f#g(304) < a#h#i(12)", unexpectedLoaderFrames(error))
        assertEquals("a#b#c(34)", unexpectedLoaderFrames(error, maxFrames = 1))
    }

    @Test
    fun `frames pass the report's redaction unchanged`() {
        val frames = unexpectedLoaderFrames(
            crash(
                frame("ab.w0", "to", 1445),
                frame("x.y.io", "it", 3),
                frame("me.token", "secret", 7),
                frame("com.nuvio.tv.live.movie.Ac3Util\$Reader", "password", 908)
            )
        )!!
        val line = "EXO_EVENT: name=load_error details=wasCanceled=true,thrownAt=$frames"

        assertEquals(line, ReportText.rawLine(line, 2_000))
        assertEquals("ab#w0#to(1445) < x#y#io#it(3) < me#token#secret(7) < com#nuvio#tv#live#movie#Ac3Util\$Reader#password(908)", frames)
    }

    @Test
    fun `other load errors and an empty trace give nothing`() {
        assertNull(unexpectedLoaderFrames(IOException("timeout", IllegalArgumentException())))
        assertNull(unexpectedLoaderFrames(crash()))
    }
}
