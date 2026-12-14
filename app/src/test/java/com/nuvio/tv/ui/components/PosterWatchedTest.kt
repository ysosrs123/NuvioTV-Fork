package com.nuvio.tv.ui.components

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

private class NoApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

class PosterWatchedTest {
    private fun preview(id: String) = MetaPreview(
        id = id, type = ContentType.MOVIE, name = id, poster = null, posterShape = PosterShape.POSTER,
        background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList()
    )

    private val posters = listOf(preview("tt1"), preview("tt2"), preview("tt3"))
    private val watched = mutableStateOf(setOf("tt1"))
    private val runs = IntArray(3)
    private val answers = BooleanArray(3)

    @Composable
    private fun Poster(index: Int, isWatched: (MetaPreview) -> Boolean) {
        runs[index]++
        answers[index] = rememberPosterWatched(posters[index], isWatched)
    }

    @Composable
    private fun Row() {
        val isWatched: (MetaPreview) -> Boolean = remember { { item -> item.id in watched.value } }
        posters.indices.forEach { Poster(it, isWatched) }
    }

    private suspend fun CoroutineScope.compose(block: suspend (settle: suspend () -> Unit) -> Unit) {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoApplier(), recomposer)
            composition.setContent { Row() }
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
    fun `a watched list refresh rebuilds only the poster whose answer changed`() = runBlocking {
        compose { settle ->
            settle()
            assertEquals(listOf(true, false, false), answers.toList())
            val before = runs.copyOf()

            watched.value = setOf("tt1", "tt2")
            settle()
            assertEquals(listOf(true, true, false), answers.toList())
            assertEquals(listOf(before[0], before[1] + 1, before[2]), runs.toList())

            val again = runs.copyOf()
            watched.value = setOf("tt1", "tt2", "tt9")
            settle()
            assertEquals(again.toList(), runs.toList())
        }
    }
}
