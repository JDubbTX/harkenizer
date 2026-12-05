package com.harkenizer.app.gemini

import kotlin.math.max

/**
 * Adaptive half-duplex echo gate for Gemini Live 2-way voice sessions.
 *
 * Suppresses outgoing mic audio while Gemini's spoken audio is playing through car speakers
 * or the phone loudspeaker (plus a configurable acoustic tail), while still allowing genuine
 * loud human barge-in when sustained across multiple consecutive chunks.
 */
class LiveEchoGate(
    val enabled: Boolean,
    val echoTailMs: Long,
    val minBargeInRms: Float,
    val outputMultiplier: Float,
    val requiredBargeInChunks: Int
) {
    enum class GateDecision {
        PASS,
        SUPPRESS,
        BARGE_IN
    }

    @Volatile
    private var estimatedPlaybackEndMs: Long = 0L

    @Volatile
    private var recentOutputRms: Float = 0f

    private var loudBargeInStreak: Int = 0

    @Synchronized
    fun recordPlaybackChunk(durationMs: Long, rms: Float, nowMs: Long) {
        estimatedPlaybackEndMs = max(estimatedPlaybackEndMs, nowMs) + durationMs
        recentOutputRms = rms
    }

    @Synchronized
    fun extendPlaybackTail(minEndMs: Long) {
        if (minEndMs > estimatedPlaybackEndMs) {
            estimatedPlaybackEndMs = minEndMs
        }
    }

    @Synchronized
    fun resetPlayback() {
        estimatedPlaybackEndMs = 0L
        recentOutputRms = 0f
        loudBargeInStreak = 0
    }

    @Synchronized
    fun evaluateInput(inputRms: Float, nowMs: Long): GateDecision {
        if (!enabled) return GateDecision.PASS
        if (nowMs >= estimatedPlaybackEndMs + echoTailMs) {
            loudBargeInStreak = 0
            return GateDecision.PASS
        }

        val threshold = max(minBargeInRms, recentOutputRms * outputMultiplier)
        return if (inputRms >= threshold) {
            loudBargeInStreak++
            if (loudBargeInStreak >= requiredBargeInChunks) {
                resetPlayback()
                GateDecision.BARGE_IN
            } else {
                GateDecision.SUPPRESS
            }
        } else {
            loudBargeInStreak = 0
            GateDecision.SUPPRESS
        }
    }

    companion object {
        /**
         * Builds a route-appropriate echo gate:
         * - Wired/USB headset with phone mic (outside car mode): disabled (isolated acoustic path).
         * - Bluetooth / car HFP-SCO/A2DP or car speaker audio: aggressive gating (long cabin tail + 3-chunk barge-in).
         * - Phone loudspeaker or pendant near loudspeaker: moderate gating.
         */
        fun forRoute(
            usePendantMic: Boolean,
            hasWiredHeadphones: Boolean,
            hasBluetoothAudio: Boolean,
            isCarAudio: Boolean = false
        ): LiveEchoGate {
            return when {
                !usePendantMic && hasWiredHeadphones && !isCarAudio -> LiveEchoGate(
                    enabled = false,
                    echoTailMs = 0L,
                    minBargeInRms = 0f,
                    outputMultiplier = 1.0f,
                    requiredBargeInChunks = 1
                )
                hasBluetoothAudio || isCarAudio -> LiveEchoGate(
                    enabled = true,
                    echoTailMs = 950L,
                    minBargeInRms = 0.38f,
                    outputMultiplier = 2.0f,
                    requiredBargeInChunks = 3
                )
                else -> LiveEchoGate(
                    enabled = true,
                    echoTailMs = 550L,
                    minBargeInRms = 0.28f,
                    outputMultiplier = 1.6f,
                    requiredBargeInChunks = 2
                )
            }
        }
    }
}
