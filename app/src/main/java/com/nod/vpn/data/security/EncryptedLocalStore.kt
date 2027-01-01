package com.nod.vpn.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Private AES-256-GCM encryption backed by Android Keystore.
 * Used for cached subscription payloads and local WARP WireGuard private keys.
 * Zero secrets leave the device.
 */
object EncryptedLocalStore {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "nod_local_master_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH_BYTES = 12

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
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

    fun encryptToBytes(plaintext: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return ByteArray(1 + iv.size + ciphertext.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
        }
    }

    fun decryptFromBytes(payload: ByteArray): String? = runCatching {
        if (payload.size <= 1 + IV_LENGTH_BYTES) return null
        val ivLen = payload[0].toInt() and 0xFF
        if (payload.size <= 1 + ivLen) return null
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val ciphertext = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    fun encryptToBase64(plaintext: String): String =
        Base64.getEncoder().encodeToString(encryptToBytes(plaintext))

    fun decryptFromBase64(encoded: String): String? = runCatching {
        decryptFromBytes(Base64.getDecoder().decode(encoded))
    }.getOrNull()

    fun writeEncryptedFile(file: File, plaintext: String) {
        file.parentFile?.mkdirs()
        file.writeBytes(encryptToBytes(plaintext))
    }

    fun readEncryptedFile(file: File): String? {
        if (!file.exists()) return null
        return runCatching { decryptFromBytes(file.readBytes()) }.getOrNull()
    }

    fun clearCacheDir(context: Context) {
        File(context.filesDir, "encrypted_cache").deleteRecursively()
    }
}
