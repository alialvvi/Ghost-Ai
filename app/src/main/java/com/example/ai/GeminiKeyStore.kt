package com.example.ai

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AiEngineMode(val label: String, val description: String) {
    FIREBASE_AI_LOGIC(
        label = "Firebase AI Logic (App Check)",
        description = "Keyless cloud Gemini via Firebase App Check attestation (no API key needed)"
    ),
    PERSONAL_API_KEY(
        label = "Personal Gemini API Key",
        description = "Direct encrypted Gemini API key stored locally with Android Keystore"
    )
}

enum class ApiConnectionState(val badgeLabel: String) {
    UNCONFIGURED("NOT CONFIGURED"),
    READY_KEYLESS("APP CHECK ACTIVE"),
    CONNECTED("CONNECTED"),
    TESTING("TESTING..."),
    FAILED("CONNECTION ERROR")
}

data class VerifiedGeminiModel(
    val id: String,
    val displayName: String,
    val description: String
)

data class GeminiApiConfigUiState(
    val engineMode: AiEngineMode = AiEngineMode.FIREBASE_AI_LOGIC,
    val hasSavedKey: Boolean = false,
    val maskedKey: String = "",
    val personalModelId: String = "gemini-2.5-flash",
    val connectionState: ApiConnectionState = ApiConnectionState.READY_KEYLESS,
    val statusDetail: String = "Using Firebase AI Logic with App Check attestation.",
    val lastLatencyMs: Long = 0L,
    val lastTestedModel: String = "",
    val lastTestedAtMillis: Long = 0L,
    val modelsVerifiedFromApi: Boolean = false
)

class GeminiKeyStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _verifiedPersonalModels = MutableStateFlow(readVerifiedModelsFromPrefs())
    val verifiedPersonalModels: StateFlow<List<VerifiedGeminiModel>> = _verifiedPersonalModels.asStateFlow()

    private fun defaultPersonalModelsList(): List<VerifiedGeminiModel> =
        PERSONAL_GEMINI_MODELS.map { (id, desc) ->
            VerifiedGeminiModel(id = id, displayName = id, description = desc)
        }

    private fun readVerifiedModelsFromPrefs(): List<VerifiedGeminiModel> {
        val raw = prefs.getString(KEY_VERIFIED_MODELS_CSV, null)?.trim().orEmpty()
        if (raw.isEmpty()) return defaultPersonalModelsList()
        val parsed = raw.split("|")
            .mapNotNull { entry ->
                val parts = entry.split("::", limit = 3)
                val id = parts.getOrNull(0)?.trim().orEmpty()
                if (id.isEmpty()) null
                else VerifiedGeminiModel(
                    id = id,
                    displayName = parts.getOrNull(1)?.trim().orEmpty().ifBlank { id },
                    description = parts.getOrNull(2)?.trim().orEmpty().ifBlank { "Verified via Gemini API /v1beta/models" }
                )
            }
        return parsed.ifEmpty { defaultPersonalModelsList() }
    }

    fun updateVerifiedPersonalModels(models: List<VerifiedGeminiModel>) {
        if (models.isEmpty()) return
        val serialized = models.take(12).joinToString("|") { m ->
            val safeDisplay = m.displayName.replace("|", " ").replace("::", " ")
            val safeDesc = m.description.replace("|", " ").replace("::", " ")
            "${m.id}::$safeDisplay::$safeDesc"
        }
        prefs.edit()
            .putString(KEY_VERIFIED_MODELS_CSV, serialized)
            .putBoolean(KEY_MODELS_FROM_API, true)
            .apply()
        _verifiedPersonalModels.value = models.take(12)
        refresh()
    }

    private val _uiState = MutableStateFlow(readStateFromPrefs())
    val uiState: StateFlow<GeminiApiConfigUiState> = _uiState.asStateFlow()

    private fun readStateFromPrefs(): GeminiApiConfigUiState {
        val rawMode = prefs.getString(KEY_ENGINE_MODE, AiEngineMode.FIREBASE_AI_LOGIC.name)
        val mode = AiEngineMode.entries.firstOrNull { it.name == rawMode } ?: AiEngineMode.FIREBASE_AI_LOGIC
        val masked = prefs.getString(KEY_MASKED_PREVIEW, "").orEmpty()
        val hasKey = prefs.contains(KEY_CIPHERTEXT) && masked.isNotBlank()
        val rawStatus = prefs.getString(KEY_CONN_STATUS, null)
        val parsedStatus = ApiConnectionState.entries.firstOrNull { it.name == rawStatus }
            ?: when {
                mode == AiEngineMode.FIREBASE_AI_LOGIC -> ApiConnectionState.READY_KEYLESS
                hasKey -> ApiConnectionState.CONNECTED
                else -> ApiConnectionState.UNCONFIGURED
            }
        val personalModel = prefs.getString(KEY_PERSONAL_MODEL, "gemini-2.5-flash").orEmpty()
            .ifBlank { "gemini-2.5-flash" }
        val detail = prefs.getString(KEY_CONN_DETAIL, null)
            ?: if (mode == AiEngineMode.FIREBASE_AI_LOGIC) {
                "Firebase AI Logic active (App Check)."
            } else if (hasKey) {
                "Saved Gemini API key ready ($masked). Run Test Connection to verify."
            } else {
                "No Gemini API key configured."
            }

        return GeminiApiConfigUiState(
            engineMode = mode,
            hasSavedKey = hasKey,
            maskedKey = masked,
            personalModelId = personalModel,
            connectionState = parsedStatus,
            statusDetail = detail,
            lastLatencyMs = prefs.getLong(KEY_LAST_LATENCY, 0L),
            lastTestedModel = prefs.getString(KEY_LAST_MODEL, "").orEmpty(),
            lastTestedAtMillis = prefs.getLong(KEY_LAST_TESTED_AT, 0L),
            modelsVerifiedFromApi = prefs.getBoolean(KEY_MODELS_FROM_API, false)
        )
    }

    fun refresh() {
        _uiState.value = readStateFromPrefs()
    }

    fun getActiveEngineMode(): AiEngineMode = _uiState.value.engineMode

    fun hasSavedApiKey(): Boolean = _uiState.value.hasSavedKey

    fun getPersonalModelId(): String = _uiState.value.personalModelId

    fun setEngineMode(mode: AiEngineMode) {
        val hasKey = prefs.contains(KEY_CIPHERTEXT)
        val nextStatus = when {
            mode == AiEngineMode.FIREBASE_AI_LOGIC -> ApiConnectionState.READY_KEYLESS
            hasKey -> ApiConnectionState.CONNECTED
            else -> ApiConnectionState.UNCONFIGURED
        }
        val nextDetail = when {
            mode == AiEngineMode.FIREBASE_AI_LOGIC -> "Switched to Firebase AI Logic (App Check)."
            hasKey -> "Using saved Personal Gemini API key (${prefs.getString(KEY_MASKED_PREVIEW, "")})."
            else -> "Personal API Key mode selected — save a Gemini API key to connect."
        }
        prefs.edit()
            .putString(KEY_ENGINE_MODE, mode.name)
            .putString(KEY_CONN_STATUS, nextStatus.name)
            .putString(KEY_CONN_DETAIL, nextDetail)
            .apply()
        refresh()
    }

    fun setPersonalModelId(modelId: String) {
        val clean = modelId.removePrefix("models/").trim().ifBlank { "gemini-2.5-flash" }
        prefs.edit().putString(KEY_PERSONAL_MODEL, clean).apply()
        refresh()
    }

    fun saveApiKey(rawInput: String, switchToPersonalMode: Boolean = true): Result<String> {
        val validationError = validateKeyFormat(rawInput)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val cleanKey = rawInput.trim()
        val masked = maskApiKey(cleanKey)
        val encrypted = encryptString(cleanKey)
            ?: return Result.failure(IllegalStateException("Unable to encrypt Gemini API key with Android Keystore."))

        val editor = prefs.edit()
            .putString(KEY_CIPHERTEXT, encrypted.ciphertextB64)
            .putString(KEY_IV, encrypted.ivB64)
            .putBoolean(KEY_USED_KEYSTORE, encrypted.usedHardwareKeystore)
            .putString(KEY_MASKED_PREVIEW, masked)
            .putString(KEY_CONN_STATUS, ApiConnectionState.UNCONFIGURED.name)
            .putString(KEY_CONN_DETAIL, "Key saved ($masked). Tap Test Connection to verify with Gemini.")
        if (switchToPersonalMode) {
            editor.putString(KEY_ENGINE_MODE, AiEngineMode.PERSONAL_API_KEY.name)
        }
        editor.apply()
        refresh()
        return Result.success(masked)
    }

    fun removeApiKey() {
        prefs.edit()
            .remove(KEY_CIPHERTEXT)
            .remove(KEY_IV)
            .remove(KEY_USED_KEYSTORE)
            .remove(KEY_MASKED_PREVIEW)
            .remove(KEY_VERIFIED_MODELS_CSV)
            .remove(KEY_MODELS_FROM_API)
            .putString(KEY_ENGINE_MODE, AiEngineMode.FIREBASE_AI_LOGIC.name)
            .putString(KEY_CONN_STATUS, ApiConnectionState.READY_KEYLESS.name)
            .putString(KEY_CONN_DETAIL, "Personal Gemini API key removed. Reverted to Firebase AI Logic.")
            .putLong(KEY_LAST_LATENCY, 0L)
            .remove(KEY_LAST_MODEL)
            .remove(KEY_LAST_TESTED_AT)
            .apply()
        _verifiedPersonalModels.value = defaultPersonalModelsList()
        refresh()
    }

    fun recordConnectionTestResult(
        success: Boolean,
        modelUsed: String,
        latencyMs: Long,
        detail: String
    ) {
        val state = if (success) ApiConnectionState.CONNECTED else ApiConnectionState.FAILED
        prefs.edit()
            .putString(KEY_CONN_STATUS, state.name)
            .putString(KEY_CONN_DETAIL, detail)
            .putLong(KEY_LAST_LATENCY, latencyMs)
            .putString(KEY_LAST_MODEL, modelUsed)
            .putLong(KEY_LAST_TESTED_AT, System.currentTimeMillis())
            .apply()
        refresh()
    }

    fun markTesting() {
        _uiState.value = _uiState.value.copy(
            connectionState = ApiConnectionState.TESTING,
            statusDetail = "Testing live Gemini API connection..."
        )
    }

    internal fun getDecryptedApiKeyOrNull(): String? {
        val ct = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val usedKs = prefs.getBoolean(KEY_USED_KEYSTORE, true)
        return decryptString(ct, iv, usedKs)?.trim()?.takeIf { it.isNotEmpty() }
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
        // Fallback only when AndroidKeyStore is absent (e.g., Robolectric JVM tests)
        return try {
            val bytes = plaintext.toByteArray(Charsets.UTF_8)
            val iv = ByteArray(12) { idx -> ((idx * 37 + 19) and 0xFF).toByte() }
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
        private const val PREFS_NAME = "ghost_secure_api_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ghost_gemini_key_aes_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_ENGINE_MODE = "engine_mode"
        private const val KEY_CIPHERTEXT = "enc_gemini_key_ct"
        private const val KEY_IV = "enc_gemini_key_iv"
        private const val KEY_USED_KEYSTORE = "enc_used_keystore"
        private const val KEY_MASKED_PREVIEW = "masked_gemini_key"
        private const val KEY_PERSONAL_MODEL = "personal_model_id"
        private const val KEY_CONN_STATUS = "conn_status"
        private const val KEY_CONN_DETAIL = "conn_detail"
        private const val KEY_LAST_LATENCY = "last_latency_ms"
        private const val KEY_LAST_MODEL = "last_tested_model"
        private const val KEY_LAST_TESTED_AT = "last_tested_at"
        private const val KEY_VERIFIED_MODELS_CSV = "verified_personal_models_csv"
        private const val KEY_MODELS_FROM_API = "verified_models_from_api"

        val PERSONAL_GEMINI_MODELS = listOf(
            "gemini-2.5-flash" to "Gemini 2.5 Flash (Recommended for AI Studio keys)",
            "gemini-2.5-flash-lite" to "Gemini 2.5 Flash-Lite (Fast low-latency)",
            "gemini-2.5-pro" to "Gemini 2.5 Pro (Deep reasoning)"
        )

        fun validateKeyFormat(rawInput: String): String? {
            val trimmed = rawInput.trim()
            return when {
                trimmed.isEmpty() -> "Enter a Gemini API key."
                trimmed.any { it.isWhitespace() } -> "API key must not contain spaces or line breaks."
                trimmed.length < 20 -> "API key appears too short. Paste a valid Gemini API key."
                else -> null
            }
        }

        fun maskApiKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.length <= 8) return "••••••••"
            val prefix = trimmed.take(4)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}
