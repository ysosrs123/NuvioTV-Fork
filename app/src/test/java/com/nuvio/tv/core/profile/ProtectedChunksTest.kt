package com.nuvio.tv.core.profile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtectedChunksTest {
    @Test
    fun aShortValueStaysWhole() {
        val bytes = ByteArray(ProtectedChunks.PIECE_BYTES) { it.toByte() }
        assertEquals(1, ProtectedChunks.split(bytes).size)
    }

    @Test
    fun aLongValueSplitsAndJoinsBackExactly() {
        val text = (1..45).joinToString(",") { "{\"server\":$it,\"name\":\"Ünïcode box $it\",\"libraries\":[\"Films\",\"Shows\"]}" }.repeat(40)
        val bytes = text.toByteArray(Charsets.UTF_8)
        val pieces = ProtectedChunks.split(bytes)
        assertEquals((bytes.size + ProtectedChunks.PIECE_BYTES - 1) / ProtectedChunks.PIECE_BYTES, pieces.size)
        assertArrayEquals(bytes, ProtectedChunks.join(pieces))
        assertEquals(text, ProtectedChunks.join(pieces).toString(Charsets.UTF_8))
    }

    @Test
    fun theMarkerCarriesThePieceCountAndTheWrite() {
        val marker = ProtectedChunks.Marker(7, ProtectedChunks.newWriteId())
        assertEquals(marker, ProtectedChunks.parseMarker(marker.text()))
        assertNull(ProtectedChunks.parseMarker("aXY=.Y2lwaGVy"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aBrokenMarkerCountsAsUnreadable() {
        ProtectedChunks.parseMarker("pieces:1:abc")
    }

    @Test(expected = IllegalArgumentException::class)
    fun aMarkerWithoutItsWriteCountsAsUnreadable() {
        ProtectedChunks.parseMarker("pieces:3")
    }

    @Test
    fun piecesOfTwoWritesWithTheSameCountNeverShareAnAad() {
        val first = ProtectedChunks.Marker(3, ProtectedChunks.newWriteId())
        val second = ProtectedChunks.Marker(3, ProtectedChunks.newWriteId())
        assertNotEquals(
            ProtectedChunks.pieceAad("alias", "profile.1", 1, first),
            ProtectedChunks.pieceAad("alias", "profile.1", 1, second)
        )
    }

    @Test
    fun pieceKeysAreNotTakenForProfiles() {
        val key = ProtectedChunks.pieceKey("profile.1", 3)
        assertEquals("profile.1.piece.3", key)
        assertNull(key.removePrefix("profile.").toIntOrNull())
    }
}
