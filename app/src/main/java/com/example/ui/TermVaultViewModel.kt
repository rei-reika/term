package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.TermVaultApp
import com.example.core.database.*
import com.example.core.service.ConnectionForegroundService
import com.example.core.sftp.RemoteFileEntry
import com.example.core.sftp.TransferQueueItem
import com.example.core.ssh.HostKeyDecision
import com.example.core.ssh.TunnelRuntimeState
import com.example.core.terminal.ManagedTerminalTab
import com.example.core.terminal.TerminalWorkspaceState
import com.example.data.repository.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SftpUiState(
    val selectedHostId: String? = null,
    val connectedHostLabel: String? = null,
    val currentPath: String = "/",
    val entries: List<RemoteFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val editingFilePath: String? = null,
    val editingFileContent: String = "",
    val isSavingFile: Boolean = false
)

data class MultiExecHostResult(
    val hostId: String,
    val hostLabel: String,
    val isRunning: Boolean = true,
    val exitCode: Int? = null,
    val output: String = "",
    val error: String? = null
)

class TermVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app: TermVaultApp = application as TermVaultApp
    private val repo = app.vaultRepository
    val terminalManager = app.terminalSessionManager
    val portForwardManager = app.portForwardManager
    val sftpManager = app.sftpSessionManager
    val biometricLockManager = app.biometricLockManager

    val groups: StateFlow<List<HostGroupEntity>> =
        repo.groups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val hosts: StateFlow<List<HostEntity>> =
        repo.hosts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val sshKeys: StateFlow<List<SshKeyEntity>> =
        repo.sshKeys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val identities: StateFlow<List<IdentityEntity>> =
        repo.identities.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val portForwardRules: StateFlow<List<PortForwardRuleEntity>> =
        repo.portForwardRules.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val snippetPackages: StateFlow<List<SnippetPackageEntity>> =
        repo.snippetPackages.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val snippets: StateFlow<List<SnippetEntity>> =
        repo.snippets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val knownHosts: StateFlow<List<KnownHostEntity>> =
        repo.knownHosts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val sessionLogs: StateFlow<List<SessionLogEntity>> =
        repo.sessionLogs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val commandHistory: StateFlow<List<CommandHistoryEntity>> =
        repo.commandHistory.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val workspaceTemplates: StateFlow<List<WorkspaceTemplateEntity>> =
        repo.workspaceTemplates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<AppSettings> =
        repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val workspaceState: StateFlow<TerminalWorkspaceState> = terminalManager.workspace
    val tunnelStates: StateFlow<Map<String, TunnelRuntimeState>> = portForwardManager.states
    val sftpTransfers: StateFlow<List<TransferQueueItem>> = sftpManager.transfers
    val pendingHostKeyChallenge = app.pendingHostKeyChallenge
    val isVaultLocked: StateFlow<Boolean> = biometricLockManager.isLocked

    private val _sftpUi = MutableStateFlow(SftpUiState())
    val sftpUi: StateFlow<SftpUiState> = _sftpUi.asStateFlow()

    private val _multiExecResults = MutableStateFlow<List<MultiExecHostResult>>(emptyList())
    val multiExecResults: StateFlow<List<MultiExecHostResult>> = _multiExecResults.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun resolveHostKeyChallenge(decision: HostKeyDecision) {
        app.resolveHostKeyChallenge(decision)
    }

    // --- Hosts & Groups ---
    fun saveGroup(group: HostGroupEntity) = viewModelScope.launch {
        repo.saveGroup(group)
        showMessage("Group \"${group.name}\" saved")
    }

    fun deleteGroup(id: String) = viewModelScope.launch {
        repo.deleteGroup(id)
        showMessage("Group removed")
    }

    fun saveHost(
        host: HostEntity,
        plainPassword: String?,
        keepExistingPassword: Boolean,
        plainProxyPassword: String?,
        keepExistingProxyPassword: Boolean
    ) = viewModelScope.launch {
        repo.saveHost(host, plainPassword, keepExistingPassword, plainProxyPassword, keepExistingProxyPassword)
        showMessage("Host \"${host.label}\" saved")
    }

    fun deleteHost(id: String) = viewModelScope.launch {
        repo.deleteHost(id)
        showMessage("Host deleted")
    }

    fun importOpenSshConfig(configText: String) = viewModelScope.launch {
        runCatching { repo.importFromOpenSshConfig(configText) }
            .onSuccess { count -> showMessage("Imported $count host(s) from SSH config") }
            .onFailure { err -> showMessage("Import failed: ${err.message}") }
    }

    fun importCsvHosts(csvText: String) = viewModelScope.launch {
        runCatching { repo.importFromCsv(csvText) }
            .onSuccess { count -> showMessage("Imported $count host(s) from CSV") }
            .onFailure { err -> showMessage("CSV import failed: ${err.message}") }
    }

    // --- Keychain & Identities ---
    fun generateKey(label: String, algorithm: KeyAlgorithm, passphrase: String?) = viewModelScope.launch {
        runCatching { repo.generateAndSaveSshKey(label, algorithm, passphrase) }
            .onSuccess { key -> showMessage("Generated ${key.algorithm.name} key \"${key.label}\"") }
            .onFailure { err -> showMessage("Key generation failed: ${err.message}") }
    }

    fun importKey(label: String, rawPrivateKey: String, passphrase: String?, certificateText: String?) =
        viewModelScope.launch {
            runCatching { repo.importAndSaveSshKey(label, rawPrivateKey, passphrase, certificateText) }
                .onSuccess { key -> showMessage("Imported ${key.sourceFormat} key \"${key.label}\"") }
                .onFailure { err -> showMessage("Key import failed: ${err.message}") }
        }

    fun attachCertificate(keyId: String, certText: String) = viewModelScope.launch {
        runCatching { repo.attachCertificateToKey(keyId, certText) }
            .onSuccess { showMessage("OpenSSH certificate attached") }
            .onFailure { err -> showMessage("Certificate error: ${err.message}") }
    }

    fun deleteSshKey(id: String) = viewModelScope.launch {
        repo.deleteSshKey(id)
        showMessage("SSH key deleted")
    }

    fun saveIdentity(identity: IdentityEntity, plainPassword: String?, keepExistingPassword: Boolean) =
        viewModelScope.launch {
            repo.saveIdentity(identity, plainPassword, keepExistingPassword)
            showMessage("Identity \"${identity.label}\" saved")
        }

    fun deleteIdentity(id: String) = viewModelScope.launch {
        repo.deleteIdentity(id)
        showMessage("Identity deleted")
    }

    // --- Terminal Connections & Workspace ---
    fun openLocalTerminal(onOpened: () -> Unit = {}) {
        terminalManager.openLocalTerminal(settings.value.terminalThemeId)
        refreshForegroundService()
        onOpened()
    }

    fun connectHost(host: HostEntity, onOpened: () -> Unit = {}) = viewModelScope.launch {
        if (host.protocol == ProtocolType.LOCAL) {
            openLocalTerminal(onOpened)
            return@launch
        }
        runCatching {
            val resolved = repo.resolveHostConfig(host.id)
            repo.markHostConnected(host.id)
            when (host.protocol) {
                ProtocolType.SSH -> terminalManager.openSshSession(resolved)
                ProtocolType.TELNET -> terminalManager.openTelnetSession(resolved)
                ProtocolType.LOCAL -> terminalManager.openLocalTerminal(settings.value.terminalThemeId)
            }
            refreshForegroundService()
            onOpened()
        }.onFailure { err ->
            showMessage("Cannot connect to ${host.label}: ${err.message}")
        }
    }

    fun quickConnectGroup(groupId: String, onOpened: () -> Unit = {}) = viewModelScope.launch {
        val members = hosts.value.filter { it.groupId == groupId }
        if (members.isEmpty()) {
            showMessage("No hosts inside this group")
            return@launch
        }
        members.forEach { host ->
            runCatching {
                if (host.protocol == ProtocolType.LOCAL) {
                    terminalManager.openLocalTerminal(settings.value.terminalThemeId)
                } else {
                    val resolved = repo.resolveHostConfig(host.id)
                    repo.markHostConnected(host.id)
                    if (host.protocol == ProtocolType.SSH) {
                        terminalManager.openSshSession(resolved)
                    } else {
                        terminalManager.openTelnetSession(resolved)
                    }
                }
            }
        }
        refreshForegroundService()
        onOpened()
    }

    fun saveCurrentWorkspaceTemplate(name: String) = viewModelScope.launch {
        val ws = workspaceState.value
        val ids = ws.tabs.mapNotNull { it.hostId }
        if (ids.isEmpty()) {
            showMessage("Open at least one saved host tab to save a workspace")
            return@launch
        }
        repo.saveWorkspaceTemplate(
            WorkspaceTemplateEntity(
                name = name.ifBlank { "Workspace" },
                isSplitView = ws.isSplitView,
                hostIds = ids
            )
        )
        showMessage("Workspace template saved")
    }

    fun restoreWorkspaceTemplate(template: WorkspaceTemplateEntity, onOpened: () -> Unit) =
        viewModelScope.launch {
            var opened = 0
            template.hostIds.forEach { id ->
                val host = hosts.value.firstOrNull { it.id == id } ?: return@forEach
                runCatching {
                    val resolved = repo.resolveHostConfig(host.id)
                    if (host.protocol == ProtocolType.SSH) terminalManager.openSshSession(resolved)
                    else if (host.protocol == ProtocolType.TELNET) terminalManager.openTelnetSession(resolved)
                    opened++
                }
            }
            if (template.isSplitView && opened >= 2 && !workspaceState.value.isSplitView) {
                terminalManager.toggleSplitView()
            }
            refreshForegroundService()
            if (opened > 0) onOpened() else showMessage("No saved hosts found for this template")
        }

    fun deleteWorkspaceTemplate(id: String) = viewModelScope.launch {
        repo.deleteWorkspaceTemplate(id)
        showMessage("Workspace template removed")
    }

    fun closeTerminalTab(tabId: String) {
        terminalManager.closeTab(tabId)
        refreshForegroundService()
    }

    // --- Port Forwarding ---
    fun savePortForwardRule(rule: PortForwardRuleEntity) = viewModelScope.launch {
        repo.savePortForwardRule(rule)
        showMessage("Tunnel \"${rule.label}\" saved")
    }

    fun deletePortForwardRule(id: String) = viewModelScope.launch {
        portForwardManager.stopTunnel(id)
        repo.deletePortForwardRule(id)
        refreshForegroundService()
        showMessage("Tunnel deleted")
    }

    fun toggleTunnel(rule: PortForwardRuleEntity) = viewModelScope.launch {
        val current = tunnelStates.value[rule.id]?.status
        if (current == com.example.core.ssh.TunnelStatus.ACTIVE ||
            current == com.example.core.ssh.TunnelStatus.CONNECTING
        ) {
            portForwardManager.stopTunnel(rule.id)
            refreshForegroundService()
        } else {
            runCatching {
                val resolved = repo.resolveHostConfig(rule.hostId)
                portForwardManager.startTunnel(rule, resolved)
            }.onFailure { err ->
                showMessage("Tunnel failed: ${err.message}")
            }
            refreshForegroundService()
        }
    }

    // --- Snippets & Multi-Host Execution ---
    fun saveSnippetPackage(pkg: SnippetPackageEntity) = viewModelScope.launch {
        repo.saveSnippetPackage(pkg)
        showMessage("Snippet package saved")
    }

    fun deleteSnippetPackage(id: String) = viewModelScope.launch {
        repo.deleteSnippetPackage(id)
        showMessage("Package removed")
    }

    fun saveSnippet(snippet: SnippetEntity) = viewModelScope.launch {
        repo.saveSnippet(snippet)
        showMessage("Snippet \"${snippet.label}\" saved")
    }

    fun deleteSnippet(id: String) = viewModelScope.launch {
        repo.deleteSnippet(id)
        showMessage("Snippet deleted")
    }

    fun executeSnippetOnActiveTab(snippet: SnippetEntity) {
        terminalManager.sendInput("${snippet.script}\n")
        showMessage("Executed \"${snippet.label}\" in terminal")
    }

    fun executeSnippetOnMultipleHosts(snippet: SnippetEntity, targetHosts: List<HostEntity>) =
        viewModelScope.launch {
            if (targetHosts.isEmpty()) return@launch
            _multiExecResults.value = targetHosts.map {
                MultiExecHostResult(hostId = it.id, hostLabel = it.label, isRunning = true)
            }
            targetHosts.map { host ->
                async(Dispatchers.IO) {
                    val outcome = runCatching {
                        val resolved = repo.resolveHostConfig(host.id)
                        app.sshClientEngine.executeCommand(resolved, snippet.script)
                    }
                    _multiExecResults.update { list ->
                        list.map { row ->
                            if (row.hostId != host.id) row
                            else outcome.fold(
                                onSuccess = { (code, output) ->
                                    row.copy(isRunning = false, exitCode = code, output = output)
                                },
                                onFailure = { err ->
                                    row.copy(isRunning = false, error = err.message ?: "Execution error")
                                }
                            )
                        }
                    }
                }
            }.awaitAll()
        }

    fun clearMultiExecResults() {
        _multiExecResults.value = emptyList()
    }

    // --- SFTP Browser ---
    fun connectSftp(host: HostEntity) = viewModelScope.launch {
        _sftpUi.update {
            it.copy(selectedHostId = host.id, isLoading = true, error = null)
        }
        runCatching {
            val resolved = repo.resolveHostConfig(host.id)
            val home = sftpManager.connect(resolved)
            val entries = sftpManager.listDirectory(home)
            home to entries
        }.onSuccess { (home, entries) ->
            _sftpUi.update {
                it.copy(
                    connectedHostLabel = host.label,
                    currentPath = home,
                    entries = entries,
                    isLoading = false,
                    error = null
                )
            }
            refreshForegroundService()
        }.onFailure { err ->
            _sftpUi.update {
                it.copy(isLoading = false, error = err.message ?: "SFTP connection failed")
            }
        }
    }

    fun disconnectSftp() {
        sftpManager.disconnect()
        _sftpUi.value = SftpUiState()
        refreshForegroundService()
    }

    fun navigateSftp(path: String) = viewModelScope.launch {
        _sftpUi.update { it.copy(isLoading = true, error = null) }
        runCatching { sftpManager.listDirectory(path) }
            .onSuccess { entries ->
                _sftpUi.update {
                    it.copy(
                        currentPath = com.example.core.sftp.SftpSessionManager.normalizeRemotePath(path),
                        entries = entries,
                        isLoading = false
                    )
                }
            }
            .onFailure { err ->
                _sftpUi.update { it.copy(isLoading = false, error = err.message ?: "Cannot list directory") }
            }
    }

    fun sftpCreateFolder(name: String) = viewModelScope.launch {
        val dir = _sftpUi.value.currentPath
        runCatching { sftpManager.mkdir(dir, name) }
            .onSuccess {
                showMessage("Created folder \"$name\"")
                navigateSftp(dir)
            }
            .onFailure { showMessage("Create folder failed: ${it.message}") }
    }

    fun sftpRename(entry: RemoteFileEntry, newName: String) = viewModelScope.launch {
        val parent = com.example.core.sftp.SftpSessionManager.parentPath(entry.fullPath)
        val safe = runCatching { com.example.core.sftp.SftpSessionManager.sanitizeSegment(newName) }
            .getOrElse {
                showMessage(it.message ?: "Invalid name")
                return@launch
            }
        val target = com.example.core.sftp.SftpSessionManager.joinPath(parent, safe)
        runCatching { sftpManager.renameOrMove(entry.fullPath, target) }
            .onSuccess {
                showMessage("Renamed to \"$safe\"")
                navigateSftp(_sftpUi.value.currentPath)
            }
            .onFailure { showMessage("Rename failed: ${it.message}") }
    }

    fun sftpDelete(entry: RemoteFileEntry) = viewModelScope.launch {
        runCatching { sftpManager.deleteEntry(entry) }
            .onSuccess {
                showMessage("Deleted \"${entry.name}\"")
                navigateSftp(_sftpUi.value.currentPath)
            }
            .onFailure { showMessage("Delete failed: ${it.message}") }
    }

    fun sftpUploadFromUri(uri: Uri, displayName: String, sizeBytes: Long) {
        val dir = _sftpUi.value.currentPath
        val resolver = app.contentResolver
        sftpManager.enqueueUpload(
            remoteDir = dir,
            fileName = displayName,
            totalBytes = sizeBytes,
            streamProvider = { resolver.openInputStream(uri) },
            onCompleted = { navigateSftp(dir) }
        )
        showMessage("Queued upload: $displayName")
    }

    fun sftpDownloadToUri(entry: RemoteFileEntry, destinationUri: Uri) {
        val resolver = app.contentResolver
        sftpManager.enqueueDownload(
            entry = entry,
            streamProvider = { resolver.openOutputStream(destinationUri) },
            onCompleted = { showMessage("Downloaded ${entry.name}") }
        )
        showMessage("Queued download: ${entry.name}")
    }

    fun sftpOpenFileEditor(entry: RemoteFileEntry) = viewModelScope.launch {
        _sftpUi.update { it.copy(isLoading = true, error = null) }
        runCatching { sftpManager.readTextFile(entry.fullPath) }
            .onSuccess { text ->
                _sftpUi.update {
                    it.copy(
                        isLoading = false,
                        editingFilePath = entry.fullPath,
                        editingFileContent = text
                    )
                }
            }
            .onFailure { err ->
                _sftpUi.update { it.copy(isLoading = false) }
                showMessage("Cannot open editor: ${err.message}")
            }
    }

    fun sftpUpdateEditorContent(text: String) {
        _sftpUi.update { it.copy(editingFileContent = text) }
    }

    fun sftpSaveEditorFile() = viewModelScope.launch {
        val path = _sftpUi.value.editingFilePath ?: return@launch
        val content = _sftpUi.value.editingFileContent
        _sftpUi.update { it.copy(isSavingFile = true) }
        runCatching { sftpManager.writeTextFile(path, content) }
            .onSuccess {
                _sftpUi.update { it.copy(isSavingFile = false, editingFilePath = null) }
                showMessage("Saved $path")
                navigateSftp(_sftpUi.value.currentPath)
            }
            .onFailure { err ->
                _sftpUi.update { it.copy(isSavingFile = false) }
                showMessage("Save failed: ${err.message}")
            }
    }

    fun sftpCloseEditor() {
        _sftpUi.update { it.copy(editingFilePath = null, editingFileContent = "") }
    }

    // --- Audit, Settings & Encrypted .tvault Backup ---
    fun deleteKnownHost(id: String) = viewModelScope.launch {
        repo.deleteKnownHost(id)
        showMessage("Known host entry removed")
    }

    fun bookmarkSessionLog(id: String, bookmarked: Boolean, comment: String) = viewModelScope.launch {
        repo.updateLogBookmark(id, bookmarked, comment)
        showMessage(if (bookmarked) "Log bookmarked" else "Bookmark removed")
    }

    fun deleteSessionLog(id: String) = viewModelScope.launch {
        repo.deleteSessionLog(id)
        showMessage("Session log deleted")
    }

    fun clearCommandHistory() = viewModelScope.launch {
        repo.clearCommandHistory()
        showMessage("Command history cleared")
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = viewModelScope.launch {
        repo.updateSettings(transform)
    }

    fun exportEncryptedVaultToUri(uri: Uri, passphrase: String) = viewModelScope.launch {
        val chars = passphrase.toCharArray()
        try {
            val bytes = repo.exportEncryptedVault(chars)
            withContext(Dispatchers.IO) {
                app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("Could not write to selected location")
            }
            showMessage("Encrypted vault exported (${bytes.size} bytes)")
        } catch (t: Throwable) {
            showMessage("Export failed: ${t.message}")
        } finally {
            chars.fill('\u0000')
        }
    }

    fun importEncryptedVaultFromUri(uri: Uri, passphrase: String) = viewModelScope.launch {
        val chars = passphrase.toCharArray()
        try {
            val bytes = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not read selected .tvault file")
            }
            val count = repo.importEncryptedVault(bytes, chars)
            showMessage("Restored $count encrypted vault record(s)")
        } catch (t: Throwable) {
            showMessage("Import failed: ${t.message ?: "Wrong passphrase or corrupted file"}")
        } finally {
            chars.fill('\u0000')
        }
    }

    private fun refreshForegroundService() {
        val sessions = terminalManager.activeSessionCount
        val tunnels = portForwardManager.activeCount
        val sftp = if (sftpManager.isConnected) 1 else 0
        val total = sessions + tunnels + sftp
        val summary = buildList {
            if (sessions > 0) add("$sessions terminal(s)")
            if (tunnels > 0) add("$tunnels tunnel(s)")
            if (sftp > 0) add("SFTP connected")
        }.joinToString(" • ")
        ConnectionForegroundService.updateOrStop(app, total, summary)
    }
}
