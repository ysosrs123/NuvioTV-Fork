package com.nuvio.tv.ui.brand

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.util.Log
import com.nuvio.tv.BuildConfig

/**
 * Whether an entrance may play on its own full-screen surface, or the still mark stands in. Mali-4xx GPUs run out
 * of graphics memory with that surface next to Home, and a box whose last surface entrance never finished (the app
 * died while it played) keeps the still mark until the app is updated. Every surface entrance asks here first and
 * reports [markStarted] and [markFinished].
 */
object IntroSurfaceGuard {
    enum class LastIntro { Clean, Unfinished }

    data class Decision(val surface: Boolean, val reason: String?)

    data class Gpu(val renderer: String, val vendor: String?)

    const val MaliUtgard = "mali_utgard"
    const val UnfinishedBefore = "unfinished_before"
    const val OldAndroid = "old_android"

    private const val Tag = "ArcIntro"
    private const val Preferences = "intro_surface"
    private const val KeyStarted = "started_version"
    private const val KeyUnfinished = "unfinished_version"
    private const val KeyRenderer = "renderer"
    private const val KeyRendererBuild = "renderer_build"
    private const val KeyVendor = "vendor"
    private val UtgardRenderer = Regex("""Mali-[234]\d0""", RegexOption.IGNORE_CASE)
    private val Surface = Decision(true, null)

    /** A renderer that cannot be read does not count against the surface; the unfinished check still covers it. */
    fun decide(renderer: String?, sdk: Int, last: LastIntro): Decision = when {
        sdk < Build.VERSION_CODES.M -> Decision(false, OldAndroid)
        renderer != null && UtgardRenderer.containsMatchIn(renderer) -> Decision(false, MaliUtgard)
        last == LastIntro.Unfinished -> Decision(false, UnfinishedBefore)
        else -> Surface
    }

    /** [startedVersion] is the version whose entrance was still playing when the app last stopped, 0 for none. */
    fun lastIntro(startedVersion: Int, unfinishedVersion: Int, version: Int): LastIntro {
        val unfinished = if (startedVersion != 0) startedVersion else unfinishedVersion
        return if (unfinished == version) LastIntro.Unfinished else LastIntro.Clean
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
        prefs(context).edit().putInt(KeyStarted, BuildConfig.VERSION_CODE).apply()
    }

    fun markFinished(context: Context) {
        prefs(context).edit().putInt(KeyStarted, 0).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(Preferences, Context.MODE_PRIVATE)

    private fun read(context: Context): Decision {
        val prefs = prefs(context)
        val started = prefs.getInt(KeyStarted, 0)
        val last = lastIntro(started, prefs.getInt(KeyUnfinished, 0), BuildConfig.VERSION_CODE)
        if (started != 0) prefs.edit().putInt(KeyUnfinished, started).putInt(KeyStarted, 0).apply()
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
