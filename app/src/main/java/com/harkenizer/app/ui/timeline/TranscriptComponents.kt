package com.harkenizer.app.ui.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harkenizer.app.audio.PlaybackState
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.ui.OmiViewModel
import com.harkenizer.app.ui.theme.AmberAccent
import com.harkenizer.app.voice.VoiceAudioUtils
import com.harkenizer.app.voice.VoiceProfile
import java.io.File
import java.util.Locale

fun formatMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%d:%02d".format(mins, secs)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScriptTranscriptView(
    transcript: String,
    knownProfileNames: Set<String>,
    hasAudio: Boolean,
    onAssignSpeaker: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val lines = remember(transcript) {
        transcript.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    val speakerPalette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        AmberAccent,
        MaterialTheme.colorScheme.error
    )

    val speakerIndexMap = remember(lines) {
        val map = LinkedHashMap<String, Int>()
        lines.forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx in 1..32) {
                val label = line.substring(0, colonIdx).trim()
                if (label.isNotEmpty() && !map.containsKey(label)) {
                    map[label] = map.size
                }
            }
        }
        map
    }

    val unrecognizedSpeakers = remember(speakerIndexMap, knownProfileNames) {
        speakerIndexMap.keys.filter { label ->
            VoiceAudioUtils.isUnrecognizedSpeakerLabel(label, knownProfileNames)
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Quick clickable shortcuts at top of transcript for any unrecognized speakers
        if (unrecognizedSpeakers.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                unrecognizedSpeakers.forEach { label ->
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onAssignSpeaker(label) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Rounded.PersonAdd,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (hasAudio) "Identify $label" else "Name $label",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
        }

        lines.forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx in 1..32) {
                val speaker = line.substring(0, colonIdx).trim()
                val speech = line.substring(colonIdx + 1).trim()
                val colorIdx = (speakerIndexMap[speaker] ?: 0) % speakerPalette.size
                val speakerColor = speakerPalette[colorIdx]
                val isUnrecognized = VoiceAudioUtils.isUnrecognizedSpeakerLabel(speaker, knownProfileNames)

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = if (isUnrecognized) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onAssignSpeaker(speaker) }
                                .padding(end = 4.dp)
                        } else {
                            Modifier
                        }
                    ) {
                        Text(
                            text = speaker.uppercase(Locale.getDefault()),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = speakerColor
                        )
                        if (isUnrecognized) {
                            Surface(
                                color = speakerColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "+ Assign voice",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = speakerColor,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = speech,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssignSpeakerVoiceDialog(
    item: TranscriptEntity,
    speakerLabel: String,
    existingProfiles: List<VoiceProfile>,
    playbackState: PlaybackState,
    onPlayClip: (startSec: Double, endSec: Double) -> Unit,
    onStopClip: () -> Unit,
    onConfirm: (
        newProfileName: String,
        existingProfileId: String?,
        updateExistingSample: Boolean,
        startSec: Double,
        endSec: Double
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val audioFile = remember(item.audioFilePath) {
        item.audioFilePath?.let { File(it) }?.takeIf { it.exists() }
    }
    val totalDurationSec = remember(audioFile, item.durationSeconds) {
        val measured = audioFile?.let { VoiceAudioUtils.getAudioDurationSeconds(it) } ?: 0.0
        val fallback = item.durationSeconds.toDouble().coerceAtLeast(1.0)
        (if (measured > 0.5) measured else fallback).toFloat().coerceAtLeast(1f)
    }

    val detectedSeg = remember(item.speakerSegmentsJson, speakerLabel) {
        item.speakerSegments().firstOrNull { it.label.equals(speakerLabel, ignoreCase = true) }
    }

    val initialStart = remember(detectedSeg, totalDurationSec) {
        (detectedSeg?.startSec?.toFloat() ?: 0f).coerceIn(0f, (totalDurationSec - 1f).coerceAtLeast(0f))
    }
    val initialEnd = remember(detectedSeg, initialStart, totalDurationSec) {
        val rawEnd = detectedSeg?.endSec?.toFloat() ?: (initialStart + 8f)
        rawEnd.coerceIn((initialStart + 1f).coerceAtMost(totalDurationSec), totalDurationSec)
    }

    var clipRange by remember(item.id, speakerLabel) { mutableStateOf(initialStart..initialEnd) }
    var useExisting by remember(existingProfiles) { mutableStateOf(false) }
    var newName by remember(speakerLabel) { mutableStateOf("") }
    var selectedProfileId by remember(existingProfiles) { mutableStateOf(existingProfiles.firstOrNull()?.id) }
    var updateExistingSample by remember { mutableStateOf(false) }

    val isPreviewPlaying = playbackState.activeId == OmiViewModel.CLIP_PREVIEW_PLAYBACK_ID && playbackState.isPlaying

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "Identify \"$speakerLabel\"",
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
                if (audioFile != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (detectedSeg != null) "Auto-found voice clip" else "Voice sample clip",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${formatMs((clipRange.start * 1000).toInt())} – ${formatMs((clipRange.endInclusive * 1000).toInt())} (saved to voice profile)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    if (isPreviewPlaying) onStopClip()
                                    else onPlayClip(clipRange.start.toDouble(), clipRange.endInclusive.toDouble())
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPreviewPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (isPreviewPlaying) "Stop" else "Hear clip")
                            }
                        }
                        if (totalDurationSec > 2f) {
                            RangeSlider(
                                value = clipRange,
                                onValueChange = { range ->
                                    val start = range.start.coerceIn(0f, (totalDurationSec - 1f).coerceAtLeast(0f))
                                    val end = range.endInclusive.coerceIn(
                                        (start + 1f).coerceAtMost(totalDurationSec),
                                        (start + 10f).coerceAtMost(totalDurationSec)
                                    )
                                    clipRange = start..end
                                },
                                valueRange = 0f..totalDurationSec
                            )
                        }
                    }
                } else {
                    Text(
                        text = "No audio file attached to this entry — assigning a name will still update this transcript.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (existingProfiles.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !useExisting,
                            onClick = { useExisting = false },
                            label = { Text("New Voice Profile") }
                        )
                        FilterChip(
                            selected = useExisting,
                            onClick = { useExisting = true },
                            label = { Text("Existing Profile") }
                        )
                    }
                }

                if (!useExisting) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Person's Name") },
                        placeholder = { Text("e.g. Sarah, Mike, Dad") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Harkenizer will save this clip as their voice profile so future recordings automatically recognize them, and immediately replace \"$speakerLabel\" in this transcript.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        existingProfiles.forEach { profile ->
                            FilterChip(
                                selected = selectedProfileId == profile.id,
                                onClick = { selectedProfileId = profile.id },
                                label = { Text(profile.name) }
                            )
                        }
                    }
                    if (audioFile != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Also update their saved voice sample with this clip",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Switch(
                                checked = updateExistingSample,
                                onCheckedChange = { updateExistingSample = it }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val canConfirm = if (!useExisting) newName.trim().isNotEmpty() else selectedProfileId != null
            Button(
                onClick = {
                    onConfirm(
                        newName,
                        if (useExisting) selectedProfileId else null,
                        updateExistingSample,
                        clipRange.start.toDouble(),
                        clipRange.endInclusive.toDouble()
                    )
                },
                enabled = canConfirm
            ) {
                Text(if (!useExisting) "Save Voice Profile" else "Assign Voice")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
