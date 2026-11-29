package com.harkenizer.app.ui.settings

import android.Manifest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harkenizer.app.integrations.DirectIntegrationsState
import com.harkenizer.app.integrations.SyncedCalendarInfo

/**
 * Claude-style unified Connectors screen: clean cards with Not connected / Connected status
 * badges, one-tap Connect buttons (using local.properties defaults when configured), and
 * optional gear drawers for one-time OAuth Client ID setup.
 */
@Composable
fun ConnectorsSectionContent(
    directIntegrations: DirectIntegrationsState,
    directAuthBusy: String?,
    hasCalendarPerm: Boolean,
    hasContactsPerm: Boolean,
    syncedCalendars: List<SyncedCalendarInfo>,
    onStartGoogleSignIn: (clientId: String, clientSecret: String) -> Unit,
    onSaveGoogleConfig: (clientId: String, clientSecret: String) -> Unit,
    onToggleGoogleEnabled: (Boolean) -> Unit,
    onSignOutGoogle: () -> Unit,
    onStartM365SignIn: (clientId: String) -> Unit,
    onSaveM365Config: (clientId: String) -> Unit,
    onToggleM365Enabled: (Boolean) -> Unit,
    onSignOutM365: () -> Unit,
    onRequestPermissions: (Array<String>) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val google = directIntegrations.google
    val m365 = directIntegrations.m365

    var googleClientIdDraft by remember(google.clientId) { mutableStateOf(google.clientId) }
    var googleClientSecretDraft by remember(google.clientSecret) { mutableStateOf(google.clientSecret) }
    var showGoogleSetup by remember { mutableStateOf(false) }

    var m365ClientIdDraft by remember(m365.clientId) { mutableStateOf(m365.clientId) }
    var showM365Setup by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Connect your accounts once so Gemini Live can read calendars, search email threads, draft replies, and sync TO-DOs.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 1. Google Connector (Gmail, Calendar, Tasks)
        CloudConnectorCard(
            title = "Google",
            subtitle = "Gmail, Calendar & Google Tasks • 4 tools",
            icon = Icons.Rounded.Email,
            iconTint = MaterialTheme.colorScheme.primary,
            isSignedIn = google.isSignedIn,
            isEnabled = google.enabled,
            accountEmail = google.accountEmail,
            isBusy = directAuthBusy == "google",
            errorText = google.lastError,
            setupExpanded = showGoogleSetup,
            onToggleSetup = { showGoogleSetup = !showGoogleSetup },
            onToggleEnabled = onToggleGoogleEnabled,
            onPrimaryClick = {
                if (googleClientIdDraft.isBlank()) {
                    showGoogleSetup = true
                } else {
                    onStartGoogleSignIn(googleClientIdDraft, googleClientSecretDraft)
                }
            },
            onDisconnect = onSignOutGoogle
        ) {
            Text(
                text = "One-time setup: create a \"Desktop app\" OAuth Client ID in Google Cloud Console (or set harkenizer.google.clientId in local.properties).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { onOpenUrl("https://console.cloud.google.com/apis/credentials") },
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Open Google Cloud Console", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(
                value = googleClientIdDraft,
                onValueChange = { googleClientIdDraft = it },
                label = { Text("Google OAuth Client ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = googleClientSecretDraft,
                onValueChange = { googleClientSecretDraft = it },
                label = { Text("Client Secret (if issued)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onStartGoogleSignIn(googleClientIdDraft, googleClientSecretDraft) },
                    enabled = googleClientIdDraft.isNotBlank() && directAuthBusy != "google",
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (google.isSignedIn) "Reconnect" else "Save & Connect")
                }
                if (!google.isSignedIn && (googleClientIdDraft.trim() != google.clientId ||
                        googleClientSecretDraft.trim() != google.clientSecret)
                ) {
                    OutlinedButton(
                        onClick = { onSaveGoogleConfig(googleClientIdDraft, googleClientSecretDraft) }
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // 2. Microsoft 365 Connector (Outlook Mail, Calendar, Microsoft To Do)
        CloudConnectorCard(
            title = "Microsoft 365",
            subtitle = "Outlook Mail, Calendar & To Do • 4 tools",
            icon = Icons.Rounded.Cloud,
            iconTint = MaterialTheme.colorScheme.secondary,
            isSignedIn = m365.isSignedIn,
            isEnabled = m365.enabled,
            accountEmail = m365.accountEmail,
            isBusy = directAuthBusy == "m365",
            errorText = m365.lastError,
            setupExpanded = showM365Setup,
            onToggleSetup = { showM365Setup = !showM365Setup },
            onToggleEnabled = onToggleM365Enabled,
            onPrimaryClick = {
                if (m365ClientIdDraft.isBlank()) {
                    showM365Setup = true
                } else {
                    onStartM365SignIn(m365ClientIdDraft)
                }
            },
            onDisconnect = onSignOutM365
        ) {
            Text(
                text = "Entra Redirect URI: http://localhost:3000/callback (or set harkenizer.m365.clientId in local.properties).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { onOpenUrl("https://portal.azure.com/") },
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Open Microsoft Entra Portal", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(
                value = m365ClientIdDraft,
                onValueChange = { m365ClientIdDraft = it },
                label = { Text("Microsoft Entra Client ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onStartM365SignIn(m365ClientIdDraft) },
                    enabled = m365ClientIdDraft.isNotBlank() && directAuthBusy != "m365",
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (m365.isSignedIn) "Reconnect" else "Save & Connect")
                }
                if (!m365.isSignedIn && m365ClientIdDraft.trim() != m365.clientId) {
                    OutlinedButton(onClick = { onSaveM365Config(m365ClientIdDraft) }) {
                        Text("Save")
                    }
                }
            }
        }

        // 3. Zero-Setup Phone Calendar & Contacts Connector
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EventAvailable,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Phone Calendar & Contacts",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val calSummary = when {
                            hasCalendarPerm && syncedCalendars.isNotEmpty() ->
                                "${syncedCalendars.size} synced calendar(s) • 3 tools"
                            hasCalendarPerm -> "Calendar connected • 3 tools"
                            else -> "Reads synced Google & Outlook calendars • 3 tools"
                        }
                        Text(
                            text = calSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (hasCalendarPerm && syncedCalendars.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        syncedCalendars.take(4).forEach { cal ->
                            val acct = cal.accountName.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                            Text(
                                text = "• ${cal.displayName}$acct",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (syncedCalendars.size > 4) {
                            Text(
                                text = "+${syncedCalendars.size - 4} more calendars",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasCalendarPerm) {
                        OutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Calendar Ready", maxLines = 1)
                        }
                    } else {
                        FilledTonalButton(
                            onClick = {
                                onRequestPermissions(
                                    arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.EventAvailable, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Connect Calendar", maxLines = 1)
                        }
                    }

                    if (hasContactsPerm) {
                        OutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Contacts Ready", maxLines = 1)
                        }
                    } else {
                        FilledTonalButton(
                            onClick = { onRequestPermissions(arrayOf(Manifest.permission.READ_CONTACTS)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Contacts, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Connect Contacts", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudConnectorCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    isSignedIn: Boolean,
    isEnabled: Boolean,
    accountEmail: String,
    isBusy: Boolean,
    errorText: String?,
    setupExpanded: Boolean,
    onToggleSetup: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onPrimaryClick: () -> Unit,
    onDisconnect: () -> Unit,
    setupContent: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(iconTint.copy(alpha = 0.16f))
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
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
                    val statusLabel = when {
                        isSignedIn && isEnabled -> accountEmail.ifBlank { "Connected" }
                        isSignedIn -> "Paused (${accountEmail.ifBlank { "signed in" }})"
                        else -> "Not connected"
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isSignedIn && isEnabled) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = onToggleSetup, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Configure $title OAuth",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (isSignedIn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Switch(checked = isEnabled, onCheckedChange = onToggleEnabled)
                        Text(
                            text = if (isEnabled) "Active in Gemini Live" else "Paused",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedButton(
                        onClick = onDisconnect,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Disconnect", style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else {
                Button(
                    onClick = onPrimaryClick,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Waiting for sign-in...")
                    } else {
                        Text("Connect", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            AnimatedVisibility(visible = setupExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    setupContent()
                }
            }
        }
    }
}
