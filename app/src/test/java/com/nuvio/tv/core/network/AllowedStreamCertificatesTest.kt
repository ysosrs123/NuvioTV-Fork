package com.nuvio.tv.core.network

import com.nuvio.tv.core.backup.BackupCatalog
import com.nuvio.tv.core.network.StreamTrustTestCertificates.answer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.other
import com.nuvio.tv.core.network.StreamTrustTestCertificates.self
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowedStreamCertificatesTest {
    private var saved: String? = null
    private var forgets = 0

    private fun list(read: () -> String? = { saved }, write: (String) -> Boolean = { saved = it; true }) =
        AllowedStreamCertificates(read, write, Dispatchers.Unconfined).apply { onForgotten = { forgets++ } }

    private val selfPrint = sha256Fingerprint(self)

    @Test
    fun anAnswerSurvivesARestartOnceTheListIsRead() = runBlocking {
        assertTrue(list().allow(answer(self)))
        val next = list()
        assertFalse(next.allows(selfPrint, HOST))
        next.load()
        assertTrue(next.allows(selfPrint, HOST))
        assertEquals(listOf(answer(self)), next.entries.value)
        assertFalse(next.allows(sha256Fingerprint(other), HOST))
    }

    @Test
    fun anAnswerGivenBeforeTheListWasReadKeepsTheOlderOnes() = runBlocking {
        list().allow(answer(self))
        val next = list()
        next.allow(answer(other))
        assertEquals(setOf(answer(self), answer(other)), next.entries.value.toSet())
    }

    @Test
    fun whatCannotBeReadIsNotAllowed() = runBlocking {
        val print = "a".repeat(64)
        val broken = listOf(
            "", "nonsense", "{}", "null", "[1]", "[{}]",
            """[{"fingerprint":"$print"}]""",
            """[{"fingerprint":"","label":"","site":"","problem":"EXPIRED","allowedAt":1,"validUntil":1}]""",
            """[{"fingerprint":"$print","label":"","site":"","problem":"FINE","allowedAt":1,"validUntil":1}]"""
        )
        broken.forEach { text ->
            val list = list(read = { text }).apply { load() }
            assertEquals(text, emptyList<AllowedStreamCertificate>(), list.entries.value)
        }
        assertTrue(list(read = { error("no storage") }).apply { load() }.entries.value.isEmpty())
    }

    @Test
    fun oneDamagedAnswerLeavesTheOthers() = runBlocking {
        list().allow(answer(self))
        saved = saved!!.replace("[{", "[{\"fingerprint\":\"?\"},{")
        assertEquals(listOf(answer(self)), list().apply { load() }.entries.value)
    }

    @Test
    fun forgettingIsRememberedAndTold() = runBlocking {
        val list = list()
        list.allow(answer(self))
        assertEquals(0, forgets)
        list.forget(answer(other))
        assertEquals(0, forgets)

        list.forget(answer(self))
        assertEquals(1, forgets)
        assertFalse(list.allows(selfPrint, HOST))
        assertTrue(list.wasForgotten(selfPrint, HOST))
        assertTrue(list().apply { load() }.entries.value.isEmpty())

        list.allow(answer(self))
        assertFalse(list.wasForgotten(selfPrint, HOST))
    }

    @Test
    fun anAnswerCountsForItsOwnSiteAlone() = runBlocking {
        val list = list()
        list.allow(answer(self))
        assertTrue(list.allows(selfPrint, "second.stream.test"))
        listOf("stream.example", "stream.test.example", "otherstream.test", "203.0.113.7").forEach {
            assertFalse(it, list.allows(selfPrint, it))
        }

        val nas = answer(self).copy(site = "203.0.113.7")
        list.allow(nas)
        assertTrue(list.allows(selfPrint, "203.0.113.7"))
        assertFalse(list.allows(selfPrint, "203.0.113.8"))
        assertEquals(listOf(answer(self), nas), list().apply { load() }.entries.value)

        list.forget(answer(self))
        assertFalse(list.allows(selfPrint, HOST))
        assertTrue(list.wasForgotten(selfPrint, HOST))
        assertTrue(list.allows(selfPrint, "203.0.113.7"))
        assertFalse(list.wasForgotten(selfPrint, "203.0.113.7"))
    }

    @Test
    fun aFullListLosesTheOldestAnswer() = runBlocking {
        val list = list()
        val prints = (0..AllowedStreamCertificates.MAX_ENTRIES).map { "%064x".format(it) }
        prints.forEachIndexed { index, print -> list.allow(answer(self, at = index.toLong()).copy(fingerprint = print)) }
        assertEquals(prints.drop(1), list.entries.value.map { it.fingerprint })
        assertEquals(1, forgets)
        assertTrue(list.wasForgotten(prints.first(), HOST))
    }

    @Test
    fun anAnswerThatCannotBeSavedStillCountsNow() = runBlocking {
        val list = list(write = { error("no storage") })
        assertFalse(list.allow(answer(self)))
        assertTrue(list.allows(selfPrint, HOST))
    }

    @Test
    fun theListIsReadAndSavedOffTheCallersThread() {
        val threads = mutableSetOf<String>()
        val worker = Executors.newSingleThreadExecutor { Thread(it, "storage") }
        try {
            val list = AllowedStreamCertificates(
                read = { threads += Thread.currentThread().name; null },
                write = { threads += Thread.currentThread().name; true },
                io = worker.asCoroutineDispatcher()
            )
            assertTrue(threads.isEmpty())
            runBlocking { list.allow(answer(self)) }
            assertEquals(1, threads.size)
            assertTrue(threads.single().startsWith("storage"))
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun anAnswerSaysNothingAsText() {
        assertEquals("AllowedStreamCertificate(withheld)", answer(self).toString())
    }

    @Test
    fun theListStaysOutOfTheBackup() {
        assertFalse(BackupCatalog.stores.any { it.name == AllowedStreamCertificates.FILE })
    }

    private companion object {
        const val HOST = "self.stream.test"
    }
}
