package com.example.ui.feature.sftp

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.HostEntity
import com.example.core.database.ProtocolType
import com.example.core.sftp.RemoteFileEntry
import com.example.core.sftp.SftpSessionManager
import com.example.core.sftp.TransferDirection
import com.example.core.sftp.TransferQueueItem
import com.example.core.sftp.TransferStatus
import com.example.ui.TermVaultViewModel
import com.example.ui.components.SectionEmptyState
import com.example.ui.theme.JetBrainsMono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SftpScreen(
    viewModel: TermVaultViewModel,
    onOpenHostTerminal: (HostEntity) -> Unit
) {
    val hosts by viewModel.hosts.collectAsStateWithLifecycle()
    val sftpUi by viewModel.sftpUi.collectAsStateWithLifecycle()
    val transfers by viewModel.sftpTransfers.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val sshHosts = remember(hosts) { hosts.filter { it.protocol == ProtocolType.SSH } }
    val connectedHost = remember(sshHosts, sftpUi.selectedHostId) {
        sshHosts.firstOrNull { it.id == sftpUi.selectedHostId }
    }

    var showMkdirDialog by remember { mutableStateOf(false) }
    var renamingEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var deletingEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var pendingDownloadEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var showTransfersSheet by remember { mutableStateOf(false) }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            var name = "upload.bin"
            var size = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
            viewModel.sftpUploadFromUri(uri, name, size)
        }
    }

    val downloadCreator = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val entry = pendingDownloadEntry
        pendingDownloadEntry = null
        if (uri != null && entry != null) {
            viewModel.sftpDownloadToUri(entry, uri)
        }
    }

    // Integrated Remote Text File Editor view
    if (sftpUi.editingFilePath != null) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            sftpUi.editingFilePath!!.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { viewModel.sftpCloseEditor() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close editor")
                        }
                    },
                    actions = {
                        Button(
                            enabled = !sftpUi.isSavingFile,
                            onClick = { viewModel.sftpSaveEditorFile() }
                        ) {
                            Text(if (sftpUi.isSavingFile) "Saving..." else "Save")
                        }
                    }
                )
            }
        ) { pad ->
            OutlinedTextField(
                value = sftpUi.editingFileContent,
                onValueChange = { viewModel.sftpUpdateEditorContent(it) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(12.dp)
            )
        }
        return
    }

    val activeTransferCount = transfers.count {
        it.status == TransferStatus.QUEUED || it.status == TransferStatus.RUNNING
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (sftpUi.connectedHostLabel != null) {
                ExtendedFloatingActionButton(
                    onClick = { uploadPicker.launch(arrayOf("*/*")) },
                    icon = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                    text = { Text("Upload") },
                    modifier = Modifier.testTag("sftp_upload_fab")
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SFTP File Manager", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        sftpUi.connectedHostLabel?.let { "Connected to $it" }
                            ?: "Select an SSH host to browse, transfer, or edit remote files",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                BadgedBox(
                    badge = {
                        if (activeTransferCount > 0) {
                            Badge { Text(activeTransferCount.toString()) }
                        }
                    }
                ) {
                    IconButton(
                        onClick = { showTransfersSheet = true },
                        modifier = Modifier.testTag("sftp_transfers_button")
                    ) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Transfer queue")
                    }
                }
                if (sftpUi.connectedHostLabel != null) {
                    IconButton(onClick = { viewModel.disconnectSftp() }) {
                        Icon(Icons.Default.LinkOff, contentDescription = "Disconnect SFTP")
                    }
                }
            }

            if (sftpUi.error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = sftpUi.error!!,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (sftpUi.connectedHostLabel == null) {
                if (sshHosts.isEmpty()) {
                    SectionEmptyState(
                        icon = Icons.Default.FolderShared,
                        title = "No SSH Hosts Available",
                        subtitle = "Create an SSH host in the Hosts tab to browse remote directories over SFTP."
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(sshHosts, key = { it.id }) { host ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.connectSftp(host) },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                            ) {
                                ListItem(
                                    headlineContent = { Text(host.label) },
                                    supportingContent = {
                                        Text("${host.username.ifBlank { "root" }}@${host.hostname}:${host.port}", fontFamily = JetBrainsMono)
                                    },
                                    leadingContent = {
                                        Icon(Icons.Default.FolderShared, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                    },
                                    trailingContent = {
                                        if (sftpUi.isLoading && sftpUi.selectedHostId == host.id) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Default.ChevronRight, contentDescription = "Connect SFTP")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                // Path Toolbar + New Folder + Open Terminal (for chmod / shell tasks per Termius workflow)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            enabled = sftpUi.currentPath != "/",
                            onClick = { viewModel.navigateSftp(SftpSessionManager.parentPath(sftpUi.currentPath)) }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent folder")
                        }
                        Text(
                            text = sftpUi.currentPath,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { showMkdirDialog = true }) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "New remote folder")
                        }
                        if (connectedHost != null) {
                            IconButton(onClick = { onOpenHostTerminal(connectedHost) }) {
                                Icon(Icons.Default.Terminal, contentDescription = "Open host in terminal")
                            }
                        }
                        IconButton(onClick = { viewModel.navigateSftp(sftpUi.currentPath) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh directory")
                        }
                    }
                }

                if (sftpUi.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(sftpUi.entries, key = { it.fullPath }) { entry ->
                        RemoteFileRow(
                            entry = entry,
                            onClick = {
                                if (entry.isDirectory) {
                                    viewModel.navigateSftp(entry.fullPath)
                                } else {
                                    viewModel.sftpOpenFileEditor(entry)
                                }
                            },
                            onDownload = {
                                pendingDownloadEntry = entry
                                downloadCreator.launch(entry.name)
                            },
                            onEditText = { viewModel.sftpOpenFileEditor(entry) },
                            onRename = { renamingEntry = entry },
                            onDelete = { deletingEntry = entry }
                        )
                    }
                    item { Spacer(Modifier.height(100.dp)) }
                }
            }
        }
    }

    if (showMkdirDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMkdirDialog = false },
            title = { Text("New Remote Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(enabled = folderName.isNotBlank(), onClick = {
                    viewModel.sftpCreateFolder(folderName)
                    showMkdirDialog = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showMkdirDialog = false }) { Text("Cancel") } }
        )
    }

    renamingEntry?.let { entry ->
        var newName by remember(entry.fullPath) { mutableStateOf(entry.name) }
        AlertDialog(
            onDismissRequest = { renamingEntry = null },
            title = { Text("Rename ${entry.name}") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(enabled = newName.isNotBlank(), onClick = {
                    viewModel.sftpRename(entry, newName)
                    renamingEntry = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renamingEntry = null }) { Text("Cancel") } }
        )
    }

    deletingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { deletingEntry = null },
            title = { Text("Delete ${entry.name}?") },
            text = {
                Text(
                    if (entry.isDirectory) "This will recursively delete the remote directory and all files inside."
                    else "This permanently deletes ${entry.fullPath} on the remote server."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        viewModel.sftpDelete(entry)
                        deletingEntry = null
                    }
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deletingEntry = null }) { Text("Cancel") } }
        )
    }

    if (showTransfersSheet) {
        ModalBottomSheet(onDismissRequest = { showTransfersSheet = false }) {
            TransferQueueSheetContent(
                transfers = transfers,
                onCancel = { viewModel.sftpManager.cancelTransfer(it) },
                onClearFinished = { viewModel.sftpManager.clearFinishedTransfers() }
            )
        }
    }
}

@Composable
private fun RemoteFileRow(
    entry: RemoteFileEntry,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onEditText: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                contentDescription = null,
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = buildString {
                        if (entry.permissionsString.isNotBlank()) append("${entry.permissionsString}  ")
                        if (!entry.isDirectory) append(formatFileSize(entry.sizeBytes))
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "File options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!entry.isDirectory) {
                        DropdownMenuItem(
                            text = { Text("Download") },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = { menuOpen = false; onDownload() }
                        )
                        DropdownMenuItem(
                            text = { Text("Edit as Text") },
                            leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) },
                            onClick = { menuOpen = false; onEditText() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferQueueSheetContent(
    transfers: List<TransferQueueItem>,
    onCancel: (String) -> Unit,
    onClearFinished: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("SFTP Transfer Queue (${transfers.size})", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClearFinished) { Text("Clear Finished") }
        }
        if (transfers.isEmpty()) {
            Text(
                "No transfers queued.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(transfers, key = { it.id }) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (item.direction == TransferDirection.UPLOAD) Icons.Default.Upload else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${item.status.name} • ${formatFileSize(item.transferredBytes)} / ${formatFileSize(item.totalBytes)}",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                if (item.status == TransferStatus.RUNNING || item.status == TransferStatus.QUEUED) {
                                    IconButton(onClick = { onCancel(item.id) }) {
                                        Icon(Icons.Default.Cancel, contentDescription = "Cancel transfer")
                                    }
                                }
                            }
                            if (item.status == TransferStatus.RUNNING) {
                                LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth())
                            }
                            if (item.errorMessage != null) {
                                Text(item.errorMessage, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}
