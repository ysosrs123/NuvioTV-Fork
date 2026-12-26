package com.nuvio.tv.core.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Whose list was read from the account, for whoever then puts it on this box. */
internal data class AccountListRead(val profileId: Int, val userId: String)

private fun JsonElement.collectionId(): String? =
    ((this as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

/**
 * The account's collections with what was made on this box after them; null when that adds nothing. One that is in both
 * was made here and already sent, so the version here is the newer one.
 */
internal fun collectionsWithNewOnes(account: JsonArray, box: JsonArray): JsonArray? {
    val here = box.mapNotNull { item -> item.collectionId()?.let { it to item } }.toMap()
    val known = account.mapNotNull { it.collectionId() }.toSet()
    val joined = account.map { item -> here[item.collectionId()] ?: item } + here.filterKeys { it !in known }.values
    return JsonArray(joined).takeIf { it != account }
}
