package com.lumenforge.elk.screen

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ScreenSyncEngine(
    private val onRgbFrame: (Int, Int, Int) -> Unit,
    private val onProjectionStoppedBySystem: () -> Unit
) {
    private var handlerThread: HandlerThread? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var projection: MediaProjection? = null

    @Volatile var smoothingAlpha: Float = 0.22f
    private var smoothR = 0f
    private var smoothG = 0f
    private var smoothB = 0f
    private var lastSampleMs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop()
            onProjectionStoppedBySystem()
        }
    }

    fun start(mediaProjection: MediaProjection, densityDpi: Int) {
        stop()
        projection = mediaProjection
        val thread = HandlerThread("LumenScreenSync").apply { start() }
        handlerThread = thread
        val handler = Handler(thread.looper)

        mediaProjection.registerCallback(projectionCallback, handler)

        val width = 160
        val height = 90
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ rdr ->
            val image = rdr.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastSampleMs < 33L) return@setOnImageAvailableListener
                lastSampleMs = now

                val plane = image.planes[0]
                val buf = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride

                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var weightSum = 0f

                for (y in 0 until height step 3) {
                    val rowOffset = y * rowStride
                    for (x in 0 until width step 3) {
                        val idx = rowOffset + x * pixelStride
                        if (idx + 2 >= buf.limit()) continue
                        val r = buf.get(idx).toInt() and 0xFF
                        val g = buf.get(idx + 1).toInt() and 0xFF
                        val b = buf.get(idx + 2).toInt() and 0xFF

                        val maxC = max(r, max(g, b))
                        val minC = min(r, min(g, b))
                        val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
                        val weight = 0.2f + sat * sat * 2.5f
                        sumR += r * weight
                        sumG += g * weight
                        sumB += b * weight
                        weightSum += weight
                    }
                }

                val targetR = if (weightSum > 0f) sumR / weightSum else 0f
                val targetG = if (weightSum > 0f) sumG / weightSum else 0f
                val targetB = if (weightSum > 0f) sumB / weightSum else 0f

                val a = smoothingAlpha.coerceIn(0.05f, 0.6f)
                smoothR += a * (targetR - smoothR)
                smoothG += a * (targetG - smoothG)
                smoothB += a * (targetB - smoothB)
                onRgbFrame(
                    smoothR.roundToInt().coerceIn(0, 255),
                    smoothG.roundToInt().coerceIn(0, 255),
                    smoothB.roundToInt().coerceIn(0, 255)
                )
            } finally {
                image.close()
            }
        }, handler)

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "LumenAmbilight",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    fun stop() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        projection = null
        runCatching { handlerThread?.quitSafely() }
        handlerThread = null
    }
}
