package com.harkenizer.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harkenizer.app.audio.PlaybackState
import com.harkenizer.app.data.AutoSummarySchedule
import com.harkenizer.app.data.DefaultCategories
import com.harkenizer.app.data.HighAccuracySttModel
import com.harkenizer.app.data.SummaryStatus
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import com.harkenizer.app.gemini.NanoStatus
import com.harkenizer.app.integrations.ShareHelper
import com.harkenizer.app.stt.OfflineModelStatus
import com.harkenizer.app.ui.theme.AmberAccent
import com.harkenizer.app.ui.timeline.AssignSpeakerVoiceDialog
import com.harkenizer.app.ui.timeline.ScriptTranscriptView
import com.harkenizer.app.ui.timeline.formatMs
import com.harkenizer.app.voice.VoiceProfile
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TimelineScreen(
    viewModel: OmiViewModel,
    onOpenUsageDialog: () -> Unit
) {
    val allTranscripts by viewModel.transcripts.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sourceFilter by viewModel.sourceFilter.collectAsStateWithLifecycle()
    val starredOnly by viewModel.starredOnlyFilter.collectAsStateWithLifecycle()
    val categoryFilter by viewModel.categoryFilter.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val importStatus by viewModel.importStatus.collectAsStateWithLifecycle()
    val voiceProfiles by viewModel.voiceProfiles.collectAsStateWithLifecycle()
    val focusedRecordingId by viewModel.focusedRecordingId.collectAsStateWithLifecycle()
    val queuedSummaryCount by viewModel.queuedSummaryCount.collectAsStateWithLifecycle()
    val nanoSpeechStatus by viewModel.nanoSpeechStatus.collectAsStateWithLifecycle()
    val highAccuracyStatuses by viewModel.highAccuracySttStatuses.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var highlightedRecordingId by remember { mutableStateOf<Long?>(null) }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importAudioUris(uris)
        }
    }

    var editingItem by remember { mutableStateOf<TranscriptEntity?>(null) }
    var deletingItem by remember { mutableStateOf<TranscriptEntity?>(null) }
    var assigningSpeaker by remember { mutableStateOf<Pair<TranscriptEntity, String>?>(null) }
    var retranscribingItem by remember { mutableStateOf<TranscriptEntity?>(null) }

    val availableCategories = remember(allTranscripts) {
        allTranscripts
            .map { it.category }
            .filter { it.isNotBlank() && it != "Uncategorized" }
            .distinct()
            .sorted()
    }

    val transcripts = remember(allTranscripts, sourceFilter, starredOnly, categoryFilter) {
        allTranscripts.filter { item ->
            val matchSource = sourceFilter == null || item.source == sourceFilter
            val matchStar = !starredOnly || item.isStarred
            val matchCat = categoryFilter == null || item.category == categoryFilter
            matchSource && matchStar && matchCat
        }
    }

    LaunchedEffect(focusedRecordingId, transcripts) {
        val targetId = focusedRecordingId ?: return@LaunchedEffect
        val idx = transcripts.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
            highlightedRecordingId = targetId
            viewModel.clearFocusedRecording()
            delay(2500L)
            if (highlightedRecordingId == targetId) {
                highlightedRecordingId = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recordings",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.FileUpload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Import", style = MaterialTheme.typography.labelLarge)
                    }
                    CornerUsagePieBadge(usage = usage, onClick = onOpenUsageDialog)
                }
            }

            // Live Import Status Banner
            when (val status = importStatus) {
                is AudioImportStatus.Importing -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                is AudioImportStatus.Success -> {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Imported ${status.count} recording(s)! Summarizing with Gemini...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                            IconButton(
                                onClick = { viewModel.dismissImportStatus() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                is AudioImportStatus.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = status.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            IconButton(
                                onClick = { viewModel.dismissImportStatus() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                AudioImportStatus.Idle -> Unit
            }

            if (queuedSummaryCount > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            val schedDesc = if (settings.autoSummarySchedule == AutoSummarySchedule.MANUAL_ONLY) {
                                "$queuedSummaryCount saved locally (Manual mode)"
                            } else {
                                "$queuedSummaryCount queued (${settings.autoSummarySchedule.label.lowercase()})"
                            }
                            Text(
                                text = schedDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { viewModel.runSummaryBatchNow() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text("Summarize Now", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { viewModel.updateSearchQuery(it) },
                placeholder = {
                    Text(
                        text = "Search recordings, #tags...",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Primary filters: All, Starred, Source, and dynamic Categories
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = !starredOnly && sourceFilter == null && categoryFilter == null,
                        onClick = {
                            viewModel.setStarredOnlyFilter(false)
                            viewModel.setSourceFilter(null)
                            viewModel.setCategoryFilter(null)
                        },
                        label = { Text("All (${allTranscripts.size})") }
                    )
                }
                item {
                    val starCount = allTranscripts.count { it.isStarred }
                    FilterChip(
                        selected = starredOnly,
                        onClick = { viewModel.setStarredOnlyFilter(!starredOnly) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = AmberAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("Starred ($starCount)") }
                    )
                }
                item {
                    FilterChip(
                        selected = sourceFilter == TranscriptSource.PHONE_MIC,
                        onClick = {
                            viewModel.setSourceFilter(
                                if (sourceFilter == TranscriptSource.PHONE_MIC) null else TranscriptSource.PHONE_MIC
                            )
                        },
                        label = { Text("Phone Mic") }
                    )
                }
                item {
                    FilterChip(
                        selected = sourceFilter == TranscriptSource.PENDANT,
                        onClick = {
                            viewModel.setSourceFilter(
                                if (sourceFilter == TranscriptSource.PENDANT) null else TranscriptSource.PENDANT
                            )
                        },
                        label = { Text("Pendant") }
                    )
                }
                item {
                    FilterChip(
                        selected = sourceFilter == TranscriptSource.GEMINI_LIVE,
                        onClick = {
                            viewModel.setSourceFilter(
                                if (sourceFilter == TranscriptSource.GEMINI_LIVE) null else TranscriptSource.GEMINI_LIVE
                            )
                        },
                        label = { Text("Gemini Live") }
                    )
                }
                item {
                    FilterChip(
                        selected = sourceFilter == TranscriptSource.IMPORTED,
                        onClick = {
                            viewModel.setSourceFilter(
                                if (sourceFilter == TranscriptSource.IMPORTED) null else TranscriptSource.IMPORTED
                            )
                        },
                        label = { Text("Imported") }
                    )
                }
                items(availableCategories) { cat ->
                    FilterChip(
                        selected = categoryFilter == cat,
                        onClick = {
                            viewModel.setCategoryFilter(if (categoryFilter == cat) null else cat)
                        },
                        label = { Text(cat) }
                    )
                }
            }
        }

        if (transcripts.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f),
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (allTranscripts.isEmpty()) "No recordings yet" else "No matching recordings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "As your Omi pendant captures speech\u2014or when you tap Import (or Share \u2192 Audio \u2192 Harkenizer from the Pixel Recorder app)\u2014your recordings, transcripts, and Gemini summaries will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(transcripts, key = { it.id }) { item ->
                    TranscriptSummaryCard(
                        item = item,
                        playbackState = playbackState,
                        voiceProfiles = voiceProfiles,
                        autoDeleteEnabled = settings.autoDeleteLowSubstance,
                        retentionDays = settings.lowSubstanceRetentionDays,
                        autoSummarySchedule = settings.autoSummarySchedule,
                        isHighlighted = (item.id == highlightedRecordingId),
                        onPlayPause = { path -> viewModel.togglePlayRecording(item.id, path) },
                        onSeek = { posMs -> viewModel.seekRecording(item.id, posMs) },
                        onToggleStar = { viewModel.toggleStar(item.id, item.isStarred) },
                        onEditOrganization = { editingItem = item },
                        onRetry = { viewModel.retrySummary(item.id) },
                        onOpenRetranscribe = { retranscribingItem = item },
                        onRequestDelete = { deletingItem = item },
                        onTagClick = { tag -> viewModel.updateSearchQuery(tag) },
                        onAssignSpeaker = { speakerLabel -> assigningSpeaker = item to speakerLabel },
                        onShareSummary = {
                            val formattedTime = SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault())
                                .format(Date(item.timestampMs))
                            val shareBody = ShareHelper.formatTranscriptSummaryForShare(item, formattedTime)
                            val ok = ShareHelper.shareText(
                                context = context,
                                subject = item.title?.trim()?.takeIf { it.isNotEmpty() } ?: "Recording Summary",
                                text = shareBody
                            )
                            if (!ok) {
                                Toast.makeText(context, "Unable to share summary", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onShareAudio = { path ->
                            val ok = ShareHelper.shareAudioFile(
                                context = context,
                                audioFilePath = path,
                                title = item.title
                            )
                            if (!ok) {
                                Toast.makeText(context, "Unable to share audio recording", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onCopy = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clipText = buildString {
                                item.title?.let { appendLine(it) }
                                appendLine("Category: ${item.category}")
                                val tags = item.tags()
                                if (tags.isNotEmpty()) appendLine("Tags: ${tags.joinToString(" ") { "#$it" }}")
                                item.summary?.let { appendLine(); appendLine(it) }
                                appendLine()
                                appendLine("Transcript:")
                                append(item.transcript)
                            }
                            cm.setPrimaryClip(ClipData.newPlainText("Harkenizer Recording", clipText))
                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }

    // Manual Category & Tag Editor Dialog
    editingItem?.let { item ->
        OrganizeRecordingDialog(
            item = item,
            onSave = { newCategory, newTags, isLowSubstance ->
                viewModel.updateOrganization(item.id, newCategory, newTags, isLowSubstance)
                editingItem = null
            },
            onDismiss = { editingItem = null }
        )
    }

    // Assign Unrecognized Speaker to a Voice Profile Dialog
    assigningSpeaker?.let { (item, speakerLabel) ->
        AssignSpeakerVoiceDialog(
            item = item,
            speakerLabel = speakerLabel,
            existingProfiles = voiceProfiles,
            playbackState = playbackState,
            onPlayClip = { startSec, endSec ->
                val path = item.audioFilePath
                if (!path.isNullOrBlank()) {
                    viewModel.playClipPreviewFromRecording(
                        sourceFilePath = path,
                        startSec = startSec,
                        endSec = endSec,
                        onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
                    )
                }
            },
            onStopClip = { viewModel.stopPlayback() },
            onConfirm = { newName, existingProfileId, updateSample, startSec, endSec ->
                viewModel.stopPlayback()
                viewModel.assignSpeakerFromRecording(
                    transcriptId = item.id,
                    oldSpeakerLabel = speakerLabel,
                    newProfileName = newName,
                    existingProfileId = existingProfileId,
                    updateExistingSample = updateSample,
                    startSec = startSec,
                    endSec = endSec
                ) { res ->
                    res.onSuccess { msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        assigningSpeaker = null
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "Failed assigning voice", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onDismiss = {
                viewModel.stopPlayback()
                assigningSpeaker = null
            }
        )
    }

    // Re-transcribe Recording Dialog (Gemini Cloud API vs High-Accuracy Local vs Gemini Nano)
    retranscribingItem?.let { item ->
        val hasApiKey = settings.geminiApiKey.isNotBlank()
        val isNanoSpeechSupported = nanoSpeechStatus !is NanoStatus.Unavailable
        val activeHdModel = settings.highAccuracySttModel
            .takeIf { it != HighAccuracySttModel.NONE && highAccuracyStatuses[it] is OfflineModelStatus.Ready }
            ?: listOf(
                HighAccuracySttModel.PARAKEET_TDT_V2,
                HighAccuracySttModel.WHISPER_SMALL_EN,
                HighAccuracySttModel.WHISPER_BASE_EN
            ).firstOrNull { highAccuracyStatuses[it] is OfflineModelStatus.Ready }
        AlertDialog(
            onDismissRequest = { retranscribingItem = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Re-transcribe Recording",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Choose how to re-transcribe and re-summarize the saved audio for this conversation:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            viewModel.retranscribeWithLocalHighAccuracy(item.id)
                            retranscribingItem = null
                        },
                        enabled = activeHdModel != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (activeHdModel != null) {
                                "${activeHdModel.shortLabel} (Free On-Device HD)"
                            } else {
                                "Parakeet / Whisper HD (Download in Settings)"
                            }
                        )
                    }
                    Text(
                        text = if (activeHdModel != null) {
                            "100% free & offline high-accuracy transcription via ${activeHdModel.label}, then summarizes with your active processing mode."
                        } else {
                            "Download NVIDIA Parakeet 0.6B or OpenAI Whisper in Settings → On-Device Speech Model for free offline HD transcription."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val hasGroqKey = settings.groqApiKey.isNotBlank()
                    OutlinedButton(
                        onClick = {
                            viewModel.retranscribeWithGroq(item.id)
                            retranscribingItem = null
                        },
                        enabled = hasGroqKey,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (hasGroqKey) {
                                "Groq Whisper Turbo (Free Cloud)"
                            } else {
                                "Groq Whisper Turbo (Add Free Key)"
                            }
                        )
                    }
                    Text(
                        text = if (hasGroqKey) {
                            "Blazing-fast free Whisper Large-v3 Turbo via Groq, then summarizes with your active mode."
                        } else {
                            "Add a free Groq API key in Settings → On-Device Speech Model."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedButton(
                        onClick = {
                            viewModel.retranscribeWithCloudApi(item.id)
                            retranscribingItem = null
                        },
                        enabled = hasApiKey,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Gemini API (Cloud Audio + Voice ID)")
                    }
                    Text(
                        text = if (hasApiKey) {
                            "Highest accuracy in noise & multi-speaker rooms; matches enrolled Voice Profiles (uses cloud API tokens)."
                        } else {
                            "Requires a Gemini API key in Settings."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedButton(
                        onClick = {
                            viewModel.retranscribeWithNano(item.id)
                            retranscribingItem = null
                        },
                        enabled = isNanoSpeechSupported,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Gemini Nano (Free On-Device)")
                    }
                    Text(
                        text = when (val st = nanoSpeechStatus) {
                            NanoStatus.Available -> "100% free & offline via AICore speech recognition + Nano summary."
                            NanoStatus.Downloadable -> "100% free & offline (downloads on-device speech model on first use)."
                            is NanoStatus.Downloading -> "Downloading on-device speech model..."
                            NanoStatus.Checking -> "Checking device Gemini Nano speech support..."
                            is NanoStatus.Unavailable -> st.reason
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { retranscribingItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Delete Confirmation Dialog
    deletingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deletingItem = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Delete Recording?") },
            text = {
                val starWarn = if (item.isStarred) " This recording is starred as a favorite." else ""
                Text("This will permanently delete the audio recording, transcript, and Gemini summary.$starWarn")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteTranscript(item.id)
                        deletingItem = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptSummaryCard(
    item: TranscriptEntity,
    playbackState: PlaybackState,
    voiceProfiles: List<VoiceProfile>,
    autoDeleteEnabled: Boolean,
    retentionDays: Int,
    autoSummarySchedule: AutoSummarySchedule,
    isHighlighted: Boolean = false,
    onPlayPause: (String) -> Unit,
    onSeek: (Int) -> Unit,
    onToggleStar: () -> Unit,
    onEditOrganization: () -> Unit,
    onRetry: () -> Unit,
    onOpenRetranscribe: () -> Unit,
    onRequestDelete: () -> Unit,
    onTagClick: (String) -> Unit,
    onAssignSpeaker: (String) -> Unit,
    onShareSummary: () -> Unit,
    onShareAudio: (String) -> Unit,
    onCopy: () -> Unit
) {
    var showRawTranscript by remember { mutableStateOf(item.summary.isNullOrBlank()) }
    val timeStr = remember(item.timestampMs) {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(item.timestampMs))
    }
    val keyPoints = remember(item.keyPointsJson) { item.keyPoints() }
    val actionItems = remember(item.actionItemsJson) { item.actionItems() }
    val tags = remember(item.tagsJson) { item.tags() }
    val hasPlayableAudio = remember(item.audioFilePath) {
        !item.audioFilePath.isNullOrBlank() && File(item.audioFilePath).exists()
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        border = if (isHighlighted) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Top Meta + Action Icons (Star, Edit Category/Tags, Copy, Share, Delete)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val isPhoneMic = item.source == TranscriptSource.PHONE_MIC
                    val isLive = item.source == TranscriptSource.GEMINI_LIVE
                    val isImported = item.source == TranscriptSource.IMPORTED
                    val badgeColor = when {
                        isLive -> MaterialTheme.colorScheme.secondary
                        isImported -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        color = badgeColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when {
                                isPhoneMic -> Icon(
                                    Icons.Rounded.Mic,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                isLive -> Icon(
                                    Icons.Rounded.RecordVoiceOver,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                isImported -> Icon(
                                    Icons.Rounded.AudioFile,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = when {
                                    isPhoneMic -> "Phone Mic"
                                    isLive -> "Gemini Live"
                                    isImported -> "Imported"
                                    else -> "Pendant"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Text(
                        text = if (item.durationSeconds > 0) "$timeStr \u2022 ${item.durationSeconds}s" else timeStr,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleStar, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (item.isStarred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = if (item.isStarred) "Unstar favorite" else "Star favorite",
                            tint = if (item.isStarred) AmberAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(onClick = onEditOrganization, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Label,
                            contentDescription = "Edit category & tags",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCopy, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "Copy",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onShareSummary, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = "Share summary",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onRequestDelete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            // Category & Custom Tags Row (tap category or "+ Tag" to edit manually)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onEditOrganization() }
                ) {
                    Text(
                        text = item.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                tags.forEach { tag ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onTagClick(tag) }
                    ) {
                        Text(
                            text = "#$tag",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onEditOrganization() }
                ) {
                    Text(
                        text = "+ Tag",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                    )
                }
            }

            // Low-Substance Auto-Delete Notice (hidden if starred or auto-delete disabled)
            if (item.isLowSubstance && !item.isStarred && autoDeleteEnabled) {
                val ageDays = ((System.currentTimeMillis() - item.timestampMs) / 86_400_000L).toInt().coerceAtLeast(0)
                val daysLeft = (retentionDays - ageDays).coerceAtLeast(1)
                Surface(
                    color = AmberAccent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleStar() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = AmberAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Low substance \u2022 auto-deletes in ${daysLeft}d (tap \u2605 to keep)",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberAccent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Built-in Audio Recording Player
            if (hasPlayableAudio && item.audioFilePath != null) {
                val isThisActive = playbackState.activeId == item.id
                val isThisPlaying = isThisActive && playbackState.isPlaying
                val posMs = if (isThisActive) playbackState.positionMs else 0
                val durMs = if (isThisActive && playbackState.durationMs > 0) {
                    playbackState.durationMs
                } else {
                    (item.durationSeconds.coerceAtLeast(1)) * 1000
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { onPlayPause(item.audioFilePath) }
                    ) {
                        Icon(
                            imageVector = if (isThisPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isThisPlaying) "Pause recording" else "Play recording",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(7.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Slider(
                            value = posMs.toFloat().coerceIn(0f, durMs.toFloat()),
                            onValueChange = { if (isThisActive) onSeek(it.toInt()) },
                            valueRange = 0f..durMs.toFloat().coerceAtLeast(1f),
                            modifier = Modifier.height(26.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatMs(posMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatMs(durMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = { onShareAudio(item.audioFilePath) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share audio recording",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Title & Summary Status
            when (item.summaryStatus) {
                SummaryStatus.QUEUED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (autoSummarySchedule == AutoSummarySchedule.MANUAL_ONLY) {
                                    "Captured locally (Manual mode)"
                                } else {
                                    "Queued for ${autoSummarySchedule.label.lowercase()} summary"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        TextButton(onClick = onRetry) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Summarize")
                        }
                    }
                }
                SummaryStatus.PENDING, SummaryStatus.SUMMARIZING -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Summarizing & categorizing with Gemini...",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                SummaryStatus.RETRYING -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = item.errorMessage ?: "Retrying with Gemini...",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                SummaryStatus.DONE -> {
                    Text(
                        text = item.title ?: "Captured Note",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (!item.summary.isNullOrBlank()) {
                        Text(
                            text = item.summary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                SummaryStatus.NO_API_KEY, SummaryStatus.ERROR -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.errorMessage ?: "Summary unavailable",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.summaryStatus == SummaryStatus.NO_API_KEY) AmberAccent else MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetry) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Summarize")
                        }
                    }
                }
            }

            // Key Points
            if (keyPoints.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Key Points",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    keyPoints.forEach { pt ->
                        Text(
                            text = "\u2022 $pt",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Action Items
            if (actionItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Action Items",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.SemiBold
                    )
                    actionItems.forEach { task ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(15.dp)
                            )
                            Text(text = task, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

            // Expandable Raw Transcript + optional Re-identify voices shortcut
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showRawTranscript = !showRawTranscript },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (showRawTranscript) "Hide Full Transcript" else "Show Full Transcript",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (hasPlayableAudio &&
                        item.summaryStatus !in listOf(SummaryStatus.SUMMARIZING, SummaryStatus.RETRYING)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenRetranscribe() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = "Re-transcribe audio",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Re-transcribe",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    if (hasPlayableAudio && item.summaryStatus == SummaryStatus.DONE && voiceProfiles.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onRetry() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = "Re-identify voices",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Re-ID voices",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
                Icon(
                    imageVector = if (showRawTranscript) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = showRawTranscript) {
                ScriptTranscriptView(
                    transcript = item.transcript,
                    knownProfileNames = remember(voiceProfiles) { voiceProfiles.map { it.name }.toSet() },
                    hasAudio = hasPlayableAudio,
                    onAssignSpeaker = onAssignSpeaker,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(12.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrganizeRecordingDialog(
    item: TranscriptEntity,
    onSave: (category: String, tags: List<String>, isLowSubstance: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var categoryText by remember(item.id) { mutableStateOf(item.category) }
    var newTagInput by remember { mutableStateOf("") }
    val tags = remember(item.id) { mutableStateListOf<String>().apply { addAll(item.tags()) } }
    var lowSubstance by remember(item.id) { mutableStateOf(item.isLowSubstance) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "Category & Tags",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Category", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DefaultCategories.ALL.forEach { preset ->
                        FilterChip(
                            selected = categoryText.equals(preset, ignoreCase = true),
                            onClick = { categoryText = preset },
                            label = { Text(preset) }
                        )
                    }
                }
                OutlinedTextField(
                    value = categoryText,
                    onValueChange = { categoryText = it },
                    label = { Text("Or type custom category") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text("Tags", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                if (tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.forEach { tag ->
                            InputChip(
                                selected = true,
                                onClick = { tags.remove(tag) },
                                label = { Text("#$tag") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Remove tag",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newTagInput,
                        onValueChange = { newTagInput = it },
                        placeholder = { Text("Add a tag (e.g. project)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val clean = newTagInput.trim().removePrefix("#").lowercase()
                            if (clean.isNotEmpty() && !tags.contains(clean)) {
                                tags.add(clean)
                            }
                            newTagInput = ""
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Low-substance recording",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Eligible for auto-delete after retention period (unless starred).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = lowSubstance, onCheckedChange = { lowSubstance = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val pendingTag = newTagInput.trim().removePrefix("#").lowercase()
                    val finalTags = if (pendingTag.isNotEmpty() && !tags.contains(pendingTag)) {
                        tags + pendingTag
                    } else {
                        tags.toList()
                    }
                    onSave(categoryText, finalTags, lowSubstance)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
