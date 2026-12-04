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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LastPage
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FirstPage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harkenizer.app.data.PaginatedSlice
import com.harkenizer.app.data.TodoItemEntity
import com.harkenizer.app.data.TodoPagination
import com.harkenizer.app.integrations.DeviceActionIntents

@Composable
fun TodosScreen(
    viewModel: OmiViewModel,
    onOpenRecording: (Long) -> Unit = {},
    onOpenUsageDialog: () -> Unit
) {
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val todoItems by viewModel.todoItems.collectAsStateWithLifecycle()
    val directIntegrations by viewModel.directIntegrations.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val hasCloudTaskSync = (directIntegrations.m365.enabled && directIntegrations.m365.isSignedIn) ||
        (directIntegrations.google.enabled && directIntegrations.google.isSignedIn)

    var newTodoDraft by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var openExpanded by rememberSaveable { mutableStateOf(true) }
    var showCompletedTodos by rememberSaveable { mutableStateOf(false) }
    var pageSize by rememberSaveable { mutableIntStateOf(TodoPagination.DEFAULT_PAGE_SIZE) }
    var openPageIndex by rememberSaveable { mutableIntStateOf(0) }
    var completedPageIndex by rememberSaveable { mutableIntStateOf(0) }

    val openTodos = remember(todoItems) { todoItems.filter { !it.isDone } }
    val completedTodos = remember(todoItems) { todoItems.filter { it.isDone } }

    val trimmedQuery = remember(searchQuery) { searchQuery.trim() }
    val filteredOpenTodos = remember(openTodos, trimmedQuery) {
        filterTodosByQuery(openTodos, trimmedQuery)
    }
    val filteredCompletedTodos = remember(completedTodos, trimmedQuery) {
        filterTodosByQuery(completedTodos, trimmedQuery)
    }

    LaunchedEffect(trimmedQuery, pageSize) {
        openPageIndex = 0
        completedPageIndex = 0
    }

    val openPage = remember(filteredOpenTodos, openPageIndex, pageSize) {
        TodoPagination.paginate(filteredOpenTodos, openPageIndex, pageSize)
    }
    val completedPage = remember(filteredCompletedTodos, completedPageIndex, pageSize) {
        TodoPagination.paginate(filteredCompletedTodos, completedPageIndex, pageSize)
    }

    LaunchedEffect(openPage.pageIndex) {
        if (openPageIndex != openPage.pageIndex) {
            openPageIndex = openPage.pageIndex
        }
    }
    LaunchedEffect(completedPage.pageIndex) {
        if (completedPageIndex != completedPage.pageIndex) {
            completedPageIndex = completedPage.pageIndex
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
                        text = "To-Do List",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${openTodos.size} open • ${completedTodos.size} completed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CornerUsagePieBadge(usage = usage, onClick = onOpenUsageDialog)
            }
        }

        // Quick-add & search card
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = newTodoDraft,
                            onValueChange = { newTodoDraft = it },
                            placeholder = {
                                Text(
                                    text = "Add a new TO-DO item...",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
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

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = "Search TODOs...",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear search"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Open TODOs Card (collapsible & paginated)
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openExpanded = !openExpanded },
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
                                text = "Open To-Dos",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${filteredOpenTodos.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Icon(
                            imageVector = if (openExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (openExpanded) "Collapse open TO-DOs" else "Expand open TO-DOs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (openExpanded) {
                        if (filteredOpenTodos.size > TodoPagination.DEFAULT_PAGE_SIZE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Per page",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TodoPagination.PAGE_SIZE_OPTIONS.forEach { sizeOption ->
                                        FilterChip(
                                            selected = pageSize == sizeOption,
                                            onClick = { pageSize = sizeOption },
                                            label = { Text("$sizeOption") }
                                        )
                                    }
                                }
                            }
                        }

                        when {
                            openTodos.isEmpty() -> {
                                Text(
                                    text = "No open TO-DO items yet. Generate a summary on the Summaries tab or add one above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            filteredOpenTodos.isEmpty() -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "No open TODOs match \"$trimmedQuery\".",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { searchQuery = "" }) {
                                        Text("Clear search")
                                    }
                                }
                            }
                            else -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    openPage.items.forEach { item ->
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

                                if (openPage.totalPages > 1) {
                                    TodoPaginationBar(
                                        slice = openPage,
                                        onSelectPage = { openPageIndex = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Completed TODOs Card (collapsed by default & paginated)
        if (completedTodos.isNotEmpty()) {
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
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showCompletedTodos = !showCompletedTodos },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (showCompletedTodos) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (showCompletedTodos) "Collapse completed TO-DOs" else "Expand completed TO-DOs",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Completed (${filteredCompletedTodos.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            TextButton(onClick = { viewModel.clearCompletedTodos() }) {
                                Text("Clear done")
                            }
                        }

                        if (showCompletedTodos) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            if (filteredCompletedTodos.isEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "No completed TODOs match \"$trimmedQuery\".",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { searchQuery = "" }) {
                                        Text("Clear search")
                                    }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    completedPage.items.forEach { item ->
                                        TodoRow(
                                            item = item,
                                            onOpenRecording = onOpenRecording,
                                            onToggle = { viewModel.toggleTodoDone(item) },
                                            onDelete = { viewModel.deleteTodo(item.id) }
                                        )
                                    }
                                }

                                if (completedPage.totalPages > 1) {
                                    TodoPaginationBar(
                                        slice = completedPage,
                                        onSelectPage = { completedPageIndex = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun filterTodosByQuery(
    items: List<TodoItemEntity>,
    query: String
): List<TodoItemEntity> {
    if (query.isBlank()) return items
    return items.filter { item ->
        item.text.contains(query, ignoreCase = true) ||
            (item.sourceTranscriptTitle?.contains(query, ignoreCase = true) == true) ||
            item.sourceLabel.contains(query, ignoreCase = true)
    }
}

@Composable
private fun TodoPaginationBar(
    slice: PaginatedSlice<*>,
    onSelectPage: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Showing ${slice.startItemNumber}–${slice.endItemNumber} of ${slice.totalItems}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onSelectPage(0) },
                    enabled = slice.hasPrevious,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FirstPage,
                        contentDescription = "First page",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onSelectPage(slice.pageIndex - 1) },
                    enabled = slice.hasPrevious,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "Previous page",
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Page ${slice.currentPageNumber} / ${slice.totalPages}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = { onSelectPage(slice.pageIndex + 1) },
                    enabled = slice.hasNext,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Next page",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onSelectPage(slice.totalPages - 1) },
                    enabled = slice.hasNext,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.LastPage,
                        contentDescription = "Last page",
                        modifier = Modifier.size(18.dp)
                    )
                }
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
