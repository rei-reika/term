package com.example.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.crypto.EncryptedFieldCipher
import com.example.core.crypto.VaultBackupCrypto
import com.example.core.database.*
import com.example.core.ssh.DecryptedKeyCredential
import com.example.core.ssh.GroupInheritanceResolver
import com.example.core.ssh.KeyPairManager
import com.example.core.ssh.ResolvedHostConfig
import com.example.core.ssh.SshConfigParser
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.settingsDataStore by preferencesDataStore(name = "termvault_settings")

data class AppSettings(
    val darkMode: Boolean = true,
    val terminalThemeId: String = "termvault",
    val terminalFontSizeSp: Int = 13,
    val autocompleteEnabled: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val autoLockTimeoutSec: Int = 60,
    val preventScreenshots: Boolean = false
)

data class VaultBackupSnapshot(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val groups: List<HostGroupEntity> = emptyList(),
    val hosts: List<HostBackupRecord> = emptyList(),
    val keys: List<SshKeyBackupRecord> = emptyList(),
    val identities: List<IdentityBackupRecord> = emptyList(),
    val portForwardRules: List<PortForwardRuleEntity> = emptyList(),
    val snippetPackages: List<SnippetPackageEntity> = emptyList(),
    val snippets: List<SnippetEntity> = emptyList(),
    val knownHosts: List<KnownHostEntity> = emptyList()
)

data class HostBackupRecord(
    val entity: HostEntity,
    val plainPassword: String?,
    val plainProxyPassword: String?
)

data class SshKeyBackupRecord(
    val entity: SshKeyEntity,
    val plainPrivateKey: String,
    val plainPassphrase: String?,
    val plainCertificate: String?
)

data class IdentityBackupRecord(
    val entity: IdentityEntity,
    val plainPassword: String?
)

/**
 * Central repository abstracting SQLCipher Room DAOs, second-layer Android Keystore field
 * encryption, group credential inheritance, encrypted .tvault export/import, and DataStore settings.
 */
class VaultRepository(
    private val context: Context,
    private val db: TermVaultDatabase,
    private val fieldCipher: EncryptedFieldCipher
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val backupAdapter = moshi.adapter(VaultBackupSnapshot::class.java)

    // Reactive Flows
    val groups: Flow<List<HostGroupEntity>> = db.hostGroupDao().observeAll()
    val hosts: Flow<List<HostEntity>> = db.hostDao().observeAll()
    val sshKeys: Flow<List<SshKeyEntity>> = db.sshKeyDao().observeAll()
    val identities: Flow<List<IdentityEntity>> = db.identityDao().observeAll()
    val portForwardRules: Flow<List<PortForwardRuleEntity>> = db.portForwardRuleDao().observeAll()
    val snippetPackages: Flow<List<SnippetPackageEntity>> = db.snippetDao().observePackages()
    val snippets: Flow<List<SnippetEntity>> = db.snippetDao().observeSnippets()
    val knownHosts: Flow<List<KnownHostEntity>> = db.knownHostDao().observeAll()
    val sessionLogs: Flow<List<SessionLogEntity>> = db.sessionLogDao().observeAll()
    val commandHistory: Flow<List<CommandHistoryEntity>> = db.commandHistoryDao().observeRecent()
    val workspaceTemplates: Flow<List<WorkspaceTemplateEntity>> = db.workspaceTemplateDao().observeAll()

    // Settings Flow
    private object Keys {
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val TERMINAL_THEME = stringPreferencesKey("terminal_theme")
        val FONT_SIZE = intPreferencesKey("terminal_font_size")
        val AUTOCOMPLETE = booleanPreferencesKey("autocomplete_enabled")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val AUTO_LOCK_SEC = intPreferencesKey("auto_lock_sec")
        val PREVENT_SCREENSHOTS = booleanPreferencesKey("prevent_screenshots")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            darkMode = prefs[Keys.DARK_MODE] ?: true,
            terminalThemeId = prefs[Keys.TERMINAL_THEME] ?: "termvault",
            terminalFontSizeSp = prefs[Keys.FONT_SIZE] ?: 13,
            autocompleteEnabled = prefs[Keys.AUTOCOMPLETE] ?: true,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            autoLockTimeoutSec = prefs[Keys.AUTO_LOCK_SEC] ?: 60,
            preventScreenshots = prefs[Keys.PREVENT_SCREENSHOTS] ?: false
        )
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = AppSettings(
                darkMode = prefs[Keys.DARK_MODE] ?: true,
                terminalThemeId = prefs[Keys.TERMINAL_THEME] ?: "termvault",
                terminalFontSizeSp = prefs[Keys.FONT_SIZE] ?: 13,
                autocompleteEnabled = prefs[Keys.AUTOCOMPLETE] ?: true,
                biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
                autoLockTimeoutSec = prefs[Keys.AUTO_LOCK_SEC] ?: 60,
                preventScreenshots = prefs[Keys.PREVENT_SCREENSHOTS] ?: false
            )
            val next = transform(current)
            prefs[Keys.DARK_MODE] = next.darkMode
            prefs[Keys.TERMINAL_THEME] = next.terminalThemeId
            prefs[Keys.FONT_SIZE] = next.terminalFontSizeSp.coerceIn(10, 24)
            prefs[Keys.AUTOCOMPLETE] = next.autocompleteEnabled
            prefs[Keys.BIOMETRIC_LOCK] = next.biometricLockEnabled
            prefs[Keys.AUTO_LOCK_SEC] = next.autoLockTimeoutSec
            prefs[Keys.PREVENT_SCREENSHOTS] = next.preventScreenshots
        }
    }

    // --- Host Groups ---
    suspend fun saveGroup(group: HostGroupEntity) = db.hostGroupDao().upsert(group)
    suspend fun deleteGroup(id: String) = db.hostGroupDao().deleteById(id)

    // --- Hosts (encrypts password & proxy password before DB write) ---
    suspend fun saveHost(
        host: HostEntity,
        plainPassword: String?,
        keepExistingPassword: Boolean = false,
        plainProxyPassword: String? = null,
        keepExistingProxyPassword: Boolean = false
    ) {
        val existing = db.hostDao().getById(host.id)
        val encPass = when {
            !plainPassword.isNullOrEmpty() -> fieldCipher.encrypt(plainPassword)
            keepExistingPassword -> existing?.encryptedPassword
            else -> null
        }
        val encProxy = when {
            !plainProxyPassword.isNullOrEmpty() -> fieldCipher.encrypt(plainProxyPassword)
            keepExistingProxyPassword -> existing?.encryptedProxyPassword
            else -> null
        }
        db.hostDao().upsert(
            host.copy(
                encryptedPassword = encPass,
                encryptedProxyPassword = encProxy
            )
        )
    }

    suspend fun deleteHost(id: String) = db.hostDao().deleteById(id)
    suspend fun markHostConnected(id: String) = db.hostDao().markConnected(id)

    // --- SSH Keys ---
    suspend fun generateAndSaveSshKey(
        label: String,
        algorithm: KeyAlgorithm,
        passphrase: String?
    ): SshKeyEntity = withContext(Dispatchers.Default) {
        val generated = KeyPairManager.generateKeyPair(
            algorithm = algorithm,
            comment = label.ifBlank { "termvault" },
            passphrase = passphrase
        )
        val entity = SshKeyEntity(
            label = label.ifBlank { "${algorithm.name} Key" },
            algorithm = generated.algorithm,
            publicKeyOpenSsh = generated.publicKeyOpenSsh,
            encryptedPrivateKey = fieldCipher.encrypt(generated.privateKeyOpenSsh)!!,
            encryptedPassphrase = fieldCipher.encrypt(passphrase),
            fingerprintSha256 = generated.fingerprintSha256,
            sourceFormat = generated.sourceFormat
        )
        db.sshKeyDao().upsert(entity)
        entity
    }

    suspend fun importAndSaveSshKey(
        label: String,
        rawPrivateKey: String,
        passphrase: String?,
        certificateText: String? = null
    ): SshKeyEntity = withContext(Dispatchers.Default) {
        val imported = KeyPairManager.importPrivateKey(rawPrivateKey, passphrase, label.ifBlank { "imported" })
        val cleanCert = certificateText?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanCert != null) {
            require(KeyPairManager.validateOpenSshCertificate(cleanCert)) {
                "Invalid OpenSSH certificate header (expected ssh-*-cert-v01@openssh.com)"
            }
        }
        val entity = SshKeyEntity(
            label = label.ifBlank { "Imported ${imported.algorithm.name}" },
            algorithm = imported.algorithm,
            publicKeyOpenSsh = imported.publicKeyOpenSsh,
            encryptedPrivateKey = fieldCipher.encrypt(imported.privateKeyOpenSsh)!!,
            encryptedPassphrase = fieldCipher.encrypt(passphrase),
            encryptedCertificate = fieldCipher.encrypt(cleanCert),
            fingerprintSha256 = imported.fingerprintSha256,
            sourceFormat = imported.sourceFormat
        )
        db.sshKeyDao().upsert(entity)
        entity
    }

    suspend fun attachCertificateToKey(keyId: String, certText: String) {
        val trimmed = certText.trim()
        require(KeyPairManager.validateOpenSshCertificate(trimmed)) {
            "Invalid OpenSSH certificate format"
        }
        val existing = db.sshKeyDao().getById(keyId) ?: error("SSH key not found")
        db.sshKeyDao().upsert(existing.copy(encryptedCertificate = fieldCipher.encrypt(trimmed)))
    }

    suspend fun deleteSshKey(id: String) = db.sshKeyDao().deleteById(id)

    // --- Identities ---
    suspend fun saveIdentity(
        identity: IdentityEntity,
        plainPassword: String?,
        keepExistingPassword: Boolean = false
    ) {
        val existing = db.identityDao().getById(identity.id)
        val encPass = when {
            !plainPassword.isNullOrEmpty() -> fieldCipher.encrypt(plainPassword)
            keepExistingPassword -> existing?.encryptedPassword
            else -> null
        }
        db.identityDao().upsert(identity.copy(encryptedPassword = encPass))
    }

    suspend fun deleteIdentity(id: String) = db.identityDao().deleteById(id)

    // --- Resolve full Host configuration (Group inheritance + Identity + Keychain + Jump Chain) ---
    suspend fun resolveHostConfig(hostId: String, visited: MutableSet<String> = mutableSetOf()): ResolvedHostConfig {
        require(visited.add(hostId)) { "Circular ProxyJump / Host Chain detected" }
        val host = db.hostDao().getById(hostId) ?: error("Host not found")
        val allGroups = db.hostGroupDao().getAll().associateBy { it.id }
        val groupChain = GroupInheritanceResolver.resolveChain(host.groupId, allGroups)

        val inheritedIdentityId = host.identityId
            ?: groupChain.lastOrNull { it.defaultIdentityId != null }?.defaultIdentityId
        val identity = inheritedIdentityId?.let { db.identityDao().getById(it) }

        val effectiveUsername = host.username.ifBlank { identity?.username.orEmpty() }
        val effectivePassword = fieldCipher.decrypt(host.encryptedPassword)
            ?: fieldCipher.decrypt(identity?.encryptedPassword)
        val effectiveKeyId = host.sshKeyId ?: identity?.sshKeyId
        val effectiveKey = effectiveKeyId?.let { id ->
            db.sshKeyDao().getById(id)?.let { entity ->
                DecryptedKeyCredential(
                    id = entity.id,
                    label = entity.label,
                    privateKey = fieldCipher.decrypt(entity.encryptedPrivateKey) ?: "",
                    passphrase = fieldCipher.decrypt(entity.encryptedPassphrase),
                    certificate = fieldCipher.decrypt(entity.encryptedCertificate)
                )
            }
        }

        val effectivePort = if (host.port != 22) {
            host.port
        } else {
            groupChain.lastOrNull { it.defaultPort != null }?.defaultPort ?: host.port
        }

        val mergedEnv = linkedMapOf<String, String>()
        groupChain.forEach { mergedEnv.putAll(it.defaultEnvVars) }
        mergedEnv.putAll(host.envVars)

        val startupId = host.startupSnippetId
            ?: groupChain.lastOrNull { it.defaultStartupSnippetId != null }?.defaultStartupSnippetId
        val startupScript = startupId?.let { db.snippetDao().getSnippetById(it)?.script }

        val effectiveJumpIds = host.jumpHostChainIds.ifEmpty {
            listOfNotNull(groupChain.lastOrNull { it.defaultJumpHostId != null }?.defaultJumpHostId)
        }
        val jumpConfigs = effectiveJumpIds.map { hopId ->
            resolveHostConfig(hopId, visited.toMutableSet())
        }

        return ResolvedHostConfig(
            host = host,
            effectiveUsername = effectiveUsername,
            effectivePassword = effectivePassword,
            effectiveKey = effectiveKey,
            effectivePort = effectivePort,
            effectiveEnvVars = mergedEnv,
            effectiveStartupSnippet = startupScript,
            jumpChain = jumpConfigs,
            proxyPassword = fieldCipher.decrypt(host.encryptedProxyPassword)
        )
    }

    // --- Import OpenSSH Config & CSV ---
    suspend fun importFromOpenSshConfig(configText: String): Int {
        val parsed = SshConfigParser.parseOpenSshConfig(configText)
        val aliasToId = mutableMapOf<String, String>()
        val created = parsed.map { item ->
            val entity = HostEntity(
                label = item.alias,
                hostname = item.hostName,
                port = item.port,
                protocol = ProtocolType.SSH,
                username = item.user,
                agentForwarding = item.forwardAgent,
                envVars = item.envVars,
                tags = item.tags
            )
            aliasToId[item.alias] = entity.id
            entity to item.proxyJumpAlias
        }
        created.forEach { (entity, jumpAlias) ->
            val jumpIds = jumpAlias?.split(',')
                ?.mapNotNull { aliasToId[it.trim()] }
                .orEmpty()
            db.hostDao().upsert(entity.copy(jumpHostChainIds = jumpIds))
        }
        return created.size
    }

    suspend fun importFromCsv(csvText: String): Int {
        val parsed = SshConfigParser.parseCsvHosts(csvText)
        parsed.forEach { db.hostDao().upsert(it) }
        return parsed.size
    }

    // --- Port Forwarding ---
    suspend fun savePortForwardRule(rule: PortForwardRuleEntity) = db.portForwardRuleDao().upsert(rule)
    suspend fun deletePortForwardRule(id: String) = db.portForwardRuleDao().deleteById(id)

    // --- Snippets & Packages ---
    suspend fun saveSnippetPackage(pkg: SnippetPackageEntity) = db.snippetDao().upsertPackage(pkg)
    suspend fun deleteSnippetPackage(id: String) = db.snippetDao().deletePackageById(id)
    suspend fun saveSnippet(snippet: SnippetEntity) =
        db.snippetDao().upsertSnippet(snippet.copy(updatedAt = System.currentTimeMillis()))
    suspend fun deleteSnippet(id: String) = db.snippetDao().deleteSnippetById(id)

    // --- Known Hosts ---
    suspend fun findKnownHostFingerprint(host: String, port: Int, algorithm: String): String? =
        db.knownHostDao().findByHostAndPort(host, port)
            .firstOrNull { it.keyAlgorithm == algorithm }
            ?.fingerprintSha256

    suspend fun saveKnownHost(
        host: String,
        port: Int,
        algorithm: String,
        publicKeyBase64: String,
        fingerprint: String
    ) {
        val existing = db.knownHostDao().findByHostAndPort(host, port)
            .firstOrNull { it.keyAlgorithm == algorithm }
        val entry = KnownHostEntity(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            hostPattern = host,
            port = port,
            keyAlgorithm = algorithm,
            publicKeyBase64 = publicKeyBase64,
            fingerprintSha256 = fingerprint,
            firstSeenAt = existing?.firstSeenAt ?: System.currentTimeMillis(),
            lastVerifiedAt = System.currentTimeMillis()
        )
        db.knownHostDao().upsert(entry)
    }

    suspend fun deleteKnownHost(id: String) = db.knownHostDao().deleteById(id)

    // --- Session Logs (keeps latest unbookmarked log per host + all bookmarked logs) ---
    suspend fun saveSessionLog(log: SessionLogEntity) {
        if (log.hostId != null && !log.isBookmarked) {
            val previous = db.sessionLogDao().findUnbookmarkedForHost(log.hostId)
            previous.filter { it.id != log.id }.forEach { old ->
                db.sessionLogDao().deleteById(old.id)
            }
        }
        db.sessionLogDao().upsert(log)
    }

    suspend fun updateLogBookmark(id: String, bookmarked: Boolean, comment: String) =
        db.sessionLogDao().updateBookmark(id, bookmarked, comment)

    suspend fun deleteSessionLog(id: String) = db.sessionLogDao().deleteById(id)

    // --- Command History ---
    suspend fun recordCommand(hostId: String?, command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val existing = db.commandHistoryDao().findExisting(trimmed, hostId)
        val entry = if (existing != null) {
            existing.copy(executedAt = System.currentTimeMillis(), usageCount = existing.usageCount + 1)
        } else {
            CommandHistoryEntity(hostId = hostId, command = trimmed)
        }
        db.commandHistoryDao().upsert(entry)
    }

    suspend fun clearCommandHistory() = db.commandHistoryDao().clearAll()

    // --- Workspace Templates ---
    suspend fun saveWorkspaceTemplate(template: WorkspaceTemplateEntity) =
        db.workspaceTemplateDao().upsert(template)

    suspend fun deleteWorkspaceTemplate(id: String) =
        db.workspaceTemplateDao().deleteById(id)

    // --- Encrypted Local Vault Export / Import (.tvault) ---
    suspend fun exportEncryptedVault(passphrase: CharArray): ByteArray = withContext(Dispatchers.Default) {
        val snapshot = VaultBackupSnapshot(
            groups = db.hostGroupDao().getAll(),
            hosts = db.hostDao().getAll().map { h ->
                HostBackupRecord(
                    entity = h.copy(encryptedPassword = null, encryptedProxyPassword = null),
                    plainPassword = fieldCipher.decrypt(h.encryptedPassword),
                    plainProxyPassword = fieldCipher.decrypt(h.encryptedProxyPassword)
                )
            },
            keys = db.sshKeyDao().getAll().map { k ->
                SshKeyBackupRecord(
                    entity = k.copy(
                        encryptedPrivateKey = "",
                        encryptedPassphrase = null,
                        encryptedCertificate = null
                    ),
                    plainPrivateKey = fieldCipher.decrypt(k.encryptedPrivateKey) ?: "",
                    plainPassphrase = fieldCipher.decrypt(k.encryptedPassphrase),
                    plainCertificate = fieldCipher.decrypt(k.encryptedCertificate)
                )
            },
            identities = db.identityDao().getAll().map { i ->
                IdentityBackupRecord(
                    entity = i.copy(encryptedPassword = null),
                    plainPassword = fieldCipher.decrypt(i.encryptedPassword)
                )
            },
            portForwardRules = db.portForwardRuleDao().getAll(),
            snippetPackages = db.snippetDao().getAllPackages(),
            snippets = db.snippetDao().getAllSnippets(),
            knownHosts = db.knownHostDao().getAll()
        )
        val json = backupAdapter.toJson(snapshot)
        VaultBackupCrypto.encryptBackup(json, passphrase)
    }

    suspend fun importEncryptedVault(fileBytes: ByteArray, passphrase: CharArray): Int =
        withContext(Dispatchers.Default) {
            val json = VaultBackupCrypto.decryptBackup(fileBytes, passphrase)
            val snapshot = backupAdapter.fromJson(json) ?: error("Empty or unreadable vault backup")
            var importedCount = 0
            snapshot.groups.forEach { db.hostGroupDao().upsert(it); importedCount++ }
            snapshot.keys.forEach { rec ->
                db.sshKeyDao().upsert(
                    rec.entity.copy(
                        encryptedPrivateKey = fieldCipher.encrypt(rec.plainPrivateKey) ?: "",
                        encryptedPassphrase = fieldCipher.encrypt(rec.plainPassphrase),
                        encryptedCertificate = fieldCipher.encrypt(rec.plainCertificate)
                    )
                )
                importedCount++
            }
            snapshot.identities.forEach { rec ->
                db.identityDao().upsert(
                    rec.entity.copy(encryptedPassword = fieldCipher.encrypt(rec.plainPassword))
                )
                importedCount++
            }
            snapshot.hosts.forEach { rec ->
                db.hostDao().upsert(
                    rec.entity.copy(
                        encryptedPassword = fieldCipher.encrypt(rec.plainPassword),
                        encryptedProxyPassword = fieldCipher.encrypt(rec.plainProxyPassword)
                    )
                )
                importedCount++
            }
            snapshot.portForwardRules.forEach { db.portForwardRuleDao().upsert(it); importedCount++ }
            snapshot.snippetPackages.forEach { db.snippetDao().upsertPackage(it); importedCount++ }
            snapshot.snippets.forEach { db.snippetDao().upsertSnippet(it); importedCount++ }
            snapshot.knownHosts.forEach { db.knownHostDao().upsert(it); importedCount++ }
            importedCount
        }
}
