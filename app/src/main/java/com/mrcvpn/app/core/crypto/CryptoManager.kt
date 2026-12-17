package com.mrcvpn.app.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-GCM encryption with a key held in the Android Keystore.
 *
 * Used for everything sensitive at rest: subscription URLs, credentials and
 * raw share links. Plaintext is only ever present in memory; ciphertext is
 * stored Base64-encoded with the random IV prepended (`v1:` prefix).
 *
 * This class intentionally depends on Android APIs only — pure parsing /
 * builder logic stays unit-testable on the JVM.
 */
class CryptoManager {

    private val key: SecretKey by lazy { getOrCreateKey() }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = iv + ciphertext
        return PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    /** Returns null on any failure (corrupted data / key invalidated). */
    fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrEmpty()) return null
        return try {
            val raw = if (encoded.startsWith(PREFIX)) {
                Base64.decode(encoded.removePrefix(PREFIX), Base64.NO_WRAP)
            } else {
                Base64.decode(encoded, Base64.NO_WRAP)
            }
            if (raw.size <= IV_LENGTH) return null
            val iv = raw.copyOfRange(0, IV_LENGTH)
            val ciphertext = raw.copyOfRange(IV_LENGTH, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, key,
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            // Never leak crypto internals (or the value) through logs.
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "mrc_vpn_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFIX = "v1:"
        private const val IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        /**
         * Password-based encryption used only for portable backup files and
         * independent of the device keystore, so a backup can be restored on
         * another phone. PBKDF2-HmacSHA256, 210k iterations, AES-256-GCM.
         */
        fun encryptWithPassword(plain: ByteArray, password: String): ByteArray {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val body = cipher.iv + cipher.doFinal(plain)
            return HEADER.toByteArray(Charsets.US_ASCII) + salt + body
        }

        fun decryptWithPassword(data: ByteArray, password: String): ByteArray {
            val header = HEADER.toByteArray(Charsets.US_ASCII)
            require(data.size > header.size + 16 + IV_LENGTH) { "Invalid backup file" }
            require(data.copyOfRange(0, header.size).contentEquals(header)) {
                "Not an MRC VPN backup file"
            }
            val offset = header.size
            val salt = data.copyOfRange(offset, offset + 16)
            val rest = data.copyOfRange(offset + 16, data.size)
            val iv = rest.copyOfRange(0, IV_LENGTH)
            val ciphertext = rest.copyOfRange(IV_LENGTH, rest.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, deriveKey(password, salt),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            return cipher.doFinal(ciphertext)
        }

        private fun deriveKey(password: String, salt: ByteArray): SecretKey {
            val factory = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = javax.crypto.spec.PBEKeySpec(
                password.toCharArray(), salt, PBKDF2_ITERATIONS, 256
            )
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        }

        private const val HEADER = "MRCBKP1\n"
        private const val PBKDF2_ITERATIONS = 210_000
    }
}
