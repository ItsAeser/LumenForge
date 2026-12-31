package com.lumenforge.elk.effects

import android.graphics.Color as AndroidColor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
enum class SoftwareScene(val title: String, val subtitle: String) {
    RAINBOW_FLOW("Liquid Rainbow", "Smooth 360° HSV spectrum sweep"),
    AURORA("Aurora Borealis", "Organic emerald, teal & violet waves"),
    FIREPLACE("Cozy Fireplace", "Warm flickering amber embers"),
    OCEAN("Deep Ocean", "Slow turquoise & indigo tide swell"),
    CYBER_PULSE("Cyberpunk Pulse", "Neon magenta & cyan synthwave"),
    POLICE("Emergency Flash", "Alternating red/blue strobe burst"),
    SUNRISE_RAMP("Sunrise Wake (15 min)", "1800K ember to 5600K daylight"),
    SUNSET_SLEEP("Sunset Wind-Down (15 min)", "Warm fade to sleep-off"),
    POMODORO("Pomodoro Focus (25/5)", "Cool focus cyan -> warm break amber"),
    TAP_TEMPO("Tap-Tempo BPM Sync", "Flash custom palette locked to tapped BPM"),
    CUSTOM_TIMELINE("Custom Keyframe Studio", "Your own color sequence & transitions")
}

@Serializable
data class KeyframeStep(
    val colorHex: Int,
    val holdMs: Long = 800L,
    val transitionMs: Long = 600L
)

class CustomEffectEngine(
    private val onRgbFrame: (Int, Int, Int) -> Unit,
    private val onAutoPowerOff: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null

    @Volatile var speedMultiplier: Float = 1.0f
    @Volatile var bpm: Float = 120f
    @Volatile var customKeyframes: List<KeyframeStep> = listOf(
        KeyframeStep(0xFF0055, 500L, 700L),
        KeyframeStep(0x00E5FF, 500L, 700L),
        KeyframeStep(0x9D00FF, 500L, 700L)
    )

    fun start(scene: SoftwareScene) {
        stop()
        loopJob = scope.launch {
            val startMs = System.currentTimeMillis()
            var phase = 0f
            var emberTarget = 0.85f
            var emberCurrent = 0.85f

            while (isActive) {
                val now = System.currentTimeMillis()
                val elapsedSec = (now - startMs) / 1000f
                val step = 0.033f * speedMultiplier.coerceIn(0.15f, 4.0f)
                phase += step

                when (scene) {
                    SoftwareScene.RAINBOW_FLOW -> {
                        val hue = (phase * 48f) % 360f
                        emitHsv(hue, 1f, 1f)
                    }
                    SoftwareScene.AURORA -> {
                        val w1 = (sin(phase * 0.9) * 0.5 + 0.5).toFloat()
                        val w2 = (sin(phase * 1.45 + 1.3) * 0.5 + 0.5).toFloat()
                        val r = (w2 * 115f).roundToInt()
                        val g = (80f + w1 * 175f).roundToInt()
                        val b = (110f + (1f - w1) * 145f).roundToInt()
                        onRgbFrame(r, g, b)
                    }
                    SoftwareScene.FIREPLACE -> {
                        if (Random.nextFloat() < 0.28f) emberTarget = Random.nextFloat() * 0.55f + 0.45f
                        emberCurrent += (emberTarget - emberCurrent) * 0.35f
                        val r = (255f * emberCurrent).roundToInt()
                        val g = (92f * emberCurrent * emberCurrent).roundToInt()
                        val b = (8f * emberCurrent).roundToInt()
                        onRgbFrame(r, g, b)
                    }
                    SoftwareScene.OCEAN -> {
                        val tide = (sin(phase * 0.7) * 0.5 + 0.5).toFloat()
                        onRgbFrame(0, (60f + tide * 155f).roundToInt(), (140f + (1f - tide) * 115f).roundToInt())
                    }
                    SoftwareScene.CYBER_PULSE -> {
                        val t = (sin(phase * 2.2) * 0.5 + 0.5).toFloat()
                        val r = (255f * t).roundToInt()
                        val g = (40f + 190f * (1f - t)).roundToInt()
                        val b = (180f + 75f * t).roundToInt()
                        onRgbFrame(r, g, b)
                    }
                    SoftwareScene.POLICE -> {
                        val slot = ((phase * 12f).toInt()) % 6
                        when (slot) {
                            0, 2 -> onRgbFrame(255, 0, 0)
                            3, 5 -> onRgbFrame(0, 30, 255)
                            else -> onRgbFrame(0, 0, 0)
                        }
                    }
                    SoftwareScene.SUNRISE_RAMP -> {
                        val p = (elapsedSec / 900f).coerceIn(0f, 1f)
                        val r = (40f + 215f * p).roundToInt()
                        val g = (12f + 225f * p * p).roundToInt()
                        val b = (210f * p * p * p).roundToInt()
                        onRgbFrame(r, g, b)
                    }
                    SoftwareScene.SUNSET_SLEEP -> {
                        val p = (elapsedSec / 900f).coerceIn(0f, 1f)
                        val inv = 1f - p
                        onRgbFrame((255f * inv).roundToInt(), (110f * inv * inv).roundToInt(), (25f * inv * inv).roundToInt())
                        if (p >= 1f) {
                            onAutoPowerOff()
                            return@launch
                        }
                    }
                    SoftwareScene.POMODORO -> {
                        val cycleSec = elapsedSec % 1800f
                        if (cycleSec < 1500f) {
                            val breathe = (sin(phase * 0.5) * 0.08 + 0.92).toFloat()
                            onRgbFrame((35 * breathe).roundToInt(), (185 * breathe).roundToInt(), (255 * breathe).roundToInt())
                        } else {
                            val breathe = (sin(phase * 0.8) * 0.12 + 0.88).toFloat()
                            onRgbFrame((255 * breathe).roundToInt(), (150 * breathe).roundToInt(), (30 * breathe).roundToInt())
                        }
                    }
                    SoftwareScene.TAP_TEMPO -> {
                        val beatPeriodMs = 60_000f / bpm.coerceIn(40f, 220f)
                        val beatIdx = (elapsedSec * 1000f / beatPeriodMs).toLong()
                        val beatFrac = ((elapsedSec * 1000f) % beatPeriodMs) / beatPeriodMs
                        val decay = (1f - beatFrac).coerceIn(0.15f, 1f)
                        val steps = customKeyframes.ifEmpty { listOf(KeyframeStep(0xFF0055)) }
                        val color = steps[(beatIdx % steps.size).toInt()].colorHex
                        onRgbFrame(
                            (((color shr 16) and 0xFF) * decay).roundToInt(),
                            (((color shr 8) and 0xFF) * decay).roundToInt(),
                            ((color and 0xFF) * decay).roundToInt()
                        )
                    }
                    SoftwareScene.CUSTOM_TIMELINE -> {
                        val steps = customKeyframes
                        if (steps.isNotEmpty()) {
                            val totalMs = steps.sumOf { (it.holdMs + it.transitionMs).coerceAtLeast(50L) }
                            var cursor = (now - startMs) % totalMs
                            for (idx in steps.indices) {
                                val curr = steps[idx]
                                val next = steps[(idx + 1) % steps.size]
                                val segLen = (curr.holdMs + curr.transitionMs).coerceAtLeast(50L)
                                if (cursor < segLen) {
                                    val t = if (cursor <= curr.holdMs || curr.transitionMs <= 0L) {
                                        0f
                                    } else {
                                        val lin = (cursor - curr.holdMs).toFloat() / curr.transitionMs
                                        lin * lin * (3f - 2f * lin)
                                    }
                                    onRgbFrame(
                                        lerp((curr.colorHex shr 16) and 0xFF, (next.colorHex shr 16) and 0xFF, t),
                                        lerp((curr.colorHex shr 8) and 0xFF, (next.colorHex shr 8) and 0xFF, t),
                                        lerp(curr.colorHex and 0xFF, next.colorHex and 0xFF, t)
                                    )
                                    break
                                }
                                cursor -= segLen
                            }
                        }
                    }
                }
                delay(33L)
            }
        }
    }

    private fun emitHsv(h: Float, s: Float, v: Float) {
        val c = AndroidColor.HSVToColor(floatArrayOf(h, s, v))
        onRgbFrame(AndroidColor.red(c), AndroidColor.green(c), AndroidColor.blue(c))
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = (a + (b - a) * t).roundToInt().coerceIn(0, 255)

    fun stop() {
        loopJob?.cancel()
        loopJob = null
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
