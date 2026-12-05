package com.nuvio.tv.data.repository

import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.oneRowPerServerFile
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StreamExactDuplicatesTest {

    private fun stream(
        name: String? = "The Tavern 4K",
        description: String? = "4K DV REMUX DTS 5.1\n60.9 Mbps 70.0 GB",
        url: String? = "https://tavern.example/play/abc",
        infoHash: String? = null,
        fileIdx: Int? = null,
        filename: String? = null,
        target: ServerPlaybackTarget? = null
    ) = Stream(
        name = name,
        title = null,
        description = description,
        url = url,
        ytId = null,
        infoHash = infoHash,
        fileIdx = fileIdx,
        externalUrl = null,
        behaviorHints = filename?.let { StreamBehaviorHints(null, null, null, null, filename = it) },
        addonName = "The Tavern",
        addonLogo = null,
        serverTarget = target
    )

    @Test
    fun `the same link sent twice is listed once`() {
        val first = stream()
        assertEquals(listOf(first), listOf(first, stream()).withoutExactDuplicates())
    }

    @Test
    fun `different links with the same text stay apart`() {
        val streams = listOf(stream(), stream(url = "https://tavern.example/play/def"))
        assertSame(streams, streams.withoutExactDuplicates())
    }

    @Test
    fun `the same link under another text stays apart`() {
        val streams = listOf(stream(), stream(description = "4K DV REMUX DTS 5.1\n[RD+] 60.9 Mbps 70.0 GB"))
        assertEquals(2, streams.withoutExactDuplicates().size)
    }

    @Test
    fun `the same torrent file is listed once and other files of it stay`() {
        val hash = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val streams = listOf(
            stream(url = null, infoHash = hash, fileIdx = 2),
            stream(url = null, infoHash = hash.lowercase(), fileIdx = 2),
            stream(url = null, infoHash = hash, fileIdx = 3)
        )
        assertEquals(listOf(2, 3), streams.withoutExactDuplicates().map { it.fileIdx })
    }

    @Test
    fun `a torrent without a file index is only joined by its file name`() {
        val hash = "abcdef0123456789abcdef0123456789abcdef01"
        val unnamed = listOf(stream(url = null, infoHash = hash), stream(url = null, infoHash = hash))
        assertEquals(2, unnamed.withoutExactDuplicates().size)
        val named = listOf(
            stream(url = null, infoHash = hash, filename = "Movie.2160p.mkv"),
            stream(url = null, infoHash = hash, filename = "Movie.2160p.mkv"),
            stream(url = null, infoHash = hash, filename = "Movie.1080p.mkv")
        )
        assertEquals(listOf("Movie.2160p.mkv", "Movie.1080p.mkv"), named.withoutExactDuplicates().map { it.behaviorHints?.filename })
    }

    @Test
    fun `entries without a link are never joined`() {
        val streams = listOf(stream(url = null), stream(url = null))
        assertSame(streams, streams.withoutExactDuplicates())
    }

    @Test
    fun `the same server version is listed once`() {
        val target = ServerPlaybackTarget(ServerItemRef("c1", "m1"), "f1")
        val streams = listOf(stream(url = null, target = target), stream(url = null, target = target.copy()))
        assertEquals(1, streams.withoutExactDuplicates().size)
    }

    @Test
    fun `a server file reached through two items is listed once`() {
        val viaRemembered = stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "remembered"), "f1"))
        val viaLookup = stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "looked-up"), "f1"))
        val otherFile = stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "looked-up"), "f2"))
        assertEquals(listOf(viaRemembered, otherFile), listOf(viaRemembered, viaLookup, otherFile).oneRowPerServerFile())
    }

    @Test
    fun `the same file id on two servers stays apart`() {
        val streams = listOf(
            stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "m1"), "f1")),
            stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c2", "m1"), "f1")),
            stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "m2"), null)),
            stream(url = null, target = ServerPlaybackTarget(ServerItemRef("c1", "m3"), null))
        )
        assertSame(streams, streams.oneRowPerServerFile())
    }
}
