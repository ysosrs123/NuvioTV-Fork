package com.nuvio.tv.ui.screens.home

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WatchedBadgePassTest {
    private val episodes = setOf(1 to 1, 1 to 2)

    private fun smallCache(max: Int) = object : LinkedHashMap<String, Set<Pair<Int, Int>>>(max + 4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<Pair<Int, Int>>>?) = size > max
    }

    private fun shows(count: Int) = (1..count).map { listOf("tt$it") }

    @Test fun everyShowIsJudgedThoughTheCacheHoldsFarFewer() = runTest {
        val cache = smallCache(64)
        val judged = linkedSetOf<String>()
        resolveBadgeGroupsInChunks(
            groups = shows(200),
            concurrency = 2,
            chunkSize = 24,
            resolve = { group -> group.associateWith { id -> episodes.also { cache[id] = it } } },
            publish = { justResolved ->
                shows(200).map { it.single() }.filterTo(judged) { id -> (cache[id] ?: justResolved[id]) != null }
            }
        )
        assertEquals(200, judged.size)
        assertEquals(64, shows(200).count { cache[it.single()] != null })
    }

    @Test fun aPassCutShortKeepsTheChunksItFinished() = runTest {
        val published = mutableListOf<Set<String>>()
        try {
            resolveBadgeGroupsInChunks(
                groups = shows(100),
                concurrency = 1,
                chunkSize = 24,
                resolve = { group ->
                    if (group.single() == "tt60") throw CancellationException("new progress")
                    group.associateWith { episodes }
                },
                publish = { published += it.keys.toSet() }
            )
            fail("the pass should have been cut short")
        } catch (_: CancellationException) {
        }
        assertEquals(2, published.size)
        assertEquals((1..48).map { "tt$it" }.toSet(), published.flatten().toSet())
    }

    @Test fun onlyPublishedChunksAreMarkedAttempted() = runTest {
        val resolved = mutableSetOf<String>()
        val attempted = mutableSetOf<String>()
        try {
            resolveBadgeGroupsInChunks(
                groups = shows(60),
                concurrency = 1,
                chunkSize = 24,
                resolve = { group ->
                    if (group.single() == "tt30") throw CancellationException("viewer left Home")
                    resolved += group.single()
                    group.associateWith { episodes }
                },
                publish = { },
                published = { chunk -> chunk.forEach { group -> attempted += group } }
            )
            fail("the pass should have been cut short")
        } catch (_: CancellationException) {
        }
        assertEquals((1..24).map { "tt$it" }.toSet(), attempted)
        assertTrue("tt25" in resolved && "tt25" !in attempted)
    }

    @Test fun lookupsStayWithinTheLimitAndAChunkIsPublishedBeforeTheNextStarts() = runTest {
        val running = AtomicInteger()
        var most = 0
        val order = mutableListOf<String>()
        resolveBadgeGroupsInChunks(
            groups = shows(10),
            concurrency = 2,
            chunkSize = 4,
            resolve = { group ->
                most = maxOf(most, running.incrementAndGet())
                delay(10)
                running.decrementAndGet()
                order += group.single()
                group.associateWith { episodes }
            },
            publish = { order += "published ${it.size}" }
        )
        assertEquals(2, most)
        assertEquals(listOf(4, 9, 12), order.indices.filter { order[it].startsWith("published") })
        assertEquals(listOf("published 4", "published 4", "published 2"), order.filter { it.startsWith("published") })
    }

    @Test fun aShowWithoutAnAnswerIsLeftOutAndNothingToDoPublishesNothing() = runTest {
        val published = mutableListOf<Map<String, Set<Pair<Int, Int>>>>()
        resolveBadgeGroupsInChunks(emptyList(), 2, 24, { emptyMap() }, { published += it })
        assertTrue(published.isEmpty())
        resolveBadgeGroupsInChunks(
            shows(3), 2, 24,
            { group -> if (group.single() == "tt2") emptyMap() else group.associateWith { episodes } },
            { published += it }
        )
        assertEquals(setOf("tt1", "tt3"), published.single().keys)
    }
}
