package com.harkenizer.app.stt

import android.content.Context
import android.util.Log
import com.harkenizer.app.data.HighAccuracySttModel
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class OfflineModelPaths(
    val encoder: String,
    val decoder: String,
    val joiner: String?,
    val tokens: String
)

sealed class OfflineModelStatus {
    data object NotDownloaded : OfflineModelStatus()
    data class Downloading(val progress: Float, val downloadedMb: Float, val totalMb: Float) : OfflineModelStatus()
    data object Extracting : OfflineModelStatus()
    data class Ready(val paths: OfflineModelPaths, val sizeMb: Float) : OfflineModelStatus()
    data class Error(val message: String) : OfflineModelStatus()
}

/**
 * Manages optional high-accuracy offline `sherpa-onnx` models (NVIDIA Parakeet-TDT-0.6B v2 INT8,
 * OpenAI Whisper Small EN, OpenAI Whisper Base EN) for 2-stage post-recording refinement,
 * imported audio transcription, and manual "Re-transcribe" actions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HighAccuracySttManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val offlineDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val idleScope = CoroutineScope(SupervisorJob() + offlineDispatcher)

    private var loadedModel: HighAccuracySttModel? = null
    private var recognizer: OfflineRecognizer? = null
    private var idleReleaseJob: Job? = null

    private val _statuses = MutableStateFlow<Map<HighAccuracySttModel, OfflineModelStatus>>(
        emptyMap()
    )
    val statuses: StateFlow<Map<HighAccuracySttModel, OfflineModelStatus>> = _statuses.asStateFlow()

    init {
        refreshStatuses()
    }

    private fun modelDir(model: HighAccuracySttModel): File =
        File(context.filesDir, "models/offline/${model.dirName}")

    fun refreshStatuses(): Map<HighAccuracySttModel, OfflineModelStatus> {
        val next = mutableMapOf<HighAccuracySttModel, OfflineModelStatus>()
        for (model in HighAccuracySttModel.entries) {
            if (model == HighAccuracySttModel.NONE || model.isCloud) continue
            val current = _statuses.value[model]
            if (current is OfflineModelStatus.Downloading || current is OfflineModelStatus.Extracting) {
                next[model] = current
                continue
            }
            val paths = findInstalledPaths(model)
            next[model] = if (paths != null) {
                OfflineModelStatus.Ready(paths, directorySizeMb(modelDir(model)))
            } else {
                OfflineModelStatus.NotDownloaded
            }
        }
        _statuses.value = next
        return next
    }

    fun isInstalled(model: HighAccuracySttModel): Boolean {
        if (model == HighAccuracySttModel.NONE || model.isCloud) return false
        return findInstalledPaths(model) != null
    }

    fun firstInstalledModel(): HighAccuracySttModel? {
        return listOf(
            HighAccuracySttModel.PARAKEET_TDT_V2,
            HighAccuracySttModel.WHISPER_SMALL_EN,
            HighAccuracySttModel.WHISPER_BASE_EN
        ).firstOrNull { isInstalled(it) }
    }

    private fun findInstalledPaths(model: HighAccuracySttModel): OfflineModelPaths? {
        if (model == HighAccuracySttModel.NONE || model.isCloud) return null
        val dir = modelDir(model)
        if (!dir.exists()) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()

        val encoder = files.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".onnx") }
        val decoder = files.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".onnx") }
        val tokens = files.firstOrNull { it.name.endsWith("tokens.txt") }

        return if (model.isWhisper) {
            if (encoder != null && decoder != null && tokens != null) {
                OfflineModelPaths(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                    joiner = null,
                    tokens = tokens.absolutePath
                )
            } else {
                null
            }
        } else {
            val joiner = files.firstOrNull { it.name.contains("joiner") && it.name.endsWith(".int8.onnx") }
                ?: files.firstOrNull { it.name.contains("joiner") && it.name.endsWith(".onnx") }
            if (encoder != null && decoder != null && joiner != null && tokens != null) {
                OfflineModelPaths(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                    joiner = joiner.absolutePath,
                    tokens = tokens.absolutePath
                )
            } else {
                null
            }
        }
    }

    private fun directorySizeMb(dir: File): Float {
        if (!dir.exists()) return 0f
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return bytes / (1024f * 1024f)
    }

    suspend fun downloadModel(model: HighAccuracySttModel): Result<OfflineModelPaths> =
        withContext(Dispatchers.IO) {
            if (model == HighAccuracySttModel.NONE || model.isCloud) {
                return@withContext Result.failure(IllegalArgumentException("No local offline model selected"))
            }
            findInstalledPaths(model)?.let { existing ->
                updateStatus(model, OfflineModelStatus.Ready(existing, directorySizeMb(modelDir(model))))
                return@withContext Result.success(existing)
            }

            val targetDir = modelDir(model)
            val archiveFile = File(context.cacheDir, "${model.dirName}.tar.bz2")
            try {
                updateStatus(
                    model,
                    OfflineModelStatus.Downloading(0f, 0f, model.estimatedMb)
                )

                val request = Request.Builder()
                    .url(model.downloadUrl)
                    .header("User-Agent", "Harkenizer-Android/1.0")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download failed with HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty download body")
                    val totalBytes = body.contentLength().takeIf { it > 0L }
                        ?: (model.estimatedMb * 1024f * 1024f).toLong().coerceAtLeast(1L)
                    val totalMb = totalBytes / (1024f * 1024f)

                    body.byteStream().use { input ->
                        FileOutputStream(archiveFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            var lastEmit = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit > 150L) {
                                    lastEmit = now
                                    updateStatus(
                                        model,
                                        OfflineModelStatus.Downloading(
                                            progress = (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f),
                                            downloadedMb = copied / (1024f * 1024f),
                                            totalMb = totalMb
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                updateStatus(model, OfflineModelStatus.Extracting)
                if (targetDir.exists()) {
                    targetDir.deleteRecursively()
                }
                targetDir.mkdirs()

                extractTarBz2(archiveFile, targetDir)
                archiveFile.delete()

                val prunedCount = OfflineSttAudioUtils.pruneNonInt8DuplicateOnnxFiles(targetDir)
                if (prunedCount > 0) {
                    Log.i(TAG, "Pruned $prunedCount duplicate full-precision ONNX file(s) for ${model.dirName}")
                }

                val paths = findInstalledPaths(model)
                    ?: throw IllegalStateException("Extracted archive did not contain expected ONNX/tokens files")

                val sizeMb = directorySizeMb(targetDir)
                updateStatus(model, OfflineModelStatus.Ready(paths, sizeMb))
                Log.i(TAG, "Offline model ${model.key} ready (${"%.1f".format(sizeMb)} MB): $paths")
                Result.success(paths)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to download/extract ${model.key}", e)
                archiveFile.delete()
                targetDir.deleteRecursively()
                updateStatus(model, OfflineModelStatus.Error(e.message ?: "Model download failed"))
                Result.failure(e)
            }
        }

    fun deleteModel(model: HighAccuracySttModel) {
        if (model == HighAccuracySttModel.NONE || model.isCloud) return
        idleScope.launch {
            if (loadedModel == model) {
                releaseInternal()
            }
        }
        modelDir(model).deleteRecursively()
        updateStatus(model, OfflineModelStatus.NotDownloaded)
    }

    suspend fun transcribeWavFile(
        wavFile: File,
        model: HighAccuracySttModel
    ): Result<String> {
        if (model == HighAccuracySttModel.NONE || model.isCloud) {
            return Result.failure(IllegalArgumentException("High-accuracy local model is not selected"))
        }
        if (!wavFile.exists() || wavFile.length() <= 44L) {
            return Result.failure(IllegalStateException("Saved audio file is missing or empty"))
        }
        val samples = withContext(Dispatchers.IO) {
            OfflineSttAudioUtils.readWav16kMonoToFloatArray(wavFile)
        }
        return transcribeFloats(samples, model)
    }

    suspend fun transcribePcm16k(
        pcmBytes: ByteArray,
        model: HighAccuracySttModel
    ): Result<String> {
        if (model == HighAccuracySttModel.NONE || model.isCloud) {
            return Result.failure(IllegalArgumentException("High-accuracy local model is not selected"))
        }
        val samples = withContext(Dispatchers.Default) {
            OfflineSttAudioUtils.pcm16LeToFloatArray(pcmBytes)
        }
        return transcribeFloats(samples, model)
    }

    suspend fun transcribePcm16k(
        pcmSamples: ShortArray,
        model: HighAccuracySttModel
    ): Result<String> {
        if (model == HighAccuracySttModel.NONE || model.isCloud) {
            return Result.failure(IllegalArgumentException("High-accuracy local model is not selected"))
        }
        val samples = withContext(Dispatchers.Default) {
            OfflineSttAudioUtils.pcm16ShortsToFloatArray(pcmSamples)
        }
        return transcribeFloats(samples, model)
    }

    suspend fun transcribeFloats(
        samples: FloatArray,
        model: HighAccuracySttModel,
        sampleRate: Int = SAMPLE_RATE
    ): Result<String> = withContext(offlineDispatcher) {
        if (model == HighAccuracySttModel.NONE || model.isCloud) {
            return@withContext Result.failure(IllegalArgumentException("High-accuracy local model is not selected"))
        }
        if (samples.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Audio contains no samples"))
        }

        val paths = findInstalledPaths(model)
            ?: return@withContext Result.failure(IllegalStateException("${model.shortLabel} is not downloaded"))

        idleReleaseJob?.cancel()
        try {
            val activeRecognizer = ensureRecognizerLoaded(model, paths)
            val chunks = OfflineSttAudioUtils.splitForOfflineDecoding(
                samples = samples,
                sampleRate = sampleRate,
                maxChunkSeconds = model.maxChunkSeconds
            )
            val texts = ArrayList<String>(chunks.size)
            for (chunk in chunks) {
                val stream = activeRecognizer.createStream()
                try {
                    stream.acceptWaveform(chunk, sampleRate)
                    activeRecognizer.decode(stream)
                    val chunkText = activeRecognizer.getResult(stream).text
                    if (chunkText.isNotBlank()) {
                        texts.add(chunkText)
                    }
                } finally {
                    stream.release()
                }
            }

            val joined = OfflineSttAudioUtils.joinChunkTranscripts(texts)
            if (joined.isBlank()) {
                Result.failure(IllegalStateException("No speech detected by ${model.shortLabel}"))
            } else {
                Log.i(TAG, "Refined transcript with ${model.key} (${chunks.size} chunk(s), ${joined.length} chars)")
                Result.success(joined)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Offline transcription failed with ${model.key}", t)
            releaseInternal()
            Result.failure(t)
        } finally {
            scheduleIdleRelease()
        }
    }

    fun release() {
        idleReleaseJob?.cancel()
        idleScope.launch {
            releaseInternal()
        }
    }

    private fun ensureRecognizerLoaded(
        model: HighAccuracySttModel,
        paths: OfflineModelPaths
    ): OfflineRecognizer {
        val existing = recognizer
        if (existing != null && loadedModel == model) {
            return existing
        }
        releaseInternal()

        val numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val featConfig = FeatureConfig(
            sampleRate = SAMPLE_RATE,
            featureDim = 80
        )

        val modelConfig = if (model.isWhisper) {
            OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = paths.encoder,
                    decoder = paths.decoder,
                    language = "en",
                    task = "transcribe",
                    tailPaddings = -1
                ),
                tokens = paths.tokens,
                numThreads = numThreads,
                debug = false,
                provider = "cpu"
            )
        } else {
            OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = paths.encoder,
                    decoder = paths.decoder,
                    joiner = paths.joiner ?: throw IllegalStateException("Missing Parakeet joiner.onnx")
                ),
                tokens = paths.tokens,
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = "nemo_transducer"
            )
        }

        val config = OfflineRecognizerConfig(
            featConfig = featConfig,
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )

        Log.i(TAG, "Loading OfflineRecognizer for ${model.key} with $numThreads threads...")
        val created = OfflineRecognizer(assetManager = null, config = config)
        recognizer = created
        loadedModel = model
        return created
    }

    private fun scheduleIdleRelease() {
        idleReleaseJob?.cancel()
        idleReleaseJob = idleScope.launch {
            delay(IDLE_RELEASE_MS)
            Log.i(TAG, "Releasing idle OfflineRecognizer (${loadedModel?.key}) to free memory")
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        try {
            recognizer?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing OfflineRecognizer", e)
        }
        recognizer = null
        loadedModel = null
    }

    private fun updateStatus(model: HighAccuracySttModel, status: OfflineModelStatus) {
        _statuses.update { current -> current + (model to status) }
    }

    private fun extractTarBz2(archiveFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath + File.separator
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        var entry = tarIn.nextEntry
                        val buffer = ByteArray(64 * 1024)
                        while (entry != null) {
                            val outFile = File(targetDir, entry.name)
                            val outCanonical = outFile.canonicalPath
                            if (outCanonical != targetDir.canonicalPath && !outCanonical.startsWith(canonicalTarget)) {
                                throw SecurityException("Blocked zip-slip entry: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                val lower = outFile.name.lowercase()
                                if (lower.endsWith(".onnx") || lower.endsWith("tokens.txt")) {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            val count = tarIn.read(buffer)
                                            if (count < 0) break
                                            fos.write(buffer, 0, count)
                                        }
                                    }
                                }
                            }
                            entry = tarIn.nextEntry
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "HighAccuracySttManager"
        private const val SAMPLE_RATE = 16000
        private const val IDLE_RELEASE_MS = 180_000L
    }
}
