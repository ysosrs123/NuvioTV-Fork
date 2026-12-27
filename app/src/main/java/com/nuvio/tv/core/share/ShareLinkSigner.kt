package com.nuvio.tv.core.share

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Signs the links of one share with a key that exists only while the share does. */
class ShareLinkSigner(random: SecureRandom) {
    private val key = ByteArray(32).also(random::nextBytes)

    fun query(id: String, endsAtSeconds: Long): String = "e=$endsAtSeconds&t=${sign(id, endsAtSeconds)}"

    fun verify(id: String, endsAt: String?, signature: String?, nowSeconds: Long): Boolean {
        val seconds = endsAt?.takeIf(NUMBER::matches)?.toLong() ?: return false
        if (signature == null || !SIGNATURE.matches(signature) || seconds <= nowSeconds) return false
        return sameText(sign(id, seconds), signature)
    }

    private fun sign(id: String, endsAtSeconds: Long): String {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(key, ALGORITHM))
        return hex(mac.doFinal("$id:$endsAtSeconds".toByteArray(Charsets.UTF_8)))
    }

    override fun toString() = "ShareLinkSigner(withheld)"

    companion object {
        private const val ALGORITHM = "HmacSHA256"
        private val NUMBER = Regex("[0-9]{1,15}")
        private val SIGNATURE = Regex("[0-9a-f]{64}")

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

        /** Takes the same time wherever the two differ. */
        fun sameText(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }
}
