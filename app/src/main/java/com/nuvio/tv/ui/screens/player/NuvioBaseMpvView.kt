package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.util.AttributeSet
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import `is`.xyz.mpv.MPV

abstract class NuvioBaseMpvView(context: Context, attrs: AttributeSet?) : SurfaceView(context, attrs),
    SurfaceHolder.Callback {

    private val coreSlot = MpvCoreSlot(
        create = {
            // Work on the mpv worker uses a core it already holds; one made there would outlive its release.
            check(!MpvWorker.shared.isWorkerThread) { "No new mpv core on the mpv worker" }
            MPV(context)
        },
        onCreated = { onCoreCreated(it) },
    )

    val mpv: MPV
        get() = coreSlot.get()

    /** The running core, without starting one. */
    val mpvIfStarted: MPV?
        get() = coreSlot.ifStarted()

    /** Runs once for every new core, before anything else uses it. */
    protected open fun onCoreCreated(core: MPV) = Unit

    private var filePath: String? = null

    private var voInUse: String = "gpu"

    fun initialize(configDir: String, cacheDir: String) {
        mpv.setConfigDir(configDir)
        mpv.setCacheDir(cacheDir)
        initOptions()
        postInitOptions()
        mpv.setOptionString("force-window", "no")
        mpv.setOptionString("idle", "once")
        holder.addCallback(this)
        observeProperties()
    }

    fun destroy() {
        holder.removeCallback(this)
        coreSlot.detach()?.close()
    }

    /** Hands the running core over for closing elsewhere; the view starts a new one if asked again later. */
    protected fun detachCore(): MPV? = coreSlot.detach()

    protected abstract fun initOptions()
    protected abstract fun postInitOptions()
    protected abstract fun observeProperties()

    fun playFile(filePath: String) {
        this.filePath = filePath
    }

    fun setVo(vo: String) {
        voInUse = vo
        mpv.setOptionString("vo", vo)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val core = coreSlot.ifStarted() ?: return
        core.setPropertyString("android-surface-size", "${width}x$height")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val core = coreSlot.ifStarted() ?: return
        Log.w(TAG, "attaching surface")
        core.attachSurface(holder.surface)
        core.setOptionString("force-window", "yes")

        val pendingFile = filePath
        if (pendingFile != null) {
            core.command("loadfile", pendingFile)
            filePath = null
        } else {
            core.setPropertyString("vo", voInUse)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val core = coreSlot.ifStarted() ?: return
        Log.w(TAG, "detaching surface")
        core.setPropertyString("vo", "null")
        core.setPropertyString("force-window", "no")
        core.detachSurface()
    }

    companion object {
        private const val TAG = "mpv"
    }
}
