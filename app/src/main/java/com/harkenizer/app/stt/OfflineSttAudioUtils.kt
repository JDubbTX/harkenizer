package com.harkenizer.app.stt

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure Kotlin helpers for offline high-accuracy speech recognition:
 * - RIFF subchunk-aware 16 kHz mono 16-bit PCM WAV decoding
 * - Silence-aware chunk splitting so Whisper never exceeds its 30 s encoder window
 * - Pruning duplicate full-precision `.onnx` files when `.int8.onnx` siblings exist
 * - Cleanly joining chunk transcripts
 */
object OfflineSttAudioUtils {

    private const val DEFAULT_WAV_HEADER_SIZE = 44

    /**
     * Reads a 16-bit PCM mono WAV file into normalized float samples in [-1f, 1f].
     * Parses RIFF subchunks to locate `"data"` safely even when metadata chunks (e.g. `LIST`, `JUNK`) precede it.
     */
    fun readWav16kMonoToFloatArray(wavFile: File): FloatArray {
        val bytes = wavFile.readBytes()
        if (bytes.size <= DEFAULT_WAV_HEADER_SIZE) return FloatArray(0)

        var dataOffset = -1
        var dataLength = -1

        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id0 = bytes[pos]
                val id1 = bytes[pos + 1]
                val id2 = bytes[pos + 2]
                val id3 = bytes[pos + 3]
                val chunkSize = readIntLE(bytes, pos + 4)
                if (chunkSize < 0) break

                val payloadStart = pos + 8
                if (id0 == 'd'.code.toByte() &&
                    id1 == 'a'.code.toByte() &&
                    id2 == 't'.code.toByte() &&
                    id3 == 'a'.code.toByte()
                ) {
                    dataOffset = payloadStart
                    dataLength = chunkSize.coerceAtMost((bytes.size - payloadStart).coerceAtLeast(0))
                    break
                }
                // RIFF chunks are padded to even byte boundaries.
                val paddedSize = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
                val next = payloadStart.toLong() + paddedSize.toLong()
                if (next <= pos || next > bytes.size) break
                pos = next.toInt()
            }
        }

        if (dataOffset < 0 || dataLength < 0) {
            dataOffset = DEFAULT_WAV_HEADER_SIZE
            dataLength = (bytes.size - dataOffset).coerceAtLeast(0)
        }

        val sampleCount = dataLength / 2
        if (sampleCount <= 0) return FloatArray(0)

        val out = FloatArray(sampleCount)
        val bb = ByteBuffer.wrap(bytes, dataOffset, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            out[i] = (bb.short / 32768f).coerceIn(-1f, 1f)
        }
        return out
    }

    /**
     * Converts raw 16-bit little-endian mono PCM bytes into normalized float samples in [-1f, 1f].
     */
    fun pcm16LeToFloatArray(pcmBytes: ByteArray): FloatArray {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount <= 0) return FloatArray(0)
        val out = FloatArray(sampleCount)
        val bb = ByteBuffer.wrap(pcmBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            out[i] = (bb.short / 32768f).coerceIn(-1f, 1f)
        }
        return out
    }

    /**
     * Converts 16-bit mono PCM shorts into normalized float samples in [-1f, 1f].
     */
    fun pcm16ShortsToFloatArray(pcmSamples: ShortArray): FloatArray {
        if (pcmSamples.isEmpty()) return FloatArray(0)
        return FloatArray(pcmSamples.size) { i ->
            (pcmSamples[i] / 32768f).coerceIn(-1f, 1f)
        }
    }

    /**
     * Splits audio into chunks of at most `maxChunkSeconds`, preferring to split at the quietest
     * 200 ms RMS window inside the final 6 seconds of each chunk so words are not clipped.
     */
    fun splitForOfflineDecoding(
        samples: FloatArray,
        sampleRate: Int = 16000,
        maxChunkSeconds: Int
    ): List<FloatArray> {
        if (samples.isEmpty()) return emptyList()
        val maxSamples = (maxChunkSeconds.coerceAtLeast(1) * sampleRate)
        if (samples.size <= maxSamples) return listOf(samples)

        val chunks = mutableListOf<FloatArray>()
        val searchWindowSamples = (6 * sampleRate).coerceAtMost(maxSamples / 2)
        val frameSamples = (sampleRate / 5).coerceAtLeast(1) // 200 ms
        val stepSamples = frameSamples

        var start = 0
        while (start < samples.size) {
            val remaining = samples.size - start
            if (remaining <= maxSamples) {
                chunks.add(samples.copyOfRange(start, samples.size))
                break
            }

            val hardEnd = start + maxSamples
            val searchStart = (hardEnd - searchWindowSamples).coerceAtLeast(start + frameSamples)
            var bestSplit = hardEnd
            var bestRms = Double.POSITIVE_INFINITY

            var pos = searchStart
            while (pos + frameSamples <= hardEnd) {
                var sumSq = 0.0
                for (i in pos until pos + frameSamples) {
                    val v = samples[i].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / frameSamples)
                if (rms < bestRms) {
                    bestRms = rms
                    bestSplit = pos + frameSamples / 2
                }
                pos += stepSamples
            }

            val end = bestSplit.coerceIn(start + 1, hardEnd)
            chunks.add(samples.copyOfRange(start, end))
            start = end
        }
        return chunks
    }

    /**
     * Deletes full-precision `foo.onnx` files inside [rootDir] whenever a quantized `foo.int8.onnx`
     * sibling exists in the same directory, cutting Whisper on-disk usage dramatically.
     */
    fun pruneNonInt8DuplicateOnnxFiles(rootDir: File): Int {
        if (!rootDir.exists() || !rootDir.isDirectory) return 0
        var deleted = 0
        rootDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".onnx") && !it.name.endsWith(".int8.onnx") }
            .forEach { file ->
                val int8Name = file.name.removeSuffix(".onnx") + ".int8.onnx"
                val sibling = File(file.parentFile, int8Name)
                if (sibling.exists() && sibling.isFile && sibling.length() > 0L) {
                    if (file.delete()) {
                        deleted++
                    }
                }
            }
        return deleted
    }

    /**
     * Joins chunk transcripts into a single clean paragraph without duplicate whitespace.
     */
    fun joinChunkTranscripts(chunks: List<String>): String {
        return chunks
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Encodes normalized float samples in [-1f, 1f] into a standard 44-byte header
     * 16-bit PCM mono little-endian WAV byte array.
     */
    fun encodePcm16MonoWav(samples: FloatArray, sampleRate: Int = 16000): ByteArray {
        val dataBytes = samples.size * 2
        val buffer = ByteBuffer.allocate(DEFAULT_WAV_HEADER_SIZE + dataBytes)
            .order(ByteOrder.LITTLE_ENDIAN)

        // RIFF header
        buffer.put('R'.code.toByte())
        buffer.put('I'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.putInt(36 + dataBytes)
        buffer.put('W'.code.toByte())
        buffer.put('A'.code.toByte())
        buffer.put('V'.code.toByte())
        buffer.put('E'.code.toByte())

        // fmt subchunk
        buffer.put('f'.code.toByte())
        buffer.put('m'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put(' '.code.toByte())
        buffer.putInt(16) // Subchunk1Size for PCM
        buffer.putShort(1) // AudioFormat = PCM
        buffer.putShort(1) // NumChannels = mono
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 2) // ByteRate = sampleRate * numChannels * bitsPerSample / 8
        buffer.putShort(2) // BlockAlign = numChannels * bitsPerSample / 8
        buffer.putShort(16) // BitsPerSample

        // data subchunk
        buffer.put('d'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.putInt(dataBytes)

        for (s in samples) {
            val clamped = s.coerceIn(-1f, 1f)
            buffer.putShort((clamped * 32767f).toInt().toShort())
        }
        return buffer.array()
    }

    /**
     * Parses the JSON response returned by Groq's OpenAI-compatible audio transcriptions endpoint.
     */
    fun parseGroqTranscriptionResponse(json: String): String {
        if (json.isBlank()) return ""
        val rawText = JSONObject(json).optString("text", "")
        return rawText.replace(Regex("\\s+"), " ").trim()
    }

    private fun readIntLE(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }
}
