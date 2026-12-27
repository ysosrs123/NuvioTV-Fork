package com.nuvio.tv.core.share

import java.security.SecureRandom
import java.util.Locale

/**
 * The code typed by hand (`/w/4K7Q9M`), one per share. Wrong guesses are limited per device and overall. The alphabet
 * leaves out letters that look alike (0/O, 1/I/L), and typing is not case sensitive.
 */
class ShareShortAddress(random: SecureRandom) {
    val code: String = String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })
    private var wrong = 0
    private val wrongByDevice = HashMap<String, Int>()

    enum class Result { FOUND, WRONG, BLOCKED }

    @Synchronized fun check(typed: String, device: String): Result {
        if (wrong >= MAX_WRONG_TOTAL || (wrongByDevice[device] ?: 0) >= MAX_WRONG_PER_DEVICE) return Result.BLOCKED
        if (ShareLinkSigner.sameText(typed.uppercase(Locale.ROOT), code)) return Result.FOUND
        wrong++
        wrongByDevice[device] = (wrongByDevice[device] ?: 0) + 1
        return Result.WRONG
    }

    override fun toString() = "ShareShortAddress(withheld)"

    companion object {
        const val LENGTH = 6
        const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        const val MAX_WRONG_PER_DEVICE = 5
        const val MAX_WRONG_TOTAL = 30
    }
}
