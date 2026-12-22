package com.nuvio.tv.launcher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Some Google TV builds (TCL among them) turn third-party Accessibility services off at boot,
 * which hands Home back to Google TV. With WRITE_SECURE_SETTINGS granted once over ADB:
 *
 *     adb shell pm grant <applicationId> android.permission.WRITE_SECURE_SETTINGS
 *
 * Nuvio puts [TvKeys] back on at boot and whenever it resumes, but only while the user has
 * launcher mode and the Home override switched on in Nuvio's settings.
 */
internal object AccessibilityRepair {
    private const val TAG = "AccessibilityRepair"

    fun canRepair(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Re-enables [TvKeys] if the user opted in and Android turned it off. True if it changed anything. */
    fun restore(c: Context): Boolean {
        if (!c.flag("home") || !c.flag("override") || !canRepair(c)) return false
        val component = ComponentName(c, TvKeys::class.java)
        val resolver = c.contentResolver
        return runCatching {
            val entries = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').filter { it.isNotBlank() }
            val present = entries.any { ComponentName.unflattenFromString(it) == component }
            val enabled = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (present && enabled) return@runCatching false
            if (!present) {
                Settings.Secure.putString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    (entries + component.flattenToString()).joinToString(":")
                )
            }
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "Re-enabled ${component.flattenToShortString()}")
            true
        }.onFailure { Log.w(TAG, "Could not re-enable the Accessibility service", it) }
            .getOrDefault(false)
    }
}
