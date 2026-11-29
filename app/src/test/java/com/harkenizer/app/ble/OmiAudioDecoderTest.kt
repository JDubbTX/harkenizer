package com.harkenizer.app.ble

import io.github.jaredmdobson.OpusApplication
import io.github.jaredmdobson.OpusEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class OmiAudioDecoderTest {

    @Test
    fun parsesButtonPayloads() {
        assertEquals(OmiButtonEvent.SINGLE_TAP, OmiButtonEvent.fromPayload(byteArrayOf(1, 0, 0, 0)))
        assertEquals(OmiButtonEvent.DOUBLE_TAP, OmiButtonEvent.fromPayload(byteArrayOf(2)))
        assertEquals(OmiButtonEvent.TRIPLE_TAP, OmiButtonEvent.fromPayload(byteArrayOf(3)))
        assertEquals(OmiButtonEvent.LONG_PRESS, OmiButtonEvent.fromPayload(byteArrayOf(4)))
        assertEquals(OmiButtonEvent.UNKNOWN, OmiButtonEvent.fromPayload(byteArrayOf()))
    }

    @Test
    fun decodesFragmentedOpusFramesWith3ByteHeader() {
        val encoder = OpusEncoder(16000, 1, OpusApplication.OPUS_APPLICATION_VOIP)
        val inputPcm = ShortArray(320) { i ->
            (sin(2.0 * PI * 440.0 * i / 16000.0) * 12000.0).toInt().toShort()
        }
        val encodedBuf = ByteArray(400)
        val encodedLen = encoder.encode(inputPcm, 0, 320, encodedBuf, 0, encodedBuf.size)
        val opusFrame = encodedBuf.copyOf(encodedLen)
        assertTrue(opusFrame.size > 4)

        val decoder = OmiAudioDecoder().apply { setCodec(OmiAudioCodec.OPUS_FS320) }

        // Split opus frame across 2 BLE notification fragments
        val split = opusFrame.size / 2
        val frag0 = byteArrayOf(1, 0, 0) + opusFrame.copyOfRange(0, split)
        val frag1 = byteArrayOf(1, 0, 1) + opusFrame.copyOfRange(split, opusFrame.size)
        // Next packet start (fragIndex == 0) triggers decode of the completed previous frame
        val nextStart = byteArrayOf(2, 0, 0) + opusFrame

        assertNull(decoder.onBlePacket(frag0))
        assertNull(decoder.onBlePacket(frag1))
        val decoded = decoder.onBlePacket(nextStart)
        assertNotNull(decoded)
        assertEquals(320, decoded!!.size)
        assertTrue(OmiAudioDecoder.computeNormalizedRms(decoded) > 0.05f)
    }

    @Test
    fun decodesPcm16AndUpsamplesPcm8() {
        val decoder16 = OmiAudioDecoder().apply { setCodec(OmiAudioCodec.PCM16) }
        val payload = byteArrayOf(0x00, 0x10, 0x00, 0x20) // 2 little-endian shorts: 4096, 8192
        assertNull(decoder16.onBlePacket(byteArrayOf(0, 0, 0) + payload))
        val out16 = decoder16.onBlePacket(byteArrayOf(1, 0, 0) + payload)
        assertNotNull(out16)
        assertEquals(2, out16!!.size)
        assertEquals(4096.toShort(), out16[0])
        assertEquals(8192.toShort(), out16[1])

        val decoder8 = OmiAudioDecoder().apply { setCodec(OmiAudioCodec.PCM8) }
        assertNull(decoder8.onBlePacket(byteArrayOf(0, 0, 0) + payload))
        val out8 = decoder8.onBlePacket(byteArrayOf(1, 0, 0) + payload)
        assertNotNull(out8)
        assertEquals(4, out8!!.size) // Upsampled 8kHz -> 16kHz doubles sample count
    }
}
