package com.harkenizer.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.harkenizer.app.audio.AudioInputRouter
import com.harkenizer.app.audio.AvailableExternalMic
import com.harkenizer.app.audio.MicInputPreference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

data class ScannedOmiDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isOmiServiceMatch: Boolean,
    val driverId: String = "omi"
)

enum class BleConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
    STREAMING
}

/**
 * Manages BLE scanning, serialized GATT operations, auto-reconnection,
 * audio stream decoding, battery notifications, and physical button triggers
 * for the BasedHardware Omi wearable pendant.
 */
@SuppressLint("MissingPermission")
class OmiBleManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter

    val audioInputRouter = AudioInputRouter(context)
    val availableExternalMics: StateFlow<List<AvailableExternalMic>> = audioInputRouter.availableExternalMics
    val micPreference: StateFlow<MicInputPreference> = audioInputRouter.micPreference

    private var activeDriver: BleWearableDriver = OmiWearableDriver
    private var activeDecoder: WearableAudioDecoder = activeDriver.createDecoder()

    private val _connectionState = MutableStateFlow(BleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val _connectedDeviceAddress = MutableStateFlow<String?>(null)
    val connectedDeviceAddress: StateFlow<String?> = _connectedDeviceAddress.asStateFlow()

    private val _batteryLevel = MutableStateFlow<Int?>(null)
    val batteryLevel: StateFlow<Int?> = _batteryLevel.asStateFlow()

    private val _activeCodec = MutableStateFlow(OmiAudioCodec.OPUS)
    val activeCodec: StateFlow<OmiAudioCodec> = _activeCodec.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedOmiDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedOmiDevice>> = _scannedDevices.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isSimulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = _isSimulating.asStateFlow()
    val isUsingPhoneMic: StateFlow<Boolean> = _isSimulating.asStateFlow()

    private val _pcmAudioFlow = MutableSharedFlow<ShortArray>(
        replay = 0,
        extraBufferCapacity = 128
    )
    val pcmAudioFlow: SharedFlow<ShortArray> = _pcmAudioFlow.asSharedFlow()

    private val _buttonEventFlow = MutableSharedFlow<OmiButtonEvent>(
        replay = 0,
        extraBufferCapacity = 16
    )
    val buttonEventFlow: SharedFlow<OmiButtonEvent> = _buttonEventFlow.asSharedFlow()

    private val _firmwareRevision = MutableStateFlow<String?>(null)
    val firmwareRevision: StateFlow<String?> = _firmwareRevision.asStateFlow()

    private val _hardwareRevision = MutableStateFlow<String?>(null)
    val hardwareRevision: StateFlow<String?> = _hardwareRevision.asStateFlow()

    private val _hasStorageService = MutableStateFlow(false)
    val hasStorageService: StateFlow<Boolean> = _hasStorageService.asStateFlow()

    private val _isAudioStreamingEnabled = MutableStateFlow(false)
    val isAudioStreamingEnabled: StateFlow<Boolean> = _isAudioStreamingEnabled.asStateFlow()

    private val _storageNotificationFlow = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = 512
    )
    val storageNotificationFlow: SharedFlow<ByteArray> = _storageNotificationFlow.asSharedFlow()

    private var gatt: BluetoothGatt? = null
    private var scanJob: Job? = null
    private var reconnectJob: Job? = null
    private var simAudioRecord: AudioRecord? = null
    private var simMicJob: Job? = null
    private var isScanning = false
    private var shouldAutoReconnect = true
    private var targetAddress: String? = null
    private var targetName: String? = null
    @Volatile
    private var desiredLiveAudioStreaming = true
    @Volatile
    private var temporaryLiveAudioOverride = false

    private sealed class GattOp(var retriesLeft: Int = 1) {
        data class ReadChar(
            val characteristic: BluetoothGattCharacteristic,
            val onComplete: CompletableDeferred<ByteArray?>? = null
        ) : GattOp()
        data class WriteChar(
            val characteristic: BluetoothGattCharacteristic,
            val payload: ByteArray,
            val writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            val onComplete: CompletableDeferred<Boolean>? = null
        ) : GattOp()
        data class EnableNotify(val characteristic: BluetoothGattCharacteristic) : GattOp()
        data class DisableNotify(val characteristic: BluetoothGattCharacteristic) : GattOp()
    }

    private var savedLedDimRatio: Int = 100

    private val gattLock = Any()
    private val gattQueue = ConcurrentLinkedQueue<GattOp>()
    @Volatile
    private var gattBusy = false
    @Volatile
    private var activeGattOp: GattOp? = null
    private val serviceDiscoveryStarted = AtomicBoolean(false)
    private val servicesSetupDone = AtomicBoolean(false)
    private var mtuFallbackJob: Job? = null
    private var gattOpTimeoutJob: Job? = null

    private val discoveredMap = LinkedHashMap<String, ScannedOmiDevice>()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val record = result.scanRecord
            val advertisedUuids = record?.serviceUuids?.map { it.uuid }.orEmpty()
            val name = device.name ?: record?.deviceName ?: ""
            val driver = BleWearableRegistry.matchAdvertisement(name, advertisedUuids)

            if (driver != null) {
                val strongMatch = driver.isStrongServiceMatch(advertisedUuids)
                val entry = ScannedOmiDevice(
                    address = device.address,
                    name = name.ifBlank { "${driver.displayName} (${device.address.takeLast(5)})" },
                    rssi = result.rssi,
                    isOmiServiceMatch = strongMatch,
                    driverId = driver.driverId
                )
                synchronized(discoveredMap) {
                    discoveredMap[device.address] = entry
                    _scannedDevices.value = discoveredMap.values
                        .sortedWith(compareByDescending<ScannedOmiDevice> { it.isOmiServiceMatch }.thenByDescending { it.rssi })
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "BLE scan failed: errorCode=$errorCode")
            isScanning = false
            _lastError.value = "BLE scan failed (code $errorCode)"
            if (_connectionState.value == BleConnectionState.SCANNING) {
                _connectionState.value = BleConnectionState.DISCONNECTED
            }
        }
    }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun startScan(durationMs: Long = 15_000L) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _lastError.value = "BLE scanner unavailable"
            return
        }

        stopScan()
        synchronized(discoveredMap) {
            discoveredMap.clear()
            _scannedDevices.value = emptyList()
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            isScanning = true
            if (_connectionState.value == BleConnectionState.DISCONNECTED) {
                _connectionState.value = BleConnectionState.SCANNING
            }
            _lastError.value = null
            // Unfiltered scan filtered in callback ensures both UUID-advertising and name-only firmware variants appear
            scanner.startScan(null, settings, scanCallback)
            scanJob = scope.launch {
                delay(durationMs)
                stopScan()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start BLE scan", e)
            isScanning = false
            _lastError.value = "Scan error: ${e.message}"
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        if (isScanning) {
            try {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping scan", e)
            }
            isScanning = false
        }
        if (_connectionState.value == BleConnectionState.SCANNING) {
            _connectionState.value = BleConnectionState.DISCONNECTED
        }
    }

    fun connect(address: String, name: String? = null, autoReconnect: Boolean = true) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }

        stopScan()
        reconnectJob?.cancel()
        shouldAutoReconnect = autoReconnect
        targetAddress = address
        targetName = name ?: "Omi Pendant"

        closeGattInternal()
        activeDecoder.reset()

        try {
            val device = adapter.getRemoteDevice(address)
            _connectionState.value = BleConnectionState.CONNECTING
            _connectedDeviceAddress.value = address
            _connectedDeviceName.value = targetName
            _lastError.value = null

            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, gattCallback)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to connect to $address", e)
            _lastError.value = "Connect failed: ${e.message}"
            _connectionState.value = BleConnectionState.DISCONNECTED
            scheduleReconnectIfNeeded()
        }
    }

    fun disconnect() {
        stopSimulatedPendant()
        shouldAutoReconnect = false
        reconnectJob?.cancel()
        reconnectJob = null
        targetAddress = null
        closeGattInternal()
        _connectionState.value = BleConnectionState.DISCONNECTED
        _batteryLevel.value = null
        _audioLevel.value = 0f
    }

    fun setMicPreference(preference: MicInputPreference) {
        audioInputRouter.setMicPreference(preference)
        if (_isSimulating.value) {
            startPhoneMic()
        }
    }

    fun refreshExternalMics() {
        audioInputRouter.refreshExternalMics()
    }

    /**
     * Built-in device microphone or connected Bluetooth/USB/wired microphone mode: streams 16kHz PCM
     * through the always-on transcription & Gemini summarization pipeline (no AI pendant required).
     */
    fun startPhoneMic() {
        stopScan()
        disconnect()
        _lastError.value = null
        audioInputRouter.refreshExternalMics()

        try {
            val frameSamples = 320 // 20ms @ 16kHz
            val minBuf = AudioRecord.getMinBufferSize(
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSamples * 4)

            val audioSource = if (audioInputRouter.shouldUseCommunicationAudioSource()) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.MIC
            }

            val recorder = AudioRecord(
                audioSource,
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                _lastError.value = "Microphone not available (check microphone permission)"
                return
            }

            val externalMicLabel = audioInputRouter.applyRouteForRecording(recorder)
            recorder.startRecording()
            simAudioRecord = recorder
            _isSimulating.value = true
            _connectedDeviceName.value = externalMicLabel ?: "Phone Microphone"
            _connectedDeviceAddress.value = if (externalMicLabel != null) "EXTERNAL_MIC" else "PHONE_MIC"
            _batteryLevel.value = null
            _activeCodec.value = OmiAudioCodec.PCM16
            _connectionState.value = BleConnectionState.STREAMING

            simMicJob = scope.launch {
                val buf = ShortArray(frameSamples)
                while (isActive && _isSimulating.value) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        val pcm = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                        _audioLevel.value = OmiAudioDecoder.computeNormalizedRms(pcm)
                        _pcmAudioFlow.tryEmit(pcm)
                    }
                }
            }
            Log.i(TAG, "Started always-on recording using ${externalMicLabel ?: "device microphone"}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start microphone capture", e)
            stopSimulatedPendant()
            _lastError.value = "Microphone error: ${e.message}"
        }
    }

    fun startSimulatedPendant() {
        startPhoneMic()
    }

    /**
     * Temporarily releases the phone's AudioRecord so Gemini Live can capture the mic
     * cleanly without contention; returns true if Phone Mic should resume afterward.
     */
    fun pausePhoneMicForLive(): Boolean {
        if (!_isSimulating.value) return false
        stopSimulatedPendant()
        _connectionState.value = BleConnectionState.DISCONNECTED
        _audioLevel.value = 0f
        return true
    }

    private fun stopSimulatedPendant() {
        _isSimulating.value = false
        simMicJob?.cancel()
        simMicJob = null
        try {
            simAudioRecord?.stop()
            simAudioRecord?.release()
        } catch (_: Exception) {
        }
        simAudioRecord = null
        audioInputRouter.releaseRoute()
    }

    fun triggerSimulatedButton(event: OmiButtonEvent = OmiButtonEvent.SINGLE_TAP) {
        Log.i(TAG, "Simulated Omi pendant button pressed: $event")
        _buttonEventFlow.tryEmit(event)
    }

    fun setAutoReconnect(enabled: Boolean) {
        shouldAutoReconnect = enabled
        if (!enabled) {
            reconnectJob?.cancel()
        }
    }

    /**
     * Controls whether live audio GATT notifications should be subscribed on connected wearables.
     * In Store & Sync mode this is false so Omi firmware saves audio to onboard storage while
     * keeping BLE connected for buttons, battery level, and storage sync.
     */
    fun setLiveAudioStreamingDesired(enabled: Boolean) {
        val changed = desiredLiveAudioStreaming != enabled
        desiredLiveAudioStreaming = enabled
        if (changed) {
            applyDesiredAudioStreamingState()
        }
    }

    /**
     * Temporarily enables live audio streaming (e.g., during a Gemini Live 2-way voice call
     * started while in Store & Sync mode) without altering the user's persisted capture mode.
     */
    fun setTemporaryLiveAudioOverride(active: Boolean) {
        val changed = temporaryLiveAudioOverride != active
        temporaryLiveAudioOverride = active
        if (changed) {
            applyDesiredAudioStreamingState()
        }
    }

    private fun shouldSubscribeLiveAudio(): Boolean =
        desiredLiveAudioStreaming || temporaryLiveAudioOverride

    private fun applyDesiredAudioStreamingState() {
        if (_isSimulating.value) return
        val g = gatt ?: return
        val state = _connectionState.value
        if (state != BleConnectionState.CONNECTED && state != BleConnectionState.STREAMING) return
        val audioChar = g.getService(activeDriver.primaryAudioServiceUuid)
            ?.getCharacteristic(activeDriver.audioDataCharUuid) ?: return
        val wantStreaming = shouldSubscribeLiveAudio()
        if (wantStreaming && !_isAudioStreamingEnabled.value) {
            Log.i(TAG, "Enabling live audio notifications on ${activeDriver.displayName}")
            gattQueue.add(GattOp.EnableNotify(audioChar))
            processNextGattOp(g)
        } else if (!wantStreaming && _isAudioStreamingEnabled.value) {
            Log.i(TAG, "Disabling live audio notifications (Store & Sync mode active)")
            gattQueue.add(GattOp.DisableNotify(audioChar))
            processNextGattOp(g)
        }
    }

    /**
     * Reads the Omi storage read/control characteristic (`30295782-...`) through the serialized GATT queue.
     */
    suspend fun readStorageControlCharacteristic(timeoutMs: Long = 5_000L): ByteArray? {
        if (_isSimulating.value) return null
        val g = gatt ?: return null
        val char = g.getService(OmiProtocol.STORAGE_SERVICE_UUID)
            ?.getCharacteristic(OmiProtocol.STORAGE_READ_CONTROL_CHAR_UUID) ?: return null
        val deferred = CompletableDeferred<ByteArray?>()
        gattQueue.add(GattOp.ReadChar(char, onComplete = deferred))
        processNextGattOp(g)
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    /**
     * Writes a command payload to the Omi storage data/control characteristic (`30295781-...`)
     * through the serialized GATT queue.
     */
    suspend fun writeStorageCommand(payload: ByteArray, timeoutMs: Long = 5_000L): Boolean {
        if (_isSimulating.value) return false
        val g = gatt ?: return false
        val char = g.getService(OmiProtocol.STORAGE_SERVICE_UUID)
            ?.getCharacteristic(OmiProtocol.STORAGE_DATA_STREAM_CHAR_UUID) ?: return false
        val writeType = if ((char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val deferred = CompletableDeferred<Boolean>()
        gattQueue.add(GattOp.WriteChar(char, payload, writeType = writeType, onComplete = deferred))
        processNextGattOp(g)
        return withTimeoutOrNull(timeoutMs) { deferred.await() } == true
    }

    /**
     * Tells the connected wearable driver to reflect app-side pause/resume on hardware LEDs/mute.
     */
    fun setHardwarePaused(paused: Boolean) {
        val g = gatt ?: return
        val writes = activeDriver.buildHardwarePauseWrites(g, paused, savedLedDimRatio)
        if (writes.isEmpty()) {
            Log.d(TAG, "${activeDriver.displayName} does not expose hardware pause/LED characteristics")
            return
        }
        writes.forEach { (char, payload) ->
            gattQueue.add(GattOp.WriteChar(char, payload))
        }
        processNextGattOp(g)
    }

    /**
     * Manually refreshes the active Omi BLE session (re-runs service discovery, CCCD notifications,
     * and battery read) or reconnects to the last target pendant if disconnected.
     */
    fun refreshConnection() {
        if (_isSimulating.value) return
        val g = gatt
        val state = _connectionState.value
        if (g != null && (state == BleConnectionState.CONNECTED || state == BleConnectionState.STREAMING)) {
            Log.i(TAG, "Refreshing Omi GATT services and notification subscriptions...")
            synchronized(gattLock) {
                serviceDiscoveryStarted.set(false)
                servicesSetupDone.set(false)
                gattOpTimeoutJob?.cancel()
                gattBusy = false
                gattQueue.clear()
            }
            triggerServiceDiscoveryOnce(g)
        } else {
            val addr = targetAddress
            if (!addr.isNullOrBlank()) {
                connect(addr, targetName, autoReconnect = shouldAutoReconnect)
            }
        }
    }

    private fun triggerServiceDiscoveryOnce(g: BluetoothGatt) {
        if (g !== gatt) return
        if (serviceDiscoveryStarted.compareAndSet(false, true)) {
            mtuFallbackJob?.cancel()
            Log.i(TAG, "Starting GATT service discovery...")
            if (!g.discoverServices()) {
                Log.w(TAG, "discoverServices() returned false")
                serviceDiscoveryStarted.set(false)
            }
        }
    }

    private fun cancelPendingOpCallbacks() {
        val op = activeGattOp
        activeGattOp = null
        completeOpFailure(op)
        while (true) {
            val queued = gattQueue.poll() ?: break
            completeOpFailure(queued)
        }
    }

    private fun completeOpFailure(op: GattOp?) {
        when (op) {
            is GattOp.ReadChar -> op.onComplete?.complete(null)
            is GattOp.WriteChar -> op.onComplete?.complete(false)
            else -> Unit
        }
    }

    private fun closeGattInternal() {
        synchronized(gattLock) {
            mtuFallbackJob?.cancel()
            gattOpTimeoutJob?.cancel()
            serviceDiscoveryStarted.set(false)
            servicesSetupDone.set(false)
            cancelPendingOpCallbacks()
            gattBusy = false
        }
        _hasStorageService.value = false
        _firmwareRevision.value = null
        _hardwareRevision.value = null
        _isAudioStreamingEnabled.value = false
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
    }

    private fun scheduleReconnectIfNeeded() {
        val addr = targetAddress ?: return
        if (!shouldAutoReconnect) return
        if (reconnectJob?.isActive == true) return

        reconnectJob = scope.launch {
            var delayMs = 2_500L
            while (shouldAutoReconnect && targetAddress == addr &&
                _connectionState.value == BleConnectionState.DISCONNECTED
            ) {
                Log.i(TAG, "Auto-reconnecting to Omi ($addr) in ${delayMs}ms...")
                delay(delayMs)
                if (!shouldAutoReconnect || targetAddress != addr) break
                if (bluetoothAdapter?.isEnabled == true) {
                    connect(addr, targetName, autoReconnect = true)
                    break
                }
                delayMs = (delayMs * 2).coerceAtMost(20_000L)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (gatt != null && g !== gatt) return
            Log.i(TAG, "onConnectionStateChange: status=$status newState=$newState")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = BleConnectionState.CONNECTED
                _lastError.value = null

                if (!serviceDiscoveryStarted.get()) {
                    // Request high MTU first for efficient Opus streaming.
                    // On Android 14-16 (e.g. Pixel 10), if MTU was already negotiated on the shared
                    // ACL link, requestMtu(517) may not invoke onMtuChanged — fall back after 1.2s.
                    if (!g.requestMtu(517)) {
                        triggerServiceDiscoveryOnce(g)
                    } else if (mtuFallbackJob?.isActive != true) {
                        mtuFallbackJob = scope.launch {
                            delay(1_200L)
                            if (gatt === g && _connectionState.value == BleConnectionState.CONNECTED && !serviceDiscoveryStarted.get()) {
                                Log.w(TAG, "MTU callback did not arrive in 1.2s — triggering discoverServices() directly")
                                triggerServiceDiscoveryOnce(g)
                            }
                        }
                    }
                }
            } else {
                closeGattInternal()
                _connectionState.value = BleConnectionState.DISCONNECTED
                _audioLevel.value = 0f
                if (status != BluetoothGatt.GATT_SUCCESS && status != 0) {
                    _lastError.value = "BLE disconnected (status $status)"
                }
                scheduleReconnectIfNeeded()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (g !== gatt) return
            Log.i(TAG, "MTU negotiated: $mtu (status=$status)")
            triggerServiceDiscoveryOnce(g)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "Service discovery failed: $status")
                _lastError.value = "Service discovery failed ($status)"
                return
            }
            if (!servicesSetupDone.compareAndSet(false, true)) {
                Log.d(TAG, "Ignoring duplicate onServicesDiscovered callback")
                return
            }

            // 1. Resolve matching BLE wearable driver from discovered GATT services
            val driver = BleWearableRegistry.matchGattServices(g)
            if (driver == null) {
                _lastError.value = "Unsupported wearable (no registered audio driver)"
                servicesSetupDone.set(false)
                return
            }
            activeDriver = driver
            activeDecoder = driver.createDecoder()
            val audioService = g.getService(driver.primaryAudioServiceUuid) ?: run {
                _lastError.value = "Wearable audio service missing"
                servicesSetupDone.set(false)
                return
            }

            synchronized(gattLock) {
                cancelPendingOpCallbacks()
                gattBusy = false

                // 0. Standard Device Information Service (firmware/hardware revision for storage protocol detection)
                g.getService(OmiProtocol.DEVICE_INFO_SERVICE_UUID)?.let { dis ->
                    dis.getCharacteristic(OmiProtocol.FIRMWARE_REVISION_CHAR_UUID)?.let { fwChar ->
                        gattQueue.add(GattOp.ReadChar(fwChar))
                    }
                    dis.getCharacteristic(OmiProtocol.HARDWARE_REVISION_CHAR_UUID)?.let { hwChar ->
                        gattQueue.add(GattOp.ReadChar(hwChar))
                    }
                }

                // 0b. RTC Time Sync Service (so offline recordings carry accurate Unix timestamps)
                g.getService(OmiProtocol.TIME_SYNC_SERVICE_UUID)
                    ?.getCharacteristic(OmiProtocol.TIME_SYNC_WRITE_CHAR_UUID)
                    ?.let { timeChar ->
                        val payload = OmiStorageProtocol.encodeTimeSyncEpochSeconds(System.currentTimeMillis() / 1000L)
                        gattQueue.add(GattOp.WriteChar(timeChar, payload))
                        Log.i(TAG, "Queued RTC time sync to ${driver.displayName}")
                    }

                driver.audioCodecCharUuid?.let { codecUuid ->
                    audioService.getCharacteristic(codecUuid)
                }?.let { codecChar ->
                    gattQueue.add(GattOp.ReadChar(codecChar))
                } ?: run {
                    _activeCodec.value = OmiAudioCodec.OPUS
                    activeDecoder.setCodec(OmiAudioCodec.OPUS)
                }

                // Subscribe to live audio ONLY when Live Streaming is desired (or Gemini Live override active).
                // In Store & Sync mode we keep BLE connected without subscribing so Omi saves audio locally.
                if (shouldSubscribeLiveAudio()) {
                    audioService.getCharacteristic(driver.audioDataCharUuid)?.let { audioChar ->
                        gattQueue.add(GattOp.EnableNotify(audioChar))
                    }
                } else {
                    _isAudioStreamingEnabled.value = false
                    Log.i(TAG, "Store & Sync mode: staying connected without live audio subscription")
                }

                // 2. Optional Hardware Button Service (single-tap Gemini Live / double-tap pause)
                val buttonSvcUuid = driver.buttonServiceUuid
                val buttonCharUuid = driver.buttonTriggerCharUuid
                if (buttonSvcUuid != null && buttonCharUuid != null) {
                    val buttonService = g.getService(buttonSvcUuid)
                    buttonService?.getCharacteristic(buttonCharUuid)?.let { buttonChar ->
                        gattQueue.add(GattOp.EnableNotify(buttonChar))
                        Log.i(TAG, "Subscribed to ${driver.displayName} button trigger characteristic")
                    } ?: Log.w(TAG, "${driver.displayName} button service not found on this firmware")
                }

                // 3. Optional Wearable Settings Service (LED dim ratio & hardware capture mute)
                driver.settingsServiceUuid?.let { settingsUuid ->
                    val settingsService = g.getService(settingsUuid)
                    if (settingsService != null) {
                        Log.i(TAG, "${driver.displayName} Settings Service detected (${settingsService.characteristics.map { it.uuid }})")
                        if (driver === OmiWearableDriver) {
                            settingsService.getCharacteristic(OmiProtocol.LED_DIM_RATIO_CHAR_UUID)?.let { ledChar ->
                                gattQueue.add(GattOp.ReadChar(ledChar))
                            }
                        }
                    }
                }

                // 4. Optional Omi Offline Storage Service (SD card / flash ring buffer / multi-file)
                val storageService = g.getService(OmiProtocol.STORAGE_SERVICE_UUID)
                val storageDataChar = storageService?.getCharacteristic(OmiProtocol.STORAGE_DATA_STREAM_CHAR_UUID)
                val storageReadChar = storageService?.getCharacteristic(OmiProtocol.STORAGE_READ_CONTROL_CHAR_UUID)
                if (storageDataChar != null && storageReadChar != null) {
                    _hasStorageService.value = true
                    gattQueue.add(GattOp.EnableNotify(storageDataChar))
                    Log.i(TAG, "${driver.displayName} Offline Storage Service detected and subscribed")
                } else {
                    _hasStorageService.value = false
                }

                // 5. Standard / Driver Battery Service
                val battSvcUuid = driver.batteryServiceUuid
                val battCharUuid = driver.batteryLevelCharUuid
                if (battSvcUuid != null && battCharUuid != null) {
                    val batteryService = g.getService(battSvcUuid)
                    batteryService?.getCharacteristic(battCharUuid)?.let { battChar ->
                        gattQueue.add(GattOp.ReadChar(battChar))
                        gattQueue.add(GattOp.EnableNotify(battChar))
                    }
                }
            }

            processNextGattOp(g)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (g !== gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: ByteArray(0)
            gattOpTimeoutJob?.cancel()
            val completedOp = synchronized(gattLock) {
                activeGattOp.also {
                    activeGattOp = null
                    gattBusy = false
                }
            }
            if (completedOp is GattOp.ReadChar) {
                completedOp.onComplete?.complete(
                    if (status == BluetoothGatt.GATT_SUCCESS) value else null
                )
            }
            handleCharacteristicRead(characteristic.uuid, value, status)
            processNextGattOp(g)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (g !== gatt) return
            gattOpTimeoutJob?.cancel()
            val completedOp = synchronized(gattLock) {
                activeGattOp.also {
                    activeGattOp = null
                    gattBusy = false
                }
            }
            if (completedOp is GattOp.ReadChar) {
                completedOp.onComplete?.complete(
                    if (status == BluetoothGatt.GATT_SUCCESS) value else null
                )
            }
            handleCharacteristicRead(characteristic.uuid, value, status)
            processNextGattOp(g)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (g !== gatt) return
            Log.d(TAG, "Characteristic write complete for ${characteristic.uuid} status=$status")
            gattOpTimeoutJob?.cancel()
            val completedOp = synchronized(gattLock) {
                activeGattOp.also {
                    activeGattOp = null
                    gattBusy = false
                }
            }
            if (completedOp is GattOp.WriteChar) {
                completedOp.onComplete?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
            processNextGattOp(g)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (g !== gatt) return
            val charUuid = descriptor.characteristic.uuid
            Log.d(TAG, "CCCD write complete for $charUuid status=$status")
            gattOpTimeoutJob?.cancel()
            val completedOp = synchronized(gattLock) {
                activeGattOp.also {
                    activeGattOp = null
                    gattBusy = false
                }
            }
            if (charUuid == activeDriver.audioDataCharUuid && status == BluetoothGatt.GATT_SUCCESS) {
                when (completedOp) {
                    is GattOp.EnableNotify -> {
                        _isAudioStreamingEnabled.value = true
                        _connectionState.value = BleConnectionState.STREAMING
                    }
                    is GattOp.DisableNotify -> {
                        _isAudioStreamingEnabled.value = false
                        _audioLevel.value = 0f
                        _connectionState.value = BleConnectionState.CONNECTED
                    }
                    else -> Unit
                }
            }
            processNextGattOp(g)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (g !== gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleCharacteristicChanged(characteristic.uuid, value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (g !== gatt) return
            handleCharacteristicChanged(characteristic.uuid, value)
        }
    }

    private fun processNextGattOp(g: BluetoothGatt) {
        val op: GattOp
        synchronized(gattLock) {
            if (gattBusy || g !== gatt) return
            op = gattQueue.poll() ?: return
            gattBusy = true
            activeGattOp = op
            gattOpTimeoutJob?.cancel()
        }

        val started = when (op) {
            is GattOp.ReadChar -> g.readCharacteristic(op.characteristic)
            is GattOp.WriteChar -> writeCharacteristicCompat(g, op.characteristic, op.payload, op.writeType)
            is GattOp.EnableNotify -> setNotificationEnabled(g, op.characteristic, enabled = true)
            is GattOp.DisableNotify -> setNotificationEnabled(g, op.characteristic, enabled = false)
        }

        if (!started) {
            if (op.retriesLeft > 0) {
                op.retriesLeft -= 1
                Log.w(TAG, "GATT op busy ($op) — retrying in 250ms")
                scope.launch {
                    delay(250L)
                    synchronized(gattLock) {
                        if (activeGattOp === op) activeGattOp = null
                        gattQueue.add(op)
                        gattBusy = false
                    }
                    processNextGattOp(g)
                }
            } else {
                Log.w(TAG, "GATT op failed to initiate: $op")
                synchronized(gattLock) {
                    if (activeGattOp === op) activeGattOp = null
                    gattBusy = false
                }
                completeOpFailure(op)
                processNextGattOp(g)
            }
        } else {
            gattOpTimeoutJob = scope.launch {
                delay(2_500L)
                val timedOutOp = synchronized(gattLock) {
                    if (gatt === g && gattBusy) {
                        val current = activeGattOp
                        activeGattOp = null
                        gattBusy = false
                        current
                    } else {
                        null
                    }
                }
                if (timedOutOp != null) {
                    Log.w(TAG, "GATT op timed out ($timedOutOp) — advancing queue")
                    completeOpFailure(timedOutOp)
                    processNextGattOp(g)
                }
            }
        }
    }

    private fun writeCharacteristicCompat(
        g: BluetoothGatt,
        char: BluetoothGattCharacteristic,
        payload: ByteArray,
        writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(char, payload, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            char.value = payload
            char.writeType = writeType
            @Suppress("DEPRECATION")
            g.writeCharacteristic(char)
        }
    }

    private fun setNotificationEnabled(
        g: BluetoothGatt,
        char: BluetoothGattCharacteristic,
        enabled: Boolean
    ): Boolean {
        if (!g.setCharacteristicNotification(char, enabled)) return false
        val cccd = char.getDescriptor(OmiProtocol.CCCD_UUID) ?: return false
        val value = if (enabled) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, value) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = value
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
    }

    private fun handleCharacteristicRead(uuid: UUID, value: ByteArray, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS || value.isEmpty()) return
        when (uuid) {
            activeDriver.audioCodecCharUuid -> {
                val codec = activeDriver.decodeCodec(value)
                Log.i(TAG, "${activeDriver.displayName} audio codec detected: ${codec.label}")
                _activeCodec.value = codec
                activeDecoder.setCodec(codec)
            }
            activeDriver.batteryLevelCharUuid -> {
                _batteryLevel.value = (value[0].toInt() and 0xFF).coerceIn(0, 100)
            }
            OmiProtocol.LED_DIM_RATIO_CHAR_UUID -> {
                val ratio = (value[0].toInt() and 0xFF).coerceIn(0, 100)
                if (ratio > 0) savedLedDimRatio = ratio
                Log.i(TAG, "Omi LED dim ratio read: $ratio%")
            }
            OmiProtocol.FIRMWARE_REVISION_CHAR_UUID -> {
                val fw = value.toString(Charsets.UTF_8).trim('\u0000', ' ', '\r', '\n')
                if (fw.isNotEmpty()) {
                    _firmwareRevision.value = fw
                    Log.i(TAG, "${activeDriver.displayName} firmware revision: $fw")
                }
            }
            OmiProtocol.HARDWARE_REVISION_CHAR_UUID -> {
                val hw = value.toString(Charsets.UTF_8).trim('\u0000', ' ', '\r', '\n')
                if (hw.isNotEmpty()) {
                    _hardwareRevision.value = hw
                    Log.i(TAG, "${activeDriver.displayName} hardware revision: $hw")
                }
            }
        }
    }

    private fun handleCharacteristicChanged(uuid: UUID, value: ByteArray) {
        when (uuid) {
            activeDriver.audioDataCharUuid -> {
                if (!shouldSubscribeLiveAudio()) return
                if (_connectionState.value != BleConnectionState.STREAMING) {
                    _connectionState.value = BleConnectionState.STREAMING
                }
                val pcm = activeDecoder.onBlePacket(value) ?: return
                _audioLevel.value = OmiAudioDecoder.computeNormalizedRms(pcm)
                _pcmAudioFlow.tryEmit(pcm)
            }
            OmiProtocol.STORAGE_DATA_STREAM_CHAR_UUID -> {
                _storageNotificationFlow.tryEmit(value)
            }
            activeDriver.buttonTriggerCharUuid -> {
                val event = activeDriver.decodeButtonEvent(value)
                Log.i(TAG, "${activeDriver.displayName} button event received: $event (raw=${value.joinToString { "%02X".format(it) }})")
                if (event != OmiButtonEvent.UNKNOWN) {
                    _buttonEventFlow.tryEmit(event)
                }
            }
            activeDriver.batteryLevelCharUuid -> {
                if (value.isNotEmpty()) {
                    _batteryLevel.value = (value[0].toInt() and 0xFF).coerceIn(0, 100)
                }
            }
        }
    }

    fun release() {
        stopScan()
        disconnect()
        audioInputRouter.destroy()
    }

    companion object {
        private const val TAG = "OmiBleManager"
    }
}
