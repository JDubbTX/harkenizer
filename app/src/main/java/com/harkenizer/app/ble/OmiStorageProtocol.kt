package com.harkenizer.app.ble

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Storage protocol variants across BasedHardware Omi firmware generations.
 */
enum class OmiStorageProtocolType(val label: String) {
    UNKNOWN("Auto"),
    LEGACY_SDCARD("Legacy SD"),
    MULTI_FILE("Multi-File"),
    RING_BUFFER("Ring Buffer")
}

data class RingStatus(
    val usedBytes: Long,
    val unreadPackets: Long,
    val freeBytes: Long,
    val rtcValid: Boolean
)

data class RingInfo(
    val readSeq: Long,
    val writeSeq: Long,
    val capacityPackets: Long,
    val droppedPackets: Long,
    val packetSize: Int,
    val advertisedCaps: Int,
    val contractVersion: Int,
    val ringId: Long?
) {
    val unreadPackets: Long
        get() = (writeSeq - readSeq).coerceAtLeast(0L)

    val usedBytes: Long
        get() = unreadPackets * packetSize.coerceAtLeast(0)

    val capacityBytes: Long
        get() = capacityPackets * packetSize.coerceAtLeast(0)
}

data class RingReadBegin(
    val transferStartSeq: Long,
    val packetCount: Long
)

data class RingDone(
    val status: Int,
    val nextSeq: Long
)

data class RingAck(
    val status: Int,
    val grantedCaps: Int?
) {
    val isOk: Boolean get() = status == OmiStorageProtocol.ACK_OK
}

data class RingAudioRecord(
    val seq: Long,
    val timestampSec: Long,
    val opusFrames: List<ByteArray>
)

data class PendantAudioSegment(
    val startTimestampMs: Long?,
    val endTimestampMs: Long?,
    val startSeq: Long,
    val endSeq: Long,
    val rawBytes: Long,
    val frames: List<ByteArray>
)

data class MultiFileStats(
    val totalUsedBytes: Long,
    val fileCount: Int
)

data class MultiFileEntry(
    val index: Int,
    val timestampSec: Long,
    val sizeBytes: Long
)

sealed class LegacyPacket {
    data class Status(val code: Int) : LegacyPacket()
    data object Ack : LegacyPacket()
    data class Frames(val frames: List<ByteArray>, val payloadBytes: Int) : LegacyPacket()
}

/**
 * Pure-Kotlin wire protocol helpers for BasedHardware Omi offline storage across all
 * three firmware generations (Ring Buffer 3.0.20+, Multi-File 3.0.17–3.0.19, Legacy SD < 3.0.17)
 * plus RTC time sync. Kept free of Android framework dependencies for JVM unit testing.
 */
object OmiStorageProtocol {
    const val RING_RECORD_SIZE = 444
    const val RING_TIMESTAMP_BYTES = 4
    const val RING_AUDIO_PAYLOAD_BYTES = RING_RECORD_SIZE - RING_TIMESTAMP_BYTES

    const val CMD_STOP_SYNC = 0x03
    const val CMD_RING_INFO = 0x10
    const val CMD_RING_READ = 0x11
    const val CMD_RING_ADVANCE = 0x12
    const val CMD_RING_CLEAR = 0x13
    const val CMD_CUSTODY_ENABLE = 0x14
    const val CMD_RING_ADVANCE_ID = 0x15

    const val CMD_MULTI_LIST_FILES = 0x10
    const val CMD_MULTI_READ_FILE = 0x11
    const val CMD_MULTI_DELETE_FILE = 0x12

    const val CMD_LEGACY_READ = 0
    const val CMD_LEGACY_CLEAR = 1

    const val LEGACY_STATUS_OK = 0
    const val LEGACY_STATUS_EOF = 100
    const val LEGACY_STATUS_CLEARED = 200

    const val NOTIFY_ACK = 0x01
    const val NOTIFY_INFO = 0x02
    const val NOTIFY_DATA = 0x03
    const val NOTIFY_DONE = 0x04
    const val NOTIFY_READ_BEGIN = 0x05
    const val NOTIFY_LIVE_MARK = 0x06

    const val CAP_APP_ACK_RECLAIM = 0x01
    const val CAP_LIVE_PERSIST = 0x02
    const val CAP_ADVANCE_IDEMPOTENT = 0x04
    const val CAP_RING_ID = 0x08

    const val ACK_OK = 0
    const val ACK_INVALID_COMMAND = 6
    const val ACK_STORAGE_NOT_READY = 9
    const val ACK_SEQ_OUT_OF_RANGE = 10
    const val ACK_RING_ID_MISMATCH = 11

    const val MIN_PLAUSIBLE_EPOCH_SEC = 1_700_000_000L
    const val DEFAULT_FALLBACK_TRANSFER_BPS = 18_000f

    private val SEMVER_REGEX = Regex("""^([0-9]+)\.([0-9]+)\.([0-9]+)(?:[-+][0-9A-Za-z.+-]+)?$""")

    /**
     * Resolves the Omi storage protocol matching [firmwareRevision] (supports SemVer suffixes
     * like `3.0.26+pr27714` or `3.0.20-dev.1`). Returns [OmiStorageProtocolType.UNKNOWN] if missing/invalid.
     */
    fun detectProtocolForFirmware(firmwareRevision: String?): OmiStorageProtocolType {
        val raw = firmwareRevision?.trim().orEmpty()
        val match = SEMVER_REGEX.matchEntire(raw) ?: return OmiStorageProtocolType.UNKNOWN
        val major = match.groupValues[1].toIntOrNull() ?: return OmiStorageProtocolType.UNKNOWN
        val minor = match.groupValues[2].toIntOrNull() ?: return OmiStorageProtocolType.UNKNOWN
        val patch = match.groupValues[3].toIntOrNull() ?: return OmiStorageProtocolType.UNKNOWN
        return when {
            major > 3 || (major == 3 && (minor > 0 || patch >= 20)) -> OmiStorageProtocolType.RING_BUFFER
            major == 3 && minor == 0 && patch >= 17 -> OmiStorageProtocolType.MULTI_FILE
            else -> OmiStorageProtocolType.LEGACY_SDCARD
        }
    }

    /**
     * Encodes Unix epoch seconds as 4-byte little-endian uint32 for TIME_SYNC_WRITE_CHAR_UUID.
     */
    fun encodeTimeSyncEpochSeconds(epochSeconds: Long): ByteArray {
        val v = epochSeconds.coerceAtLeast(0L)
        return byteArrayOf(
            (v and 0xFFL).toByte(),
            ((v shr 8) and 0xFFL).toByte(),
            ((v shr 16) and 0xFFL).toByte(),
            ((v shr 24) and 0xFFL).toByte()
        )
    }

    // ---- Ring Buffer Protocol (firmware 3.0.20+) ----

    fun parseRingStatus(bytes: ByteArray): RingStatus? {
        if (bytes.size < 16) return null
        return RingStatus(
            usedBytes = readUInt32LE(bytes, 0),
            unreadPackets = readUInt32LE(bytes, 4),
            freeBytes = readUInt32LE(bytes, 8),
            rtcValid = readUInt32LE(bytes, 12) != 0L
        )
    }

    fun parseRingInfo(bytes: ByteArray): RingInfo? {
        if (bytes.size < 31 || (bytes[0].toInt() and 0xFF) != NOTIFY_INFO) return null
        return RingInfo(
            readSeq = readInt64BE(bytes, 1),
            writeSeq = readInt64BE(bytes, 9),
            capacityPackets = readUInt32BE(bytes, 17),
            droppedPackets = readInt64BE(bytes, 21),
            packetSize = readUInt16BE(bytes, 29),
            advertisedCaps = if (bytes.size >= 32) bytes[31].toInt() and 0xFF else 0,
            contractVersion = if (bytes.size >= 33) bytes[32].toInt() and 0xFF else 0,
            ringId = if (bytes.size >= 41) readInt64BE(bytes, 33) else null
        )
    }

    fun parseRingReadBegin(bytes: ByteArray): RingReadBegin? {
        if (bytes.size < 13 || (bytes[0].toInt() and 0xFF) != NOTIFY_READ_BEGIN) return null
        return RingReadBegin(
            transferStartSeq = readInt64BE(bytes, 1),
            packetCount = readUInt32BE(bytes, 9)
        )
    }

    fun parseRingDone(bytes: ByteArray): RingDone? {
        if (bytes.size < 10 || (bytes[0].toInt() and 0xFF) != NOTIFY_DONE) return null
        return RingDone(
            status = bytes[1].toInt() and 0xFF,
            nextSeq = readInt64BE(bytes, 2)
        )
    }

    fun parseRingAck(bytes: ByteArray): RingAck? {
        if (bytes.size < 2 || (bytes[0].toInt() and 0xFF) != NOTIFY_ACK) return null
        return RingAck(
            status = bytes[1].toInt() and 0xFF,
            grantedCaps = if (bytes.size >= 3) bytes[2].toInt() and 0xFF else null
        )
    }

    fun encodeRingInfoCommand(): ByteArray = byteArrayOf(CMD_RING_INFO.toByte())

    fun encodeRingReadCommand(startSeq: Long, packetCount: Int? = null): ByteArray {
        val hasCount = packetCount != null && packetCount > 0
        val out = ByteArray(if (hasCount) 13 else 9)
        out[0] = CMD_RING_READ.toByte()
        writeInt64BE(out, 1, startSeq)
        if (hasCount) {
            writeUInt32BE(out, 9, packetCount!!.toLong())
        }
        return out
    }

    fun encodeRingAdvanceCommand(newReadSeq: Long, ringId: Long? = null): ByteArray {
        return if (ringId != null) {
            val out = ByteArray(17)
            out[0] = CMD_RING_ADVANCE_ID.toByte()
            writeInt64BE(out, 1, ringId)
            writeInt64BE(out, 9, newReadSeq)
            out
        } else {
            val out = ByteArray(9)
            out[0] = CMD_RING_ADVANCE.toByte()
            writeInt64BE(out, 1, newReadSeq)
            out
        }
    }

    fun encodeRingClearCommand(): ByteArray = byteArrayOf(CMD_RING_CLEAR.toByte())

    fun encodeStopSyncCommand(): ByteArray = byteArrayOf(CMD_STOP_SYNC.toByte())

    /**
     * Unpacks a single 444-byte ring record: `[timestampSec:4 BE][len:1][frame:len]...` with zero padding.
     */
    fun unpackRingRecord(record: ByteArray, seq: Long = 0L): RingAudioRecord? {
        if (record.size < RING_TIMESTAMP_BYTES + 1) return null
        val timestampSec = readUInt32BE(record, 0)
        val frames = unpackLengthPrefixedFrames(record, RING_TIMESTAMP_BYTES, record.size)
        return RingAudioRecord(seq = seq, timestampSec = timestampSec, opusFrames = frames)
    }

    /**
     * Buffers unaligned `NOTIFY_DATA` (0x03) notification payloads and emits complete
     * fixed-size [RingAudioRecord] instances as bytes accumulate.
     */
    class RingStreamAssembler(
        private val recordSize: Int = RING_RECORD_SIZE,
        startSeq: Long = 0L
    ) {
        private var nextSeq: Long = startSeq
        private var buffer = ByteArray(recordSize * 4)
        private var bufferedBytes = 0

        fun reset(newStartSeq: Long) {
            nextSeq = newStartSeq
            bufferedBytes = 0
        }

        /**
         * Feeds the raw payload of a `NOTIFY_DATA` notification (WITHOUT the leading 0x03 opcode).
         */
        fun feedDataPayload(payload: ByteArray): List<RingAudioRecord> {
            if (payload.isEmpty() || recordSize <= RING_TIMESTAMP_BYTES) return emptyList()
            ensureCapacity(bufferedBytes + payload.size)
            System.arraycopy(payload, 0, buffer, bufferedBytes, payload.size)
            bufferedBytes += payload.size

            val emitted = mutableListOf<RingAudioRecord>()
            var offset = 0
            while (bufferedBytes - offset >= recordSize) {
                val slice = buffer.copyOfRange(offset, offset + recordSize)
                unpackRingRecord(slice, nextSeq)?.let { emitted.add(it) }
                nextSeq += 1L
                offset += recordSize
            }
            if (offset > 0) {
                val remaining = bufferedBytes - offset
                if (remaining > 0) {
                    System.arraycopy(buffer, offset, buffer, 0, remaining)
                }
                bufferedBytes = remaining
            }
            return emitted
        }

        private fun ensureCapacity(needed: Int) {
            if (needed <= buffer.size) return
            var newSize = buffer.size.coerceAtLeast(recordSize)
            while (newSize < needed) newSize *= 2
            buffer = buffer.copyOf(newSize)
        }
    }

    /**
     * Groups sequential ring records into distinct audio segments whenever plausible Unix
     * timestamps jump by at least [gapThresholdSeconds] or a segment hits [maxSegmentRecords].
     */
    fun segmentRingRecords(
        records: List<RingAudioRecord>,
        gapThresholdSeconds: Long = 30L,
        maxSegmentRecords: Int = 12_000,
        recordSize: Int = RING_RECORD_SIZE
    ): List<PendantAudioSegment> {
        if (records.isEmpty()) return emptyList()
        val result = mutableListOf<PendantAudioSegment>()

        var currentFrames = mutableListOf<ByteArray>()
        var currentStartSeq = records.first().seq
        var currentEndSeq = records.first().seq
        var currentStartTsSec: Long? = records.first().timestampSec.takeIf { isPlausibleEpochSeconds(it) }
        var currentLastTsSec: Long? = currentStartTsSec
        var currentRecordCount = 0

        fun flush() {
            if (currentFrames.isEmpty()) return
            result.add(
                PendantAudioSegment(
                    startTimestampMs = currentStartTsSec?.times(1000L),
                    endTimestampMs = currentLastTsSec?.times(1000L),
                    startSeq = currentStartSeq,
                    endSeq = currentEndSeq,
                    rawBytes = currentRecordCount.toLong() * recordSize.toLong(),
                    frames = currentFrames
                )
            )
            currentFrames = mutableListOf()
            currentRecordCount = 0
        }

        for (record in records) {
            val recTsPlausible = record.timestampSec.takeIf { isPlausibleEpochSeconds(it) }
            val shouldSplitForGap = recTsPlausible != null &&
                currentLastTsSec != null &&
                abs(recTsPlausible - currentLastTsSec!!) >= gapThresholdSeconds
            val shouldSplitForSize = currentRecordCount >= maxSegmentRecords

            if (currentRecordCount > 0 && (shouldSplitForGap || shouldSplitForSize)) {
                flush()
                currentStartSeq = record.seq
                currentStartTsSec = recTsPlausible
                currentLastTsSec = recTsPlausible
            }

            if (currentRecordCount == 0) {
                currentStartSeq = record.seq
                currentStartTsSec = recTsPlausible
                currentLastTsSec = recTsPlausible
            } else if (recTsPlausible != null) {
                currentLastTsSec = recTsPlausible
            }
            currentEndSeq = record.seq
            currentFrames.addAll(record.opusFrames)
            currentRecordCount += 1
        }

        flush()
        return result
    }

    // ---- Multi-File Protocol (firmware 3.0.17–3.0.19) ----

    fun parseMultiFileStats(bytes: ByteArray): MultiFileStats? {
        if (bytes.size < 8) return null
        val totalUsedBytes = readUInt32LE(bytes, 0)
        val fileCount = readUInt32LE(bytes, 4)
        // Legacy firmware reports a byte offset in field[1] (typically > 1000).
        if (fileCount > 1000L) return null
        return MultiFileStats(totalUsedBytes = totalUsedBytes, fileCount = fileCount.toInt())
    }

    fun parseMultiFileList(bytes: ByteArray): List<MultiFileEntry>? {
        if (bytes.isEmpty()) return null
        val count = bytes[0].toInt() and 0xFF
        if (count == 0 && bytes.size == 1) return emptyList()
        if (count > 128 || bytes.size != 1 + count * 8) return null
        return List(count) { i ->
            val base = 1 + i * 8
            MultiFileEntry(
                index = i,
                timestampSec = readUInt32BE(bytes, base),
                sizeBytes = readUInt32BE(bytes, base + 4)
            )
        }
    }

    fun encodeListFilesCommand(): ByteArray = byteArrayOf(CMD_MULTI_LIST_FILES.toByte())

    fun encodeMultiFileReadCommand(fileIndex: Int, offset: Int = 0): ByteArray {
        val out = ByteArray(6)
        out[0] = CMD_MULTI_READ_FILE.toByte()
        out[1] = (fileIndex and 0xFF).toByte()
        writeUInt32BE(out, 2, offset.coerceAtLeast(0).toLong())
        return out
    }

    fun encodeMultiFileDeleteCommand(fileIndex: Int): ByteArray =
        byteArrayOf(CMD_MULTI_DELETE_FILE.toByte(), (fileIndex and 0xFF).toByte())

    // ---- Legacy SD Card Protocol (firmware < 3.0.17) ----

    fun parseLegacyStorageList(bytes: ByteArray): List<Long> {
        if (bytes.size < 4) return emptyList()
        val count = bytes.size / 4
        return List(count) { idx -> readUInt32LE(bytes, idx * 4) }
    }

    fun encodeLegacyStorageCommand(command: Int, fileNum: Int, offset: Int = 0): ByteArray {
        val out = ByteArray(6)
        out[0] = (command and 0xFF).toByte()
        out[1] = (fileNum and 0xFF).toByte()
        writeUInt32BE(out, 2, offset.coerceAtLeast(0).toLong())
        return out
    }

    fun parseLegacyPacket(bytes: ByteArray): LegacyPacket? {
        if (bytes.isEmpty()) return null
        if (bytes.size == 1) {
            return LegacyPacket.Status(bytes[0].toInt() and 0xFF)
        }
        if (bytes.size == 2 && (bytes[0].toInt() and 0xFF) == NOTIFY_ACK) {
            return LegacyPacket.Ack
        }
        if (bytes.size == 83) {
            val frameLen = bytes[3].toInt() and 0xFF
            if (frameLen in 1..(bytes.size - 4)) {
                return LegacyPacket.Frames(
                    frames = listOf(bytes.copyOfRange(4, 4 + frameLen)),
                    payloadBytes = 80
                )
            }
            return null
        }
        val frames = unpackLengthPrefixedFrames(bytes, 0, bytes.size)
        return if (frames.isNotEmpty()) {
            LegacyPacket.Frames(frames = frames, payloadBytes = bytes.size)
        } else {
            null
        }
    }

    // ---- Estimation & Utilities ----

    fun isPlausibleEpochSeconds(
        epochSec: Long,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ): Boolean {
        return epochSec in MIN_PLAUSIBLE_EPOCH_SEC..(nowSec + 86_400L)
    }

    fun estimateDurationSeconds(
        sizeBytes: Long,
        codec: OmiAudioCodec,
        protocol: OmiStorageProtocolType,
        packetCount: Int = 0
    ): Int {
        if (protocol == OmiStorageProtocolType.RING_BUFFER && packetCount > 0 &&
            (codec == OmiAudioCodec.OPUS || codec == OmiAudioCodec.OPUS_FS320)
        ) {
            val payloadBytes = packetCount.toLong() * RING_AUDIO_PAYLOAD_BYTES.toLong()
            return (payloadBytes / 4_000.0).roundToInt().coerceAtLeast(1)
        }
        if (sizeBytes <= 0L) return 0
        val bytesPerSecond = when (codec) {
            OmiAudioCodec.OPUS, OmiAudioCodec.OPUS_FS320 -> 4_000.0
            OmiAudioCodec.PCM16 -> 32_000.0
            OmiAudioCodec.PCM8, OmiAudioCodec.MULAW16 -> 16_000.0
            OmiAudioCodec.MULAW8 -> 8_000.0
        }
        return (sizeBytes / bytesPerSecond).roundToInt().coerceAtLeast(1)
    }

    fun estimateRemainingTransferSeconds(remainingBytes: Long, bytesPerSec: Float): Int {
        if (remainingBytes <= 0L) return 0
        val speed = if (bytesPerSec > 100f) bytesPerSec else DEFAULT_FALLBACK_TRANSFER_BPS
        return (remainingBytes / speed).roundToInt().coerceAtLeast(1)
    }

    private fun unpackLengthPrefixedFrames(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int
    ): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        var offset = startOffset
        while (offset < endOffset) {
            val len = data[offset].toInt() and 0xFF
            if (len == 0) break
            if (offset + 1 + len > endOffset) break
            frames.add(data.copyOfRange(offset + 1, offset + 1 + len))
            offset += 1 + len
        }
        return frames
    }

    private fun readUInt16BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or
            (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun readUInt32BE(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)
    }

    private fun readInt64BE(bytes: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (bytes[offset + i].toLong() and 0xFFL)
        }
        return result
    }

    private fun writeUInt32BE(out: ByteArray, offset: Int, value: Long) {
        out[offset] = ((value shr 24) and 0xFFL).toByte()
        out[offset + 1] = ((value shr 16) and 0xFFL).toByte()
        out[offset + 2] = ((value shr 8) and 0xFFL).toByte()
        out[offset + 3] = (value and 0xFFL).toByte()
    }

    private fun writeInt64BE(out: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            out[offset + i] = ((value shr ((7 - i) * 8)) and 0xFFL).toByte()
        }
    }
}
