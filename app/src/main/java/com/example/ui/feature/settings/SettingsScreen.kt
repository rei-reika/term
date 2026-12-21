package com.example.ui.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.database.SessionLogEntity
import com.example.core.terminal.TerminalColorSchemes
import com.example.ui.TermVaultViewModel
import com.example.ui.theme.JetBrainsMono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: TermVaultViewModel,
    onOpenTerminalWorkspace: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val knownHosts by viewModel.knownHosts.collectAsStateWithLifecycle()
    val sessionLogs by viewModel.sessionLogs.collectAsStateWithLifecycle()
    val templates by viewModel.workspaceTemplates.collectAsStateWithLifecycle()

    var showKnownHostsSheet by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }
    var showWorkspacesSheet by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var backupModeExport by remember { mutableStateOf(true) }
    var pendingPassphrase by remember { mutableStateOf("") }
    var showLicensesDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null && pendingPassphrase.length >= 6) {
            viewModel.exportEncryptedVaultToUri(uri, pendingPassphrase)
        }
        pendingPassphrase = ""
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && pendingPassphrase.isNotEmpty()) {
            viewModel.importEncryptedVaultFromUri(uri, pendingPassphrase)
        }
        pendingPassphrase = ""
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("settings_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Settings & Vault Security", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Encrypted Local Vault • Android Keystore + SQLCipher",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Security & Lock Section
        item {
            SettingsSectionCard(title = "Vault Security & Biometrics") {
                SettingsToggleRow(
                    title = "Biometric / Device Credential Lock",
                    subtitle = if (viewModel.biometricLockManager.canAuthenticate()) {
                        "Require fingerprint, face, or device PIN on return"
                    } else {
                        "No screen lock enrolled on device"
                    },
                    checked = settings.biometricLockEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !viewModel.biometricLockManager.canAuthenticate()) {
                            viewModel.showMessage("Set up device screen lock or biometrics in Android Settings first")
                        } else {
                            viewModel.updateSettings { it.copy(biometricLockEnabled = enabled) }
                        }
                    }
                )
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-Lock Timeout", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Now", 60 to "1m", 300 to "5m").forEach { (sec, lbl) ->
                            FilterChip(
                                selected = settings.autoLockTimeoutSec == sec,
                                onClick = { viewModel.updateSettings { it.copy(autoLockTimeoutSec = sec) } },
                                label = { Text(lbl) }
                            )
                        }
                    }
                }
                HorizontalDivider()
                SettingsToggleRow(
                    title = "Block Screenshots (FLAG_SECURE)",
                    subtitle = "Prevent screen capture of credentials and terminal output",
                    checked = settings.preventScreenshots,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(preventScreenshots = v) } }
                )
                if (settings.biometricLockEnabled) {
                    FilledTonalButton(
                        onClick = { viewModel.biometricLockManager.lockNow() },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("lock_vault_now_button")
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Lock Vault Now")
                    }
                }
            }
        }

        // Encrypted Backup (.tvault) — Local Alternative to Cloud Sync
        item {
            SettingsSectionCard(title = "Encrypted Vault Backup (.tvault)") {
                Text(
                    "Export or restore all Hosts, Keys, Identities, Tunnels, and Snippets using AES-256-GCM + PBKDF2-HMAC-SHA256 encryption. Cloud Sync & Team Vault are deferred (no cloud server configured).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            backupModeExport = true
                            showBackupDialog = true
                        },
                        modifier = Modifier.weight(1f).testTag("export_vault_button")
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .tvault")
                    }
                    OutlinedButton(
                        onClick = {
                            backupModeExport = false
                            showBackupDialog = true
                        },
                        modifier = Modifier.weight(1f).testTag("import_vault_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import .tvault")
                    }
                }
            }
        }

        // Terminal & Appearance
        item {
            SettingsSectionCard(title = "Terminal & Appearance") {
                SettingsToggleRow(
                    title = "Dark Mode (Default)",
                    subtitle = "Obsidian dark Material 3 interface",
                    checked = settings.darkMode,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(darkMode = v) } }
                )
                HorizontalDivider()
                SettingsToggleRow(
                    title = "Terminal Autocomplete",
                    subtitle = "Suggest snippets, shell history, remote paths, and commands",
                    checked = settings.autocompleteEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(autocompleteEnabled = v) } }
                )
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Terminal Font Size: ${settings.terminalFontSizeSp}sp")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            viewModel.updateSettings { it.copy(terminalFontSizeSp = (it.terminalFontSizeSp - 1).coerceAtLeast(10)) }
                        }) { Text("-") }
                        OutlinedButton(onClick = {
                            viewModel.updateSettings { it.copy(terminalFontSizeSp = (it.terminalFontSizeSp + 1).coerceAtMost(24)) }
                        }) { Text("+") }
                    }
                }
                Text(
                    "Active Theme: ${TerminalColorSchemes.byId(settings.terminalThemeId).name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Audit, Logs & Saved Workspaces
        item {
            SettingsSectionCard(title = "Audit, Logs & Workspaces") {
                ListItem(
                    headlineContent = { Text("Known Hosts (${knownHosts.size})") },
                    supportingContent = { Text("Verified SSH server SHA-256 fingerprints") },
                    leadingContent = { Icon(Icons.Default.VerifiedUser, contentDescription = null) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { showKnownHostsSheet = true }.testTag("open_known_hosts_row")
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text("Session Logs (${sessionLogs.size})") },
                    supportingContent = { Text("Recorded session transcripts & bookmarks") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { showLogsSheet = true }.testTag("open_session_logs_row")
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text("Saved Workspaces (${templates.size})") },
                    supportingContent = { Text("Restore saved multi-tab & split-view layouts") },
                    leadingContent = { Icon(Icons.Default.Bookmarks, contentDescription = null) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { showWorkspacesSheet = true }
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text("Clear Shell Command History") },
                    leadingContent = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
                    modifier = Modifier.clickable { viewModel.clearCommandHistory() }
                )
            }
        }

        // Deferred Native Features & GPLv3 Attribution
        item {
            SettingsSectionCard(title = "Licenses & Feature Status") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.gplv3_attribution_title)) },
                    supportingContent = { Text("Termux terminal-emulator / terminal-view (GPLv3), mwiede/jsch, SQLCipher") },
                    leadingContent = { Icon(Icons.Default.Gavel, contentDescription = null) },
                    modifier = Modifier.clickable { showLicensesDialog = true }.testTag("open_licenses_row")
                )
                HorizontalDivider()
                Text(
                    "Honest Status: Local Vault, SSH, SFTP, Telnet, Local Terminal, Port Forwarding (-L/-R/-D), Snippets, Known Hosts, Session Logs, and .tvault encrypted backup are implemented. Mosh (native C++ NDK binary), USB Serial (hardware OTG), FIDO2 hardware keys, and Cloud/Team Vault sync are explicitly deferred.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }

        item { Spacer(Modifier.height(80.dp)) }
    }

    if (showBackupDialog) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text(if (backupModeExport) "Export Encrypted .tvault" else "Import Encrypted .tvault") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (backupModeExport) "Choose a strong passphrase (min. 6 chars) to encrypt your backup file."
                        else "Enter the passphrase used when exporting the .tvault archive."
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Backup Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pass.length >= 6,
                    onClick = {
                        pendingPassphrase = pass
                        showBackupDialog = false
                        if (backupModeExport) {
                            exportLauncher.launch("termvault_backup.tvault")
                        } else {
                            importLauncher.launch(arrayOf("*/*"))
                        }
                    }
                ) {
                    Text(if (backupModeExport) "Choose Save Location" else "Pick .tvault File")
                }
            },
            dismissButton = { TextButton(onClick = { showBackupDialog = false }) { Text("Cancel") } }
        )
    }

    if (showKnownHostsSheet) {
        ModalBottomSheet(onDismissRequest = { showKnownHostsSheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Known Hosts (${knownHosts.size})", style = MaterialTheme.typography.titleLarge)
                if (knownHosts.isEmpty()) {
                    Text("No trusted SSH host fingerprints recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(knownHosts, key = { it.id }) { kh ->
                            Card {
                                ListItem(
                                    headlineContent = { Text("${kh.hostPattern}:${kh.port} (${kh.keyAlgorithm})") },
                                    supportingContent = { Text(kh.fingerprintSha256, fontFamily = JetBrainsMono, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingContent = {
                                        IconButton(onClick = { viewModel.deleteKnownHost(kh.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Remove known host", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showLogsSheet) {
        var viewingLog by remember { mutableStateOf<SessionLogEntity?>(null) }
        ModalBottomSheet(onDismissRequest = { showLogsSheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Session Logs (${sessionLogs.size})", style = MaterialTheme.typography.titleLarge)
                if (viewingLog != null) {
                    val log = viewingLog!!
                    var comment by remember(log.id) { mutableStateOf(log.comment) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { viewingLog = null }) { Text("← Back") }
                        Text(log.hostLabel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            val next = !log.isBookmarked
                            viewModel.bookmarkSessionLog(log.id, next, comment)
                            viewingLog = log.copy(isBookmarked = next)
                        }) {
                            Icon(
                                if (log.isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                contentDescription = "Toggle bookmark",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it },
                        label = { Text("Bookmark Comment") },
                        trailingIcon = {
                            IconButton(onClick = { viewModel.bookmarkSessionLog(log.id, true, comment) }) {
                                Icon(Icons.Default.Save, contentDescription = "Save comment")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                    ) {
                        LazyColumn(modifier = Modifier.padding(10.dp)) {
                            item {
                                Text(log.logContent, fontFamily = JetBrainsMono, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else if (sessionLogs.isEmpty()) {
                    Text("No recorded session logs yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sessionLogs, key = { it.id }) { log ->
                            Card(modifier = Modifier.clickable { viewingLog = log }) {
                                ListItem(
                                    headlineContent = { Text(log.hostLabel) },
                                    supportingContent = {
                                        Text("${log.protocol.name} • ${fmt.format(Date(log.startedAt))}" +
                                            if (log.comment.isNotBlank()) " • ${log.comment}" else "")
                                    },
                                    leadingContent = {
                                        Icon(
                                            if (log.isBookmarked) Icons.Default.Bookmark else Icons.Default.Description,
                                            contentDescription = null,
                                            tint = if (log.isBookmarked) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                        )
                                    },
                                    trailingContent = {
                                        IconButton(onClick = { viewModel.deleteSessionLog(log.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete log", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showWorkspacesSheet) {
        ModalBottomSheet(onDismissRequest = { showWorkspacesSheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Saved Workspace Templates", style = MaterialTheme.typography.titleLarge)
                if (templates.isEmpty()) {
                    Text("Save a multi-tab workspace from the Terminal toolbar to restore it anytime.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(templates, key = { it.id }) { tpl ->
                            Card(modifier = Modifier.clickable {
                                showWorkspacesSheet = false
                                viewModel.restoreWorkspaceTemplate(tpl, onOpenTerminalWorkspace)
                            }) {
                                ListItem(
                                    headlineContent = { Text(tpl.name) },
                                    supportingContent = { Text("${tpl.hostIds.size} host tab(s)" + if (tpl.isSplitView) " • Split View" else "") },
                                    trailingContent = {
                                        IconButton(onClick = { viewModel.deleteWorkspaceTemplate(tpl.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete template")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text(stringResource(R.string.gplv3_attribution_title)) },
            text = { Text(stringResource(R.string.gplv3_attribution_body)) },
            confirmButton = { Button(onClick = { showLicensesDialog = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
