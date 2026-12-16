package com.example.security

import android.util.Base64
import com.example.data.local.*
import com.example.data.preferences.GhostSettings
import com.example.data.preferences.LanguageMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class GhostBackupPayload(
    val exportedAt: Long,
    val memories: List<MemoryFactEntity>,
    val notes: List<NoteEntity>,
    val tasks: List<TaskEntity>,
    val reminders: List<ReminderEntity>,
    val settings: GhostSettings
)

data class BackupVerificationResult(
    val valid: Boolean,
    val exportedAt: Long,
    val countsSummary: String,
    val error: String? = null
)

object EncryptedBackupManager {
    private const val FORMAT_VERSION = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256

    fun encryptBackup(payload: GhostBackupPayload, passphrase: String): String {
        require(passphrase.length >= 6) { "Passphrase must be at least 6 characters." }

        val plainJson = serializePayload(payload)
        val plainBytes = plainJson.toByteArray(Charsets.UTF_8)
        val checksum = sha256Hex(plainBytes)

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }

        val key = deriveAes256Key(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainBytes)

        val envelope = JSONObject().apply {
            put("app", "GHOST_AI")
            put("version", FORMAT_VERSION)
            put("cipher", "AES-256-GCM")
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iterations", ITERATIONS)
            put("salt", encodeBase64(salt))
            put("iv", encodeBase64(iv))
            put("sha256", checksum)
            put("ciphertext", encodeBase64(cipherBytes))
        }
        return envelope.toString(2)
    }

    fun decryptAndVerifyBackup(envelopeJson: String, passphrase: String): Pair<GhostBackupPayload, BackupVerificationResult> {
        val envelope = JSONObject(envelopeJson)
        val version = envelope.optInt("version", -1)
        require(version == FORMAT_VERSION) { "Unsupported backup format version: $version" }

        val salt = decodeBase64(envelope.getString("salt"))
        val iv = decodeBase64(envelope.getString("iv"))
        val expectedHash = envelope.getString("sha256")
        val cipherBytes = decodeBase64(envelope.getString("ciphertext"))

        val key = deriveAes256Key(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)

        val actualHash = sha256Hex(plainBytes)
        require(actualHash == expectedHash) { "Backup integrity verification failed (SHA-256 mismatch)." }

        val payload = deserializePayload(String(plainBytes, Charsets.UTF_8))
        val summary = "${payload.memories.size} facts, ${payload.notes.size} notes, ${payload.tasks.size} tasks, ${payload.reminders.size} reminders"
        return payload to BackupVerificationResult(
            valid = true,
            exportedAt = payload.exportedAt,
            countsSummary = summary
        )
    }

    private fun encodeBase64(bytes: ByteArray): String {
        return try {
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: RuntimeException) {
            java.util.Base64.getEncoder().encodeToString(bytes)
        }
    }

    private fun decodeBase64(str: String): ByteArray {
        return try {
            Base64.decode(str, Base64.NO_WRAP)
        } catch (_: RuntimeException) {
            java.util.Base64.getDecoder().decode(str)
        }
    }

    private fun deriveAes256Key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val encoded = factory.generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun serializePayload(payload: GhostBackupPayload): String {
        val root = JSONObject()
        root.put("exportedAt", payload.exportedAt)

        root.put("memories", JSONArray().apply {
            payload.memories.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("category", m.category)
                    put("title", m.title)
                    put("content", m.content)
                    put("tagsCsv", m.tagsCsv)
                    put("createdAt", m.createdAt)
                    put("updatedAt", m.updatedAt)
                })
            }
        })

        root.put("notes", JSONArray().apply {
            payload.notes.forEach { n ->
                put(JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("content", n.content)
                    put("pinned", n.pinned)
                    put("createdAt", n.createdAt)
                    put("updatedAt", n.updatedAt)
                })
            }
        })

        root.put("tasks", JSONArray().apply {
            payload.tasks.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("notes", t.notes)
                    put("completed", t.completed)
                    put("priority", t.priority)
                    if (t.dueAtMillis != null) put("dueAtMillis", t.dueAtMillis)
                    put("createdAt", t.createdAt)
                    put("updatedAt", t.updatedAt)
                })
            }
        })

        root.put("reminders", JSONArray().apply {
            payload.reminders.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id)
                    put("title", r.title)
                    put("triggerAtMillis", r.triggerAtMillis)
                    put("repeatRule", r.repeatRule)
                    put("enabled", r.enabled)
                    put("createdAt", r.createdAt)
                    put("updatedAt", r.updatedAt)
                })
            }
        })

        root.put("settings", JSONObject().apply {
            put("aiModel", payload.settings.aiModel)
            put("languageMode", payload.settings.languageMode.name)
            put("voicePitch", payload.settings.voicePitch.toDouble())
            put("voiceRate", payload.settings.voiceRate.toDouble())
            put("preferredMaleVoiceName", payload.settings.preferredMaleVoiceName)
            put("wakeWord", payload.settings.wakeWord)
            put("autoSpeakReplies", payload.settings.autoSpeakReplies)
            put("cloudSyncEnabled", payload.settings.cloudSyncEnabled)
            put("confirmSensitiveActions", payload.settings.confirmSensitiveActions)
            put("weatherCity", payload.settings.weatherCity)
            put("customAssistantName", payload.settings.customAssistantName)
            put("userNickname", payload.settings.userNickname)
        })

        return root.toString()
    }

    private fun deserializePayload(jsonStr: String): GhostBackupPayload {
        val root = JSONObject(jsonStr)
        val exportedAt = root.optLong("exportedAt", System.currentTimeMillis())

        val memoriesArr = root.optJSONArray("memories") ?: JSONArray()
        val memories = (0 until memoriesArr.length()).map { i ->
            val o = memoriesArr.getJSONObject(i)
            MemoryFactEntity(
                id = o.getString("id"),
                category = o.optString("category", MemoryCategory.PERSONAL.name),
                title = o.getString("title"),
                content = o.getString("content"),
                tagsCsv = o.optString("tagsCsv", ""),
                createdAt = o.optLong("createdAt", exportedAt),
                updatedAt = o.optLong("updatedAt", exportedAt)
            )
        }

        val notesArr = root.optJSONArray("notes") ?: JSONArray()
        val notes = (0 until notesArr.length()).map { i ->
            val o = notesArr.getJSONObject(i)
            NoteEntity(
                id = o.getString("id"),
                title = o.getString("title"),
                content = o.optString("content", ""),
                pinned = o.optBoolean("pinned", false),
                createdAt = o.optLong("createdAt", exportedAt),
                updatedAt = o.optLong("updatedAt", exportedAt)
            )
        }

        val tasksArr = root.optJSONArray("tasks") ?: JSONArray()
        val tasks = (0 until tasksArr.length()).map { i ->
            val o = tasksArr.getJSONObject(i)
            TaskEntity(
                id = o.getString("id"),
                title = o.getString("title"),
                notes = o.optString("notes", ""),
                completed = o.optBoolean("completed", false),
                priority = o.optString("priority", TaskPriority.MEDIUM.name),
                dueAtMillis = if (o.has("dueAtMillis") && !o.isNull("dueAtMillis")) o.getLong("dueAtMillis") else null,
                createdAt = o.optLong("createdAt", exportedAt),
                updatedAt = o.optLong("updatedAt", exportedAt)
            )
        }

        val remindersArr = root.optJSONArray("reminders") ?: JSONArray()
        val reminders = (0 until remindersArr.length()).map { i ->
            val o = remindersArr.getJSONObject(i)
            ReminderEntity(
                id = o.getString("id"),
                title = o.getString("title"),
                triggerAtMillis = o.getLong("triggerAtMillis"),
                repeatRule = o.optString("repeatRule", RepeatRule.ONCE.name),
                enabled = o.optBoolean("enabled", true),
                createdAt = o.optLong("createdAt", exportedAt),
                updatedAt = o.optLong("updatedAt", exportedAt)
            )
        }

        val s = root.optJSONObject("settings") ?: JSONObject()
        val lang = LanguageMode.entries.firstOrNull { it.name == s.optString("languageMode") }
            ?: LanguageMode.ENGLISH
        val settings = GhostSettings(
            aiModel = s.optString("aiModel", "gemini-4-hydrogen"),
            languageMode = lang,
            voicePitch = s.optDouble("voicePitch", 0.72).toFloat().coerceIn(0.55f, 0.90f),
            voiceRate = s.optDouble("voiceRate", 0.94).toFloat().coerceIn(0.70f, 1.30f),
            preferredMaleVoiceName = s.optString("preferredMaleVoiceName", ""),
            wakeWord = s.optString("wakeWord", "Hey Ghost"),
            autoSpeakReplies = s.optBoolean("autoSpeakReplies", true),
            cloudSyncEnabled = s.optBoolean("cloudSyncEnabled", true),
            confirmSensitiveActions = s.optBoolean("confirmSensitiveActions", true),
            weatherCity = s.optString("weatherCity", "Karachi"),
            customAssistantName = s.optString("customAssistantName", ""),
            userNickname = s.optString("userNickname", "")
        )

        return GhostBackupPayload(
            exportedAt = exportedAt,
            memories = memories,
            notes = notes,
            tasks = tasks,
            reminders = reminders,
            settings = settings
        )
    }
}
