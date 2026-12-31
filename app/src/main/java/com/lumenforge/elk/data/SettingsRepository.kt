package com.lumenforge.elk.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lumenforge.elk.audio.MusicConfig
import com.lumenforge.elk.effects.KeyframeStep
import com.lumenforge.elk.protocol.StripCalibration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.lumenDataStore by preferencesDataStore(name = "lumenforge_prefs")

@Serializable
data class SavedStripRecord(
    val address: String,
    val name: String,
    val calibration: StripCalibration = StripCalibration(),
    val autoReconnect: Boolean = true
)

@Serializable
data class HardwareScheduleConfig(
    val onHour: Int = 18,
    val onMinute: Int = 30,
    val onDaysMask: Int = 0x7F,
    val onEnabled: Boolean = false,
    val offHour: Int = 23,
    val offMinute: Int = 30,
    val offDaysMask: Int = 0x7F,
    val offEnabled: Boolean = false
)

@Serializable
data class PersistedAppState(
    val savedStrips: List<SavedStripRecord> = emptyList(),
    val lastColorHex: Int = 0x00D4FF,
    val brightness: Float = 0.85f,
    val isPowerOn: Boolean = true,
    val shakeToShuffle: Boolean = false,
    val musicConfig: MusicConfig = MusicConfig(),
    val customKeyframes: List<KeyframeStep> = listOf(
        KeyframeStep(0xFF0055, 450L, 650L),
        KeyframeStep(0x00E5FF, 450L, 650L),
        KeyframeStep(0xA600FF, 450L, 650L)
    ),
    val schedule: HardwareScheduleConfig = HardwareScheduleConfig(),
    val favoriteSwatches: List<Int> = listOf(
        0xFF003C, 0xFF6D00, 0xFFD600, 0x00E676, 0x00E5FF, 0x2979FF, 0xAA00FF, 0xFFF4E0
    )
)

class SettingsRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val stateKey = stringPreferencesKey("app_state_v1")

    val stateFlow: Flow<PersistedAppState> = context.lumenDataStore.data.map { prefs ->
        prefs[stateKey]?.let { raw ->
            runCatching { json.decodeFromString<PersistedAppState>(raw) }.getOrNull()
        } ?: PersistedAppState()
    }

    suspend fun current(): PersistedAppState = stateFlow.first()

    suspend fun update(transform: (PersistedAppState) -> PersistedAppState) {
        context.lumenDataStore.edit { prefs ->
            val prev = prefs[stateKey]?.let {
                runCatching { json.decodeFromString<PersistedAppState>(it) }.getOrNull()
            } ?: PersistedAppState()
            prefs[stateKey] = json.encodeToString(transform(prev))
        }
    }
}
