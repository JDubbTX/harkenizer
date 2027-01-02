package com.harkenizer.app.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OmiStorageProtocolTest {

    @Test
    fun detectProtocolForFirmware_coversAllGenerations() {
        assertEquals(OmiStorageProtocolType.RING_BUFFER, OmiStorageProtocol.detectProtocolForFirmware("3.0.20"))
        assertEquals(OmiStorageProtocolType.RING_BUFFER, OmiStorageProtocol.detectProtocolForFirmware("3.0.26+pr27714"))
        assertEquals(OmiStorageProtocolType.RING_BUFFER, OmiStorageProtocol.detectProtocolForFirmware("3.1.0"))
        assertEquals(OmiStorageProtocolType.RING_BUFFER, OmiStorageProtocol.detectProtocolForFirmware("4.0.0-beta.1"))
        assertEquals(OmiStorageProtocolType.MULTI_FILE, OmiStorageProtocol.detectProtocolForFirmware("3.0.19"))
        assertEquals(OmiStorageProtocolType.MULTI_FILE, OmiStorageProtocol.detectProtocolForFirmware("3.0.17"))
        assertEquals(OmiStorageProtocolType.LEGACY_SDCARD, OmiStorageProtocol.detectProtocolForFirmware("3.0.16"))
        assertEquals(OmiStorageProtocolType.LEGACY_SDCARD, OmiStorageProtocol.detectProtocolForFirmware("2.0.10"))
        assertEquals(OmiStorageProtocolType.UNKNOWN, OmiStorageProtocol.detectProtocolForFirmware(null))
        assertEquals(OmiStorageProtocolType.UNKNOWN, OmiStorageProtocol.detectProtocolForFirmware("invalid"))
    }

    @Test
    fun encodeTimeSyncEpochSeconds_encodesLittleEndianUint32() {
        val encoded = OmiStorageProtocol.encodeTimeSyncEpochSeconds(0x6789ABCDL)
        assertArrayEquals(
            byteArrayOf(0xCD.toByte(), 0xAB.toByte(), 0x89.toByte(), 0x67.toByte()),
            encoded
        )
    }

    @Test
    fun parseRingStatus_parsesLittleEndianFields() {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(4440)
            .putInt(10)
            .putInt(8880)
            .putInt(1)
            .array()
        val status = OmiStorageProtocol.parseRingStatus(buf)
        assertNotNull(status)
        assertEquals(4440L, status!!.usedBytes)
        assertEquals(10L, status.unreadPackets)
        assertEquals(8880L, status.freeBytes)
        assertTrue(status.rtcValid)

        assertNull(OmiStorageProtocol.parseRingStatus(ByteArray(15)))
    }

    @Test
    fun parseRingInfo_supportsV0AndV1() {
        val v0 = ByteBuffer.allocate(31).order(ByteOrder.BIG_ENDIAN)
            .put(OmiStorageProtocol.NOTIFY_INFO.toByte())
            .putLong(100L) // readSeq
            .putLong(150L) // writeSeq
            .putInt(1000)  // capacity
            .putLong(3L)   // dropped
            .putShort(444) // packetSize
            .array()
        val parsedV0 = OmiStorageProtocol.parseRingInfo(v0)
        assertNotNull(parsedV0)
        assertEquals(100L, parsedV0!!.readSeq)
        assertEquals(150L, parsedV0.writeSeq)
        assertEquals(50L, parsedV0.unreadPackets)
        assertEquals(50L * 444L, parsedV0.usedBytes)
        assertEquals(1000L, parsedV0.capacityPackets)
        assertEquals(3L, parsedV0.droppedPackets)
        assertEquals(444, parsedV0.packetSize)
        assertNull(parsedV0.ringId)

        val v1 = ByteBuffer.allocate(41).order(ByteOrder.BIG_ENDIAN)
            .put(v0)
            .put(0x0F.toByte())
            .put(1.toByte())
            .putLong(0x1122334455667788L)
            .array()
        val parsedV1 = OmiStorageProtocol.parseRingInfo(v1)
        assertNotNull(parsedV1)
        assertEquals(0x0F, parsedV1!!.advertisedCaps)
        assertEquals(1, parsedV1.contractVersion)
        assertEquals(0x1122334455667788L, parsedV1.ringId)

        val wrongOpcode = v0.copyOf().apply { this[0] = 0x99.toByte() }
        assertNull(OmiStorageProtocol.parseRingInfo(wrongOpcode))
    }

    @Test
    fun parseRingReadBeginDoneAndAck() {
        val readBegin = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
            .put(OmiStorageProtocol.NOTIFY_READ_BEGIN.toByte())
            .putLong(42L)
            .putInt(7)
            .array()
        val rb = OmiStorageProtocol.parseRingReadBegin(readBegin)
        assertNotNull(rb)
        assertEquals(42L, rb!!.transferStartSeq)
        assertEquals(7L, rb.packetCount)

        val done = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
            .put(OmiStorageProtocol.NOTIFY_DONE.toByte())
            .put(0.toByte())
            .putLong(49L)
            .array()
        val dn = OmiStorageProtocol.parseRingDone(done)
        assertNotNull(dn)
        assertEquals(0, dn!!.status)
        assertEquals(49L, dn.nextSeq)

        val ack = OmiStorageProtocol.parseRingAck(byteArrayOf(0x01, 0x00, 0x0F))
        assertNotNull(ack)
        assertTrue(ack!!.isOk)
        assertEquals(0x0F, ack.grantedCaps)
    }

    @Test
    fun encodeRingReadAndAdvanceCommands() {
        val readAll = OmiStorageProtocol.encodeRingReadCommand(startSeq = 500L)
        assertEquals(9, readAll.size)
        assertEquals(0x11.toByte(), readAll[0])
        assertEquals(500L, ByteBuffer.wrap(readAll, 1, 8).order(ByteOrder.BIG_ENDIAN).long)

        val readCount = OmiStorageProtocol.encodeRingReadCommand(startSeq = 500L, packetCount = 12)
        assertEquals(13, readCount.size)
        assertEquals(12, ByteBuffer.wrap(readCount, 9, 4).order(ByteOrder.BIG_ENDIAN).int)

        val advNoId = OmiStorageProtocol.encodeRingAdvanceCommand(newReadSeq = 512L)
        assertEquals(9, advNoId.size)
        assertEquals(0x12.toByte(), advNoId[0])

        val advWithId = OmiStorageProtocol.encodeRingAdvanceCommand(newReadSeq = 512L, ringId = 99L)
        assertEquals(17, advWithId.size)
        assertEquals(0x15.toByte(), advWithId[0])
        assertEquals(99L, ByteBuffer.wrap(advWithId, 1, 8).order(ByteOrder.BIG_ENDIAN).long)
        assertEquals(512L, ByteBuffer.wrap(advWithId, 9, 8).order(ByteOrder.BIG_ENDIAN).long)
    }

    @Test
    fun unpackRingRecordAndStreamAssembler_reassemblesSplitPayloads() {
        val frame1 = byteArrayOf(1, 2, 3, 4)
        val frame2 = byteArrayOf(5, 6, 7)
        val record1 = makeRingRecord(1_750_000_000L, listOf(frame1, frame2))
        val record2 = makeRingRecord(1_750_000_001L, listOf(byteArrayOf(9, 8)))

        val unpacked = OmiStorageProtocol.unpackRingRecord(record1, seq = 7L)
        assertNotNull(unpacked)
        assertEquals(7L, unpacked!!.seq)
        assertEquals(1_750_000_000L, unpacked.timestampSec)
        assertEquals(2, unpacked.opusFrames.size)
        assertArrayEquals(frame1, unpacked.opusFrames[0])
        assertArrayEquals(frame2, unpacked.opusFrames[1])

        // Split combined 888 bytes across unaligned BLE notification chunks
        val combined = record1 + record2
        val assembler = OmiStorageProtocol.RingStreamAssembler(startSeq = 10L)
        val out = mutableListOf<RingAudioRecord>()
        out.addAll(assembler.feedDataPayload(combined.copyOfRange(0, 100)))
        assertEquals(0, out.size)
        out.addAll(assembler.feedDataPayload(combined.copyOfRange(100, 500)))
        assertEquals(1, out.size)
        assertEquals(10L, out[0].seq)
        out.addAll(assembler.feedDataPayload(combined.copyOfRange(500, combined.size)))
        assertEquals(2, out.size)
        assertEquals(11L, out[1].seq)
        assertEquals(1_750_000_001L, out[1].timestampSec)
    }

    @Test
    fun segmentRingRecords_splitsOnTimestampGapAndMaxCount() {
        val records = listOf(
            RingAudioRecord(1, 1_750_000_000L, listOf(byteArrayOf(1))),
            RingAudioRecord(2, 1_750_000_005L, listOf(byteArrayOf(2))),
            RingAudioRecord(3, 1_750_000_060L, listOf(byteArrayOf(3))), // 55s gap -> split
            RingAudioRecord(4, 1_750_000_062L, listOf(byteArrayOf(4))),
            RingAudioRecord(5, 0L, listOf(byteArrayOf(5))) // unsynced ts stays with current segment
        )
        val segments = OmiStorageProtocol.segmentRingRecords(records, gapThresholdSeconds = 30L)
        assertEquals(2, segments.size)
        assertEquals(2, segments[0].frames.size)
        assertEquals(1_750_000_000_000L, segments[0].startTimestampMs)
        assertEquals(3, segments[1].frames.size)
        assertEquals(1_750_000_060_000L, segments[1].startTimestampMs)

        val capped = OmiStorageProtocol.segmentRingRecords(records, gapThresholdSeconds = 3600L, maxSegmentRecords = 2)
        assertEquals(3, capped.size)
    }

    @Test
    fun multiFileParsingAndCommands() {
        val validStats = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(24_000)
            .putInt(3)
            .array()
        val stats = OmiStorageProtocol.parseMultiFileStats(validStats)
        assertNotNull(stats)
        assertEquals(24_000L, stats!!.totalUsedBytes)
        assertEquals(3, stats.fileCount)

        val legacyOffset = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(24_000)
            .putInt(5_000) // byte offset > 1000 -> reject as multi-file
            .array()
        assertNull(OmiStorageProtocol.parseMultiFileStats(legacyOffset))

        val emptyList = OmiStorageProtocol.parseMultiFileList(byteArrayOf(0))
        assertEquals(emptyList<MultiFileEntry>(), emptyList)

        val listBytes = ByteBuffer.allocate(1 + 2 * 8).order(ByteOrder.BIG_ENDIAN)
            .put(2.toByte())
            .putInt(1_750_000_100)
            .putInt(12_000)
            .putInt(1_750_000_200)
            .putInt(8_000)
            .array()
        val entries = OmiStorageProtocol.parseMultiFileList(listBytes)
        assertNotNull(entries)
        assertEquals(2, entries!!.size)
        assertEquals(12_000L, entries[0].sizeBytes)
        assertEquals(1_750_000_200L, entries[1].timestampSec)

        // Length mismatch rejected
        assertNull(OmiStorageProtocol.parseMultiFileList(byteArrayOf(2, 0, 0, 0, 1)))

        val readCmd = OmiStorageProtocol.encodeMultiFileReadCommand(fileIndex = 2, offset = 0x1020)
        assertArrayEquals(byteArrayOf(0x11, 2, 0, 0, 0x10, 0x20), readCmd)
        assertArrayEquals(byteArrayOf(0x12, 2), OmiStorageProtocol.encodeMultiFileDeleteCommand(2))
    }

    @Test
    fun legacyProtocolParsing() {
        val statusBuf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(100_000)
            .putInt(40_000)
            .putInt(1_750_000_000)
            .array()
        val list = OmiStorageProtocol.parseLegacyStorageList(statusBuf)
        assertEquals(listOf(100_000L, 40_000L, 1_750_000_000L), list)

        val eof = OmiStorageProtocol.parseLegacyPacket(byteArrayOf(100))
        assertTrue(eof is LegacyPacket.Status && eof.code == 100)
        assertTrue(OmiStorageProtocol.parseLegacyPacket(byteArrayOf(0x01, 0x00)) is LegacyPacket.Ack)

        val pkt83 = ByteArray(83).apply {
            this[0] = 1
            this[1] = 0
            this[2] = 0
            this[3] = 5
            this[4] = 0xAA.toByte()
            this[8] = 0xBB.toByte()
        }
        val parsed83 = OmiStorageProtocol.parseLegacyPacket(pkt83) as LegacyPacket.Frames
        assertEquals(80, parsed83.payloadBytes)
        assertEquals(1, parsed83.frames.size)
        assertEquals(5, parsed83.frames[0].size)

        val packed = byteArrayOf(3, 1, 2, 3, 2, 4, 5, 0, 0)
        val parsedPacked = OmiStorageProtocol.parseLegacyPacket(packed) as LegacyPacket.Frames
        assertEquals(2, parsedPacked.frames.size)
    }

    @Test
    fun estimationAndEnumHelpers() {
        assertEquals(10, OmiStorageProtocol.estimateDurationSeconds(40_000L, OmiAudioCodec.OPUS, OmiStorageProtocolType.MULTI_FILE))
        assertEquals(11, OmiStorageProtocol.estimateDurationSeconds(44_400L, OmiAudioCodec.OPUS, OmiStorageProtocolType.RING_BUFFER, packetCount = 100))
        assertEquals(10, OmiStorageProtocol.estimateRemainingTransferSeconds(180_000L, 0f))
        assertEquals(PendantCaptureMode.STORE_AND_SYNC, PendantCaptureMode.fromKey("store_and_sync"))
        assertEquals(PendantCaptureMode.LIVE_STREAM, PendantCaptureMode.fromKey("unknown"))
        assertEquals(PendantSyncSchedule.EVERY_6_HOURS, PendantSyncSchedule.fromKey("6h"))
        assertEquals(PendantSyncSchedule.ON_CHARGING, PendantSyncSchedule.fromKey("unknown"))
        assertFalse(OmiStorageProtocol.isPlausibleEpochSeconds(1234L))
        assertTrue(OmiStorageProtocol.isPlausibleEpochSeconds(1_750_000_000L))
    }

    private fun makeRingRecord(timestampSec: Long, frames: List<ByteArray>): ByteArray {
        val out = ByteArray(OmiStorageProtocol.RING_RECORD_SIZE)
        ByteBuffer.wrap(out, 0, 4).order(ByteOrder.BIG_ENDIAN).putInt(timestampSec.toInt())
        var offset = 4
        for (f in frames) {
            out[offset++] = f.size.toByte()
            System.arraycopy(f, 0, out, offset, f.size)
            offset += f.size
        }
        return out
    }
}
