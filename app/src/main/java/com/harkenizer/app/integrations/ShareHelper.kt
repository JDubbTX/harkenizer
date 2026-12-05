package com.harkenizer.app.integrations

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.TranscriptEntity
import java.io.File
import java.util.Locale

/**
 * Formats recording/digest summaries and launches the Android share sheet for text or local audio files.
 */
object ShareHelper {

    const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"

    fun formatTranscriptSummaryForShare(
        item: TranscriptEntity,
        formattedTimestamp: String? = null
    ): String = buildString {
        val title = item.title?.trim()?.takeIf { it.isNotEmpty() } ?: "Recording Summary"
        appendLine(title)

        val metaParts = buildList {
            formattedTimestamp?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            val category = item.category.trim()
            if (category.isNotEmpty() && !category.equals("Uncategorized", ignoreCase = true)) {
                add(category)
            }
        }
        if (metaParts.isNotEmpty()) {
            appendLine(metaParts.joinToString(" • "))
        }

        val tags = item.tags()
        if (tags.isNotEmpty()) {
            appendLine("Tags: ${tags.joinToString(" ") { "#$it" }}")
        }

        val summary = item.summary?.trim().orEmpty()
        if (summary.isNotEmpty()) {
            appendLine()
            appendLine(summary)
        }

        val keyPoints = item.keyPoints()
        if (keyPoints.isNotEmpty()) {
            appendLine()
            appendLine("Key Points:")
            keyPoints.forEach { pt -> appendLine("- $pt") }
        }

        val actionItems = item.actionItems()
        if (actionItems.isNotEmpty()) {
            appendLine()
            appendLine("Action Items:")
            actionItems.forEach { task -> appendLine("- [ ] $task") }
        }

        if (summary.isEmpty() && keyPoints.isEmpty() && actionItems.isEmpty() && item.transcript.isNotBlank()) {
            appendLine()
            appendLine("Transcript:")
            appendLine(item.transcript.trim())
        }
    }.trimEnd()

    fun formatDigestSummaryForShare(digest: DigestEntity): String = buildString {
        val title = digest.title.trim()
        val periodLabel = digest.periodLabel.trim()
        val header = if (periodLabel.isNotEmpty()) "$title ($periodLabel)" else title
        appendLine(header)

        val summary = digest.summary.trim()
        if (summary.isNotEmpty()) {
            appendLine()
            appendLine(summary)
        }

        val highlights = digest.highlights()
        if (highlights.isNotEmpty()) {
            appendLine()
            appendLine("Highlights:")
            highlights.forEach { bullet -> appendLine("- $bullet") }
        }

        val todoItems = digest.todoItems()
        if (todoItems.isNotEmpty()) {
            appendLine()
            appendLine("Action Items:")
            todoItems.forEach { todo -> appendLine("- [ ] $todo") }
        }
    }.trimEnd()

    fun resolveAudioMimeType(fileNameOrPath: String): String {
        val fileName = fileNameOrPath.substringAfterLast('/').substringAfterLast('\\')
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex < 0 || dotIndex == fileName.lastIndex) return "audio/*"
        val ext = fileName.substring(dotIndex + 1).lowercase(Locale.US)
        return when (ext) {
            "wav" -> "audio/wav"
            "m4a", "mp4" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "aac" -> "audio/aac"
            "3gp", "3gpp" -> "audio/3gpp"
            "flac" -> "audio/flac"
            "webm" -> "audio/webm"
            "amr" -> "audio/amr"
            else -> "audio/*"
        }
    }

    fun shareText(
        context: Context,
        subject: String,
        text: String,
        chooserTitle: String = "Share summary"
    ): Boolean {
        if (text.isBlank()) return false
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            val trimmedSubject = subject.trim()
            if (trimmedSubject.isNotEmpty()) {
                putExtra(Intent.EXTRA_SUBJECT, trimmedSubject)
            }
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooserIntent = Intent.createChooser(sendIntent, chooserTitle).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(chooserIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun shareAudioFile(
        context: Context,
        audioFilePath: String,
        title: String? = null,
        chooserTitle: String = "Share audio recording"
    ): Boolean {
        val file = File(audioFilePath)
        if (!file.exists() || !file.isFile) return false

        val contentUri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}$FILE_PROVIDER_AUTHORITY_SUFFIX",
                file
            )
        }.getOrNull() ?: return false

        val mimeType = resolveAudioMimeType(file.name)
        val subject = title?.trim()?.takeIf { it.isNotEmpty() } ?: file.nameWithoutExtension

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, subject)
            clipData = ClipData.newRawUri(subject, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooserIntent = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(chooserIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
