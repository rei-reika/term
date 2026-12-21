package com.example.core.terminal

import android.content.Context
import android.os.Build
import com.example.core.database.ProtocolType
import com.example.core.database.SessionLogEntity
import com.example.core.ssh.ActiveSshShell
import com.example.core.ssh.ResolvedHostConfig
import com.example.core.ssh.SshClientEngine
import com.example.core.ssh.TelnetConnection
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.OutputStream
import java.util.UUID

enum class SessionConnectionState { CONNECTING, CONNECTED, DISCONNECTED, ERROR }

/**
 * Represents one active terminal tab backed either by:
 * - Termux native TerminalSession (for Local Terminal via /system/bin/sh PTY)
 * - Termux TerminalEmulator bridged to a live SSH or Telnet stream
 */
class ManagedTerminalTab(
    val id: String = UUID.randomUUID().toString(),
    val hostId: String?,
    val title: String,
    val subtitle: String,
    val protocol: ProtocolType,
    val themeId: String,
    val sessionLogId: String = UUID.randomUUID().toString(),
    val startedAt: Long = System.currentTimeMillis()
) {
    var localTermuxSession: TerminalSession? = null
    var remoteEmulator: TerminalEmulator? = null
    var activeSshShell: ActiveSshShell? = null
    var activeTelnet: TelnetConnection? = null
    var localFallbackProcess: Process? = null
    var remoteWriter: OutputStream? = null
    var readerJob: Job? = null

    val logBuffer: StringBuilder = StringBuilder()
    val currentLineBuffer: StringBuilder = StringBuilder()

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _state = MutableStateFlow(SessionConnectionState.CONNECTING)
    val state: StateFlow<SessionConnectionState> = _state.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _liveInputLine = MutableStateFlow("")
    val liveInputLine: StateFlow<String> = _liveInputLine.asStateFlow()

    private val _remotePaths = MutableStateFlow<List<String>>(emptyList())
    val remotePaths: StateFlow<List<String>> = _remotePaths.asStateFlow()

    private val _useNativeView = MutableStateFlow(false)
    val useNativeView: StateFlow<Boolean> = _useNativeView.asStateFlow()

    fun setUseNativeView(enabled: Boolean) {
        _useNativeView.value = enabled
    }

    fun bumpRevision() {
        _revision.update { it + 1L }
    }

    fun setState(newState: SessionConnectionState, error: String? = null) {
        _state.value = newState
        _errorMessage.value = error
    }

    fun setRemotePaths(paths: List<String>) {
        _remotePaths.value = paths
    }

    fun appendLog(text: String) {
        synchronized(logBuffer) {
            if (logBuffer.length > 200_000) {
                logBuffer.delete(0, 50_000)
            }
            logBuffer.append(text)
        }
    }

    fun snapshotLog(): String = synchronized(logBuffer) { logBuffer.toString() }

    fun trackTypedText(text: String, onCommandCommitted: (String) -> Unit) {
        for (ch in text) {
            when (ch) {
                '\r', '\n' -> {
                    val cmd = currentLineBuffer.toString().trim()
                    currentLineBuffer.clear()
                    _liveInputLine.value = ""
                    if (cmd.isNotEmpty() && !cmd.startsWith(" ")) {
                        onCommandCommitted(cmd)
                    }
                }
                '\u007f', '\b' -> {
                    if (currentLineBuffer.isNotEmpty()) {
                        currentLineBuffer.deleteCharAt(currentLineBuffer.length - 1)
                    }
                    _liveInputLine.value = currentLineBuffer.toString()
                }
                '\u0003', '\u0015' -> { // Ctrl+C or Ctrl+U
                    currentLineBuffer.clear()
                    _liveInputLine.value = ""
                }
                else -> if (ch.code >= 32) {
                    currentLineBuffer.append(ch)
                    _liveInputLine.value = currentLineBuffer.toString()
                }
            }
        }
    }

    fun writeBytes(data: ByteArray) {
        val local = localTermuxSession
        if (local != null && local.isRunning) {
            local.write(data, 0, data.size)
            return
        }
        val telnet = activeTelnet
        if (telnet != null && telnet.isConnected) {
            telnet.write(data)
            return
        }
        val writer = remoteWriter
        if (writer != null) {
            runCatching {
                synchronized(writer) {
                    writer.write(data)
                    writer.flush()
                }
            }
        }
    }

    fun resize(cols: Int, rows: Int) {
        val safeCols = cols.coerceIn(24, 240)
        val safeRows = rows.coerceIn(8, 120)
        remoteEmulator?.resize(safeCols, safeRows)
        activeSshShell?.resize(safeCols, safeRows)
        bumpRevision()
    }

    fun close() {
        readerJob?.cancel()
        runCatching { localTermuxSession?.finishIfRunning() }
        runCatching { activeSshShell?.close() }
        runCatching { activeTelnet?.close() }
        runCatching { localFallbackProcess?.destroy() }
        remoteWriter = null
        setState(SessionConnectionState.DISCONNECTED)
    }
}

data class TerminalWorkspaceState(
    val tabs: List<ManagedTerminalTab> = emptyList(),
    val activeTabId: String? = null,
    val secondaryTabId: String? = null,
    val isSplitView: Boolean = false,
    val isBroadcastInput: Boolean = false
)

/**
 * Orchestrates multi-tab terminal workspaces, Split View, Broadcast Input, Local Termux PTY,
 * SSH & Telnet streams via Termux TerminalEmulator, Startup Snippets, Session Logs, and History.
 */
class TerminalSessionManager(
    private val context: Context,
    private val sshEngine: SshClientEngine,
    private val onSaveSessionLog: suspend (SessionLogEntity) -> Unit,
    private val onRecordCommand: suspend (hostId: String?, command: String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _workspace = MutableStateFlow(TerminalWorkspaceState())
    val workspace: StateFlow<TerminalWorkspaceState> = _workspace.asStateFlow()

    val activeSessionCount: Int
        get() = _workspace.value.tabs.count { it.state.value == SessionConnectionState.CONNECTED }

    private fun isNativePtySupported(): Boolean {
        if ("robolectric".equals(Build.FINGERPRINT, ignoreCase = true)) return false
        return runCatching {
            System.loadLibrary("termux")
            true
        }.getOrDefault(false)
    }

    fun openLocalTerminal(themeId: String = "termvault"): ManagedTerminalTab {
        val tab = ManagedTerminalTab(
            hostId = null,
            title = "Local Shell",
            subtitle = "/system/bin/sh",
            protocol = ProtocolType.LOCAL,
            themeId = themeId
        )
        registerTab(tab)

        val cwd = context.filesDir.absolutePath
        val env = arrayOf(
            "HOME=$cwd",
            "TERM=xterm-256color",
            "TMPDIR=${context.cacheDir.absolutePath}",
            "PATH=/system/bin:/system/xbin:/vendor/bin"
        )
        val client = buildSessionClient(tab)

        // Try native Termux TerminalSession PTY first; gracefully fall back to ProcessBuilder + Termux TerminalEmulator
        val startedNativePty = if (isNativePtySupported()) {
            runCatching {
                val session = TerminalSession(
                    "/system/bin/sh",
                    cwd,
                    arrayOf("-i"),
                    env,
                    2000,
                    client
                )
                tab.localTermuxSession = session
                tab.setUseNativeView(true)
                tab.setState(SessionConnectionState.CONNECTED)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!startedNativePty) {
            startLocalProcessFallback(tab, cwd, client)
        }
        return tab
    }

    fun fallbackLocalTabToProcess(tab: ManagedTerminalTab) {
        if (!tab.useNativeView.value) return
        tab.setUseNativeView(false)
        runCatching { tab.localTermuxSession?.finishIfRunning() }
        tab.localTermuxSession = null
        if (tab.remoteEmulator == null) {
            val cwd = context.filesDir.absolutePath
            startLocalProcessFallback(tab, cwd, buildSessionClient(tab))
        }
    }

    fun openSshSession(config: ResolvedHostConfig): ManagedTerminalTab {
        val tab = ManagedTerminalTab(
            hostId = config.host.id,
            title = config.host.label,
            subtitle = "${config.effectiveUsername.ifBlank { "root" }}@${config.host.hostname}:${config.effectivePort}",
            protocol = ProtocolType.SSH,
            themeId = config.host.terminalThemeId
        )
        registerTab(tab)
        val emulator = createRemoteEmulator(tab)
        tab.remoteEmulator = emulator
        feedText(tab, "\u001b[36m[TermVault]\u001b[0m Connecting via SSH to ${tab.subtitle}...\r\n")

        tab.readerJob = scope.launch {
            try {
                val shell = sshEngine.openInteractiveShell(config, cols = 80, rows = 24)
                tab.activeSshShell = shell
                tab.remoteWriter = shell.outputStream
                tab.setState(SessionConnectionState.CONNECTED)

                // Execute Startup Snippet automatically if configured on host or inherited from group
                val startup = config.effectiveStartupSnippet?.trim()
                if (!startup.isNullOrEmpty()) {
                    sendToTab(tab, "$startup\n", recordHistory = false)
                }

                // Fetch initial home directory listing for remote autocomplete paths
                launch {
                    runCatching {
                        val (_, out) = sshEngine.executeOnSession(
                            shell.bundle.targetSession,
                            "ls -1p 2>/dev/null | head -n 40",
                            timeoutMs = 5_000
                        )
                        val paths = out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                        tab.setRemotePaths(paths)
                    }
                }

                val buf = ByteArray(8192)
                while (isActive && shell.channel.isConnected) {
                    val n = shell.inputStream.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        val chunk = String(buf, 0, n, Charsets.UTF_8)
                        feedBytes(tab, buf, n, chunk)
                    }
                }
                feedText(tab, "\r\n\u001b[33m[Session closed]\u001b[0m\r\n")
                tab.setState(SessionConnectionState.DISCONNECTED)
            } catch (t: Throwable) {
                val msg = t.message ?: "SSH connection failed"
                feedText(tab, "\r\n\u001b[31m[SSH Error]\u001b[0m $msg\r\n")
                tab.setState(SessionConnectionState.ERROR, msg)
            } finally {
                persistLog(tab)
            }
        }
        return tab
    }

    fun openTelnetSession(config: ResolvedHostConfig): ManagedTerminalTab {
        val tab = ManagedTerminalTab(
            hostId = config.host.id,
            title = config.host.label,
            subtitle = "telnet://${config.host.hostname}:${config.effectivePort}",
            protocol = ProtocolType.TELNET,
            themeId = config.host.terminalThemeId
        )
        registerTab(tab)
        tab.remoteEmulator = createRemoteEmulator(tab)
        feedText(tab, "\u001b[36m[TermVault]\u001b[0m Connecting via Telnet to ${config.host.hostname}:${config.effectivePort}...\r\n")

        tab.readerJob = scope.launch {
            try {
                val conn = TelnetConnection.connect(config.host.hostname, config.effectivePort)
                tab.activeTelnet = conn
                tab.setState(SessionConnectionState.CONNECTED)

                val startup = config.effectiveStartupSnippet?.trim()
                if (!startup.isNullOrEmpty()) {
                    sendToTab(tab, "$startup\r\n", recordHistory = false)
                }

                val buf = ByteArray(4096)
                while (isActive && conn.isConnected) {
                    val n = conn.readFiltered(buf)
                    if (n < 0) break
                    if (n > 0) {
                        val chunk = String(buf, 0, n, Charsets.UTF_8)
                        feedBytes(tab, buf, n, chunk)
                    }
                }
                feedText(tab, "\r\n\u001b[33m[Telnet connection closed]\u001b[0m\r\n")
                tab.setState(SessionConnectionState.DISCONNECTED)
            } catch (t: Throwable) {
                val msg = t.message ?: "Telnet connection failed"
                feedText(tab, "\r\n\u001b[31m[Telnet Error]\u001b[0m $msg\r\n")
                tab.setState(SessionConnectionState.ERROR, msg)
            } finally {
                persistLog(tab)
            }
        }
        return tab
    }

    fun selectTab(tabId: String) {
        _workspace.update { ws ->
            ws.copy(activeTabId = tabId)
        }
    }

    fun selectSecondaryTab(tabId: String?) {
        _workspace.update { ws ->
            ws.copy(secondaryTabId = tabId)
        }
    }

    fun toggleSplitView() {
        _workspace.update { ws ->
            val nextSplit = !ws.isSplitView
            val secondary = if (nextSplit && ws.secondaryTabId == null) {
                ws.tabs.firstOrNull { it.id != ws.activeTabId }?.id
            } else {
                ws.secondaryTabId
            }
            ws.copy(isSplitView = nextSplit, secondaryTabId = secondary)
        }
    }

    fun toggleBroadcastInput() {
        _workspace.update { it.copy(isBroadcastInput = !it.isBroadcastInput) }
    }

    fun sendInput(text: String, targetTabId: String? = null, recordHistory: Boolean = true) {
        val ws = _workspace.value
        val targets = if (ws.isBroadcastInput && ws.isSplitView) {
            listOfNotNull(
                ws.tabs.firstOrNull { it.id == ws.activeTabId },
                ws.tabs.firstOrNull { it.id == ws.secondaryTabId }
            ).distinctBy { it.id }
        } else {
            val id = targetTabId ?: ws.activeTabId
            listOfNotNull(ws.tabs.firstOrNull { it.id == id })
        }
        targets.forEach { tab ->
            sendToTab(tab, text, recordHistory)
        }
    }

    fun sendToTab(tab: ManagedTerminalTab, text: String, recordHistory: Boolean = true) {
        if (recordHistory) {
            tab.trackTypedText(text) { cmd ->
                scope.launch { onRecordCommand(tab.hostId, cmd) }
            }
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        scope.launch {
            tab.writeBytes(bytes)
        }
    }

    fun closeTab(tabId: String) {
        val tab = _workspace.value.tabs.firstOrNull { it.id == tabId } ?: return
        scope.launch { persistLog(tab) }
        tab.close()
        _workspace.update { ws ->
            val remaining = ws.tabs.filterNot { it.id == tabId }
            val nextActive = if (ws.activeTabId == tabId) remaining.firstOrNull()?.id else ws.activeTabId
            val nextSecondary = if (ws.secondaryTabId == tabId) {
                remaining.firstOrNull { it.id != nextActive }?.id
            } else {
                ws.secondaryTabId
            }
            ws.copy(
                tabs = remaining,
                activeTabId = nextActive,
                secondaryTabId = nextSecondary,
                isSplitView = ws.isSplitView && remaining.size >= 2
            )
        }
    }

    fun closeAllTabs() {
        _workspace.value.tabs.toList().forEach { closeTab(it.id) }
    }

    private fun startLocalProcessFallback(
        tab: ManagedTerminalTab,
        cwd: String,
        client: TerminalSessionClient
    ) {
        tab.remoteEmulator = createRemoteEmulator(tab, client)
        tab.readerJob = scope.launch {
            try {
                val pb = ProcessBuilder("/system/bin/sh")
                    .directory(File(cwd))
                    .redirectErrorStream(true)
                pb.environment()["TERM"] = "xterm-256color"
                pb.environment()["HOME"] = cwd
                val proc = pb.start()
                tab.localFallbackProcess = proc
                tab.remoteWriter = proc.outputStream
                tab.setState(SessionConnectionState.CONNECTED)
                feedText(tab, "\u001b[32mTermVault Local Shell (/system/bin/sh)\u001b[0m\r\n$ ")

                val buf = ByteArray(4096)
                val input = proc.inputStream
                while (isActive) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        val raw = String(buf, 0, n, Charsets.UTF_8).replace("\n", "\r\n")
                        val converted = raw.toByteArray(Charsets.UTF_8)
                        feedBytes(tab, converted, converted.size, raw)
                    }
                }
                tab.setState(SessionConnectionState.DISCONNECTED)
            } catch (t: Throwable) {
                val msg = t.message ?: "Local shell error"
                feedText(tab, "\r\n\u001b[31m[Local Shell Error]\u001b[0m $msg\r\n")
                tab.setState(SessionConnectionState.ERROR, msg)
            } finally {
                persistLog(tab)
            }
        }
    }

    private fun registerTab(tab: ManagedTerminalTab) {
        _workspace.update { ws ->
            val updated = ws.tabs + tab
            ws.copy(
                tabs = updated,
                activeTabId = tab.id,
                secondaryTabId = if (ws.isSplitView && ws.secondaryTabId == null && updated.size >= 2) {
                    updated.first { it.id != tab.id }.id
                } else {
                    ws.secondaryTabId
                }
            )
        }
    }

    private fun createRemoteEmulator(
        tab: ManagedTerminalTab,
        client: TerminalSessionClient = buildSessionClient(tab)
    ): TerminalEmulator {
        val output = object : TerminalOutput() {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                val slice = data.copyOfRange(offset, offset + count)
                scope.launch { tab.writeBytes(slice) }
            }
            override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
            override fun onCopyTextToClipboard(text: String?) = Unit
            override fun onPasteTextFromClipboard() = Unit
            override fun onBell() = Unit
            override fun onColorsChanged() { tab.bumpRevision() }
        }
        return TerminalEmulator(output, 80, 24, 2000, client)
    }

    private fun feedText(tab: ManagedTerminalTab, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        feedBytes(tab, bytes, bytes.size, text)
    }

    private fun feedBytes(tab: ManagedTerminalTab, bytes: ByteArray, count: Int, text: String) {
        tab.remoteEmulator?.let { emu ->
            synchronized(emu) {
                emu.append(bytes, count)
            }
        }
        tab.appendLog(text)
        tab.bumpRevision()
    }

    private suspend fun persistLog(tab: ManagedTerminalTab) {
        val content = tab.snapshotLog()
        if (content.isBlank()) return
        onSaveSessionLog(
            SessionLogEntity(
                id = tab.sessionLogId,
                hostId = tab.hostId,
                hostLabel = tab.title,
                protocol = tab.protocol,
                startedAt = tab.startedAt,
                endedAt = System.currentTimeMillis(),
                logContent = content
            )
        )
    }

    private fun buildSessionClient(tab: ManagedTerminalTab): TerminalSessionClient =
        object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) { tab.bumpRevision() }
            override fun onTitleChanged(changedSession: TerminalSession) = Unit
            override fun onSessionFinished(finishedSession: TerminalSession) {
                tab.setState(SessionConnectionState.DISCONNECTED)
                scope.launch { persistLog(tab) }
            }
            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
            override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
            override fun onBell(session: TerminalSession) = Unit
            override fun onColorsChanged(session: TerminalSession) { tab.bumpRevision() }
            override fun onTerminalCursorStateChange(state: Boolean) { tab.bumpRevision() }
            override fun getTerminalCursorStyle(): Int = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK
            override fun logError(tag: String?, message: String?) = Unit
            override fun logWarn(tag: String?, message: String?) = Unit
            override fun logInfo(tag: String?, message: String?) = Unit
            override fun logDebug(tag: String?, message: String?) = Unit
            override fun logVerbose(tag: String?, message: String?) = Unit
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
            override fun logStackTrace(tag: String?, e: Exception?) = Unit
        }
}
