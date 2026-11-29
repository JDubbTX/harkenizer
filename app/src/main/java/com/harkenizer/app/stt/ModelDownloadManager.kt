package com.harkenizer.app.stt

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val tokens: String
)

sealed class ModelStatus {
    data object NotDownloaded : ModelStatus()
    data class Downloading(val progress: Float, val downloadedMb: Float, val totalMb: Float) : ModelStatus()
    data object Extracting : ModelStatus()
    data class Ready(val paths: SttModelPaths) : ModelStatus()
    data class Error(val message: String) : ModelStatus()
}

/**
 * Downloads and extracts the compact on-device Sherpa-ONNX streaming English Zipformer model
 * into app-private storage so always-on transcription works 100% locally and offline.
 */
class ModelDownloadManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val modelRootDir = File(context.filesDir, "models/$MODEL_DIR_NAME")

    private val _status = MutableStateFlow<ModelStatus>(ModelStatus.NotDownloaded)
    val status: StateFlow<ModelStatus> = _status.asStateFlow()

    init {
        refreshStatus()
    }

    fun refreshStatus(): ModelStatus {
        val paths = findInstalledModelPaths()
        val current = if (paths != null) ModelStatus.Ready(paths) else ModelStatus.NotDownloaded
        _status.value = current
        return current
    }

    fun getReadyPaths(): SttModelPaths? = findInstalledModelPaths()

    private fun findInstalledModelPaths(): SttModelPaths? {
        if (!modelRootDir.exists()) return null
        val files = modelRootDir.walkTopDown().filter { it.isFile }.toList()
        val encoder = files.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
        val decoder = files.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
        val joiner = files.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
        val tokens = files.firstOrNull { it.name == "tokens.txt" }

        return if (encoder != null && decoder != null && joiner != null && tokens != null) {
            SttModelPaths(
                encoder = encoder.absolutePath,
                decoder = decoder.absolutePath,
                joiner = joiner.absolutePath,
                tokens = tokens.absolutePath
            )
        } else {
            null
        }
    }

    suspend fun downloadModelIfNeeded(): SttModelPaths? = withContext(Dispatchers.IO) {
        findInstalledModelPaths()?.let {
            _status.value = ModelStatus.Ready(it)
            return@withContext it
        }

        val archiveFile = File(context.cacheDir, "$MODEL_DIR_NAME.tar.bz2")
        try {
            _status.value = ModelStatus.Downloading(0f, 0f, 102f)

            val request = Request.Builder()
                .url(MODEL_URL)
                .header("User-Agent", "Harkenizer-Android/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty download body")
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                val totalMb = totalBytes / (1024f * 1024f)

                body.byteStream().use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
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
                                _status.value = ModelStatus.Downloading(
                                    progress = (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f),
                                    downloadedMb = copied / (1024f * 1024f),
                                    totalMb = totalMb
                                )
                            }
                        }
                    }
                }
            }

            _status.value = ModelStatus.Extracting
            if (modelRootDir.exists()) {
                modelRootDir.deleteRecursively()
            }
            modelRootDir.mkdirs()

            extractTarBz2(archiveFile, modelRootDir)
            archiveFile.delete()

            val paths = findInstalledModelPaths()
                ?: throw IllegalStateException("Extracted archive did not contain expected ONNX files")

            _status.value = ModelStatus.Ready(paths)
            Log.i(TAG, "Sherpa-ONNX model installed cleanly: $paths")
            paths
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download/extract STT model", e)
            archiveFile.delete()
            _status.value = ModelStatus.Error(e.message ?: "Model download failed")
            null
        }
    }

    fun deleteModel() {
        modelRootDir.deleteRecursively()
        _status.value = ModelStatus.NotDownloaded
    }

    private fun extractTarBz2(archiveFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        var entry = tarIn.nextEntry
                        val buffer = ByteArray(32 * 1024)
                        while (entry != null) {
                            val outFile = File(targetDir, entry.name)
                            if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                                throw SecurityException("Blocked zip-slip entry: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                // Only extract files we actually need (.onnx and tokens.txt) to save phone storage
                                val lower = outFile.name.lowercase()
                                if (lower.endsWith(".onnx") || lower == "tokens.txt") {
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
