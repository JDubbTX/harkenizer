package com.harkenizer.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private enum class AppTab(
    val label: String,
    val icon: ImageVector
) {
    LIVE("Live", Icons.Rounded.GraphicEq),
    RECORDINGS("Recordings", Icons.Rounded.AutoAwesome),
    SUMMARIES("Summaries", Icons.Rounded.Summarize),
    TODOS("TODOs", Icons.Rounded.Checklist),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

@Composable
fun OmiAppScaffold(
    viewModel: OmiViewModel,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    var selectedTabName by rememberSaveable { mutableStateOf(AppTab.LIVE.name) }
    var showUsageDialog by remember { mutableStateOf(false) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val allTranscripts by viewModel.allTranscripts.collectAsStateWithLifecycle()
    val recordingStorageSummary by viewModel.recordingStorageSummary.collectAsStateWithLifecycle()
    val openRecordingsTrigger by viewModel.openRecordingsTrigger.collectAsStateWithLifecycle()

    val showTodosTab = settings.todoGenerationLevel.isEnabled
    val visibleTabs = remember(showTodosTab) {
        if (showTodosTab) AppTab.entries else AppTab.entries.filter { it != AppTab.TODOS }
    }
    val selectedTab = remember(selectedTabName) {
        AppTab.entries.firstOrNull { it.name == selectedTabName } ?: AppTab.LIVE
    }

    LaunchedEffect(showTodosTab, selectedTab) {
        if (!showTodosTab && selectedTab == AppTab.TODOS) {
            selectedTabName = AppTab.SUMMARIES.name
        }
    }

    LaunchedEffect(openRecordingsTrigger) {
        if (openRecordingsTrigger > 0) {
            selectedTabName = AppTab.RECORDINGS.name
        }
    }

    BackHandler(enabled = selectedTab != AppTab.LIVE) {
        selectedTabName = AppTab.LIVE.name
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                visibleTabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTabName = tab.name },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = {
                            Text(
                                text = tab.label,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                AppTab.LIVE -> LiveScreen(
                    viewModel = viewModel,
                    hasRequiredPermissions = hasRequiredPermissions,
                    onRequestPermissions = onRequestPermissions,
                    onNavigateToSettings = { selectedTabName = AppTab.SETTINGS.name },
                    onNavigateToTodos = {
                        selectedTabName = if (showTodosTab) AppTab.TODOS.name else AppTab.SUMMARIES.name
                    },
                    onOpenRecording = { id -> viewModel.openRecordingById(id) },
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                AppTab.RECORDINGS -> TimelineScreen(
                    viewModel = viewModel,
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                AppTab.SUMMARIES -> SummaryScreen(
                    viewModel = viewModel,
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                AppTab.TODOS -> TodosScreen(
                    viewModel = viewModel,
                    onOpenRecording = { id -> viewModel.openRecordingById(id) },
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                AppTab.SETTINGS -> SettingsScreen(
                    viewModel = viewModel,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onOpenUsageDialog = { showUsageDialog = true },
                    onBack = { selectedTabName = AppTab.LIVE.name }
                )
            }
        }
    }

    if (showUsageDialog) {
        UsageDetailsDialog(
            usage = usage,
            storageSummary = recordingStorageSummary,
            transcripts = allTranscripts,
            onUpdateBudget = { viewModel.setMonthlyBudgetUsd(it) },
            onReset = { viewModel.resetMonthlyUsage() },
            onDismiss = { showUsageDialog = false }
        )
    }
}
