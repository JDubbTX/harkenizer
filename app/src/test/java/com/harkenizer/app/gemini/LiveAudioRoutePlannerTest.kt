package com.harkenizer.app.gemini

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAudioRoutePlannerTest {

    @Test
    fun carModeWithBluetoothScoRoutesBothInputAndOutputToCarAndOverridesPendant() {
        val btComm = AudioDeviceSnapshot(
            id = 101,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "My Car HandsFree",
            address = "AA:BB:CC:DD:EE:01"
        )
        val btOut = AudioDeviceSnapshot(
            id = 201,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "My Car HandsFree",
            address = "AA:BB:CC:DD:EE:01"
        )
        val btIn = AudioDeviceSnapshot(
            id = 301,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "My Car HandsFree",
            address = "AA:BB:CC:DD:EE:01"
        )
        val builtinSpeaker = AudioDeviceSnapshot(
            id = 1,
            type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            name = "Speaker"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = true,
            requestedPendantMic = true,
            communicationDevices = listOf(builtinSpeaker, btComm),
            outputDevices = listOf(builtinSpeaker, btOut),
            inputDevices = listOf(btIn)
        )

        assertEquals(LiveRouteStrategy.BLUETOOTH_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertTrue(plan.useCommunicationMode)
        assertTrue(plan.useVoiceCommunicationUsage)
        assertTrue(plan.useVoiceCommunicationSource)
        assertEquals(101, plan.communicationDeviceId)
        assertEquals(201, plan.preferredOutputDeviceId)
        assertEquals(301, plan.preferredInputDeviceId)
        assertTrue(plan.needsLegacyBluetoothSco)
        assertFalse(plan.useLegacySpeakerphone)
        assertTrue(plan.useCarEchoProfile)
        assertFalse(plan.disableEchoGate)
        assertEquals("Car Audio (My Car HandsFree)", plan.routeLabel)
    }

    @Test
    fun carModeWithBleHeadsetRoutesFullDuplexCarAudio() {
        val bleComm = AudioDeviceSnapshot(
            id = 102,
            type = AudioDeviceInfo.TYPE_BLE_HEADSET,
            name = "Car LE Audio",
            address = "AA:BB:CC:DD:EE:02"
        )
        val bleIn = AudioDeviceSnapshot(
            id = 302,
            type = AudioDeviceInfo.TYPE_BLE_HEADSET,
            name = "Car LE Audio",
            address = "AA:BB:CC:DD:EE:02"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = true,
            requestedPendantMic = false,
            communicationDevices = listOf(bleComm),
            outputDevices = listOf(bleComm),
            inputDevices = listOf(bleIn)
        )

        assertEquals(LiveRouteStrategy.BLUETOOTH_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertTrue(plan.useCommunicationMode)
        assertTrue(plan.useVoiceCommunicationUsage)
        assertTrue(plan.useVoiceCommunicationSource)
        assertEquals(102, plan.communicationDeviceId)
        assertEquals(102, plan.preferredOutputDeviceId)
        assertEquals(302, plan.preferredInputDeviceId)
        assertFalse(plan.needsLegacyBluetoothSco)
        assertTrue(plan.useCarEchoProfile)
        assertEquals("Car Audio (Car LE Audio)", plan.routeLabel)
    }

    @Test
    fun carModeWithoutBluetoothFallsBackToCarMediaOutputInsteadOfPhoneEarpiece() {
        val builtinSpeaker = AudioDeviceSnapshot(
            id = 1,
            type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            name = "Speaker"
        )
        val usbMic = AudioDeviceSnapshot(
            id = 401,
            type = AudioDeviceInfo.TYPE_USB_DEVICE,
            name = "USB Car Mic"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = true,
            requestedPendantMic = true,
            communicationDevices = listOf(builtinSpeaker),
            outputDevices = listOf(builtinSpeaker),
            inputDevices = listOf(usbMic)
        )

        assertEquals(LiveRouteStrategy.CAR_MEDIA_FALLBACK, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertFalse(plan.useCommunicationMode)
        assertFalse(plan.useVoiceCommunicationUsage)
        assertFalse(plan.useVoiceCommunicationSource)
        assertNull(plan.communicationDeviceId)
        assertNull(plan.preferredOutputDeviceId)
        assertEquals(401, plan.preferredInputDeviceId)
        assertTrue(plan.useCarEchoProfile)
        assertFalse(plan.disableEchoGate)
        assertEquals("Car Media Audio", plan.routeLabel)
    }

    @Test
    fun nonCarBluetoothHeadsetUsesCommunicationRoute() {
        val btComm = AudioDeviceSnapshot(
            id = 110,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Pixel Buds Pro"
        )
        val btIn = AudioDeviceSnapshot(
            id = 310,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Pixel Buds Pro"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = false,
            requestedPendantMic = false,
            communicationDevices = listOf(btComm),
            outputDevices = listOf(btComm),
            inputDevices = listOf(btIn)
        )

        assertEquals(LiveRouteStrategy.BLUETOOTH_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertTrue(plan.useCommunicationMode)
        assertEquals(110, plan.communicationDeviceId)
        assertEquals(310, plan.preferredInputDeviceId)
        assertTrue(plan.useCarEchoProfile)
        assertEquals("Pixel Buds Pro", plan.routeLabel)
    }

    @Test
    fun nonCarWiredHeadsetDisablesEchoGateAndRoutesToHeadset() {
        val usbHeadsetOut = AudioDeviceSnapshot(
            id = 120,
            type = AudioDeviceInfo.TYPE_USB_HEADSET,
            name = "USB-C Earbuds"
        )
        val usbHeadsetIn = AudioDeviceSnapshot(
            id = 320,
            type = AudioDeviceInfo.TYPE_USB_HEADSET,
            name = "USB-C Earbuds"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = false,
            requestedPendantMic = false,
            communicationDevices = listOf(usbHeadsetOut),
            outputDevices = listOf(usbHeadsetOut),
            inputDevices = listOf(usbHeadsetIn)
        )

        assertEquals(LiveRouteStrategy.WIRED_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertTrue(plan.useCommunicationMode)
        assertTrue(plan.useVoiceCommunicationUsage)
        assertTrue(plan.useVoiceCommunicationSource)
        assertEquals(120, plan.communicationDeviceId)
        assertEquals(120, plan.preferredOutputDeviceId)
        assertEquals(320, plan.preferredInputDeviceId)
        assertTrue(plan.disableEchoGate)
        assertFalse(plan.useCarEchoProfile)
        assertEquals("USB-C Earbuds", plan.routeLabel)
    }

    @Test
    fun nonCarPhoneOnlyRoutesToBuiltinSpeaker() {
        val speaker = AudioDeviceSnapshot(
            id = 1,
            type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            name = "Phone Speaker"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = false,
            requestedPendantMic = false,
            communicationDevices = listOf(speaker),
            outputDevices = listOf(speaker),
            inputDevices = emptyList()
        )

        assertEquals(LiveRouteStrategy.PHONE_SPEAKER_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertTrue(plan.useCommunicationMode)
        assertTrue(plan.useVoiceCommunicationUsage)
        assertTrue(plan.useVoiceCommunicationSource)
        assertEquals(1, plan.communicationDeviceId)
        assertEquals(1, plan.preferredOutputDeviceId)
        assertNull(plan.preferredInputDeviceId)
        assertTrue(plan.useLegacySpeakerphone)
        assertFalse(plan.disableEchoGate)
        assertFalse(plan.useCarEchoProfile)
        assertEquals("Phone Speaker", plan.routeLabel)
    }

    @Test
    fun nonCarPendantModePreservesMediaOutputAndPendantMic() {
        val a2dp = AudioDeviceSnapshot(
            id = 250,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            name = "Bluetooth Speaker"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = false,
            requestedPendantMic = true,
            communicationDevices = emptyList(),
            outputDevices = listOf(a2dp),
            inputDevices = emptyList()
        )

        assertEquals(LiveRouteStrategy.PENDANT_MEDIA, plan.strategy)
        assertTrue(plan.usePendantMic)
        assertFalse(plan.useCommunicationMode)
        assertFalse(plan.useVoiceCommunicationUsage)
        assertFalse(plan.useVoiceCommunicationSource)
        assertNull(plan.communicationDeviceId)
        assertNull(plan.preferredOutputDeviceId)
        assertNull(plan.preferredInputDeviceId)
        assertTrue(plan.useCarEchoProfile)
        assertEquals("Omi Pendant", plan.routeLabel)
    }

    @Test
    fun preferredInputAndOutputMatchByAddressWhenMultipleDevicesShareType() {
        val firstComm = AudioDeviceSnapshot(
            id = 10,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Watch",
            address = "11:22:33:44:55:01"
        )
        val watchOut = AudioDeviceSnapshot(
            id = 20,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Watch",
            address = "11:22:33:44:55:01"
        )
        val carOut = AudioDeviceSnapshot(
            id = 21,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Car",
            address = "11:22:33:44:55:02"
        )
        val carIn = AudioDeviceSnapshot(
            id = 31,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Car",
            address = "11:22:33:44:55:02"
        )
        val watchIn = AudioDeviceSnapshot(
            id = 30,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Watch",
            address = "11:22:33:44:55:01"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = true,
            requestedPendantMic = false,
            communicationDevices = listOf(firstComm),
            outputDevices = listOf(carOut, watchOut),
            inputDevices = listOf(carIn, watchIn)
        )

        assertEquals(20, plan.preferredOutputDeviceId)
        assertEquals(30, plan.preferredInputDeviceId)
    }

    @Test
    fun carModeFindsBluetoothScoFromOutputDevicesWhenNotYetInCommunicationDevices() {
        val earpiece = AudioDeviceSnapshot(
            id = 2,
            type = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            name = "Earpiece"
        )
        val speaker = AudioDeviceSnapshot(
            id = 3,
            type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            name = "Speaker"
        )
        val carScoOut = AudioDeviceSnapshot(
            id = 201,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Car HandsFree",
            address = "AA:BB:CC:DD:EE:09"
        )
        val carScoIn = AudioDeviceSnapshot(
            id = 301,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Car HandsFree",
            address = "AA:BB:CC:DD:EE:09"
        )

        val plan = LiveAudioRoutePlanner.plan(
            preferCarAudio = true,
            requestedPendantMic = true,
            communicationDevices = listOf(earpiece, speaker),
            outputDevices = listOf(earpiece, speaker, carScoOut),
            inputDevices = listOf(carScoIn)
        )

        assertEquals(LiveRouteStrategy.BLUETOOTH_COMMUNICATION, plan.strategy)
        assertFalse(plan.usePendantMic)
        assertEquals(201, plan.communicationDeviceId)
        assertEquals(201, plan.preferredOutputDeviceId)
        assertEquals(301, plan.preferredInputDeviceId)
        assertEquals("Car Audio (Car HandsFree)", plan.routeLabel)
    }

    @Test
    fun carMediaFallbackSupportsCustomLabel() {
        val usbMic = AudioDeviceSnapshot(
            id = 405,
            type = AudioDeviceInfo.TYPE_USB_DEVICE,
            name = "USB Mic"
        )

        val plan = LiveAudioRoutePlanner.buildCarMediaFallbackPlan(
            inputDevices = listOf(usbMic),
            routeLabel = "Bluetooth Media Audio"
        )

        assertEquals(LiveRouteStrategy.CAR_MEDIA_FALLBACK, plan.strategy)
        assertFalse(plan.useCommunicationMode)
        assertFalse(plan.useVoiceCommunicationUsage)
        assertFalse(plan.useVoiceCommunicationSource)
        assertEquals(405, plan.preferredInputDeviceId)
        assertEquals("Bluetooth Media Audio", plan.routeLabel)
    }
}
