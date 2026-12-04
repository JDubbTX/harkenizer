package com.harkenizer.app.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TodoItemEntity
import com.harkenizer.app.integrations.DeviceActionIntents
import com.harkenizer.app.integrations.ShareHelper

private enum class DigestFilter(val label: String) {
    ALL("All"),
    DAILY("Daily"),
    WEEKLY("Weekly")
}

@Composable
fun SummaryScreen(
    viewModel: OmiViewModel,
    onOpenRecording: (Long) -> Unit = {},
    onOpenUsageDialog: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val digests by viewModel.digests.collectAsStateWithLifecycle()
    val todoItems by viewModel.todoItems.collectAsStateWithLifecycle()
    val genState by viewModel.digestGenerationState.collectAsStateWithLifecycle()
    val directIntegrations by viewModel.directIntegrations.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val hasCloudTaskSync = (directIntegrations.m365.enabled && directIntegrations.m365.isSignedIn) ||
        (directIntegrations.google.enabled && directIntegrations.google.isSignedIn)

    var newTodoDraft by remember { mutableStateOf("") }
    var showCompletedTodos by remember { mutableStateOf(false) }
    var digestFilter by remember { mutableStateOf(DigestFilter.ALL) }

    val openTodos = remember(todoItems) { todoItems.filter { !it.isDone } }
    val completedTodos = remember(todoItems) { todoItems.filter { it.isDone } }
    val visibleDigests = remember(digests, digestFilter) {
        when (digestFilter) {
            DigestFilter.ALL -> digests
            DigestFilter.DAILY -> digests.filter { it.periodType == DigestPeriodType.DAILY }
            DigestFilter.WEEKLY -> digests.filter { it.periodType == DigestPeriodType.WEEKLY }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Summaries & TODOs",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Daily & weekly briefings plus action items",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CornerUsagePieBadge(usage = usage, onClick = onOpenUsageDialog)
            }
        }

        // Prominent TODO Checklist Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Checklist,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "To-Do List",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${openTodos.size} open",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        if (completedTodos.isNotEmpty()) {
                            TextButton(onClick = { viewModel.clearCompletedTodos() }) {
                                Text("Clear done")
                            }
                        }
                    }

                    // Quick add TODO row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = newTodoDraft,
                            onValueChange = { newTodoDraft = it },
                            placeholder = { Text("Add a new TO-DO item...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalIconButton(
                            onClick = {
                                if (newTodoDraft.isNotBlank()) {
                                    viewModel.addManualTodo(newTodoDraft)
                                    newTodoDraft = ""
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add TO-DO")
                        }
                    }

                    if (openTodos.isEmpty() && completedTodos.isEmpty()) {
                        Text(
                            text = "No TO-DO items yet. Generate a Daily or Weekly summary below, or add one manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            openTodos.forEach { item ->
                                TodoRow(
                                    item = item,
                                    showCloudSync = hasCloudTaskSync,
                                    onSyncCloud = {
                                        viewModel.syncTodoToCloud(item) { msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onOpenRecording = onOpenRecording,
                                    onToggle = { viewModel.toggleTodoDone(item) },
                                    onDelete = { viewModel.deleteTodo(item.id) }
                                )
                            }
                        }
                    }

                    if (completedTodos.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { showCompletedTodos = !showCompletedTodos }) {
                                Icon(
                                    imageVector = if (showCompletedTodos) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Completed (${completedTodos.size})")
                            }
                        }
                        if (showCompletedTodos) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                completedTodos.forEach { item ->
                                    TodoRow(
                                        item = item,
                                        onOpenRecording = onOpenRecording,
                                        onToggle = { viewModel.toggleTodoDone(item) },
                                        onDelete = { viewModel.deleteTodo(item.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Daily & Weekly Summary Controls Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Column {
                            Text(
                                text = "Generate Summaries",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Auto on first open: Daily ${if (settings.dailySummariesEnabled) "ON" else "OFF"} • Weekly ${if (settings.weeklySummariesEnabled) "ON" else "OFF"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    val isBusy = genState is DigestGenerationState.Generating
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.generateCurrentDaySummary() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Today")
                        }
                        OutlinedButton(
                            onClick = { viewModel.generateCurrentWeekSummary() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.DateRange, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("This Week")
                        }
                    }

                    when (val state = genState) {
                        is DigestGenerationState.Generating -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = state.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        is DigestGenerationState.Success -> {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { viewModel.clearDigestStatus() },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        is DigestGenerationState.Error -> {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { viewModel.clearDigestStatus() },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        DigestGenerationState.Idle -> Unit
                    }
                }
            }
        }

        // Filter chips for saved digests
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DigestFilter.entries.forEach { option ->
                    FilterChip(
                        selected = digestFilter == option,
                        onClick = { digestFilter = option },
                        label = { Text(option.label) }
                    )
                }
            }
        }

        if (visibleDigests.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No daily or weekly summaries generated yet. Tap Today or This Week above to create one now, or let Harkenizer auto-generate yesterday's & last week's briefings on your first open each day/week.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(visibleDigests, key = { it.id }) { digest ->
                DigestCard(
                    digest = digest,
                    onDelete = { viewModel.deleteDigest(digest.id) }
                )
            }
        }
    }
}

@Composable
private fun TodoRow(
    item: TodoItemEntity,
    showCloudSync: Boolean = false,
    onSyncCloud: () -> Unit = {},
    onOpenRecording: (Long) -> Unit = {},
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = item.isDone,
                onCheckedChange = { onToggle() }
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyMedium,
                    textDecoration = if (item.isDone) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (item.isDone) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                val transcriptId = item.sourceTranscriptId
                if (transcriptId != null) {
                    val recordingLabel = item.sourceTranscriptTitle?.takeIf { it.isNotBlank() } ?: "View recording"
                    Row(
                        modifier = Modifier
                            .clickable { onOpenRecording(transcriptId) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AudioFile,
                            contentDescription = "Open source recording",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = recordingLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline
                        )
                    }
                } else {
                    Text(
                        text = item.sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (showCloudSync) {
                IconButton(onClick = onSyncCloud, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.CloudUpload,
                        contentDescription = "Send to Microsoft To Do / Google Tasks",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = {
                    val ok = DeviceActionIntents.openAddToCalendar(
                        context = context,
                        title = item.text,
                        description = "From Harkenizer (${item.sourceLabel})"
                    )
                    if (!ok) Toast.makeText(context, "No calendar app found", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Event,
                    contentDescription = "Add to Calendar",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = {
                    val ok = DeviceActionIntents.openDraftEmail(
                        context = context,
                        subject = item.text.take(80),
                        body = "Action item: ${item.text}\n\n(Captured by Harkenizer — ${item.sourceLabel})"
                    )
                    if (!ok) Toast.makeText(context, "No email app found", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Email,
                    contentDescription = "Draft Email",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete TO-DO",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun DigestCard(
    digest: DigestEntity,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val isWeekly = digest.periodType == DigestPeriodType.WEEKLY
    val badgeBg = if (isWeekly) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
    val badgeFg = if (isWeekly) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Surface(color = badgeBg, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = if (isWeekly) "WEEKLY" else "DAILY",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = "${digest.periodLabel} • ${digest.recordingCount} rec",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val highlightsBlock = digest.highlights().takeIf { it.isNotEmpty() }
                                ?.joinToString("\n") { "- $it" }
                                ?.let { "\n\nHighlights:\n$it" }
                                .orEmpty()
                            val todosBlock = digest.todoItems().takeIf { it.isNotEmpty() }
                                ?.joinToString("\n") { "[ ] $it" }
                                ?.let { "\n\nAction Items:\n$it" }
                                .orEmpty()
                            val ok = DeviceActionIntents.openDraftEmail(
                                context = context,
                                subject = "${digest.title} (${digest.periodLabel})",
                                body = "${digest.summary}$highlightsBlock$todosBlock"
                            )
                            if (!ok) Toast.makeText(context, "No email app found", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Email,
                            contentDescription = "Email summary",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            val shareText = ShareHelper.formatDigestSummaryForShare(digest)
                            val ok = ShareHelper.shareText(
                                context = context,
                                subject = "${digest.title} (${digest.periodLabel})",
                                text = shareText
                            )
                            if (!ok) Toast.makeText(context, "Unable to share summary", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share summary",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete summary",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Text(
                text = digest.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = digest.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            val highlights = remember(digest.highlightsJson) { digest.highlights() }
            if (highlights.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Highlights",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    highlights.forEach { bullet ->
                        Text(
                            text = "• $bullet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
