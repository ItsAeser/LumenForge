package com.lumenforge.elk.service

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.lumenforge.elk.MainActivity
import com.lumenforge.elk.audio.AudioReactiveEngine
import com.lumenforge.elk.audio.AudioSourceMode
import com.lumenforge.elk.audio.MusicConfig
import com.lumenforge.elk.ble.BlePermissionGuard
import com.lumenforge.elk.ble.MultiStripBleHub
import com.lumenforge.elk.data.SettingsRepository
import com.lumenforge.elk.effects.CustomEffectEngine
import com.lumenforge.elk.effects.KeyframeStep
import com.lumenforge.elk.effects.SoftwareScene
import com.lumenforge.elk.packs.PackEffect
import com.lumenforge.elk.packs.PackHexMacro
import com.lumenforge.elk.protocol.ElkProtocol
import com.lumenforge.elk.protocol.FirmwareEffect
import com.lumenforge.elk.protocol.MelkMusicIcMode
import com.lumenforge.elk.protocol.OnboardMicEq
import com.lumenforge.elk.screen.ScreenSyncEngine
import com.lumenforge.elk.sensor.ShakeDetector
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ActiveEngineMode { STATIC, FIRMWARE_FX, SOFTWARE_FX, MUSIC_SYNC, SCREEN_SYNC, CAMERA_SYNC }

class LumenForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "lumenforge_live_channel"
        const val NOTIF_ID = 4201
        const val ACTION_ENSURE_CONNECTED = "com.lumenforge.elk.ACTION_ENSURE_CONNECTED"
        const val ACTION_TOGGLE_POWER = "com.lumenforge.elk.ACTION_TOGGLE_POWER"
        const val ACTION_STOP_SYNC = "com.lumenforge.elk.ACTION_STOP_SYNC"
        const val ACTION_PRESET_COLOR = "com.lumenforge.elk.ACTION_PRESET_COLOR"
        const val EXTRA_COLOR_HEX = "extra_color_hex"
        const val ACTION_START_PROJECTION = "com.lumenforge.elk.ACTION_START_PROJECTION"
        const val EXTRA_PROJ_CODE = "extra_proj_code"
        const val EXTRA_PROJ_DATA = "extra_proj_data"
        const val EXTRA_PROJ_FOR_SCREEN = "extra_proj_for_screen"

        @Volatile var liveInstance: LumenForegroundService? = null
            private set
    }

    inner class LocalBinder : Binder() {
        fun service(): LumenForegroundService = this@LumenForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var bleHub: MultiStripBleHub
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var audioEngine: AudioReactiveEngine
        private set
    lateinit var effectEngine: CustomEffectEngine
        private set
    lateinit var screenEngine: ScreenSyncEngine
        private set
    private lateinit var shakeDetector: ShakeDetector

    private var activeProjection: MediaProjection? = null
    private var currentBrightness = 0.85f
    private var currentPowerOn = true
    private var currentMusicConfig = MusicConfig()

    private val _activeMode = MutableStateFlow(ActiveEngineMode.STATIC)
    val activeMode: StateFlow<ActiveEngineMode> = _activeMode.asStateFlow()

    private val _liveColorHex = MutableStateFlow(0x00D4FF)
    val liveColorHex: StateFlow<Int> = _liveColorHex.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        liveInstance = this
        createNotificationChannel()
        bleHub = MultiStripBleHub(applicationContext)
        settings = SettingsRepository(applicationContext)

        audioEngine = AudioReactiveEngine { r, g, b ->
            _liveColorHex.value = (r shl 16) or (g shl 8) or b
            bleHub.broadcastStreamingRgb(r, g, b, currentBrightness)
        }
        effectEngine = CustomEffectEngine(
            onRgbFrame = { r, g, b ->
                _liveColorHex.value = (r shl 16) or (g shl 8) or b
                bleHub.broadcastStreamingRgb(r, g, b, currentBrightness)
            },
            onAutoPowerOff = { setPower(false) }
        )
        screenEngine = ScreenSyncEngine(
            onRgbFrame = { r, g, b ->
                _liveColorHex.value = (r shl 16) or (g shl 8) or b
                bleHub.broadcastStreamingRgb(r, g, b, currentBrightness)
            },
            onProjectionStoppedBySystem = {
                releaseProjection()
                if (_activeMode.value == ActiveEngineMode.SCREEN_SYNC) {
                    _activeMode.value = ActiveEngineMode.STATIC
                    promoteForeground(includeMic = false, includeProjection = false)
                }
            }
        )
        shakeDetector = ShakeDetector(applicationContext) {
            val hue = Random.nextFloat() * 360f
            val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            setStaticRgb(
                android.graphics.Color.red(argb),
                android.graphics.Color.green(argb),
                android.graphics.Color.blue(argb)
            )
        }

        serviceScope.launch {
            val saved = settings.current()
            currentBrightness = saved.brightness
            currentPowerOn = saved.isPowerOn
            _liveColorHex.value = saved.lastColorHex
            currentMusicConfig = saved.musicConfig
            audioEngine.updateConfig(saved.musicConfig)
            effectEngine.customKeyframes = saved.customKeyframes
            shakeDetector.setEnabled(saved.shakeToShuffle)
            if (BlePermissionGuard.hasConnectPermission(applicationContext)) {
                val autoTargets = saved.savedStrips.filter { it.autoReconnect }.take(4)
                if (autoTargets.isNotEmpty()) {
                    ensureForegroundForBle()
                    autoTargets.forEach { strip ->
                        bleHub.connectStrip(strip.address, strip.name, strip.calibration)
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENSURE_CONNECTED -> promoteForeground(includeMic = false, includeProjection = false)
            ACTION_TOGGLE_POWER -> {
                promoteForeground(includeMic = false, includeProjection = false)
                setPower(!currentPowerOn)
            }
            ACTION_STOP_SYNC -> {
                stopAllDynamicEngines()
                promoteForeground(includeMic = false, includeProjection = false)
            }
            ACTION_PRESET_COLOR -> {
                promoteForeground(includeMic = false, includeProjection = false)
                val hex = intent.getIntExtra(EXTRA_COLOR_HEX, 0x00D4FF)
                setPower(true)
                setStaticRgb((hex shr 16) and 0xFF, (hex shr 8) and 0xFF, hex and 0xFF)
            }
            ACTION_START_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJ_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJ_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJ_DATA)
                }
                val forScreen = intent.getBooleanExtra(EXTRA_PROJ_FOR_SCREEN, false)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startMediaProjectionFlow(resultCode, data, forScreen)
                } else {
                    promoteForeground(includeMic = false, includeProjection = false)
                }
            }
            else -> promoteForeground(includeMic = false, includeProjection = false)
        }
        return START_STICKY
    }

    fun ensureForegroundForBle() {
        if (!BlePermissionGuard.hasConnectPermission(applicationContext)) return
        val intent = Intent(this, LumenForegroundService::class.java).setAction(ACTION_ENSURE_CONNECTED)
        runCatching { ContextCompat.startForegroundService(this, intent) }
    }

    private fun startMediaProjectionFlow(resultCode: Int, data: Intent, forScreen: Boolean) {
        stopAllDynamicEngines()
        promoteForeground(includeMic = !forScreen, includeProjection = true)

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() ?: return
        activeProjection = proj

        if (forScreen) {
            _activeMode.value = ActiveEngineMode.SCREEN_SYNC
            screenEngine.start(proj, resources.displayMetrics.densityDpi)
        } else {
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    audioEngine.stop()
                    releaseProjection()
                    if (currentMusicConfig.autoMicFallbackOnLock && _activeMode.value == ActiveEngineMode.MUSIC_SYNC) {
                        startPhoneMicMusic()
                    } else if (_activeMode.value == ActiveEngineMode.MUSIC_SYNC) {
                        _activeMode.value = ActiveEngineMode.STATIC
                        promoteForeground(includeMic = false, includeProjection = false)
                    }
                }
            }, null)
            _activeMode.value = ActiveEngineMode.MUSIC_SYNC
            audioEngine.updateConfig(currentMusicConfig.copy(source = AudioSourceMode.SYSTEM_AUDIO))
            audioEngine.start(mediaProjection = proj, sourceOverride = AudioSourceMode.SYSTEM_AUDIO)
        }
    }

    fun startPhoneMicMusic() {
        stopAllDynamicEngines()
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) return
        promoteForeground(includeMic = true, includeProjection = false)
        _activeMode.value = ActiveEngineMode.MUSIC_SYNC
        audioEngine.updateConfig(currentMusicConfig.copy(source = AudioSourceMode.PHONE_MIC))
        if (!audioEngine.start(mediaProjection = null, sourceOverride = AudioSourceMode.PHONE_MIC)) {
            _activeMode.value = ActiveEngineMode.STATIC
            promoteForeground(includeMic = false, includeProjection = false)
        }
    }

    fun startOnboardMic(eq: OnboardMicEq, sensitivity: Int) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.MUSIC_SYNC
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicEnabled(true) }, "Mic ON")
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicEq(eq) }, "Mic EQ ${eq.label}")
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicSensitivity(sensitivity) }, "Mic Sens $sensitivity")
    }

    fun startMelkIcMusic(mode: MelkMusicIcMode, sensitivity: Int) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.MUSIC_SYNC
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicEnabled(true) }, "IC Mic ON")
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicEqCode(mode.code) }, "IC Music ${mode.label}")
        bleHub.broadcastControl({ ElkProtocol.setOnboardMicSensitivity(sensitivity) }, "IC Mic Sens $sensitivity")
    }

    fun startSoftwareScene(scene: SoftwareScene) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.SOFTWARE_FX
        effectEngine.start(scene)
    }

    fun startPackEffect(effect: PackEffect) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.SOFTWARE_FX
        effectEngine.startPackEffect(
            type = effect.type,
            keyframes = effect.toKeyframes(),
            speed = effect.speed
        )
    }

    fun runHexMacro(macro: PackHexMacro) {
        ensureForegroundForBle()
        val frames = macro.parsedFrames()
        if (frames.isEmpty()) return
        val pause = macro.delayMs.coerceIn(40L, 2000L)
        serviceScope.launch {
            frames.forEachIndexed { idx, frame ->
                bleHub.sendRawToAll(frame)
                if (idx < frames.lastIndex) delay(pause)
            }
        }
    }

    fun startFirmwareEffect(effect: FirmwareEffect, speedPercent: Int) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.FIRMWARE_FX
        bleHub.broadcastControl({ ElkProtocol.setEffectSpeed(speedPercent, it) }, "FX Speed $speedPercent")
        bleHub.broadcastControl({ ElkProtocol.setEffect(effect, it) }, "FX ${effect.name}")
    }

    fun startRawFirmwareEffectCode(code: Int, isMelkExtended: Boolean, speedPercent: Int) {
        stopAllDynamicEngines()
        ensureForegroundForBle()
        _activeMode.value = ActiveEngineMode.FIRMWARE_FX
        bleHub.broadcastControl({ ElkProtocol.setEffectSpeed(speedPercent, it) }, "FX Speed $speedPercent")
        bleHub.broadcastControl({ ElkProtocol.setEffectByRawCode(code, isMelkExtended, it) }, "FX Code 0x%02X".format(code))
    }

    fun setStaticRgb(r: Int, g: Int, b: Int) {
        if (_activeMode.value != ActiveEngineMode.CAMERA_SYNC) {
            stopAllDynamicEngines()
        }
        _liveColorHex.value = (r shl 16) or (g shl 8) or b
        bleHub.broadcastStreamingRgb(r, g, b, currentBrightness)
    }

    fun setCameraStreamingRgb(r: Int, g: Int, b: Int) {
        if (_activeMode.value != ActiveEngineMode.CAMERA_SYNC) {
            stopAllDynamicEngines()
            _activeMode.value = ActiveEngineMode.CAMERA_SYNC
        }
        _liveColorHex.value = (r shl 16) or (g shl 8) or b
        bleHub.broadcastStreamingRgb(r, g, b, currentBrightness)
    }

    fun setBrightness(level01: Float) {
        currentBrightness = level01.coerceIn(0.01f, 1f)
        val pct = (currentBrightness * 100).toInt().coerceIn(1, 100)
        if (_activeMode.value == ActiveEngineMode.FIRMWARE_FX) {
            bleHub.broadcastNativeBrightness(pct, onlyWhenSoftwareDimmingOff = false)
        } else {
            val hex = _liveColorHex.value
            bleHub.broadcastStreamingRgb(
                (hex shr 16) and 0xFF,
                (hex shr 8) and 0xFF,
                hex and 0xFF,
                currentBrightness
            )
            bleHub.broadcastNativeBrightness(pct, onlyWhenSoftwareDimmingOff = true)
        }
    }

    fun setPower(on: Boolean) {
        currentPowerOn = on
        if (!on) stopAllDynamicEngines()
        bleHub.broadcastPower(on)
        serviceScope.launch { settings.update { it.copy(isPowerOn = on) } }
    }

    fun updateMusicConfig(cfg: MusicConfig) {
        currentMusicConfig = cfg
        audioEngine.updateConfig(cfg)
    }

    fun updateCustomKeyframes(steps: List<KeyframeStep>) {
        effectEngine.customKeyframes = steps
        serviceScope.launch { settings.update { it.copy(customKeyframes = steps) } }
    }

    fun setShakeEnabled(enabled: Boolean) {
        shakeDetector.setEnabled(enabled)
        serviceScope.launch { settings.update { it.copy(shakeToShuffle = enabled) } }
    }

    fun stopAllDynamicEngines() {
        audioEngine.stop()
        effectEngine.stop()
        screenEngine.stop()
        releaseProjection()
        _activeMode.value = ActiveEngineMode.STATIC
    }

    private fun releaseProjection() {
        runCatching { activeProjection?.stop() }
        activeProjection = null
    }

    private fun promoteForeground(includeMic: Boolean, includeProjection: Boolean) {
        var mask = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && BlePermissionGuard.hasConnectPermission(this)) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && includeMic && hasMic) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && includeProjection) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && mask == 0) {
            return
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), mask)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val powerIntent = PendingIntent.getService(
            this, 1, Intent(this, LumenForegroundService::class.java).setAction(ACTION_TOGGLE_POWER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopSyncIntent = PendingIntent.getService(
            this, 2, Intent(this, LumenForegroundService::class.java).setAction(ACTION_STOP_SYNC),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setContentTitle("LumenForge Active")
            .setContentText("Mode: ${_activeMode.value.name} • Connected: ${bleHub.connectedStrips.value.size}")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Toggle Power", powerIntent)
            .addAction(0, "Stop Sync", stopSyncIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "LumenForge BLE Control", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
    }

    override fun onDestroy() {
        liveInstance = null
        shakeDetector.setEnabled(false)
        stopAllDynamicEngines()
        audioEngine.release()
        effectEngine.release()
        bleHub.shutdown()
        serviceScope.cancel()
        super.onDestroy()
    }
}
