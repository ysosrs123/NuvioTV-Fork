package com.nuvio.tv.core.network

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** A certificate the viewer allowed for one [site], although it isn't right. The site comes from [streamSite], never a full address. */
data class AllowedStreamCertificate(
    val fingerprint: String,
    val label: String,
    val site: String,
    val problem: CertificateProblem,
    val allowedAtMs: Long,
    val validUntilMs: Long
) {
    internal val key: Pair<String, String> get() = fingerprint to site

    override fun toString(): String = "AllowedStreamCertificate(withheld)"
}

/**
 * The certificates allowed on this box. The list isn't synced and isn't in the backup, so a restore never brings trust
 * along. Until it has been read it allows nothing, and what can't be read isn't allowed.
 */
class AllowedStreamCertificates internal constructor(
    private val read: () -> String?,
    private val write: (String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(context: Context) : this(
        read = { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) },
        write = { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, it).commit() }
    )

    private val changing = Mutex()
    private var loaded = false
    private val _entries = MutableStateFlow<List<AllowedStreamCertificate>>(emptyList())
    val entries: StateFlow<List<AllowedStreamCertificate>> = _entries.asStateFlow()

    @Volatile
    private var forgotten: Set<Pair<String, String>> = emptySet()

    /** Runs off the main thread after a certificate left the list. */
    @Volatile
    internal var onForgotten: () -> Unit = {}

    /**
     * The same certificate at another site is a new question: some server programs come with one certificate, its key
     * included, for everybody who installs them.
     */
    fun allows(fingerprint: String, host: String): Boolean {
        val sites = _entries.value.filter { it.fingerprint == fingerprint }
        return sites.isNotEmpty() && streamSite(host).let { site -> sites.any { it.site == site } }
    }

    /** Allowed earlier in this run of the app: a connection from that time proves nothing any more. */
    internal fun wasForgotten(fingerprint: String, host: String): Boolean =
        anyForgotten() && fingerprint to streamSite(host) in forgotten

    internal fun anyForgotten(): Boolean = forgotten.isNotEmpty()

    suspend fun load() {
        change { it }
    }

    /** False when the answer counts now but couldn't be saved. */
    suspend fun allow(certificate: AllowedStreamCertificate): Boolean = change { old ->
        (old.filterNot { it.key == certificate.key } + certificate).takeLast(MAX_ENTRIES)
    }

    suspend fun forget(certificate: AllowedStreamCertificate): Boolean = change { old -> old.filterNot { it.key == certificate.key } }

    private suspend fun change(edit: (List<AllowedStreamCertificate>) -> List<AllowedStreamCertificate>): Boolean =
        withContext(NonCancellable + io) {
            changing.withLock {
                if (!loaded) {
                    _entries.value = runCatching { parse(read()) }.getOrDefault(emptyList())
                    loaded = true
                }
                val before = _entries.value
                val after = edit(before)
                if (after == before) return@withLock true
                val kept = after.mapTo(mutableSetOf()) { it.key }
                val gone = before.map { it.key } - kept
                forgotten = forgotten + gone - kept
                _entries.value = after
                val saved = runCatching { write(format(after)) }.getOrDefault(false)
                if (gone.isNotEmpty()) onForgotten()
                saved
            }
        }

    internal companion object {
        const val FILE = "allowed_servers"
        const val MAX_ENTRIES = 100
        private const val KEY = "servers"
        private val FINGERPRINT = Regex("[0-9a-f]{64}")

        private fun parse(text: String?): List<AllowedStreamCertificate> =
            if (text == null) emptyList()
            else Json.parseToJsonElement(text).jsonArray.mapNotNull { runCatching { entry(it) }.getOrNull() }
                .distinctBy { it.key }.takeLast(MAX_ENTRIES)

        private fun entry(element: JsonElement): AllowedStreamCertificate {
            val item = element.jsonObject
            fun text(name: String) = item.getValue(name).jsonPrimitive.content
            return AllowedStreamCertificate(
                fingerprint = text("fingerprint").also { require(FINGERPRINT.matches(it)) },
                label = text("label"),
                site = text("site"),
                problem = CertificateProblem.valueOf(text("problem")),
                allowedAtMs = item.getValue("allowedAt").jsonPrimitive.long,
                validUntilMs = item.getValue("validUntil").jsonPrimitive.long
            )
        }

        private fun format(entries: List<AllowedStreamCertificate>): String = JsonArray(
            entries.map {
                JsonObject(
                    mapOf(
                        "fingerprint" to JsonPrimitive(it.fingerprint),
                        "label" to JsonPrimitive(it.label),
                        "site" to JsonPrimitive(it.site),
                        "problem" to JsonPrimitive(it.problem.name),
                        "allowedAt" to JsonPrimitive(it.allowedAtMs),
                        "validUntil" to JsonPrimitive(it.validUntilMs)
                    )
                )
            }
        ).toString()
    }
}
