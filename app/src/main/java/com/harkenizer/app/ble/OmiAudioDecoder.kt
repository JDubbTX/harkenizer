package com.harkenizer.app.ble

import android.util.Log
import io.github.jaredmdobson.OpusDecoder
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * Reassembles fragmented Omi BLE audio packets (3-byte header: uint16 LE packetNum + uint8 fragIndex)
 * and decodes Opus / PCM / MuLaw payloads into 16kHz 16-bit mono PCM samples.
 */
class OmiAudioDecoder : WearableAudioDecoder {
    private var codec: OmiAudioCodec = OmiAudioCodec.OPUS
    private var opusDecoder: OpusDecoder? = null
    private val frameBuffer = ByteArrayOutputStream(512)
    private var lastPacketNumber: Int = -1
    private var lastFragmentIndex: Int = -1
    private val opusScratch = ShortArray(960) // Supports up to 60ms @ 16kHz

    @Synchronized
    override fun setCodec(newCodec: OmiAudioCodec) {
        codec = newCodec
        frameBuffer.reset()
        lastPacketNumber = -1
        lastFragmentIndex = -1
        opusDecoder = if (newCodec == OmiAudioCodec.OPUS || newCodec == OmiAudioCodec.OPUS_FS320) {
            try {
                OpusDecoder(OmiProtocol.TARGET_SAMPLE_RATE, 1)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize OpusDecoder", e)
                null
            }
        } else {
            null
        }
    }

    @Synchronized
    override fun reset() {
        frameBuffer.reset()
        lastPacketNumber = -1
        lastFragmentIndex = -1
    }

    /**
     * Feed a raw BLE notification from Omi AUDIO_DATA_CHAR_UUID.
     * Returns decoded 16kHz 16-bit mono PCM samples when a complete frame is ready, or null if still assembling.
     */
    @Synchronized
    override fun onBlePacket(raw: ByteArray): ShortArray? {
        if (raw.size <= OmiProtocol.HEADER_SIZE_BYTES) return null

        val packetNum = (raw[0].toInt() and 0xFF) or ((raw[1].toInt() and 0xFF) shl 8)
        val fragIndex = raw[2].toInt() and 0xFF
        val payloadOffset = OmiProtocol.HEADER_SIZE_BYTES
        val payloadLen = raw.size - payloadOffset

        var completedFrame: ByteArray? = null

        if (fragIndex == 0) {
            // Start of a new audio frame — flush previously assembled frame if present
            if (frameBuffer.size() > 0) {
                completedFrame = frameBuffer.toByteArray()
                frameBuffer.reset()
            }
            frameBuffer.write(raw, payloadOffset, payloadLen)
            lastPacketNumber = packetNum
            lastFragmentIndex = 0
        } else {
            // Continuation fragment of current frame
            if (lastPacketNumber != -1 && fragIndex == lastFragmentIndex + 1) {
                frameBuffer.write(raw, payloadOffset, payloadLen)
                lastFragmentIndex = fragIndex
            } else {
                // Out-of-order or lost fragment; discard incomplete buffer
                frameBuffer.reset()
                lastPacketNumber = -1
                lastFragmentIndex = -1
            }
        }

        return completedFrame?.let { decodeFrame(it) }
    }

    /**
     * Decodes a single raw audio frame unpacked from pendant offline storage
     * (without BLE packet-header reassembly).
     */
    @Synchronized
    fun decodeRawFrame(payload: ByteArray): ShortArray? = decodeFrame(payload)

    private fun decodeFrame(payload: ByteArray): ShortArray? {
        if (payload.isEmpty()) return null
        return when (codec) {
            OmiAudioCodec.OPUS, OmiAudioCodec.OPUS_FS320 -> decodeOpus(payload)
            OmiAudioCodec.PCM16 -> bytesToPcm16(payload)
            OmiAudioCodec.PCM8 -> upsample8kTo16k(bytesToPcm16(payload))
            OmiAudioCodec.MULAW16 -> decodeMuLaw(payload)
            OmiAudioCodec.MULAW8 -> upsample8kTo16k(decodeMuLaw(payload))
        }
    }

    private fun decodeOpus(payload: ByteArray): ShortArray? {
        val decoder = opusDecoder ?: try {
            OpusDecoder(OmiProtocol.TARGET_SAMPLE_RATE, 1).also { opusDecoder = it }
        } catch (e: Exception) {
            Log.e(TAG, "OpusDecoder creation failed", e)
            return null
        }

        return try {
            val decodedSamples = decoder.decode(
                payload,
                0,
                payload.size,
                opusScratch,
                0,
                opusScratch.size,
                false
            )
            if (decodedSamples > 0) {
                opusScratch.copyOf(decodedSamples)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Skipping corrupt Opus frame (${payload.size} bytes): ${e.message}")
            null
        }
    }

    private fun bytesToPcm16(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun decodeMuLaw(bytes: ByteArray): ShortArray {
        val out = ShortArray(bytes.size)
        for (i in bytes.indices) {
            var mu = (bytes[i].toInt() and 0xFF).inv()
            val sign = mu and 0x80
            val exponent = (mu shr 4) and 0x07
            val mantissa = mu and 0x0F
            var sample = ((mantissa shl 3) + 0x84) shl exponent
            sample -= 0x84
            out[i] = (if (sign != 0) -sample else sample).toShort()
        }
        return out
    }

    private fun upsample8kTo16k(samples8k: ShortArray): ShortArray {
        if (samples8k.isEmpty()) return samples8k
        val out = ShortArray(samples8k.size * 2)
        for (i in samples8k.indices) {
            val cur = samples8k[i].toInt()
            val next = if (i + 1 < samples8k.size) samples8k[i + 1].toInt() else cur
            out[i * 2] = cur.toShort()
            out[i * 2 + 1] = ((cur + next) / 2).toShort()
        }
        return out
    }

    companion object {
        private const val TAG = "OmiAudioDecoder"

        fun computeNormalizedRms(samples: ShortArray): Float {
            if (samples.isEmpty()) return 0f
            var sumSq = 0.0
            for (s in samples) {
                val n = s / 32768.0
                sumSq += n * n
            }
            val rms = sqrt(sumSq / samples.size).toFloat()
            // Boost slightly for visual responsiveness
            return (rms * 4.5f).coerceIn(0f, 1f)
        }

        fun pcm16ToLittleEndianBytes(samples: ShortArray): ByteArray {
            val out = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val s = samples[i].toInt()
                out[i * 2] = (s and 0xFF).toByte()
                out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return out
        }

        fun pcm16ToFloatArray(samples: ShortArray): FloatArray {
            val out = FloatArray(samples.size)
            for (i in samples.indices) {
                out[i] = samples[i] / 32768f
            }
            return out
        }
    }
}
