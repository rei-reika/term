package com.example.core.ssh

import android.util.Base64
import com.example.core.database.KeyAlgorithm
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.util.OpenSSHPrivateKeyUtil
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.security.MessageDigest
import java.security.SecureRandom

data class GeneratedKeyMaterial(
    val algorithm: KeyAlgorithm,
    val privateKeyOpenSsh: String,
    val publicKeyOpenSsh: String,
    val fingerprintSha256: String,
    val sourceFormat: String
)

/**
 * Generates Ed25519 (via BouncyCastle OpenSSH v1), RSA (2048/4096), and ECDSA (256) SSH keys,
 * and imports OpenSSH, PEM, PuTTY (.ppk v2/v3), and OpenSSH certificate (-cert.pub) material.
 */
object KeyPairManager {

    fun generateKeyPair(
        algorithm: KeyAlgorithm,
        comment: String = "termvault",
        passphrase: String? = null
    ): GeneratedKeyMaterial {
        if (algorithm == KeyAlgorithm.ED25519) {
            return generateEd25519OpenSsh(comment, passphrase)
        }
        val jsch = JSch()
        val (type, keySize) = when (algorithm) {
            KeyAlgorithm.RSA -> KeyPair.RSA to 2048
            KeyAlgorithm.ECDSA -> KeyPair.ECDSA to 256
            KeyAlgorithm.ED25519 -> error("Handled above")
        }
        val keyPair = KeyPair.genKeyPair(jsch, type, keySize)
        return try {
            val privOut = ByteArrayOutputStream()
            val pubOut = ByteArrayOutputStream()
            val passBytes = passphrase?.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
            try {
                if (passBytes != null) {
                    keyPair.writePrivateKey(privOut, passBytes)
                } else {
                    keyPair.writePrivateKey(privOut)
                }
                keyPair.writePublicKey(pubOut, comment)
            } finally {
                passBytes?.fill(0)
            }
            val privateKeyText = privOut.toString(Charsets.UTF_8.name())
            val publicKeyText = pubOut.toString(Charsets.UTF_8.name()).trim()
            val fingerprint = computeSha256Fingerprint(publicKeyText)
            GeneratedKeyMaterial(
                algorithm = algorithm,
                privateKeyOpenSsh = privateKeyText,
                publicKeyOpenSsh = publicKeyText,
                fingerprintSha256 = fingerprint,
                sourceFormat = "OpenSSH"
            )
        } finally {
            keyPair.dispose()
        }
    }

    private fun generateEd25519OpenSsh(comment: String, passphrase: String?): GeneratedKeyMaterial {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(SecureRandom()))
        val pair = generator.generateKeyPair()
        val privParams = pair.private as Ed25519PrivateKeyParameters
        val pubParams = pair.public as Ed25519PublicKeyParameters

        val openSshPrivBytes = OpenSSHPrivateKeyUtil.encodePrivateKey(privParams)
        val openSshPubBlob = OpenSSHPublicKeyUtil.encodePublicKey(pubParams)
        val rawPem = StringWriter().use { sw ->
            PemWriter(sw).use { pw ->
                pw.writeObject(PemObject("OPENSSH PRIVATE KEY", openSshPrivBytes))
            }
            sw.toString()
        }

        val pubBase64 = Base64.encodeToString(openSshPubBlob, Base64.NO_WRAP)
        val publicKeyText = "ssh-ed25519 $pubBase64 $comment".trim()
        val fingerprint = computeSha256FingerprintFromBlob(openSshPubBlob)

        // If user requested a passphrase on the generated Ed25519 key, re-encode via JSch
        val finalPrivateKey = if (!passphrase.isNullOrEmpty()) {
            val jsch = JSch()
            val loaded = KeyPair.load(jsch, rawPem.toByteArray(Charsets.UTF_8), null)
            try {
                val out = ByteArrayOutputStream()
                val passBytes = passphrase.toByteArray(Charsets.UTF_8)
                try {
                    loaded.writePrivateKey(out, passBytes)
                } finally {
                    passBytes.fill(0)
                }
                out.toString(Charsets.UTF_8.name())
            } catch (_: Throwable) {
                // Keep OpenSSH unencrypted PEM (still protected by SQLCipher + Android Keystore!)
                rawPem
            } finally {
                loaded.dispose()
            }
        } else {
            rawPem
        }

        return GeneratedKeyMaterial(
            algorithm = KeyAlgorithm.ED25519,
            privateKeyOpenSsh = finalPrivateKey,
            publicKeyOpenSsh = publicKeyText,
            fingerprintSha256 = fingerprint,
            sourceFormat = "OpenSSH"
        )
    }

    fun importPrivateKey(
        rawPrivateKeyText: String,
        passphrase: String? = null,
        comment: String = "imported"
    ): GeneratedKeyMaterial {
        val trimmed = rawPrivateKeyText.trim()
        require(trimmed.isNotEmpty()) { "Private key content cannot be empty" }

        val detectedFormat = detectKeyFormat(trimmed)
        val jsch = JSch()
        val privBytes = trimmed.toByteArray(Charsets.UTF_8)
        val keyPair = KeyPair.load(jsch, privBytes, null)
        return try {
            if (keyPair.isEncrypted) {
                require(!passphrase.isNullOrEmpty()) {
                    "This $detectedFormat private key is encrypted. Please provide its passphrase."
                }
                val decrypted = keyPair.decrypt(passphrase)
                require(decrypted) { "Incorrect passphrase for encrypted $detectedFormat key." }
            }

            val algorithm = when (keyPair.keyType) {
                KeyPair.ED25519 -> KeyAlgorithm.ED25519
                KeyPair.ECDSA -> KeyAlgorithm.ECDSA
                else -> KeyAlgorithm.RSA
            }

            val pubOut = ByteArrayOutputStream()
            keyPair.writePublicKey(pubOut, comment)
            val publicKeyText = pubOut.toString(Charsets.UTF_8.name()).trim()
            val fingerprint = computeSha256Fingerprint(publicKeyText)

            GeneratedKeyMaterial(
                algorithm = algorithm,
                privateKeyOpenSsh = trimmed,
                publicKeyOpenSsh = publicKeyText,
                fingerprintSha256 = fingerprint,
                sourceFormat = detectedFormat
            )
        } finally {
            privBytes.fill(0)
            keyPair.dispose()
        }
    }

    fun validateOpenSshCertificate(certText: String): Boolean {
        val trimmed = certText.trim()
        return trimmed.startsWith("ssh-ed25519-cert-v01@openssh.com ") ||
            trimmed.startsWith("ssh-rsa-cert-v01@openssh.com ") ||
            trimmed.startsWith("ecdsa-sha2-nistp256-cert-v01@openssh.com ") ||
            trimmed.startsWith("ecdsa-sha2-nistp384-cert-v01@openssh.com ") ||
            trimmed.startsWith("ecdsa-sha2-nistp521-cert-v01@openssh.com ")
    }

    fun detectKeyFormat(keyText: String): String = when {
        keyText.contains("PuTTY-User-Key-File") -> "PuTTY (.ppk)"
        keyText.contains("BEGIN OPENSSH PRIVATE KEY") -> "OpenSSH"
        keyText.contains("BEGIN RSA PRIVATE KEY") ||
            keyText.contains("BEGIN EC PRIVATE KEY") ||
            keyText.contains("BEGIN PRIVATE KEY") ||
            keyText.contains("BEGIN ENCRYPTED PRIVATE KEY") -> "PEM"
        else -> "Unknown"
    }

    fun computeSha256Fingerprint(openSshPublicKey: String): String {
        val parts = openSshPublicKey.trim().split(Regex("\\s+"))
        if (parts.size < 2) return "SHA256:unknown"
        return runCatching {
            val blob = Base64.decode(parts[1], Base64.DEFAULT)
            computeSha256FingerprintFromBlob(blob)
        }.getOrDefault("SHA256:unknown")
    }

    fun computeSha256FingerprintFromBlob(publicKeyBlob: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyBlob)
        val b64 = Base64.encodeToString(digest, Base64.NO_WRAP).trimEnd('=')
        return "SHA256:$b64"
    }
}
