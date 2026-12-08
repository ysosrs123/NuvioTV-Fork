package com.nuvio.tv.core.report

import android.os.Build
import com.nuvio.tv.BuildConfig

/**
 * Which app build and which firmware a report came from. The kernel release is split into short
 * pieces because the report relay removes any long run of mixed letters and digits.
 */
data class BuildIdentity(
    val commit: String,
    val versionName: String,
    val versionCode: Long,
    val fingerprint: String,
    val incremental: String,
    val securityPatch: String,
    val kernelRelease: String,
    val kernelBuild: List<String>
) {
    companion object {
        private const val MAX_KERNEL_TOKEN = 20
        private const val MAX_KERNEL_TOKENS = 12
        private val leadingVersion = Regex("^\\d+(\\.\\d+)*")

        fun of(
            commit: String?,
            versionName: String?,
            versionCode: Long,
            fingerprint: String?,
            incremental: String?,
            securityPatch: String?,
            kernel: String?
        ): BuildIdentity {
            val raw = kernel.orEmpty().trim()
            val release = leadingVersion.find(raw)?.value.orEmpty()
            val rest = raw.removePrefix(release)
            return BuildIdentity(
                commit = commit.orEmpty().trim().take(40),
                versionName = versionName.orEmpty().take(80),
                versionCode = versionCode,
                fingerprint = fingerprint.orEmpty().take(200),
                incremental = incremental.orEmpty().take(60),
                securityPatch = securityPatch.orEmpty().take(20),
                kernelRelease = release.take(MAX_KERNEL_TOKEN),
                kernelBuild = rest.split('-', ' ')
                    .filter { it.isNotBlank() }
                    .take(MAX_KERNEL_TOKENS)
                    .map { it.take(MAX_KERNEL_TOKEN) }
            )
        }

        fun read(): BuildIdentity = runCatching {
            of(
                commit = BuildConfig.GIT_COMMIT,
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                fingerprint = Build.FINGERPRINT,
                incremental = Build.VERSION.INCREMENTAL,
                securityPatch = Build.VERSION.SECURITY_PATCH,
                kernel = System.getProperty("os.version")
            )
        }.getOrElse { of(null, null, 0L, null, null, null, null) }
    }
}
