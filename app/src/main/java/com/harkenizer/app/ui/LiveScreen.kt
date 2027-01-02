package com.harkenizer.app.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harkenizer.app.R
import com.harkenizer.app.audio.AvailableExternalMic
import com.harkenizer.app.audio.MicInputPreference
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.ScannedOmiDevice
import com.harkenizer.app.data.LiveSttModel
import com.harkenizer.app.data.LiveVoiceMode
import com.harkenizer.app.data.ProcessingMode
import com.harkenizer.app.data.TodoItemEntity
import com.harkenizer.app.gemini.LiveChatTurn
import com.harkenizer.app.gemini.LiveSessionState
import com.harkenizer.app.gemini.LiveVoiceBackend
import com.harkenizer.app.gemini.NanoStatus
import com.harkenizer.app.stt.ModelStatus
import com.harkenizer.app.ui.theme.AmberAccent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(
    viewModel: OmiViewModel,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToTodos: () -> Unit = {},
    onOpenRecording: (Long) -> Unit = {},
    onOpenUsageDialog: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val deviceName by viewModel.connectedDeviceName.collectAsStateWithLifecycle()
    val batteryLevel by viewModel.batteryLevel.collectAsStateWithLifecycle()
    val activeCodec by viewModel.activeCodec.collectAsStateWithLifecycle()
    val audioLevel by viewModel.audioLevel.collectAsStateWithLifecycle()
    val scannedDevices by viewModel.scannedDevices.collectAsStateWithLifecycle()
    val bleError by viewModel.bleError.collectAsStateWithLifecycle()
    val isUsingPhoneMic by viewModel.isUsingPhoneMic.collectAsStateWithLifecycle()
    val availableExternalMics by viewModel.availableExternalMics.collectAsStateWithLifecycle()
    val micPreference by viewModel.micPreference.collectAsStateWithLifecycle()
    val pendantStorageOverview by viewModel.pendantStorageOverview.collectAsStateWithLifecycle()
    val hasStorageService by viewModel.hasStorageService.collectAsStateWithLifecycle()

    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val sttReady by viewModel.sttReady.collectAsStateWithLifecycle()
    val liveTranscript by viewModel.liveTranscript.collectAsStateWithLifecycle()
    val isListeningPaused by viewModel.isListeningPaused.collectAsStateWithLifecycle()

    val liveSessionState by viewModel.liveSessionState.collectAsStateWithLifecycle()
    val liveTurns by viewModel.liveTurns.collectAsStateWithLifecycle()
    val liveError by viewModel.liveError.collectAsStateWithLifecycle()
    val liveVoiceBackend by viewModel.liveVoiceBackend.collectAsStateWithLifecycle()
    val liveStatusDetail by viewModel.liveStatusDetail.collectAsStateWithLifecycle()
    val nanoPromptStatus by viewModel.nanoPromptStatus.collectAsStateWithLifecycle()
    val isRefreshingLive by viewModel.isRefreshingLive.collectAsStateWithLifecycle()
    val todoItems by viewModel.todoItems.collectAsStateWithLifecycle()
    val openTodos = remember(todoItems) { todoItems.filter { !it.isDone } }
    val isNanoSupported = nanoPromptStatus is NanoStatus.Available ||
        nanoPromptStatus is NanoStatus.Downloadable ||
        nanoPromptStatus is NanoStatus.Downloading
    val effectiveProcessingMode = ProcessingMode.resolveEffectiveMode(settings.processingMode, isNanoSupported)
    val effectiveLiveVoiceMode = LiveVoiceMode.resolveEffectiveMode(
        selected = settings.liveVoiceMode,
        isNanoSupported = isNanoSupported,
        hasApiKey = settings.geminiApiKey.isNotBlank()
    )
    var showPairingHelp by remember { mutableStateOf(false) }
    val context = LocalContext.current

    PullToRefreshBox(
        isRefreshing = isRefreshingLive,
        onRefresh = { viewModel.refreshLiveState() },
        modifier = Modifier.fillMaxSize()
    ) {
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_harkenizer_notification),
                        contentDescription = "Harkenizer Logo",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(34.dp)
                    )
                    Column {
                        Text(
                            text = "Harkenizer",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Always-on transcription & Gemini Live",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        state = connectionState,
                        isListeningPaused = isListeningPaused,
                        isStoreAndSync = !isUsingPhoneMic &&
                            settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC,
                        isSyncing = pendantStorageOverview.isSyncing,
                        onTogglePause = { viewModel.togglePauseListening() }
                    )
                    CornerUsagePieBadge(usage = usage, onClick = onOpenUsageDialog)
                }
            }
        }

        // Permissions Banner
        if (!hasRequiredPermissions) {
            item {
                SetupBannerCard(
                    title = "Microphone Permission Required",
                    body = "Grant Microphone permission so Harkenizer can record & transcribe on your phone (and Nearby Devices if connecting an external pendant).",
                    buttonText = "Grant Permissions",
                    accentColor = AmberAccent,
                    icon = Icons.Rounded.Mic,
                    onClick = onRequestPermissions
                )
            }
        }

        // Gemini API Key Banner (hidden when Pixel Gemini Nano handles both summaries & live voice free)
        if (settings.geminiApiKey.isBlank() &&
            (effectiveProcessingMode != ProcessingMode.ON_DEVICE_NANO ||
                effectiveLiveVoiceMode != LiveVoiceMode.ON_DEVICE_NANO)
        ) {
            item {
                SetupBannerCard(
                    title = "Connect Google Gemini",
                    body = "Add your Gemini API key in Settings for cloud summaries & cloud 2-way voice (or switch to Free On-Device Gemini Nano).",
                    buttonText = "Open Settings",
                    accentColor = MaterialTheme.colorScheme.secondary,
                    icon = Icons.Rounded.Key,
                    onClick = onNavigateToSettings
                )
            }
        }

        // On-Device STT Model Card (visible until Ready)
        if (modelStatus !is ModelStatus.Ready) {
            item {
                SttModelDownloadCard(
                    liveModel = settings.liveSttModel,
                    status = modelStatus,
                    onDownloadClick = { viewModel.downloadSttModel(settings.liveSttModel) }
                )
            }
        }

        // Audio Input Card (On-Device Phone Mic primary + Optional External Pendant)
        item {
            AudioSourceCard(
                connectionState = connectionState,
                isUsingPhoneMic = isUsingPhoneMic,
                isListeningPaused = isListeningPaused,
                pendantCaptureMode = settings.pendantCaptureMode,
                onSelectPendantCaptureMode = { viewModel.setPendantCaptureMode(it) },
                deviceName = deviceName ?: settings.savedDeviceName.ifBlank { null },
                savedDeviceAddress = settings.savedDeviceAddress,
                batteryLevel = batteryLevel,
                codecLabel = activeCodec.label,
                audioLevel = if (isListeningPaused) 0f else audioLevel,
                errorText = bleError,
                scannedDevices = scannedDevices,
                availableExternalMics = availableExternalMics,
                micPreference = micPreference,
                onSelectMicPreference = { viewModel.setMicPreference(it) },
                onStartPhoneMic = { viewModel.startPhoneMicRecording() },
                onScan = { viewModel.startScan() },
                onStopScan = { viewModel.stopScan() },
                onConnectSaved = { viewModel.reconnectSavedDevice() },
                onConnectScanned = { viewModel.connectToDevice(it) },
                onDisconnect = { viewModel.disconnectDevice() },
                onOpenPairingHelp = { showPairingHelp = true }
            )
        }

        // Pendant Offline Storage Card (shown in Store & Sync mode or when out-of-range recordings exist)
        val showPendantStorageCard = !isUsingPhoneMic &&
            (connectionState == BleConnectionState.CONNECTED || connectionState == BleConnectionState.STREAMING) &&
            (settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC ||
                pendantStorageOverview.recordings.isNotEmpty() ||
                pendantStorageOverview.isSyncing ||
                hasStorageService && pendantStorageOverview.lastSyncSummary != null)
        if (showPendantStorageCard) {
            item {
                PendantStorageCard(
                    overview = pendantStorageOverview,
                    captureMode = settings.pendantCaptureMode,
                    syncSchedule = settings.pendantSyncSchedule,
                    onRefresh = { viewModel.refreshPendantStorage() },
                    onSyncAll = { viewModel.syncAllPendantRecordings() },
                    onDownloadSingle = { viewModel.downloadPendantRecording(it) },
                    onCancelSync = { viewModel.cancelPendantSync() },
                    onDeleteSingle = { viewModel.deletePendantRecording(it) },
                    onClearAll = { viewModel.clearAllPendantStorage() }
                )
            }
        }

        // Prominent To-Do Items Card (hidden when TODO generation is turned off)
        if (settings.todoGenerationLevel.isEnabled && openTodos.isNotEmpty()) {
            item {
                LiveTodosCard(
                    openTodos = openTodos,
                    onToggleTodo = { viewModel.toggleTodoDone(it) },
                    onOpenRecording = onOpenRecording,
                    onViewAll = onNavigateToTodos
                )
            }
        }

        // 2-Way Gemini Live Voice Card
        item {
            GeminiLiveVoiceCard(
                state = liveSessionState,
                turns = liveTurns,
                error = liveError,
                liveVoiceMode = settings.liveVoiceMode,
                effectiveLiveVoiceMode = effectiveLiveVoiceMode,
                activeBackend = liveVoiceBackend,
                statusDetail = liveStatusDetail,
                isNanoSupported = isNanoSupported,
                usingPendantMic = settings.usePendantMicForLive &&
                    !isUsingPhoneMic &&
                    (connectionState == BleConnectionState.STREAMING || connectionState == BleConnectionState.CONNECTED),
                onSelectLiveVoiceMode = { viewModel.setLiveVoiceMode(it) },
                onToggleLive = { viewModel.toggleGeminiLive() }
            )
        }

        // Live Always-On Transcript Card
        item {
            LiveTranscriptCard(
                transcript = liveTranscript,
                sttReady = sttReady,
                isConnected = connectionState == BleConnectionState.CONNECTED ||
                    connectionState == BleConnectionState.STREAMING,
                isStreaming = connectionState == BleConnectionState.STREAMING,
                isListeningPaused = isListeningPaused,
                isStoreAndSync = !isUsingPhoneMic &&
                    settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC,
                isLiveVoiceActive = liveSessionState == LiveSessionState.LISTENING ||
                    liveSessionState == LiveSessionState.SPEAKING ||
                    liveSessionState == LiveSessionState.CONNECTING,
                silenceSeconds = settings.silenceTimeoutSeconds,
                onFinalizeNow = { viewModel.finalizeTranscriptNow() }
            )
        }
        }
    }

    if (showPairingHelp) {
        OmiPairingHelpDialog(
            onOpenOfficialHelp = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://help.omi.me")))
                } catch (_: Exception) {
                    Toast.makeText(context, "Could not open https://help.omi.me", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showPairingHelp = false }
        )
    }
}

@Composable
private fun StatusPill(
    state: BleConnectionState,
    isListeningPaused: Boolean = false,
    isStoreAndSync: Boolean = false,
    isSyncing: Boolean = false,
    onTogglePause: () -> Unit = {}
) {
    val canToggle = (state == BleConnectionState.STREAMING || state == BleConnectionState.CONNECTED) && !isStoreAndSync && !isSyncing
    val (label, color) = when {
        isSyncing -> "Syncing" to MaterialTheme.colorScheme.secondary
        isStoreAndSync && (state == BleConnectionState.CONNECTED || state == BleConnectionState.STREAMING) ->
            "Store & Sync" to MaterialTheme.colorScheme.primary
        canToggle && isListeningPaused -> "Paused" to AmberAccent
        state == BleConnectionState.STREAMING -> "Listening" to MaterialTheme.colorScheme.tertiary
        state == BleConnectionState.CONNECTED -> "Connected" to MaterialTheme.colorScheme.primary
        state == BleConnectionState.CONNECTING -> "Connecting" to AmberAccent
        state == BleConnectionState.SCANNING -> "Scanning" to MaterialTheme.colorScheme.secondary
        else -> "Offline" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
            .then(if (canToggle) Modifier.clickable(onClick = onTogglePause) else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (canToggle && isListeningPaused) {
                Icon(
                    imageVector = Icons.Rounded.Pause,
                    contentDescription = "Paused — tap to resume",
                    tint = color,
                    modifier = Modifier.size(13.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SetupBannerCard(
    title: String,
    body: String,
    buttonText: String,
    accentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = accentColor.copy(alpha = 0.12f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = accentColor)
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = onClick) {
                Text(buttonText)
            }
        }
    }
}

@Composable
private fun SttModelDownloadCard(
    liveModel: LiveSttModel,
    status: ModelStatus,
    onDownloadClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "Live Speech Model",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            when (status) {
                is ModelStatus.NotDownloaded -> {
                    Text(
                        text = "Download ${liveModel.label} (${liveModel.sizeLabel}) once for free, private, always-on transcription. Switch models anytime in Settings → Transcription.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = onDownloadClick) {
                        Text("Download ${liveModel.shortLabel} (${liveModel.sizeLabel})")
                    }
                }
                is ModelStatus.Downloading -> {
                    Text(
                        text = "Downloading... %.1f / %.1f MB (%d%%)".format(
                            status.downloadedMb,
                            status.totalMb,
                            (status.progress * 100).toInt()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
                is ModelStatus.Extracting -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Extracting ONNX model files...", style = MaterialTheme.typography.bodySmall)
                    }
                }
                is ModelStatus.Error -> {
                    Text(
                        text = "Download error: ${status.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(onClick = onDownloadClick) {
                        Text("Retry Download")
                    }
                }
                is ModelStatus.Ready -> Unit
            }
        }
    }
}

@Composable
private fun LiveTodosCard(
    openTodos: List<TodoItemEntity>,
    onToggleTodo: (TodoItemEntity) -> Unit,
    onOpenRecording: (Long) -> Unit = {},
    onViewAll: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Checklist,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "To-Do Items (${openTodos.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(onClick = onViewAll) {
                    Text("View all")
                }
            }

            openTodos.take(3).forEach { item ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleTodo(item) }
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = item.isDone,
                            onCheckedChange = { onToggleTodo(item) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val transcriptId = item.sourceTranscriptId
                            if (transcriptId != null) {
                                val recordingLabel = item.sourceTranscriptTitle?.takeIf { it.isNotBlank() }
                                    ?: "View recording"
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
                                        textDecoration = TextDecoration.Underline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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
                    }
                }
            }

            if (openTodos.size > 3) {
                Text(
                    text = "+${openTodos.size - 3} more in TODOs tab",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AudioSourceCard(
    connectionState: BleConnectionState,
    isUsingPhoneMic: Boolean,
    isListeningPaused: Boolean,
    pendantCaptureMode: PendantCaptureMode,
    onSelectPendantCaptureMode: (PendantCaptureMode) -> Unit,
    deviceName: String?,
    savedDeviceAddress: String,
    batteryLevel: Int?,
    codecLabel: String,
    audioLevel: Float,
    errorText: String?,
    scannedDevices: List<ScannedOmiDevice>,
    availableExternalMics: List<AvailableExternalMic>,
    micPreference: MicInputPreference,
    onSelectMicPreference: (MicInputPreference) -> Unit,
    onStartPhoneMic: () -> Unit,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectSaved: () -> Unit,
    onConnectScanned: (ScannedOmiDevice) -> Unit,
    onDisconnect: () -> Unit,
    onOpenPairingHelp: () -> Unit
) {
    val animatedLevel by animateFloatAsState(targetValue = audioLevel, label = "audioLevel")
    val preferredExternalMic = if (micPreference != MicInputPreference.PHONE_BUILTIN) {
        availableExternalMics.firstOrNull()
    } else {
        null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val icon = when {
                        isUsingPhoneMic && connectionState == BleConnectionState.STREAMING ->
                            if (preferredExternalMic != null) Icons.Rounded.Headset else Icons.Rounded.Mic
                        connectionState == BleConnectionState.STREAMING || connectionState == BleConnectionState.CONNECTED -> Icons.Rounded.BluetoothConnected
                        connectionState == BleConnectionState.SCANNING || connectionState == BleConnectionState.CONNECTING -> Icons.AutoMirrored.Rounded.BluetoothSearching
                        preferredExternalMic != null -> Icons.Rounded.Headset
                        else -> Icons.Rounded.Mic
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (connectionState == BleConnectionState.STREAMING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column {
                        Text(
                            text = when {
                                isUsingPhoneMic -> deviceName ?: "Phone Microphone"
                                connectionState == BleConnectionState.STREAMING ||
                                    connectionState == BleConnectionState.CONNECTED ||
                                    connectionState == BleConnectionState.CONNECTING -> deviceName ?: "Omi Pendant"
                                else -> "Audio Input"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val sub = when {
                            isUsingPhoneMic && connectionState == BleConnectionState.STREAMING ->
                                if (isListeningPaused) "${deviceName ?: "Phone mic"} • Listening Paused" else "Listening & transcribing (16kHz)"
                            !isUsingPhoneMic &&
                                pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC &&
                                (connectionState == BleConnectionState.CONNECTED || connectionState == BleConnectionState.STREAMING) ->
                                "Connected • Store & Sync (saving on pendant)"
                            connectionState == BleConnectionState.STREAMING ->
                                if (isListeningPaused) "Connected • Listening Paused" else "Streaming $codecLabel"
                            connectionState == BleConnectionState.CONNECTED -> "Setting up audio & button services..."
                            connectionState == BleConnectionState.CONNECTING -> "Connecting via Bluetooth..."
                            connectionState == BleConnectionState.SCANNING -> "Searching for nearby external wearables..."
                            preferredExternalMic != null -> "Ready • ${preferredExternalMic.typeLabel}: ${preferredExternalMic.name}"
                            savedDeviceAddress.isNotBlank() -> "Ready on phone • External wearable saved (${deviceName ?: savedDeviceAddress})"
                            else -> "Record on your phone, Bluetooth/USB mic, or wearable"
                        }
                        Text(text = sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (batteryLevel != null && !isUsingPhoneMic) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                Icons.Rounded.BatteryStd,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (batteryLevel > 20) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                            )
                            Text("$batteryLevel%", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Live Audio Level Meter when streaming
            if (connectionState == BleConnectionState.STREAMING) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { animatedLevel.coerceIn(0.03f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }

            // Pendant Capture Mode toggle (Live Streaming vs Store & Sync battery saver)
            if (!isUsingPhoneMic &&
                (connectionState == BleConnectionState.CONNECTED || connectionState == BleConnectionState.STREAMING)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Mode:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PendantCaptureMode.entries.forEach { mode ->
                        FilterChip(
                            selected = pendantCaptureMode == mode,
                            onClick = { onSelectPendantCaptureMode(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }
            }

            // Bluetooth / USB-C / Phone Microphone selector (shown when an external mic is connected or explicitly selected)
            if ((connectionState == BleConnectionState.DISCONNECTED || isUsingPhoneMic) &&
                (availableExternalMics.isNotEmpty() || micPreference != MicInputPreference.AUTO)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val micHint = availableExternalMics.firstOrNull()?.let {
                        "Detected: ${it.typeLabel} • ${it.name}"
                    } ?: "No Bluetooth or USB-C mic detected — using Phone Mic"
                    Text(
                        text = micHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MicInputPreference.entries.forEach { pref ->
                            FilterChip(
                                selected = micPreference == pref,
                                onClick = { onSelectMicPreference(pref) },
                                label = { Text(pref.label) }
                            )
                        }
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                Text(text = errorText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // Action Buttons (On-Device / BT / USB Mic primary, External Pendant optional)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (connectionState) {
                    BleConnectionState.DISCONNECTED -> {
                        val startButtonLabel = if (preferredExternalMic != null) {
                            "Start Recording (${preferredExternalMic.typeLabel} Mic)"
                        } else {
                            "Start Recording (Phone Mic)"
                        }
                        Button(
                            onClick = onStartPhoneMic,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (preferredExternalMic != null) Icons.Rounded.Headset else Icons.Rounded.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(startButtonLabel, fontWeight = FontWeight.SemiBold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = onScan, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Connect External Pendant")
                            }
                            if (savedDeviceAddress.isNotBlank()) {
                                OutlinedButton(onClick = onConnectSaved, modifier = Modifier.weight(1f)) {
                                    Text("Reconnect")
                                }
                            }
                        }
                        TextButton(
                            onClick = onOpenPairingHelp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.HelpOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("External Omi pendant pairing help")
                        }
                    }
                    BleConnectionState.SCANNING -> {
                        OutlinedButton(onClick = onStopScan, modifier = Modifier.fillMaxWidth()) {
                            Text("Stop Scanning")
                        }
                    }
                    else -> {
                        OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                            Icon(
                                imageVector = if (isUsingPhoneMic) Icons.Rounded.Stop else Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isUsingPhoneMic) "Stop Recording" else "Disconnect Pendant")
                        }
                    }
                }
            }

            // Discovered Omi Devices List
            if (scannedDevices.isNotEmpty() &&
                (connectionState == BleConnectionState.SCANNING || connectionState == BleConnectionState.DISCONNECTED)
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                Text(
                    text = "Nearby Omi Devices",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                scannedDevices.forEach { dev ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { onConnectScanned(dev) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(dev.name, fontWeight = FontWeight.Medium)
                            Text(
                                "${dev.address} • ${dev.rssi} dBm",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "Connect",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GeminiLiveVoiceCard(
    state: LiveSessionState,
    turns: List<LiveChatTurn>,
    error: String?,
    liveVoiceMode: LiveVoiceMode,
    effectiveLiveVoiceMode: LiveVoiceMode,
    activeBackend: LiveVoiceBackend,
    statusDetail: String?,
    isNanoSupported: Boolean,
    usingPendantMic: Boolean,
    onSelectLiveVoiceMode: (LiveVoiceMode) -> Unit,
    onToggleLive: () -> Unit
) {
    val isActive = state == LiveSessionState.CONNECTING ||
        state == LiveSessionState.LISTENING ||
        state == LiveSessionState.SPEAKING

    val isUsingOnDevice = when (activeBackend) {
        LiveVoiceBackend.ON_DEVICE_NANO -> true
        LiveVoiceBackend.CLOUD_API -> false
        LiveVoiceBackend.NONE -> effectiveLiveVoiceMode == LiveVoiceMode.ON_DEVICE_NANO
    }

    val borderColor by animateColorAsState(
        targetValue = when (state) {
            LiveSessionState.SPEAKING -> MaterialTheme.colorScheme.secondary
            LiveSessionState.LISTENING -> MaterialTheme.colorScheme.primary
            LiveSessionState.CONNECTING -> AmberAccent
            LiveSessionState.ERROR -> MaterialTheme.colorScheme.error
            LiveSessionState.IDLE -> MaterialTheme.colorScheme.surfaceVariant
        },
        label = "liveBorder"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, borderColor, RoundedCornerShape(22.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column {
                        Text(
                            text = "Gemini Live Voice",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val subtitleText = when {
                            isActive && !statusDetail.isNullOrBlank() -> statusDetail
                            state == LiveSessionState.IDLE && isUsingOnDevice ->
                                "Free on-device Pixel AI (Gemini Nano) • $0 cost"
                            state == LiveSessionState.IDLE ->
                                "Push pendant button or tap to start 2-way voice"
                            state == LiveSessionState.CONNECTING ->
                                if (isUsingOnDevice) "Preparing Gemini Nano..." else "Connecting to Gemini Live..."
                            state == LiveSessionState.LISTENING ->
                                if (usingPendantMic) "Listening via Omi pendant mic..." else "Listening via phone mic..."
                            state == LiveSessionState.SPEAKING ->
                                if (isUsingOnDevice) "Gemini Nano is speaking... (speak anytime to interrupt)" else "Gemini is speaking... (speak anytime to interrupt)"
                            else -> "Voice session error"
                        }
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val badgeColor = if (isUsingOnDevice) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(50))
                ) {
                    Text(
                        text = if (isUsingOnDevice) "Free • On-Device" else "Cloud API",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (!isActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveVoiceMode.entries.forEach { mode ->
                        val chipLabel = if (mode == LiveVoiceMode.AUTO && isNanoSupported) {
                            "Auto (Nano Free)"
                        } else {
                            mode.shortLabel
                        }
                        FilterChip(
                            selected = liveVoiceMode == mode,
                            onClick = { onSelectLiveVoiceMode(mode) },
                            label = { Text(chipLabel) }
                        )
                    }
                }
            }

            if (!error.isNullOrBlank()) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // Live 2-way transcript bubbles
            if (turns.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    turns.takeLast(6).forEach { turn ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (turn.isUser) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (turn.isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = turn.text,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onToggleLive,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        isActive && isUsingOnDevice -> "End Gemini Nano Conversation"
                        isActive -> "End Gemini Conversation"
                        isUsingOnDevice -> "Start Free On-Device Voice"
                        else -> "Start 2-Way Conversation"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun LiveTranscriptCard(
    transcript: String,
    sttReady: Boolean,
    isConnected: Boolean,
    isStreaming: Boolean,
    isListeningPaused: Boolean,
    isStoreAndSync: Boolean,
    isLiveVoiceActive: Boolean,
    silenceSeconds: Int,
    onFinalizeNow: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (isLiveVoiceActive || isListeningPaused) Icons.Rounded.MicOff else Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = when {
                            isListeningPaused -> AmberAccent
                            sttReady && isStreaming && !isLiveVoiceActive -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        text = if (isListeningPaused) "Listening Paused" else "Always-On Live Captions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (sttReady) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "Local STT Ready",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        )
                    )
                    .padding(14.dp)
            ) {
                val placeholder = when {
                    isLiveVoiceActive -> "Ambient transcription paused during Gemini Live conversation."
                    isStoreAndSync && isConnected -> "Store & Sync mode active — audio is being saved on your Omi pendant to save phone battery. Tap Sync in Pendant Storage above anytime."
                    isListeningPaused -> "Listening is paused. Tap the orange \"Paused\" pill above (or double-tap your pendant) to resume."
                    !sttReady -> "Download the on-device STT model above to begin transcribing."
                    !isStreaming && isConnected -> "Connected — starting audio stream... (pull down to refresh)"
                    !isStreaming -> "Tap \"Start Recording (Phone Mic)\" above or connect an external pendant to begin always-on transcription."
                    else -> "Listening continuously... Summaries are automatically created by Gemini after ${silenceSeconds}s of silence."
                }
                Text(
                    text = transcript.ifBlank { placeholder },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (transcript.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                )
            }

            if (transcript.isNotBlank()) {
                FilledTonalButton(
                    onClick = onFinalizeNow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Finalize & Summarize Now")
                }
            }
        }
    }
}

@Composable
private fun OmiPairingHelpDialog(
    onOpenOfficialHelp: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "How to Pair Your Omi Pendant",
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
                PairingStep(
                    num = "1",
                    title = "Wake up / turn on the pendant",
                    body = "Press the button on your Omi pendant once until you see a light or feel a quick buzz. A red light means it's powered on and waiting to connect. (If no light appears, place it on the charger for 2–3 minutes.)"
                )
                PairingStep(
                    num = "2",
                    title = "Disconnect from the official Omi app",
                    body = "Your pendant can only connect to one app at a time. Close or disconnect it from the official Omi app first so it becomes discoverable again."
                )
                PairingStep(
                    num = "3",
                    title = "Do NOT pair in Android Bluetooth Settings",
                    body = "If Omi appears in your phone's Bluetooth settings, tap \"Forget\" there, then toggle Bluetooth off and back on. Always pair inside Harkenizer using \"Scan for Omi\"."
                )
                PairingStep(
                    num = "4",
                    title = "Keep it close & tap Scan for Omi",
                    body = "Hold the pendant right next to your phone and tap \"Scan for Omi\". When connected, the pendant light turns solid blue."
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Testing on a PC virtual phone? PC emulators don't have physical Bluetooth hardware—use \"Test with Mic (Virtual Omi Pendant)\" on PC, and install the APK on your real Android phone to pair your physical pendant.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                FilledTonalButton(
                    onClick = onOpenOfficialHelp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Official Omi Help Center", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it")
            }
        }
    )
}

@Composable
private fun PairingStep(num: String, title: String, body: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = CircleShape,
            modifier = Modifier.size(22.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = num,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
