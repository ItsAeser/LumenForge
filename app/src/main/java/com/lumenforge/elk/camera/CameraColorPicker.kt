package com.lumenforge.elk.camera

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class CameraColorPicker(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var lastEmitMs = 0L

    fun bind(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        onColorSampled: (Int, Int, Int) -> Unit
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val camProvider = future.get()
            provider = camProvider
            val preview = Preview.Builder().build().apply {
                surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(executor) { image ->
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 65L) {
                        lastEmitMs = now
                        val yPlane = image.planes[0]
                        val uPlane = image.planes[1]
                        val vPlane = image.planes[2]
                        val cx = image.width / 2
                        val cy = image.height / 2
                        var rSum = 0; var gSum = 0; var bSum = 0; var count = 0

                        for (dy in -6..6 step 2) {
                            for (dx in -6..6 step 2) {
                                val x = (cx + dx).coerceIn(0, image.width - 1)
                                val y = (cy + dy).coerceIn(0, image.height - 1)
                                val yIdx = y * yPlane.rowStride + x * yPlane.pixelStride
                                val uIdx = (y / 2) * uPlane.rowStride + (x / 2) * uPlane.pixelStride
                                val vIdx = (y / 2) * vPlane.rowStride + (x / 2) * vPlane.pixelStride
                                if (yIdx >= yPlane.buffer.limit() ||
                                    uIdx >= uPlane.buffer.limit() ||
                                    vIdx >= vPlane.buffer.limit()
                                ) continue

                                val yVal = yPlane.buffer.get(yIdx).toInt() and 0xFF
                                val uVal = (uPlane.buffer.get(uIdx).toInt() and 0xFF) - 128
                                val vVal = (vPlane.buffer.get(vIdx).toInt() and 0xFF) - 128

                                val r = (yVal + 1.370705f * vVal).roundToInt().coerceIn(0, 255)
                                val g = (yVal - 0.337633f * uVal - 0.698001f * vVal).roundToInt().coerceIn(0, 255)
                                val b = (yVal + 1.732446f * uVal).roundToInt().coerceIn(0, 255)
                                rSum += r; gSum += g; bSum += b; count++
                            }
                        }
                        if (count > 0) onColorSampled(rSum / count, gSum / count, bSum / count)
                    }
                } finally {
                    image.close()
                }
            }

            runCatching {
                camProvider.unbindAll()
                camProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun unbind() {
        runCatching { provider?.unbindAll() }
    }

    fun shutdown() {
        unbind()
        executor.shutdown()
    }
}
