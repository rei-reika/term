package com.example.ui.feature.keychain

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.IdentityEntity
import com.example.core.database.KeyAlgorithm
import com.example.core.database.SshKeyEntity
import com.example.ui.TermVaultViewModel
import com.example.ui.components.SectionEmptyState
import com.example.ui.feature.hosts.SimpleSelectorField
import com.example.ui.theme.JetBrainsMono

@Composable
fun KeychainScreen(viewModel: TermVaultViewModel) {
    val keys by viewModel.sshKeys.collectAsStateWithLifecycle()
    val identities by viewModel.identities.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = SSH Keys, 1 = Identities
    var showGenerateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var certTargetKey by remember { mutableStateOf<SshKeyEntity?>(null) }
    var editingIdentity by remember { mutableStateOf<IdentityEntity?>(null) }
    var showIdentityDialog by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (selectedTab == 0) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = { showImportDialog = true },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.testTag("import_key_fab")
                    ) {
                        Icon(Icons.Default.FileUpload, contentDescription = "Import SSH key")
                    }
                    ExtendedFloatingActionButton(
                        onClick = { showGenerateDialog = true },
                        icon = { Icon(Icons.Default.Key, contentDescription = null) },
                        text = { Text("Generate Key") },
                        modifier = Modifier.testTag("generate_key_fab")
                    )
                }
            } else {
                ExtendedFloatingActionButton(
                    onClick = {
                        editingIdentity = null
                        showIdentityDialog = true
                    },
                    icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                    text = { Text("New Identity") },
                    modifier = Modifier.testTag("add_identity_fab")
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
                Text("Encrypted Keychain", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Keys, OpenSSH certificates & identities protected with Android Keystore + SQLCipher",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SecondaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("SSH Keys (${keys.size})") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Identities (${identities.size})") }
                )
            }

            if (selectedTab == 0) {
                if (keys.isEmpty()) {
                    SectionEmptyState(
                        icon = Icons.Default.VpnKey,
                        title = "No SSH Keys Stored",
                        subtitle = "Generate an Ed25519/RSA/ECDSA key pair or import existing OpenSSH, PEM, or PuTTY (.ppk) keys.",
                        actionLabel = "Generate Ed25519 Key",
                        onAction = { showGenerateDialog = true }
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(keys, key = { it.id }) { key ->
                            SshKeyCard(
                                key = key,
                                onCopyPublicKey = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("SSH Public Key", key.publicKeyOpenSsh))
                                    viewModel.showMessage("Public key copied to clipboard")
                                },
                                onAttachCert = { certTargetKey = key },
                                onDelete = { viewModel.deleteSshKey(key.id) }
                            )
                        }
                        item { Spacer(Modifier.height(100.dp)) }
                    }
                }
            } else {
                if (identities.isEmpty()) {
                    SectionEmptyState(
                        icon = Icons.Default.Badge,
                        title = "No Identities Yet",
                        subtitle = "Bundle a username, password, and SSH key into an Identity to reuse across multiple hosts & groups.",
                        actionLabel = "Create Identity",
                        onAction = {
                            editingIdentity = null
                            showIdentityDialog = true
                        }
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(identities, key = { it.id }) { identity ->
                            val linkedKey = keys.firstOrNull { it.id == identity.sshKeyId }
                            IdentityCard(
                                identity = identity,
                                linkedKeyLabel = linkedKey?.label,
                                onEdit = {
                                    editingIdentity = identity
                                    showIdentityDialog = true
                                },
                                onDelete = { viewModel.deleteIdentity(identity.id) }
                            )
                        }
                        item { Spacer(Modifier.height(100.dp)) }
                    }
                }
            }
        }
    }

    if (showGenerateDialog) {
        GenerateKeyDialog(
            onDismiss = { showGenerateDialog = false },
            onGenerate = { label, algo, pass ->
                viewModel.generateKey(label, algo, pass)
                showGenerateDialog = false
            }
        )
    }

    if (showImportDialog) {
        ImportKeyDialog(
            onDismiss = { showImportDialog = false },
            onImport = { label, raw, pass, cert ->
                viewModel.importKey(label, raw, pass, cert)
                showImportDialog = false
            }
        )
    }

    certTargetKey?.let { key ->
        AttachCertificateDialog(
            keyLabel = key.label,
            onDismiss = { certTargetKey = null },
            onAttach = { cert ->
                viewModel.attachCertificate(key.id, cert)
                certTargetKey = null
            }
        )
    }

    if (showIdentityDialog) {
        IdentityEditorDialog(
            initial = editingIdentity,
            sshKeys = keys,
            onDismiss = { showIdentityDialog = false },
            onSave = { identity, pass, keep ->
                viewModel.saveIdentity(identity, pass, keep)
                showIdentityDialog = false
            }
        )
    }
}

@Composable
private fun SshKeyCard(
    key: SshKeyEntity,
    onCopyPublicKey: () -> Unit,
    onAttachCert: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.VpnKey, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(key.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${key.algorithm.name} • ${key.sourceFormat}" +
                            if (key.encryptedCertificate != null) " • Cert Attached" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                IconButton(onClick = onCopyPublicKey) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy public key")
                }
                IconButton(onClick = onAttachCert) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = "Attach OpenSSH certificate")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete key", tint = MaterialTheme.colorScheme.error)
                }
            }
            Text(
                text = key.fingerprintSha256,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IdentityCard(
    identity: IdentityEntity,
    linkedKeyLabel: String?,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Badge, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(identity.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    buildString {
                        append("user: ${identity.username}")
                        if (identity.encryptedPassword != null) append(" • Password")
                        if (linkedKeyLabel != null) append(" • Key: $linkedKeyLabel")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "Edit identity")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete identity", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun GenerateKeyDialog(
    onDismiss: () -> Unit,
    onGenerate: (String, KeyAlgorithm, String?) -> Unit
) {
    var label by remember { mutableStateOf("Workstation Ed25519") }
    var algo by remember { mutableStateOf(KeyAlgorithm.ED25519) }
    var passphrase by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Generate SSH Key Pair") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Key Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("gen_key_label_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyAlgorithm.entries.forEach { option ->
                        FilterChip(
                            selected = algo == option,
                            onClick = { algo = option },
                            label = { Text(option.name) }
                        )
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onGenerate(label.trim(), algo, passphrase.takeIf { it.isNotEmpty() }) },
                modifier = Modifier.testTag("confirm_generate_key_button")
            ) {
                Text("Generate")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ImportKeyDialog(
    onDismiss: () -> Unit,
    onImport: (String, String, String?, String?) -> Unit
) {
    val context = LocalContext.current
    var label by remember { mutableStateOf("") }
    var rawKey by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var certText by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { content ->
                if (!content.isNullOrBlank()) rawKey = content
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Key (OpenSSH / PEM / PuTTY .ppk)") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Load Private Key File via SAF")
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Key Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rawKey,
                    onValueChange = { rawKey = it },
                    label = { Text("Private Key Content (OpenSSH, PEM, or .ppk)") },
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase (if encrypted)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = certText,
                    onValueChange = { certText = it },
                    label = { Text("OpenSSH Certificate (-cert.pub, optional)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = rawKey.isNotBlank(),
                onClick = {
                    onImport(
                        label.trim(),
                        rawKey,
                        passphrase.takeIf { it.isNotEmpty() },
                        certText.takeIf { it.isNotBlank() }
                    )
                }
            ) {
                Text("Import Key")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AttachCertificateDialog(
    keyLabel: String,
    onDismiss: () -> Unit,
    onAttach: (String) -> Unit
) {
    var cert by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Attach OpenSSH Certificate to $keyLabel") },
        text = {
            OutlinedTextField(
                value = cert,
                onValueChange = { cert = it },
                label = { Text("Paste *-cert.pub content") },
                minLines = 4,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(enabled = cert.isNotBlank(), onClick = { onAttach(cert) }) {
                Text("Attach")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun IdentityEditorDialog(
    initial: IdentityEntity?,
    sshKeys: List<SshKeyEntity>,
    onDismiss: () -> Unit,
    onSave: (IdentityEntity, String?, Boolean) -> Unit
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var keepPass by remember { mutableStateOf(initial?.encryptedPassword != null) }
    var selectedKeyId by remember { mutableStateOf(initial?.sshKeyId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Identity" else "Edit Identity") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Identity Label (e.g. DevOps Ubuntu)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("identity_label_input")
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (it.isNotEmpty()) keepPass = false
                    },
                    label = { Text(if (keepPass) "Password (encrypted • blank to keep)" else "Password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SimpleSelectorField(
                    label = "Linked SSH Key",
                    selectedLabel = sshKeys.firstOrNull { it.id == selectedKeyId }?.label ?: "None",
                    options = listOf(null to "None") + sshKeys.map { it.id to "${it.label} (${it.algorithm.name})" },
                    onSelect = { selectedKeyId = it }
                )
            }
        },
        confirmButton = {
            Button(
                enabled = label.isNotBlank() && username.isNotBlank(),
                onClick = {
                    val entity = (initial ?: IdentityEntity(label = "", username = "")).copy(
                        label = label.trim(),
                        username = username.trim(),
                        sshKeyId = selectedKeyId
                    )
                    onSave(entity, password.takeIf { it.isNotEmpty() }, keepPass)
                },
                modifier = Modifier.testTag("save_identity_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
