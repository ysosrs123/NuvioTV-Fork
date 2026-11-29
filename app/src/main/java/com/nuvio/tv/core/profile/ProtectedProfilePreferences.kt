package com.nuvio.tv.core.profile

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Log
import javax.crypto.AEADBadTagException
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ProtectedProfilePreferences(
    context: Context,
    name: String,
    private val keyAlias: String
) {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    /** One lock per file: the backup screen makes its own instances of the same store. */
    private val lock = fileLocks.getOrPut(name) { Any() }

    fun read(profileId: Int): String? = synchronized(lock) {
        val key = "profile.$profileId"
        // One snapshot, so the marker and its pieces always come from the same write.
        val saved = preferences.all
        val value = saved[key] as? String ?: return@synchronized null
        try {
            val marker = ProtectedChunks.parseMarker(value)
            if (marker == null) {
                decrypt(value, "$keyAlias:$key").toString(Charsets.UTF_8)
            } else {
                ProtectedChunks.join(List(marker.count) { index ->
                    val piece = saved[ProtectedChunks.pieceKey(key, index)] as? String
                    requireNotNull(piece) { "missing piece" }
                    decrypt(piece, ProtectedChunks.pieceAad(keyAlias, key, index, marker))
                }).toString(Charsets.UTF_8)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Saved sign-in not read: ${error.javaClass.simpleName}")
            if (isPermanentCredentialFailure(error)) {
                val editor = preferences.edit().remove(key)
                removePieces(editor, key)
                if (!editor.commit()) throw IOException("Unable to clear protected credentials")
            }
            null
        }
    }

    private fun decrypt(stored: String, aad: String): ByteArray {
        val parts = stored.split('.', limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, decode(parts[0])))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(decode(parts[1]))
    }

    private fun encrypt(plain: ByteArray, aad: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plain)
        return "${encode(cipher.iv)}.${encode(encrypted)}"
    }

    private fun removePieces(editor: android.content.SharedPreferences.Editor, key: String) {
        val prefix = ProtectedChunks.pieceKey(key, 0).removeSuffix("0")
        preferences.all.keys.filter { it.startsWith(prefix) }.forEach(editor::remove)
    }

    fun write(profileId: Int, value: String?) = synchronized(lock) {
        val key = "profile.$profileId"
        val editor = preferences.edit()
        removePieces(editor, key)
        if (value == null) {
            editor.remove(key)
        } else {
            val pieces = ProtectedChunks.split(value.toByteArray(Charsets.UTF_8))
            if (pieces.size > ProtectedChunks.MAX_PIECES) throw IOException("Protected value too large to save")
            if (pieces.size == 1) {
                editor.putString(key, encrypt(pieces[0], "$keyAlias:$key"))
            } else {
                val marker = ProtectedChunks.Marker(pieces.size, ProtectedChunks.newWriteId())
                pieces.forEachIndexed { index, piece ->
                    editor.putString(
                        ProtectedChunks.pieceKey(key, index),
                        encrypt(piece, ProtectedChunks.pieceAad(keyAlias, key, index, marker))
                    )
                }
                editor.putString(key, marker.text())
            }
        }
        if (!editor.commit()) throw IOException("Unable to save protected credentials")
    }

    /** A value is saved for [profileId], whether or not it can be read right now. */
    fun contains(profileId: Int): Boolean = synchronized(lock) { preferences.contains("profile.$profileId") }

    fun clear() = synchronized(lock) {
        if (!preferences.edit().clear().commit()) throw IOException("Unable to clear protected credentials")
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private companion object {
        val fileLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    }

    private fun encode(value: ByteArray): String = Base64.encodeToString(value, Base64.NO_WRAP)
    private fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)
}

private const val TAG = "ProtectedPrefs"

/**
 * A long value (a list of 45 media servers, a big backup restore) is saved in pieces: some boxes' secure hardware
 * cannot encrypt or decrypt a large value in one go, and a failed read used to cost the whole list.
 */
internal object ProtectedChunks {
    const val PIECE_BYTES = 12 * 1024
    const val MAX_PIECES = 4096
    private const val MARKER = "pieces:"

    /** [count] pieces written together under [writeId]; the id is in every piece's AAD, so pieces of two writes never mix. */
    data class Marker(val count: Int, val writeId: String) {
        fun text(): String = "$MARKER$count:$writeId"
    }

    fun split(bytes: ByteArray, pieceBytes: Int = PIECE_BYTES): List<ByteArray> =
        if (bytes.size <= pieceBytes) listOf(bytes)
        else (bytes.indices step pieceBytes).map { bytes.copyOfRange(it, minOf(it + pieceBytes, bytes.size)) }

    fun join(pieces: List<ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream(pieces.sumOf { it.size })
        pieces.forEach(out::write)
        return out.toByteArray()
    }

    fun newWriteId(): String = java.util.UUID.randomUUID().toString().replace("-", "").take(16)

    /** The marker when [stored] is one; null for a value saved whole. */
    fun parseMarker(stored: String): Marker? {
        if (!stored.startsWith(MARKER)) return null
        val parts = stored.removePrefix(MARKER).split(':', limit = 2)
        val count = parts[0].toIntOrNull()
        require(count != null && count in 2..MAX_PIECES && parts.size == 2 && parts[1].isNotBlank()) { "bad marker" }
        return Marker(count, parts[1])
    }

    fun pieceKey(key: String, index: Int): String = "$key.piece.$index"

    fun pieceAad(alias: String, key: String, index: Int, marker: Marker): String =
        "$alias:$key#$index/${marker.count}@${marker.writeId}"
}

/** A one-off keystore error must not cost a sign-in: only a value that can never be read again is removed. */
internal fun isPermanentCredentialFailure(error: Exception): Boolean = when (error) {
    is IllegalArgumentException, is AEADBadTagException, is KeyPermanentlyInvalidatedException -> true
    else -> false
}
