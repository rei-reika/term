package com.example.core.crypto

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Second-layer AES-256-GCM cipher for individual secret columns (passwords, SSH private keys,
 * passphrases, certificates, proxy secrets) inside the already SQLCipher-encrypted database.
 */
class EncryptedFieldCipher(private val secretKey: SecretKey) {

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFIX = "enc:v1:"
        private const val IV_LENGTH = 12
        private const val TAG_LENGTH_BITS = 128
    }

    private val secureRandom = SecureRandom()

    fun encrypt(plaintext: String?): String? {
        if (plaintext.isNullOrEmpty()) return null
        val iv = ByteArray(IV_LENGTH)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        require(stored.startsWith(PREFIX)) { "Unexpected unencrypted secret format" }
        val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
        require(raw.size > IV_LENGTH) { "Invalid ciphertext payload" }
        val iv = raw.copyOfRange(0, IV_LENGTH)
        val ciphertext = raw.copyOfRange(IV_LENGTH, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, Charsets.UTF_8)
    }

    fun isEncryptedFormat(value: String?): Boolean = value != null && value.startsWith(PREFIX)
}
