package com.example.ui.feature.hosts

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.database.HostEntity
import com.example.core.database.HostGroupEntity
import com.example.core.database.ProtocolType
import com.example.ui.TermVaultViewModel
import com.example.ui.components.SectionEmptyState
import com.example.ui.theme.JetBrainsMono

@Composable
fun HostsScreen(
    viewModel: TermVaultViewModel,
    onOpenTerminalWorkspace: () -> Unit,
    onOpenSftpForHost: (HostEntity) -> Unit
) {
    val hosts by viewModel.hosts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val identities by viewModel.identities.collectAsStateWithLifecycle()
    val sshKeys by viewModel.sshKeys.collectAsStateWithLifecycle()
    val snippets by viewModel.snippets.collectAsStateWithLifecycle()
    val workspace by viewModel.workspaceState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var searchQuery by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var currentGroupId by remember { mutableStateOf<String?>(null) }

    var editingHost by remember { mutableStateOf<HostEntity?>(null) }
    var showHostDialog by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<HostGroupEntity?>(null) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    val allTags = remember(hosts) {
        hosts.flatMap { it.tags }.distinct().sorted()
    }

    val currentGroup = remember(groups, currentGroupId) {
        groups.firstOrNull { it.id == currentGroupId }
    }

    val childGroups = remember(groups, currentGroupId, searchQuery) {
        if (searchQuery.isNotBlank()) {
            groups.filter { it.name.contains(searchQuery, ignoreCase = true) }
        } else {
            groups.filter { it.parentGroupId == currentGroupId }
        }
    }

    val visibleHosts = remember(hosts, currentGroupId, searchQuery, selectedTag) {
        hosts.filter { host ->
            val matchesGroup = searchQuery.isNotBlank() || selectedTag != null || host.groupId == currentGroupId
            val matchesQuery = searchQuery.isBlank() ||
                host.label.contains(searchQuery, ignoreCase = true) ||
                host.hostname.contains(searchQuery, ignoreCase = true) ||
                host.username.contains(searchQuery, ignoreCase = true) ||
                host.tags.any { it.contains(searchQuery, ignoreCase = true) }
            val matchesTag = selectedTag == null || host.tags.contains(selectedTag)
            matchesGroup && matchesQuery && matchesTag
        }
    }

    val sshConfigFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { text ->
                if (!text.isNullOrBlank()) {
                    if (text.contains("Host ", ignoreCase = true)) {
                        viewModel.importOpenSshConfig(text)
                    } else {
                        viewModel.importCsvHosts(text)
                    }
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        editingGroup = null
                        showGroupDialog = true
                    },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("add_group_fab")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New group")
                }
                ExtendedFloatingActionButton(
                    onClick = {
                        editingHost = null
                        showHostDialog = true
                    },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("New Host") },
                    modifier = Modifier.testTag("add_host_fab")
                )
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Hero Banner & Quick Actions
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(18.dp))
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_vault_hero_1797855038598),
                        contentDescription = "TermVault header",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.55f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "TermVault",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${hosts.size} hosts • ${groups.size} groups • ${workspace.tabs.size} active tab(s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { showImportDialog = true },
                                modifier = Modifier.testTag("import_hosts_button")
                            ) {
                                Icon(Icons.Default.FileUpload, contentDescription = "Import SSH config or CSV")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { viewModel.openLocalTerminal(onOpenTerminalWorkspace) },
                                modifier = Modifier.testTag("launch_local_terminal_button")
                            ) {
                                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Local Terminal")
                            }
                            if (workspace.tabs.isNotEmpty()) {
                                Button(
                                    onClick = onOpenTerminalWorkspace,
                                    modifier = Modifier.testTag("resume_active_sessions_button")
                                ) {
                                    Icon(Icons.Default.Tab, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Sessions (${workspace.tabs.size})")
                                }
                            }
                        }
                    }
                }
            }

            // Search bar
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search hosts, IPs, users, tags...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hosts_search_input")
                )
            }

            // Tag filter chips
            if (allTags.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedTag == null,
                            onClick = { selectedTag = null },
                            label = { Text("All") }
                        )
                        allTags.forEach { tag ->
                            FilterChip(
                                selected = selectedTag == tag,
                                onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                label = { Text("#$tag") }
                            )
                        }
                    }
                }
            }

            // Group Breadcrumb
            if (currentGroup != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { currentGroupId = currentGroup.parentGroupId }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent group")
                            }
                            Text(
                                text = currentGroup.name,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.quickConnectGroup(currentGroup.id, onOpenTerminalWorkspace) }
                            ) {
                                Text("Quick Connect All")
                            }
                        }
                    }
                }
            }

            // Groups Section
            if (childGroups.isNotEmpty()) {
                item {
                    Text(
                        text = "GROUPS",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(childGroups, key = { "group_${it.id}" }) { group ->
                    val count = hosts.count { it.groupId == group.id }
                    GroupCard(
                        group = group,
                        hostCount = count,
                        onOpen = { currentGroupId = group.id },
                        onQuickConnect = { viewModel.quickConnectGroup(group.id, onOpenTerminalWorkspace) },
                        onEdit = {
                            editingGroup = group
                            showGroupDialog = true
                        },
                        onDelete = { viewModel.deleteGroup(group.id) }
                    )
                }
            }

            // Hosts Section
            if (visibleHosts.isNotEmpty()) {
                item {
                    Text(
                        text = "HOSTS",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(visibleHosts, key = { it.id }) { host ->
                    HostCard(
                        host = host,
                        onConnect = { viewModel.connectHost(host, onOpenTerminalWorkspace) },
                        onOpenSftp = { onOpenSftpForHost(host) },
                        onEdit = {
                            editingHost = host
                            showHostDialog = true
                        },
                        onDelete = { viewModel.deleteHost(host.id) }
                    )
                }
            } else if (childGroups.isEmpty()) {
                item {
                    SectionEmptyState(
                        icon = Icons.Default.Dns,
                        title = if (searchQuery.isBlank()) "No Hosts Yet" else "No Matching Hosts",
                        subtitle = "Add an SSH or Telnet server, import ~/.ssh/config, or launch Local Terminal.",
                        actionLabel = "Add First Host",
                        onAction = {
                            editingHost = null
                            showHostDialog = true
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(110.dp)) }
        }
    }

    if (showHostDialog) {
        HostEditorDialog(
            initial = editingHost,
            defaultGroupId = currentGroupId,
            groups = groups,
            identities = identities,
            sshKeys = sshKeys,
            allHosts = hosts,
            snippets = snippets,
            onDismiss = { showHostDialog = false },
            onSave = { entity, pass, keepPass, proxyPass, keepProxyPass ->
                viewModel.saveHost(entity, pass, keepPass, proxyPass, keepProxyPass)
                showHostDialog = false
            }
        )
    }

    if (showGroupDialog) {
        GroupEditorDialog(
            initial = editingGroup,
            parentGroupId = editingGroup?.parentGroupId ?: currentGroupId,
            allGroups = groups,
            identities = identities,
            hosts = hosts,
            snippets = snippets,
            onDismiss = { showGroupDialog = false },
            onSave = { group ->
                viewModel.saveGroup(group)
                showGroupDialog = false
            }
        )
    }

    if (showImportDialog) {
        ImportHostsDialog(
            onDismiss = { showImportDialog = false },
            onPickFile = {
                showImportDialog = false
                sshConfigFilePicker.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
            },
            onImportSshConfig = { text ->
                viewModel.importOpenSshConfig(text)
                showImportDialog = false
            },
            onImportCsv = { text ->
                viewModel.importCsvHosts(text)
                showImportDialog = false
            }
        )
    }
}

@Composable
private fun GroupCard(
    group: HostGroupEntity,
    hostCount: Int,
    onOpen: () -> Unit,
    onQuickConnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("group_card_${group.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = "Group",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$hostCount host(s)" + if (group.defaultIdentityId != null) " • Inherits identity" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Group actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Quick Connect All") },
                        leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        onClick = { menuExpanded = false; onQuickConnect() }
                    )
                    DropdownMenuItem(
                        text = { Text("Edit Group") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = { menuExpanded = false; onEdit() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete Group") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun HostCard(
    host: HostEntity,
    onConnect: () -> Unit,
    onOpenSftp: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onConnect)
            .testTag("host_card_${host.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when (host.protocol) {
                            ProtocolType.SSH -> Icons.Default.Computer
                            ProtocolType.TELNET -> Icons.Default.Router
                            ProtocolType.LOCAL -> Icons.Default.Terminal
                        },
                        contentDescription = host.protocol.name,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = host.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = host.protocol.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = buildString {
                        if (host.username.isNotBlank()) append("${host.username}@")
                        append(host.hostname)
                        append(":${host.port}")
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (host.tags.isNotEmpty() || host.jumpHostChainIds.isNotEmpty() || host.agentForwarding) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (host.jumpHostChainIds.isNotEmpty()) {
                            Text(
                                text = "Jump(${host.jumpHostChainIds.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        if (host.agentForwarding) {
                            Text(
                                text = "AgentFwd",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        host.tags.take(3).forEach { tag ->
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (host.protocol == ProtocolType.SSH) {
                IconButton(onClick = onOpenSftp) {
                    Icon(
                        Icons.Default.FolderOpen,
                        contentDescription = "Open SFTP",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Host actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Connect Terminal") },
                        leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                        onClick = { menuExpanded = false; onConnect() }
                    )
                    if (host.protocol == ProtocolType.SSH) {
                        DropdownMenuItem(
                            text = { Text("Open SFTP Browser") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenSftp() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Edit Host") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = { menuExpanded = false; onEdit() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete Host") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}
