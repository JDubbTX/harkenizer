package com.harkenizer.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harkenizer.app.ble.OmiStorageProtocolType
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.PendantRecordingDownloadState
import com.harkenizer.app.ble.PendantStorageOverview
import com.harkenizer.app.ble.PendantStoredRecording
import com.harkenizer.app.ble.PendantSyncSchedule
import com.harkenizer.app.data.formatDurationShort
import com.harkenizer.app.data.formatHumanBytes
import com.harkenizer.app.ui.theme.AmberAccent
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PendantStorageCard(
    overview: PendantStorageOverview,
    captureMode: PendantCaptureMode,
    syncSchedule: PendantSyncSchedule,
    onRefresh: () -> Unit,
    onSyncAll: () -> Unit,
    onDownloadSingle: (String) -> Unit,
    onCancelSync: () -> Unit,
    onDeleteSingle: (String) -> Unit,
    onClearAll: () -> Unit
) {
    var showClearAllDialog by remember { mutableStateOf(false) }
    var deletingRecording by remember { mutableStateOf<PendantStoredRecording?>(null) }

    val dateTimeFmt = remember { SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()) }
    val timeOnlyFmt = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (captureMode == PendantCaptureMode.STORE_AND_SYNC) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(20.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SdStorage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Pendant Storage",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val modeText = if (captureMode == PendantCaptureMode.STORE_AND_SYNC) {
                            "Store & Sync • Auto-sync: ${syncSchedule.shortLabel}"
                        } else {
                            "Out-of-range recovery"
                        }
                        Text(
                            text = modeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !overview.isScanningStorage && !overview.isSyncing
                ) {
                    if (overview.isScanningStorage) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh pendant storage"
                        )
                    }
                }
            }

            if (!overview.supported) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "This pendant firmware does not expose the Omi Offline Storage service (DevKit 1 lacks onboard storage).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                return@Column
            }

            // Technical badges: Firmware, Protocol, RTC clock status
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                overview.firmwareRevision?.takeIf { it.isNotBlank() }?.let { fw ->
                    MetadataChip(text = "FW $fw", tint = MaterialTheme.colorScheme.primary)
                }
                if (overview.protocol != OmiStorageProtocolType.UNKNOWN) {
                    MetadataChip(text = overview.protocol.label, tint = MaterialTheme.colorScheme.secondary)
                }
                MetadataChip(
                    text = if (overview.rtcValid) "Clock synced" else "Clock unsynced",
                    tint = if (overview.rtcValid) MaterialTheme.colorScheme.tertiary else AmberAccent
                )
                if (overview.droppedPackets > 0L) {
                    MetadataChip(
                        text = "${numFmt.format(overview.droppedPackets)} dropped",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            // Storage Usage Bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val capacityText = if (overview.capacityBytes != null && overview.capacityBytes > 0L) {
                            "${formatHumanBytes(overview.totalUsedBytes)} used of ${formatHumanBytes(overview.capacityBytes)}"
                        } else {
                            "${formatHumanBytes(overview.totalUsedBytes)} stored"
                        }
                        Text(
                            text = capacityText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        overview.freeBytes?.let { free ->
                            Text(
                                text = "${formatHumanBytes(free)} free",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (overview.capacityBytes != null && overview.capacityBytes > 0L) {
                        val fill = (overview.totalUsedBytes.toFloat() / overview.capacityBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fill },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (fill > 0.85f) AmberAccent else MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface
                        )
                    }

                    val metaParts = buildList {
                        if (overview.unreadPacketCount > 0L) {
                            add("${numFmt.format(overview.unreadPacketCount)} packets")
                        }
                        add(
                            if (overview.lastSyncMs > 0L) {
                                "Last synced ${formatRelativeTime(overview.lastSyncMs)}"
                            } else {
                                "Not synced yet"
                            }
                        )
                    }
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Overall Sync Progress Banner
            if (overview.isSyncing) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Sync,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = overview.activeSyncStage ?: "Syncing...",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${(overview.overallProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        LinearProgressIndicator(
                            progress = { overview.overallProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val telemetry = buildList {
                                if (overview.transferBytesPerSec > 0f) {
                                    add("%.1f KB/s".format(overview.transferBytesPerSec / 1024f))
                                }
                                if (overview.etaSeconds > 0) {
                                    add("~${formatDurationShort(overview.etaSeconds)} left")
                                }
                            }.joinToString(" • ")
                            Text(
                                text = telemetry.ifBlank { "100% local on-device processing" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = onCancelSync) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel")
                            }
                        }
                    }
                }
            }

            // Error or Last Sync Summary
            overview.errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (!overview.isSyncing && !overview.lastSyncSummary.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = overview.lastSyncSummary,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            // Individual Stored Recordings List
            if (overview.recordings.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.BatterySaver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "No recordings waiting on pendant",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = if (captureMode == PendantCaptureMode.STORE_AND_SYNC) {
                                "New audio is saved directly on your Omi pendant to conserve phone battery. Tap Refresh anytime to inspect stored recordings."
                            } else {
                                "Any audio captured while out of Bluetooth range will automatically appear here for recovery."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                // Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSyncAll,
                        enabled = !overview.isSyncing,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Sync All Locally (${overview.recordings.size})",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { showClearAllDialog = true },
                        enabled = !overview.isSyncing
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Clear pendant storage",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Stored Recordings (${overview.recordings.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    overview.recordings.forEach { rec ->
                        StoredRecordingRow(
                            rec = rec,
                            isSyncBusy = overview.isSyncing,
                            dateTimeFmt = dateTimeFmt,
                            timeOnlyFmt = timeOnlyFmt,
                            numFmt = numFmt,
                            onDownload = { onDownloadSingle(rec.id) },
                            onDelete = { deletingRecording = rec }
                        )
                    }
                }
            }
        }
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("Clear Pendant Storage?") },
            text = {
                Text(
                    "Permanently erase all ${overview.recordings.size} recording(s) (${formatHumanBytes(overview.totalUsedBytes)}) stored on your Omi pendant? Unsynced audio cannot be recovered."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllDialog = false
                        onClearAll()
                    }
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    deletingRecording?.let { rec ->
        AlertDialog(
            onDismissRequest = { deletingRecording = null },
            title = { Text("Delete from Pendant?") },
            text = {
                Text(
                    "Permanently delete \"${rec.displayName}\" (${formatHumanBytes(rec.sizeBytes)}) from your Omi pendant storage?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingRecording = null
                        onDeleteSingle(rec.id)
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingRecording = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoredRecordingRow(
    rec: PendantStoredRecording,
    isSyncBusy: Boolean,
    dateTimeFmt: SimpleDateFormat,
    timeOnlyFmt: SimpleDateFormat,
    numFmt: NumberFormat,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val (statusText, statusColor) = when (rec.state) {
        PendantRecordingDownloadState.IDLE -> "On Pendant" to MaterialTheme.colorScheme.onSurfaceVariant
        PendantRecordingDownloadState.QUEUED -> "Queued" to MaterialTheme.colorScheme.secondary
        PendantRecordingDownloadState.DOWNLOADING -> "Downloading ${(rec.progress * 100).toInt()}%" to MaterialTheme.colorScheme.primary
        PendantRecordingDownloadState.TRANSCRIBING -> "Transcribing..." to MaterialTheme.colorScheme.secondary
        PendantRecordingDownloadState.SYNCED -> "Synced" to MaterialTheme.colorScheme.tertiary
        PendantRecordingDownloadState.ERROR -> "Error" to MaterialTheme.colorScheme.error
    }

    val dateLabel = when {
        rec.timestampMs != null && rec.endTimestampMs != null && rec.endTimestampMs - rec.timestampMs >= 60_000L ->
            "${dateTimeFmt.format(Date(rec.timestampMs))} – ${timeOnlyFmt.format(Date(rec.endTimestampMs))}"
        rec.timestampMs != null -> dateTimeFmt.format(Date(rec.timestampMs))
        else -> "Date unavailable (clock unsynced)"
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = rec.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.AccessTime,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                MetadataChip(text = statusText, tint = statusColor)
            }

            // Rich Metadata Chips: File Size, Estimated Length, Codec, Packet Count, Offset
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MetadataChip(
                    text = formatHumanBytes(rec.sizeBytes),
                    tint = MaterialTheme.colorScheme.primary
                )
                if (rec.estimatedDurationSeconds > 0) {
                    MetadataChip(
                        text = "~${formatDurationShort(rec.estimatedDurationSeconds)}",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
                MetadataChip(
                    text = rec.codec.label,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rec.packetCount > 0) {
                    MetadataChip(
                        text = "${numFmt.format(rec.packetCount)} pkts",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (rec.offsetBytes > 0L) {
                    MetadataChip(
                        text = "Resume @ ${formatHumanBytes(rec.offsetBytes)}",
                        tint = AmberAccent
                    )
                }
                if (rec.droppedPackets > 0L) {
                    MetadataChip(
                        text = "${numFmt.format(rec.droppedPackets)} dropped",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            // Per-recording progress meter while downloading or transcribing
            if (rec.state == PendantRecordingDownloadState.DOWNLOADING ||
                rec.state == PendantRecordingDownloadState.TRANSCRIBING
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (rec.state == PendantRecordingDownloadState.TRANSCRIBING) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Transcribing locally on phone...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { rec.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        val speedPart = if (rec.transferBytesPerSec > 0f) {
                            " • %.1f KB/s".format(rec.transferBytesPerSec / 1024f)
                        } else ""
                        Text(
                            text = "${formatHumanBytes(rec.bytesDownloaded)} / ${formatHumanBytes(rec.sizeBytes)} (${(rec.progress * 100).toInt()}%)$speedPart",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            rec.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Row Action Buttons
            if (rec.state != PendantRecordingDownloadState.DOWNLOADING &&
                rec.state != PendantRecordingDownloadState.TRANSCRIBING &&
                rec.state != PendantRecordingDownloadState.SYNCED
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (rec.protocol != OmiStorageProtocolType.RING_BUFFER) {
                        IconButton(
                            onClick = onDelete,
                            enabled = !isSyncBusy
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete recording from pendant",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = onDownload,
                        enabled = !isSyncBusy
                    ) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Download")
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataChip(
    text: String,
    tint: Color
) {
    Surface(
        color = tint.copy(alpha = 0.13f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

private fun formatRelativeTime(timestampMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86_400L}d ago"
    }
}
