package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface KeyCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherText: String): String?
}

/**
 * Encrypts the single user-provided Gemini API key using an AES-256-GCM key
 * held inside the hardware-backed Android Keystore whenever available.
 */
class AndroidKeystoreCipher(
    private val keyAlias: String = "sada_gemini_api_key_master",
) : KeyCipher {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    override fun decrypt(cipherText: String): String? = runCatching {
        val combined = Base64.decode(cipherText, Base64.NO_WRAP)
        if (combined.size < 14) return@runCatching null
        val ivLength = combined[0].toInt() and 0xFF
        if (combined.size <= 1 + ivLength) return@runCatching null
        val iv = combined.copyOfRange(1, 1 + ivLength)
        val payload = combined.copyOfRange(1 + ivLength, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(payload), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

class SecureKeyStore(
    context: Context,
    private val cipher: KeyCipher = AndroidKeystoreCipher(),
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveApiKey(rawKey: String, valid: Boolean = true) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return
        val encrypted = cipher.encrypt(trimmed)
        prefs.edit()
            .putString(KEY_CIPHER_TEXT, encrypted)
            .putString(KEY_LAST4, trimmed.takeLast(4))
            .putBoolean(KEY_IS_VALID, valid)
            .apply()
    }

    fun getApiKey(): String? {
        val encrypted = prefs.getString(KEY_CIPHER_TEXT, null) ?: return null
        return cipher.decrypt(encrypted)?.takeIf { it.isNotBlank() }
    }

    fun markInvalid() {
        if (prefs.contains(KEY_CIPHER_TEXT)) {
            prefs.edit().putBoolean(KEY_IS_VALID, false).apply()
        }
    }

    fun markValid() {
        if (prefs.contains(KEY_CIPHER_TEXT)) {
            prefs.edit().putBoolean(KEY_IS_VALID, true).apply()
        }
    }

    fun getStatus(): ApiKeyStatus {
        val hasEncrypted = !prefs.getString(KEY_CIPHER_TEXT, null).isNullOrBlank()
        if (!hasEncrypted) return ApiKeyStatus.Missing
        val last4 = prefs.getString(KEY_LAST4, null)
        val masked = maskFromLast4(last4)
        return if (prefs.getBoolean(KEY_IS_VALID, false)) {
            ApiKeyStatus.Valid(masked)
        } else {
            ApiKeyStatus.Invalid(masked)
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "sada_secure_key_store"
        private const val KEY_CIPHER_TEXT = "enc_gemini_key"
        private const val KEY_LAST4 = "gemini_key_last4"
        private const val KEY_IS_VALID = "gemini_key_valid"

        /** Always hides full API key after save; shows only fixed dots + last 4 chars. */
        fun maskKey(rawKey: String): String = maskFromLast4(rawKey.trim().takeLast(4))

        fun maskFromLast4(last4: String?): String {
            val suffix = last4?.takeIf { it.length >= 2 } ?: ""
            return if (suffix.isEmpty()) "••••••••••••" else "••••••••••••$suffix"
        }
    }
}
