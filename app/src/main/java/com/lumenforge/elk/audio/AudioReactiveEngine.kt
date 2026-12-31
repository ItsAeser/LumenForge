package com.lumenforge.elk.audio

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
enum class AudioSourceMode(val label: String) {
    SYSTEM_AUDIO("System Audio (Internal)"),
    PHONE_MIC("Phone Microphone"),
    ONBOARD_MIC("Strip Onboard Mic")
}

@Serializable
enum class MusicReactMode(val label: String, val subtitle: String) {
    RAINBOW_DRIFT("Rainbow Wave Sync", "Smooth flowing rainbow that surges & jumps on every beat"),
    DROP_CASCADE("EDM Drop Rainbow", "Rapid hue shift + flash burst on heavy bass drops"),
    PHONK_PUNCH("Phonk / Hard Bass", "Deep dark idle exploding into neon crimson/cyan on kicks"),
    SPECTRAL_MIX("3-Band Color Mixer", "Blend Bass, Mid & High into custom RGB colors"),
    BEAT_FLASH("Kick Beat Strobe", "Snap to next palette color on every detected beat"),
    ENERGY_PULSE("Bass Pulse Glow", "Pulse chosen color brightness tightly with bass"),
    CENTROID_RAINBOW("Pitch Hue Tracker", "Map spectral brightness/pitch directly to hue"),
    VOCAL_AURA("Vocal Spotlight", "Warm base glow flaring brightly on 500-2000 Hz vocals"),
    CUSTOM_6BAND("6-Band Matrix", "Custom weight sliders for all 6 frequency bands")
}

@Serializable
data class MusicConfig(
    val source: AudioSourceMode = AudioSourceMode.PHONE_MIC,
    val mode: MusicReactMode = MusicReactMode.RAINBOW_DRIFT,
    val bassColorHex: Int = 0xFF003C,
    val midColorHex: Int = 0x00FF88,
    val highColorHex: Int = 0x2979FF,
    val beatThreshold: Float = 1.35f,
    val sensitivity: Float = 1.15f,
    val smoothingAttack: Float = 0.78f,
    val smoothingRelease: Float = 0.24f,
    val noiseGate: Float = 0.025f,
    val minBrightnessFloor: Float = 0.12f,
    val rainbowSpeed: Float = 1.2f,
    val autoMicFallbackOnLock: Boolean = true,
    val bandWeights: List<Float> = listOf(1.1f, 1.3f, 0.85f, 1.0f, 0.95f, 1.05f)
)

data class AudioTelemetry(
    val running: Boolean = false,
    val activeSource: AudioSourceMode = AudioSourceMode.PHONE_MIC,
    val bands: List<Float> = List(6) { 0f },
    val peaks: List<Float> = List(6) { 0f },
    val beatFlash: Boolean = false,
    val estimatedBpm: Int = 0,
    val drmSilenceWarning: Boolean = false,
    val outputRgb: Triple<Int, Int, Int> = Triple(0, 0, 0),
    val virtualStripColors: List<Int> = List(16) { 0x151A24 }
)

class AudioReactiveEngine(
    private val onRgbFrame: (Int, Int, Int) -> Unit
) {
    companion object {
        private const val SAMPLE_RATE = 44100
        private const val FFT_SIZE = 2048
        private const val HOP_SIZE = 1024
        private val BAND_RANGES = arrayOf(
            1..3,
            2..12,
            11..24,
            23..93,
            92..186,
            185..744
        )
        private val BEAT_PALETTE = listOf(
            Triple(255, 0, 76), Triple(0, 229, 255), Triple(255, 196, 0),
            Triple(162, 0, 255), Triple(0, 255, 128), Triple(255, 82, 0)
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null
    @Volatile private var config = MusicConfig()

    private val _telemetry = MutableStateFlow(AudioTelemetry())
    val telemetry: StateFlow<AudioTelemetry> = _telemetry.asStateFlow()

    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
    }
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val ringPcm = FloatArray(FFT_SIZE)

    fun updateConfig(newConfig: MusicConfig) {
        config = newConfig
    }

    @SuppressLint("MissingPermission")
    fun start(mediaProjection: MediaProjection? = null, sourceOverride: AudioSourceMode? = null): Boolean {
        stop()
        val chosenSource = sourceOverride ?: config.source
        if (chosenSource == AudioSourceMode.ONBOARD_MIC) return false

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(HOP_SIZE * 4)

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val recorder: AudioRecord? = runCatching {
            if (chosenSource == AudioSourceMode.SYSTEM_AUDIO &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                mediaProjection != null
            ) {
                val captureCfg = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBuf)
                    .setAudioPlaybackCaptureConfig(captureCfg)
                    .build()
            } else {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBuf)
                    .build()
            }
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder?.release()
            return false
        }

        captureJob = scope.launch {
            val readBuf = ShortArray(HOP_SIZE)
            val rollingPeaks = FloatArray(6) { 0.05f }
            val smoothBands = FloatArray(6) { 0f }
            val displayPeaks = FloatArray(6) { 0f }
            val bassHistory = FloatArray(172) { 0.05f }
            val beatTimes = ArrayDeque<Long>()
            var bassHistIdx = 0
            var lastBeatMs = 0L
            var beatColorIdx = 0
            var beatDecay = 0f
            var silentFrames = 0
            var rainbowHue = 0f

            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(readBuf, 0, HOP_SIZE)
                    if (read <= 0) continue

                    System.arraycopy(ringPcm, HOP_SIZE, ringPcm, 0, HOP_SIZE)
                    var sumSq = 0.0
                    for (i in 0 until read.coerceAtMost(HOP_SIZE)) {
                        val s = readBuf[i] / 32768.0f
                        ringPcm[HOP_SIZE + i] = s
                        sumSq += (s * s)
                    }
                    val rms = sqrt(sumSq / HOP_SIZE).toFloat()

                    if (chosenSource == AudioSourceMode.SYSTEM_AUDIO && rms < 0.0005f) {
                        silentFrames++
                    } else {
                        silentFrames = 0
                    }
                    val drmWarn = chosenSource == AudioSourceMode.SYSTEM_AUDIO && silentFrames > 108

                    for (i in 0 until FFT_SIZE) {
                        fftRe[i] = ringPcm[i] * hannWindow[i]
                        fftIm[i] = 0f
                    }
                    radix2Fft(fftRe, fftIm)

                    val cfg = config
                    val rawBands = FloatArray(6)
                    var weightedFreqSum = 0f
                    var magTotal = 1e-6f

                    for (b in 0 until 6) {
                        var sum = 0f
                        val range = BAND_RANGES[b]
                        for (k in range) {
                            val mag = hypot(fftRe[k], fftIm[k]) / (FFT_SIZE * 0.5f)
                            sum += mag
                            weightedFreqSum += mag * k
                            magTotal += mag
                        }
                        val avgMag = (sum / (range.last - range.first + 1)) * cfg.sensitivity
                        rollingPeaks[b] = maxOf(avgMag, rollingPeaks[b] * 0.995f, 0.015f)
                        val norm = if (rms < cfg.noiseGate) 0f else (avgMag / rollingPeaks[b]).coerceIn(0f, 1f)
                        rawBands[b] = norm
                        val alpha = if (norm > smoothBands[b]) cfg.smoothingAttack else cfg.smoothingRelease
                        smoothBands[b] = smoothBands[b] + alpha * (norm - smoothBands[b])
                        displayPeaks[b] = maxOf(smoothBands[b], (displayPeaks[b] - 0.022f).coerceAtLeast(0f))
                    }

                    val bassEnergy = (rawBands[0] * 0.42f + rawBands[1] * 0.58f)
                    val avgBass = bassHistory.average().toFloat().coerceAtLeast(0.05f)
                    bassHistory[bassHistIdx] = bassEnergy
                    bassHistIdx = (bassHistIdx + 1) % bassHistory.size

                    val nowMs = System.currentTimeMillis()
                    val isBeat = bassEnergy > avgBass * cfg.beatThreshold &&
                        bassEnergy > 0.34f &&
                        (nowMs - lastBeatMs) > 180L
                    if (isBeat) {
                        lastBeatMs = nowMs
                        beatColorIdx = (beatColorIdx + 1) % BEAT_PALETTE.size
                        beatDecay = 1.0f
                        beatTimes.addLast(nowMs)
                        while (beatTimes.size > 6) beatTimes.removeFirst()
                    } else {
                        beatDecay *= 0.85f
                    }

                    val estBpm = if (beatTimes.size >= 3) {
                        val spans = beatTimes.zipWithNext { a, b -> b - a }.filter { it in 280..1500 }
                        if (spans.isNotEmpty()) (60_000.0 / spans.average()).roundToInt().coerceIn(50, 210) else 0
                    } else 0

                    val driftDelta = (1.6f + smoothBands[1] * 5.0f + smoothBands[4] * 3.5f) * cfg.rainbowSpeed.coerceIn(0.2f, 3.0f)
                    rainbowHue = (rainbowHue + driftDelta + if (isBeat && (cfg.mode == MusicReactMode.DROP_CASCADE || cfg.mode == MusicReactMode.RAINBOW_DRIFT)) 32f else 0f) % 360f

                    val centroidBin = weightedFreqSum / magTotal
                    val (r, g, b) = computeRgb(cfg, smoothBands, beatColorIdx, beatDecay, centroidBin, rainbowHue)
                    onRgbFrame(r, g, b)

                    val stripPreview = List(16) { idx ->
                        val h = (rainbowHue + idx * 22.5f) % 360f
                        val bandIdx = (idx * 6 / 16).coerceIn(0, 5)
                        val v = (0.28f + smoothBands[bandIdx] * 0.72f + beatDecay * 0.2f).coerceIn(0.18f, 1f)
                        AndroidColor.HSVToColor(floatArrayOf(h, 1f, v)) and 0xFFFFFF
                    }

                    _telemetry.value = AudioTelemetry(
                        running = true,
                        activeSource = chosenSource,
                        bands = smoothBands.toList(),
                        peaks = displayPeaks.toList(),
                        beatFlash = isBeat,
                        estimatedBpm = estBpm,
                        drmSilenceWarning = drmWarn,
                        outputRgb = Triple(r, g, b),
                        virtualStripColors = stripPreview
                    )
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                _telemetry.value = AudioTelemetry(running = false, activeSource = chosenSource)
            }
        }
        return true
    }

    private fun computeRgb(
        cfg: MusicConfig,
        bands: FloatArray,
        beatColorIdx: Int,
        beatDecay: Float,
        centroidBin: Float,
        rainbowHue: Float
    ): Triple<Int, Int, Int> {
        val floor = cfg.minBrightnessFloor.coerceIn(0f, 0.5f)
        val bassC = unpackRgb(cfg.bassColorHex)
        val midC = unpackRgb(cfg.midColorHex)
        val highC = unpackRgb(cfg.highColorHex)

        return when (cfg.mode) {
            MusicReactMode.RAINBOW_DRIFT -> {
                val energy = (bands[0] * 0.3f + bands[1] * 0.4f + bands[3] * 0.2f + bands[5] * 0.1f).coerceIn(0f, 1f)
                val v = (floor + (1f - floor) * maxOf(energy, beatDecay * 0.9f)).coerceIn(0f, 1f)
                val argb = AndroidColor.HSVToColor(floatArrayOf(rainbowHue, 1f, v))
                Triple(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
            }
            MusicReactMode.DROP_CASCADE -> {
                val energy = maxOf(beatDecay, (bands[1] * 0.7f + bands[4] * 0.3f))
                val sat = if (beatDecay > 0.86f) 0.45f else 1f
                val v = (floor + (1f - floor) * energy).coerceIn(0f, 1f)
                val argb = AndroidColor.HSVToColor(floatArrayOf(rainbowHue, sat, v))
                Triple(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
            }
            MusicReactMode.PHONK_PUNCH -> {
                val punch = (beatDecay * 0.75f + bands[0] * 0.35f).coerceIn(0f, 1f)
                val hue = if (beatColorIdx % 2 == 0) 345f else 188f
                val v = (floor * 0.5f + punch * (1f - floor * 0.5f)).coerceIn(0f, 1f)
                val argb = AndroidColor.HSVToColor(floatArrayOf(hue, 1f, v))
                Triple(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
            }
            MusicReactMode.SPECTRAL_MIX -> {
                val bLvl = (bands[0] * 0.45f + bands[1] * 0.55f).coerceIn(0f, 1f)
                val mLvl = (bands[2] * 0.35f + bands[3] * 0.65f).coerceIn(0f, 1f)
                val hLvl = (bands[4] * 0.45f + bands[5] * 0.55f).coerceIn(0f, 1f)
                val r = ((bLvl * bassC.first + mLvl * midC.first + hLvl * highC.first) + floor * 40f).roundToInt()
                val g = ((bLvl * bassC.second + mLvl * midC.second + hLvl * highC.second) + floor * 40f).roundToInt()
                val b = ((bLvl * bassC.third + mLvl * midC.third + hLvl * highC.third) + floor * 40f).roundToInt()
                Triple(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
            }
            MusicReactMode.BEAT_FLASH -> {
                val (pr, pg, pb) = BEAT_PALETTE[beatColorIdx]
                val amp = (floor + (1f - floor) * beatDecay).coerceIn(0f, 1f)
                Triple((pr * amp).roundToInt(), (pg * amp).roundToInt(), (pb * amp).roundToInt())
            }
            MusicReactMode.ENERGY_PULSE -> {
                val energy = (bands[0] * 0.35f + bands[1] * 0.50f + bands[3] * 0.15f).coerceIn(0f, 1f)
                val amp = (floor + (1f - floor) * energy).coerceIn(0f, 1f)
                Triple(
                    (bassC.first * amp).roundToInt(),
                    (bassC.second * amp).roundToInt(),
                    (bassC.third * amp).roundToInt()
                )
            }
            MusicReactMode.CENTROID_RAINBOW -> {
                val hue = ((centroidBin / 180f) * 360f).coerceIn(0f, 359f)
                val energy = bands.maxOrNull()?.coerceIn(0f, 1f) ?: 0f
                val v = (floor + (1f - floor) * energy).coerceIn(0f, 1f)
                val argb = AndroidColor.HSVToColor(floatArrayOf(hue, 1f, v))
                Triple(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
            }
            MusicReactMode.VOCAL_AURA -> {
                val vocal = (bands[3] * 0.7f + bands[4] * 0.3f).coerceIn(0f, 1f)
                val base = (floor + bands[1] * 0.25f).coerceIn(0f, 1f)
                val r = (bassC.first * base + midC.first * vocal).roundToInt().coerceIn(0, 255)
                val g = (bassC.second * base + midC.second * vocal).roundToInt().coerceIn(0, 255)
                val b = (bassC.third * base + midC.third * vocal).roundToInt().coerceIn(0, 255)
                Triple(r, g, b)
            }
            MusicReactMode.CUSTOM_6BAND -> {
                val w = cfg.bandWeights
                val low = (bands[0] * w.getOrElse(0) { 1f } + bands[1] * w.getOrElse(1) { 1f }) * 0.55f
                val mid = (bands[2] * w.getOrElse(2) { 1f } + bands[3] * w.getOrElse(3) { 1f }) * 0.55f
                val hi = (bands[4] * w.getOrElse(4) { 1f } + bands[5] * w.getOrElse(5) { 1f }) * 0.55f
                Triple(
                    ((low * bassC.first + mid * midC.first + hi * highC.first) + floor * 35f).roundToInt().coerceIn(0, 255),
                    ((low * bassC.second + mid * midC.second + hi * highC.second) + floor * 35f).roundToInt().coerceIn(0, 255),
                    ((low * bassC.third + mid * midC.third + hi * highC.third) + floor * 35f).roundToInt().coerceIn(0, 255)
                )
            }
        }
    }

    private fun unpackRgb(rgb: Int): Triple<Int, Int, Int> =
        Triple((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)

    private fun radix2Fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = (-2.0 * PI / len).toFloat()
            val wLenRe = cos(ang.toDouble()).toFloat()
            val wLenIm = sin(ang.toDouble()).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
