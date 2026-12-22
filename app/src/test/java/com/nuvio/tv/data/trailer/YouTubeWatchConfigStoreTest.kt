package com.nuvio.tv.data.trailer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class YouTubeWatchConfigStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val ttl = 3 * 60 * 60 * 1000L
    private val start = 1_800_000_000_000L
    private var now = start

    private fun store(file: File = File(folder.root, "config.properties")) =
        YouTubeWatchConfigStore(file) { now }

    @Test
    fun `a saved config is loaded by a new store within its life`() {
        store().save(YouTubeWatchConfigStore.Entry("visitor-1", start))
        now = start + ttl
        assertEquals(YouTubeWatchConfigStore.Entry("visitor-1", start), store().load(ttl))
    }

    @Test
    fun `a file saved by an earlier version still loads`() {
        val file = File(folder.root, "config.properties")
        file.writeText("apiKey=key-1\nvisitorData=visitor-1\nfetchedAt=$start\n")
        assertEquals(YouTubeWatchConfigStore.Entry("visitor-1", start), store(file).load(ttl))
    }

    @Test
    fun `an expired config is not used and is removed`() {
        val file = File(folder.root, "config.properties")
        store(file).save(YouTubeWatchConfigStore.Entry("visitor-1", start))
        now = start + ttl + 1
        assertNull(store(file).load(ttl))
        assertFalse(file.exists())
    }

    @Test
    fun `a config dated in the future is not used`() {
        store().save(YouTubeWatchConfigStore.Entry("visitor-1", start + 60_000))
        assertNull(store().load(ttl))
    }

    @Test
    fun `missing, damaged or incomplete files load nothing`() {
        assertNull(store().load(ttl))

        val damaged = File(folder.root, "damaged.properties")
        damaged.writeBytes(byteArrayOf(0, 1, 2, 3))
        assertNull(store(damaged).load(ttl))

        val noVisitor = File(folder.root, "novisitor.properties")
        noVisitor.writeText("apiKey=k\nfetchedAt=$start\n")
        assertNull(store(noVisitor).load(ttl))

        val noTime = File(folder.root, "notime.properties")
        noTime.writeText("visitorData=v\nfetchedAt=soon\n")
        assertNull(store(noTime).load(ttl))
    }

    @Test
    fun `clear removes the saved config`() {
        store().save(YouTubeWatchConfigStore.Entry("visitor-1", start))
        store().clear()
        assertNull(store().load(ttl))
    }

    @Test
    fun `a newer save replaces the old one`() {
        store().save(YouTubeWatchConfigStore.Entry("visitor-1", start))
        store().save(YouTubeWatchConfigStore.Entry("visitor-2", start + 1000))
        now = start + 2000
        assertEquals(YouTubeWatchConfigStore.Entry("visitor-2", start + 1000), store().load(ttl))
    }

    @Test
    fun `only a sign-in or a failed request with an unproven saved config asks for a fresh one`() {
        assertTrue(InAppYouTubeExtractor.shouldRetryWithFreshConfig(hasSource = false, staleConfig = false, savedConfigFailed = true))
        assertTrue(InAppYouTubeExtractor.shouldRetryWithFreshConfig(hasSource = false, staleConfig = true, savedConfigFailed = false))
        assertFalse(InAppYouTubeExtractor.shouldRetryWithFreshConfig(hasSource = false, staleConfig = false, savedConfigFailed = false))
        assertFalse(InAppYouTubeExtractor.shouldRetryWithFreshConfig(hasSource = true, staleConfig = false, savedConfigFailed = true))
    }
}
