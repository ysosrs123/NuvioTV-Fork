package com.nuvio.tv.data.mediaserver

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerListOrderTest {
    private val typeNames = mapOf("emby" to "Emby", "jellyfin" to "Jellyfin", "plex" to "Plex", "silo" to "Silo", "silo-native" to "Silo")
    private val typeName: (ServerConnection) -> String = { typeNames.getValue(it.providerId) }

    private fun connection(id: String, providerId: String, name: String, displayName: String? = null) =
        ServerConnection(
            id = id,
            providerId = providerId,
            name = name,
            address = "https://$id.example",
            remoteServerId = "s-$id",
            remoteUserId = "u-$id",
            userName = "viewer",
            credentialRef = "k-$id",
            displayName = displayName
        )

    @Test
    fun serversAreGroupedByTypeThenSortedByName() {
        val servers = listOf(
            connection("1", "plex", "zeta"),
            connection("2", "jellyfin", "Beta"),
            connection("3", "silo-native", "Den"),
            connection("4", "emby", "omega"),
            connection("5", "jellyfin", "alpha"),
            connection("6", "silo", "attic"),
            connection("7", "plex", "Alpha")
        )
        assertEquals(
            listOf("4", "5", "2", "7", "1", "6", "3"),
            servers.sortedByTypeThenName(Locale.ENGLISH, typeName).map { it.id }
        )
    }

    @Test
    fun aRenamedServerSortsByItsShownName() {
        val servers = listOf(
            connection("1", "plex", "Aardvark", displayName = "Zoo"),
            connection("2", "plex", "Middle"),
            connection("3", "plex", "Zebra", displayName = "  ")
        )
        assertEquals(listOf("2", "3", "1"), servers.sortedByTypeThenName(Locale.ENGLISH, typeName).map { it.id })
    }

    @Test
    fun longListsAreSortedAllTheWayThrough() {
        val servers = (60 downTo 1).map { n ->
            connection("c$n", if (n % 2 == 0) "jellyfin" else "emby", "Server %02d".format(n))
        }
        val sorted = servers.sortedByTypeThenName(Locale.ENGLISH, typeName)
        assertEquals((1..59 step 2).map { "c$it" } + (2..60 step 2).map { "c$it" }, sorted.map { it.id })
    }

    @Test
    fun accentedNamesSortNextToTheirPlainLetter() {
        val servers = listOf(
            connection("1", "plex", "Zulu"),
            connection("2", "plex", "Élan"),
            connection("3", "plex", "eagle"),
            connection("4", "plex", "Fable")
        )
        assertEquals(listOf("3", "2", "4", "1"), servers.sortedByTypeThenName(Locale.ENGLISH, typeName).map { it.id })
    }
}
