package com.example.ui.feature.portforward

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.HostEntity
import com.example.core.database.PortForwardRuleEntity
import com.example.core.database.PortForwardType
import com.example.core.database.ProtocolType
import com.example.core.ssh.TunnelRuntimeState
import com.example.core.ssh.TunnelStatus
import com.example.ui.TermVaultViewModel
import com.example.ui.components.SectionEmptyState
import com.example.ui.feature.hosts.SimpleSelectorField
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.JetBrainsMono

@Composable
fun PortForwardScreen(viewModel: TermVaultViewModel) {
    val rules by viewModel.portForwardRules.collectAsStateWithLifecycle()
    val hosts by viewModel.hosts.collectAsStateWithLifecycle()
    val tunnelStates by viewModel.tunnelStates.collectAsStateWithLifecycle()

    val sshHosts = remember(hosts) { hosts.filter { it.protocol == ProtocolType.SSH } }
    var editingRule by remember { mutableStateOf<PortForwardRuleEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (sshHosts.isEmpty()) {
                        viewModel.showMessage("Add at least one SSH host first")
                    } else {
                        editingRule = null
                        showEditor = true
                    }
                },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("New Tunnel") },
                modifier = Modifier.testTag("add_tunnel_fab")
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Port Forwarding", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Local (-L), Remote (-R), and Dynamic SOCKS5 (-D) encrypted SSH tunnels",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (rules.isEmpty()) {
                SectionEmptyState(
                    icon = Icons.Default.SwapHoriz,
                    title = "No Port Forwarding Rules",
                    subtitle = "Create Local (-L), Remote (-R), or Dynamic SOCKS5 (-D) tunnels linked to your SSH hosts.",
                    actionLabel = if (sshHosts.isNotEmpty()) "Create Tunnel" else null,
                    onAction = if (sshHosts.isNotEmpty()) {
                        { editingRule = null; showEditor = true }
                    } else null
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(rules, key = { it.id }) { rule ->
                        val hostLabel = hosts.firstOrNull { it.id == rule.hostId }?.label ?: "Unknown host"
                        val state = tunnelStates[rule.id] ?: TunnelRuntimeState(rule.id)
                        TunnelCard(
                            rule = rule,
                            hostLabel = hostLabel,
                            runtime = state,
                            onToggle = { viewModel.toggleTunnel(rule) },
                            onEdit = { editingRule = rule; showEditor = true },
                            onDelete = { viewModel.deletePortForwardRule(rule.id) }
                        )
                    }
                    item { Spacer(Modifier.height(100.dp)) }
                }
            }
        }
    }

    if (showEditor) {
        PortForwardEditorDialog(
            initial = editingRule,
            sshHosts = sshHosts,
            onDismiss = { showEditor = false },
            onSave = { rule ->
                viewModel.savePortForwardRule(rule)
                showEditor = false
            }
        )
    }
}

@Composable
private fun TunnelCard(
    rule: PortForwardRuleEntity,
    hostLabel: String,
    runtime: TunnelRuntimeState,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isActiveOrConnecting = runtime.status == TunnelStatus.ACTIVE || runtime.status == TunnelStatus.CONNECTING
    val dotColor = when (runtime.status) {
        TunnelStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TunnelStatus.CONNECTING -> AmberWarning
        TunnelStatus.ERROR -> MaterialTheme.colorScheme.error
        TunnelStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val specLine = when (rule.type) {
        PortForwardType.LOCAL -> "-L ${rule.bindAddress}:${rule.localPort} → ${rule.remoteHost}:${rule.remotePort}"
        PortForwardType.REMOTE -> "-R :${rule.remotePort} → ${rule.remoteHost}:${rule.localPort}"
        PortForwardType.DYNAMIC -> "-D SOCKS5 ${rule.bindAddress}:${rule.localPort}"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(rule.label, style = MaterialTheme.typography.titleMedium)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                rule.type.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text("Via $hostLabel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = isActiveOrConnecting,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.testTag("toggle_tunnel_${rule.id}")
                )
            }
            Text(
                text = specLine,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                color = MaterialTheme.colorScheme.primary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = runtime.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (runtime.status == TunnelStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Row {
                    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit tunnel") }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete tunnel", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun PortForwardEditorDialog(
    initial: PortForwardRuleEntity?,
    sshHosts: List<HostEntity>,
    onDismiss: () -> Unit,
    onSave: (PortForwardRuleEntity) -> Unit
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var type by remember { mutableStateOf(initial?.type ?: PortForwardType.LOCAL) }
    var hostId by remember { mutableStateOf(initial?.hostId ?: sshHosts.firstOrNull()?.id.orEmpty()) }
    var bindAddress by remember { mutableStateOf(initial?.bindAddress ?: "127.0.0.1") }
    var localPort by remember { mutableStateOf((initial?.localPort ?: 8080).toString()) }
    var remoteHost by remember { mutableStateOf(initial?.remoteHost ?: "127.0.0.1") }
    var remotePort by remember { mutableStateOf((initial?.remotePort ?: 5432).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Port Forwarding Rule" else "Edit Rule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Rule Label (e.g. Postgres DB)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("tunnel_label_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PortForwardType.entries.forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(t.name) }
                        )
                    }
                }
                SimpleSelectorField(
                    label = "SSH Host",
                    selectedLabel = sshHosts.firstOrNull { it.id == hostId }?.label ?: "Select host",
                    options = sshHosts.map { it.id to "${it.label} (${it.hostname})" },
                    onSelect = { if (it != null) hostId = it }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bindAddress,
                        onValueChange = { bindAddress = it },
                        label = { Text("Bind Address") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = localPort,
                        onValueChange = { localPort = it.filter(Char::isDigit) },
                        label = { Text("Local Port") },
                        singleLine = true,
                        modifier = Modifier.width(100.dp)
                    )
                }
                if (type != PortForwardType.DYNAMIC) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = remoteHost,
                            onValueChange = { remoteHost = it },
                            label = { Text("Destination Host") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = remotePort,
                            onValueChange = { remotePort = it.filter(Char::isDigit) },
                            label = { Text("Remote Port") },
                            singleLine = true,
                            modifier = Modifier.width(100.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = label.isNotBlank() && hostId.isNotBlank(),
                onClick = {
                    val entity = (initial ?: PortForwardRuleEntity(label = "", hostId = hostId)).copy(
                        label = label.trim(),
                        type = type,
                        hostId = hostId,
                        bindAddress = bindAddress.trim().ifBlank { "127.0.0.1" },
                        localPort = localPort.toIntOrNull()?.coerceIn(1, 65535) ?: 8080,
                        remoteHost = remoteHost.trim().ifBlank { "127.0.0.1" },
                        remotePort = remotePort.toIntOrNull()?.coerceIn(1, 65535) ?: 80
                    )
                    onSave(entity)
                },
                modifier = Modifier.testTag("save_tunnel_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
