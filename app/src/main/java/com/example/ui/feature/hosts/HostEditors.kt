package com.example.ui.feature.hosts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.database.*
import com.example.core.terminal.TerminalColorSchemes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostEditorDialog(
    initial: HostEntity?,
    defaultGroupId: String?,
    groups: List<HostGroupEntity>,
    identities: List<IdentityEntity>,
    sshKeys: List<SshKeyEntity>,
    allHosts: List<HostEntity>,
    snippets: List<SnippetEntity>,
    onDismiss: () -> Unit,
    onSave: (HostEntity, String?, Boolean, String?, Boolean) -> Unit
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var hostname by remember { mutableStateOf(initial?.hostname.orEmpty()) }
    var portText by remember { mutableStateOf((initial?.port ?: 22).toString()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: ProtocolType.SSH) }
    var selectedGroupId by remember { mutableStateOf(initial?.groupId ?: defaultGroupId) }
    var selectedIdentityId by remember { mutableStateOf(initial?.identityId) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var plainPassword by remember { mutableStateOf("") }
    var keepExistingPassword by remember { mutableStateOf(initial?.encryptedPassword != null) }
    var selectedKeyId by remember { mutableStateOf(initial?.sshKeyId) }
    var selectedJumpId by remember { mutableStateOf(initial?.jumpHostChainIds?.firstOrNull()) }
    var proxyType by remember { mutableStateOf(initial?.proxyType ?: ProxyType.NONE) }
    var proxyHost by remember { mutableStateOf(initial?.proxyHost.orEmpty()) }
    var proxyPortText by remember { mutableStateOf((initial?.proxyPort ?: 1080).toString()) }
    var proxyUser by remember { mutableStateOf(initial?.proxyUsername.orEmpty()) }
    var proxyPass by remember { mutableStateOf("") }
    var keepExistingProxyPass by remember { mutableStateOf(initial?.encryptedProxyPassword != null) }
    var agentForwarding by remember { mutableStateOf(initial?.agentForwarding ?: false) }
    var envVarsText by remember {
        mutableStateOf(initial?.envVars?.entries?.joinToString("\n") { "${it.key}=${it.value}" }.orEmpty())
    }
    var startupSnippetId by remember { mutableStateOf(initial?.startupSnippetId) }
    var tagsText by remember { mutableStateOf(initial?.tags?.joinToString(", ").orEmpty()) }
    var themeId by remember { mutableStateOf(initial?.terminalThemeId ?: "termvault") }

    val jumpCandidates = remember(allHosts, initial) {
        allHosts.filter { it.id != initial?.id && it.protocol == ProtocolType.SSH }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Host" else "Edit Host") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label (e.g. Prod API)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("host_label_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostname,
                        onValueChange = { hostname = it },
                        label = { Text("Address / Hostname") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("host_address_input")
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.width(88.dp)
                    )
                }

                // Protocol chips
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProtocolType.entries.forEach { p ->
                        FilterChip(
                            selected = protocol == p,
                            onClick = {
                                protocol = p
                                if (p == ProtocolType.TELNET && portText == "22") portText = "23"
                                if (p == ProtocolType.SSH && portText == "23") portText = "22"
                            },
                            label = { Text(p.name) }
                        )
                    }
                }

                // Group dropdown
                SimpleSelectorField(
                    label = "Group",
                    selectedLabel = groups.firstOrNull { it.id == selectedGroupId }?.name ?: "None (Root)",
                    options = listOf(null to "None (Root)") + groups.map { it.id to it.name },
                    onSelect = { selectedGroupId = it }
                )

                // Identity dropdown
                SimpleSelectorField(
                    label = "Keychain Identity (reusable)",
                    selectedLabel = identities.firstOrNull { it.id == selectedIdentityId }?.label ?: "Custom credentials below",
                    options = listOf(null to "Custom credentials below") + identities.map { it.id to "${it.label} (${it.username})" },
                    onSelect = { selectedIdentityId = it }
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("host_username_input")
                )

                OutlinedTextField(
                    value = plainPassword,
                    onValueChange = {
                        plainPassword = it
                        if (it.isNotEmpty()) keepExistingPassword = false
                    },
                    label = {
                        Text(if (keepExistingPassword) "Password (encrypted • leave blank to keep)" else "Password (optional)")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                SimpleSelectorField(
                    label = "SSH Key / Certificate",
                    selectedLabel = sshKeys.firstOrNull { it.id == selectedKeyId }?.label ?: "None",
                    options = listOf(null to "None") + sshKeys.map { it.id to "${it.label} (${it.algorithm.name})" },
                    onSelect = { selectedKeyId = it }
                )

                SimpleSelectorField(
                    label = "Jump Host (ProxyJump / Host Chain)",
                    selectedLabel = jumpCandidates.firstOrNull { it.id == selectedJumpId }?.label ?: "Direct connection",
                    options = listOf(null to "Direct connection") + jumpCandidates.map { it.id to "${it.label} (${it.hostname})" },
                    onSelect = { selectedJumpId = it }
                )

                // HTTP / SOCKS5 Proxy
                SimpleSelectorField(
                    label = "Proxy",
                    selectedLabel = proxyType.name,
                    options = ProxyType.entries.map { it to it.name },
                    onSelect = { proxyType = it ?: ProxyType.NONE }
                )
                if (proxyType != ProxyType.NONE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = proxyHost,
                            onValueChange = { proxyHost = it },
                            label = { Text("Proxy Host") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = proxyPortText,
                            onValueChange = { proxyPortText = it.filter(Char::isDigit) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.width(88.dp)
                        )
                    }
                    OutlinedTextField(
                        value = proxyUser,
                        onValueChange = { proxyUser = it },
                        label = { Text("Proxy Username (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = proxyPass,
                        onValueChange = {
                            proxyPass = it
                            if (it.isNotEmpty()) keepExistingProxyPass = false
                        },
                        label = { Text("Proxy Password (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SSH Agent Forwarding", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = agentForwarding, onCheckedChange = { agentForwarding = it })
                }

                SimpleSelectorField(
                    label = "Startup Snippet",
                    selectedLabel = snippets.firstOrNull { it.id == startupSnippetId }?.label ?: "None",
                    options = listOf(null to "None") + snippets.map { it.id to it.label },
                    onSelect = { startupSnippetId = it }
                )

                SimpleSelectorField(
                    label = "Terminal Theme",
                    selectedLabel = TerminalColorSchemes.byId(themeId).name,
                    options = TerminalColorSchemes.all.map { it.id to it.name },
                    onSelect = { themeId = it ?: "termvault" }
                )

                OutlinedTextField(
                    value = envVarsText,
                    onValueChange = { envVarsText = it },
                    label = { Text("Environment Variables (KEY=VALUE per line)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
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
                enabled = (protocol == ProtocolType.LOCAL || hostname.isNotBlank()),
                onClick = {
                    val envMap = parseEnvLines(envVarsText)
                    val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    val entity = (initial ?: HostEntity(label = "", hostname = "")).copy(
                        label = label.ifBlank { hostname.ifBlank { "Local Shell" } },
                        hostname = hostname.trim(),
                        port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 22,
                        protocol = protocol,
                        groupId = selectedGroupId,
                        identityId = selectedIdentityId,
                        username = username.trim(),
                        sshKeyId = selectedKeyId,
                        jumpHostChainIds = listOfNotNull(selectedJumpId),
                        proxyType = proxyType,
                        proxyHost = proxyHost.trim(),
                        proxyPort = proxyPortText.toIntOrNull()?.coerceIn(1, 65535) ?: 1080,
                        proxyUsername = proxyUser.trim(),
                        agentForwarding = agentForwarding,
                        envVars = envMap,
                        startupSnippetId = startupSnippetId,
                        tags = tags,
                        terminalThemeId = themeId
                    )
                    onSave(
                        entity,
                        plainPassword.takeIf { it.isNotEmpty() },
                        keepExistingPassword,
                        proxyPass.takeIf { it.isNotEmpty() },
                        keepExistingProxyPass
                    )
                },
                modifier = Modifier.testTag("save_host_button")
            ) {
                Text("Save Host")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun GroupEditorDialog(
    initial: HostGroupEntity?,
    parentGroupId: String?,
    allGroups: List<HostGroupEntity>,
    identities: List<IdentityEntity>,
    hosts: List<HostEntity>,
    snippets: List<SnippetEntity>,
    onDismiss: () -> Unit,
    onSave: (HostGroupEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var selectedParent by remember { mutableStateOf(parentGroupId) }
    var defaultIdentityId by remember { mutableStateOf(initial?.defaultIdentityId) }
    var defaultJumpId by remember { mutableStateOf(initial?.defaultJumpHostId) }
    var defaultPortText by remember { mutableStateOf(initial?.defaultPort?.toString().orEmpty()) }
    var defaultStartupId by remember { mutableStateOf(initial?.defaultStartupSnippetId) }
    var envText by remember {
        mutableStateOf(initial?.defaultEnvVars?.entries?.joinToString("\n") { "${it.key}=${it.value}" }.orEmpty())
    }

    val parentCandidates = allGroups.filter { it.id != initial?.id }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Group" else "Edit Group") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Group Name (e.g. Production EU)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("group_name_input")
                )
                SimpleSelectorField(
                    label = "Parent Group",
                    selectedLabel = parentCandidates.firstOrNull { it.id == selectedParent }?.name ?: "Root",
                    options = listOf(null to "Root") + parentCandidates.map { it.id to it.name },
                    onSelect = { selectedParent = it }
                )
                SimpleSelectorField(
                    label = "Inherited Default Identity",
                    selectedLabel = identities.firstOrNull { it.id == defaultIdentityId }?.label ?: "None",
                    options = listOf(null to "None") + identities.map { it.id to it.label },
                    onSelect = { defaultIdentityId = it }
                )
                SimpleSelectorField(
                    label = "Inherited Jump Host",
                    selectedLabel = hosts.firstOrNull { it.id == defaultJumpId }?.label ?: "None",
                    options = listOf(null to "None") + hosts.filter { it.protocol == ProtocolType.SSH }.map { it.id to it.label },
                    onSelect = { defaultJumpId = it }
                )
                OutlinedTextField(
                    value = defaultPortText,
                    onValueChange = { defaultPortText = it.filter(Char::isDigit) },
                    label = { Text("Inherited Default Port (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SimpleSelectorField(
                    label = "Inherited Startup Snippet",
                    selectedLabel = snippets.firstOrNull { it.id == defaultStartupId }?.label ?: "None",
                    options = listOf(null to "None") + snippets.map { it.id to it.label },
                    onSelect = { defaultStartupId = it }
                )
                OutlinedTextField(
                    value = envText,
                    onValueChange = { envText = it },
                    label = { Text("Inherited Env Vars (KEY=VALUE)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    val entity = (initial ?: HostGroupEntity(name = "")).copy(
                        name = name.trim(),
                        parentGroupId = selectedParent,
                        defaultIdentityId = defaultIdentityId,
                        defaultJumpHostId = defaultJumpId,
                        defaultPort = defaultPortText.toIntOrNull()?.coerceIn(1, 65535),
                        defaultStartupSnippetId = defaultStartupId,
                        defaultEnvVars = parseEnvLines(envText)
                    )
                    onSave(entity)
                },
                modifier = Modifier.testTag("save_group_button")
            ) {
                Text("Save Group")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ImportHostsDialog(
    onDismiss: () -> Unit,
    onPickFile: () -> Unit,
    onImportSshConfig: (String) -> Unit,
    onImportCsv: (String) -> Unit
) {
    var mode by remember { mutableStateOf(0) } // 0 = SSH config, 1 = CSV
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Hosts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("~/.ssh/config") })
                    FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("CSV") })
                }
                OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) {
                    Text("Pick File via Android Storage Picker")
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        Text(
                            if (mode == 0) "Paste OpenSSH config" else "Paste CSV (label,hostname,port,user,tags)"
                        )
                    },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank(),
                onClick = {
                    if (mode == 0) onImportSshConfig(text) else onImportCsv(text)
                }
            ) {
                Text("Import")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SimpleSelectorField(
    label: String,
    selectedLabel: String,
    options: List<Pair<T?, String>>,
    onSelect: (T?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded }
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (value, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun parseEnvLines(raw: String): Map<String, String> =
    raw.lineSequence()
        .map { it.trim() }
        .filter { it.contains('=') }
        .associate { line ->
            val idx = line.indexOf('=')
            line.substring(0, idx).trim() to line.substring(idx + 1).trim()
        }
        .filterKeys { it.isNotEmpty() }
