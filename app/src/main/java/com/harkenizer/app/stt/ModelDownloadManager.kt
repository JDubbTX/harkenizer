package com.harkenizer.app.stt

import android.content.Context
import android.util.Log
import com.harkenizer.app.data.LiveSttModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

data class SttModelPaths(
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
    val modelType: String = "zipformer",
    val numThreads: Int = 2,
    val modelKey: String = LiveSttModel.ZIPFORMER_20M.key
)

sealed class ModelStatus {
    data object NotDownloaded : ModelStatus()
    data class Downloading(val progress: Float, val downloadedMb: Float, val totalMb: Float) : ModelStatus()
    data object Extracting : ModelStatus()
    data class Ready(val paths: SttModelPaths, val sizeMb: Float = 0f) : ModelStatus()
    data class Error(val message: String) : ModelStatus()
}

/**
 * Downloads, extracts, and tracks selectable on-device Sherpa-ONNX streaming English models
 * (Zipformer 20M, NVIDIA FastConformer EN 480ms, Nemotron 0.6B Streaming, Parakeet Unified 0.6B)
 * into app-private storage so always-on live transcription works 100% locally and offline.
 */
class ModelDownloadManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    private var activeModel: LiveSttModel = LiveSttModel.ZIPFORMER_20M

    private val _statuses = MutableStateFlow<Map<LiveSttModel, ModelStatus>>(emptyMap())
    val statuses: StateFlow<Map<LiveSttModel, ModelStatus>> = _statuses.asStateFlow()

    private val _status = MutableStateFlow<ModelStatus>(ModelStatus.NotDownloaded)
    val status: StateFlow<ModelStatus> = _status.asStateFlow()

    init {
        refreshStatuses()
    }

    private fun modelDir(model: LiveSttModel): File =
        File(context.filesDir, "models/${model.dirName}")

    private fun directorySizeMb(dir: File): Float {
        if (!dir.exists()) return 0f
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return bytes / (1024f * 1024f)
    }

    fun setActiveModel(model: LiveSttModel) {
        activeModel = model
        val current = _statuses.value[model] ?: refreshStatus(model)
        _status.value = current
    }

    fun refreshStatuses(): Map<LiveSttModel, ModelStatus> {
        val next = mutableMapOf<LiveSttModel, ModelStatus>()
        for (model in LiveSttModel.entries) {
            val current = _statuses.value[model]
            if (current is ModelStatus.Downloading || current is ModelStatus.Extracting) {
                next[model] = current
                continue
            }
            val paths = findInstalledModelPaths(model)
            next[model] = if (paths != null) {
                ModelStatus.Ready(paths, directorySizeMb(modelDir(model)))
            } else {
                ModelStatus.NotDownloaded
            }
        }
        _statuses.value = next
        _status.value = next[activeModel] ?: ModelStatus.NotDownloaded
        return next
    }

    fun refreshStatus(model: LiveSttModel = activeModel): ModelStatus {
        val paths = findInstalledModelPaths(model)
        val current = if (paths != null) {
            ModelStatus.Ready(paths, directorySizeMb(modelDir(model)))
        } else {
            ModelStatus.NotDownloaded
        }
        updateStatus(model, current)
        return current
    }

    fun getReadyPaths(model: LiveSttModel = activeModel): SttModelPaths? =
        findInstalledModelPaths(model)

    fun firstInstalledPaths(): SttModelPaths? {
        for (model in LiveSttModel.entries) {
            findInstalledModelPaths(model)?.let { return it }
        }
        return null
    }

    private fun findInstalledModelPaths(model: LiveSttModel): SttModelPaths? {
        val dir = modelDir(model)
        if (!dir.exists()) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val encoder = files.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".onnx") }
        val decoder = files.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".onnx") }
        val joiner = files.firstOrNull { it.name.contains("joiner") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.contains("joiner") && it.name.endsWith(".onnx") }
        val tokens = files.firstOrNull { it.name.endsWith("tokens.txt") }

        return if (encoder != null && decoder != null && joiner != null && tokens != null) {
            SttModelPaths(
                encoder = encoder.absolutePath,
                decoder = decoder.absolutePath,
                joiner = joiner.absolutePath,
                tokens = tokens.absolutePath,
                modelType = model.modelType,
                numThreads = model.recommendedThreads,
                modelKey = model.key
            )
        } else {
            null
        }
    }

    suspend fun downloadModelIfNeeded(model: LiveSttModel = activeModel): SttModelPaths? =
        withContext(Dispatchers.IO) {
            findInstalledModelPaths(model)?.let { existing ->
                updateStatus(model, ModelStatus.Ready(existing, directorySizeMb(modelDir(model))))
                return@withContext existing
            }

            val targetDir = modelDir(model)
            val archiveFile = File(context.cacheDir, "${model.dirName}.tar.bz2")
            try {
                updateStatus(model, ModelStatus.Downloading(0f, 0f, model.estimatedMb))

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
                                        ModelStatus.Downloading(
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

                updateStatus(model, ModelStatus.Extracting)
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

                val paths = findInstalledModelPaths(model)
                    ?: throw IllegalStateException("Extracted archive did not contain expected ONNX files")

                val sizeMb = directorySizeMb(targetDir)
                updateStatus(model, ModelStatus.Ready(paths, sizeMb))
                Log.i(TAG, "Live STT model ${model.key} ready (${"%.1f".format(sizeMb)} MB): $paths")
                paths
            } catch (e: Exception) {
                Log.e(TAG, "Failed to download/extract live STT model ${model.key}", e)
                archiveFile.delete()
                targetDir.deleteRecursively()
                updateStatus(model, ModelStatus.Error(e.message ?: "Model download failed"))
                null
            }
        }

    fun deleteModel(model: LiveSttModel = activeModel) {
        modelDir(model).deleteRecursively()
        updateStatus(model, ModelStatus.NotDownloaded)
    }

    private fun updateStatus(model: LiveSttModel, status: ModelStatus) {
        _statuses.update { current -> current + (model to status) }
        if (model == activeModel) {
            _status.value = status
        }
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
                                // Only extract files we actually need (.onnx and *tokens.txt) to save phone storage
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
        private const val TAG = "ModelDownloadManager"
        const val MODEL_DIR_NAME = "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile"
        const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile.tar.bz2"
    }
}
