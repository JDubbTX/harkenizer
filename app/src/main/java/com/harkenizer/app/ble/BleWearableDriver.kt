package com.harkenizer.app.ble

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import java.util.UUID

/**
 * Decodes raw incoming BLE audio packets from a wearable into 16kHz 16-bit mono PCM samples
 * expected by Harkenizer's Whisper transcriber and VAD pipeline.
 */
interface WearableAudioDecoder {
    fun setCodec(newCodec: OmiAudioCodec)
    fun reset()
    fun onBlePacket(raw: ByteArray): ShortArray?
}

/**
 * Pluggable BLE wearable hardware driver contract.
 *
 * Harkenizer ships with [OmiWearableDriver] out of the box. Open-source contributors who own
 * other AI wearables (such as Limitless Pendant, Plaud Note / NotePin, or smart AI glasses)
 * can implement this interface and register their driver in [BleWearableRegistry.drivers].
 *
 * Typical workflow to add a new wearable:
 * 1. Create a `<DeviceName>WearableDriver` implementing [BleWearableDriver] and a [WearableAudioDecoder]
 *    that outputs 16kHz 16-bit mono PCM [ShortArray] frames.
 * 2. Implement [matchesAdvertisement] and [matchesGattServices] for your device's BLE UUIDs / name prefix.
 * 3. Add your driver object to [BleWearableRegistry.drivers].
 */
interface BleWearableDriver {
    /** Stable identifier for logs and persistence (e.g. "omi", "limitless"). */
    val driverId: String

    /** Human-readable device family name shown in the UI (e.g. "Omi Pendant"). */
    val displayName: String

    /** Primary BLE GATT service UUID carrying streamed audio. */
    val primaryAudioServiceUuid: UUID

    /** Characteristic UUID that sends audio notifications (`AUDIO_DATA`). */
    val audioDataCharUuid: UUID

    /** Optional characteristic UUID describing the active codec (`AUDIO_CODEC`). */
    val audioCodecCharUuid: UUID?

    /** Optional BLE service/characteristic for hardware button tap events. */
    val buttonServiceUuid: UUID?
    val buttonTriggerCharUuid: UUID?

    /** Optional settings service for hardware mute/LED state feedback. */
    val settingsServiceUuid: UUID?

    /** Optional standard or custom battery service & level characteristic. */
    val batteryServiceUuid: UUID?
        get() = OmiProtocol.BATTERY_SERVICE_UUID
    val batteryLevelCharUuid: UUID?
        get() = OmiProtocol.BATTERY_LEVEL_CHAR_UUID

    /** Returns true if a BLE scan advertisement likely belongs to this wearable family. */
    fun matchesAdvertisement(deviceName: String?, advertisedServiceUuids: List<UUID>): Boolean

    /** Returns true when advertised BLE service UUIDs unambiguously identify this driver. */
    fun isStrongServiceMatch(advertisedServiceUuids: List<UUID>): Boolean =
        primaryAudioServiceUuid in advertisedServiceUuids

    /** Returns true if discovered GATT services belong to this driver. */
    fun matchesGattServices(serviceUuids: Collection<UUID>): Boolean =
        primaryAudioServiceUuid in serviceUuids

    /** Instantiates a fresh decoder for a newly connected BLE session. */
    fun createDecoder(): WearableAudioDecoder

    /** Maps raw codec characteristic bytes to [OmiAudioCodec]. */
    fun decodeCodec(payload: ByteArray): OmiAudioCodec = OmiAudioCodec.OPUS

    /** Maps raw button notification bytes to [OmiButtonEvent]. */
    fun decodeButtonEvent(payload: ByteArray): OmiButtonEvent = OmiButtonEvent.UNKNOWN

    /**
     * Optional GATT characteristic writes to reflect app-side pause/resume on hardware LEDs or mute state.
     */
    fun buildHardwarePauseWrites(
        gatt: BluetoothGatt,
        paused: Boolean,
        savedLedBrightness: Int
    ): List<Pair<BluetoothGattCharacteristic, ByteArray>> = emptyList()
}

/**
 * Built-in driver for BasedHardware Omi / Friend / DevKit wearables.
 */
object OmiWearableDriver : BleWearableDriver {
    override val driverId: String = "omi"
    override val displayName: String = "Omi Pendant"

    override val primaryAudioServiceUuid: UUID = OmiProtocol.AUDIO_SERVICE_UUID
    override val audioDataCharUuid: UUID = OmiProtocol.AUDIO_DATA_CHAR_UUID
    override val audioCodecCharUuid: UUID = OmiProtocol.AUDIO_CODEC_CHAR_UUID

    override val buttonServiceUuid: UUID = OmiProtocol.BUTTON_SERVICE_UUID
    override val buttonTriggerCharUuid: UUID = OmiProtocol.BUTTON_TRIGGER_CHAR_UUID

    override val settingsServiceUuid: UUID = OmiProtocol.SETTINGS_SERVICE_UUID

    override fun matchesAdvertisement(
        deviceName: String?,
        advertisedServiceUuids: List<UUID>
    ): Boolean {
        if (isStrongServiceMatch(advertisedServiceUuids)) return true
        val name = deviceName.orEmpty()
        return name.contains("omi", ignoreCase = true) ||
            name.contains("friend", ignoreCase = true) ||
            name.contains("devkit", ignoreCase = true)
    }

    override fun createDecoder(): WearableAudioDecoder = OmiAudioDecoder()

    override fun decodeCodec(payload: ByteArray): OmiAudioCodec {
        if (payload.isEmpty()) return OmiAudioCodec.OPUS
        return OmiAudioCodec.fromId(payload[0].toInt() and 0xFF)
    }

    override fun decodeButtonEvent(payload: ByteArray): OmiButtonEvent =
        OmiButtonEvent.fromPayload(payload)

    override fun buildHardwarePauseWrites(
        gatt: BluetoothGatt,
        paused: Boolean,
        savedLedBrightness: Int
    ): List<Pair<BluetoothGattCharacteristic, ByteArray>> {
        val settingsService = gatt.getService(OmiProtocol.SETTINGS_SERVICE_UUID) ?: return emptyList()
        val writes = mutableListOf<Pair<BluetoothGattCharacteristic, ByteArray>>()
        settingsService.getCharacteristic(OmiProtocol.CAPTURE_MUTE_CHAR_UUID)?.let { muteChar ->
            writes.add(muteChar to byteArrayOf(if (paused) 1 else 0))
        }
        settingsService.getCharacteristic(OmiProtocol.LED_DIM_RATIO_CHAR_UUID)?.let { ledDimChar ->
            val targetBrightness = if (paused) 0 else savedLedBrightness.coerceIn(10, 100)
            writes.add(ledDimChar to byteArrayOf(targetBrightness.toByte()))
        }
        return writes
    }
}

/**
 * Registry of supported BLE wearable drivers.
 *
 * Community contributors: register additional [BleWearableDriver] implementations in [drivers].
 */
object BleWearableRegistry {
    val drivers: List<BleWearableDriver> = listOf(
        OmiWearableDriver
    )

    /**
     * Returns the best matching driver for a BLE scan advertisement, preferring unambiguous
     * GATT service UUID matches before falling back to device-name heuristics.
     */
    fun matchAdvertisement(
        deviceName: String?,
        advertisedServiceUuids: List<UUID>
    ): BleWearableDriver? {
        return drivers.firstOrNull { it.isStrongServiceMatch(advertisedServiceUuids) }
            ?: drivers.firstOrNull { it.matchesAdvertisement(deviceName, advertisedServiceUuids) }
    }

    /**
     * Resolves the matching driver from an already-connected device's discovered GATT services.
     */
    fun matchGattServices(gatt: BluetoothGatt): BleWearableDriver? {
        val serviceUuids = gatt.services.map { it.uuid }
        return drivers.firstOrNull { it.matchesGattServices(serviceUuids) }
    }
}
