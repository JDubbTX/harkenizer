package com.harkenizer.app.gemini

import android.media.AudioDeviceInfo

/**
 * Lightweight, framework-independent snapshot of an Android [AudioDeviceInfo] for unit-testable
 * 2-way voice route planning.
 */
data class AudioDeviceSnapshot(
    val id: Int,
    val type: Int,
    val name: String,
    val address: String = ""
)

/**
 * Routing strategy chosen for a Gemini Live 2-way voice session.
 */
enum class LiveRouteStrategy {
    BLUETOOTH_COMMUNICATION,
    WIRED_COMMUNICATION,
    CAR_MEDIA_FALLBACK,
    PHONE_SPEAKER_COMMUNICATION,
    PENDANT_MEDIA
}

/**
 * Resolved audio routing, stream, microphone, and echo-gate configuration for a Gemini Live session.
 */
data class LiveAudioRoutePlan(
    val strategy: LiveRouteStrategy,
    val usePendantMic: Boolean,
    val useCommunicationMode: Boolean,
    val useVoiceCommunicationUsage: Boolean,
    val useVoiceCommunicationSource: Boolean,
    val communicationDeviceId: Int?,
    val preferredOutputDeviceId: Int?,
    val preferredInputDeviceId: Int?,
    val needsLegacyBluetoothSco: Boolean,
    val useLegacySpeakerphone: Boolean,
    val useCarEchoProfile: Boolean,
    val disableEchoGate: Boolean,
    val routeLabel: String
)

/**
 * Pure route planner for Gemini Live 2-way conversations across Android Auto / car audio,
 * Bluetooth headsets, wired/USB headsets, phone speakerphone, and Omi pendant microphone.
 */
object LiveAudioRoutePlanner {

    fun plan(
        preferCarAudio: Boolean,
        requestedPendantMic: Boolean,
        communicationDevices: List<AudioDeviceSnapshot>,
        outputDevices: List<AudioDeviceSnapshot>,
        inputDevices: List<AudioDeviceSnapshot>
    ): LiveAudioRoutePlan {
        val representedCommTypes = communicationDevices.mapTo(mutableSetOf()) { it.type }
        val commCandidates = communicationDevices + outputDevices.filter {
            isCommunicationCapableOutput(it.type) && it.type !in representedCommTypes
        }

        // Rule 1: Car Mode (Android Auto) — never use pendant mic; route both input and output to car audio.
        if (preferCarAudio) {
            val btComm = findPreferredBluetoothCommDevice(commCandidates)
            if (btComm != null) {
                val matchedOutput = findMatchingDevice(outputDevices, btComm)
                val matchedInput = findMatchingDevice(inputDevices, btComm)
                val deviceName = btComm.name.ifBlank { "Bluetooth" }
                return LiveAudioRoutePlan(
                    strategy = LiveRouteStrategy.BLUETOOTH_COMMUNICATION,
                    usePendantMic = false,
                    useCommunicationMode = true,
                    useVoiceCommunicationUsage = true,
                    useVoiceCommunicationSource = true,
                    communicationDeviceId = btComm.id,
                    preferredOutputDeviceId = matchedOutput?.id ?: btComm.id,
                    preferredInputDeviceId = matchedInput?.id,
                    needsLegacyBluetoothSco = btComm.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    useLegacySpeakerphone = false,
                    useCarEchoProfile = true,
                    disableEchoGate = false,
                    routeLabel = "Car Audio ($deviceName)"
                )
            }

            return buildCarMediaFallbackPlan(inputDevices)
        }

        // Rule 2: Pendant Mic outside Car Mode
        if (requestedPendantMic) {
            val hasBluetoothOut = outputDevices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            return LiveAudioRoutePlan(
                strategy = LiveRouteStrategy.PENDANT_MEDIA,
                usePendantMic = true,
                useCommunicationMode = false,
                useVoiceCommunicationUsage = false,
                useVoiceCommunicationSource = false,
                communicationDeviceId = null,
                preferredOutputDeviceId = null,
                preferredInputDeviceId = null,
                needsLegacyBluetoothSco = false,
                useLegacySpeakerphone = false,
                useCarEchoProfile = hasBluetoothOut,
                disableEchoGate = false,
                routeLabel = "Omi Pendant"
            )
        }

        // Rule 3a: Bluetooth communication device outside Car Mode
        val btComm = findPreferredBluetoothCommDevice(commCandidates)
        if (btComm != null) {
            val matchedOutput = findMatchingDevice(outputDevices, btComm)
            val matchedInput = findMatchingDevice(inputDevices, btComm)
            return LiveAudioRoutePlan(
                strategy = LiveRouteStrategy.BLUETOOTH_COMMUNICATION,
                usePendantMic = false,
                useCommunicationMode = true,
                useVoiceCommunicationUsage = true,
                useVoiceCommunicationSource = true,
                communicationDeviceId = btComm.id,
                preferredOutputDeviceId = matchedOutput?.id ?: btComm.id,
                preferredInputDeviceId = matchedInput?.id,
                needsLegacyBluetoothSco = btComm.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                useLegacySpeakerphone = false,
                useCarEchoProfile = true,
                disableEchoGate = false,
                routeLabel = btComm.name.ifBlank { "Bluetooth Audio" }
            )
        }

        // Rule 3b: Wired or USB headset (with mic)
        val wiredHeadset = findPreferredWiredHeadset(commCandidates)
            ?: findPreferredWiredHeadset(outputDevices)
        if (wiredHeadset != null) {
            val commMatch = findMatchingDevice(communicationDevices, wiredHeadset)
            val matchedOutput = findMatchingDevice(outputDevices, wiredHeadset)
            val matchedInput = findMatchingDevice(inputDevices, wiredHeadset)
            return LiveAudioRoutePlan(
                strategy = LiveRouteStrategy.WIRED_COMMUNICATION,
                usePendantMic = false,
                useCommunicationMode = true,
                useVoiceCommunicationUsage = true,
                useVoiceCommunicationSource = true,
                communicationDeviceId = commMatch?.id ?: wiredHeadset.id,
                preferredOutputDeviceId = matchedOutput?.id ?: wiredHeadset.id,
                preferredInputDeviceId = matchedInput?.id,
                needsLegacyBluetoothSco = false,
                useLegacySpeakerphone = false,
                useCarEchoProfile = false,
                disableEchoGate = true,
                routeLabel = wiredHeadset.name.ifBlank { "Wired Headset" }
            )
        }

        // Rule 3c: Wired headphones (output only, no mic)
        val wiredHeadphones = outputDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }
        if (wiredHeadphones != null) {
            val commMatch = findMatchingDevice(communicationDevices, wiredHeadphones)
            return LiveAudioRoutePlan(
                strategy = LiveRouteStrategy.WIRED_COMMUNICATION,
                usePendantMic = false,
                useCommunicationMode = true,
                useVoiceCommunicationUsage = true,
                useVoiceCommunicationSource = true,
                communicationDeviceId = commMatch?.id,
                preferredOutputDeviceId = wiredHeadphones.id,
                preferredInputDeviceId = null,
                needsLegacyBluetoothSco = false,
                useLegacySpeakerphone = false,
                useCarEchoProfile = false,
                disableEchoGate = true,
                routeLabel = "Wired Headphones"
            )
        }

        // Rule 3d: Built-in phone speakerphone
        val speaker = communicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } ?: outputDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
        return LiveAudioRoutePlan(
            strategy = LiveRouteStrategy.PHONE_SPEAKER_COMMUNICATION,
            usePendantMic = false,
            useCommunicationMode = true,
            useVoiceCommunicationUsage = true,
            useVoiceCommunicationSource = true,
            communicationDeviceId = speaker?.id,
            preferredOutputDeviceId = speaker?.id,
            preferredInputDeviceId = null,
            needsLegacyBluetoothSco = false,
            useLegacySpeakerphone = true,
            useCarEchoProfile = false,
            disableEchoGate = false,
            routeLabel = "Phone Speaker"
        )
    }

    /**
     * Builds the Android Auto media-stream fallback plan used when no Bluetooth HFP/SCO or BLE
     * communication link is available (e.g. USB-only Android Auto / Desktop Head Unit) or when
     * activating a communication device fails in car mode.
     */
    fun buildCarMediaFallbackPlan(
        inputDevices: List<AudioDeviceSnapshot>,
        routeLabel: String = "Car Media Audio"
    ): LiveAudioRoutePlan {
        val externalInput = findBestCarMediaExternalInput(inputDevices)
        return LiveAudioRoutePlan(
            strategy = LiveRouteStrategy.CAR_MEDIA_FALLBACK,
            usePendantMic = false,
            useCommunicationMode = false,
            useVoiceCommunicationUsage = false,
            useVoiceCommunicationSource = false,
            communicationDeviceId = null,
            preferredOutputDeviceId = null,
            preferredInputDeviceId = externalInput?.id,
            needsLegacyBluetoothSco = false,
            useLegacySpeakerphone = false,
            useCarEchoProfile = true,
            disableEchoGate = false,
            routeLabel = routeLabel
        )
    }

    private fun findPreferredBluetoothCommDevice(devices: List<AudioDeviceSnapshot>): AudioDeviceSnapshot? {
        return devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
    }

    private fun findPreferredWiredHeadset(devices: List<AudioDeviceSnapshot>): AudioDeviceSnapshot? {
        return devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
    }

    private fun findBestCarMediaExternalInput(inputDevices: List<AudioDeviceSnapshot>): AudioDeviceSnapshot? {
        return inputDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            ?: inputDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE }
            ?: inputDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
    }

    private fun findMatchingDevice(
        candidates: List<AudioDeviceSnapshot>,
        target: AudioDeviceSnapshot
    ): AudioDeviceSnapshot? {
        if (target.address.isNotBlank()) {
            candidates.firstOrNull {
                it.type == target.type && it.address == target.address
            }?.let { return it }
        }
        return candidates.firstOrNull { it.type == target.type }
    }

    private fun isCommunicationCapableOutput(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }
}
