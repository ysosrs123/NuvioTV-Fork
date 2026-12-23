package com.nuvio.tv.data.mediaserver

/**
 * The servers of [source] that [target] does not have yet, added to [target]'s own without their sign-in: the
 * address and user stay, and the profile signs in itself, so removing a server in one profile never ends the other's session.
 * With [withSignIns] a server [target] has but is signed out of gets [source]'s sign-in.
 * Null when there is nothing to add. Ids are kept unless [target] already uses them.
 */
internal fun mergeCopiedServers(
    source: StoredServers,
    target: StoredServers,
    newId: (String) -> String,
    withSignIns: Boolean = false
): StoredServers? {
    val haveKeys = target.connections.mapTo(mutableSetOf()) { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
    val usedIds = target.connections.mapTo(mutableSetOf()) { it.id }
    val added = mutableListOf<ServerConnection>()
    val copiedTokens = mutableMapOf<String, String>()
    source.connections.forEach { connection ->
        val key = serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)
        if (key in haveKeys) {
            if (withSignIns) {
                val own = target.connections.firstOrNull { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) == key }
                val token = source.tokens[connection.credentialRef]
                if (own != null && token != null && target.tokens[own.credentialRef] == null) copiedTokens[own.credentialRef] = token
            }
            return@forEach
        }
        haveKeys += key
        val id = if (connection.id in usedIds) newId("c") else connection.id
        usedIds += id
        val credentialRef = newId("k")
        added += connection.copy(id = id, credentialRef = credentialRef)
        if (withSignIns) source.tokens[connection.credentialRef]?.let { copiedTokens[credentialRef] = it }
    }
    if (added.isEmpty() && copiedTokens.isEmpty()) return null
    val inherit = target.connections.isEmpty()
    return StoredServers(
        connections = target.connections + added,
        tokens = target.tokens + copiedTokens,
        pendingPush = target.pendingPush,
        syncedKeys = target.syncedKeys,
        syncEnabled = if (inherit) source.syncEnabled else target.syncEnabled,
        fullSourceText = if (inherit) source.fullSourceText else target.fullSourceText,
        showServerLogos = if (inherit) source.showServerLogos else target.showServerLogos
    )
}
