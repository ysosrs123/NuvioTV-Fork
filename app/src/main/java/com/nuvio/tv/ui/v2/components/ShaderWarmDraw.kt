package com.nuvio.tv.ui.v2.components

import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi

/** Draws [paints] once on a tiny surface nobody sees, so the GPU program behind each is built before a real pop-up. */
internal object ShaderWarmDraw {
    @RequiresApi(Build.VERSION_CODES.Q)
    fun draw(px: Int, paints: List<Paint>) {
        val reader = ImageReader.newInstance(px, px, PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val node = RenderNode("ShaderWarmDraw").apply { setPosition(0, 0, px, px) }
        val renderer = HardwareRenderer().apply { isOpaque = false }
        try {
            val canvas = node.beginRecording()
            paints.forEach { canvas.drawRect(0f, 0f, px.toFloat(), px.toFloat(), it) }
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            reader.acquireNextImage()?.close()
        } finally {
            renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }
}
