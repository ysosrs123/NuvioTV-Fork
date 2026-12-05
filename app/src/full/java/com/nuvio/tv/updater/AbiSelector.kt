package com.nuvio.tv.updater

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.nuvio.tv.core.util.ProcessLimits
import com.nuvio.tv.data.remote.dto.GitHubAssetDto

internal object AbiSelector {
    /**
     * The device's ABIs with the kind this install runs as first, so an update keeps the APK type that is
     * installed (a 32-bit install on a 64-bit box stays 32-bit).
     */
    fun installedFirst(
        deviceAbis: List<String>,
        is64Bit: Boolean = android.os.Process.is64Bit()
    ): List<String> {
        val (same, other) = deviceAbis.partition { it.contains("64") == is64Bit }
        return same + other
    }

    /**
     * Like [installedFirst], but a 32-bit install on a 64-bit box sold as 3 GB or more (over
     * [ProcessLimits.TWO_GB_CLASS_MAX_MB] reported) moves to the 64-bit APK.
     */
    fun forUpdate(deviceAbis: List<String>, is64Bit: Boolean, supports64Bit: Boolean, totalMb: Long): List<String> {
        val moveTo64Bit = !is64Bit && supports64Bit && totalMb > ProcessLimits.TWO_GB_CLASS_MAX_MB
        return installedFirst(deviceAbis, is64Bit || moveTo64Bit)
    }

    fun forThisDevice(context: Context): List<String> {
        val totalMb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem shr 20
        }.getOrDefault(0L)
        return forUpdate(
            deviceAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            is64Bit = android.os.Process.is64Bit(),
            supports64Bit = !Build.SUPPORTED_64_BIT_ABIS.isNullOrEmpty(),
            totalMb = totalMb
        )
    }

    fun chooseBestApkAsset(
        assets: List<GitHubAssetDto>,
        supportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()
    ): GitHubAssetDto? {
        // Only release/full artifacts from our workflow. Never guess an ABI or flavor.
        for (abi in supportedAbis) {
            assets.firstOrNull { it.name == "app-full-$abi-release.apk" }?.let { return it }
        }
        return assets.firstOrNull { it.name == "app-full-universal-release.apk" }
    }
}
