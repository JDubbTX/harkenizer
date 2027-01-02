package com.harkenizer.app.ble

import java.util.UUID

/**
 * Official BasedHardware Omi BLE GATT Protocol UUIDs and constants.
 */
object OmiProtocol {
    // Primary Omi Audio Service
    val AUDIO_SERVICE_UUID: UUID = UUID.fromString("19b10000-e8f2-537e-4f6c-d104768a1214")
    val AUDIO_DATA_CHAR_UUID: UUID = UUID.fromString("19b10001-e8f2-537e-4f6c-d104768a1214")
    val AUDIO_CODEC_CHAR_UUID: UUID = UUID.fromString("19b10002-e8f2-537e-4f6c-d104768a1214")

    // Omi Physical Button Service
    val BUTTON_SERVICE_UUID: UUID = UUID.fromString("23ba7924-0000-1000-7450-346eac492e92")
    val BUTTON_TRIGGER_CHAR_UUID: UUID = UUID.fromString("23ba7925-0000-1000-7450-346eac492e92")

    // Omi Settings & Hardware Control Service (CV1 / newer firmware)
    val SETTINGS_SERVICE_UUID: UUID = UUID.fromString("19b10010-e8f2-537e-4f6c-d104768a1214")
    val LED_DIM_RATIO_CHAR_UUID: UUID = UUID.fromString("19b10011-e8f2-537e-4f6c-d104768a1214")
    val CHARGING_STATUS_CHAR_UUID: UUID = UUID.fromString("19b10013-e8f2-537e-4f6c-d104768a1214")
    val CAPTURE_MUTE_CHAR_UUID: UUID = UUID.fromString("19b10015-e8f2-537e-4f6c-d104768a1214")

    // Omi Offline Storage Service (SD card / flash ring buffer / multi-file)
    val STORAGE_SERVICE_UUID: UUID = UUID.fromString("30295780-4301-eabd-2904-2849adfeae43")
    val STORAGE_DATA_STREAM_CHAR_UUID: UUID = UUID.fromString("30295781-4301-eabd-2904-2849adfeae43")
    val STORAGE_READ_CONTROL_CHAR_UUID: UUID = UUID.fromString("30295782-4301-eabd-2904-2849adfeae43")

    // Omi RTC Time Sync Service
    val TIME_SYNC_SERVICE_UUID: UUID = UUID.fromString("19b10030-e8f2-537e-4f6c-d104768a1214")
    val TIME_SYNC_WRITE_CHAR_UUID: UUID = UUID.fromString("19b10031-e8f2-537e-4f6c-d104768a1214")
    val TIME_SYNC_READ_CHAR_UUID: UUID = UUID.fromString("19b10032-e8f2-537e-4f6c-d104768a1214")

    // Standard Device Information Service (DIS)
    val DEVICE_INFO_SERVICE_UUID: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    val MODEL_NUMBER_CHAR_UUID: UUID = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
    val FIRMWARE_REVISION_CHAR_UUID: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    val HARDWARE_REVISION_CHAR_UUID: UUID = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")

    // Standard Battery Service
    val BATTERY_SERVICE_UUID: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL_CHAR_UUID: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    // Client Characteristic Configuration Descriptor (CCCD)
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val TARGET_SAMPLE_RATE = 16000
    const val HEADER_SIZE_BYTES = 3
}

enum class OmiAudioCodec(val id: Int, val label: String, val sampleRate: Int, val frameSamples: Int) {
    PCM16(0, "PCM 16kHz", 16000, 160),
    PCM8(1, "PCM 8kHz", 8000, 80),
    MULAW16(10, "MuLaw 16kHz", 16000, 160),
    MULAW8(11, "MuLaw 8kHz", 8000, 80),
    OPUS(20, "Opus 16kHz (10ms)", 16000, 160),
    OPUS_FS320(21, "Opus 16kHz (20ms)", 16000, 320);

    companion object {
        fun fromId(id: Int): OmiAudioCodec = entries.firstOrNull { it.id == id } ?: OPUS
    }
}

enum class OmiButtonEvent(val code: Int, val label: String) {
    SINGLE_TAP(1, "Single Tap"),
    DOUBLE_TAP(2, "Double Tap"),
    TRIPLE_TAP(3, "Triple Tap"),
    LONG_PRESS(4, "Long Press"),
    BUTTON_DOWN(5, "Button Down"),
    UNKNOWN(-1, "Unknown");

    companion object {
        fun fromPayload(bytes: ByteArray): OmiButtonEvent {
            if (bytes.isEmpty()) return UNKNOWN
            // Firmware sends little-endian uint32 or single byte depending on revision
            val code = bytes[0].toInt() and 0xFF
            return entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }
}
