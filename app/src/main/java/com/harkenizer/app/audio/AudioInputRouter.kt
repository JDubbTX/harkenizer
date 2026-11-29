package com.harkenizer.app.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User preference for which microphone input Harkenizer uses when recording directly on the phone.
 */
enum class MicInputPreference(val label: String) {
    /** Automatically prefer a connected Bluetooth headset, wired headset, or USB-C mic over the built-in mic. */
    AUTO("Auto"),
    /** Force the built-in phone microphone even when an external mic is connected. */
    PHONE_BUILTIN("Phone Mic"),
    /** Explicitly prefer a connected Bluetooth, wired, or USB-C external microphone. */
    EXTERNAL_MIC("Bluetooth / USB")
}

/**
 * Simplified description of an external input [AudioDeviceInfo] suitable for display in the UI.
 */
data class AvailableExternalMic(
    val id: Int,
    val name: String,
    val type: Int,
    val typeLabel: String,
    val isBluetoothSco: Boolean
)

/**
 * Discovers connected Bluetooth, USB-C, and wired microphones and routes [AudioRecord] capture to them.
 */
class AudioInputRouter(context: Context) {

    companion object {
        private const val TAG = "AudioInputRouter"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _availableExternalMics = MutableStateFlow<List<AvailableExternalMic>>(emptyList())
    val availableExternalMics: StateFlow<List<AvailableExternalMic>> = _availableExternalMics.asStateFlow()

    private val _micPreference = MutableStateFlow(MicInputPreference.AUTO)
    val micPreference: StateFlow<MicInputPreference> = _micPreference.asStateFlow()

    private var scoStarted = false
    private var commDeviceSet = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshExternalMics()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshExternalMics()
        }
    }

    init {
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        refreshExternalMics()
    }

    fun setMicPreference(preference: MicInputPreference) {
        _micPreference.value = preference
    }

    fun refreshExternalMics() {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val external = devices
            .filter { isSupportedExternalInput(it.type) }
            .sortedBy { inputPriority(it.type) }
            .map { info ->
                AvailableExternalMic(
                    id = info.id,
                    name = info.productName?.toString()?.takeIf { it.isNotBlank() }
                        ?: defaultNameForType(info.type),
                    type = info.type,
                    typeLabel = labelForType(info.type),
                    isBluetoothSco = info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                )
            }
        _availableExternalMics.value = external
    }

    /**
     * Resolves which external [AudioDeviceInfo], if any, should be used given the current preference.
     */
    fun resolvePreferredExternalDevice(): AudioDeviceInfo? {
        if (_micPreference.value == MicInputPreference.PHONE_BUILTIN) return null
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return devices
            .filter { isSupportedExternalInput(it.type) }
            .minByOrNull { inputPriority(it.type) }
    }

    /**
     * Returns true when active routing expects a Bluetooth SCO / communication channel.
     */
    fun shouldUseCommunicationAudioSource(): Boolean {
        return resolvePreferredExternalDevice()?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    }

    /**
     * Prepares OS audio routing (communication device / SCO for Bluetooth headsets) and sets
     * [AudioRecord.setPreferredDevice] when an external mic is selected.
     *
     * @return Display label of the selected microphone, or null when using the built-in phone mic.
     */
    fun applyRouteForRecording(audioRecord: AudioRecord): String? {
        refreshExternalMics()
        val target = resolvePreferredExternalDevice()
        if (target == null) {
            releaseRoute()
            return null
        }

        if (target.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
            activateBluetoothScoRoute(target)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            audioManager.clearCommunicationDevice()
            commDeviceSet = false
        }

        val routed = audioRecord.setPreferredDevice(target)
        val label = target.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: defaultNameForType(target.type)
        Log.i(TAG, "Preferred input device '$label' (${labelForType(target.type)}) applied=$routed")
        return label
    }

    /**
     * Releases any active Bluetooth SCO or communication device route so normal media playback is unaffected.
     */
    @Suppress("DEPRECATION")
    fun releaseRoute() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            runCatching { audioManager.clearCommunicationDevice() }
                .onFailure { Log.w(TAG, "Failed clearing communication device", it) }
            commDeviceSet = false
        }
        if (scoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }.onFailure { Log.w(TAG, "Failed stopping Bluetooth SCO", it) }
            scoStarted = false
        }
    }

    fun destroy() {
        releaseRoute()
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }

    @Suppress("DEPRECATION")
    private fun activateBluetoothScoRoute(target: AudioDeviceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commTarget = audioManager.availableCommunicationDevices
                .firstOrNull {
                    it.id == target.id ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            if (commTarget != null) {
                val ok = audioManager.setCommunicationDevice(commTarget)
                commDeviceSet = ok
                Log.d(TAG, "setCommunicationDevice(${commTarget.productName}) -> $ok")
                if (ok) return
            }
        }

        runCatching {
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
            scoStarted = true
            Log.d(TAG, "Started legacy Bluetooth SCO routing")
        }.onFailure {
            Log.w(TAG, "Unable to start Bluetooth SCO routing", it)
        }
    }

    private fun isSupportedExternalInput(type: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return true
        }
        return type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    }

    private fun inputPriority(type: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return 2
        }
        return when (type) {
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> 0
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> 1
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 3
            else -> 99
        }
    }

    private fun labelForType(type: Int): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return "LE Audio"
        }
        return when (type) {
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            else -> "External"
        }
    }

    private fun defaultNameForType(type: Int): String {
        return "${labelForType(type)} Microphone"
    }
}
