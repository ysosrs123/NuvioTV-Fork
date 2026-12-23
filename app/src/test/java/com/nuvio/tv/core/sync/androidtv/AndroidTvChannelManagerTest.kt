package com.nuvio.tv.core.sync.androidtv

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.media.tv.TvContract
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import android.util.Log
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AndroidTvChannelManagerTest {

    private val context: Context = mockk(relaxed = true)
    private val packageManager: PackageManager = mockk(relaxed = true)
    private val contentResolver: ContentResolver = mockk(relaxed = true)
    private val prefs: TvChannelPreferences = mockk(relaxed = true)
    private val appIconManager: com.nuvio.tv.launcher.AppIconManager = mockk(relaxed = true)
    private lateinit var manager: AndroidTvChannelManager

    private val channelId = 42L

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } answers {
            println("Log.w: ${firstArg<String>()} - ${secondArg<String>()}")
            0
        }
        every { Log.w(any(), any<String>(), any()) } answers {
            println("Log.w: ${firstArg<String>()} - ${secondArg<String>()}")
            (args[2] as? Throwable)?.printStackTrace()
            0
        }
        every { Log.e(any(), any()) } returns 0

        val uriMocks = mutableMapOf<String, Uri>()
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val str = firstArg<String?>() ?: ""
            uriMocks.getOrPut(str) { mockk(relaxed = true) }
        }

        mockkStatic(TvContract::class)
        every { TvContract.buildChannelUri(any()) } answers {
            val id = firstArg<Long>()
            val str = "content://android.media.tv/channel/$id"
            uriMocks.getOrPut(str) { mockk(relaxed = true) }
        }
        every { TvContract.buildChannelLogoUri(any<Long>()) } answers {
            val id = firstArg<Long>()
            val str = "content://android.media.tv/channel/$id/logo"
            uriMocks.getOrPut(str) { mockk(relaxed = true) }
        }

        mockkStatic(ContentUris::class)
        every { ContentUris.withAppendedId(any(), any()) } answers {
            val baseUri = firstArg<Uri>()
            val id = secondArg<Long>()
            val str = "${baseUri.hashCode()}/$id"
            uriMocks.getOrPut(str) { mockk(relaxed = true) }
        }

        every { context.packageManager } returns packageManager
        every { context.contentResolver } returns contentResolver
        every { context.packageName } returns "com.nuvio.tv"
        every { context.getString(any<Int>()) } returns "Continue Watching"
        every { appIconManager.selectedEntry() } returns "com.nuvio.tv.launcher.AppIconOriginal"
        coEvery { prefs.getLogoKey() } returns "com.nuvio.tv.launcher.AppIconOriginal"
        manager = AndroidTvChannelManager(context, prefs, dagger.Lazy { appIconManager })
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `isSupported returns false on non-leanback device`() {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) } returns false
        assert(!manager.isSupported())
    }

    @Test
    fun `isSupported returns true on leanback device`() {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) } returns true
        assert(manager.isSupported())
    }

    @Test
    fun `isSupported returns false on Fire OS even with the leanback flag`() {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) } returns true
        every { packageManager.hasSystemFeature("amazon.hardware.fire_tv") } returns true
        assert(!manager.isSupported())
    }

    @Test
    fun `reconcile with nothing to show creates no channel`() = runTest {
        setupLeanback()
        coEvery { prefs.getChannelId() } returns null

        manager.reconcile(emptyList())

        verify(exactly = 0) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.query(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `reconcile is no-op on non-leanback device`() = runTest {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) } returns false
        manager.reconcile(listOf(fakeProgress("tt001", "movie")))
        verify(exactly = 0) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.update(any(), any(), any(), any()) }
        verify(exactly = 0) { contentResolver.delete(any(), any(), any()) }
    }

    @Test
    fun `reconcile inserts program when channel exists and no existing programs`() = runTest {
        setupLeanback()
        setupChannelExists()
        stubProgramQuery(existingRows = emptyMap())

        manager.reconcile(listOf(fakeProgress("tt001", "movie")))

        verify(exactly = 1) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.update(any(), any(), null, null) }
    }

    @Test
    fun `reconcile updates program that already exists in channel`() = runTest {
        setupLeanback()
        setupChannelExists()
        stubProgramQuery(existingRows = mapOf("tt001" to 99L))

        manager.reconcile(listOf(fakeProgress("tt001", "movie")))

        verify(exactly = 0) { contentResolver.insert(any(), any()) }
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
    }

    @Test
    fun `reconcile deletes program that is no longer in the list`() = runTest {
        setupLeanback()
        setupChannelExists()
        // Channel has tt002 but we reconcile with only tt001
        stubProgramQuery(existingRows = mapOf("tt002" to 77L))

        manager.reconcile(listOf(fakeProgress("tt001", "movie")))

        verify(exactly = 1) { contentResolver.delete(any(), null, null) }
        verify(exactly = 1) { contentResolver.insert(any(), any()) }
    }

    @Test
    fun `reconcile cleans up duplicate programs with the same key`() = runTest {
        setupLeanback()
        setupChannelExists()
        // Database has two rows with key "tt001" (row IDs 99L and 100L)
        val rows = listOf("tt001" to 99L, "tt001" to 100L)
        val cursor = mockk<Cursor>(relaxed = true) {
            var idx = -1
            every { moveToNext() } answers { idx++; idx < rows.size }
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID) } returns 0
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID) } returns 2
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID) } returns 1
            every { getLong(0) } answers { rows[idx].second }
            every { getLong(2) } returns channelId
            every { getString(1) } answers { rows[idx].first }
        }
        every {
            contentResolver.query(any(), match { it.size > 1 }, null, null, null)
        } returns cursor
        every { contentResolver.update(any(), any(), null, null) } returns 1
        every { contentResolver.delete(any(), null, null) } returns 1

        manager.reconcile(listOf(fakeProgress("tt001", "movie")))

        // Verify the first row (99L) was updated, and the second row (100L) was deleted
        verify(exactly = 1) { ContentUris.withAppendedId(any(), 99L) }
        verify(exactly = 1) { ContentUris.withAppendedId(any(), 100L) }
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
        verify(exactly = 1) { contentResolver.delete(any(), null, null) }
    }

    @Test
    fun `a row the launcher already holds is left alone after a restart`() {
        val values = mapOf<String, Any?>(
            "title" to "Test Title", "weight" to 2147483646, "poster_art_uri" to null,
            "last_playback_position_millis" to 61_000, "duration_millis" to 3_600_000
        )
        val stored = mapOf(
            "title" to "Test Title", "weight" to "2147483646", "poster_art_uri" to null,
            "last_playback_position_millis" to "60000", "duration_millis" to "3600000"
        )

        assertTrue(AndroidTvChannelManager.storedProgramMatches(values, stored))
    }

    @Test
    fun `a changed title, position or picture is written again`() {
        val stored = mapOf(
            "title" to "Test Title", "last_playback_position_millis" to "60000", "poster_art_uri" to null
        )

        assertFalse(AndroidTvChannelManager.storedProgramMatches(mapOf("title" to "Other"), stored))
        assertFalse(
            AndroidTvChannelManager.storedProgramMatches(mapOf("last_playback_position_millis" to 90_000), stored)
        )
        assertFalse(AndroidTvChannelManager.storedProgramMatches(mapOf("poster_art_uri" to "https://x/y.jpg"), stored))
        assertFalse(AndroidTvChannelManager.storedProgramMatches(mapOf("short_description" to "New"), stored))
        assertFalse(AndroidTvChannelManager.storedProgramMatches(mapOf("title" to "Test Title"), emptyMap()))
    }

    @Test
    fun `the synopsis is compared in the column preview programs keep it in`() {
        val columns = AndroidTvChannelManager.COMPARED_COLUMNS
        assertTrue(TvContractCompat.PreviewPrograms.COLUMN_SHORT_DESCRIPTION in columns)
        assertFalse("description" in columns)
        assertTrue(AndroidTvChannelManager.storedProgramMatches(
            mapOf("short_description" to "Same"), mapOf("short_description" to "Same")
        ))
        assertFalse(AndroidTvChannelManager.storedProgramMatches(
            mapOf("short_description" to "New episode"), mapOf("short_description" to "Old episode")
        ))
    }

    @Test
    fun `the engagement time is not compared`() {
        assertFalse("last_engagement_time_utc_millis" in AndroidTvChannelManager.COMPARED_COLUMNS)
    }

    @Test
    fun `a leftover channel of this app is removed once, the live one kept`() = runTest {
        setupLeanback()
        coEvery { prefs.getChannelId() } returns channelId
        val ids = listOf(channelId, 555L)
        val cursor = mockk<Cursor>(relaxed = true) {
            var idx = -1
            every { moveToFirst() } returns true
            every { moveToNext() } answers { idx++; idx < ids.size }
            every { getColumnIndex(TvContractCompat.Channels._ID) } returns 0
            every { getLong(0) } answers { ids[idx.coerceIn(0, ids.lastIndex)] }
        }
        every { contentResolver.query(any(), match { it.size == 1 }, null, null, null) } returns cursor
        every { contentResolver.delete(any(), null, null) } returns 1

        manager.ensureChannel()
        manager.ensureChannel()

        verify(exactly = 1) { TvContract.buildChannelUri(555L) }
        verify(exactly = 1) { contentResolver.delete(any(), null, null) }
    }

    @Test
    fun `every channel but the live one counts as a leftover`() {
        assertEquals(listOf(5L, 7L), AndroidTvChannelManager.leftoverChannels(listOf(5L, 9L, 7L, 5L), keep = 9L))
        assertEquals(emptyList<Long>(), AndroidTvChannelManager.leftoverChannels(listOf(9L), keep = 9L))
    }

    @Test
    fun `the held order follows the weight, highest first`() {
        val weights = mapOf("a" to "2147483645", "b" to "2147483647", "c" to null, "d" to "2147483646")
        assertEquals(listOf("b", "d", "a", "c"), AndroidTvChannelManager.heldOrder(weights))
    }

    @Test
    fun `the held places name what was read and how often it was corrected`() {
        val weights = mapOf("a" to "2147483645", "b" to null, "c" to "2147483647")
        val attempts = mapOf("a" to WeightAttempt(weight = Int.MAX_VALUE, tries = 2))
        assertEquals("2x2,none,0,new", AndroidTvChannelManager.heldWeights(listOf("a", "b", "c", "d"), weights, attempts))
    }

    @Test
    fun `a weight the provider kept from an older order is updated, then inserted fresh, then left`() {
        val first = Int.MAX_VALUE
        assertEquals(WeightFix.UPDATE, AndroidTvChannelManager.weightFix("2147483640", first, tries = 0))
        assertEquals(WeightFix.REINSERT, AndroidTvChannelManager.weightFix("2147483640", first, tries = 1))
        assertEquals(WeightFix.NONE, AndroidTvChannelManager.weightFix("2147483640", first, tries = 2))
        assertEquals(WeightFix.NONE, AndroidTvChannelManager.weightFix("2147483647", first, tries = 0))
        assertEquals(WeightFix.NONE, AndroidTvChannelManager.weightFix(null, first, tries = 0))
        assertEquals(WeightFix.NONE, AndroidTvChannelManager.weightFix("", first, tries = 0))
    }

    @Test
    fun `a second change of order starts again with an update`() {
        val done = WeightAttempt(weight = Int.MAX_VALUE, tries = 2)
        assertEquals(2, AndroidTvChannelManager.attemptsFor(done, Int.MAX_VALUE))
        assertEquals(0, AndroidTvChannelManager.attemptsFor(done, Int.MAX_VALUE - 3))
        assertEquals(0, AndroidTvChannelManager.attemptsFor(null, Int.MAX_VALUE))
    }

    private fun stubHeldWithOldWeight(rowIds: List<Long>) {
        fun cursor(): Cursor = mockk(relaxed = true) {
            var idx = -1
            every { moveToNext() } answers { idx++; idx < rowIds.size }
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID) } returns 0
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID) } returns 2
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID) } returns 1
            every { getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_WEIGHT) } returns 5
            every { getLong(0) } answers { rowIds[idx] }
            every { getLong(2) } returns channelId
            every { getString(1) } returns "tt001"
            every { getString(5) } returns "2147483640"
        }
        every { contentResolver.query(any(), match { it.size > 1 }, null, null, null) } answers { cursor() }
    }

    @Test
    fun `a program held with an old weight is updated, then inserted before the old row goes, then left`() = runTest {
        setupLeanback()
        setupChannelExists()
        stubHeldWithOldWeight(listOf(99L))
        every { contentResolver.insert(any(), any()) } returns mockk(relaxed = true)
        val item = fakeProgress("tt001", "movie")

        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
        verify(exactly = 0) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.delete(any(), null, null) }

        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
        verify(exactly = 1) { contentResolver.insert(any(), any()) }
        verify(exactly = 1) { contentResolver.delete(any(), null, null) }
        io.mockk.verifyOrder {
            contentResolver.insert(any(), any())
            contentResolver.delete(any(), null, null)
        }

        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
        verify(exactly = 1) { contentResolver.insert(any(), any()) }
        verify(exactly = 1) { contentResolver.delete(any(), null, null) }
    }

    @Test
    fun `a failed insert keeps the old row and tries again next time`() = runTest {
        setupLeanback()
        setupChannelExists()
        stubHeldWithOldWeight(listOf(99L))
        every { contentResolver.insert(any(), any()) } returns null
        val item = fakeProgress("tt001", "movie")

        manager.reconcile(listOf(item))
        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.delete(any(), null, null) }

        manager.reconcile(listOf(item))
        verify(exactly = 2) { contentResolver.insert(any(), any()) }
        verify(exactly = 0) { contentResolver.delete(any(), null, null) }
    }

    @Test
    fun `duplicate rows held with an old weight all go once the fresh row is in`() = runTest {
        setupLeanback()
        setupChannelExists()
        stubHeldWithOldWeight(listOf(99L, 100L))
        every { contentResolver.insert(any(), any()) } returns mockk(relaxed = true)
        val item = fakeProgress("tt001", "movie")

        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }
        verify(exactly = 1) { contentResolver.delete(any(), null, null) }

        manager.reconcile(listOf(item))
        verify(exactly = 1) { contentResolver.insert(any(), any()) }
        verify(exactly = 3) { contentResolver.delete(any(), null, null) }
    }

    @Test
    fun `every column is compared, not only the last one the values hand out`() {
        val row = mapOf<String, Any?>("title" to "Test Title", "weight" to 2147483646, "type" to 0)
        val values = AndroidTvChannelManager.comparedValues(androidValues(row))

        assertEquals(2147483646, values["weight"])
        assertEquals("Test Title", values["title"])
        assertEquals(AndroidTvChannelManager.COMPARED_COLUMNS.toSet(), values.keys)
        assertTrue(AndroidTvChannelManager.storedProgramMatches(values, storedRow("2147483646")))
        assertFalse(AndroidTvChannelManager.storedProgramMatches(values, storedRow("2147483647")))
    }

    @Test
    fun `a wrong order held at the first sync after a start is written again`() = runTest {
        val sent = listOf("a", "b", "c", "d", "e", "f", "g")
        val held = listOf("e", "d", "c", "b", "a", "g", "f")
        val stale = held.withIndex().associate { (index, key) -> key to (Int.MAX_VALUE - index).toString() }

        assertEquals(6, writesAfterStart(sent, stale))
        assertEquals(6, writesAfterStart(sent, sent.associateWith { Int.MAX_VALUE.toString() }))
        assertEquals(7, writesAfterStart(sent, sent.associateWith { null }))
    }

    @Test
    fun `a new title at the top moves every title below it`() = runTest {
        val sent = listOf("new", "a", "b", "c")
        val held = listOf("a", "b", "c").withIndex().associate { (index, key) -> key to (Int.MAX_VALUE - index).toString() }

        assertEquals(3, writesAfterStart(sent, held))
    }

    @Test
    fun `the right order held at the first sync after a start is left alone`() = runTest {
        val sent = listOf("a", "b", "c")
        val held = sent.withIndex().associate { (index, key) -> key to (Int.MAX_VALUE - index).toString() }

        assertEquals(0, writesAfterStart(sent, held))
    }

    // --- helpers ---

    /** Updates sent by a manager without fingerprints when the provider holds [held] and Arc sends [sent]. */
    private suspend fun writesAfterStart(sent: List<String>, held: Map<String, String?>): Int {
        setupLeanback()
        setupChannelExists()
        val columns = AndroidTvChannelManager.COMPARED_COLUMNS
        val rows = held.entries.toList()
        val cursor = mockk<Cursor>(relaxed = true) {
            var idx = -1
            every { moveToNext() } answers { idx++; idx < rows.size }
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID) } returns 100
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID) } returns 102
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID) } returns 101
            every { getColumnIndex(any()) } answers { columns.indexOf(firstArg<String>()) }
            every { getLong(100) } answers { idx + 1L }
            every { getLong(102) } returns channelId
            every { getString(101) } answers { rows[idx].key }
            columns.forEachIndexed { index, column ->
                every { isNull(index) } answers { storedRow(rows[idx].value)[column] == null }
                every { getString(index) } answers { storedRow(rows[idx].value)[column] }
            }
        }
        every { contentResolver.query(any(), match { it.size > 1 }, null, null, null) } returns cursor
        var updates = 0
        every { contentResolver.update(any(), any(), null, null) } answers { updates++; 1 }
        var built = 0
        mockkConstructor(PreviewProgram::class)
        every { anyConstructed<PreviewProgram>().toContentValues() } answers {
            androidValues(mapOf("title" to "Test Title", "weight" to Int.MAX_VALUE - built++, "type" to 0))
        }
        val fresh = AndroidTvChannelManager(context, prefs, dagger.Lazy { appIconManager })
        fresh.reconcile(sent.map { fakeProgress(it, "movie") })
        return updates
    }

    private fun storedRow(weight: String?): Map<String, String?> =
        AndroidTvChannelManager.COMPARED_COLUMNS.associateWith { null } +
            mapOf("title" to "Test Title", "weight" to weight, "type" to "0")

    /** Values the way Android keeps them: the entry set hands out one entry that moves along. */
    private fun androidValues(row: Map<String, Any?>): ContentValues {
        val keys = row.keys.toList()
        val entries = object : AbstractMutableSet<MutableMap.MutableEntry<String, Any?>>() {
            override val size: Int get() = keys.size
            override fun add(element: MutableMap.MutableEntry<String, Any?>): Boolean = throw UnsupportedOperationException()
            override fun iterator(): MutableIterator<MutableMap.MutableEntry<String, Any?>> = object : MutableIterator<MutableMap.MutableEntry<String, Any?>>,
                MutableMap.MutableEntry<String, Any?> {
                private var at = -1
                override fun hasNext() = at < keys.size - 1
                override fun next(): MutableMap.MutableEntry<String, Any?> { at++; return this }
                override fun remove(): Unit = throw UnsupportedOperationException()
                override val key: String get() = keys[at]
                override val value: Any? get() = row[keys[at]]
                override fun setValue(newValue: Any?): Any? = throw UnsupportedOperationException()
            }
        }
        val values = mockk<ContentValues>(relaxed = true)
        every { values.valueSet() } returns entries
        every { values.get(any<String>()) } answers { row[firstArg<String>()] }
        every { values.containsKey(any()) } answers { firstArg<String>() in row }
        return values
    }

    private fun setupLeanback() {
        every { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) } returns true
    }

    private fun setupChannelExists() {
        coEvery { prefs.getChannelId() } returns channelId
        val channelCursor = mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getLong(0) } returns channelId
        }
        every {
            contentResolver.query(any(), match { it.size == 1 }, null, null, null)
        } returns channelCursor
    }

    private fun stubProgramQuery(existingRows: Map<String, Long>) {
        val rows = existingRows.entries.toList()
        val cursor = mockk<Cursor>(relaxed = true) {
            var idx = -1
            every { moveToNext() } answers { idx++; idx < rows.size }
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID) } returns 0
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID) } returns 2
            every { getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID) } returns 1
            every { getLong(0) } answers { rows[idx].value }
            every { getLong(2) } returns channelId
            every { getString(1) } answers { rows[idx].key }
        }
        every {
            contentResolver.query(any(), match { it.size > 1 }, null, null, null)
        } returns cursor
    }

    private fun fakeProgress(contentId: String, contentType: String) = WatchProgress(
        contentId = contentId,
        contentType = contentType,
        name = "Test Title",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 300_000L,
        duration = 5_400_000L,
        lastWatched = System.currentTimeMillis()
    )

    @Test
    fun `a new synopsis rewrites the channel program, an unchanged one does not`() = runTest {
        setupLeanback()
        setupChannelExists()
        val item = fakeProgress("tt001", "movie")

        stubProgramQuery(existingRows = mapOf("tt001" to 99L))
        manager.reconcile(listOf(item), mapOf("tt001" to "First synopsis"))
        stubProgramQuery(existingRows = mapOf("tt001" to 99L))
        manager.reconcile(listOf(item), mapOf("tt001" to "First synopsis"))
        verify(exactly = 1) { contentResolver.update(any(), any(), null, null) }

        stubProgramQuery(existingRows = mapOf("tt001" to 99L))
        manager.reconcile(listOf(item), mapOf("tt001" to "Second synopsis"))
        verify(exactly = 2) { contentResolver.update(any(), any(), null, null) }
    }
}
