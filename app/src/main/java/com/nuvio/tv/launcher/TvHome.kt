package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.nuvio.tv.MainActivity

internal val Context.tvPrefs get() = getSharedPreferences("local_tv_controls_v2", Context.MODE_PRIVATE)
internal fun Context.flag(key: String, fallback: Boolean = false) = tvPrefs.getBoolean(key, fallback)
internal fun Context.flagSet(key: String, value: Boolean) = tvPrefs.edit().putBoolean(key, value).apply()
internal fun Context.openTv(intent: Intent) = runCatching {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess
internal fun Context.tvSettings(action: String) {
    if (!openTv(Intent(action))) {
        Toast.makeText(this, "This TV does not expose that page. Open Android Settings.", Toast.LENGTH_LONG).show()
        openTv(Intent(Settings.ACTION_SETTINGS))
    }
}

internal object HomeMode {
    const val GO = "com.nuvio.tv.action.SHOW_HOME"
    val startup = HomeStartup()
    fun intent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    fun current(c: Context): String? {
        val pm = c.packageManager
        val selected = pm.resolveActivity(intent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo ?: return null
        return selected.packageName.takeIf { pkg ->
            pm.queryIntentActivities(intent(), PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo.packageName == pkg && it.activityInfo.name == selected.name
            }
        }
    }
    // A TV can grant ROLE_HOME and still resolve HOME to its higher-priority system
    // launcher. Always check the actual intent, including after a successful result.
    fun requestDefault(c: Context): Intent? {
        if (current(c) == c.packageName) return null
        if (Build.VERSION.SDK_INT >= 29) {
            val role = android.app.role.RoleManager.ROLE_HOME
            val roles = c.getSystemService(android.app.role.RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(role)) {
                if (roles.isRoleHeld(role)) return null
                return roles.createRequestRoleIntent(role)
            }
        }
        return Intent(Settings.ACTION_HOME_SETTINGS)
    }

    fun state(c: Context) = when {
        !c.flag("home") -> "Off"
        current(c) == c.packageName -> "Default Home"
        c.flag("override") && TvKeys.active != null -> "Accessibility override"
        else -> "Setup needed"
    }
    fun enable(c: Context, profile: Int) {
        val before = current(c)
        if (before != null && before != c.packageName) c.tvPrefs.edit().putString("prior", before).apply()
        if (!c.tvPrefs.contains("apps.$profile")) c.flagSet("apps.$profile", true)
        component(c, true)
        c.tvPrefs.edit().putBoolean("home", true).remove("restore").apply()
    }
    private fun component(c: Context, enabled: Boolean) {
        c.packageManager.setComponentEnabledSetting(ComponentName(c, TvHome::class.java),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)
    }
    fun disable(c: Context) {
        c.tvPrefs.edit().putBoolean("home", false).putBoolean("override", false).putBoolean("restore", true).apply()
        if (!finishRestore(c)) c.tvSettings(Settings.ACTION_HOME_SETTINGS)
    }
    fun finishRestore(c: Context): Boolean {
        if (!c.flag("restore")) return true
        val selected = current(c) ?: return false
        if (selected == c.packageName) return false
        component(c, false)
        c.flagSet("restore", false)
        return true
    }
    fun show(c: Context) {
        val target = c.packageManager.getLeanbackLaunchIntentForPackage(c.packageName) ?: Intent(c, MainActivity::class.java)
        target.action = GO
        target.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        c.openTv(target)
    }
}

class TvHome : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (flag("home")) HomeMode.show(this) else tvSettings(Settings.ACTION_HOME_SETTINGS)
        finish()
    }
}

// The accessibility service can bind after Android has already shown stock Home, but
// well before our BOOT_COMPLETED is delivered. These callbacks all run on main.
internal class HomeStartup {
    private var resumed = false
    private var triedService = false
    private var bootBroadcastAt: Long? = null

    fun onResume() { resumed = true }

    fun onServiceConnected(overridingHome: Boolean, bootEnabled: Boolean, uptimeMs: Long): Boolean {
        if (!overridingHome || !bootEnabled || resumed || triedService) return false
        // Slow TVs may deliver BOOT_COMPLETED before binding Accessibility. The
        // receiver's launch can be denied until that connection is established.
        val justBooted = bootBroadcastAt?.let { uptimeMs - it in 0 until BOOT_WINDOW_MS } == true
        if (uptimeMs >= BOOT_WINDOW_MS && !justBooted) return false
        triedService = true
        return true
    }

    // Android can silently deny a background launch. Keep the broadcast fallback
    // until an activity actually resumes, even if startActivity returned normally.
    fun onBootCompleted(homeEnabled: Boolean, bootEnabled: Boolean, isDefaultHome: Boolean,
        uptimeMs: Long = 0L): Boolean {
        val launch = homeEnabled && bootEnabled && !isDefaultHome && !resumed
        bootBroadcastAt = if (launch) uptimeMs else null
        return launch
    }

    companion object { const val BOOT_WINDOW_MS = 60_000L }
}

class TvBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val home = c.flag("home")
        if (HomeMode.startup.onBootCompleted(home, c.flag("boot", true),
                home && HomeMode.current(c) == c.packageName, SystemClock.elapsedRealtime()))
            HomeMode.show(c)
    }
}

class TvKeys : AccessibilityService() {
    companion object {
        internal val connected = kotlinx.coroutines.flow.MutableStateFlow(false)
        @Volatile internal var active: TvKeys? = null
            private set
    }
    private var stock: ComponentName? = null
    private var lastRedirect = -2000L
    private var lastWake = -3000L
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, name ->
        if (name == "home" || name == "override") configureOverride()
    }
    private fun configureOverride() {
        val intercept = flag("home") && flag("override")
        val selected = if (intercept) HomeMode.current(this) else null
        stock = selected?.takeUnless { it == packageName }?.let { pkg ->
            packageManager.resolveActivity(HomeMode.intent(), PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.takeIf { it.packageName == pkg }?.let { ComponentName(pkg, it.name) }
        }
        serviceInfo = serviceInfo.apply {
            eventTypes = if (stock != null) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0
            packageNames = stock?.let { arrayOf(it.packageName) }
            val filter = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            flags = if (intercept) flags or filter else flags and filter.inv()
        }
    }
    private fun redirect() {
        lastRedirect = SystemClock.elapsedRealtime()
        HomeMode.show(this)
    }
    private val wake = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            lastWake = SystemClock.elapsedRealtime()
            if (c.flag("home") && c.flag("wake") &&
                c.getSystemService(AudioManager::class.java)?.isMusicActive == false) HomeMode.show(c)
        }
    }
    override fun onServiceConnected() {
        if (active !== this) ContextCompat.registerReceiver(this, wake, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        active = this
        tvPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        configureOverride()
        if (flag(HOME_REPAIR_DISMISSED)) flagSet(HOME_REPAIR_DISMISSED, false)
        connected.value = true
        // stock is only set for an enabled Home override with a resolved external launcher.
        if (HomeMode.startup.onServiceConnected(stock != null, flag("boot", true), SystemClock.elapsedRealtime())) {
            redirect()
        }
    }
    override fun onDestroy() {
        tvPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        if (active === this) {
            active = null
            connected.value = false
            unregisterReceiver(wake)
        }
        super.onDestroy()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val launcher = stock ?: return
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.packageName != launcher.packageName || event.className != launcher.className ||
            !flag("home") || !flag("override")) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRedirect < 1200 || now - lastWake < 2500 || (now < HomeStartup.BOOT_WINDOW_MS && !flag("boot",true))) return
        if (HomeMode.current(this) == launcher.packageName) redirect() else configureOverride()
    }
    override fun onInterrupt() = Unit
    internal fun openDashboard(): Boolean {
        if (active !== this || !hasGoogleTvDashboard()) return false
        return openTvDashboard { action -> runCatching { performGlobalAction(action) }.getOrDefault(false) }
    }
    private var dashboardOpened = false
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME || !flag("home") || !flag("override")) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) dashboardOpened = false
            if (event.isLongPress && !dashboardOpened) dashboardOpened = openDashboard()
        } else if (event.action == KeyEvent.ACTION_UP) {
            if (!dashboardOpened && !event.isCanceled) redirect()
            dashboardOpened = false
        }
        return true
    }
}