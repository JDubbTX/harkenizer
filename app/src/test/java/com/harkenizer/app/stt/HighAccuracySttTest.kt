package com.harkenizer.app.stt

import com.harkenizer.app.data.HighAccuracySttModel
import com.harkenizer.app.data.LiveSttModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

class HighAccuracySttTest {

    @Test
    fun highAccuracySttModelFromKeyResolvesAllAndDefaultsToParakeet() {
        assertEquals(HighAccuracySttModel.NONE, HighAccuracySttModel.fromKey("none"))
        assertEquals(HighAccuracySttModel.PARAKEET_TDT_V2, HighAccuracySttModel.fromKey("parakeet_tdt_v2"))
        assertEquals(HighAccuracySttModel.WHISPER_SMALL_EN, HighAccuracySttModel.fromKey("whisper_small_en"))
        assertEquals(HighAccuracySttModel.WHISPER_BASE_EN, HighAccuracySttModel.fromKey("whisper_base_en"))
        assertEquals(HighAccuracySttModel.GROQ_WHISPER_TURBO, HighAccuracySttModel.fromKey("groq_whisper_turbo"))
        assertEquals(HighAccuracySttModel.PARAKEET_TDT_V2, HighAccuracySttModel.fromKey(null))
        assertEquals(HighAccuracySttModel.PARAKEET_TDT_V2, HighAccuracySttModel.fromKey("unknown_model"))

        assertFalse(HighAccuracySttModel.NONE.isCloud)
        assertFalse(HighAccuracySttModel.PARAKEET_TDT_V2.isCloud)
        assertFalse(HighAccuracySttModel.WHISPER_SMALL_EN.isCloud)
        assertFalse(HighAccuracySttModel.WHISPER_BASE_EN.isCloud)
        assertTrue(HighAccuracySttModel.GROQ_WHISPER_TURBO.isCloud)
    }

    @Test
    fun splitForOfflineDecodingKeepsShortAudioIntact() {
        val sampleRate = 16000
        val shortAudio = FloatArray(10 * sampleRate) { 0.1f }
        val chunks = OfflineSttAudioUtils.splitForOfflineDecoding(
            samples = shortAudio,
            sampleRate = sampleRate,
            maxChunkSeconds = 28
        )
        assertEquals(1, chunks.size)
        assertArrayEquals(shortAudio, chunks[0], 0f)
    }

    @Test
    fun splitForOfflineDecodingPrefersSilenceAndPreservesTotalSamples() {
        val sampleRate = 16000
        val totalSeconds = 70
        val maxChunkSeconds = 28
        val samples = FloatArray(totalSeconds * sampleRate) { 0.4f }

        // Put clear 1-second silence troughs inside the final 6 seconds before 28s and ~54s
        val silence1Start = 25 * sampleRate
        val silence1End = 26 * sampleRate
        for (i in silence1Start until silence1End) samples[i] = 0f

        val silence2Start = 51 * sampleRate
        val silence2End = 52 * sampleRate
        for (i in silence2Start until silence2End) samples[i] = 0f

        val chunks = OfflineSttAudioUtils.splitForOfflineDecoding(
            samples = samples,
            sampleRate = sampleRate,
            maxChunkSeconds = maxChunkSeconds
        )

        assertTrue("Expected at least 3 chunks for 70s audio with 28s cap", chunks.size >= 3)
        val maxSamples = maxChunkSeconds * sampleRate
        chunks.forEach { chunk ->
            assertTrue("Chunk exceeded maxChunkSeconds: ${chunk.size} > $maxSamples", chunk.size <= maxSamples)
        }
        assertEquals(samples.size, chunks.sumOf { it.size })

        // First split point should fall inside the first silence trough [25s, 26s]
        val firstSplit = chunks[0].size
        assertTrue(
            "Expected first split ($firstSplit) inside silence trough [$silence1Start, $silence1End]",
            firstSplit in silence1Start..silence1End
        )
    }

    @Test
    fun readWav16kMonoToFloatArraySkipsMetadataChunkBeforeData() {
        val tempFile = File.createTempFile("harkenizer_wav_test_", ".wav")
        try {
            val expectedShorts = shortArrayOf(0, 16384, -16384, 32767, -32768)
            val dataBytes = ByteBuffer.allocate(expectedShorts.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
            expectedShorts.forEach { dataBytes.putShort(it) }
            val pcm = dataBytes.array()

            val fmtPayload = ByteBuffer.allocate(16)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putShort(1) // PCM
                .putShort(1) // mono
                .putInt(16000) // sample rate
                .putInt(32000) // byte rate
                .putShort(2) // block align
                .putShort(16) // bits per sample
                .array()

            // Odd-length metadata chunk to also exercise RIFF 2-byte padding
            val junkPayload = "META!".toByteArray(Charsets.US_ASCII) // 5 bytes -> 1 pad byte

            val body = ByteArrayOutputStream()
            body.write("WAVE".toByteArray(Charsets.US_ASCII))
            writeChunk(body, "fmt ", fmtPayload)
            writeChunk(body, "JUNK", junkPayload)
            writeChunk(body, "data", pcm)
            val bodyBytes = body.toByteArray()

            val wav = ByteArrayOutputStream()
            wav.write("RIFF".toByteArray(Charsets.US_ASCII))
            wav.write(intLE(bodyBytes.size))
            wav.write(bodyBytes)
            tempFile.writeBytes(wav.toByteArray())

            val decoded = OfflineSttAudioUtils.readWav16kMonoToFloatArray(tempFile)
            assertEquals(expectedShorts.size, decoded.size)
            for (i in expectedShorts.indices) {
                val expected = (expectedShorts[i] / 32768f).coerceIn(-1f, 1f)
                assertTrue("Sample $i mismatch: expected=$expected actual=${decoded[i]}", abs(expected - decoded[i]) < 1e-4f)
            }
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun pruneNonInt8DuplicateOnnxFilesRemovesOnlyMatchingDuplicates() {
        val dir = createTempDirectory("harkenizer_prune_test_").toFile()
        try {
            val encoderFp32 = File(dir, "small.en-encoder.onnx").apply { writeBytes(ByteArray(32)) }
            val encoderInt8 = File(dir, "small.en-encoder.int8.onnx").apply { writeBytes(ByteArray(16)) }
            val decoderFp32 = File(dir, "small.en-decoder.onnx").apply { writeBytes(ByteArray(32)) }
            val decoderInt8 = File(dir, "small.en-decoder.int8.onnx").apply { writeBytes(ByteArray(16)) }
            val soloFp32 = File(dir, "solo.onnx").apply { writeBytes(ByteArray(24)) }
            val tokens = File(dir, "small.en-tokens.txt").apply { writeText("hello") }

            val pruned = OfflineSttAudioUtils.pruneNonInt8DuplicateOnnxFiles(dir)
            assertEquals(2, pruned)
            assertFalse(encoderFp32.exists())
            assertFalse(decoderFp32.exists())
            assertTrue(encoderInt8.exists())
            assertTrue(decoderInt8.exists())
            assertTrue(soloFp32.exists())
            assertTrue(tokens.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun joinChunkTranscriptsNormalizesWhitespaceAndDropsBlanks() {
        val joined = OfflineSttAudioUtils.joinChunkTranscripts(
            listOf("  Hello world. ", "", "   ", "This  is   a test.\n", "Done! ")
        )
        assertEquals("Hello world. This is a test. Done!", joined)
    }

    @Test
    fun encodePcm16MonoWavRoundTripsThroughDecoder() {
        val samples = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f, 0.25f)
        val wavBytes = OfflineSttAudioUtils.encodePcm16MonoWav(samples, sampleRate = 16000)
        assertEquals(44 + samples.size * 2, wavBytes.size)
        assertEquals("RIFF", String(wavBytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wavBytes, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wavBytes, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wavBytes, 36, 4, Charsets.US_ASCII))

        val tempFile = File.createTempFile("harkenizer_encode_test_", ".wav")
        try {
            tempFile.writeBytes(wavBytes)
            val decoded = OfflineSttAudioUtils.readWav16kMonoToFloatArray(tempFile)
            assertEquals(samples.size, decoded.size)
            for (i in samples.indices) {
                assertTrue(
                    "Sample $i mismatch: expected=${samples[i]} actual=${decoded[i]}",
                    abs(samples[i] - decoded[i]) < 1e-3f
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun parseGroqTranscriptionResponseTrimsAndHandlesEmpty() {
        assertEquals(
            "Hello from Groq Whisper Turbo!",
            OfflineSttAudioUtils.parseGroqTranscriptionResponse(
                """{"text":"  Hello  from\nGroq   Whisper Turbo!  "}"""
            )
        )
        assertEquals(
            "",
            OfflineSttAudioUtils.parseGroqTranscriptionResponse("""{"text":"   "}""")
        )
        assertEquals(
            "",
            OfflineSttAudioUtils.parseGroqTranscriptionResponse("")
        )
    }

    @Test
    fun sanitizeGroqApiKeyStripsWhitespaceAndNewlines() {
        assertEquals(
            "gsk_abc123def456",
            GroqTranscriber.sanitizeApiKey("  gsk_abc123\ndef456\t \r\n")
        )
        assertEquals("", GroqTranscriber.sanitizeApiKey("   \n\t  "))
    }

    @Test
    fun classifyGroqHttpErrorDistinguishes401From403VpnFirewallBlock() {
        val err401 = GroqTranscriber.classifyHttpError(401, """{"error":{"message":"Invalid API Key"}}""")
        assertTrue("Expected 401 message to mention invalid key: $err401", err401.contains("Invalid Groq API key"))

        val err403Html = GroqTranscriber.classifyHttpError(403, "<html><title>Access Denied</title>Cloudflare</html>")
        assertTrue("Expected 403 firewall message to mention HTTP 403: $err403Html", err403Html.contains("HTTP 403"))
        assertTrue("Expected 403 firewall message to mention VPN by Google: $err403Html", err403Html.contains("VPN by Google"))

        val err403Json = GroqTranscriber.classifyHttpError(403, """{"error":{"message":"Model not permitted"}}""")
        assertTrue("Expected 403 JSON message to preserve detail: $err403Json", err403Json.contains("Model not permitted"))
        assertTrue("Expected 403 JSON message to include VPN hint: $err403Json", err403Json.contains("VPN by Google"))

        val err429 = GroqTranscriber.classifyHttpError(429, """{"error":{"message":"Rate limit exceeded"}}""")
        assertTrue("Expected 429 message to mention rate limit: $err429", err429.contains("rate limit"))
    }

    @Test
    fun liveSttModelFromKeyAndConfigMetadataMatchSherpaOnnx() {
        assertEquals(LiveSttModel.ZIPFORMER_20M, LiveSttModel.fromKey("zipformer_20m"))
        assertEquals(LiveSttModel.FAST_CONFORMER_EN, LiveSttModel.fromKey("fast_conformer_en"))
        assertEquals(LiveSttModel.NEMOTRON_0_6B_EN, LiveSttModel.fromKey("nemotron_0_6b_en"))
        assertEquals(LiveSttModel.PARAKEET_UNIFIED_0_6B, LiveSttModel.fromKey("parakeet_unified_0_6b"))
        assertEquals(LiveSttModel.ZIPFORMER_20M, LiveSttModel.fromKey(null))
        assertEquals(LiveSttModel.ZIPFORMER_20M, LiveSttModel.fromKey("unknown_live_model"))

        assertEquals("zipformer", LiveSttModel.ZIPFORMER_20M.modelType)
        assertEquals("", LiveSttModel.FAST_CONFORMER_EN.modelType)
        assertEquals("", LiveSttModel.NEMOTRON_0_6B_EN.modelType)
        assertEquals("", LiveSttModel.PARAKEET_UNIFIED_0_6B.modelType)

        LiveSttModel.entries.forEach { model ->
            assertTrue("Expected non-blank URL for ${model.key}", model.downloadUrl.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"))
            assertTrue("Expected positive recommendedThreads for ${model.key}", model.recommendedThreads in 1..4)
        }
    }

    private fun writeChunk(out: ByteArrayOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.US_ASCII))
        out.write(intLE(payload.size))
        out.write(payload)
        if (payload.size % 2 == 1) {
            out.write(0)
        }
    }

    private fun intLE(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}
