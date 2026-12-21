package com.example.core.ssh

import com.example.core.database.HostEntity
import com.example.core.database.HostGroupEntity
import com.example.core.database.ProtocolType
import com.example.core.database.ProxyType
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.ProxyHTTP
import com.jcraft.jsch.ProxySOCKS5
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

data class DecryptedKeyCredential(
    val id: String,
    val label: String,
    val privateKey: String,
    val passphrase: String?,
    val certificate: String?
)

data class ResolvedHostConfig(
    val host: HostEntity,
    val effectiveUsername: String,
    val effectivePassword: String?,
    val effectiveKey: DecryptedKeyCredential?,
    val effectivePort: Int,
    val effectiveEnvVars: Map<String, String>,
    val effectiveStartupSnippet: String?,
    val jumpChain: List<ResolvedHostConfig>,
    val proxyPassword: String?
)

enum class HostKeyDecision { ACCEPT_AND_SAVE, ACCEPT_ONCE, REJECT }

data class HostKeyPromptEvent(
    val host: String,
    val port: Int,
    val algorithm: String,
    val fingerprintSha256: String,
    val publicKeyBase64: String,
    val isMismatchMitmWarning: Boolean,
    val previousFingerprint: String?
)

interface KnownHostVerificationCallback {
    suspend fun findSavedFingerprint(host: String, port: Int, algorithm: String): String?
    suspend fun saveHostKey(host: String, port: Int, algorithm: String, publicKeyBase64: String, fingerprint: String)
    suspend fun promptUserDecision(event: HostKeyPromptEvent): HostKeyDecision
}

class ConnectedSshBundle(
    val targetSession: Session,
    val jumpSessions: List<Session>
) {
    fun disconnectAll() {
        runCatching { if (targetSession.isConnected) targetSession.disconnect() }
        jumpSessions.asReversed().forEach { s ->
            runCatching { if (s.isConnected) s.disconnect() }
        }
    }
}

class ActiveSshShell(
    val bundle: ConnectedSshBundle,
    val channel: ChannelShell,
    val inputStream: InputStream,
    val outputStream: OutputStream
) {
    fun resize(cols: Int, rows: Int) {
        runCatching {
            if (channel.isConnected) {
                channel.setPtySize(cols.coerceAtLeast(20), rows.coerceAtLeast(5), cols * 8, rows * 16)
            }
        }
    }

    fun close() {
        runCatching { if (channel.isConnected) channel.disconnect() }
        bundle.disconnectAll()
    }
}

/**
 * Production SSH connection engine powered by mwiede/jsch.
 * Supports: Password, OpenSSH/PEM/PuTTY keys, OpenSSH certificates, Host Chaining (ProxyJump),
 * HTTP/SOCKS5 proxy, Agent Forwarding, SendEnv, PTY resize, Known Hosts MITM checks, and exec.
 */
class SshClientEngine(
    private val knownHostCallback: KnownHostVerificationCallback
) {

    suspend fun connectSession(
        config: ResolvedHostConfig,
        timeoutMs: Int = 15_000
    ): ConnectedSshBundle = withContext(Dispatchers.IO) {
        val openJumpSessions = mutableListOf<Session>()
        try {
            var connectHost = config.host.hostname
            var connectPort = config.effectivePort

            for (hop in config.jumpChain) {
                val hopSession = openSingleSession(
                    config = hop,
                    overrideHost = if (openJumpSessions.isEmpty()) hop.host.hostname else connectHost,
                    overridePort = if (openJumpSessions.isEmpty()) hop.effectivePort else connectPort,
                    timeoutMs = timeoutMs
                )
                openJumpSessions += hopSession
                // Forward an ephemeral local port through the jump host to the next hop or target
                val nextIndex = openJumpSessions.size
                val nextHost = if (nextIndex < config.jumpChain.size) {
                    config.jumpChain[nextIndex].host.hostname
                } else {
                    config.host.hostname
                }
                val nextPort = if (nextIndex < config.jumpChain.size) {
                    config.jumpChain[nextIndex].effectivePort
                } else {
                    config.effectivePort
                }
                val assignedLocalPort = hopSession.setPortForwardingL(0, nextHost, nextPort)
                connectHost = "127.0.0.1"
                connectPort = assignedLocalPort
            }

            val targetSession = openSingleSession(
                config = config,
                overrideHost = connectHost,
                overridePort = connectPort,
                timeoutMs = timeoutMs
            )
            ConnectedSshBundle(targetSession = targetSession, jumpSessions = openJumpSessions)
        } catch (t: Throwable) {
            openJumpSessions.asReversed().forEach { runCatching { it.disconnect() } }
            throw t
        }
    }

    suspend fun openInteractiveShell(
        config: ResolvedHostConfig,
        cols: Int = 80,
        rows: Int = 24
    ): ActiveSshShell = withContext(Dispatchers.IO) {
        val bundle = connectSession(config)
        try {
            val channel = bundle.targetSession.openChannel("shell") as ChannelShell
            channel.setPty(true)
            channel.setPtyType("xterm-256color")
            channel.setPtySize(cols, rows, cols * 8, rows * 16)
            if (config.host.agentForwarding) {
                channel.setAgentForwarding(true)
            }
            config.effectiveEnvVars.forEach { (k, v) ->
                if (k.isNotBlank()) channel.setEnv(k, v)
            }
            val input = channel.inputStream
            val output = channel.outputStream
            channel.connect(15_000)
            ActiveSshShell(
                bundle = bundle,
                channel = channel,
                inputStream = input,
                outputStream = output
            )
        } catch (t: Throwable) {
            bundle.disconnectAll()
            throw t
        }
    }

    suspend fun executeCommand(
        config: ResolvedHostConfig,
        command: String,
        timeoutMs: Int = 20_000
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val bundle = connectSession(config, timeoutMs)
        try {
            executeOnSession(bundle.targetSession, command, config.effectiveEnvVars, timeoutMs)
        } finally {
            bundle.disconnectAll()
        }
    }

    suspend fun executeOnSession(
        session: Session,
        command: String,
        envVars: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val channel = session.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(command)
            envVars.forEach { (k, v) -> if (k.isNotBlank()) channel.setEnv(k, v) }
            val stdout = ByteArrayOutputStream()
            val stderr = ByteArrayOutputStream()
            channel.outputStream = stdout
            channel.setErrStream(stderr)
            val input = channel.inputStream
            channel.connect(timeoutMs)

            val buffer = ByteArray(4096)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!channel.isClosed && System.currentTimeMillis() < deadline) {
                while (input.available() > 0) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    stdout.write(buffer, 0, read)
                }
                Thread.sleep(40)
            }
            while (input.available() > 0) {
                val read = input.read(buffer)
                if (read <= 0) break
                stdout.write(buffer, 0, read)
            }
            val combined = buildString {
                val outText = stdout.toString(Charsets.UTF_8.name())
                val errText = stderr.toString(Charsets.UTF_8.name())
                append(outText)
                if (errText.isNotBlank()) {
                    if (isNotEmpty() && !endsWith('\n')) append('\n')
                    append(errText)
                }
            }
            channel.exitStatus to combined
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    private fun openSingleSession(
        config: ResolvedHostConfig,
        overrideHost: String,
        overridePort: Int,
        timeoutMs: Int
    ): Session {
        val jsch = JSch()
        val key = config.effectiveKey
        if (key != null) {
            val privBytes = key.privateKey.toByteArray(Charsets.UTF_8)
            val pubOrCertBytes = key.certificate?.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)
            val passBytes = key.passphrase?.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
            try {
                jsch.addIdentity(key.label, privBytes, pubOrCertBytes, passBytes)
            } finally {
                privBytes.fill(0)
                passBytes?.fill(0)
            }
        }

        val logicalHost = config.host.hostname
        val logicalPort = config.effectivePort
        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String?, keyBytes: ByteArray?): Int {
                if (keyBytes == null) return HostKeyRepository.NOT_INCLUDED
                val hk = HostKey(logicalHost, keyBytes)
                val algo = hk.type ?: "unknown"
                val saved = runBlocking {
                    knownHostCallback.findSavedFingerprint(logicalHost, logicalPort, algo)
                }
                val incoming = KeyPairManager.computeSha256FingerprintFromBlob(keyBytes)
                return when {
                    saved == null -> HostKeyRepository.NOT_INCLUDED
                    saved == incoming -> HostKeyRepository.OK
                    else -> HostKeyRepository.CHANGED
                }
            }

            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "TermVaultKnownHosts"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }

        val username = config.effectiveUsername.ifBlank { "root" }
        val session = jsch.getSession(username, overrideHost, overridePort)
        if (!config.effectivePassword.isNullOrEmpty()) {
            session.setPassword(config.effectivePassword)
        }

        // Configure HTTP / SOCKS5 proxy only on the initial outward hop
        if (overrideHost == config.host.hostname) {
            when (config.host.proxyType) {
                ProxyType.HTTP -> if (config.host.proxyHost.isNotBlank()) {
                    val proxy = ProxyHTTP(config.host.proxyHost, config.host.proxyPort)
                    if (config.host.proxyUsername.isNotBlank()) {
                        proxy.setUserPasswd(config.host.proxyUsername, config.proxyPassword.orEmpty())
                    }
                    session.setProxy(proxy)
                }
                ProxyType.SOCKS5 -> if (config.host.proxyHost.isNotBlank()) {
                    val proxy = ProxySOCKS5(config.host.proxyHost, config.host.proxyPort)
                    if (config.host.proxyUsername.isNotBlank()) {
                        proxy.setUserPasswd(config.host.proxyUsername, config.proxyPassword.orEmpty())
                    }
                    session.setProxy(proxy)
                }
                ProxyType.NONE -> Unit
            }
        }

        session.serverAliveInterval = 30_000
        session.serverAliveCountMax = 3

        val props = Properties().apply {
            put("StrictHostKeyChecking", "ask")
            put("PreferredAuthentications", "publickey,keyboard-interactive,password")
        }
        session.setConfig(props)

        session.userInfo = object : UserInfo {
            override fun getPassphrase(): String? = config.effectiveKey?.passphrase
            override fun getPassword(): String? = config.effectivePassword
            override fun promptPassword(message: String?): Boolean = !config.effectivePassword.isNullOrEmpty()
            override fun promptPassphrase(message: String?): Boolean = !config.effectiveKey?.passphrase.isNullOrEmpty()
            override fun showMessage(message: String?) = Unit
            override fun promptYesNo(message: String?): Boolean {
                val hostKey = session.hostKey ?: return false
                val algo = hostKey.type ?: "unknown"
                val keyBase64 = hostKey.key ?: ""
                val fingerprint = KeyPairManager.computeSha256FingerprintFromBlob(
                    android.util.Base64.decode(keyBase64, android.util.Base64.DEFAULT)
                )
                return runBlocking {
                    val prev = knownHostCallback.findSavedFingerprint(logicalHost, logicalPort, algo)
                    val isMismatch = prev != null && prev != fingerprint
                    val decision = knownHostCallback.promptUserDecision(
                        HostKeyPromptEvent(
                            host = logicalHost,
                            port = logicalPort,
                            algorithm = algo,
                            fingerprintSha256 = fingerprint,
                            publicKeyBase64 = keyBase64,
                            isMismatchMitmWarning = isMismatch,
                            previousFingerprint = prev
                        )
                    )
                    when (decision) {
                        HostKeyDecision.ACCEPT_AND_SAVE -> {
                            knownHostCallback.saveHostKey(logicalHost, logicalPort, algo, keyBase64, fingerprint)
                            true
                        }
                        HostKeyDecision.ACCEPT_ONCE -> true
                        HostKeyDecision.REJECT -> false
                    }
                }
            }
        }

        session.connect(timeoutMs)
        return session
    }
}

/**
 * Resolves group inheritance chain (nested groups) for a host.
 */
object GroupInheritanceResolver {
    fun resolveChain(groupId: String?, allGroups: Map<String, HostGroupEntity>): List<HostGroupEntity> {
        val visited = mutableSetOf<String>()
        val chain = mutableListOf<HostGroupEntity>()
        var currentId = groupId
        while (currentId != null && visited.add(currentId)) {
            val group = allGroups[currentId] ?: break
            chain += group
            currentId = group.parentGroupId
        }
        // Return root-most ancestor first so closer groups override parents
        return chain.asReversed()
    }
}
