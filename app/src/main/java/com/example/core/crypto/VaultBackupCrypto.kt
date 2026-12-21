package com.example.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Self-contained encrypted vault backup (.tvault) serializer/deserializer.
 * Format:
 *   [8 bytes MAGIC "TVAULT01"]
 *   [4 bytes PBKDF2 iterations]
 *   [16 bytes random salt]
 *   [12 bytes random GCM IV]
 *   [remaining bytes: AES-256-GCM ciphertext + 16-byte auth tag]
 */
object VaultBackupCrypto {

    private val MAGIC = "TVAULT01".toByteArray(Charsets.US_ASCII)
    private const val DEFAULT_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun encryptBackup(jsonPayload: String, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 6) { "Backup passphrase must be at least 6 characters" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveKey(passphrase, salt, DEFAULT_ITERATIONS)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(MAGIC)
        val encrypted = cipher.doFinal(jsonPayload.toByteArray(Charsets.UTF_8))

        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { dos ->
            dos.write(MAGIC)
            dos.writeInt(DEFAULT_ITERATIONS)
            dos.write(salt)
            dos.write(iv)
            dos.write(encrypted)
        }
        return out.toByteArray()
    }

    fun decryptBackup(fileBytes: ByteArray, passphrase: CharArray): String {
        val dis = DataInputStream(ByteArrayInputStream(fileBytes))
        val magic = ByteArray(MAGIC.size)
        dis.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "Invalid .tvault file header" }

        val iterations = dis.readInt()
        require(iterations in 10_000..1_000_000) { "Unsupported KDF iteration count" }

        val salt = ByteArray(SALT_BYTES).also { dis.readFully(it) }
        val iv = ByteArray(IV_BYTES).also { dis.readFully(it) }
        val ciphertext = dis.readBytes()
        require(ciphertext.size > 16) { "Corrupted backup payload" }

        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(MAGIC)
        val plain = cipher.doFinal(ciphertext)
        return String(plain, Charsets.UTF_8)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(keyBytes, "AES")
    }
}
