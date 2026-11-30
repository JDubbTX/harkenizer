package com.harkenizer.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private data class NavTab(
    val label: String,
    val icon: ImageVector
)

@Composable
fun OmiAppScaffold(
    viewModel: OmiViewModel,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showUsageDialog by remember { mutableStateOf(false) }
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val allTranscripts by viewModel.allTranscripts.collectAsStateWithLifecycle()
    val recordingStorageSummary by viewModel.recordingStorageSummary.collectAsStateWithLifecycle()
    val openRecordingsTrigger by viewModel.openRecordingsTrigger.collectAsStateWithLifecycle()

    LaunchedEffect(openRecordingsTrigger) {
        if (openRecordingsTrigger > 0) {
            selectedTab = 1
        }
    }

    BackHandler(enabled = selectedTab != 0) {
        selectedTab = 0
    }

    val tabs = listOf(
        NavTab("Live", Icons.Rounded.GraphicEq),
        NavTab("Recordings", Icons.Rounded.AutoAwesome),
        NavTab("Summaries", Icons.Rounded.Checklist),
        NavTab("Settings", Icons.Rounded.Settings)
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> LiveScreen(
                    viewModel = viewModel,
                    hasRequiredPermissions = hasRequiredPermissions,
                    onRequestPermissions = onRequestPermissions,
                    onNavigateToSettings = { selectedTab = 3 },
                    onNavigateToTodos = { selectedTab = 2 },
                    onOpenRecording = { id -> viewModel.openRecordingById(id) },
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                1 -> TimelineScreen(
                    viewModel = viewModel,
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                2 -> SummaryScreen(
                    viewModel = viewModel,
                    onOpenRecording = { id -> viewModel.openRecordingById(id) },
                    onOpenUsageDialog = { showUsageDialog = true }
                )
                3 -> SettingsScreen(
                    viewModel = viewModel,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onOpenUsageDialog = { showUsageDialog = true },
                    onBack = { selectedTab = 0 }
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
