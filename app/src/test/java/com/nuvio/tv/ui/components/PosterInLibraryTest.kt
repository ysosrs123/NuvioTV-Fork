package com.nuvio.tv.ui.components

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import com.nuvio.tv.core.tracking.LibraryMembershipLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

private class NoLibraryApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

class PosterInLibraryTest {
    private val ids = listOf("tt1", "tt2", "tt3")
    private val runs = IntArray(3)
    private val answers = BooleanArray(3)

    private fun lookupOf(vararg saved: String) = LibraryMembershipLookup { id, type -> type == "movie" && id in saved }

    private val lookup = mutableStateOf(lookupOf("tt1"))

    @Composable
    private fun Poster(index: Int) {
        runs[index]++
        answers[index] = rememberPosterInLibrary(ids[index], "movie")
    }

    @Composable
    private fun Row() {
        CompositionLocalProvider(LocalLibraryMembershipLookup provides lookup) {
            ids.indices.forEach { Poster(it) }
        }
    }

    private val shown = arrayOfNulls<String>(6)

    @Composable
    private fun Corner(slot: Int, isWatched: Boolean, id: String, isInLibrary: Boolean? = null) {
        CompositionLocalProvider(LocalLibraryMembershipLookup provides lookup) {
            PosterCornerMarker(
                isWatched = isWatched,
                itemId = id,
                itemType = "movie",
                isInLibrary = isInLibrary,
                watchedMarker = { _: Modifier -> shown[slot] = "watched:$id" },
                libraryMarker = { _: Modifier -> shown[slot] = "library:$id" }
            )
        }
    }

    private suspend fun CoroutineScope.compose(
        content: @Composable () -> Unit = { Row() },
        block: suspend (settle: suspend () -> Unit) -> Unit
    ) {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoLibraryApplier(), recomposer)
            composition.setContent(content)
            var frame = 0L
            block {
                repeat(3) {
                    Snapshot.sendApplyNotifications()
                    yield()
                    frame += 16_000_000L
                    clock.sendFrame(frame)
                    yield()
                }
            }
            composition.dispose()
            recomposer.cancel()
            runner.cancel()
        }
    }

    @Test
    fun `a library sync rebuilds only the poster whose answer changed`() = runBlocking {
        compose { settle ->
            settle()
            assertEquals(listOf(true, false, false), answers.toList())
            val before = runs.copyOf()

            lookup.value = lookupOf("tt1", "tt2")
            settle()
            assertEquals(listOf(true, true, false), answers.toList())
            assertEquals(listOf(before[0], before[1] + 1, before[2]), runs.toList())

            val again = runs.copyOf()
            lookup.value = lookupOf("tt1", "tt2", "tt9")
            settle()
            assertEquals(again.toList(), runs.toList())
        }
    }

    @Test
    fun `turning the badge off clears every poster`() = runBlocking {
        compose { settle ->
            settle()
            lookup.value = LibraryMembershipLookup { _, _ -> false }
            settle()
            assertEquals(listOf(false, false, false), answers.toList())
        }
    }

    @Test
    fun `the corner shows one marker and the watched tick wins`() = runBlocking {
        compose(content = {
            Corner(0, isWatched = false, id = "tt1")
            Corner(1, isWatched = false, id = "tt2")
            Corner(2, isWatched = true, id = "tt1")
            Corner(3, isWatched = true, id = "tt3")
            Corner(4, isWatched = false, id = "tt1", isInLibrary = false)
            Corner(5, isWatched = false, id = "tt2", isInLibrary = true)
        }) { settle ->
            settle()
            assertEquals(listOf("library:tt1", null, "watched:tt1", "watched:tt3", null, "library:tt2"), shown.toList())
        }
    }
}
