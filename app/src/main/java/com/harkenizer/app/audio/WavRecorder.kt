package com.harkenizer.app.audio

import android.content.Context
import android.util.Log
import com.harkenizer.app.ble.OmiAudioDecoder
import com.harkenizer.app.ble.OmiProtocol
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.ArrayDeque

/**
 * Records 16kHz 16-bit mono PCM audio from the Omi pendant into standard playable .wav files.
 * Maintains a rolling ~2-second pre-speech buffer so the beginning of every spoken phrase is captured.
 */
class WavRecorder(context: Context) {

    private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }

    private val preRollQueue = ArrayDeque<ByteArray>()
    private var preRollBytes = 0

    private var activeFile: File? = null
    private var activeStream: FileOutputStream? = null
    private var activeDataBytes: Long = 0L

    @Synchronized
    fun onAudioChunk(samples: ShortArray, isSpeechActive: Boolean) {
        if (samples.isEmpty()) return
        val pcmBytes = OmiAudioDecoder.pcm16ToLittleEndianBytes(samples)

        if (isSpeechActive) {
            if (activeStream == null) {
                startNewFileInternal()
            }
            writeBytesInternal(pcmBytes)
        } else {
            if (activeStream != null) {
                // Keep recording trailing audio while a segment is still open (before silence timeout)
                writeBytesInternal(pcmBytes)
            } else {
                // Keep rolling 2-second pre-roll buffer while idle
                preRollQueue.addLast(pcmBytes)
                preRollBytes += pcmBytes.size
                while (preRollBytes > MAX_PRE_ROLL_BYTES && preRollQueue.isNotEmpty()) {
                    val removed = preRollQueue.removeFirst()
                    preRollBytes -= removed.size
                }
            }
        }
    }

    @Synchronized
    fun startSegmentIfNeeded() {
        if (activeStream == null) {
            startNewFileInternal()
        }
    }

    @Synchronized
    fun finishAndSave(): String? {
        val file = activeFile
        val stream = activeStream
        val dataBytes = activeDataBytes

        activeFile = null
        activeStream = null
        activeDataBytes = 0L

        if (file == null || stream == null) return null

        return try {
            stream.flush()
            stream.close()
            if (dataBytes <= 0L) {
                file.delete()
                null
            } else {
                patchWavHeader(file, dataBytes)
                Log.i(TAG, "Saved audio recording: ${file.name} (${dataBytes / 1024} KB)")
                file.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to finalize WAV file", e)
            file.delete()
            null
        }
    }

    @Synchronized
    fun discardActive() {
        val file = activeFile
        val stream = activeStream
        activeFile = null
        activeStream = null
        activeDataBytes = 0L
        try {
            stream?.close()
        } catch (_: Exception) {
        }
        file?.delete()
    }

    private fun startNewFileInternal() {
        try {
            val file = File(recordingsDir, "omi_${System.currentTimeMillis()}.wav")
            val fos = FileOutputStream(file)
            // Write placeholder 44-byte WAV header
            fos.write(ByteArray(WAV_HEADER_SIZE))
            activeFile = file
            activeStream = fos
            activeDataBytes = 0L

            // Flush pre-roll buffer so opening syllables aren't clipped
            while (preRollQueue.isNotEmpty()) {
                val chunk = preRollQueue.removeFirst()
                fos.write(chunk)
                activeDataBytes += chunk.size
            }
            preRollBytes = 0
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open WAV recording file", e)
            activeFile = null
            activeStream = null
            activeDataBytes = 0L
        }
    }

    private fun writeBytesInternal(bytes: ByteArray) {
        try {
            activeStream?.write(bytes)
            activeDataBytes += bytes.size
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing PCM bytes to WAV", e)
        }
    }

    private fun patchWavHeader(file: File, pcmDataBytes: Long) {
        val sampleRate = OmiProtocol.TARGET_SAMPLE_RATE
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalChunkSize = 36L + pcmDataBytes

        val header = ByteArray(WAV_HEADER_SIZE)
        // "RIFF"
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalChunkSize.toInt())
        // "WAVE"
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        // "fmt "
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16) // Subchunk1Size for PCM
        writeShortLE(header, 20, 1) // AudioFormat = 1 (PCM)
        writeShortLE(header, 22, channels)
        writeIntLE(header, 24, sampleRate)
        writeIntLE(header, 28, byteRate)
        writeShortLE(header, 32, blockAlign)
        writeShortLE(header, 34, bitsPerSample)
        // "data"
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, pcmDataBytes.toInt())

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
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

    companion object {
        private const val TAG = "WavRecorder"
        private const val WAV_HEADER_SIZE = 44
        // 2 seconds @ 16kHz 16-bit mono = 64,000 bytes
        private const val MAX_PRE_ROLL_BYTES = OmiProtocol.TARGET_SAMPLE_RATE * 2 * 2
    }
}
