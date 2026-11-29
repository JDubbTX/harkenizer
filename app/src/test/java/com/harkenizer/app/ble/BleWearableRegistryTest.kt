package com.harkenizer.app.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BleWearableRegistryTest {

    @Test
    fun matchAdvertisement_byOmiServiceUuid_returnsOmiDriver() {
        val driver = BleWearableRegistry.matchAdvertisement(
            deviceName = "Unnamed Wearable",
            advertisedServiceUuids = listOf(OmiProtocol.AUDIO_SERVICE_UUID)
        )
        assertEquals(OmiWearableDriver, driver)
    }

    @Test
    fun matchAdvertisement_byKnownNames_returnsOmiDriver() {
        listOf("Omi", "Omi DevKit", "Friend Pendant").forEach { name ->
            val driver = BleWearableRegistry.matchAdvertisement(
                deviceName = name,
                advertisedServiceUuids = emptyList()
            )
            assertEquals("Expected OmiWearableDriver for '$name'", OmiWearableDriver, driver)
        }
    }

    @Test
    fun matchAdvertisement_unrelatedDevice_returnsNull() {
        val unrelatedUuid = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb") // Heart Rate
        val driver = BleWearableRegistry.matchAdvertisement(
            deviceName = "Living Room Speaker",
            advertisedServiceUuids = listOf(unrelatedUuid)
        )
        assertNull(driver)
    }

    @Test
    fun isStrongServiceMatch_checksPrimaryAudioUuid() {
        assertTrue(OmiWearableDriver.isStrongServiceMatch(listOf(OmiProtocol.AUDIO_SERVICE_UUID)))
        assertFalse(OmiWearableDriver.isStrongServiceMatch(listOf(OmiProtocol.BATTERY_SERVICE_UUID)))
        assertFalse(OmiWearableDriver.isStrongServiceMatch(emptyList()))
    }
}
