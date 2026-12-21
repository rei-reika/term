package com.example.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

enum class ProtocolType { SSH, TELNET, LOCAL }
enum class ProxyType { NONE, HTTP, SOCKS5 }
enum class KeyAlgorithm { ED25519, RSA, ECDSA }
enum class PortForwardType { LOCAL, REMOTE, DYNAMIC }

@Entity(tableName = "host_groups")
data class HostGroupEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentGroupId: String? = null,
    val defaultIdentityId: String? = null,
    val defaultJumpHostId: String? = null,
    val defaultPort: Int? = null,
    val defaultEnvVars: Map<String, String> = emptyMap(),
    val defaultStartupSnippetId: String? = null,
    val colorHex: String = "#10B981",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "hosts",
    indices = [Index("groupId"), Index("identityId"), Index("sshKeyId")]
)
data class HostEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val label: String,
    val hostname: String,
    val port: Int = 22,
    val protocol: ProtocolType = ProtocolType.SSH,
    val groupId: String? = null,
    val identityId: String? = null,
    val username: String = "",
    val encryptedPassword: String? = null,
    val sshKeyId: String? = null,
    val jumpHostChainIds: List<String> = emptyList(),
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
    val proxyUsername: String = "",
    val encryptedProxyPassword: String? = null,
    val agentForwarding: Boolean = false,
    val envVars: Map<String, String> = emptyMap(),
    val startupSnippetId: String? = null,
    val tags: List<String> = emptyList(),
    val terminalThemeId: String = "dracula",
    val lastConnectedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ssh_keys")
data class SshKeyEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val label: String,
    val algorithm: KeyAlgorithm = KeyAlgorithm.ED25519,
    val publicKeyOpenSsh: String,
    val encryptedPrivateKey: String,
    val encryptedPassphrase: String? = null,
    val encryptedCertificate: String? = null,
    val fingerprintSha256: String,
    val sourceFormat: String = "OpenSSH",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "identities")
data class IdentityEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val label: String,
    val username: String,
    val encryptedPassword: String? = null,
    val sshKeyId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "port_forwarding_rules",
    foreignKeys = [
        ForeignKey(
            entity = HostEntity::class,
            parentColumns = ["id"],
            childColumns = ["hostId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("hostId")]
)
data class PortForwardRuleEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val label: String,
    val type: PortForwardType = PortForwardType.LOCAL,
    val hostId: String,
    val bindAddress: String = "127.0.0.1",
    val localPort: Int = 8080,
    val remoteHost: String = "127.0.0.1",
    val remotePort: Int = 80,
    val autoStart: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "snippet_packages")
data class SnippetPackageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "snippets",
    indices = [Index("packageId")]
)
data class SnippetEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val packageId: String? = null,
    val label: String,
    val script: String,
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "known_hosts",
    indices = [Index(value = ["hostPattern", "port", "keyAlgorithm"], unique = true)]
)
data class KnownHostEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val hostPattern: String,
    val port: Int = 22,
    val keyAlgorithm: String,
    val publicKeyBase64: String,
    val fingerprintSha256: String,
    val firstSeenAt: Long = System.currentTimeMillis(),
    val lastVerifiedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "session_logs",
    indices = [Index("hostId"), Index("startedAt")]
)
data class SessionLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val hostId: String?,
    val hostLabel: String,
    val protocol: ProtocolType,
    val startedAt: Long = System.currentTimeMillis(),
    val endedAt: Long = 0L,
    val logContent: String = "",
    val isBookmarked: Boolean = false,
    val comment: String = ""
)

@Entity(
    tableName = "command_history",
    indices = [Index("hostId"), Index("executedAt")]
)
data class CommandHistoryEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val hostId: String?,
    val command: String,
    val executedAt: Long = System.currentTimeMillis(),
    val usageCount: Int = 1
)

@Entity(tableName = "workspace_templates")
data class WorkspaceTemplateEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val isSplitView: Boolean = false,
    val hostIds: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "vault_meta")
data class VaultMetaEntity(
    @PrimaryKey val key: String,
    val value: String
)
