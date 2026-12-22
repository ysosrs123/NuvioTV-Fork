package com.nuvio.tv.updater

internal data class SemanticVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val prerelease: List<String>
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        compareValues(major, other.major).takeIf { it != 0 }?.let { return it }
        compareValues(minor, other.minor).takeIf { it != 0 }?.let { return it }
        compareValues(patch, other.patch).takeIf { it != 0 }?.let { return it }

        if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
        if (prerelease.isEmpty()) return 1
        if (other.prerelease.isEmpty()) return -1

        val sharedSize = minOf(prerelease.size, other.prerelease.size)
        for (index in 0 until sharedSize) {
            comparePrereleaseIdentifier(
                prerelease[index],
                other.prerelease[index]
            ).takeIf { it != 0 }?.let { return it }
        }
        return compareValues(prerelease.size, other.prerelease.size)
    }

    private fun comparePrereleaseIdentifier(left: String, right: String): Int {
        val leftPre = numberWithPre.matchEntire(left)
        val rightPre = numberWithPre.matchEntire(right)
        if (leftPre != null || rightPre != null) {
            val leftNumber = leftPre?.groupValues?.get(1) ?: left
            val rightNumber = rightPre?.groupValues?.get(1) ?: right
            if (leftNumber.all(Char::isDigit) && rightNumber.all(Char::isDigit)) {
                comparePrereleaseIdentifier(leftNumber, rightNumber).takeIf { it != 0 }?.let { return it }
                if (leftPre == null) return 1
                if (rightPre == null) return -1
                return compareTag(leftPre.groupValues[2], rightPre.groupValues[2])
            }
        }
        val leftNumeric = left.all(Char::isDigit)
        val rightNumeric = right.all(Char::isDigit)

        if (leftNumeric && rightNumeric) {
            val normalizedLeft = left.trimStart('0').ifEmpty { "0" }
            val normalizedRight = right.trimStart('0').ifEmpty { "0" }
            compareValues(normalizedLeft.length, normalizedRight.length)
                .takeIf { it != 0 }
                ?.let { return it }
            return normalizedLeft.compareTo(normalizedRight)
        }
        if (leftNumeric) return -1
        if (rightNumeric) return 1
        // Fork suffixes such as beta-nt9 / beta-nt10 are numerically ordered.
        val forkSuffix = Regex("""^(.*-nt)([0-9]+)$""")
        val l = forkSuffix.matchEntire(left)
        val r = forkSuffix.matchEntire(right)
        if (l != null && r != null && l.groupValues[1] == r.groupValues[1]) {
            return comparePrereleaseIdentifier(l.groupValues[2], r.groupValues[2])
        }
        return left.compareTo(right)
    }

    private fun compareTag(left: String, right: String): Int {
        val l = taggedNumber.matchEntire(left)
        val r = taggedNumber.matchEntire(right)
        if (l != null && r != null && l.groupValues[1] == r.groupValues[1]) {
            return comparePrereleaseIdentifier(l.groupValues[2], r.groupValues[2])
        }
        return left.compareTo(right)
    }

    private companion object {
        /** A build name such as arc.8-pre1: release 8, with test build 1 coming before it. */
        val numberWithPre = Regex("""^([0-9]+)-([A-Za-z]+[0-9]*)$""")
        val taggedNumber = Regex("""^([A-Za-z]+)([0-9]+)$""")
    }
}

internal object VersionUtils {
    private val versionPattern = Regex(
        "^(\\d+)\\.(\\d+)\\.(\\d+)" +
            "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?" +
            "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$"
    )

    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun parse(raw: String?): SemanticVersion? {
        val match = versionPattern.matchEntire(normalize(raw)) ?: return null
        return SemanticVersion(
            major = match.groupValues[1].toLongOrNull() ?: return null,
            minor = match.groupValues[2].toLongOrNull() ?: return null,
            patch = match.groupValues[3].toLongOrNull() ?: return null,
            prerelease = match.groupValues[4]
                .takeIf(String::isNotEmpty)
                ?.split('.')
                .orEmpty()
        )
    }

    fun isPrerelease(raw: String?): Boolean = parse(raw)?.prerelease?.isNotEmpty() == true

    fun isRemoteNewer(
        remote: String?, local: String?, remoteCode: Long? = null, localCode: Long? = null
    ): Boolean {
        if (remoteCode != null && localCode != null) return remoteCode > localCode
        val remoteVersion = parse(remote) ?: return false
        val localVersion = parse(local) ?: return false
        return remoteVersion > localVersion
    }
}
