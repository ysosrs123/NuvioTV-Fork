package com.nuvio.tv.ui.brand

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.nuvio.tv.BuildConfig

/**
 * Whether an entrance may play on its own full-screen surface, or the still mark stands in. Mali-4xx GPUs run out
 * of graphics memory with that surface next to Home, and a box whose last surface entrance ended in a native crash
 * keeps the still mark until the app is updated. Every surface entrance asks here first and
 * reports [markStarted] and [markFinished].
 */
object IntroSurfaceGuard {
    enum class LastIntro { Clean, Unfinished }

    data class Decision(val surface: Boolean, val reason: String?)

    /** One stop of the app's own process, as the system keeps it. */
    data class Exit(val atMs: Long, val reason: Int, val status: Int)

    data class Gpu(val renderer: String, val vendor: String?)

    const val MaliUtgard = "mali_utgard"
    const val UnfinishedBefore = "unfinished_before"
    const val OldAndroid = "old_android"

    private const val Tag = "ArcIntro"
    private const val Preferences = "intro_surface"
    private const val KeyStarted = "started_version"
    private const val KeyStartedAt = "started_at"
    private const val KeyUnfinished = "unfinished_version"
    private const val KeyRenderer = "renderer"
    private const val KeyRendererBuild = "renderer_build"
    private const val KeyVendor = "vendor"
    private val UtgardRenderer = Regex("""Mali-[234]\d0""", RegexOption.IGNORE_CASE)
    private val Surface = Decision(true, null)
    private const val ExitHistory = 8
    /** Letting go of the surface can still crash just after the entrance has ended. */
    private const val FinishDelayMs = 1_500L
    /** SIGILL, SIGTRAP, SIGABRT, SIGBUS, SIGFPE, SIGSEGV and SIGSYS. */
    private val CrashSignals = setOf(4, 5, 6, 7, 8, 11, 31)
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var pendingFinish: Runnable? = null

    /** A renderer that cannot be read does not count against the surface; the unfinished check still covers it. */
    fun decide(renderer: String?, sdk: Int, last: LastIntro): Decision = when {
        sdk < Build.VERSION_CODES.M -> Decision(false, OldAndroid)
        renderer != null && UtgardRenderer.containsMatchIn(renderer) -> Decision(false, MaliUtgard)
        last == LastIntro.Unfinished -> Decision(false, UnfinishedBefore)
        else -> Surface
    }

    /** [startedVersion] is the version whose entrance was still playing when the app last [crashed], 0 for none. */
    fun lastIntro(startedVersion: Int, unfinishedVersion: Int, version: Int, crashed: Boolean = true): LastIntro {
        val unfinished = if (startedVersion != 0 && crashed) startedVersion else unfinishedVersion
        return if (unfinished == version) LastIntro.Unfinished else LastIntro.Clean
    }

    /**
     * Whether the app crashed natively after the entrance started at [startedAtMs]. A force stop or a kill by the system
     * is no crash. A box that keeps no [exits] at all cannot tell them apart, so there it counts as one.
     */
    fun crashedDuringIntro(startedAtMs: Long, exits: List<Exit>?): Boolean {
        if (exits.isNullOrEmpty()) return true
        val ended = exits.filter { it.atMs >= startedAtMs }.minByOrNull { it.atMs } ?: return false
        return ended.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            (ended.reason == ApplicationExitInfo.REASON_SIGNALED && ended.status in CrashSignals)
    }

    @Volatile private var decision: Decision? = null

    fun decision(context: Context): Decision = decision ?: synchronized(this) {
        decision ?: read(context.applicationContext).also { decision = it }
    }

    fun surfaceAllowed(context: Context): Boolean = decision(context).surface

    /** The GPU as last read for the intro check; never reads it anew. */
    fun cachedGpu(context: Context): Gpu? {
        val prefs = prefs(context)
        val renderer = prefs.getString(KeyRenderer, null)?.takeIf { it.isNotBlank() } ?: return null
        return Gpu(renderer, prefs.getString(KeyVendor, null)?.takeIf { it.isNotBlank() })
    }

    fun markStarted(context: Context) {
        decision(context)
        cancelPendingFinish()
        prefs(context).edit().putInt(KeyStarted, BuildConfig.VERSION_CODE).putLong(KeyStartedAt, System.currentTimeMillis()).apply()
    }

    /** Call on the main thread, like [markStarted]. [leavingApp] when the app goes to the background with the entrance up. */
    fun markFinished(context: Context, leavingApp: Boolean = false) {
        cancelPendingFinish()
        val app = context.applicationContext
        val finish = Runnable {
            pendingFinish = null
            prefs(app).edit().putInt(KeyStarted, 0).apply()
        }
        // Before Android 11 a kill in the background cannot be told from a crash, so leaving the app clears it at once.
        if (leavingApp && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return finish.run()
        pendingFinish = finish
        main.postDelayed(finish, FinishDelayMs)
    }

    private fun cancelPendingFinish() {
        pendingFinish?.let(main::removeCallbacks)
        pendingFinish = null
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(Preferences, Context.MODE_PRIVATE)

    private fun read(context: Context): Decision {
        val prefs = prefs(context)
        val started = prefs.getInt(KeyStarted, 0)
        val crashed = started != 0 && crashedDuringIntro(prefs.getLong(KeyStartedAt, 0L), ownExits(context))
        val last = lastIntro(started, prefs.getInt(KeyUnfinished, 0), BuildConfig.VERSION_CODE, crashed)
        if (started != 0) {
            Log.i(Tag, "last entrance did not finish, crashed=$crashed")
            prefs.edit().apply { if (crashed) putInt(KeyUnfinished, started) }.putInt(KeyStarted, 0).apply()
        }
        val renderer = if (prefs.getString(KeyRendererBuild, null) == Build.FINGERPRINT) {
            prefs.getString(KeyRenderer, null)
        } else {
            queryGpu()?.also {
                prefs.edit().putString(KeyRenderer, it.renderer).putString(KeyVendor, it.vendor)
                    .putString(KeyRendererBuild, Build.FINGERPRINT).apply()
            }?.renderer
        }
        return decide(renderer, Build.VERSION.SDK_INT, last).also {
            Log.i(Tag, "renderer=$renderer last=$last surface=${it.surface}${it.reason?.let { r -> " ($r)" } ?: ""}")
        }
    }

    private fun ownExits(context: Context): List<Exit>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName, 0, ExitHistory)
                ?.filter { it.processName == context.packageName }
                ?.map { Exit(it.timestamp, it.reason, it.status) }
        }.getOrNull()
    }

    private fun queryGpu(): Gpu? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return null
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        return try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attributes = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
            val config = configs[0] ?: return null
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) return null
            surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            GLES20.glGetString(GLES20.GL_RENDERER)?.let { Gpu(it, GLES20.glGetString(GLES20.GL_VENDOR)) }
        } catch (e: Exception) {
            Log.w(Tag, "renderer query failed", e)
            null
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
