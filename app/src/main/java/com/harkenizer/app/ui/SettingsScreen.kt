package com.harkenizer.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harkenizer.app.BuildConfig
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.PendantSyncSchedule
import com.harkenizer.app.data.AppSettings
import com.harkenizer.app.data.AutoSummarySchedule
import com.harkenizer.app.data.ColorTheme
import com.harkenizer.app.data.HighAccuracySttModel
import com.harkenizer.app.data.LiveSttModel
import com.harkenizer.app.data.LiveVoiceMode
import com.harkenizer.app.data.ProcessingMode
import com.harkenizer.app.data.RecordingStorageItem
import com.harkenizer.app.data.StorageSortBy
import com.harkenizer.app.data.ThemeMode
import com.harkenizer.app.data.formatDurationShort
import com.harkenizer.app.data.formatHumanBytes
import com.harkenizer.app.data.sortStorageItems
import com.harkenizer.app.gemini.GeminiSummarizer
import com.harkenizer.app.gemini.NanoStatus
import com.harkenizer.app.gemini.VoicePreviewState
import com.harkenizer.app.integrations.DeviceIntegrationTools
import com.harkenizer.app.integrations.SyncedCalendarInfo
import com.harkenizer.app.stt.ModelStatus
import com.harkenizer.app.stt.OfflineModelStatus
import com.harkenizer.app.ui.settings.AddMcpServerDialog
import com.harkenizer.app.ui.settings.ConnectorsSectionContent
import com.harkenizer.app.ui.settings.McpServerRow
import com.harkenizer.app.ui.settings.RecordVoiceProfileDialog
import com.harkenizer.app.ui.settings.VoiceProfileRow
import com.harkenizer.app.ui.theme.colorThemeSwatches
import com.harkenizer.app.voice.VoiceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: OmiViewModel,
    onOpenBatterySettings: () -> Unit,
    onOpenUsageDialog: () -> Unit,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val liveSttStatuses by viewModel.liveSttStatuses.collectAsStateWithLifecycle()
    val highAccuracyStatuses by viewModel.highAccuracySttStatuses.collectAsStateWithLifecycle()
    val groqApiKeyTestState by viewModel.groqApiKeyTestState.collectAsStateWithLifecycle()
    val serviceRunning by viewModel.serviceRunning.collectAsStateWithLifecycle()
    val apiKeyTestState by viewModel.apiKeyTestState.collectAsStateWithLifecycle()
    val voicePreviewState by viewModel.voicePreviewState.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val mcpBusyServerId by viewModel.mcpBusyServerId.collectAsStateWithLifecycle()
    val voiceProfiles by viewModel.voiceProfiles.collectAsStateWithLifecycle()
    val voiceRecorderState by viewModel.voiceRecorderState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val hasStorageService by viewModel.hasStorageService.collectAsStateWithLifecycle()
    val pendantStorageOverview by viewModel.pendantStorageOverview.collectAsStateWithLifecycle()
    val storageSummary by viewModel.recordingStorageSummary.collectAsStateWithLifecycle()
    val digestGenState by viewModel.digestGenerationState.collectAsStateWithLifecycle()
    val directIntegrations by viewModel.directIntegrations.collectAsStateWithLifecycle()
    val directAuthBusy by viewModel.directAuthBusy.collectAsStateWithLifecycle()
    val nanoPromptStatus by viewModel.nanoPromptStatus.collectAsStateWithLifecycle()
    val nanoSpeechStatus by viewModel.nanoSpeechStatus.collectAsStateWithLifecycle()
    val queuedSummaryCount by viewModel.queuedSummaryCount.collectAsStateWithLifecycle()
    val availableSummaryModels by viewModel.availableSummaryModels.collectAsStateWithLifecycle()
    val availableLiveModels by viewModel.availableLiveModels.collectAsStateWithLifecycle()
    val isRefreshingModels by viewModel.isRefreshingModels.collectAsStateWithLifecycle()
    val modelsRefreshNote by viewModel.modelsRefreshNote.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var apiKeyDraft by remember { mutableStateOf(settings.geminiApiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var groqKeyDraft by remember { mutableStateOf(settings.groqApiKey) }
    var showGroqKey by remember { mutableStateOf(false) }
    var showSetupSteps by remember { mutableStateOf(settings.geminiApiKey.isBlank()) }
    var promptDraft by remember { mutableStateOf(settings.systemPrompt) }
    var showAddMcpDialog by remember { mutableStateOf(false) }
    var showVoiceRecorderDialog by remember { mutableStateOf(false) }
    var redoingProfile by remember { mutableStateOf<VoiceProfile?>(null) }
    var renamingProfile by remember { mutableStateOf<VoiceProfile?>(null) }
    var deletingProfile by remember { mutableStateOf<VoiceProfile?>(null) }
    var storageSortBy by remember { mutableStateOf(StorageSortBy.FILE_SIZE) }
    var storageSortDescending by remember { mutableStateOf(true) }
    var showAllStorageItems by remember { mutableStateOf(false) }
    var deletingStorageItem by remember { mutableStateOf<RecordingStorageItem?>(null) }

    val deviceTools = remember(context) { DeviceIntegrationTools(context) }
    var hasCalendarPerm by remember { mutableStateOf(deviceTools.hasCalendarPermission()) }
    var hasContactsPerm by remember { mutableStateOf(deviceTools.hasContactsPermission()) }
    var syncedCalendars by remember { mutableStateOf<List<SyncedCalendarInfo>>(emptyList()) }

    val integrationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasCalendarPerm = deviceTools.hasCalendarPermission()
        hasContactsPerm = deviceTools.hasContactsPermission()
    }

    LaunchedEffect(hasCalendarPerm) {
        syncedCalendars = if (hasCalendarPerm) {
            withContext(Dispatchers.IO) { deviceTools.listSyncedCalendars() }
        } else {
            emptyList()
        }
    }

    val isNanoSupported = nanoPromptStatus is NanoStatus.Available ||
        nanoPromptStatus is NanoStatus.Downloadable ||
        nanoPromptStatus is NanoStatus.Downloading
    val effectiveProcessingMode = ProcessingMode.resolveEffectiveMode(settings.processingMode, isNanoSupported)
    val effectiveLiveVoiceMode = LiveVoiceMode.resolveEffectiveMode(
        selected = settings.liveVoiceMode,
        isNanoSupported = isNanoSupported,
        hasApiKey = settings.geminiApiKey.isNotBlank()
    )
    val needsCloudApiKey = settings.geminiApiKey.isBlank() &&
        (effectiveProcessingMode != ProcessingMode.ON_DEVICE_NANO ||
            effectiveLiveVoiceMode != LiveVoiceMode.ON_DEVICE_NANO)

    var expandedSections by remember {
        mutableStateOf(
            if (needsCloudApiKey) setOf("api_keys") else emptySet()
        )
    }

    fun toggleSection(key: String) {
        expandedSections = if (key in expandedSections) {
            expandedSections - key
        } else {
            expandedSections + key
        }
    }

    fun openApiKeysCard() {
        expandedSections = expandedSections + "api_keys"
        coroutineScope.launch {
            listState.animateScrollToItem(1)
        }
    }

    LaunchedEffect(settings.geminiApiKey) {
        if (apiKeyDraft.isBlank() && settings.geminiApiKey.isNotBlank()) {
            apiKeyDraft = settings.geminiApiKey
        }
        if (settings.geminiApiKey.isNotBlank()) {
            viewModel.refreshAvailableModels()
        }
    }
    LaunchedEffect(settings.groqApiKey) {
        if (groqKeyDraft.isBlank() && settings.groqApiKey.isNotBlank()) {
            groqKeyDraft = settings.groqApiKey
        }
    }
    LaunchedEffect(apiKeyTestState) {
        if (apiKeyTestState is ApiKeyTestState.Valid) {
            showSetupSteps = false
        }
    }
    LaunchedEffect(settings.systemPrompt) {
        if (promptDraft.isBlank() && settings.systemPrompt.isNotBlank()) {
            promptDraft = settings.systemPrompt
        }
    }

    fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Could not open browser for $url", Toast.LENGTH_SHORT).show()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Live"
                        )
                    }
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                CornerUsagePieBadge(usage = usage, onClick = onOpenUsageDialog)
            }
        }

        // ───────────────────────────── GROUP 1: AI & TRANSCRIPTION ─────────────────────────────
        item {
            SettingsGroupHeader("AI & Transcription")
        }

        // 1. Unified API Keys (Google Gemini + Groq Free Cloud Whisper)
        item {
            val geminiStatusShort = when {
                apiKeyTestState is ApiKeyTestState.Valid -> "Gemini verified"
                apiKeyTestState is ApiKeyTestState.Invalid -> "Gemini error"
                settings.geminiApiKey.isNotBlank() -> "Gemini saved"
                else -> "Gemini not set"
            }
            val groqStatusShort = when {
                groqApiKeyTestState is ApiKeyTestState.Valid -> "Groq verified"
                groqApiKeyTestState is ApiKeyTestState.Invalid -> "Groq error"
                settings.groqApiKey.isNotBlank() -> "Groq saved"
                else -> "Groq not set"
            }
            SettingsSectionCard(
                title = "API Keys",
                subtitle = "$geminiStatusShort • $groqStatusShort",
                icon = Icons.Rounded.Key,
                expanded = "api_keys" in expandedSections,
                onToggle = { toggleSection("api_keys") }
            ) {
                // Subsection A: Google Gemini API
                Text(
                    text = "Google Gemini API",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                if (settings.geminiApiKey.isNotBlank() || apiKeyTestState is ApiKeyTestState.Valid) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (apiKeyTestState is ApiKeyTestState.Valid) {
                                    "Connected & verified with Google Gemini"
                                } else {
                                    "Gemini API key saved"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showSetupSteps = !showSetupSteps }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (showSetupSteps) "Hide guide" else "Guide",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                imageVector = if (showSetupSteps) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showSetupSteps || settings.geminiApiKey.isBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GuidedStepRow(
                            stepNumber = "1",
                            title = "Open Google AI Studio & sign in",
                            body = "Use your Google account — Google AI Pro plans include monthly Google Developer Program API credits you can claim in AI Studio."
                        )

                        FilledTonalButton(
                            onClick = { openUrl("https://aistudio.google.com/apikey") },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Google AI Studio (Get API Key)", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        TextButton(
                            onClick = { openUrl("https://developers.google.com/program/plans-and-pricing") },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Learn about Google AI Pro monthly API credits")
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }

                        GuidedStepRow(
                            stepNumber = "2",
                            title = "Create & copy your API key",
                            body = "Tap \"Create API key\" in Google AI Studio and copy the code (it starts with AIza...)."
                        )

                        GuidedStepRow(
                            stepNumber = "3",
                            title = "Paste & verify below",
                            body = "Tap Paste below, then tap Save & Verify Key to test your connection."
                        )
                    }
                }

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = {
                        apiKeyDraft = it
                        viewModel.resetApiKeyTestState()
                    },
                    label = { Text("Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val pasted = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                    if (!pasted.isNullOrBlank()) {
                                        apiKeyDraft = pasted
                                        viewModel.resetApiKeyTestState()
                                        Toast.makeText(context, "Pasted from clipboard", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste API key")
                            }
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle visibility"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (apiKeyTestState is ApiKeyTestState.Invalid) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = (apiKeyTestState as ApiKeyTestState.Invalid).message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Button(
                    onClick = { viewModel.saveAndVerifyGeminiApiKey(apiKeyDraft) },
                    enabled = apiKeyTestState !is ApiKeyTestState.Testing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (apiKeyTestState is ApiKeyTestState.Testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Checking connection...")
                    } else {
                        Text(
                            if (apiKeyTestState is ApiKeyTestState.Valid && apiKeyDraft.trim() == settings.geminiApiKey) {
                                "Verified & Saved ✓"
                            } else {
                                "Save & Verify Key"
                            }
                        )
                    }
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                // Subsection B: Groq API Key (Optional — Free Cloud Whisper)
                Text(
                    text = "Groq API Key (Optional — Free Cloud Whisper)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Used only when you pick Groq Free under Transcription for Whisper Large-v3 Turbo (~8 hrs/day free, 99+ languages).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (settings.groqApiKey.isNotBlank() || groqApiKeyTestState is ApiKeyTestState.Valid) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (groqApiKeyTestState is ApiKeyTestState.Valid) {
                                "Verified & ready for Whisper Large-v3 Turbo"
                            } else {
                                "Groq API key saved"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                OutlinedTextField(
                    value = groqKeyDraft,
                    onValueChange = {
                        groqKeyDraft = it
                        viewModel.resetGroqApiKeyTestState()
                    },
                    label = { Text("Groq API Key (gsk_...)") },
                    singleLine = true,
                    visualTransformation = if (showGroqKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        Row {
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = cm?.primaryClip?.getItemAt(0)
                                        ?.coerceToText(context)?.toString()
                                        ?.replace(Regex("\\s+"), "").orEmpty()
                                    if (clip.isNotBlank()) {
                                        groqKeyDraft = clip
                                        viewModel.resetGroqApiKeyTestState()
                                        Toast.makeText(context, "Pasted from clipboard", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = "Paste Groq key"
                                )
                            }
                            IconButton(onClick = { showGroqKey = !showGroqKey }) {
                                Icon(
                                    imageVector = if (showGroqKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showGroqKey) "Hide key" else "Show key"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.saveAndVerifyGroqApiKey(groqKeyDraft) },
                        enabled = groqApiKeyTestState !is ApiKeyTestState.Testing,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            if (groqApiKeyTestState is ApiKeyTestState.Testing) {
                                "Verifying..."
                            } else {
                                "Save & Verify"
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = { openUrl("https://console.groq.com/login") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Get Free Key")
                    }
                }

                val groqStatusText = when (val st = groqApiKeyTestState) {
                    is ApiKeyTestState.Testing -> "Checking key with Groq..."
                    is ApiKeyTestState.Valid -> "Verified & ready for Whisper Large-v3 Turbo"
                    is ApiKeyTestState.Invalid -> "Invalid: ${st.message}"
                    ApiKeyTestState.Idle -> if (settings.groqApiKey.isNotBlank()) {
                        "Key saved — tap Save & Verify to re-check"
                    } else {
                        "Not configured yet — sign in at console.groq.com/login, create an API key, and paste it above"
                    }
                }
                val groqStatusColor = when (groqApiKeyTestState) {
                    is ApiKeyTestState.Valid -> MaterialTheme.colorScheme.tertiary
                    is ApiKeyTestState.Invalid -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = groqStatusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = groqStatusColor
                )
                Text(
                    text = "Privacy: Groq uploads audio to Groq's cloud API for transcription. Choose Parakeet 0.6B or Whisper Small/Base for 100% offline processing.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Tip: Groq blocks VPN by Google and most VPNs (HTTP 403). Exclude Harkenizer in VPN by Google settings (or pause VPN) when using Groq, or pick Parakeet 0.6B / Whisper to stay 100% offline with VPN on.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 2. Transcription (Selectable Live Streaming Model + High-Accuracy Refinement)
        item {
            val selectedLive = settings.liveSttModel
            val selectedLiveStatus = liveSttStatuses[selectedLive] ?: ModelStatus.NotDownloaded
            val selectedHd = settings.highAccuracySttModel
            val selectedHdStatus = if (selectedHd == HighAccuracySttModel.NONE || selectedHd.isCloud) {
                null
            } else {
                highAccuracyStatuses[selectedHd] ?: OfflineModelStatus.NotDownloaded
            }
            val sttSubtitle = when {
                selectedHd == HighAccuracySttModel.GROQ_WHISPER_TURBO && settings.groqApiKey.isNotBlank() ->
                    "${selectedLive.shortLabel} + Groq Free ready"
                selectedHd == HighAccuracySttModel.GROQ_WHISPER_TURBO ->
                    "${selectedLive.shortLabel} + Groq Free (add key)"
                selectedHd != HighAccuracySttModel.NONE && selectedHdStatus is OfflineModelStatus.Ready ->
                    "${selectedLive.shortLabel} + ${selectedHd.shortLabel} ready"
                selectedHd != HighAccuracySttModel.NONE && selectedHdStatus is OfflineModelStatus.Downloading ->
                    "Downloading ${selectedHd.shortLabel}..."
                selectedHd != HighAccuracySttModel.NONE && selectedHdStatus is OfflineModelStatus.Extracting ->
                    "Extracting ${selectedHd.shortLabel}..."
                selectedLiveStatus is ModelStatus.Ready -> "${selectedLive.shortLabel} ready"
                selectedLiveStatus is ModelStatus.Downloading -> "Downloading ${selectedLive.shortLabel}..."
                selectedLiveStatus is ModelStatus.Extracting -> "Extracting ${selectedLive.shortLabel}..."
                selectedLiveStatus is ModelStatus.Error -> "Download error"
                else -> "Not downloaded"
            }
            SettingsSectionCard(
                title = "Transcription",
                subtitle = sttSubtitle,
                icon = Icons.Rounded.Memory,
                expanded = "transcription" in expandedSections,
                onToggle = { toggleSection("transcription") }
            ) {
                Text(
                    text = "Live Captions (On-Device Streaming)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LiveSttModel.entries.forEach { model ->
                        FilterChip(
                            selected = selectedLive == model,
                            onClick = { viewModel.setLiveSttModel(model) },
                            label = { Text(model.shortLabel) }
                        )
                    }
                }
                Text(
                    text = "${selectedLive.label} • ${selectedLive.description}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when (val st = selectedLiveStatus) {
                    is ModelStatus.Ready -> {
                        Text(
                            text = if (st.sizeMb > 0f) {
                                "Installed (${"%.0f".format(st.sizeMb)} MB) — active for live captions"
                            } else {
                                "Installed & active for live captions"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        OutlinedButton(
                            onClick = { viewModel.deleteSttModel(selectedLive) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (st.sizeMb > 0f) {
                                    "Remove ${selectedLive.shortLabel} (${"%.0f".format(st.sizeMb)} MB)"
                                } else {
                                    "Remove ${selectedLive.shortLabel} (${selectedLive.sizeLabel})"
                                }
                            )
                        }
                    }
                    is ModelStatus.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = { st.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Downloading ${selectedLive.shortLabel}: ${"%.0f".format(st.downloadedMb)} / ${"%.0f".format(st.totalMb)} MB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is ModelStatus.Extracting -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Extracting & optimizing ${selectedLive.shortLabel}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is ModelStatus.Error -> {
                        Text(
                            text = "Error: ${st.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(
                            onClick = { viewModel.downloadSttModel(selectedLive) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Retry Download (${selectedLive.sizeLabel})")
                        }
                    }
                    ModelStatus.NotDownloaded -> {
                        Button(
                            onClick = { viewModel.downloadSttModel(selectedLive) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Download ${selectedLive.shortLabel} (${selectedLive.sizeLabel})")
                        }
                    }
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                Text(
                    text = "High-Accuracy Refinement (Post-Recording & Imports)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Refines saved recordings & imports for $0 after live capture ends, using offline Parakeet/Whisper or free Groq cloud Whisper.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HighAccuracySttModel.entries.forEach { model ->
                        FilterChip(
                            selected = selectedHd == model,
                            onClick = { viewModel.setHighAccuracySttModel(model) },
                            label = { Text(model.shortLabel) }
                        )
                    }
                }
                Text(
                    text = "${selectedHd.label} • ${selectedHd.description}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (selectedHd == HighAccuracySttModel.GROQ_WHISPER_TURBO) {
                    val hasGroqKey = settings.groqApiKey.isNotBlank()
                    val groqCardColor = if (hasGroqKey) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        color = groqCardColor.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (hasGroqKey) {
                                    "Groq API key ready — refines recordings via Whisper Large-v3 Turbo"
                                } else {
                                    "Groq API key required — add a free key in API Keys above"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = groqCardColor,
                                fontWeight = FontWeight.Medium
                            )
                            FilledTonalButton(
                                onClick = { openApiKeysCard() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (hasGroqKey) {
                                        "Manage Groq Key in API Keys"
                                    } else {
                                        "Configure Groq Key in API Keys"
                                    }
                                )
                            }
                        }
                    }
                } else if (selectedHd != HighAccuracySttModel.NONE) {
                    when (val st = selectedHdStatus ?: OfflineModelStatus.NotDownloaded) {
                        is OfflineModelStatus.Ready -> {
                            Text(
                                text = "Installed (${"%.0f".format(st.sizeMb)} MB) — auto-refines recordings offline",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            OutlinedButton(
                                onClick = { viewModel.deleteHighAccuracySttModel(selectedHd) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Remove ${selectedHd.shortLabel} (${"%.0f".format(st.sizeMb)} MB)")
                            }
                        }
                        is OfflineModelStatus.Downloading -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LinearProgressIndicator(
                                    progress = { st.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Downloading ${selectedHd.shortLabel}: ${"%.0f".format(st.downloadedMb)} / ${"%.0f".format(st.totalMb)} MB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        is OfflineModelStatus.Extracting -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "Extracting & optimizing ${selectedHd.shortLabel}...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        is OfflineModelStatus.Error -> {
                            Text(
                                text = "Error: ${st.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = { viewModel.downloadHighAccuracySttModel(selectedHd) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Retry Download (${selectedHd.sizeLabel})")
                            }
                        }
                        OfflineModelStatus.NotDownloaded -> {
                            Button(
                                onClick = { viewModel.downloadHighAccuracySttModel(selectedHd) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Download ${selectedHd.shortLabel} (${selectedHd.sizeLabel})")
                            }
                        }
                    }
                }
            }
        }

        // 3. AI Processing & Summaries (Mode, Cloud Model, Batch Schedule, Digests & TODOs)
        item {
            val modeLabel = if (settings.processingMode == ProcessingMode.AUTO) {
                "Auto (${effectiveProcessingMode.shortLabel})"
            } else {
                effectiveProcessingMode.shortLabel
            }
            val queueSuffix = if (queuedSummaryCount > 0) " • $queuedSummaryCount queued" else ""
            SettingsSectionCard(
                title = "AI Processing & Summaries",
                subtitle = "$modeLabel • ${settings.autoSummarySchedule.shortLabel} • TODOs: ${settings.todoGenerationLevel.label}$queueSuffix",
                icon = Icons.Rounded.AutoAwesome,
                expanded = "ai_summaries" in expandedSections,
                onToggle = { toggleSection("ai_summaries") }
            ) {
                val (nanoBadgeText, nanoBadgeColor) = when (val st = nanoPromptStatus) {
                    NanoStatus.Checking -> "Checking Gemini Nano support on this phone..." to MaterialTheme.colorScheme.onSurfaceVariant
                    NanoStatus.Available -> "Gemini Nano Ready on this device — Free & Offline for Summaries & Live Voice ($0/day)" to MaterialTheme.colorScheme.tertiary
                    NanoStatus.Downloadable -> "Gemini Nano supported on this phone — tap Download for free offline summaries & voice" to MaterialTheme.colorScheme.primary
                    is NanoStatus.Downloading -> {
                        val mb = st.bytesDownloaded / (1024f * 1024f)
                        if (mb > 0.1f) {
                            "Downloading Gemini Nano (%.1f MB)...".format(Locale.US, mb) to MaterialTheme.colorScheme.primary
                        } else {
                            "Downloading Gemini Nano via AICore..." to MaterialTheme.colorScheme.primary
                        }
                    }
                    is NanoStatus.Unavailable -> "Gemini Nano unavailable (${st.reason}) — Auto uses Low-Cost Cloud" to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    color = nanoBadgeColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = nanoBadgeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = nanoBadgeColor,
                            fontWeight = FontWeight.Medium
                        )
                        if (nanoPromptStatus is NanoStatus.Downloadable || nanoSpeechStatus is NanoStatus.Downloadable) {
                            FilledTonalButton(
                                onClick = { viewModel.downloadGeminiNano() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Download Gemini Nano (Free On-Device)")
                            }
                        }
                    }
                }

                Text(
                    text = "Processing Mode",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProcessingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.processingMode == mode,
                            onClick = { viewModel.setProcessingMode(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }
                Text(
                    text = if (settings.processingMode == ProcessingMode.AUTO) {
                        "Auto active: ${effectiveProcessingMode.label} — ${effectiveProcessingMode.description}"
                    } else {
                        settings.processingMode.description
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cloud Summarization Model",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (settings.geminiApiKey.isNotBlank()) {
                        TextButton(
                            onClick = { viewModel.refreshAvailableModels() },
                            enabled = !isRefreshingModels
                        ) {
                            if (isRefreshingModels) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Refreshing...")
                            } else {
                                Text("Refresh")
                            }
                        }
                    }
                }
                val summaryModelOptions = remember(availableSummaryModels, settings.summaryModel) {
                    (availableSummaryModels + settings.summaryModel).filter { it.isNotBlank() }.distinct()
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    summaryModelOptions.forEach { model ->
                        FilterChip(
                            selected = settings.summaryModel == model,
                            onClick = { viewModel.setSummaryModel(model) },
                            label = { Text(model) }
                        )
                    }
                }
                Text(
                    text = GeminiSummarizer.describeSummaryModel(settings.summaryModel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!modelsRefreshNote.isNullOrBlank()) {
                    Text(
                        text = modelsRefreshNote.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Auto-Summary Batch Schedule",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutoSummarySchedule.entries.forEach { schedule ->
                        FilterChip(
                            selected = settings.autoSummarySchedule == schedule,
                            onClick = { viewModel.setAutoSummarySchedule(schedule) },
                            label = { Text(schedule.label) }
                        )
                    }
                }
                Text(
                    text = if (settings.autoSummarySchedule == AutoSummarySchedule.MANUAL_ONLY) {
                        "Manual only: transcripts stay saved locally with $0 automatic API spend until you tap Summarize."
                    } else {
                        "Conversations queue locally and batch together ${settings.autoSummarySchedule.label.lowercase()} to cut overhead."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (queuedSummaryCount > 0) {
                    Button(
                        onClick = {
                            viewModel.runSummaryBatchNow()
                            Toast.makeText(context, "Summarizing $queuedSummaryCount queued recording(s)...", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Summarize Queued Now ($queuedSummaryCount)")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                ToggleRow(
                    title = "Daily summary",
                    subtitle = "Automatically summarize yesterday's recordings & extract TODOs the first time you open Harkenizer each day.",
                    checked = settings.dailySummariesEnabled,
                    onCheckedChange = { viewModel.setDailySummariesEnabled(it) }
                )

                ToggleRow(
                    title = "Weekly summary",
                    subtitle = "Automatically summarize last week's recordings & extract TODOs the first time you open Harkenizer each week.",
                    checked = settings.weeklySummariesEnabled,
                    onCheckedChange = { viewModel.setWeeklySummariesEnabled(it) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                TodoGenerationSlider(
                    level = settings.todoGenerationLevel,
                    onLevelChange = { viewModel.setTodoGenerationLevel(it) }
                )

                val isBusy = digestGenState is DigestGenerationState.Generating
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.generateCurrentDaySummary() },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Summarize Today")
                    }
                    OutlinedButton(
                        onClick = { viewModel.generateCurrentWeekSummary() },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("This Week")
                    }
                }

                when (val st = digestGenState) {
                    is DigestGenerationState.Generating -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                text = st.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    is DigestGenerationState.Success -> {
                        Text(
                            text = st.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    is DigestGenerationState.Error -> {
                        Text(
                            text = st.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    DigestGenerationState.Idle -> Unit
                }
            }
        }

        // 4. Live Voice Assistant (Engine, Cloud Live Model, Spoken Voice & System Prompt)
        item {
            val liveSubtitle = if (effectiveLiveVoiceMode == LiveVoiceMode.ON_DEVICE_NANO) {
                "Nano Free"
            } else {
                "${settings.liveModel} • ${settings.liveVoice}"
            }
            SettingsSectionCard(
                title = "Live Voice Assistant",
                subtitle = liveSubtitle,
                icon = Icons.Rounded.Tune,
                expanded = "live_voice" in expandedSections,
                onToggle = { toggleSection("live_voice") }
            ) {
                Text(
                    text = "Live Voice Engine",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LiveVoiceMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.liveVoiceMode == mode,
                            onClick = { viewModel.setLiveVoiceMode(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }
                Text(
                    text = if (settings.liveVoiceMode == LiveVoiceMode.AUTO) {
                        "Auto active: ${effectiveLiveVoiceMode.label} — ${effectiveLiveVoiceMode.description}"
                    } else {
                        settings.liveVoiceMode.description
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Gemini Live 2-Way Voice Model",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary
                )
                val liveModelOptions = remember(availableLiveModels, settings.liveModel) {
                    (availableLiveModels + settings.liveModel).filter { it.isNotBlank() }.distinct()
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    liveModelOptions.forEach { model ->
                        FilterChip(
                            selected = settings.liveModel == model,
                            onClick = { viewModel.setLiveModel(model) },
                            label = { Text(model) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Gemini Spoken Voice",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = when (val vp = voicePreviewState) {
                            is VoicePreviewState.Loading -> "Loading ${vp.voiceName}..."
                            is VoicePreviewState.Playing -> "Playing ${vp.voiceName}..."
                            is VoicePreviewState.Error -> "Preview unavailable"
                            VoicePreviewState.Idle -> "Tap a voice to hear sample"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppSettings.AVAILABLE_VOICES.forEach { voice ->
                        val isLoadingThis = voicePreviewState is VoicePreviewState.Loading &&
                            (voicePreviewState as VoicePreviewState.Loading).voiceName == voice
                        val isPlayingThis = voicePreviewState is VoicePreviewState.Playing &&
                            (voicePreviewState as VoicePreviewState.Playing).voiceName == voice

                        FilterChip(
                            selected = settings.liveVoice == voice,
                            onClick = { viewModel.setLiveVoice(voice) },
                            leadingIcon = {
                                if (isLoadingThis) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = "Preview $voice",
                                        tint = if (isPlayingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            },
                            label = { Text(voice) }
                        )
                    }
                }
                if (voicePreviewState is VoicePreviewState.Error) {
                    Text(
                        text = (voicePreviewState as VoicePreviewState.Error).message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "System Prompt / Assistant Persona",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = { promptDraft = it },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { viewModel.setSystemPrompt(promptDraft) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save System Prompt")
                }
            }
        }

        // ───────────────────────────── GROUP 2: CAPTURE & AUDIO ─────────────────────────────
        item {
            SettingsGroupHeader("Capture & Audio")
        }

        // 5. Recording & Pendant (Conversation Detection + Pendant & Service Controls)
        item {
            SettingsSectionCard(
                title = "Recording & Pendant",
                subtitle = "${settings.pendantCaptureMode.shortLabel} • ${settings.silenceTimeoutSeconds}s silence • ${if (serviceRunning) "Service running" else "Service stopped"}",
                icon = Icons.Rounded.BluetoothAudio,
                expanded = "pendant" in expandedSections,
                onToggle = { toggleSection("pendant") }
            ) {
                Text(
                    text = "Conversation Detection",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "End conversation after ${settings.silenceTimeoutSeconds}s of silence",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Slider(
                    value = settings.silenceTimeoutSeconds.toFloat(),
                    onValueChange = { viewModel.setSilenceTimeoutSeconds(it.toInt()) },
                    valueRange = 4f..90f
                )

                ToggleRow(
                    title = "Only capture real conversations",
                    subtitle = "Discard short ambient blips, TV snippets, and filler chatter before saving or summarizing.",
                    checked = settings.onlyCaptureRealConversations,
                    onCheckedChange = { viewModel.setOnlyCaptureRealConversations(it) }
                )

                if (settings.onlyCaptureRealConversations) {
                    Text(
                        text = "Minimum ${settings.minConversationWords} words",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = settings.minConversationWords.toFloat(),
                        onValueChange = { viewModel.setMinConversationWords(it.toInt()) },
                        valueRange = 5f..80f
                    )

                    Text(
                        text = "Minimum ${settings.minConversationSeconds}s of active speech",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = settings.minConversationSeconds.toFloat(),
                        onValueChange = { viewModel.setMinConversationSeconds(it.toInt()) },
                        valueRange = 3f..45f
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Pendant Capture & Offline Sync",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PendantCaptureMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.pendantCaptureMode == mode,
                            onClick = { viewModel.setPendantCaptureMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
                Text(
                    text = settings.pendantCaptureMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = "Auto-Sync Schedule",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PendantSyncSchedule.entries.forEach { schedule ->
                        FilterChip(
                            selected = settings.pendantSyncSchedule == schedule,
                            onClick = { viewModel.setPendantSyncSchedule(schedule) },
                            label = { Text(schedule.label) }
                        )
                    }
                }

                if (settings.pendantSyncSchedule.intervalMs > 0L) {
                    ToggleRow(
                        title = "Only auto-sync while charging",
                        subtitle = "Wait until the phone is plugged in before starting scheduled pendant transfers.",
                        checked = settings.pendantSyncOnlyWhileCharging,
                        onCheckedChange = { viewModel.setPendantSyncOnlyWhileCharging(it) }
                    )
                }

                ToggleRow(
                    title = "Auto-sync out-of-range recordings on reconnect",
                    subtitle = "Automatically recover audio saved on the pendant while disconnected from Bluetooth.",
                    checked = settings.autoSyncPendantOnReconnect,
                    onCheckedChange = { viewModel.setAutoSyncPendantOnReconnect(it) }
                )

                ToggleRow(
                    title = "Clear pendant storage after successful sync",
                    subtitle = "Only frees onboard storage after audio is saved to the phone and inserted into the database.",
                    checked = settings.autoClearPendantAfterSync,
                    onCheckedChange = { viewModel.setAutoClearPendantAfterSync(it) }
                )

                if (hasStorageService &&
                    (connectionState == BleConnectionState.CONNECTED || connectionState == BleConnectionState.STREAMING)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.syncAllPendantRecordings() },
                        enabled = !pendantStorageOverview.isSyncing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (pendantStorageOverview.isSyncing) {
                                "Syncing Pendant (${(pendantStorageOverview.overallProgress * 100).toInt()}%)..."
                            } else {
                                "Sync Pendant Storage Now"
                            }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Pendant & Service",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                ToggleRow(
                    title = "Use Omi Pendant Mic for Gemini Live",
                    subtitle = "Stream voice from the pendant during 2-way calls. Turn off to use the phone/earbud mic for hardware echo cancellation.",
                    checked = settings.usePendantMicForLive,
                    onCheckedChange = { viewModel.setUsePendantMicForLive(it) }
                )

                ToggleRow(
                    title = "Auto-Reconnect to Paired Pendant",
                    subtitle = "Automatically reconnect whenever your Omi pendant comes back into Bluetooth range.",
                    checked = settings.autoReconnect,
                    onCheckedChange = { viewModel.setAutoReconnect(it) }
                )

                ToggleRow(
                    title = "Auto-Start on Phone Reboot",
                    subtitle = "Restart the always-on background service automatically after your phone boots.",
                    checked = settings.autoStartOnBoot,
                    onCheckedChange = { viewModel.setAutoStartOnBoot(it) }
                )

                OutlinedButton(
                    onClick = onOpenBatterySettings,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Disable Battery Optimization (Recommended)")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (serviceRunning) {
                        OutlinedButton(
                            onClick = { viewModel.stopService() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Stop Always-On Service")
                        }
                    } else {
                        Button(
                            onClick = { viewModel.ensureServiceStarted() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Start Always-On Service")
                        }
                    }
                    if (settings.savedDeviceAddress.isNotBlank()) {
                        OutlinedButton(
                            onClick = { viewModel.forgetSavedDevice() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Forget Pendant")
                        }
                    }
                }
            }
        }

        // 6. Voice Profiles (Speaker Recognition)
        item {
            val voiceSubtitle = when (voiceProfiles.size) {
                0 -> "No voices enrolled yet"
                1 -> "1 voice enrolled (${voiceProfiles.first().name})"
                else -> "${voiceProfiles.size} voices enrolled"
            }
            SettingsSectionCard(
                title = "Voice Profiles",
                subtitle = voiceSubtitle,
                icon = Icons.Rounded.RecordVoiceOver,
                expanded = "voices" in expandedSections,
                onToggle = { toggleSection("voices") }
            ) {
                Text(
                    text = "Enroll people's voices by recording a short 5–10 second sample. Harkenizer automatically matches their voices and displays their names in transcriptions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (voiceProfiles.isEmpty()) {
                    Text(
                        text = "No voice profiles saved yet. Add yourself or frequent contacts so their names appear automatically in transcripts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    voiceProfiles.forEach { profile ->
                        val samplePlayId = -(profile.id.hashCode().toLong().let { if (it == 0L) 1L else kotlin.math.abs(it) })
                        VoiceProfileRow(
                            profile = profile,
                            isPlaying = playbackState.activeId == samplePlayId && playbackState.isPlaying,
                            onPlayPause = {
                                viewModel.togglePlayVoiceSample(samplePlayId, profile.audioFilePath)
                            },
                            onRedo = {
                                viewModel.cancelVoiceProfileRecording()
                                redoingProfile = profile
                                showVoiceRecorderDialog = true
                            },
                            onRename = { renamingProfile = profile },
                            onDelete = { deletingProfile = profile }
                        )
                    }
                }

                FilledTonalButton(
                    onClick = {
                        viewModel.cancelVoiceProfileRecording()
                        redoingProfile = null
                        showVoiceRecorderDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Voice Profile", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // ───────────────────────────── GROUP 3: INTEGRATIONS ─────────────────────────────
        item {
            SettingsGroupHeader("Integrations")
        }

        // 7. Connectors (Google, Microsoft 365 & On-Device Calendar/Contacts)
        item {
            val activeNames = buildList {
                if (directIntegrations.google.isSignedIn && directIntegrations.google.enabled) add("Google")
                if (directIntegrations.m365.isSignedIn && directIntegrations.m365.enabled) add("Microsoft 365")
                if (hasCalendarPerm) add("Phone Calendar")
                if (hasContactsPerm) add("Contacts")
            }
            val connectorsSubtitle = if (activeNames.isEmpty()) {
                "Tap to connect Google, M365, or phone"
            } else {
                activeNames.joinToString(" • ")
            }
            SettingsSectionCard(
                title = "Connectors",
                subtitle = connectorsSubtitle,
                icon = Icons.Rounded.Cloud,
                expanded = "connectors" in expandedSections,
                onToggle = { toggleSection("connectors") }
            ) {
                ConnectorsSectionContent(
                    directIntegrations = directIntegrations,
                    directAuthBusy = directAuthBusy,
                    hasCalendarPerm = hasCalendarPerm,
                    hasContactsPerm = hasContactsPerm,
                    syncedCalendars = syncedCalendars,
                    onStartGoogleSignIn = { id, secret ->
                        viewModel.startGoogleSignIn(
                            clientId = id,
                            clientSecret = secret,
                            onOAuthUrlReady = { url -> openUrl(url) },
                            onMessage = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                        )
                    },
                    onSaveGoogleConfig = { id, secret -> viewModel.saveGoogleConfig(id, secret) },
                    onToggleGoogleEnabled = { viewModel.setGoogleEnabled(it) },
                    onSignOutGoogle = { viewModel.signOutGoogle() },
                    onStartM365SignIn = { id ->
                        viewModel.startM365SignIn(
                            clientId = id,
                            onOAuthUrlReady = { url -> openUrl(url) },
                            onMessage = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                        )
                    },
                    onSaveM365Config = { id -> viewModel.saveM365ClientId(id) },
                    onToggleM365Enabled = { viewModel.setM365Enabled(it) },
                    onSignOutM365 = { viewModel.signOutM365() },
                    onRequestPermissions = { perms -> integrationPermLauncher.launch(perms) },
                    onOpenUrl = { url -> openUrl(url) }
                )
            }
        }

        // 8. MCP Servers (External Tools)
        item {
            val enabledServers = mcpServers.count { it.enabled }
            val totalTools = mcpServers.filter { it.enabled }.sumOf { it.cachedTools.size }
            val mcpSubtitle = when {
                mcpServers.isEmpty() -> "None configured"
                totalTools > 0 -> "$enabledServers active • $totalTools tools"
                else -> "${mcpServers.size} server(s) configured"
            }
            SettingsSectionCard(
                title = "MCP Servers",
                subtitle = mcpSubtitle,
                icon = Icons.Rounded.Extension,
                expanded = "mcp" in expandedSections,
                onToggle = { toggleSection("mcp") }
            ) {
                Text(
                    text = "Connect remote Streamable HTTP MCP servers (such as Microsoft 365 Mail & Calendar) so Gemini Live can look up your emails, schedule, and tools on the fly during 2-way voice conversations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (mcpServers.isEmpty()) {
                    Text(
                        text = "No MCP servers configured yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    mcpServers.forEach { server ->
                        McpServerRow(
                            server = server,
                            isBusy = mcpBusyServerId == server.id,
                            onToggleEnabled = { viewModel.toggleMcpServerEnabled(server.id, it) },
                            onSignIn = {
                                viewModel.startMcpOAuth(
                                    serverId = server.id,
                                    onOAuthUrlReady = { url -> openUrl(url) },
                                    onMessage = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                                )
                            },
                            onRefreshTools = {
                                viewModel.refreshMcpTools(server.id) { msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDelete = { viewModel.deleteMcpServer(server.id) }
                        )
                    }
                }

                FilledTonalButton(
                    onClick = { showAddMcpDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add MCP Server", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // ───────────────────────────── GROUP 4: APP & STORAGE ─────────────────────────────
        item {
            SettingsGroupHeader("App & Storage")
        }

        // 9. Storage & Cleanup
        item {
            val totalSizeLabel = formatHumanBytes(storageSummary.totalBytes)
            val storageSubtitle = if (settings.autoDeleteLowSubstance) {
                "$totalSizeLabel • Auto-delete ${settings.lowSubstanceRetentionDays}d"
            } else {
                "$totalSizeLabel • Auto-delete off"
            }
            SettingsSectionCard(
                title = "Storage & Cleanup",
                subtitle = storageSubtitle,
                icon = Icons.Rounded.CleaningServices,
                expanded = "storage" in expandedSections,
                onToggle = { toggleSection("storage") }
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Total Recordings Size",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = totalSizeLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "${storageSummary.totalRecordings} recordings",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = formatDurationShort(storageSummary.totalDurationSeconds),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                ToggleRow(
                    title = "Auto-delete low-substance recordings",
                    subtitle = "Automatically remove trivial chatter or noise recordings (and their transcripts) after the period below. Starred recordings are NEVER auto-deleted.",
                    checked = settings.autoDeleteLowSubstance,
                    onCheckedChange = { viewModel.setAutoDeleteLowSubstance(it) }
                )

                if (settings.autoDeleteLowSubstance) {
                    val dayWord = if (settings.lowSubstanceRetentionDays == 1) "day" else "days"
                    Text(
                        text = "Auto-delete after ${settings.lowSubstanceRetentionDays} $dayWord",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = settings.lowSubstanceRetentionDays.toFloat(),
                        onValueChange = { viewModel.setLowSubstanceRetentionDays(it.toInt()) },
                        valueRange = 1f..90f
                    )
                }

                OutlinedButton(
                    onClick = {
                        viewModel.runLowSubstanceCleanupNow { count ->
                            val msg = if (count == 0) {
                                "No expired low-substance recordings to delete"
                            } else {
                                "Deleted $count expired low-substance recording(s)"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Run Cleanup Now")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Manage Recordings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                val sortedItems = remember(storageSummary.items, storageSortBy, storageSortDescending) {
                    sortStorageItems(storageSummary.items, storageSortBy, storageSortDescending)
                }

                if (sortedItems.isEmpty()) {
                    Text(
                        text = "No recordings stored on this device yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StorageSortBy.entries.forEach { option ->
                            FilterChip(
                                selected = storageSortBy == option,
                                onClick = { storageSortBy = option },
                                label = { Text(option.label) }
                            )
                        }
                        val dirLabel = when {
                            storageSortBy == StorageSortBy.FILE_SIZE && storageSortDescending -> "Largest"
                            storageSortBy == StorageSortBy.FILE_SIZE && !storageSortDescending -> "Smallest"
                            storageSortDescending -> "Longest"
                            else -> "Shortest"
                        }
                        FilterChip(
                            selected = true,
                            onClick = { storageSortDescending = !storageSortDescending },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (storageSortDescending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(dirLabel) }
                        )
                    }

                    val dateFormat = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
                    val visibleItems = if (showAllStorageItems) sortedItems else sortedItems.take(10)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        visibleItems.forEach { item ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            if (item.isStarred) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Star,
                                                    contentDescription = "Starred",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        val sizeStr = formatHumanBytes(item.fileSizeBytes)
                                        val durStr = formatDurationShort(item.durationSeconds)
                                        val dateStr = dateFormat.format(Date(item.timestampMs))
                                        val lowTag = if (item.isLowSubstance) " • low-substance" else ""
                                        Text(
                                            text = "$sizeStr • $durStr • $dateStr$lowTag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { deletingStorageItem = item }) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete recording",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (sortedItems.size > 10) {
                        TextButton(
                            onClick = { showAllStorageItems = !showAllStorageItems },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (showAllStorageItems) {
                                    "Show less"
                                } else {
                                    "Show all (${sortedItems.size})"
                                }
                            )
                        }
                    }
                }
            }

            deletingStorageItem?.let { item ->
                AlertDialog(
                    onDismissRequest = { deletingStorageItem = null },
                    title = { Text("Delete Recording?") },
                    text = {
                        Text(
                            "Permanently delete \"${item.title}\" (${formatHumanBytes(item.fileSizeBytes)}, ${formatDurationShort(item.durationSeconds)}) and its transcript?"
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.deleteTranscript(item.id)
                                deletingStorageItem = null
                                Toast.makeText(context, "Deleted recording", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { deletingStorageItem = null }) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }

        // 10. Appearance (Brightness Mode + 5 Color Themes)
        item {
            val isDarkNow = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SettingsSectionCard(
                title = "Appearance",
                subtitle = "${settings.themeMode.label} • ${settings.colorTheme.label}",
                icon = Icons.Rounded.Palette,
                expanded = "appearance" in expandedSections,
                onToggle = { toggleSection("appearance") }
            ) {
                Text(
                    text = "Brightness",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                Text(
                    text = "Color Theme",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ColorTheme.entries.forEach { palette ->
                        val (primarySwatch, secondarySwatch) = colorThemeSwatches(palette, isDarkNow)
                        FilterChip(
                            selected = settings.colorTheme == palette,
                            onClick = { viewModel.setColorTheme(palette) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(primarySwatch),
                                    contentAlignment = Alignment.BottomEnd
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(secondarySwatch)
                                    )
                                }
                            },
                            label = { Text(palette.label) }
                        )
                    }
                }
            }
        }

        // 11. About Harkenizer
        item {
            SettingsSectionCard(
                title = "About Harkenizer",
                subtitle = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                icon = Icons.Rounded.Info,
                expanded = "about" in expandedSections,
                onToggle = { toggleSection("about") }
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "App Version",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Build Number",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "${BuildConfig.VERSION_CODE}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Package ID",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                BuildConfig.APPLICATION_ID,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "License",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "MIT License",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { openUrl("https://github.com/JDubbTX/harkenizer") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("GitHub Repo")
                    }
                    TextButton(
                        onClick = { openUrl("https://github.com/JDubbTX/harkenizer/blob/main/docs/PRIVACY_POLICY.md") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Privacy Policy")
                    }
                }
            }
        }
    }

    if (showAddMcpDialog) {
        AddMcpServerDialog(
            onSave = { name, url, authType, bearerToken ->
                showAddMcpDialog = false
                viewModel.addMcpServer(
                    name = name,
                    url = url,
                    authType = authType,
                    staticBearerToken = bearerToken,
                    onOAuthUrlReady = { authUrl -> openUrl(authUrl) },
                    onMessage = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                )
            },
            onDismiss = { showAddMcpDialog = false }
        )
    }

    if (showVoiceRecorderDialog) {
        val pendantConnected = connectionState == BleConnectionState.STREAMING ||
            connectionState == BleConnectionState.CONNECTED
        RecordVoiceProfileDialog(
            existingProfile = redoingProfile,
            pendantConnected = pendantConnected,
            recorderState = voiceRecorderState,
            playbackState = playbackState,
            onStartRecording = { usePendant -> viewModel.startVoiceProfileRecording(usePendant) },
            onStopRecording = { viewModel.stopVoiceProfileRecording() },
            onPlayTemp = { path ->
                viewModel.togglePlayVoiceSample(OmiViewModel.VOICE_SAMPLE_PREVIEW_PLAYBACK_ID, path)
            },
            onSave = { name, tempPath, durSec ->
                viewModel.saveRecordedVoiceProfile(
                    existingProfileId = redoingProfile?.id,
                    name = name,
                    tempFilePath = tempPath,
                    durationSeconds = durSec
                ) { res ->
                    res.onSuccess { saved ->
                        Toast.makeText(
                            context,
                            if (redoingProfile != null) "Updated voice profile for ${saved.name}" else "Saved voice profile for ${saved.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                        showVoiceRecorderDialog = false
                        redoingProfile = null
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "Could not save voice profile", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onDismiss = {
                viewModel.cancelVoiceProfileRecording()
                showVoiceRecorderDialog = false
                redoingProfile = null
            }
        )
    }

    renamingProfile?.let { profile ->
        var nameDraft by remember(profile.id) { mutableStateOf(profile.name) }
        AlertDialog(
            onDismissRequest = { renamingProfile = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Rename Voice Profile") },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameVoiceProfile(profile.id, nameDraft)
                        renamingProfile = null
                    },
                    enabled = nameDraft.trim().isNotEmpty()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingProfile = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deletingProfile?.let { profile ->
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Remove Voice Profile?") },
            text = { Text("Remove \"${profile.name}\" and delete their saved voice sample? Existing transcripts will not be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteVoiceProfile(profile.id)
                        deletingProfile = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProfile = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsGroupHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp)
    )
}

@Composable
private fun GuidedStepRow(
    stepNumber: String,
    title: String,
    body: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
                    text = stepNumber,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = if (expanded) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    content()
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
