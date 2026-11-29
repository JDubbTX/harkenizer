package com.harkenizer.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.harkenizer.app.ble.OmiProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class DecodedAudioImport(
    val savedFilePath: String,
    val displayName: String,
    val durationSeconds: Int,
    val pcm16kMono: ShortArray
)

/**
 * Imports audio files from Android's native Recorder app (e.g., Pixel Recorder .m4a shares)
 * or the system file picker (.m4a, .mp3, .wav, .ogg, .aac, .3gp, .opus),
 * copies them into app storage for in-app playback, and decodes them to 16kHz mono PCM
 * for offline Sherpa-ONNX transcription.
 */
class AudioFileImporter(private val context: Context) {

    private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }

    suspend fun importAndDecode(uri: Uri): Result<DecodedAudioImport> = withContext(Dispatchers.IO) {
        var copiedFile: File? = null
        try {
            val displayName = resolveDisplayName(uri) ?: "Imported Recording"
            val ext = displayName.substringAfterLast('.', "m4a")
                .lowercase()
                .filter { it.isLetterOrDigit() }
                .ifBlank { "m4a" }

            val targetFile = File(recordingsDir, "import_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected audio file"))
            copiedFile = targetFile

            val decoded = decodeFileTo16kMonoPcm(targetFile)
            if (decoded.pcm.isEmpty()) {
                targetFile.delete()
                return@withContext Result.failure(IllegalStateException("Audio file contained no decodable speech"))
            }

            val durationSec = (decoded.pcm.size / OmiProtocol.TARGET_SAMPLE_RATE).coerceAtLeast(1)
            Log.i(TAG, "Imported '$displayName' (${durationSec}s, ${decoded.pcm.size} samples @ 16kHz)")

            Result.success(
                DecodedAudioImport(
                    savedFilePath = targetFile.absolutePath,
                    displayName = displayName,
                    durationSeconds = durationSec,
                    pcm16kMono = decoded.pcm
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import audio URI: $uri", e)
            copiedFile?.delete()
            Result.failure(e)
        }
    }

    private data class DecodeResult(val pcm: ShortArray)

    private fun decodeFileTo16kMonoPcm(file: File): DecodeResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)

            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null) {
                throw IllegalStateException("No audio track found in file")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val monoChunks = ArrayList<ShortArray>()
            var totalMonoSamples = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val chunkBytes = ByteArray(bufferInfo.size)
                            outBuf.get(chunkBytes)

                            val mono = pcmBytesToMonoShorts(chunkBytes, channelCount)
                            if (mono.isNotEmpty()) {
                                monoChunks.add(mono)
                                totalMonoSamples += mono.size
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            // Combine chunks into one mono array
            val combinedMono = ShortArray(totalMonoSamples)
            var offset = 0
            for (chunk in monoChunks) {
                System.arraycopy(chunk, 0, combinedMono, offset, chunk.size)
                offset += chunk.size
            }

            val pcm16k = if (sampleRate == OmiProtocol.TARGET_SAMPLE_RATE) {
                combinedMono
            } else {
                resampleLinear(combinedMono, sampleRate, OmiProtocol.TARGET_SAMPLE_RATE)
            }
            return DecodeResult(pcm16k)
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun pcmBytesToMonoShorts(bytes: ByteArray, channelCount: Int): ShortArray {
        val channels = channelCount.coerceAtLeast(1)
        val totalShorts = bytes.size / 2
        val frameCount = totalShorts / channels
        if (frameCount <= 0) return ShortArray(0)

        val bb = java.nio.ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = ShortArray(frameCount)
        if (channels == 1) {
            for (i in 0 until frameCount) {
                out[i] = bb.short
            }
        } else {
            for (i in 0 until frameCount) {
                var sum = 0
                for (c in 0 until channels) {
                    sum += bb.short.toInt()
                }
                out[i] = (sum / channels).toShort()
            }
        }
        return out
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (input.isEmpty() || srcRate <= 0 || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (input.size / ratio).roundToInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        val lastIdx = input.size - 1
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = (idx0 + 1).coerceAtMost(lastIdx)
            val frac = srcPos - idx0
            val s = input[idx0] * (1.0 - frac) + input[idx1] * frac
            out[i] = s.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    companion object {
        private const val TAG = "AudioFileImporter"
    }
}
