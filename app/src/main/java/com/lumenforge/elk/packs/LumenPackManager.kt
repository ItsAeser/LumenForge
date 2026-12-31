package com.lumenforge.elk.packs

import android.content.Context
import android.net.Uri
import com.lumenforge.elk.audio.MusicConfig
import com.lumenforge.elk.audio.MusicReactMode
import com.lumenforge.elk.effects.KeyframeStep
import com.lumenforge.elk.protocol.ElkProtocol
import com.lumenforge.elk.protocol.FirmwareEffect
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LumenPack(
    val id: String = "pack_${System.currentTimeMillis()}",
    val name: String = "Custom Pack",
    val description: String = "",
    val author: String = "LumenForge",
    val version: Int = 1,
    val effects: List<PackEffect> = emptyList(),
    val musicPresets: List<PackMusicPreset> = emptyList(),
    val hexMacros: List<PackHexMacro> = emptyList(),
    val chipEffects: List<PackChipEffect> = emptyList()
)

@Serializable
data class PackEffect(
    val name: String,
    val subtitle: String = "Custom pack effect",
    val badge: String = "PACK",
    val type: String = "KEYFRAMES", // KEYFRAMES, RAINBOW_WAVE, STROBE, BREATHE, GRADIENT_SWEEP
    val speed: Float = 1.0f,
    val colors: List<String> = listOf("#FF0055", "#00E5FF"),
    val holdMs: Long = 500L,
    val transitionMs: Long = 500L
) {
    fun toKeyframes(): List<KeyframeStep> = colors.mapNotNull { hex ->
        parseColorHex(hex)?.let { rgb ->
            KeyframeStep(colorHex = rgb, holdMs = holdMs, transitionMs = transitionMs)
        }
    }.ifEmpty { listOf(KeyframeStep(0xFF0055, holdMs, transitionMs)) }
}

@Serializable
data class PackMusicPreset(
    val name: String,
    val subtitle: String = "Custom music preset",
    val baseMode: String = "CENTER_BURST",
    val bassColor: String = "#FF003C",
    val midColor: String = "#00FF88",
    val highColor: String = "#2979FF",
    val sensitivity: Float = 1.2f,
    val beatThreshold: Float = 1.35f,
    val rainbowSpeed: Float = 1.25f,
    val minBrightnessFloor: Float = 0.12f
) {
    fun toMusicConfig(current: MusicConfig): MusicConfig {
        val resolvedMode = runCatching { MusicReactMode.valueOf(baseMode.uppercase()) }
            .getOrDefault(current.mode)
        return current.copy(
            mode = resolvedMode,
            bassColorHex = parseColorHex(bassColor) ?: current.bassColorHex,
            midColorHex = parseColorHex(midColor) ?: current.midColorHex,
            highColorHex = parseColorHex(highColor) ?: current.highColorHex,
            sensitivity = sensitivity.coerceIn(0.3f, 3.0f),
            beatThreshold = beatThreshold.coerceIn(1.1f, 2.2f),
            rainbowSpeed = rainbowSpeed.coerceIn(0.2f, 3.0f),
            minBrightnessFloor = minBrightnessFloor.coerceIn(0.0f, 0.45f)
        )
    }
}

@Serializable
data class PackHexMacro(
    val name: String,
    val subtitle: String = "Raw BLE macro",
    val frames: List<String> = emptyList(),
    val delayMs: Long = 120L
) {
    fun parsedFrames(): List<ByteArray> = frames.mapNotNull { ElkProtocol.parseHexString(it) }
}

@Serializable
data class PackChipEffect(
    val name: String,
    val code: Int,
    val category: String = "Pack IC",
    val isMelkExtended: Boolean = true
) {
    fun toFirmwareEffect(): FirmwareEffect = FirmwareEffect(
        name = name,
        code = code.coerceIn(0, 0xFF),
        category = category,
        isMelkExtended = isMelkExtended
    )
}

fun parseColorHex(input: String): Int? {
    val clean = input.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
    return if (clean.length == 6) clean.toIntOrNull(16) else null
}

class LumenPackManager(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        isLenient = true
    }

    private val packsDir: File
        get() = File(context.filesDir, "lumen_packs").apply { mkdirs() }

    fun loadAllPacks(): List<LumenPack> {
        val files = packsDir.listFiles { f -> f.isFile && f.name.endsWith(".json", ignoreCase = true) }
            ?: return emptyList()
        return files.sortedBy { it.name.lowercase() }.mapNotNull { file ->
            runCatching { json.decodeFromString(LumenPack.serializer(), file.readText()) }.getOrNull()
        }
    }

    fun importFromUri(uri: Uri): Result<LumenPack> = runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
            ?: error("Could not read selected file")
        val parsed = json.decodeFromString(LumenPack.serializer(), raw)
        val safeId = parsed.id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "pack_${System.currentTimeMillis()}" }
        val normalized = parsed.copy(id = safeId)
        val outFile = File(packsDir, "$safeId.lumen.json")
        outFile.writeText(json.encodeToString(LumenPack.serializer(), normalized))
        normalized
    }

    fun deletePack(packId: String): Boolean {
        val safeId = packId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(packsDir, "$safeId.lumen.json")
        return file.exists() && file.delete()
    }
}
