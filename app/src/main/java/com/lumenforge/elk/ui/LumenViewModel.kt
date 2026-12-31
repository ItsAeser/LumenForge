package com.lumenforge.elk.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumenforge.elk.audio.AudioTelemetry
import com.lumenforge.elk.audio.MusicConfig
import com.lumenforge.elk.ble.ConnectedStripInfo
import com.lumenforge.elk.ble.ScannedStrip
import com.lumenforge.elk.data.HardwareScheduleConfig
import com.lumenforge.elk.data.PersistedAppState
import com.lumenforge.elk.data.SavedStripRecord
import com.lumenforge.elk.data.SettingsRepository
import com.lumenforge.elk.effects.KeyframeStep
import com.lumenforge.elk.effects.SoftwareScene
import com.lumenforge.elk.packs.LumenPack
import com.lumenforge.elk.packs.LumenPackManager
import com.lumenforge.elk.packs.PackChipEffect
import com.lumenforge.elk.packs.PackEffect
import com.lumenforge.elk.packs.PackHexMacro
import com.lumenforge.elk.packs.PackMusicPreset
import com.lumenforge.elk.protocol.ElkProtocol
import com.lumenforge.elk.protocol.FirmwareEffect
import com.lumenforge.elk.protocol.MelkMusicIcMode
import com.lumenforge.elk.protocol.OnboardMicEq
import com.lumenforge.elk.protocol.PerceptualColorEngine
import com.lumenforge.elk.protocol.PinOrder
import com.lumenforge.elk.protocol.StripCalibration
import com.lumenforge.elk.service.ActiveEngineMode
import com.lumenforge.elk.service.LumenForegroundService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LumenUiState(
    val persisted: PersistedAppState = PersistedAppState(),
    val scanned: List<ScannedStrip> = emptyList(),
    val isScanning: Boolean = false,
    val connected: Map<String, ConnectedStripInfo> = emptyMap(),
    val activeMode: ActiveEngineMode = ActiveEngineMode.STATIC,
    val liveColorHex: Int = 0x00D4FF,
    val audioTelemetry: AudioTelemetry = AudioTelemetry(),
    val logs: List<String> = emptyList(),
    val tapTempoBpm: Float = 120f,
    val fxSpeedPercent: Int = 55,
    val kelvinTemp: Int = 3500,
    val melkExplorerCode: Int = 0,
    val installedPacks: List<LumenPack> = emptyList(),
    val packStatusMessage: String? = null
)

class LumenViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsRepository(app)
    private val packManager = LumenPackManager(app)
    private var service: LumenForegroundService? = null
    private var bound = false
    private val tapTimestamps = mutableListOf<Long>()

    private var saveColorJob: Job? = null
    private var saveBrightnessJob: Job? = null
    private var saveMusicJob: Job? = null
    private var saveCalJob: Job? = null

    private val _ui = MutableStateFlow(LumenUiState())
    val ui: StateFlow<LumenUiState> = _ui.asStateFlow()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? LumenForegroundService.LocalBinder)?.service() ?: return
            service = svc
            bound = true
            observeService(svc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    init {
        viewModelScope.launch {
            settings.stateFlow.collect { saved ->
                _ui.update { it.copy(persisted = saved) }
            }
        }
        reloadPacks()
        val intent = Intent(app, LumenForegroundService::class.java)
        app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun observeService(svc: LumenForegroundService) {
        viewModelScope.launch { svc.bleHub.scannedDevices.collect { s -> _ui.update { it.copy(scanned = s) } } }
        viewModelScope.launch { svc.bleHub.isScanning.collect { f -> _ui.update { it.copy(isScanning = f) } } }
        viewModelScope.launch { svc.bleHub.connectedStrips.collect { m -> _ui.update { it.copy(connected = m) } } }
        viewModelScope.launch { svc.activeMode.collect { m -> _ui.update { it.copy(activeMode = m) } } }
        viewModelScope.launch { svc.liveColorHex.collect { c -> _ui.update { it.copy(liveColorHex = c) } } }
        viewModelScope.launch { svc.audioEngine.telemetry.collect { t -> _ui.update { it.copy(audioTelemetry = t) } } }
        viewModelScope.launch {
            svc.bleHub.logs.collect { line ->
                _ui.update { st ->
                    val next = st.logs.toMutableList()
                    next.add(line)
                    if (next.size > 40) next.removeAt(0)
                    st.copy(logs = next)
                }
            }
        }
    }

    fun reloadPacks() {
        _ui.update { it.copy(installedPacks = packManager.loadAllPacks()) }
    }

    fun importPack(uri: Uri) {
        packManager.importFromUri(uri)
            .onSuccess { pack ->
                _ui.update {
                    it.copy(
                        installedPacks = packManager.loadAllPacks(),
                        packStatusMessage = "Imported '${pack.name}' (${pack.effects.size} FX, ${pack.musicPresets.size} music, ${pack.hexMacros.size} macros, ${pack.chipEffects.size} chip FX)"
                    )
                }
            }
            .onFailure { err ->
                _ui.update { it.copy(packStatusMessage = "Import failed: ${err.message ?: "Invalid JSON pack"}") }
            }
    }

    fun deletePack(packId: String) {
        packManager.deletePack(packId)
        _ui.update { it.copy(installedPacks = packManager.loadAllPacks(), packStatusMessage = "Pack removed.") }
    }

    fun startPackEffect(effect: PackEffect) = service?.startPackEffect(effect)

    fun applyPackMusicPreset(preset: PackMusicPreset) {
        val nextCfg = preset.toMusicConfig(_ui.value.persisted.musicConfig)
        updateMusicConfig(nextCfg)
        _ui.update { it.copy(packStatusMessage = "Applied music preset: ${preset.name}") }
    }

    fun runPackHexMacro(macro: PackHexMacro) = service?.runHexMacro(macro)

    fun startPackChipEffect(fx: PackChipEffect) {
        service?.startFirmwareEffect(fx.toFirmwareEffect(), _ui.value.fxSpeedPercent)
    }

    fun startScan(showAll: Boolean) = service?.bleHub?.startScan(showAllDevices = showAll)
    fun stopScan() = service?.bleHub?.stopScan()

    fun connectStrip(strip: ScannedStrip) {
        val existing = _ui.value.persisted.savedStrips.firstOrNull { it.address == strip.address }
        val cal = existing?.calibration ?: StripCalibration(
            dialect = strip.inferredDialect,
            pacingIntervalMs = strip.inferredDialect.defaultPacingMs,
            controlSettleMs = strip.inferredDialect.defaultSettleMs
        )
        service?.ensureForegroundForBle()
        service?.bleHub?.connectStrip(strip.address, strip.name, cal)
        viewModelScope.launch {
            settings.update { st ->
                val filtered = st.savedStrips.filterNot { it.address == strip.address }
                st.copy(savedStrips = filtered + SavedStripRecord(strip.address, strip.name, cal, true))
            }
        }
    }

    fun disconnectStrip(address: String) {
        service?.bleHub?.disconnectStrip(address)
        viewModelScope.launch {
            settings.update { st ->
                st.copy(savedStrips = st.savedStrips.map {
                    if (it.address == address) it.copy(autoReconnect = false) else it
                })
            }
        }
    }

    fun updateCalibration(address: String, cal: StripCalibration) {
        service?.bleHub?.updateStripCalibration(address, cal)
        saveCalJob?.cancel()
        saveCalJob = viewModelScope.launch {
            delay(350)
            settings.update { st ->
                st.copy(savedStrips = st.savedStrips.map {
                    if (it.address == address) it.copy(calibration = cal) else it
                })
            }
        }
    }

    fun toggleGroup(address: String, included: Boolean) =
        service?.bleHub?.toggleGroupMembership(address, included)

    fun setPower(on: Boolean) = service?.setPower(on)

    fun setRgb(r: Int, g: Int, b: Int) {
        service?.setStaticRgb(r, g, b)
        val hex = (r shl 16) or (g shl 8) or b
        saveColorJob?.cancel()
        saveColorJob = viewModelScope.launch {
            delay(350)
            settings.update { it.copy(lastColorHex = hex) }
        }
    }

    fun setKelvin(kelvin: Int, sendNativeCct: Boolean = false) {
        _ui.update { it.copy(kelvinTemp = kelvin) }
        if (sendNativeCct) {
            val warmPct = ((7000 - kelvin).coerceIn(0, 5000) * 100) / 5000
            service?.bleHub?.broadcastControl({ ElkProtocol.setColorTemperatureCct(warmPct) }, "CCT ${kelvin}K")
        } else {
            val (r, g, b) = PerceptualColorEngine.kelvinToRgb(kelvin)
            setRgb(r, g, b)
        }
    }

    fun setBrightness(level: Float) {
        service?.setBrightness(level)
        saveBrightnessJob?.cancel()
        saveBrightnessJob = viewModelScope.launch {
            delay(300)
            settings.update { it.copy(brightness = level) }
        }
    }

    fun startPhoneMic() = service?.startPhoneMicMusic()
    fun startOnboardMic(eq: OnboardMicEq, sensitivity: Int) = service?.startOnboardMic(eq, sensitivity)
    fun startMelkIcMusic(mode: MelkMusicIcMode, sensitivity: Int) = service?.startMelkIcMusic(mode, sensitivity)

    fun updateMusicConfig(cfg: MusicConfig) {
        service?.updateMusicConfig(cfg)
        _ui.update { it.copy(persisted = it.persisted.copy(musicConfig = cfg)) }
        saveMusicJob?.cancel()
        saveMusicJob = viewModelScope.launch {
            delay(350)
            settings.update { it.copy(musicConfig = cfg) }
        }
    }

    fun stopDynamic() = service?.stopAllDynamicEngines()

    fun startSoftwareScene(scene: SoftwareScene) = service?.startSoftwareScene(scene)
    fun setSoftwareSpeed(mult: Float) { service?.effectEngine?.speedMultiplier = mult }

    fun startFirmwareEffect(effect: FirmwareEffect) {
        service?.startFirmwareEffect(effect, _ui.value.fxSpeedPercent)
    }

    fun setMelkExplorerCode(code: Int, sendImmediately: Boolean = true) {
        val c = code.coerceIn(0, 234)
        _ui.update { it.copy(melkExplorerCode = c) }
        if (sendImmediately) {
            service?.startRawFirmwareEffectCode(c, isMelkExtended = true, speedPercent = _ui.value.fxSpeedPercent)
        }
    }

    fun setFirmwareSpeed(speed: Int) {
        _ui.update { it.copy(fxSpeedPercent = speed) }
        service?.bleHub?.broadcastControl({ ElkProtocol.setEffectSpeed(speed, it) }, "FX Speed $speed")
    }

    fun recordTapTempo() {
        val now = System.currentTimeMillis()
        if (tapTimestamps.isNotEmpty() && now - tapTimestamps[tapTimestamps.lastIndex] > 2500L) {
            tapTimestamps.clear()
        }
        tapTimestamps.add(now)
        if (tapTimestamps.size > 6) tapTimestamps.removeAt(0)
        if (tapTimestamps.size >= 2) {
            val intervals = (1 until tapTimestamps.size).map { tapTimestamps[it] - tapTimestamps[it - 1] }
            val avgMs = intervals.average().coerceIn(270.0, 1500.0)
            val computedBpm = (60_000.0 / avgMs).toFloat()
            _ui.update { it.copy(tapTempoBpm = computedBpm) }
            service?.effectEngine?.bpm = computedBpm
        }
    }

    fun updateKeyframes(steps: List<KeyframeStep>) = service?.updateCustomKeyframes(steps)
    fun setCameraRgb(r: Int, g: Int, b: Int) = service?.setCameraStreamingRgb(r, g, b)
    fun setScreenSmoothing(alpha: Float) { service?.screenEngine?.smoothingAlpha = alpha }
    fun setShakeEnabled(enabled: Boolean) {
        service?.setShakeEnabled(enabled)
        viewModelScope.launch { settings.update { it.copy(shakeToShuffle = enabled) } }
    }

    fun syncClockNow() = service?.bleHub?.broadcastControl({ ElkProtocol.syncClock() }, "RTC Clock Sync")

    fun applyHardwareSchedule(cfg: HardwareScheduleConfig) {
        service?.bleHub?.broadcastControl({ ElkProtocol.syncClock() }, "Pre-Schedule RTC Sync")
        service?.bleHub?.broadcastControl(
            { ElkProtocol.setSchedule(cfg.onHour, cfg.onMinute, false, cfg.onDaysMask, cfg.onEnabled) },
            "Schedule ON"
        )
        service?.bleHub?.broadcastControl(
            { ElkProtocol.setSchedule(cfg.offHour, cfg.offMinute, true, cfg.offDaysMask, cfg.offEnabled) },
            "Schedule OFF"
        )
        viewModelScope.launch { settings.update { it.copy(schedule = cfg) } }
    }

    fun flashHardwarePinOrder(order: PinOrder, legacy08: Boolean) {
        service?.bleHub?.broadcastControl(
            { ElkProtocol.setHardwarePinOrder(order, legacy08) },
            "Flash Pin Order ${order.label}"
        )
    }

    fun sendRawHex(hex: String): Boolean {
        val bytes = ElkProtocol.parseHexString(hex) ?: return false
        service?.bleHub?.sendRawToAll(bytes)
        return true
    }

    override fun onCleared() {
        if (bound) {
            runCatching { getApplication<Application>().unbindService(connection) }
            bound = false
        }
        super.onCleared()
    }
}
