package com.nuvio.tv.core.scout

import java.io.IOException
import kotlinx.coroutines.CancellationException

/** Whether Scout's latest question to TMDB got any answer, so an empty row is not blamed on the viewer's choices. */
internal class ScoutReach {
    @Volatile
    var unreachable = false
        private set

    /** The answer, or null when there was none. An error the server sent back still counts as reached. */
    suspend fun <T> ask(question: suspend () -> T): T? = try {
        question().also { unreachable = false }
    } catch (error: CancellationException) {
        throw error
    } catch (_: IOException) {
        unreachable = true
        null
    } catch (_: Exception) {
        null
    }
}
