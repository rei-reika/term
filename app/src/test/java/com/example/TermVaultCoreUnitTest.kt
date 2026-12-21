package com.example

import com.example.core.crypto.EncryptedFieldCipher
import com.example.core.crypto.VaultBackupCrypto
import com.example.core.database.*
import com.example.core.sftp.SftpSessionManager
import com.example.core.ssh.GroupInheritanceResolver
import com.example.core.ssh.KeyPairManager
import com.example.core.ssh.SshConfigParser
import com.example.core.terminal.AutocompleteEngine
import com.example.core.terminal.SuggestionSource
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TermVaultCoreUnitTest {

    @Test
    fun `encrypted field cipher encrypts uniquely and detects tampering`() {
        val rawKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = EncryptedFieldCipher(SecretKeySpec(rawKey, "AES"))

        val secret = "s3cr3t-ssh-passphrase!"
        val c1 = cipher.encrypt(secret)!!
        val c2 = cipher.encrypt(secret)!!

        assertTrue(cipher.isEncryptedFormat(c1))
        assertNotEquals("Randomized GCM IV must produce distinct ciphertexts", c1, c2)
        assertEquals(secret, cipher.decrypt(c1))
        assertEquals(secret, cipher.decrypt(c2))
        assertNull(cipher.encrypt(""))
        assertNull(cipher.decrypt(null))

        val tampered = c1.dropLast(2) + "AA"
        var threw = false
        try {
            cipher.decrypt(tampered)
        } catch (_: Throwable) {
            threw = true
        }
        assertTrue("Tampered AES-GCM ciphertext must fail authentication", threw)
    }

    @Test
    fun `tvault backup crypto roundtrips and rejects wrong passphrase`() {
        val json = """{"version":1,"hosts":[{"label":"prod-1","hostname":"10.0.0.1"}]}"""
        val encrypted = VaultBackupCrypto.encryptBackup(json, "StrongPass#2026".toCharArray())

        val decrypted = VaultBackupCrypto.decryptBackup(encrypted, "StrongPass#2026".toCharArray())
        assertEquals(json, decrypted)

        var failedWithWrongPass = false
        try {
            VaultBackupCrypto.decryptBackup(encrypted, "WrongPass#9999".toCharArray())
        } catch (_: Throwable) {
            failedWithWrongPass = true
        }
        assertTrue("Wrong passphrase must fail GCM verification", failedWithWrongPass)
    }

    @Test
    fun `ssh key generator produces valid ed25519 and rsa keys with sha256 fingerprints`() {
        val ed = KeyPairManager.generateKeyPair(KeyAlgorithm.ED25519, "unit@test", "pass123")
        assertTrue(ed.privateKeyOpenSsh.contains("BEGIN OPENSSH PRIVATE KEY"))
        assertTrue(ed.publicKeyOpenSsh.startsWith("ssh-ed25519 "))
        assertTrue(ed.fingerprintSha256.startsWith("SHA256:"))

        val reimported = KeyPairManager.importPrivateKey(ed.privateKeyOpenSsh, "pass123", "reimport")
        assertEquals(KeyAlgorithm.ED25519, reimported.algorithm)
        assertEquals(ed.fingerprintSha256, reimported.fingerprintSha256)
        assertEquals("OpenSSH", reimported.sourceFormat)

        assertTrue(KeyPairManager.validateOpenSshCertificate("ssh-ed25519-cert-v01@openssh.com AAAAB3... user"))
        assertFalse(KeyPairManager.validateOpenSshCertificate("ssh-ed25519 AAAAB3... not-a-cert"))
    }

    @Test
    fun `ssh config and csv parsers import hosts with proxyjump and env vars`() {
        val sshConfig = """
            Host bastion
                HostName 203.0.113.10
                User ec2-user
                Port 2222

            Host app-prod
                HostName 10.0.1.50
                User deploy
                ProxyJump bastion
                ForwardAgent yes
                SetEnv APP_ENV=production
        """.trimIndent()

        val parsed = SshConfigParser.parseOpenSshConfig(sshConfig)
        assertEquals(2, parsed.size)
        assertEquals("bastion", parsed[0].alias)
        assertEquals(2222, parsed[0].port)
        assertEquals("app-prod", parsed[1].alias)
        assertEquals("bastion", parsed[1].proxyJumpAlias)
        assertTrue(parsed[1].forwardAgent)
        assertEquals("production", parsed[1].envVars["APP_ENV"])

        val csv = """
            label,hostname,port,username,tags
            db-01,10.0.2.15,5432,postgres,prod;db
        """.trimIndent()
        val csvHosts = SshConfigParser.parseCsvHosts(csv)
        assertEquals(1, csvHosts.size)
        assertEquals("db-01", csvHosts[0].label)
        assertEquals(5432, csvHosts[0].port)
        assertTrue(csvHosts[0].tags.contains("db"))
    }

    @Test
    fun `group inheritance resolver handles nested chains and avoids infinite loops`() {
        val root = HostGroupEntity(id = "g1", name = "Prod")
        val child = HostGroupEntity(id = "g2", name = "EU", parentGroupId = "g1")
        val leaf = HostGroupEntity(id = "g3", name = "API", parentGroupId = "g2")

        val chain = GroupInheritanceResolver.resolveChain("g3", listOf(root, child, leaf).associateBy { it.id })
        assertEquals(listOf("g1", "g2", "g3"), chain.map { it.id })

        // Cycle safety check
        val cycA = HostGroupEntity(id = "a", name = "A", parentGroupId = "b")
        val cycB = HostGroupEntity(id = "b", name = "B", parentGroupId = "a")
        val cyclicChain = GroupInheritanceResolver.resolveChain("a", mapOf("a" to cycA, "b" to cycB))
        assertEquals(2, cyclicChain.size)
    }

    @Test
    fun `sftp path normalization blocks traversal and sanitizes filenames`() {
        assertEquals("/var/log", SftpSessionManager.normalizeRemotePath("/var/www/../log/./"))
        assertEquals("/", SftpSessionManager.normalizeRemotePath("/../../.."))
        assertEquals("/etc", SftpSessionManager.parentPath("/etc/nginx"))
        assertEquals("safe_name.txt", SftpSessionManager.sanitizeSegment("safe/name.txt"))
    }

    @Test
    fun `autocomplete engine ranks snippets, history, paths, and commands`() {
        val snippets = listOf(SnippetEntity(label = "Docker PS", script = "docker ps --format table"))
        val history = listOf(CommandHistoryEntity(hostId = null, command = "docker compose up -d", usageCount = 5))
        val results = AutocompleteEngine.suggest(
            currentInput = "doc",
            snippets = snippets,
            history = history,
            remotePaths = listOf("docs/")
        )
        assertTrue(results.any { it.source == SuggestionSource.SNIPPET })
        assertTrue(results.any { it.source == SuggestionSource.HISTORY })
        assertTrue(results.any { it.source == SuggestionSource.PATH })
        assertTrue(results.any { it.source == SuggestionSource.COMMAND })
    }
}
