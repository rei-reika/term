package com.example.ui.feature.snippets

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.HostEntity
import com.example.core.database.ProtocolType
import com.example.core.database.SnippetEntity
import com.example.core.database.SnippetPackageEntity
import com.example.ui.MultiExecHostResult
import com.example.ui.TermVaultViewModel
import com.example.ui.components.SectionEmptyState
import com.example.ui.feature.hosts.SimpleSelectorField
import com.example.ui.theme.JetBrainsMono

@Composable
fun SnippetsScreen(
    viewModel: TermVaultViewModel,
    onOpenTerminalWorkspace: () -> Unit
) {
    val snippets by viewModel.snippets.collectAsStateWithLifecycle()
    val packages by viewModel.snippetPackages.collectAsStateWithLifecycle()
    val hosts by viewModel.hosts.collectAsStateWithLifecycle()
    val workspace by viewModel.workspaceState.collectAsStateWithLifecycle()
    val multiExecResults by viewModel.multiExecResults.collectAsStateWithLifecycle()

    var selectedPackageId by remember { mutableStateOf<String?>(null) }
    var editingSnippet by remember { mutableStateOf<SnippetEntity?>(null) }
    var showSnippetDialog by remember { mutableStateOf(false) }
    var showPackageDialog by remember { mutableStateOf(false) }
    var multiExecSnippet by remember { mutableStateOf<SnippetEntity?>(null) }

    val sshHosts = remember(hosts) { hosts.filter { it.protocol == ProtocolType.SSH } }
    val filteredSnippets = remember(snippets, selectedPackageId) {
        if (selectedPackageId == null) snippets else snippets.filter { it.packageId == selectedPackageId }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(
                    onClick = { showPackageDialog = true },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New snippet package")
                }
                ExtendedFloatingActionButton(
                    onClick = {
                        editingSnippet = null
                        showSnippetDialog = true
                    },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("New Snippet") },
                    modifier = Modifier.testTag("add_snippet_fab")
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Snippets", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Reusable scripts, startup commands, and multi-host SSH execution",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (packages.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedPackageId == null,
                        onClick = { selectedPackageId = null },
                        label = { Text("All (${snippets.size})") }
                    )
                    packages.forEach { pkg ->
                        FilterChip(
                            selected = selectedPackageId == pkg.id,
                            onClick = { selectedPackageId = if (selectedPackageId == pkg.id) null else pkg.id },
                            label = { Text(pkg.name) }
                        )
                    }
                }
            }

            if (filteredSnippets.isEmpty()) {
                SectionEmptyState(
                    icon = Icons.Default.Code,
                    title = "No Snippets Yet",
                    subtitle = "Save shell commands to run from the terminal side panel, on startup, or across multiple SSH hosts simultaneously.",
                    actionLabel = "Create Snippet",
                    onAction = {
                        editingSnippet = null
                        showSnippetDialog = true
                    }
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredSnippets, key = { it.id }) { snippet ->
                        val pkgName = packages.firstOrNull { it.id == snippet.packageId }?.name
                        SnippetCard(
                            snippet = snippet,
                            packageName = pkgName,
                            hasActiveTerminal = workspace.tabs.isNotEmpty(),
                            onRunInTerminal = {
                                viewModel.executeSnippetOnActiveTab(snippet)
                                onOpenTerminalWorkspace()
                            },
                            onRunMultiHost = {
                                if (sshHosts.isEmpty()) {
                                    viewModel.showMessage("Add SSH hosts first for multi-host execution")
                                } else {
                                    viewModel.clearMultiExecResults()
                                    multiExecSnippet = snippet
                                }
                            },
                            onEdit = {
                                editingSnippet = snippet
                                showSnippetDialog = true
                            },
                            onDelete = { viewModel.deleteSnippet(snippet.id) }
                        )
                    }
                    item { Spacer(Modifier.height(110.dp)) }
                }
            }
        }
    }

    if (showSnippetDialog) {
        SnippetEditorDialog(
            initial = editingSnippet,
            packages = packages,
            onDismiss = { showSnippetDialog = false },
            onSave = { snippet ->
                viewModel.saveSnippet(snippet)
                showSnippetDialog = false
            }
        )
    }

    if (showPackageDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPackageDialog = false },
            title = { Text("New Snippet Package") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Package Name (e.g. Docker, Systemd)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    viewModel.saveSnippetPackage(SnippetPackageEntity(name = name.trim()))
                    showPackageDialog = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showPackageDialog = false }) { Text("Cancel") } }
        )
    }

    multiExecSnippet?.let { snippet ->
        MultiHostExecuteDialog(
            snippet = snippet,
            sshHosts = sshHosts,
            results = multiExecResults,
            onExecute = { selected -> viewModel.executeSnippetOnMultipleHosts(snippet, selected) },
            onDismiss = {
                multiExecSnippet = null
                viewModel.clearMultiExecResults()
            }
        )
    }
}

@Composable
private fun SnippetCard(
    snippet: SnippetEntity,
    packageName: String?,
    hasActiveTerminal: Boolean,
    onRunInTerminal: () -> Unit,
    onRunMultiHost: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(snippet.label, style = MaterialTheme.typography.titleMedium)
                    if (packageName != null) {
                        Text(packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit snippet") }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete snippet", tint = MaterialTheme.colorScheme.error)
                }
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = snippet.script,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onRunMultiHost,
                    modifier = Modifier.weight(1f).testTag("snippet_multi_exec_${snippet.id}")
                ) {
                    Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Multi-Host")
                }
                if (hasActiveTerminal) {
                    Button(onClick = onRunInTerminal, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Active Tab")
                    }
                }
            }
        }
    }
}

@Composable
private fun SnippetEditorDialog(
    initial: SnippetEntity?,
    packages: List<SnippetPackageEntity>,
    onDismiss: () -> Unit,
    onSave: (SnippetEntity) -> Unit
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var script by remember { mutableStateOf(initial?.script.orEmpty()) }
    var packageId by remember { mutableStateOf(initial?.packageId) }
    var tagsText by remember { mutableStateOf(initial?.tags?.joinToString(", ").orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Snippet" else "Edit Snippet") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Snippet Name (e.g. Check Disk & Memory)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("snippet_label_input")
                )
                SimpleSelectorField(
                    label = "Package (optional)",
                    selectedLabel = packages.firstOrNull { it.id == packageId }?.name ?: "None",
                    options = listOf(null to "None") + packages.map { it.id to it.name },
                    onSelect = { packageId = it }
                )
                OutlinedTextField(
                    value = script,
                    onValueChange = { script = it },
                    label = { Text("Shell Command / Script") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("snippet_script_input")
                )
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = { Text("Tags (comma separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = label.isNotBlank() && script.isNotBlank(),
                onClick = {
                    val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    val entity = (initial ?: SnippetEntity(label = "", script = "")).copy(
                        label = label.trim(),
                        script = script,
                        packageId = packageId,
                        tags = tags
                    )
                    onSave(entity)
                },
                modifier = Modifier.testTag("save_snippet_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MultiHostExecuteDialog(
    snippet: SnippetEntity,
    sshHosts: List<HostEntity>,
    results: List<MultiExecHostResult>,
    onExecute: (List<HostEntity>) -> Unit,
    onDismiss: () -> Unit
) {
    val selectedIds = remember { mutableStateMapOf<String, Boolean>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Run \"${snippet.label}\" on Multiple Hosts") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (results.isEmpty()) {
                    Text("Select target SSH hosts:", style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(sshHosts, key = { it.id }) { host ->
                            val checked = selectedIds[host.id] == true
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { selectedIds[host.id] = it }
                                )
                                Column {
                                    Text(host.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${host.hostname}:${host.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(results, key = { it.hostId }) { res ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(res.hostLabel, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = when {
                                                res.isRunning -> "Running..."
                                                res.error != null -> "Error"
                                                else -> "Exit ${res.exitCode ?: 0}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when {
                                                res.error != null -> MaterialTheme.colorScheme.error
                                                res.isRunning -> MaterialTheme.colorScheme.secondary
                                                else -> MaterialTheme.colorScheme.primary
                                            }
                                        )
                                    }
                                    val body = res.error ?: res.output.ifBlank { "(no output)" }
                                    Text(
                                        text = body,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                        maxLines = 8,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (results.isEmpty()) {
                val chosen = sshHosts.filter { selectedIds[it.id] == true }
                Button(
                    enabled = chosen.isNotEmpty(),
                    onClick = { onExecute(chosen) }
                ) {
                    Text("Execute (${chosen.size})")
                }
            } else {
                Button(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (results.isEmpty()) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
