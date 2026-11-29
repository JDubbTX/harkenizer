package com.harkenizer.app.voice

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.harkenizer.app.ble.OmiProtocol
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Utility helpers for writing 16kHz 16-bit mono WAV files, slicing clean speaker clips out of
 * saved recordings (both .wav and imported compressed formats like .m4a/.mp3), and replacing
 * speaker labels cleanly inside formatted script transcripts.
 */
object VoiceAudioUtils {

    private const val TAG = "VoiceAudioUtils"
    private const val TARGET_RATE = OmiProtocol.TARGET_SAMPLE_RATE // 16000 Hz
    private const val WAV_HEADER_SIZE = 44

    /**
     * Writes 16-bit mono PCM samples into a valid standard .wav file and returns duration in seconds.
     */
    fun writePcm16ToWav(pcm: ShortArray, outFile: File, sampleRate: Int = TARGET_RATE): Int {
        outFile.parentFile?.mkdirs()
        val dataBytes = pcm.size * 2
        val header = buildWavHeader(dataBytes, sampleRate, channels = 1, bitsPerSample = 16)
        FileOutputStream(outFile).use { fos ->
            fos.write(header)
            val buf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (s in pcm) buf.putShort(s)
            fos.write(buf.array())
        }
        return ((pcm.size.toDouble() / sampleRate).roundToInt()).coerceAtLeast(1)
    }

    /**
     * Returns duration in seconds for a saved .wav or compressed audio file.
     */
    fun getAudioDurationSeconds(file: File): Double {
        if (!file.exists() || file.length() < 44L) return 0.0
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wavInfo = parseWavHeader(file)
            if (wavInfo != null && wavInfo.byteRate > 0) {
                return wavInfo.dataSize.toDouble() / wavInfo.byteRate.toDouble()
            }
        }
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true &&
                    fmt.containsKey(MediaFormat.KEY_DURATION)
                ) {
                    return fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
                }
            }
            0.0
        } catch (_: Exception) {
            0.0
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Extracts a clean [startSec, endSec] segment from [sourceFile] (WAV or compressed M4A/MP3/etc.)
     * into a normalized 16kHz 16-bit mono WAV at [outFile]. Returns the resulting duration in seconds.
     */
    fun extractClipToWav(
        sourceFile: File,
        startSec: Double,
        endSec: Double,
        outFile: File,
        maxClipSeconds: Double = 10.0
    ): Result<Int> {
        return try {
            if (!sourceFile.exists()) {
                return Result.failure(IllegalArgumentException("Recording audio file not found"))
            }
            val totalDur = getAudioDurationSeconds(sourceFile)
            val safeStart = startSec.coerceAtLeast(0.0).let { s ->
                if (totalDur > 0.0 && s >= totalDur - 0.5) max(0.0, totalDur - 4.0) else s
            }
            val requestedEnd = if (endSec > safeStart + 0.5) endSec else safeStart + 8.0
            val clampedEnd = min(requestedEnd, safeStart + maxClipSeconds).let { e ->
                if (totalDur > 0.0) min(e, totalDur) else e
            }
            val finalEnd = max(clampedEnd, min(if (totalDur > 0.0) totalDur else safeStart + 4.0, safeStart + 1.5))

            if (sourceFile.extension.equals("wav", ignoreCase = true)) {
                val wavClip = extractFromWav(sourceFile, safeStart, finalEnd, outFile)
                if (wavClip != null) return Result.success(wavClip)
            }

            val decodedClip = extractWithMediaCodec(sourceFile, safeStart, finalEnd, outFile)
            Result.success(decodedClip)
        } catch (e: Exception) {
            Log.e(TAG, "Failed extracting clip from ${sourceFile.name}", e)
            Result.failure(e)
        }
    }

    /**
     * Replaces every turn prefixed by [oldLabel] (case-insensitive) in a script transcript
     * with [newName], preserving all spoken text and other speakers.
     */
    fun renameSpeakerInTranscript(transcript: String, oldLabel: String, newName: String): String {
        val cleanOld = oldLabel.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return transcript

        return transcript.lines().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            val colonIdx = trimmed.indexOf(':')
            if (colonIdx in 1..36) {
                val label = trimmed.substring(0, colonIdx).trim()
                if (label.equals(cleanOld, ignoreCase = true)) {
                    val rest = trimmed.substring(colonIdx + 1)
                    "$cleanNew:$rest"
                } else {
                    line
                }
            } else {
                line
            }
        }
    }

    /**
     * Returns true if a speaker label looks like an unrecognized placeholder ("Speaker 1",
     * "Speaker 2", "Unknown", "Person 1", etc.) rather than an enrolled profile or system role.
     */
    fun isUnrecognizedSpeakerLabel(label: String, knownProfileNames: Set<String>): Boolean {
        val clean = label.trim()
        if (clean.isEmpty()) return false
        if (clean.equals("Gemini", ignoreCase = true) || clean.equals("You", ignoreCase = true)) {
            return false
        }
        if (knownProfileNames.any { it.equals(clean, ignoreCase = true) }) {
            return false
        }
        return GENERIC_SPEAKER_REGEX.matches(clean) || knownProfileNames.none { it.equals(clean, ignoreCase = true) }
    }

    /**
     * Returns true strictly for generic labels like "Speaker 1", "Speaker 2", "Unknown Speaker".
     */
    fun isGenericSpeakerLabel(label: String): Boolean {
        return GENERIC_SPEAKER_REGEX.matches(label.trim())
    }

    private val GENERIC_SPEAKER_REGEX = Regex(
        """^(speaker|person|voice|unknown|guest|participant)\s*#?\s*\d*$""",
        RegexOption.IGNORE_CASE
    )

    private data class WavInfo(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val byteRate: Int,
        val dataOffset: Long,
        val dataSize: Long
    )

    private fun parseWavHeader(file: File): WavInfo? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44) return null
                val riff = ByteArray(12)
                raf.readFully(riff)
                if (String(riff, 0, 4) != "RIFF" || String(riff, 8, 4) != "WAVE") return null

                var sampleRate = TARGET_RATE
                var channels = 1
                var bitsPerSample = 16
                var byteRate = TARGET_RATE * 2
                var dataOffset = -1L
                var dataSize = 0L

                val chunkHeader = ByteArray(8)
                while (raf.filePointer + 8 <= raf.length()) {
                    raf.readFully(chunkHeader)
                    val chunkId = String(chunkHeader, 0, 4)
                    val chunkLen = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    if (chunkId == "fmt " && chunkLen >= 16) {
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        bb.short // audioFormat
                        channels = bb.short.toInt().coerceAtLeast(1)
                        sampleRate = bb.int.coerceAtLeast(8000)
                        byteRate = bb.int.coerceAtLeast(sampleRate * channels * 2)
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt().coerceAtLeast(8)
                        if (chunkLen > 16) raf.skipBytes((chunkLen - 16).toInt())
                    } else if (chunkId == "data") {
                        dataOffset = raf.filePointer
                        dataSize = min(chunkLen, raf.length() - dataOffset)
                        break
                    } else {
                        val skip = chunkLen + (chunkLen % 2)
                        raf.seek(min(raf.length(), raf.filePointer + skip))
                    }
                }

                if (dataOffset < 0 || dataSize <= 0) null
                else WavInfo(sampleRate, channels, bitsPerSample, byteRate, dataOffset, dataSize)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractFromWav(sourceFile: File, startSec: Double, endSec: Double, outFile: File): Int? {
        val info = parseWavHeader(sourceFile) ?: return null
        if (info.bitsPerSample != 16) return null

        val bytesPerFrame = info.channels * 2
        val startFrame = (startSec * info.sampleRate).toLong().coerceAtLeast(0L)
        val endFrame = (endSec * info.sampleRate).toLong().coerceAtLeast(startFrame + info.sampleRate / 2)
        val totalFrames = info.dataSize / bytesPerFrame
        val clampedStart = startFrame.coerceIn(0L, max(0L, totalFrames - 1))
        val clampedEnd = endFrame.coerceIn(clampedStart + 1, totalFrames)
        val frameCount = (clampedEnd - clampedStart).toInt()
        if (frameCount <= 0) return null

        val rawBytes = ByteArray(frameCount * bytesPerFrame)
        RandomAccessFile(sourceFile, "r").use { raf ->
            raf.seek(info.dataOffset + clampedStart * bytesPerFrame)
            raf.readFully(rawBytes)
        }

        val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        val mono = ShortArray(frameCount)
        if (info.channels == 1) {
            for (i in 0 until frameCount) mono[i] = bb.short
        } else {
            for (i in 0 until frameCount) {
                var sum = 0
                for (c in 0 until info.channels) sum += bb.short.toInt()
                mono[i] = (sum / info.channels).toShort()
            }
        }

        val resampled = if (info.sampleRate == TARGET_RATE) mono else resampleLinear(mono, info.sampleRate, TARGET_RATE)
        return writePcm16ToWav(resampled, outFile, TARGET_RATE)
    }

    private fun extractWithMediaCodec(sourceFile: File, startSec: Double, endSec: Double, outFile: File): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i
                    format = fmt
                    break
                }
            }
            if (trackIndex < 0 || format == null) {
                throw IllegalStateException("No audio track found in ${sourceFile.name}")
            }

            extractor.selectTrack(trackIndex)
            val startUs = (startSec * 1_000_000.0).toLong().coerceAtLeast(0L)
            val endUs = (endSec * 1_000_000.0).toLong().coerceAtLeast(startUs + 1_000_000L)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val mime = format.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_RATE
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val pcmOut = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val sampleTime = extractor.sampleTime
                        if (sampleSize < 0 || sampleTime > endUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && bufferInfo.presentationTimeUs >= startUs - 50_000L) {
                            val chunk = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                            bufferInfo.presentationTimeUs >= endUs
                        ) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                }
            }

            val raw = pcmOut.toByteArray()
            if (raw.size < 64) {
                throw IllegalStateException("Extracted audio segment was empty")
            }
            val totalSamples = raw.size / 2
            val frames = totalSamples / channelCount.coerceAtLeast(1)
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val mono = ShortArray(frames)
            if (channelCount <= 1) {
                for (i in 0 until frames) mono[i] = bb.short
            } else {
                for (i in 0 until frames) {
                    var sum = 0
                    for (c in 0 until channelCount) sum += bb.short.toInt()
                    mono[i] = (sum / channelCount).toShort()
                }
            }
            val resampled = if (sampleRate == TARGET_RATE) mono else resampleLinear(mono, sampleRate, TARGET_RATE)
            return writePcm16ToWav(resampled, outFile, TARGET_RATE)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = max(1, (input.size / ratio).toInt())
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt().coerceIn(0, input.lastIndex)
            val next = (idx + 1).coerceAtMost(input.lastIndex)
            val frac = pos - idx
            val interpolated = input[idx] * (1.0 - frac) + input[next] * frac
            out[i] = interpolated.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun buildWavHeader(pcmDataBytes: Int, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalChunkSize = 36 + pcmDataBytes
        val h = ByteArray(WAV_HEADER_SIZE)
        h[0] = 'R'.code.toByte(); h[1] = 'I'.code.toByte(); h[2] = 'F'.code.toByte(); h[3] = 'F'.code.toByte()
        writeIntLE(h, 4, totalChunkSize)
        h[8] = 'W'.code.toByte(); h[9] = 'A'.code.toByte(); h[10] = 'V'.code.toByte(); h[11] = 'E'.code.toByte()
        h[12] = 'f'.code.toByte(); h[13] = 'm'.code.toByte(); h[14] = 't'.code.toByte(); h[15] = ' '.code.toByte()
        writeIntLE(h, 16, 16)
        writeShortLE(h, 20, 1)
        writeShortLE(h, 22, channels)
        writeIntLE(h, 24, sampleRate)
        writeIntLE(h, 28, byteRate)
        writeShortLE(h, 32, blockAlign)
        writeShortLE(h, 34, bitsPerSample)
        h[36] = 'd'.code.toByte(); h[37] = 'a'.code.toByte(); h[38] = 't'.code.toByte(); h[39] = 'a'.code.toByte()
        writeIntLE(h, 40, pcmDataBytes)
        return h
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
