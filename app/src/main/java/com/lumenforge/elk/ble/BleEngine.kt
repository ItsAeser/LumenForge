package com.lumenforge.elk.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.lumenforge.elk.protocol.ElkDeviceClassifier
import com.lumenforge.elk.protocol.ElkDialect
import com.lumenforge.elk.protocol.ElkProtocol
import com.lumenforge.elk.protocol.ElkUuids
import com.lumenforge.elk.protocol.PerceptualColorEngine
import com.lumenforge.elk.protocol.StripCalibration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

object BlePermissionGuard {
    fun hasConnectPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasScanPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
}

data class ScannedStrip(
    val address: String,
    val name: String,
    val rssi: Int,
    val isLikelyLed: Boolean,
    val isEncryptedAsterisk: Boolean,
    val inferredDialect: ElkDialect
)

enum class ConnectionState { DISCONNECTED, CONNECTING, DISCOVERING, READY, ERROR }

data class ConnectedStripInfo(
    val address: String,
    val name: String,
    val state: ConnectionState,
    val writeCharUuid: String = "",
    val inActiveGroup: Boolean = true,
    val calibration: StripCalibration = StripCalibration(),
    val lastError: String? = null,
    val txFps: Int = 0
)

@SuppressLint("MissingPermission")
class BleStripConnection(
    private val context: Context,
    private val device: BluetoothDevice,
    val displayName: String,
    private val initialCalibration: StripCalibration,
    private val onStateChanged: (ConnectedStripInfo) -> Unit,
    private val onLog: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattMutex = Mutex()

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var pendingWrite: CompletableDeferred<Int>? = null
    @Volatile private var pendingDiscovery: CompletableDeferred<Boolean>? = null
    @Volatile private var calibration: StripCalibration = initialCalibration
    @Volatile private var info = ConnectedStripInfo(
        address = device.address,
        name = displayName,
        state = ConnectionState.CONNECTING,
        calibration = initialCalibration
    )

    private val latestColorFrame = AtomicReference<ByteArray?>(null)
    private var lastSentColor: ByteArray? = null
    private var pacerJob: Job? = null
    private var connectJob: Job? = null
    private var userDisconnected = false
    private var framesThisSec = 0
    private var lastFpsTick = System.currentTimeMillis()

    fun updateCalibration(newCal: StripCalibration) {
        calibration = newCal
        info = info.copy(calibration = newCal)
        onStateChanged(info)
    }

    fun setGroupMembership(included: Boolean) {
        info = info.copy(inActiveGroup = included)
        onStateChanged(info)
    }

    fun currentInfo(): ConnectedStripInfo = info

    fun connect(maxAttempts: Int = 3) {
        if (!BlePermissionGuard.hasConnectPermission(context)) {
            emitState(ConnectionState.ERROR, "Missing BLUETOOTH_CONNECT permission.")
            return
        }
        userDisconnected = false
        connectJob?.cancel()
        connectJob = scope.launch {
            var attempt = 0
            while (isActive && !userDisconnected && attempt < maxAttempts) {
                attempt++
                emitState(ConnectionState.CONNECTING, null)
                onLog("[$displayName] Connecting (attempt $attempt/$maxAttempts)...")
                val connected = tryConnectOnce(refreshCache = attempt > 1)
                if (connected) {
                    startColorPacer()
                    return@launch
                }
                val backoffMs = 500L * attempt
                onLog("[$displayName] Attempt $attempt failed; retrying in ${backoffMs}ms")
                delay(backoffMs)
            }
            if (!userDisconnected) {
                emitState(
                    ConnectionState.ERROR,
                    "Connection failed (GATT 133/timeout). Close Magic/Lotus Lantern or unplug strip for 10s."
                )
            }
        }
    }

    private suspend fun tryConnectOnce(refreshCache: Boolean): Boolean {
        val readySignal = CompletableDeferred<Boolean>()
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onLog("[$displayName] GATT link status=$status (newState=$newState)")
                    pendingWrite?.complete(status)
                    pendingDiscovery?.complete(false)
                    if (!readySignal.isCompleted) {
                        readySignal.complete(false)
                    } else if (!userDisconnected) {
                        scope.launch {
                            cleanupGatt(g, refreshCache = (status == 133))
                            emitState(ConnectionState.DISCONNECTED, "Link lost (status $status)")
                            delay(600)
                            if (!userDisconnected) connect(maxAttempts = 3)
                        }
                    }
                    return
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        scope.launch {
                            emitState(ConnectionState.DISCOVERING, null)
                            delay(350)
                            val disc = CompletableDeferred<Boolean>()
                            pendingDiscovery = disc
                            if (!g.discoverServices()) {
                                disc.complete(false)
                            }
                            val discovered = runCatching { withTimeout(5_000) { disc.await() } }.getOrDefault(false)
                            if (!discovered) {
                                readySignal.complete(false)
                                return@launch
                            }
                            val foundChar = locateWriteCharacteristic(g)
                            if (foundChar == null) {
                                onLog("[$displayName] No writable GATT characteristic found.")
                                readySignal.complete(false)
                                return@launch
                            }
                            writeChar = foundChar
                            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                            info = info.copy(writeCharUuid = foundChar.uuid.toString().substring(4, 8).uppercase())
                            emitState(ConnectionState.READY, null)
                            onLog("[$displayName] Ready on char 0x${info.writeCharUuid} (High-Priority CI)")
                            readySignal.complete(true)
                            if (calibration.dialect.needsMelkInit) {
                                ElkProtocol.melkInitSequence().forEach { enqueueReliable(it) }
                            } else {
                                enqueueReliable(ElkProtocol.syncClock())
                            }
                        }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        pendingWrite?.complete(BluetoothGatt.GATT_FAILURE)
                        pacerJob?.cancel()
                        scope.launch {
                            cleanupGatt(g, refreshCache = false)
                            if (!readySignal.isCompleted) readySignal.complete(false)
                            emitState(ConnectionState.DISCONNECTED, if (userDisconnected) null else "Disconnected")
                        }
                    }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                pendingDiscovery?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                pendingWrite?.complete(status)
            }
        }

        val newGatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        gatt = newGatt
        val ok = runCatching { withTimeout(8_000) { readySignal.await() } }.getOrDefault(false)
        if (!ok) {
            cleanupGatt(newGatt, refreshCache = refreshCache)
            gatt = null
        }
        return ok
    }

    private fun locateWriteCharacteristic(g: BluetoothGatt): BluetoothGattCharacteristic? {
        val allChars = g.services.flatMap { it.characteristics }
        for (preferred in ElkUuids.PREFERRED_WRITE_UUIDS) {
            allChars.firstOrNull { it.uuid == preferred }?.let { return it }
        }
        return allChars.firstOrNull { char ->
            val p = char.properties
            (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 ||
                (p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        }
    }

    fun offerStreamingRgb(r: Int, g: Int, b: Int, brightness01: Float) {
        if (info.state != ConnectionState.READY) return
        val cal = calibration
        val (ro, go, bo) = PerceptualColorEngine.processRgb(r, g, b, brightness01, cal)
        latestColorFrame.set(ElkProtocol.setRgb(ro, go, bo, cal.dialect))
    }

    fun sendControlAsync(frame: ByteArray, waitCallback: Boolean = true) {
        scope.launch { enqueueReliable(frame, waitCallback) }
    }

    suspend fun enqueueReliable(frame: ByteArray, waitCallback: Boolean = true): Boolean {
        val g = gatt ?: return false
        val ch = writeChar ?: return false
        return gattMutex.withLock {
            val writeType = resolveWriteType(ch, preferNoResponse = !waitCallback)
            val result = executeWriteLocked(g, ch, frame, writeType, awaitCallback = waitCallback)
            delay(calibration.controlSettleMs.coerceIn(15L, 350L))
            result
        }
    }

    private fun startColorPacer() {
        pacerJob?.cancel()
        pacerJob = scope.launch {
            while (isActive && info.state == ConnectionState.READY) {
                val frame = latestColorFrame.getAndSet(null)
                if (frame != null && !frame.contentEquals(lastSentColor)) {
                    val g = gatt
                    val ch = writeChar
                    if (g != null && ch != null) {
                        val sent = gattMutex.withLock {
                            val wt = resolveWriteType(ch, preferNoResponse = true)
                            executeWriteLocked(
                                g, ch, frame, wt,
                                awaitCallback = (wt == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                            )
                        }
                        if (sent) {
                            lastSentColor = frame
                            framesThisSec++
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastFpsTick >= 1000L) {
                    if (info.txFps != framesThisSec) {
                        info = info.copy(txFps = framesThisSec)
                        onStateChanged(info)
                    }
                    framesThisSec = 0
                    lastFpsTick = now
                }
                delay(calibration.pacingIntervalMs.coerceIn(15L, 150L))
            }
        }
    }

    private suspend fun executeWriteLocked(
        g: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        payload: ByteArray,
        writeType: Int,
        awaitCallback: Boolean
    ): Boolean {
        val deferred = if (awaitCallback) CompletableDeferred<Int>().also { pendingWrite = it } else null
        try {
            var started = false
            var retries = 0
            while (retries < 3) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    when (g.writeCharacteristic(ch, payload, writeType)) {
                        BluetoothStatusCodes.SUCCESS -> {
                            started = true
                            break
                        }
                        BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY -> {
                            retries++
                            delay(25)
                        }
                        else -> break
                    }
                } else {
                    @Suppress("DEPRECATION")
                    ch.writeType = writeType
                    @Suppress("DEPRECATION")
                    ch.value = payload
                    @Suppress("DEPRECATION")
                    started = g.writeCharacteristic(ch)
                    if (started) break
                    retries++
                    delay(25)
                }
            }
            if (!started) return false
            if (deferred == null) return true
            val status = runCatching { withTimeout(3_000) { deferred.await() } }
                .getOrDefault(BluetoothGatt.GATT_FAILURE)
            return status == BluetoothGatt.GATT_SUCCESS
        } finally {
            pendingWrite = null
        }
    }

    private fun resolveWriteType(ch: BluetoothGattCharacteristic, preferNoResponse: Boolean): Int {
        val supportsNoResp = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val supportsDefault = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        return when {
            preferNoResponse && supportsNoResp -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            supportsDefault -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            supportsNoResp -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
    }

    private suspend fun cleanupGatt(g: BluetoothGatt, refreshCache: Boolean) {
        runCatching { g.disconnect() }
        if (refreshCache) {
            runCatching {
                val refresh = g.javaClass.getMethod("refresh")
                refresh.invoke(g)
                delay(200)
            }
        }
        runCatching { g.close() }
    }

    fun disconnect() {
        userDisconnected = true
        connectJob?.cancel()
        pacerJob?.cancel()
        val current = gatt
        gatt = null
        scope.launch {
            if (current != null) cleanupGatt(current, refreshCache = false)
            emitState(ConnectionState.DISCONNECTED, null)
            scope.cancel()
        }
    }

    private fun emitState(state: ConnectionState, error: String?) {
        info = info.copy(state = state, lastError = error)
        onStateChanged(info)
    }
}

@SuppressLint("MissingPermission")
class MultiStripBleHub(private val context: Context) {
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val connections = ConcurrentHashMap<String, BleStripConnection>()
    private val _scanned = MutableStateFlow<List<ScannedStrip>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedStrip>> = _scanned.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _connected = MutableStateFlow<Map<String, ConnectedStripInfo>>(emptyMap())
    val connectedStrips: StateFlow<Map<String, ConnectedStripInfo>> = _connected.asStateFlow()

    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val logs: SharedFlow<String> = _logs.asSharedFlow()

    private var scanJob: Job? = null
    private var scanCallback: ScanCallback? = null

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun startScan(showAllDevices: Boolean = false, durationMs: Long = 10_000L) {
        if (!BlePermissionGuard.hasScanPermission(context)) {
            log("BLE scan permission not granted.")
            return
        }
        val scanner = adapter?.bluetoothLeScanner ?: run {
            log("Bluetooth LE scanner unavailable (turn Bluetooth ON).")
            return
        }
        stopScan()
        _scanned.value = emptyList()
        _isScanning.value = true

        val discoveredMap = LinkedHashMap<String, ScannedStrip>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val rawName = if (BlePermissionGuard.hasConnectPermission(context)) {
                    dev.name ?: result.scanRecord?.deviceName ?: ""
                } else {
                    result.scanRecord?.deviceName ?: ""
                }
                val likely = ElkDeviceClassifier.isLikelyLedStrip(rawName)
                if (!showAllDevices && !likely) return
                val item = ScannedStrip(
                    address = dev.address,
                    name = rawName.ifBlank { "Unnamed BLE (${dev.address.takeLast(5)})" },
                    rssi = result.rssi,
                    isLikelyLed = likely,
                    isEncryptedAsterisk = ElkDeviceClassifier.isEncryptedAsteriskVariant(rawName),
                    inferredDialect = ElkDeviceClassifier.inferDialect(rawName)
                )
                discoveredMap[dev.address] = item
                _scanned.value = discoveredMap.values.sortedWith(
                    compareByDescending<ScannedStrip> { it.isLikelyLed }.thenByDescending { it.rssi }
                )
            }

            override fun onScanFailed(errorCode: Int) {
                log("BLE scan failed with code $errorCode")
                _isScanning.value = false
            }
        }
        scanCallback = cb
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, cb)
        log("Scanning for ELK/MELK/LEDBLE strips...")

        scanJob = scope.launch {
            delay(durationMs)
            stopScan()
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanCallback?.let { cb ->
            if (BlePermissionGuard.hasScanPermission(context)) {
                runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
            }
        }
        scanCallback = null
        _isScanning.value = false
    }

    fun connectStrip(address: String, name: String, calibration: StripCalibration) {
        if (!BlePermissionGuard.hasConnectPermission(context)) {
            log("Cannot connect: BLUETOOTH_CONNECT permission required.")
            return
        }
        val btAdapter = adapter ?: return
        if (connections.size >= 4 && !connections.containsKey(address)) {
            log("Max 4 simultaneous strips recommended for Android BLE stability.")
            return
        }
        scope.launch {
            if (_isScanning.value) {
                stopScan()
                delay(300)
            }
            connections.remove(address)?.disconnect()
            val remote = btAdapter.getRemoteDevice(address)
            val conn = BleStripConnection(
                context = context,
                device = remote,
                displayName = name,
                initialCalibration = calibration,
                onStateChanged = { updated ->
                    _connected.update { it + (updated.address to updated) }
                },
                onLog = ::log
            )
            connections[address] = conn
            conn.connect()
        }
    }

    fun disconnectStrip(address: String) {
        connections.remove(address)?.disconnect()
        _connected.update { it - address }
    }

    fun disconnectAll() {
        connections.keys.toList().forEach(::disconnectStrip)
    }

    fun updateStripCalibration(address: String, cal: StripCalibration) {
        connections[address]?.updateCalibration(cal)
    }

    fun toggleGroupMembership(address: String, included: Boolean) {
        connections[address]?.setGroupMembership(included)
    }

    private fun activeTargets(): List<BleStripConnection> =
        connections.values.filter {
            val info = it.currentInfo()
            info.state == ConnectionState.READY && info.inActiveGroup
        }

    fun broadcastStreamingRgb(r: Int, g: Int, b: Int, brightness01: Float) {
        activeTargets().forEach { it.offerStreamingRgb(r, g, b, brightness01) }
    }

    fun broadcastPower(on: Boolean) {
        activeTargets().forEach { conn ->
            val dialect = conn.currentInfo().calibration.dialect
            val frame = if (on) ElkProtocol.powerOn(dialect) else ElkProtocol.powerOff(dialect)
            conn.sendControlAsync(frame)
            log("TX [${conn.displayName}] Power ${if (on) "ON" else "OFF"}: ${ElkProtocol.toHex(frame)}")
        }
    }

    fun broadcastNativeBrightness(percent: Int, onlyWhenSoftwareDimmingOff: Boolean) {
        activeTargets().forEach { conn ->
            val cal = conn.currentInfo().calibration
            if (!cal.dialect.supportsNativeBrightness) return@forEach
            if (onlyWhenSoftwareDimmingOff && cal.useSoftwareBrightness) return@forEach
            val frame = ElkProtocol.setNativeBrightness(percent, cal.dialect)
            conn.sendControlAsync(frame)
            log("TX [${conn.displayName}] Native Brightness $percent%: ${ElkProtocol.toHex(frame)}")
        }
    }

    fun broadcastControl(builder: (ElkDialect) -> ByteArray, label: String) {
        activeTargets().forEach { conn ->
            val frame = builder(conn.currentInfo().calibration.dialect)
            conn.sendControlAsync(frame)
            log("TX [${conn.displayName}] $label: ${ElkProtocol.toHex(frame)}")
        }
    }

    fun sendRawToAll(hexBytes: ByteArray) {
        activeTargets().forEach { conn ->
            conn.sendControlAsync(hexBytes)
            log("RAW [${conn.displayName}]: ${ElkProtocol.toHex(hexBytes)}")
        }
    }

    private fun log(msg: String) {
        _logs.tryEmit(msg)
    }

    fun shutdown() {
        stopScan()
        disconnectAll()
        scope.cancel()
    }
}
