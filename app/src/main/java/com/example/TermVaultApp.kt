package com.example

import android.app.Application
import com.example.core.crypto.BiometricLockManager
import com.example.core.crypto.EncryptedFieldCipher
import com.example.core.crypto.VaultKeyManager
import com.example.core.database.TermVaultDatabase
import com.example.core.sftp.SftpSessionManager
import com.example.core.ssh.HostKeyDecision
import com.example.core.ssh.HostKeyPromptEvent
import com.example.core.ssh.KnownHostVerificationCallback
import com.example.core.ssh.PortForwardManager
import com.example.core.ssh.SshClientEngine
import com.example.core.terminal.TerminalSessionManager
import com.example.data.repository.VaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingHostKeyChallenge(
    val event: HostKeyPromptEvent,
    val deferred: CompletableDeferred<HostKeyDecision>
)

class TermVaultApp : Application() {

    lateinit var keyManager: VaultKeyManager
        private set
    lateinit var fieldCipher: EncryptedFieldCipher
        private set
    lateinit var database: TermVaultDatabase
        private set
    lateinit var vaultRepository: VaultRepository
        private set
    lateinit var biometricLockManager: BiometricLockManager
        private set
    lateinit var sshClientEngine: SshClientEngine
        private set
    lateinit var portForwardManager: PortForwardManager
        private set
    lateinit var sftpSessionManager: SftpSessionManager
        private set
    lateinit var terminalSessionManager: TerminalSessionManager
        private set

    private val _pendingHostKeyChallenge = MutableStateFlow<PendingHostKeyChallenge?>(null)
    val pendingHostKeyChallenge: StateFlow<PendingHostKeyChallenge?> = _pendingHostKeyChallenge.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        // Do NOT replace Android's JCA provider #1 with BouncyCastle, as doing so
        // breaks AndroidKeyStore AES/GCM Cipher initialization at runtime.
        keyManager = VaultKeyManager(this)
        fieldCipher = EncryptedFieldCipher(keyManager.getOrCreateFieldKey())
        database = TermVaultDatabase.createEncrypted(this, keyManager)
        vaultRepository = VaultRepository(this, database, fieldCipher)
        biometricLockManager = BiometricLockManager(this)

        val knownHostCallback = object : KnownHostVerificationCallback {
            override suspend fun findSavedFingerprint(host: String, port: Int, algorithm: String): String? =
                vaultRepository.findKnownHostFingerprint(host, port, algorithm)

            override suspend fun saveHostKey(
                host: String,
                port: Int,
                algorithm: String,
                publicKeyBase64: String,
                fingerprint: String
            ) = vaultRepository.saveKnownHost(host, port, algorithm, publicKeyBase64, fingerprint)

            override suspend fun promptUserDecision(event: HostKeyPromptEvent): HostKeyDecision {
                val deferred = CompletableDeferred<HostKeyDecision>()
                _pendingHostKeyChallenge.value = PendingHostKeyChallenge(event, deferred)
                return try {
                    deferred.await()
                } finally {
                    _pendingHostKeyChallenge.value = null
                }
            }
        }

        sshClientEngine = SshClientEngine(knownHostCallback)
        portForwardManager = PortForwardManager(sshClientEngine)
        sftpSessionManager = SftpSessionManager(sshClientEngine)
        terminalSessionManager = TerminalSessionManager(
            context = this,
            sshEngine = sshClientEngine,
            onSaveSessionLog = { log -> vaultRepository.saveSessionLog(log) },
            onRecordCommand = { hostId, cmd -> vaultRepository.recordCommand(hostId, cmd) }
        )
    }

    fun resolveHostKeyChallenge(decision: HostKeyDecision) {
        _pendingHostKeyChallenge.value?.deferred?.complete(decision)
    }
}
