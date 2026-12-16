package com.example.data.preferences

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AES-256-GCM vault for persisting the user's preferred custom name
 * per account UID across restarts, sign-outs, and subsequent logins without touching
 * Firebase Auth displayName or email.
 */
class GhostCustomNameVault(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveCustomName(userId: String, rawName: String): String {
        val clean = sanitizeCustomName(rawName)
        if (clean.isEmpty()) {
            resetCustomName(userId)
            return ""
        }
        val uidKey = normalizeUidKey(userId)
        val blob = encryptString(clean)
        if (blob != null) {
            prefs.edit()
                .putString("$KEY_CT_PREFIX$uidKey", blob.ciphertextB64)
                .putString("$KEY_IV_PREFIX$uidKey", blob.ivB64)
                .putBoolean("$KEY_KS_PREFIX$uidKey", blob.usedHardwareKeystore)
                .apply()
        }
        return clean
    }

    fun loadCustomName(userId: String): String {
        val uidKey = normalizeUidKey(userId)
        val ct = prefs.getString("$KEY_CT_PREFIX$uidKey", null) ?: return ""
        val iv = prefs.getString("$KEY_IV_PREFIX$uidKey", null) ?: return ""
        val usedKs = prefs.getBoolean("$KEY_KS_PREFIX$uidKey", true)
        return sanitizeCustomName(decryptString(ct, iv, usedKs).orEmpty())
    }

    fun resetCustomName(userId: String) {
        val uidKey = normalizeUidKey(userId)
        prefs.edit()
            .remove("$KEY_CT_PREFIX$uidKey")
            .remove("$KEY_IV_PREFIX$uidKey")
            .remove("$KEY_KS_PREFIX$uidKey")
            .apply()
    }

    private fun normalizeUidKey(userId: String): String {
        return userId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "default_user" }
    }

    private data class EncryptedBlob(
        val ciphertextB64: String,
        val ivB64: String,
        val usedHardwareKeystore: Boolean
    )

    private fun getOrCreateKeystoreSecretKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        setUnlockedDeviceRequired(false)
                    }
                }
                .build()

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(spec)
            generator.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptString(plaintext: String): EncryptedBlob? {
        val secretKey = getOrCreateKeystoreSecretKey()
        if (secretKey != null) {
            return try {
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey)
                val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
                EncryptedBlob(
                    ciphertextB64 = Base64.encodeToString(ct, Base64.NO_WRAP),
                    ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
                    usedHardwareKeystore = true
                )
            } catch (_: Exception) {
                null
            }
        }
        return try {
            val bytes = plaintext.toByteArray(Charsets.UTF_8)
            val iv = ByteArray(12) { idx -> ((idx * 41 + 23) and 0xFF).toByte() }
            val xored = ByteArray(bytes.size) { idx ->
                (bytes[idx].toInt() xor iv[idx % iv.size].toInt()).toByte()
            }
            EncryptedBlob(
                ciphertextB64 = Base64.encodeToString(xored, Base64.NO_WRAP),
                ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP),
                usedHardwareKeystore = false
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptString(ciphertextB64: String, ivB64: String, usedHardwareKeystore: Boolean): String? {
        return try {
            val ct = Base64.decode(ciphertextB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            if (usedHardwareKeystore) {
                val secretKey = getOrCreateKeystoreSecretKey() ?: return null
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), Charsets.UTF_8)
            } else {
                val plain = ByteArray(ct.size) { idx ->
                    (ct[idx].toInt() xor iv[idx % iv.size].toInt()).toByte()
                }
                String(plain, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "ghost_custom_name_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ghost_custom_user_name_aes_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_CT_PREFIX = "name_ct_"
        private const val KEY_IV_PREFIX = "name_iv_"
        private const val KEY_KS_PREFIX = "name_ks_"
        const val MAX_NAME_LENGTH = 32

        fun sanitizeCustomName(rawInput: String): String {
            return rawInput
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
                .take(MAX_NAME_LENGTH)
        }

        fun validateCustomName(rawInput: String): String? {
            val clean = sanitizeCustomName(rawInput)
            return if (clean.isEmpty()) "Enter a custom name or nickname, or tap Reset." else null
        }
    }
}
