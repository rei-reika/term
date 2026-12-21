package com.example.core.sftp

import com.example.core.ssh.ConnectedSshBundle
import com.example.core.ssh.ResolvedHostConfig
import com.example.core.ssh.SshClientEngine
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpProgressMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.Vector
import java.util.concurrent.atomic.AtomicBoolean

data class RemoteFileEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val permissionsString: String,
    val modifiedEpochSec: Long
)

enum class TransferDirection { UPLOAD, DOWNLOAD }
enum class TransferStatus { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

data class TransferQueueItem(
    val id: String = UUID.randomUUID().toString(),
    val hostLabel: String,
    val fileName: String,
    val remotePath: String,
    val direction: TransferDirection,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val status: TransferStatus = TransferStatus.QUEUED,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (transferredBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * Real SFTP browser & background transfer queue powered by mwiede/jsch ChannelSftp.
 * Supports directory navigation, upload/download via SAF streams, rename/move, recursive delete,
 * mkdir, integrated text file editing, and cancellable transfer progress tracking.
 *
 * Note: Per Termius official documentation verification (Phase 1), GUI chmod is intentionally
 * omitted; users can switch straight to the integrated terminal for permission adjustments.
 */
class SftpSessionManager(
    private val sshEngine: SshClientEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var activeBundle: ConnectedSshBundle? = null
    private var activeChannel: ChannelSftp? = null
    private var connectedHostLabel: String = ""

    private val _transfers = MutableStateFlow<List<TransferQueueItem>>(emptyList())
    val transfers: StateFlow<List<TransferQueueItem>> = _transfers.asStateFlow()

    private val cancellationFlags = mutableMapOf<String, AtomicBoolean>()

    val isConnected: Boolean
        get() = activeChannel?.isConnected == true

    suspend fun connect(config: ResolvedHostConfig): String = withContext(Dispatchers.IO) {
        disconnect()
        val bundle = sshEngine.connectSession(config)
        try {
            val channel = bundle.targetSession.openChannel("sftp") as ChannelSftp
            channel.connect(15_000)
            activeBundle = bundle
            activeChannel = channel
            connectedHostLabel = config.host.label
            channel.pwd()
        } catch (t: Throwable) {
            bundle.disconnectAll()
            throw t
        }
    }

    fun disconnect() {
        runCatching { activeChannel?.disconnect() }
        activeBundle?.disconnectAll()
        activeChannel = null
        activeBundle = null
        connectedHostLabel = ""
    }

    suspend fun listDirectory(path: String): List<RemoteFileEntry> = withContext(Dispatchers.IO) {
        val sftp = requireChannel()
        val normalized = normalizeRemotePath(path)
        @Suppress("UNCHECKED_CAST")
        val raw = sftp.ls(normalized) as Vector<ChannelSftp.LsEntry>
        raw.mapNotNull { entry ->
            if (entry.filename == "." || entry.filename == "..") return@mapNotNull null
            val childPath = if (normalized == "/") "/${entry.filename}" else "$normalized/${entry.filename}"
            RemoteFileEntry(
                name = entry.filename,
                fullPath = childPath,
                isDirectory = entry.attrs.isDir,
                sizeBytes = entry.attrs.size,
                permissionsString = entry.attrs.permissionsString ?: "",
                modifiedEpochSec = entry.attrs.mTime.toLong()
            )
        }.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun mkdir(parentPath: String, folderName: String) = withContext(Dispatchers.IO) {
        val safeName = sanitizeSegment(folderName)
        val target = joinPath(normalizeRemotePath(parentPath), safeName)
        requireChannel().mkdir(target)
    }

    suspend fun renameOrMove(oldPath: String, newPath: String) = withContext(Dispatchers.IO) {
        requireChannel().rename(normalizeRemotePath(oldPath), normalizeRemotePath(newPath))
    }

    suspend fun deleteEntry(entry: RemoteFileEntry) = withContext(Dispatchers.IO) {
        val sftp = requireChannel()
        val target = normalizeRemotePath(entry.fullPath)
        if (entry.isDirectory) {
            deleteRecursive(sftp, target)
        } else {
            sftp.rm(target)
        }
    }

    suspend fun readTextFile(remotePath: String, maxBytes: Int = 2 * 1024 * 1024): String =
        withContext(Dispatchers.IO) {
            val sftp = requireChannel()
            val normalized = normalizeRemotePath(remotePath)
            val attrs = sftp.stat(normalized)
            require(attrs.size <= maxBytes) { "File exceeds 2 MB editor limit (${attrs.size} bytes)" }
            val out = ByteArrayOutputStream()
            sftp.get(normalized, out)
            out.toString(Charsets.UTF_8.name())
        }

    suspend fun writeTextFile(remotePath: String, content: String) = withContext(Dispatchers.IO) {
        val sftp = requireChannel()
        val normalized = normalizeRemotePath(remotePath)
        sftp.put(content.toByteArray(Charsets.UTF_8).inputStream(), normalized, ChannelSftp.OVERWRITE)
    }

    fun enqueueUpload(
        remoteDir: String,
        fileName: String,
        totalBytes: Long,
        streamProvider: () -> InputStream?,
        onCompleted: () -> Unit = {}
    ): String {
        val safeName = sanitizeSegment(fileName)
        val remotePath = joinPath(normalizeRemotePath(remoteDir), safeName)
        val item = TransferQueueItem(
            hostLabel = connectedHostLabel.ifBlank { "SFTP" },
            fileName = safeName,
            remotePath = remotePath,
            direction = TransferDirection.UPLOAD,
            totalBytes = totalBytes,
            status = TransferStatus.QUEUED
        )
        val cancelFlag = AtomicBoolean(false)
        cancellationFlags[item.id] = cancelFlag
        _transfers.update { listOf(item) + it }

        scope.launch {
            updateTransfer(item.id) { it.copy(status = TransferStatus.RUNNING) }
            try {
                val sftp = requireChannel()
                val stream = streamProvider() ?: error("Unable to open selected file stream")
                stream.use { input ->
                    sftp.put(input, remotePath, buildMonitor(item.id, totalBytes, cancelFlag), ChannelSftp.OVERWRITE)
                }
                if (cancelFlag.get()) {
                    updateTransfer(item.id) { it.copy(status = TransferStatus.CANCELLED) }
                } else {
                    updateTransfer(item.id) {
                        it.copy(
                            status = TransferStatus.COMPLETED,
                            transferredBytes = maxOf(it.totalBytes, it.transferredBytes)
                        )
                    }
                    onCompleted()
                }
            } catch (t: Throwable) {
                if (cancelFlag.get()) {
                    updateTransfer(item.id) { it.copy(status = TransferStatus.CANCELLED) }
                } else {
                    updateTransfer(item.id) {
                        it.copy(status = TransferStatus.FAILED, errorMessage = t.message ?: "Upload failed")
                    }
                }
            } finally {
                cancellationFlags.remove(item.id)
            }
        }
        return item.id
    }

    fun enqueueDownload(
        entry: RemoteFileEntry,
        streamProvider: () -> OutputStream?,
        onCompleted: () -> Unit = {}
    ): String {
        val item = TransferQueueItem(
            hostLabel = connectedHostLabel.ifBlank { "SFTP" },
            fileName = entry.name,
            remotePath = entry.fullPath,
            direction = TransferDirection.DOWNLOAD,
            totalBytes = entry.sizeBytes,
            status = TransferStatus.QUEUED
        )
        val cancelFlag = AtomicBoolean(false)
        cancellationFlags[item.id] = cancelFlag
        _transfers.update { listOf(item) + it }

        scope.launch {
            updateTransfer(item.id) { it.copy(status = TransferStatus.RUNNING) }
            try {
                val sftp = requireChannel()
                val stream = streamProvider() ?: error("Unable to open destination file stream")
                stream.use { output ->
                    sftp.get(
                        normalizeRemotePath(entry.fullPath),
                        output,
                        buildMonitor(item.id, entry.sizeBytes, cancelFlag)
                    )
                }
                if (cancelFlag.get()) {
                    updateTransfer(item.id) { it.copy(status = TransferStatus.CANCELLED) }
                } else {
                    updateTransfer(item.id) {
                        it.copy(status = TransferStatus.COMPLETED, transferredBytes = entry.sizeBytes)
                    }
                    onCompleted()
                }
            } catch (t: Throwable) {
                if (cancelFlag.get()) {
                    updateTransfer(item.id) { it.copy(status = TransferStatus.CANCELLED) }
                } else {
                    updateTransfer(item.id) {
                        it.copy(status = TransferStatus.FAILED, errorMessage = t.message ?: "Download failed")
                    }
                }
            } finally {
                cancellationFlags.remove(item.id)
            }
        }
        return item.id
    }

    fun cancelTransfer(id: String) {
        cancellationFlags[id]?.set(true)
        updateTransfer(id) { it.copy(status = TransferStatus.CANCELLED) }
    }

    fun clearFinishedTransfers() {
        _transfers.update { list ->
            list.filter { it.status == TransferStatus.QUEUED || it.status == TransferStatus.RUNNING }
        }
    }

    private fun buildMonitor(
        itemId: String,
        fallbackTotal: Long,
        cancelFlag: AtomicBoolean
    ): SftpProgressMonitor = object : SftpProgressMonitor {
        private var count = 0L
        override fun init(op: Int, src: String?, dest: String?, max: Long) {
            val total = if (max > 0L) max else fallbackTotal
            updateTransfer(itemId) { it.copy(totalBytes = total) }
        }

        override fun count(bytes: Long): Boolean {
            count += bytes
            updateTransfer(itemId) { it.copy(transferredBytes = count) }
            return !cancelFlag.get()
        }

        override fun end() = Unit
    }

    private fun deleteRecursive(sftp: ChannelSftp, dirPath: String) {
        @Suppress("UNCHECKED_CAST")
        val entries = sftp.ls(dirPath) as Vector<ChannelSftp.LsEntry>
        for (entry in entries) {
            if (entry.filename == "." || entry.filename == "..") continue
            val child = joinPath(dirPath, entry.filename)
            if (entry.attrs.isDir) {
                deleteRecursive(sftp, child)
            } else {
                sftp.rm(child)
            }
        }
        sftp.rmdir(dirPath)
    }

    private fun requireChannel(): ChannelSftp =
        activeChannel?.takeIf { it.isConnected } ?: error("SFTP session is not connected")

    private fun updateTransfer(id: String, transform: (TransferQueueItem) -> TransferQueueItem) {
        _transfers.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    companion object {
        fun normalizeRemotePath(raw: String): String {
            val cleaned = raw.trim().replace('\\', '/')
            if (cleaned.isEmpty() || cleaned == "/") return "/"
            val stack = ArrayDeque<String>()
            cleaned.split('/').forEach { segment ->
                when (segment) {
                    "", "." -> Unit
                    ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(segment)
                }
            }
            return "/" + stack.joinToString("/")
        }

        fun parentPath(path: String): String {
            val normalized = normalizeRemotePath(path)
            if (normalized == "/") return "/"
            val idx = normalized.lastIndexOf('/')
            return if (idx <= 0) "/" else normalized.substring(0, idx)
        }

        fun sanitizeSegment(name: String): String {
            val cleaned = name.trim().replace('/', '_').replace('\\', '_')
            require(cleaned.isNotEmpty() && cleaned != "." && cleaned != "..") {
                "Invalid file or folder name"
            }
            return cleaned
        }

        fun joinPath(base: String, child: String): String =
            if (base == "/") "/$child" else "$base/$child"
    }
}
