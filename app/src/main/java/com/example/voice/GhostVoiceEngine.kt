package com.example.voice

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.ai.GeminiKeyStore
import com.example.data.preferences.LanguageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TAG = "GhostVoiceEngine"

enum class VoiceLoopState(val label: String) {
    IDLE("Ready"),
    LISTENING("Listening"),
    PAUSED("Paused"),
    PROCESSING("Processing"),
    SPEAKING("Speaking"),
    ERROR("Error")
}

enum class TtsBackendMode(val label: String, val isNeural: Boolean) {
    GEMINI_NEURAL("Gemini Neural Male Voice", true),
    ANDROID_FALLBACK("On-Device Android TTS (Fallback)", false)
}

data class MaleVoiceOption(
    val name: String,
    val localeTag: String,
    val label: String
)

data class ProsodyChunk(
    val text: String,
    val pitchMultiplier: Float,
    val rateMultiplier: Float,
    val pauseAfterMs: Long
)

class GhostVoiceEngine(
    context: Context,
    private val keyStore: GeminiKeyStore = GeminiKeyStore(context)
) {

    private val appContext = context.applicationContext
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val neuralTts = GhostNeuralTtsClient(appContext, keyStore)

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private var neuralSpeakJob: Job? = null
    private var handsFreeRearmJob: Job? = null

    private val _ttsReady = MutableStateFlow(false)
    val ttsReady: StateFlow<Boolean> = _ttsReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _voiceLoopState = MutableStateFlow(VoiceLoopState.IDLE)
    val voiceLoopState: StateFlow<VoiceLoopState> = _voiceLoopState.asStateFlow()

    private val _isHandsFreeActive = MutableStateFlow(false)
    val isHandsFreeActive: StateFlow<Boolean> = _isHandsFreeActive.asStateFlow()

    private val _isHandsFreePaused = MutableStateFlow(false)
    val isHandsFreePaused: StateFlow<Boolean> = _isHandsFreePaused.asStateFlow()

    private val _rmsDb = MutableStateFlow(0f)
    val rmsDb: StateFlow<Float> = _rmsDb.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableMaleVoices = MutableStateFlow<List<MaleVoiceOption>>(emptyList())
    val availableMaleVoices: StateFlow<List<MaleVoiceOption>> = _availableMaleVoices.asStateFlow()

    private val _hasVerifiedMaleVoice = MutableStateFlow(false)
    val hasVerifiedMaleVoice: StateFlow<Boolean> = _hasVerifiedMaleVoice.asStateFlow()

    private val _activeVoiceName = MutableStateFlow("Charon • Neural Male Default")
    val activeVoiceName: StateFlow<String> = _activeVoiceName.asStateFlow()

    private val _ttsBackendMode = MutableStateFlow(TtsBackendMode.GEMINI_NEURAL)
    val ttsBackendMode: StateFlow<TtsBackendMode> = _ttsBackendMode.asStateFlow()

    private val _ttsStatusDetail = MutableStateFlow("Gemini Neural Male Voice (gemini-3.1-flash-tts) ready when online; prosody-calibrated Android TTS offline.")
    val ttsStatusDetail: StateFlow<String> = _ttsStatusDetail.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private var currentPitch: Float = 0.74f
    private var currentRate: Float = 0.94f
    private var currentLanguageMode: LanguageMode = LanguageMode.ENGLISH
    private var preferredAndroidVoiceId: String = ""
    private var geminiNeuralVoiceName: String = "Charon"
    private var neuralVoiceEnabled: Boolean = true

    // Continuous hands-free loop parameters
    private var handsFreeRequireWakeWord: Boolean = false
    private var handsFreeWakeWord: String = "Hey Ghost"
    private var handsFreeOnCommand: ((String) -> Unit)? = null
    private var handsFreeOnError: ((String) -> Unit)? = null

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
                        _voiceLoopState.value = VoiceLoopState.SPEAKING
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == null || utteranceId.endsWith("_FINAL")) {
                            onSpeechCompleted()
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == null || utteranceId.endsWith("_FINAL")) {
                            onSpeechCompleted()
                        }
                    }
                })
                refreshMaleVoices()
                applyVoiceConfiguration(
                    languageMode = currentLanguageMode,
                    pitch = currentPitch,
                    rate = currentRate,
                    preferredVoiceName = preferredAndroidVoiceId,
                    geminiVoiceName = geminiNeuralVoiceName,
                    enableNeuralVoice = neuralVoiceEnabled
                )
            } else {
                _voiceError.value = "Android Text-to-Speech engine unavailable on this device."
                Log.e(TAG, "TTS init failed with status=$status")
            }
        }
    }

    private fun onSpeechCompleted() {
        _isSpeaking.value = false
        _rmsDb.value = 0f
        if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
            scheduleHandsFreeRearm(delayMs = 600L)
        } else if (!_isListening.value) {
            _voiceLoopState.value = if (_isHandsFreePaused.value) VoiceLoopState.PAUSED else VoiceLoopState.IDLE
        }
    }

    fun markProcessing() {
        if (!_isListening.value && !_isSpeaking.value) {
            _voiceLoopState.value = VoiceLoopState.PROCESSING
        }
    }

    private fun isLikelyFemaleVoice(voice: Voice): Boolean {
        val nameLower = voice.name.lowercase()
        val features = voice.features?.joinToString(" ")?.lowercase().orEmpty()
        val femaleMarkers = listOf(
            "female", "-f-", "#female", "_f_", "sfg", "tpf", "vfg",
            "wavenet-f", "wavenet-c", "wavenet-e", "iob", "iol", "sfb"
        )
        return femaleMarkers.any { it in nameLower || it in features }
    }

    private fun isLikelyMaleVoice(voice: Voice): Boolean {
        if (isLikelyFemaleVoice(voice)) return false
        val nameLower = voice.name.lowercase()
        val features = voice.features?.joinToString(" ")?.lowercase().orEmpty()
        val maleMarkers = listOf(
            "male", "-m-", "#male", "_m_", "iom", "wavenet-b",
            "wavenet-d", "wavenet-a", "smg", "tpm", "iol-m", "en-us-x-iom", "en-gb-x-rjs"
        )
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
        preferredVoiceName: String,
        geminiVoiceName: String = this.geminiNeuralVoiceName,
        enableNeuralVoice: Boolean = this.neuralVoiceEnabled
    ) {
        currentLanguageMode = languageMode
        // Clamp pitch strictly to deep male range (0.55..0.90)
        currentPitch = pitch.coerceIn(0.55f, 0.90f)
        currentRate = rate.coerceIn(0.70f, 1.30f)
        preferredAndroidVoiceId = preferredVoiceName
        geminiNeuralVoiceName = geminiVoiceName.ifBlank { "Charon" }
        neuralVoiceEnabled = enableNeuralVoice

        val engine = tts
        val targetLocale = when (languageMode) {
            LanguageMode.URDU -> Locale("ur", "PK")
            LanguageMode.ROMAN_URDU -> Locale("en", "GB")
            LanguageMode.ENGLISH -> Locale("en", "US")
        }

        if (engine != null) {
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
            }
            engine.setPitch(currentPitch)
            engine.setSpeechRate(currentRate)
        }

        if (neuralVoiceEnabled) {
            _activeVoiceName.value = "$geminiNeuralVoiceName • Gemini Neural Male (${targetLocale.toLanguageTag()})"
            _ttsBackendMode.value = TtsBackendMode.GEMINI_NEURAL
            _ttsStatusDetail.value = "Gemini Neural Male TTS ($geminiNeuralVoiceName) prioritized when online."
        } else {
            _activeVoiceName.value = "${targetLocale.toLanguageTag()} • Deep Male Pitch ${"%.2f".format(currentPitch)}"
            _ttsBackendMode.value = TtsBackendMode.ANDROID_FALLBACK
            _ttsStatusDetail.value = "On-Device Android TTS fallback selected (standard Android TTS does not synthesize neural emotion)."
        }
    }

    fun speak(text: String, interruptPrevious: Boolean = true) {
        val clean = sanitizeTextForSpeech(text)
        if (clean.isEmpty()) return

        if (interruptPrevious) {
            interruptSpeaking()
        }

        // Stop active recognition briefly so GHOST never transcribes its own output
        if (_isListening.value) {
            stopRecognizerInternal(keepHandsFreeActive = true)
        }

        if (neuralVoiceEnabled && hasActiveNetwork()) {
            _voiceLoopState.value = VoiceLoopState.PROCESSING
            neuralSpeakJob = ioScope.launch {
                val res = neuralTts.synthesizeAndPlay(
                    text = clean.take(1800),
                    languageMode = currentLanguageMode,
                    voiceName = geminiNeuralVoiceName,
                    speechRate = currentRate,
                    onStart = {
                        mainScope.launch {
                            _ttsBackendMode.value = TtsBackendMode.GEMINI_NEURAL
                            _ttsStatusDetail.value = "Speaking with Gemini Neural Male Voice ($geminiNeuralVoiceName)."
                            _isSpeaking.value = true
                            _voiceLoopState.value = VoiceLoopState.SPEAKING
                        }
                    },
                    onAmplitude = { amp ->
                        _rmsDb.value = amp
                    },
                    onComplete = {
                        mainScope.launch {
                            onSpeechCompleted()
                        }
                    }
                )
                if (res.isFailure) {
                    val reason = res.exceptionOrNull()?.localizedMessage ?: "Neural audio unavailable"
                    Log.w(TAG, "Gemini neural TTS fell back to Android TTS: $reason")
                    mainScope.launch {
                        _ttsBackendMode.value = TtsBackendMode.ANDROID_FALLBACK
                        _ttsStatusDetail.value =
                            "Standard Android TTS fallback active (neural voice unavailable: ${reason.take(64)}). Offline Android TTS lacks emotional synthesis."
                        speakWithAndroidTtsProsody(clean, interruptPrevious = true)
                    }
                }
            }
            return
        }

        _ttsBackendMode.value = TtsBackendMode.ANDROID_FALLBACK
        _ttsStatusDetail.value = if (!neuralVoiceEnabled) {
            "On-device Android TTS active (prosody-paced fallback)."
        } else {
            "Offline — using on-device Android TTS fallback (standard Android TTS lacks neural emotion)."
        }
        speakWithAndroidTtsProsody(clean, interruptPrevious)
    }

    private fun speakWithAndroidTtsProsody(clean: String, interruptPrevious: Boolean) {
        val engine = tts ?: return
        if (!_ttsReady.value) return

        val chunks = segmentForProsody(clean.take(3600))
        if (chunks.isEmpty()) return

        if (interruptPrevious) {
            engine.stop()
        }

        _isSpeaking.value = true
        _voiceLoopState.value = VoiceLoopState.SPEAKING

        chunks.forEachIndexed { idx, chunk ->
            val isLast = idx == chunks.lastIndex
            val queueMode = if (idx == 0 && interruptPrevious) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val pitch = (currentPitch * chunk.pitchMultiplier).coerceIn(0.55f, 0.90f)
            val rate = (currentRate * chunk.rateMultiplier).coerceIn(0.70f, 1.30f)
            engine.setPitch(pitch)
            engine.setSpeechRate(rate)
            val uttId = if (isLast && chunk.pauseAfterMs <= 0L) {
                "${UUID.randomUUID()}_FINAL"
            } else {
                UUID.randomUUID().toString()
            }
            engine.speak(chunk.text, queueMode, null, uttId)

            if (chunk.pauseAfterMs > 0L) {
                val pauseId = if (isLast) "${UUID.randomUUID()}_FINAL" else UUID.randomUUID().toString()
                engine.playSilentUtterance(chunk.pauseAfterMs, TextToSpeech.QUEUE_ADD, pauseId)
            }
        }
    }

    fun interruptSpeaking() {
        neuralSpeakJob?.cancel()
        neuralSpeakJob = null
        neuralTts.stopPlayback()
        try {
            tts?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping TTS: ${e.message}")
        } finally {
            _isSpeaking.value = false
            _rmsDb.value = 0f
            if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
                scheduleHandsFreeRearm(450L)
            } else if (!_isListening.value) {
                _voiceLoopState.value = if (_isHandsFreePaused.value) VoiceLoopState.PAUSED else VoiceLoopState.IDLE
            }
        }
    }

    fun startListening(
        languageMode: LanguageMode,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        beginRecognizerTurn(languageMode, onFinalResult, onError)
    }

    fun startHandsFreeLoop(
        languageMode: LanguageMode,
        requireWakeWord: Boolean,
        wakeWord: String,
        onCommandRecognized: (String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        currentLanguageMode = languageMode
        handsFreeRequireWakeWord = requireWakeWord
        handsFreeWakeWord = wakeWord.ifBlank { "Hey Ghost" }
        handsFreeOnCommand = onCommandRecognized
        handsFreeOnError = onError

        _isHandsFreeActive.value = true
        _isHandsFreePaused.value = false
        _voiceError.value = null
        handsFreeRearmJob?.cancel()

        beginRecognizerTurn(
            languageMode = languageMode,
            onFinalResult = { spoken ->
                handleHandsFreeUtterance(spoken)
            },
            onError = onError
        )
    }

    fun pauseHandsFree() {
        if (!_isHandsFreeActive.value) return
        _isHandsFreePaused.value = true
        handsFreeRearmJob?.cancel()
        stopRecognizerInternal(keepHandsFreeActive = true)
        _voiceLoopState.value = VoiceLoopState.PAUSED
    }

    fun resumeHandsFree(
        languageMode: LanguageMode = currentLanguageMode,
        requireWakeWord: Boolean = handsFreeRequireWakeWord,
        wakeWord: String = handsFreeWakeWord
    ) {
        currentLanguageMode = languageMode
        handsFreeRequireWakeWord = requireWakeWord
        handsFreeWakeWord = wakeWord.ifBlank { "Hey Ghost" }
        _isHandsFreeActive.value = true
        _isHandsFreePaused.value = false
        _voiceError.value = null
        handsFreeRearmJob?.cancel()
        beginRecognizerTurn(
            languageMode = languageMode,
            onFinalResult = { spoken -> handleHandsFreeUtterance(spoken) },
            onError = { err -> handsFreeOnError?.invoke(err) }
        )
    }

    fun stopHandsFreeLoop() {
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        handsFreeOnCommand = null
        stopListening()
        interruptSpeaking()
        _voiceLoopState.value = VoiceLoopState.IDLE
    }

    private fun handleHandsFreeUtterance(spoken: String) {
        val extracted = extractCommandIfWakeWordMatches(
            spoken = spoken,
            wakeWord = handsFreeWakeWord,
            requireWakeWord = handsFreeRequireWakeWord
        )
        if (extracted == null) {
            // Wake word required and not present — quietly resume listening
            if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
                scheduleHandsFreeRearm(450L)
            }
            return
        }
        _voiceLoopState.value = VoiceLoopState.PROCESSING
        handsFreeOnCommand?.invoke(extracted)
        // Re-arming will either happen in onSpeechCompleted() when Ghost finishes speaking,
        // or after a safety delay if no reply is spoken (handled below).
        if (!_isSpeaking.value && _isHandsFreeActive.value && !_isHandsFreePaused.value) {
            scheduleHandsFreeRearm(1400L)
        }
    }

    fun notifyHandsFreeCycleCompleteWithoutSpeech() {
        if (_isHandsFreeActive.value && !_isHandsFreePaused.value && !_isSpeaking.value && !_isListening.value) {
            scheduleHandsFreeRearm(550L)
        } else if (!_isHandsFreeActive.value && !_isSpeaking.value && !_isListening.value) {
            _voiceLoopState.value = VoiceLoopState.IDLE
        }
    }

    private fun scheduleHandsFreeRearm(delayMs: Long) {
        handsFreeRearmJob?.cancel()
        handsFreeRearmJob = mainScope.launch {
            delay(delayMs)
            if (_isHandsFreeActive.value && !_isHandsFreePaused.value && !_isSpeaking.value && !_isListening.value) {
                beginRecognizerTurn(
                    languageMode = currentLanguageMode,
                    onFinalResult = { spoken -> handleHandsFreeUtterance(spoken) },
                    onError = { err -> handsFreeOnError?.invoke(err) }
                )
            }
        }
    }

    private fun beginRecognizerTurn(
        languageMode: LanguageMode,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        mainScope.launch {
            if (_isSpeaking.value) {
                // In hands-free mode wait instead of interrupting ongoing assistant response unless user tapped mic manually
                if (!_isHandsFreeActive.value) {
                    interruptSpeaking()
                } else {
                    scheduleHandsFreeRearm(700L)
                    return@launch
                }
            }
            _voiceError.value = null
            _partialTranscript.value = ""

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                val msg = "Speech recognition service is not available on this device."
                _voiceError.value = msg
                _voiceLoopState.value = VoiceLoopState.ERROR
                _isHandsFreeActive.value = false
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
                        _voiceLoopState.value = VoiceLoopState.LISTENING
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
                        val benignSilence = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

                        if (benignSilence && _isHandsFreeActive.value && !_isHandsFreePaused.value) {
                            scheduleHandsFreeRearm(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L)
                            return
                        }

                        if (!benignSilence) {
                            _voiceError.value = msg
                            _voiceLoopState.value = VoiceLoopState.ERROR
                            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                                error == SpeechRecognizer.ERROR_AUDIO
                            ) {
                                _isHandsFreeActive.value = false
                            } else if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
                                scheduleHandsFreeRearm(1800L)
                            }
                            onError(msg)
                        } else if (!_isHandsFreeActive.value) {
                            _voiceLoopState.value = VoiceLoopState.IDLE
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _isListening.value = false
                        _rmsDb.value = 0f
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _partialTranscript.value = text
                        if (text.isNotEmpty()) {
                            _voiceLoopState.value = VoiceLoopState.PROCESSING
                            onFinalResult(text)
                        } else if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
                            scheduleHandsFreeRearm(450L)
                        } else {
                            _voiceLoopState.value = VoiceLoopState.IDLE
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
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                }
                recognizer.startListening(intent)
                _isListening.value = true
                _voiceLoopState.value = VoiceLoopState.LISTENING
            } catch (e: Exception) {
                _isListening.value = false
                val msg = e.localizedMessage ?: "Failed to start microphone recognition."
                _voiceError.value = msg
                _voiceLoopState.value = VoiceLoopState.ERROR
                onError(msg)
            }
        }
    }

    fun stopListening() {
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        stopRecognizerInternal(keepHandsFreeActive = false)
    }

    private fun stopRecognizerInternal(keepHandsFreeActive: Boolean) {
        mainScope.launch {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (_: Exception) {
            } finally {
                _isListening.value = false
                _rmsDb.value = 0f
                if (!keepHandsFreeActive && !_isSpeaking.value) {
                    _voiceLoopState.value = VoiceLoopState.IDLE
                }
            }
        }
    }

    fun release() {
        handsFreeRearmJob?.cancel()
        neuralSpeakJob?.cancel()
        neuralTts.stopPlayback()
        try {
            speechRecognizer?.destroy()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        ioScope.cancel()
        mainScope.cancel()
    }

    private fun hasActiveNetwork(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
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

    companion object {
        fun sanitizeTextForSpeech(raw: String): String {
            return raw
                .replace("```", " ")
                .replace("**", "")
                .replace("##", "")
                .replace("#", "")
                .replace("•", ",")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun extractCommandIfWakeWordMatches(
            spoken: String,
            wakeWord: String,
            requireWakeWord: Boolean
        ): String? {
            val trimmed = spoken.trim()
            if (trimmed.isEmpty()) return null
            val ww = wakeWord.trim()
            if (ww.isEmpty()) return trimmed

            val lowerSpoken = trimmed.lowercase()
            val lowerWake = ww.lowercase()
            val idx = lowerSpoken.indexOf(lowerWake)
            if (idx >= 0) {
                val after = trimmed.substring(idx + ww.length).trim(' ', ',', ':', '.', ';')
                return after.ifBlank { trimmed }
            }
            return if (requireWakeWord) null else trimmed
        }

        fun segmentForProsody(text: String): List<ProsodyChunk> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()

            val sentenceRegex = Regex("(?<=[.!?۔])\\s+|\\n+")
            val rawSentences = trimmed.split(sentenceRegex)
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            val chunks = mutableListOf<ProsodyChunk>()
            rawSentences.forEach { sentence ->
                val isQuestion = sentence.endsWith("?") || sentence.endsWith("؟")
                val isExclamation = sentence.endsWith("!")
                val subClauses = if (sentence.length > 95) {
                    sentence.split(Regex("(?<=[,;:])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    listOf(sentence)
                }

                subClauses.forEachIndexed { idx, clause ->
                    val isLastClause = idx == subClauses.lastIndex
                    val pitchMult = when {
                        isLastClause && isQuestion -> 1.07f
                        isLastClause && isExclamation -> 1.04f
                        idx == 0 -> 1.01f
                        else -> 0.98f
                    }
                    val rateMult = when {
                        clause.length > 80 -> 0.97f
                        isExclamation -> 1.03f
                        else -> 1.0f
                    }
                    val pauseMs = when {
                        !isLastClause -> 140L
                        isQuestion || isExclamation -> 280L
                        else -> 240L
                    }
                    chunks.add(ProsodyChunk(clause, pitchMult, rateMult, pauseMs))
                }
            }
            return chunks
        }
    }
}
