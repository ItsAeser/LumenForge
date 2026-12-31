package com.lumenforge.elk.protocol

import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
enum class ElkDialect(
    val displayName: String,
    val defaultSettleMs: Long,
    val defaultPacingMs: Long,
    val supportsOnboardMic: Boolean,
    val supportsNativeBrightness: Boolean,
    val supportsAddressableIc: Boolean = false,
    val needsMelkInit: Boolean = false
) {
    STANDARD_BLEDOM("ELK-BLEDOM / BLEDDM", 80L, 33L, true, true, false),
    ELK_BLEDOB("ELK-BLEDOB (No Mic)", 100L, 40L, false, true, false),
    MELK_OA("MELK-OA / Magic Lantern IC", 80L, 33L, true, true, true, needsMelkInit = true),
    LEDBLE("LEDBLE / XROCKER", 80L, 40L, false, true, false),
    BJ_LED("BJ_LED (69 96)", 60L, 33L, false, false, false)
}

@Serializable
enum class PinOrder(val label: String, val format81Bytes: Triple<Int, Int, Int>, val format08Code: Int) {
    RGB("RGB", Triple(1, 2, 3), 1),
    RBG("RBG", Triple(1, 3, 2), 2),
    GRB("GRB", Triple(2, 1, 3), 3),
    GBR("GBR", Triple(2, 3, 1), 4),
    BRG("BRG", Triple(3, 1, 2), 5),
    BGR("BGR", Triple(3, 2, 1), 6);

    fun remap(r: Int, g: Int, b: Int): Triple<Int, Int, Int> = when (this) {
        RGB -> Triple(r, g, b)
        RBG -> Triple(r, b, g)
        GRB -> Triple(g, r, b)
        GBR -> Triple(g, b, r)
        BRG -> Triple(b, r, g)
        BGR -> Triple(b, g, r)
    }
}

@Serializable
enum class DimmingCurve(val label: String) {
    CIE_1931("CIE 1931 (Perceptual)"),
    GAMMA_2_5("Gamma 2.5 (Punchy)"),
    GAMMA_2_2("Gamma 2.2 (Balanced)"),
    LINEAR("Linear (Raw PWM)")
}

@Serializable
data class StripCalibration(
    val dialect: ElkDialect = ElkDialect.STANDARD_BLEDOM,
    val softwarePinOrder: PinOrder = PinOrder.RGB,
    val dimmingCurve: DimmingCurve = DimmingCurve.CIE_1931,
    val useSoftwareBrightness: Boolean = true,
    val rGain: Float = 1.0f,
    val gGain: Float = 1.0f,
    val bGain: Float = 1.0f,
    val pacingIntervalMs: Long = 33L,
    val controlSettleMs: Long = 80L
)

data class FirmwareEffect(
    val name: String,
    val code: Int,
    val category: String = "Classic",
    val isMelkExtended: Boolean = false
)

enum class OnboardMicEq(val label: String, val code: Int) {
    CLASSIC("Classic (7-Color Idle)", 0x80),
    SOFT("Soft (Dark Idle)", 0x81),
    DYNAMIC("Dynamic (Red Idle)", 0x82),
    DISCO("Disco (Strobe)", 0x83)
}

enum class MelkMusicIcMode(val label: String, val subtitle: String, val code: Int) {
    IC_RAINBOW_WAVE("IC Rainbow Wave", "Multi-color rainbow reacting to beats", 0x80),
    IC_SPECTRUM_FLOW("IC Spectrum Flow", "Rolling multi-LED color pulse", 0x81),
    IC_ENERGY_CHASE("IC Energy Chase", "Shooting color blocks on kicks", 0x82),
    IC_DISCO_PIXEL("IC Disco Pixels", "High-energy rainbow strobe scatter", 0x83),
    IC_SYMPHONY_GLOW("IC Symphony Glow", "Full-strip flowing EQ gradient", 0x84),
    IC_METEOR_BEAT("IC Meteor Beat", "Comet trails firing on bass drops", 0x85)
}

object ElkUuids {
    val SERVICE_FFF0: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val CHAR_FFF3_WRITE: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
    val CHAR_FFF4_NOTIFY: UUID = UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb")
    val CHAR_FFE1_WRITE: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    val CHAR_FFE9_WRITE: UUID = UUID.fromString("0000ffe9-0000-1000-8000-00805f9b34fb")
    val CHAR_EE01_WRITE: UUID = UUID.fromString("0000ee01-0000-1000-8000-00805f9b34fb")

    val PREFERRED_WRITE_UUIDS: List<UUID> = listOf(
        CHAR_FFF3_WRITE,
        CHAR_FFE1_WRITE,
        CHAR_FFE9_WRITE,
        CHAR_EE01_WRITE
    )
}

object ElkDeviceClassifier {
    private val KNOWN_PREFIXES = listOf(
        "ELK-BLE", "ELK-BTC", "ELK-BULB", "ELK-LAMPL", "ELK-HR",
        "MELK", "LEDBLE", "LED-", "LED LIGHT", "XROCKER", "XSL-",
        "BLEDDM", "BJ_LED", "JACKYLED", "DMRRBA"
    )

    fun isLikelyLedStrip(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val upper = name.uppercase()
        return KNOWN_PREFIXES.any { upper.startsWith(it) || upper.contains("BLEDOM") || upper.contains("BLEDOB") }
    }

    fun isEncryptedAsteriskVariant(name: String?): Boolean =
        name?.contains("ELK-*", ignoreCase = true) == true

    fun inferDialect(name: String?): ElkDialect {
        val upper = name.orEmpty().uppercase()
        return when {
            upper.contains("BLEDOB") -> ElkDialect.ELK_BLEDOB
            upper.startsWith("MELK") -> ElkDialect.MELK_OA
            upper.startsWith("LEDBLE") || upper.startsWith("XROCKER") -> ElkDialect.LEDBLE
            upper.startsWith("BJ_LED") -> ElkDialect.BJ_LED
            else -> ElkDialect.STANDARD_BLEDOM
        }
    }
}

object PerceptualColorEngine {
    private val cie1931Lut = IntArray(256) { i ->
        val l = (i / 255.0) * 100.0
        val y = if (l <= 8.0) l / 903.3 else ((l + 16.0) / 116.0).pow(3.0)
        (y * 255.0).roundToInt().coerceIn(0, 255)
    }

    private val gamma25Lut = IntArray(256) { i ->
        ((i / 255.0).pow(2.5) * 255.0).roundToInt().coerceIn(0, 255)
    }

    private val gamma22Lut = IntArray(256) { i ->
        ((i / 255.0).pow(2.2) * 255.0).roundToInt().coerceIn(0, 255)
    }

    fun mapChannel(value: Int, curve: DimmingCurve): Int {
        val clamped = value.coerceIn(0, 255)
        return when (curve) {
            DimmingCurve.CIE_1931 -> cie1931Lut[clamped]
            DimmingCurve.GAMMA_2_5 -> gamma25Lut[clamped]
            DimmingCurve.GAMMA_2_2 -> gamma22Lut[clamped]
            DimmingCurve.LINEAR -> clamped
        }
    }

    fun processRgb(
        r: Int,
        g: Int,
        b: Int,
        brightness01: Float,
        calibration: StripCalibration
    ): Triple<Int, Int, Int> {
        val effectiveSoftwareScale = calibration.useSoftwareBrightness || !calibration.dialect.supportsNativeBrightness
        val br = if (effectiveSoftwareScale) brightness01.coerceIn(0f, 1f) else 1f
        val rScaled = (r.coerceIn(0, 255) * br * calibration.rGain.coerceIn(0.1f, 1.0f)).roundToInt()
        val gScaled = (g.coerceIn(0, 255) * br * calibration.gGain.coerceIn(0.1f, 1.0f)).roundToInt()
        val bScaled = (b.coerceIn(0, 255) * br * calibration.bGain.coerceIn(0.1f, 1.0f)).roundToInt()

        val rOut = mapChannel(rScaled, calibration.dimmingCurve)
        val gOut = mapChannel(gScaled, calibration.dimmingCurve)
        val bOut = mapChannel(bScaled, calibration.dimmingCurve)

        return calibration.softwarePinOrder.remap(rOut, gOut, bOut)
    }

    fun kelvinToRgb(kelvin: Int): Triple<Int, Int, Int> {
        val temp = kelvin.coerceIn(1800, 7500) / 100.0
        val r = if (temp <= 66.0) 255.0 else (329.698727446 * (temp - 60.0).pow(-0.1332047592))
        val g = if (temp <= 66.0) {
            99.4708025861 * ln(temp) - 161.1195681661
        } else {
            288.1221695283 * (temp - 60.0).pow(-0.0755148492)
        }
        val b = when {
            temp >= 66.0 -> 255.0
            temp <= 19.0 -> 0.0
            else -> 138.5177312231 * ln(temp - 10.0) - 305.0447927307
        }
        return Triple(
            r.roundToInt().coerceIn(0, 255),
            g.roundToInt().coerceIn(0, 255),
            b.roundToInt().coerceIn(0, 255)
        )
    }
}

object ElkProtocol {
    val STANDARD_EFFECTS: List<FirmwareEffect> = listOf(
        FirmwareEffect("Jump 3-Color (RGB)", 0x87, "Jump"),
        FirmwareEffect("Jump 7-Color", 0x88, "Jump"),
        FirmwareEffect("Crossfade 3-Color", 0x89, "Fade"),
        FirmwareEffect("Crossfade 7-Color", 0x8A, "Fade"),
        FirmwareEffect("Pulse Red", 0x8B, "Pulse"),
        FirmwareEffect("Pulse Green", 0x8C, "Pulse"),
        FirmwareEffect("Pulse Blue", 0x8D, "Pulse"),
        FirmwareEffect("Pulse Yellow", 0x8E, "Pulse"),
        FirmwareEffect("Pulse Cyan", 0x8F, "Pulse"),
        FirmwareEffect("Pulse Magenta", 0x90, "Pulse"),
        FirmwareEffect("Pulse White", 0x91, "Pulse"),
        FirmwareEffect("Crossfade Red-Green", 0x92, "Fade"),
        FirmwareEffect("Crossfade Red-Blue", 0x93, "Fade"),
        FirmwareEffect("Crossfade Green-Blue", 0x94, "Fade"),
        FirmwareEffect("Strobe 7-Color", 0x95, "Strobe"),
        FirmwareEffect("Strobe Red", 0x96, "Strobe"),
        FirmwareEffect("Strobe Green", 0x97, "Strobe"),
        FirmwareEffect("Strobe Blue", 0x98, "Strobe"),
        FirmwareEffect("Strobe Yellow", 0x99, "Strobe"),
        FirmwareEffect("Strobe Cyan", 0x9A, "Strobe"),
        FirmwareEffect("Strobe Magenta", 0x9B, "Strobe"),
        FirmwareEffect("Strobe White", 0x9C, "Strobe")
    )

    val MELK_PRESET_EFFECTS: List<FirmwareEffect> = listOf(
        FirmwareEffect("Magic AutoPlay (All IC)", 0x00, "IC Rainbow", true),
        FirmwareEffect("Rainbow Running Forward", 0x01, "IC Rainbow", true),
        FirmwareEffect("Rainbow Running Reverse", 0x02, "IC Rainbow", true),
        FirmwareEffect("Rainbow Breathe Flow", 0x03, "IC Rainbow", true),
        FirmwareEffect("7-Color Meteor Forward", 0x04, "IC Meteor", true),
        FirmwareEffect("7-Color Meteor Reverse", 0x05, "IC Meteor", true),
        FirmwareEffect("Color Wave Cascade", 0x06, "IC Wave", true),
        FirmwareEffect("Neon Gradient Stream", 0x07, "IC Rainbow", true),
        FirmwareEffect("Dual Comet Chase", 0x08, "IC Meteor", true),
        FirmwareEffect("Curtain Open Flow", 0x0A, "IC Curtain", true),
        FirmwareEffect("Curtain Close Flow", 0x0B, "IC Curtain", true),
        FirmwareEffect("Rainbow Stacking", 0x0E, "IC Wave", true),
        FirmwareEffect("Meteor Trail Burst", 0x10, "IC Meteor", true),
        FirmwareEffect("Twinkling Rainbow Stars", 0x15, "IC Rainbow", true),
        FirmwareEffect("Fireball Surge", 0x1B, "IC Meteor", true),
        FirmwareEffect("Cyberpunk Laser Sweep", 0x22, "IC Wave", true),
        FirmwareEffect("RGB Pixel Bounce", 0x28, "IC Chase", true),
        FirmwareEffect("Ocean Wave Pixels", 0x30, "IC Wave", true),
        FirmwareEffect("Aurora Curtain IC", 0x38, "IC Curtain", true),
        FirmwareEffect("Rainbow Marquee Fast", 0x45, "IC Rainbow", true),
        FirmwareEffect("Confetti Pixel Pop", 0x52, "IC Chase", true),
        FirmwareEffect("Yellow Marquee", 0xCF, "IC Chase", true)
    )

    fun powerOn(dialect: ElkDialect): ByteArray = when (dialect) {
        ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x07, 0x04, 0xFF, 0x00, 0x01, 0x02, 0x01, 0xEF)
        ElkDialect.LEDBLE -> bytes(0x7E, 0x00, 0x04, 0x01, 0x00, 0x00, 0x00, 0x00, 0xEF)
        ElkDialect.BJ_LED -> bytes(0x69, 0x96, 0x02, 0x01, 0x01)
        ElkDialect.STANDARD_BLEDOM, ElkDialect.MELK_OA ->
            bytes(0x7E, 0x04, 0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00, 0xEF)
    }

    fun powerOff(dialect: ElkDialect): ByteArray = when (dialect) {
        ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x07, 0x04, 0x00, 0x00, 0x00, 0x02, 0x01, 0xEF)
        ElkDialect.LEDBLE -> bytes(0x7E, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0xEF)
        ElkDialect.BJ_LED -> bytes(0x69, 0x96, 0x02, 0x01, 0x00)
        ElkDialect.STANDARD_BLEDOM, ElkDialect.MELK_OA ->
            bytes(0x7E, 0x04, 0x04, 0x00, 0x00, 0x00, 0xFF, 0x00, 0xEF)
    }

    fun setRgb(r: Int, g: Int, b: Int, dialect: ElkDialect): ByteArray {
        val rc = r.coerceIn(0, 255)
        val gc = g.coerceIn(0, 255)
        val bc = b.coerceIn(0, 255)
        return when (dialect) {
            ElkDialect.BJ_LED -> bytes(0x69, 0x96, 0x05, 0x02, rc, gc, bc)
            ElkDialect.LEDBLE -> bytes(0x7E, 0x00, 0x05, 0x03, rc, gc, bc, 0x00, 0xEF)
            else -> bytes(0x7E, 0x07, 0x05, 0x03, rc, gc, bc, 0x10, 0xEF)
        }
    }

    fun setNativeBrightness(percent: Int, dialect: ElkDialect): ByteArray {
        val p = percent.coerceIn(0, 100)
        return when (dialect) {
            ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x04, 0x01, p, 0x01, 0xFF, 0x02, 0x01, 0xEF)
            ElkDialect.LEDBLE -> bytes(0x7E, 0x00, 0x01, p, 0x00, 0x00, 0x00, 0x00, 0xEF)
            else -> bytes(0x7E, 0x04, 0x01, p, 0x01, 0xFF, 0xFF, 0x00, 0xEF)
        }
    }

    fun setColorTemperatureCct(warmPercent: Int): ByteArray {
        val warm = warmPercent.coerceIn(0, 100)
        val cold = 100 - warm
        return bytes(0x7E, 0x06, 0x05, 0x02, warm, cold, 0xFF, 0x10, 0xEF)
    }

    fun setEffect(effect: FirmwareEffect, dialect: ElkDialect): ByteArray = when {
        effect.isMelkExtended -> bytes(0x7E, 0x05, 0x03, effect.code, 0x06, 0xFF, 0xFF, 0x00, 0xEF)
        dialect == ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x07, 0x03, effect.code, 0x03, 0xFF, 0xFF, 0x00, 0xEF)
        else -> bytes(0x7E, 0x00, 0x03, effect.code, 0x03, 0x00, 0x00, 0x00, 0xEF)
    }

    fun setEffectByRawCode(code: Int, isMelkExtended: Boolean, dialect: ElkDialect): ByteArray = when {
        isMelkExtended -> bytes(0x7E, 0x05, 0x03, code.coerceIn(0, 0xFF), 0x06, 0xFF, 0xFF, 0x00, 0xEF)
        dialect == ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x07, 0x03, code.coerceIn(0, 0xFF), 0x03, 0xFF, 0xFF, 0x00, 0xEF)
        else -> bytes(0x7E, 0x00, 0x03, code.coerceIn(0, 0xFF), 0x03, 0x00, 0x00, 0x00, 0xEF)
    }

    fun setEffectSpeed(speedPercent: Int, dialect: ElkDialect): ByteArray {
        val s = speedPercent.coerceIn(0, 100)
        return when (dialect) {
            ElkDialect.ELK_BLEDOB -> bytes(0x7E, 0x07, 0x02, s, 0xFF, 0xFF, 0xFF, 0x00, 0xEF)
            else -> bytes(0x7E, 0x04, 0x02, s, 0xFF, 0xFF, 0xFF, 0x00, 0xEF)
        }
    }

    fun setOnboardMicEnabled(enabled: Boolean): ByteArray =
        bytes(0x7E, 0x04, 0x07, if (enabled) 0x01 else 0x00, 0xFF, 0xFF, 0xFF, 0x00, 0xEF)

    fun setOnboardMicEq(eq: OnboardMicEq): ByteArray =
        bytes(0x7E, 0x05, 0x03, eq.code, 0x04, 0xFF, 0xFF, 0x00, 0xEF)

    fun setOnboardMicEqCode(code: Int): ByteArray =
        bytes(0x7E, 0x05, 0x03, code.coerceIn(0, 0xFF), 0x04, 0xFF, 0xFF, 0x00, 0xEF)

    fun setOnboardMicSensitivity(sensitivityPercent: Int): ByteArray =
        bytes(0x7E, 0x04, 0x06, sensitivityPercent.coerceIn(0, 100), 0xFF, 0xFF, 0xFF, 0x00, 0xEF)

    fun syncClock(now: ZonedDateTime = ZonedDateTime.now()): ByteArray =
        bytes(0x7E, 0x06, 0x83, now.hour, now.minute, now.second, now.dayOfWeek.value, 0x00, 0xEF)

    fun setSchedule(
        hour24: Int,
        minute: Int,
        turnOffAction: Boolean,
        weekdayBits: Int,
        enabled: Boolean
    ): ByteArray {
        val mask = if (enabled) (weekdayBits and 0x7F) or 0x80 else 0x00
        return bytes(
            0x7E, 0x08, 0x82,
            hour24.coerceIn(0, 23),
            minute.coerceIn(0, 59),
            0x00,
            if (turnOffAction) 0x01 else 0x00,
            mask,
            0xEF
        )
    }

    fun setHardwarePinOrder(order: PinOrder, useLegacy08Command: Boolean = false): ByteArray =
        if (useLegacy08Command) {
            bytes(0x7E, 0x00, 0x08, order.format08Code, 0x00, 0x00, 0x00, 0x00, 0xEF)
        } else {
            val (c1, c2, c3) = order.format81Bytes
            bytes(0x7E, 0x00, 0x81, c1, c2, c3, 0x00, 0x00, 0xEF)
        }

    fun melkInitSequence(): List<ByteArray> = listOf(
        syncClock(),
        bytes(0x7E, 0x04, 0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00, 0xEF)
    )

    fun parseHexString(input: String): ByteArray? {
        val clean = input.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    fun toHex(data: ByteArray): String =
        data.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }
}
