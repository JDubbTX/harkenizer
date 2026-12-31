package com.harkenizer.app.stt

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Cloud speech-to-text client for Groq's free-tier OpenAI-compatible Whisper endpoint
 * (`whisper-large-v3-turbo`). Supports direct WAV upload up to 24 MB and automatic
 * silence-aware 10-minute chunking for longer recordings.
 */
class GroqTranscriber {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun verifyApiKey(apiKey: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleaned = sanitizeApiKey(apiKey)
        if (cleaned.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("API key cannot be empty"))
        }

        try {
            val request = Request.Builder()
                .url(MODELS_URL)
                .header("Authorization", "Bearer $cleaned")
                .header("User-Agent", "Harkenizer-Android/1.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    Result.success(Unit)
                } else {
                    Log.w(TAG, "Groq request failed HTTP ${response.code}: ${bodyStr.take(200)}")
                    Result.failure(IllegalStateException(classifyHttpError(response.code, bodyStr)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun transcribeWavFile(
        wavFile: File,
        apiKey: String,
        model: String = MODEL_WHISPER_LARGE_V3_TURBO
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = sanitizeApiKey(apiKey)
        if (cleaned.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Add a free Groq API key in Settings → On-Device Speech Model")
            )
        }
        if (!wavFile.exists() || wavFile.length() <= 44L) {
            return@withContext Result.failure(
                IllegalStateException("Saved audio file is missing or empty")
            )
        }

        if (wavFile.length() <= MAX_DIRECT_UPLOAD_BYTES) {
            return@withContext uploadWavBytes(wavFile.readBytes(), cleaned, model)
        }

        val samples = OfflineSttAudioUtils.readWav16kMonoToFloatArray(wavFile)
        if (samples.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Audio file contains no samples"))
        }
        transcribeFloatChunks(samples, cleaned, model)
    }

    suspend fun transcribePcm16k(
        pcmSamples: ShortArray,
        apiKey: String,
        model: String = MODEL_WHISPER_LARGE_V3_TURBO
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = sanitizeApiKey(apiKey)
        if (cleaned.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Add a free Groq API key in Settings → On-Device Speech Model")
            )
        }
        if (pcmSamples.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Audio contains no samples"))
        }

        val samples = OfflineSttAudioUtils.pcm16ShortsToFloatArray(pcmSamples)
        transcribeFloatChunks(samples, cleaned, model)
    }

    private fun transcribeFloatChunks(
        samples: FloatArray,
        apiKey: String,
        model: String
    ): Result<String> {
        val chunks = OfflineSttAudioUtils.splitForOfflineDecoding(
            samples = samples,
            sampleRate = SAMPLE_RATE,
            maxChunkSeconds = MAX_CHUNK_SECONDS
        )
        val texts = ArrayList<String>(chunks.size)
        for (chunk in chunks) {
            val wavBytes = OfflineSttAudioUtils.encodePcm16MonoWav(chunk, SAMPLE_RATE)
            val res = uploadWavBytes(wavBytes, apiKey, model)
            if (res.isFailure) {
                return res
            }
            val text = res.getOrNull().orEmpty()
            if (text.isNotBlank()) {
                texts.add(text)
            }
        }
        val joined = OfflineSttAudioUtils.joinChunkTranscripts(texts)
        return if (joined.isBlank()) {
            Result.failure(IllegalStateException("No speech detected by Groq Whisper"))
        } else {
            Log.i(TAG, "Groq transcribed ${chunks.size} chunk(s), ${joined.length} chars")
            Result.success(joined)
        }
    }

    private fun uploadWavBytes(
        wavBytes: ByteArray,
        apiKey: String,
        model: String
    ): Result<String> {
        return try {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    "audio.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .addFormDataPart("model", model)
                .addFormDataPart("response_format", "json")
                .addFormDataPart("temperature", "0")
                .build()

            val request = Request.Builder()
                .url(TRANSCRIPTIONS_URL)
                .header("Authorization", "Bearer $apiKey")
                .header("User-Agent", "Harkenizer-Android/1.0")
                .post(multipart)
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.w(TAG, "Groq request failed HTTP ${response.code}: ${bodyStr.take(200)}")
                    return Result.failure(IllegalStateException(classifyHttpError(response.code, bodyStr)))
                }

                val parsed = OfflineSttAudioUtils.parseGroqTranscriptionResponse(bodyStr)
                if (parsed.isBlank()) {
                    Result.failure(IllegalStateException("No speech detected by Groq Whisper"))
                } else {
                    Result.success(parsed)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Groq transcription request failed", e)
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "GroqTranscriber"
        private const val SAMPLE_RATE = 16000
        const val TRANSCRIPTIONS_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
        const val MODELS_URL = "https://api.groq.com/openai/v1/models"
        const val MODEL_WHISPER_LARGE_V3_TURBO = "whisper-large-v3-turbo"
        const val MAX_DIRECT_UPLOAD_BYTES = 24L * 1024L * 1024L
        const val MAX_CHUNK_SECONDS = 600

        /** Removes leading, trailing, and embedded whitespace/newlines from pasted API keys. */
        fun sanitizeApiKey(apiKey: String): String = apiKey.replace(Regex("\\s+"), "")

        /** Maps Groq HTTP error responses to clear user-facing diagnostics. */
        fun classifyHttpError(code: Int, bodyStr: String): String = when (code) {
            401 -> "Invalid Groq API key. Create a free key at console.groq.com/login"
            403 -> {
                val jsonMsg = try {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message").orEmpty()
                } catch (_: Exception) {
                    ""
                }
                val lower = bodyStr.lowercase()
                val msgLower = jsonMsg.lowercase()
                val isFirewallBlock = jsonMsg.isBlank() ||
                    lower.contains("access denied") ||
                    lower.contains("cloudflare") ||
                    lower.contains("<html") ||
                    lower.contains("network settings") ||
                    msgLower.contains("access denied") ||
                    msgLower.contains("network settings")
                if (isFirewallBlock) {
                    "Blocked by Groq firewall (HTTP 403 — usually VPN by Google or another VPN). Exclude Harkenizer in VPN settings, pause VPN, or use offline Parakeet 0.6B / Whisper."
                } else {
                    "Groq HTTP 403: $jsonMsg (if VPN by Google or another VPN is active, exclude Harkenizer in VPN settings or use offline Parakeet/Whisper)"
                }
            }
            413 -> "Audio chunk exceeded Groq's 25 MB upload limit"
            429 -> "Groq free-tier rate limit reached — retry shortly or use on-device Parakeet/Whisper"
            else -> extractErrorMessage(code, bodyStr)
        }

        private fun extractErrorMessage(code: Int, bodyStr: String): String {
            return try {
                val msg = JSONObject(bodyStr).optJSONObject("error")?.optString("message").orEmpty()
                if (msg.isNotBlank()) "Groq HTTP $code: $msg" else "Groq HTTP $code"
            } catch (_: Exception) {
                "Groq HTTP $code"
            }
        }
    }
}
