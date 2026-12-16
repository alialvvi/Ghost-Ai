package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.preferences.LanguageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TAG = "GhostVoiceEngine"

data class MaleVoiceOption(
    val name: String,
    val localeTag: String,
    val label: String
)

class GhostVoiceEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private val _ttsReady = MutableStateFlow(false)
    val ttsReady: StateFlow<Boolean> = _ttsReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _rmsDb = MutableStateFlow(0f)
    val rmsDb: StateFlow<Float> = _rmsDb.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableMaleVoices = MutableStateFlow<List<MaleVoiceOption>>(emptyList())
    val availableMaleVoices: StateFlow<List<MaleVoiceOption>> = _availableMaleVoices.asStateFlow()

    private val _hasVerifiedMaleVoice = MutableStateFlow(false)
    val hasVerifiedMaleVoice: StateFlow<Boolean> = _hasVerifiedMaleVoice.asStateFlow()

    private val _activeVoiceName = MutableStateFlow("Deep Male Profile (Calibrated)")
    val activeVoiceName: StateFlow<String> = _activeVoiceName.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private var currentPitch: Float = 0.72f
    private var currentRate: Float = 0.94f
    private var currentLanguageMode: LanguageMode = LanguageMode.ENGLISH
    private var preferredVoiceId: String = ""

    init {
        initTts()
    }

    private fun initTts() {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                _ttsReady.value = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                    }
                })
                refreshMaleVoices()
                applyVoiceConfiguration(currentLanguageMode, currentPitch, currentRate, preferredVoiceId)
            } else {
                _voiceError.value = "Text-to-Speech engine unavailable on this device."
                Log.e(TAG, "TTS init failed with status=$status")
            }
        }
    }

    private fun isLikelyFemaleVoice(voice: Voice): Boolean {
        val nameLower = voice.name.lowercase()
        val features = voice.features?.joinToString(" ")?.lowercase().orEmpty()
        // Never select or expose female voices
        val femaleMarkers = listOf("female", "-f-", "#female", "_f_", "sfg", "tpf", "vfg", "wavenet-f", "wavenet-c", "wavenet-e", "iob", "iol", "sfb")
        return femaleMarkers.any { it in nameLower || it in features }
    }

    private fun isLikelyMaleVoice(voice: Voice): Boolean {
        if (isLikelyFemaleVoice(voice)) return false
        val nameLower = voice.name.lowercase()
        val features = voice.features?.joinToString(" ")?.lowercase().orEmpty()
        val maleMarkers = listOf("male", "-m-", "#male", "_m_", "iom", "wavenet-b", "wavenet-d", "wavenet-a", "smg", "tpm", "iol-m", "en-us-x-iom", "en-gb-x-rjs")
        return maleMarkers.any { it in nameLower || it in features }
    }

    fun refreshMaleVoices() {
        val engine = tts ?: return
        val allVoices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val eligible = allVoices.filter { voice ->
            val lang = voice.locale.language.lowercase()
            (lang == "en" || lang == "ur") && !isLikelyFemaleVoice(voice)
        }
        _hasVerifiedMaleVoice.value = eligible.any { isLikelyMaleVoice(it) }
        val filtered = eligible
            .sortedByDescending { isLikelyMaleVoice(it) }
            .take(16)
            .map { voice ->
                val tag = voice.locale.toLanguageTag()
                val tagPrefix = if (isLikelyMaleVoice(voice)) "Male" else "Deep Profile"
                MaleVoiceOption(
                    name = voice.name,
                    localeTag = tag,
                    label = "$tagPrefix • $tag (${voice.name.takeLast(10)})"
                )
            }
        _availableMaleVoices.value = filtered
    }

    fun applyVoiceConfiguration(
        languageMode: LanguageMode,
        pitch: Float,
        rate: Float,
        preferredVoiceName: String
    ) {
        currentLanguageMode = languageMode
        // Clamp pitch strictly to deep male range (0.55..0.90)
        currentPitch = pitch.coerceIn(0.55f, 0.90f)
        currentRate = rate.coerceIn(0.70f, 1.30f)
        preferredVoiceId = preferredVoiceName

        val engine = tts ?: return
        val targetLocale = when (languageMode) {
            LanguageMode.URDU -> Locale("ur", "PK")
            LanguageMode.ROMAN_URDU -> Locale("en", "GB")
            LanguageMode.ENGLISH -> Locale("en", "US")
        }

        val langRes = engine.setLanguage(targetLocale)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }

        val voices = try { engine.voices?.toList().orEmpty() } catch (_: Exception) { emptyList() }
        val selectedVoice = voices.firstOrNull { it.name == preferredVoiceName && !isLikelyFemaleVoice(it) }
            ?: voices.firstOrNull {
                it.locale.language.equals(targetLocale.language, ignoreCase = true) && isLikelyMaleVoice(it)
            }
            ?: voices.firstOrNull {
                it.locale.language.equals(targetLocale.language, ignoreCase = true) && !isLikelyFemaleVoice(it)
            }
            ?: voices.firstOrNull { isLikelyMaleVoice(it) }

        if (selectedVoice != null) {
            engine.voice = selectedVoice
            _activeVoiceName.value = "${selectedVoice.locale.toLanguageTag()} • Male (${selectedVoice.name.takeLast(8)})"
        } else {
            _activeVoiceName.value = "${targetLocale.toLanguageTag()} • Deep Male Pitch ${"%.2f".format(currentPitch)}"
        }
        engine.setPitch(currentPitch)
        engine.setSpeechRate(currentRate)
    }

    fun speak(text: String, interruptPrevious: Boolean = true) {
        val clean = text
            .replace("```", " ")
            .replace("**", "")
            .replace("#", "")
            .trim()
        if (clean.isEmpty()) return

        val engine = tts ?: return
        if (!_ttsReady.value) return

        // Stop speech recognition first if active so Ghost doesn't listen to himself
        if (_isListening.value) {
            stopListening()
        }

        engine.setPitch(currentPitch)
        engine.setSpeechRate(currentRate)
        val queueMode = if (interruptPrevious) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = UUID.randomUUID().toString()
        engine.speak(clean.take(3800), queueMode, null, utteranceId)
    }

    fun interruptSpeaking() {
        try {
            tts?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping TTS: ${e.message}")
        } finally {
            _isSpeaking.value = false
        }
    }

    fun startListening(
        languageMode: LanguageMode,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        mainScope.launch {
            // Barge-in: interrupt any active Ghost speech immediately
            interruptSpeaking()
            _voiceError.value = null
            _partialTranscript.value = ""

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                val msg = "Speech recognition service is not available on this device."
                _voiceError.value = msg
                onError(msg)
                return@launch
            }

            try {
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _isListening.value = true
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        _rmsDb.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        _isListening.value = false
                        _rmsDb.value = 0f
                    }

                    override fun onError(error: Int) {
                        _isListening.value = false
                        _rmsDb.value = 0f
                        val msg = mapSpeechError(error)
                        if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            _voiceError.value = msg
                            onError(msg)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _isListening.value = false
                        _rmsDb.value = 0f
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _partialTranscript.value = text
                        if (text.isNotEmpty()) {
                            onFinalResult(text)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty()
                        if (text.isNotEmpty()) {
                            _partialTranscript.value = text
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    val lang = when (languageMode) {
                        LanguageMode.URDU -> "ur-PK"
                        LanguageMode.ROMAN_URDU -> "en-PK"
                        LanguageMode.ENGLISH -> "en-US"
                    }
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                recognizer.startListening(intent)
                _isListening.value = true
            } catch (e: Exception) {
                _isListening.value = false
                val msg = e.localizedMessage ?: "Failed to start microphone recognition."
                _voiceError.value = msg
                onError(msg)
            }
        }
    }

    fun stopListening() {
        mainScope.launch {
            try {
                speechRecognizer?.stopListening()
            } catch (_: Exception) {
            } finally {
                _isListening.value = false
                _rmsDb.value = 0f
            }
        }
    }

    fun release() {
        try {
            speechRecognizer?.destroy()
            tts?.shutdown()
        } catch (_: Exception) {
        }
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_CLIENT -> "Speech client error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK -> "Network error during recognition."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Recognition network timeout."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy."
        SpeechRecognizer.ERROR_SERVER -> "Speech server unavailable."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input detected."
        else -> "Speech recognition error ($code)."
    }
}
