package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.ghostDataStore: DataStore<Preferences> by preferencesDataStore(name = "ghost_settings")

enum class LanguageMode(val label: String, val localeTag: String) {
    ENGLISH("English", "en-US"),
    URDU("Urdu (اردو)", "ur-PK"),
    ROMAN_URDU("Roman Urdu", "en-PK"),
    HINDI("Hindi (हिन्दी)", "hi-IN")
}

data class GhostSettings(
    val aiModel: String = "gemini-4-hydrogen",
    val languageMode: LanguageMode = LanguageMode.ENGLISH,
    val voicePitch: Float = 0.72f, // Deep male personality
    val voiceRate: Float = 0.94f,
    val preferredMaleVoiceName: String = "",
    val geminiSpeechVoiceName: String = "Charon",
    val neuralVoiceEnabled: Boolean = true,
    val wakeWord: String = "Hey Ghost",
    val wakeWordRequiredInHandsFree: Boolean = false,
    val handsFreeListeningEnabled: Boolean = false,
    val autoSpeakReplies: Boolean = true,
    val floatingOverlayEnabled: Boolean = false,
    val cloudSyncEnabled: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val weatherCity: String = "Karachi",
    val customAssistantName: String = "",
    val userNickname: String = "",
    val micMuted: Boolean = false,
    val screenOffListeningEnabled: Boolean = false
)

class GhostPreferencesRepository(private val context: Context) {

    private object Keys {
        val AI_MODEL = stringPreferencesKey("ai_model")
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val VOICE_PITCH = floatPreferencesKey("voice_pitch")
        val VOICE_RATE = floatPreferencesKey("voice_rate")
        val PREFERRED_MALE_VOICE = stringPreferencesKey("preferred_male_voice")
        val GEMINI_SPEECH_VOICE = stringPreferencesKey("gemini_speech_voice")
        val NEURAL_VOICE_ENABLED = booleanPreferencesKey("neural_voice_enabled")
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val WAKE_WORD_REQUIRED_HANDS_FREE = booleanPreferencesKey("wake_word_required_hands_free")
        val HANDS_FREE_LISTENING = booleanPreferencesKey("hands_free_listening")
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak")
        val FLOATING_OVERLAY = booleanPreferencesKey("floating_overlay")
        val CLOUD_SYNC = booleanPreferencesKey("cloud_sync")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive")
        val WEATHER_CITY = stringPreferencesKey("weather_city")
        val CUSTOM_ASSISTANT_NAME = stringPreferencesKey("custom_assistant_name")
        val USER_NICKNAME = stringPreferencesKey("user_nickname")
        val MIC_MUTED = booleanPreferencesKey("mic_muted")
        val SCREEN_OFF_LISTENING = booleanPreferencesKey("screen_off_listening")
    }

    val settingsFlow: Flow<GhostSettings> = context.ghostDataStore.data.map { prefs ->
        val langRaw = prefs[Keys.LANGUAGE_MODE] ?: LanguageMode.ENGLISH.name
        val lang = LanguageMode.entries.firstOrNull { it.name == langRaw } ?: LanguageMode.ENGLISH
        GhostSettings(
            aiModel = prefs[Keys.AI_MODEL] ?: "gemini-4-hydrogen",
            languageMode = lang,
            voicePitch = (prefs[Keys.VOICE_PITCH] ?: 0.72f).coerceIn(0.55f, 0.90f),
            voiceRate = (prefs[Keys.VOICE_RATE] ?: 0.94f).coerceIn(0.70f, 1.30f),
            preferredMaleVoiceName = prefs[Keys.PREFERRED_MALE_VOICE] ?: "",
            geminiSpeechVoiceName = prefs[Keys.GEMINI_SPEECH_VOICE] ?: "Charon",
            neuralVoiceEnabled = prefs[Keys.NEURAL_VOICE_ENABLED] ?: true,
            wakeWord = prefs[Keys.WAKE_WORD] ?: "Hey Ghost",
            wakeWordRequiredInHandsFree = prefs[Keys.WAKE_WORD_REQUIRED_HANDS_FREE] ?: false,
            handsFreeListeningEnabled = prefs[Keys.HANDS_FREE_LISTENING] ?: false,
            autoSpeakReplies = prefs[Keys.AUTO_SPEAK] ?: true,
            floatingOverlayEnabled = prefs[Keys.FLOATING_OVERLAY] ?: false,
            cloudSyncEnabled = prefs[Keys.CLOUD_SYNC] ?: true,
            confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
            weatherCity = prefs[Keys.WEATHER_CITY] ?: "Karachi",
            customAssistantName = prefs[Keys.CUSTOM_ASSISTANT_NAME] ?: "",
            userNickname = prefs[Keys.USER_NICKNAME] ?: "",
            micMuted = prefs[Keys.MIC_MUTED] ?: false,
            screenOffListeningEnabled = prefs[Keys.SCREEN_OFF_LISTENING] ?: false
        )
    }

    suspend fun getSettingsOnce(): GhostSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (GhostSettings) -> GhostSettings) {
        val current = getSettingsOnce()
        val updated = transform(current)
        context.ghostDataStore.edit { prefs ->
            prefs[Keys.AI_MODEL] = updated.aiModel
            prefs[Keys.LANGUAGE_MODE] = updated.languageMode.name
            prefs[Keys.VOICE_PITCH] = updated.voicePitch.coerceIn(0.55f, 0.90f)
            prefs[Keys.VOICE_RATE] = updated.voiceRate.coerceIn(0.70f, 1.30f)
            prefs[Keys.PREFERRED_MALE_VOICE] = updated.preferredMaleVoiceName
            prefs[Keys.GEMINI_SPEECH_VOICE] = updated.geminiSpeechVoiceName.ifBlank { "Charon" }
            prefs[Keys.NEURAL_VOICE_ENABLED] = updated.neuralVoiceEnabled
            prefs[Keys.WAKE_WORD] = updated.wakeWord.ifBlank { "Hey Ghost" }
            prefs[Keys.WAKE_WORD_REQUIRED_HANDS_FREE] = updated.wakeWordRequiredInHandsFree
            prefs[Keys.HANDS_FREE_LISTENING] = updated.handsFreeListeningEnabled
            prefs[Keys.AUTO_SPEAK] = updated.autoSpeakReplies
            prefs[Keys.FLOATING_OVERLAY] = updated.floatingOverlayEnabled
            prefs[Keys.CLOUD_SYNC] = updated.cloudSyncEnabled
            prefs[Keys.CONFIRM_SENSITIVE] = updated.confirmSensitiveActions
            prefs[Keys.WEATHER_CITY] = updated.weatherCity.ifBlank { "Karachi" }
            prefs[Keys.CUSTOM_ASSISTANT_NAME] = updated.customAssistantName.trim().take(40)
            prefs[Keys.USER_NICKNAME] = updated.userNickname.trim().take(32)
            prefs[Keys.MIC_MUTED] = updated.micMuted
            prefs[Keys.SCREEN_OFF_LISTENING] = updated.screenOffListeningEnabled
        }
    }

    suspend fun resetDefaults() {
        context.ghostDataStore.edit { it.clear() }
    }
}
