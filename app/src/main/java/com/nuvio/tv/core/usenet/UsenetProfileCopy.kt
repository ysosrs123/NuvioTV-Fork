package com.nuvio.tv.core.usenet

import java.util.UUID

private const val MAX_PROVIDERS = 64
private const val MAX_INDEXERS = 20

/**
 * A profile with no providers or indexers takes the whole of [source]. Otherwise only the providers and
 * indexers [target] does not have yet are added, and its other choices stay. Null when there is nothing to add.
 */
internal fun mergeCopiedUsenet(
    source: UsenetSourceConfiguration,
    target: UsenetSourceConfiguration
): UsenetSourceConfiguration? {
    if (source.providers.isEmpty() && source.indexers.isEmpty()) return null
    if (target.providers.isEmpty() && target.indexers.isEmpty()) return source

    val providerKeys = target.providers.mapTo(mutableSetOf()) { it.copyKey() }
    val indexerKeys = target.indexers.mapTo(mutableSetOf()) { it.copyKey() }
    val providerIds = target.providers.mapTo(mutableSetOf()) { it.id }
    val indexerIds = target.indexers.mapTo(mutableSetOf()) { it.id }
    val providers = target.providers.toMutableList()
    val indexers = target.indexers.toMutableList()
    source.providers.forEach { provider ->
        if (providers.size >= MAX_PROVIDERS || !providerKeys.add(provider.copyKey())) return@forEach
        val id = if (provider.id in providerIds) UUID.randomUUID().toString() else provider.id
        providerIds += id
        providers += provider.copy(id = id)
    }
    source.indexers.forEach { indexer ->
        if (indexers.size >= MAX_INDEXERS || !indexerKeys.add(indexer.copyKey())) return@forEach
        val id = if (indexer.id in indexerIds) UUID.randomUUID().toString() else indexer.id
        indexerIds += id
        indexers += indexer.copy(id = id)
    }
    if (providers.size == target.providers.size && indexers.size == target.indexers.size) return null
    return target.copy(providers = providers, indexers = indexers)
}

private fun UsenetProvider.copyKey() = listOf(host.trim().lowercase(), port.toString(), username.trim()).joinToString("|")

private fun UsenetIndexer.copyKey() = listOf(apiUrl.trim().trimEnd('/').lowercase(), apiPath.trim()).joinToString("|")
