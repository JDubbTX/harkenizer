package com.harkenizer.app.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveEchoGateTest {

    @Test
    fun bluetoothCarRouteSuppressesEchoDuringPlaybackAndTail() {
        val gate = LiveEchoGate.forRoute(
            usePendantMic = false,
            hasWiredHeadphones = false,
            hasBluetoothAudio = true
        )
        assertTrue(gate.enabled)
        assertEquals(950L, gate.echoTailMs)

        gate.recordPlaybackChunk(durationMs = 200L, rms = 0.20f, nowMs = 1000L)

        // During playback (1050ms <= 1200ms + 950ms), moderate echo is suppressed
        assertEquals(LiveEchoGate.GateDecision.SUPPRESS, gate.evaluateInput(0.25f, 1050L))

        // Inside the 950ms cabin acoustic tail (1800ms < 2150ms), tail echo stays suppressed
        assertEquals(LiveEchoGate.GateDecision.SUPPRESS, gate.evaluateInput(0.25f, 1800L))

        // Once the acoustic tail expires (>= 2150ms), speech passes normally
        assertEquals(LiveEchoGate.GateDecision.PASS, gate.evaluateInput(0.15f, 2200L))
    }

    @Test
    fun sustainedLoudHumanBargeInBreaksThroughAfterThreeChunks() {
        val gate = LiveEchoGate.forRoute(
            usePendantMic = false,
            hasWiredHeadphones = false,
            hasBluetoothAudio = true
        )
        gate.recordPlaybackChunk(durationMs = 500L, rms = 0.25f, nowMs = 1000L)

        // Threshold = max(0.38f, 0.25f * 2.0f) = 0.50f
        // Two loud spikes should stay suppressed so brief echo pops don't interrupt Gemini
        assertEquals(LiveEchoGate.GateDecision.SUPPRESS, gate.evaluateInput(0.60f, 1100L))
        assertEquals(LiveEchoGate.GateDecision.SUPPRESS, gate.evaluateInput(0.60f, 1200L))

        // Third consecutive loud chunk confirms genuine human barge-in and resets playback window
        assertEquals(LiveEchoGate.GateDecision.BARGE_IN, gate.evaluateInput(0.60f, 1300L))

        // Playback window is cleared after barge-in, so immediate follow-up speech passes
        assertEquals(LiveEchoGate.GateDecision.PASS, gate.evaluateInput(0.12f, 1400L))
    }

    @Test
    fun wiredHeadphonesDisableGateWhenUsingPhoneMic() {
        val gate = LiveEchoGate.forRoute(
            usePendantMic = false,
            hasWiredHeadphones = true,
            hasBluetoothAudio = false
        )
        assertFalse(gate.enabled)
        gate.recordPlaybackChunk(durationMs = 400L, rms = 0.30f, nowMs = 1000L)
        assertEquals(LiveEchoGate.GateDecision.PASS, gate.evaluateInput(0.08f, 1050L))
    }

    @Test
    fun carAudioEnablesAggressiveEchoGateEvenWithoutBluetooth() {
        val gate = LiveEchoGate.forRoute(
            usePendantMic = false,
            hasWiredHeadphones = true,
            hasBluetoothAudio = false,
            isCarAudio = true
        )
        assertTrue(gate.enabled)
        assertEquals(950L, gate.echoTailMs)
        gate.recordPlaybackChunk(durationMs = 300L, rms = 0.25f, nowMs = 1000L)
        assertEquals(LiveEchoGate.GateDecision.SUPPRESS, gate.evaluateInput(0.25f, 1100L))
        assertEquals(LiveEchoGate.GateDecision.PASS, gate.evaluateInput(0.15f, 2300L))
    }
}
