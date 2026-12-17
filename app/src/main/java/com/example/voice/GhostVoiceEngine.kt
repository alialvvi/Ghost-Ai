package com.example.voice

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.ai.GeminiKeyStore
import com.example.data.preferences.LanguageMode
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "GhostVoiceEngine"

enum class VoiceLoopState(val label: String) {
    IDLE("IDLE"),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    PAUSED("PAUSED"),
    STOPPED("STOPPED"),
    ERROR("ERROR")
}

enum class TtsBackendMode(val label: String, val isNeural: Boolean) {
    GEMINI_NEURAL("Gemini Neural Male Voice", true),
    ANDROID_FALLBACK("On-Device Android TTS (Fallback)", false)
}

internal enum class HandsFreeErrorDecision {
    REARM_AFTER_BACKOFF,
    PAUSE_AFTER_SILENCE,
    RETRY_FALLBACK_LOCALE,
    STOP_ON_FATAL_ERROR,
    IDLE_SINGLE_TURN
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
    private var androidSpeakJob: Job? = null
    private var handsFreeRearmJob: Job? = null
    private var ttsTimeoutJob: Job? = null
    private val pendingSynthUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    @Volatile
    private var activeTurnToken: Long = 0L

    @Volatile
    private var isPreparingSpeech: Boolean = false

    @Volatile
    private var isProcessingResponse: Boolean = false

    @Volatile
    private var pendingSpeechAfterTtsInit: String? = null

    @Volatile
    private var consecutiveSilentTurns: Int = 0

    @Volatile
    private var consecutiveWakeMisses: Int = 0

    @Volatile
    private var urduLocaleFallbackUsed: Boolean = false

    @Volatile
    private var lastSpokenText: String = ""

    @Volatile
    private var lastSpokenAtMs: Long = 0L

    @Volatile
    private var hasEverStopped: Boolean = false

    @Volatile
    internal var speechAvailabilityOverride: Boolean? = null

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

    private val _audioSpectrum = MutableStateFlow(GhostNeuralTtsClient.ZERO_SPECTRUM)
    val audioSpectrum: StateFlow<List<Float>> = _audioSpectrum.asStateFlow()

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
                        if (utteranceId != null && utteranceId.startsWith("SYNTH_")) return
                        _isSpeaking.value = true
                        isPreparingSpeech = false
                        _voiceLoopState.value = VoiceLoopState.SPEAKING
                    }

                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        if (utteranceId != null && utteranceId.startsWith("SYNTH_")) return
                        val spanFactor = ((end - start).coerceIn(1, 14) / 14f)
                        val level = (0.34f + spanFactor * 0.42f).coerceIn(0.25f, 0.88f)
                        _rmsDb.value = level
                        _audioSpectrum.value = deriveSpectrumFromScalar(level, phaseSeed = frame)
                    }

                    override fun onAudioAvailable(utteranceId: String?, audio: ByteArray?) {
                        if (utteranceId != null && utteranceId.startsWith("SYNTH_")) return
                        if (audio != null && audio.size >= 2) {
                            val (rms, bands) = GhostNeuralTtsClient.computePcmMetrics(audio, 0, audio.size, 12)
                            _rmsDb.value = rms
                            _audioSpectrum.value = bands
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null) {
                            pendingSynthUtterances.remove(utteranceId)?.complete(true)
                            if (utteranceId.startsWith("SYNTH_")) return
                        }
                        if (utteranceId == null || utteranceId.endsWith("_FINAL")) {
                            mainScope.launch { onSpeechCompleted() }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId != null) {
                            pendingSynthUtterances.remove(utteranceId)?.complete(false)
                            if (utteranceId.startsWith("SYNTH_")) return
                        }
                        if (utteranceId == null || utteranceId.endsWith("_FINAL")) {
                            mainScope.launch {
                                reportTtsFailure("Android Text-to-Speech playback failed on this device.")
                            }
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId != null) {
                            pendingSynthUtterances.remove(utteranceId)?.complete(false)
                            if (utteranceId.startsWith("SYNTH_")) return
                        }
                        if (utteranceId == null || utteranceId.endsWith("_FINAL")) {
                            mainScope.launch {
                                reportTtsFailure("Android Text-to-Speech playback error ($errorCode).")
                            }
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
                val queued = pendingSpeechAfterTtsInit
                pendingSpeechAfterTtsInit = null
                if (!queued.isNullOrBlank()) {
                    speakWithAndroidTtsProsody(queued, interruptPrevious = true)
                }
            } else {
                _ttsReady.value = false
                pendingSpeechAfterTtsInit = null
                val hadPendingSpeech = _isSpeaking.value || isPreparingSpeech
                _ttsStatusDetail.value = "Text-to-Speech engine unavailable (init status $status)."
                if (hadPendingSpeech) {
                    reportTtsFailure("Text-to-Speech engine failed to initialize on this device (status $status).")
                } else {
                    _voiceError.value = "Android Text-to-Speech engine unavailable on this device."
                }
                Log.e(TAG, "TTS init failed with status=$status")
            }
        }
    }

    private fun reportTtsFailure(reason: String) {
        _voiceError.value = reason
        _ttsStatusDetail.value = reason
        Log.e(TAG, reason)
        onSpeechCompleted(preserveErrorState = !_isHandsFreeActive.value)
    }

    private fun onSpeechCompleted(preserveErrorState: Boolean = false) {
        ttsTimeoutJob?.cancel()
        ttsTimeoutJob = null
        isPreparingSpeech = false
        _isSpeaking.value = false
        _rmsDb.value = 0f
        _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
        if (canArmRecognizer(
                isHandsFreeActive = _isHandsFreeActive.value,
                isHandsFreePaused = _isHandsFreePaused.value,
                isSpeaking = false,
                isPreparingSpeech = false,
                isProcessingResponse = isProcessingResponse,
                isListening = _isListening.value
            )
        ) {
            scheduleHandsFreeRearm(delayMs = 550L)
        } else if (!_isListening.value && !isProcessingResponse) {
            _voiceLoopState.value = when {
                preserveErrorState -> VoiceLoopState.ERROR
                _isHandsFreePaused.value -> VoiceLoopState.PAUSED
                hasEverStopped -> VoiceLoopState.STOPPED
                else -> VoiceLoopState.IDLE
            }
        }
    }

    fun markThinking() {
        isProcessingResponse = true
        handsFreeRearmJob?.cancel()
        if (!_isListening.value && !_isSpeaking.value && !isPreparingSpeech) {
            _voiceLoopState.value = VoiceLoopState.THINKING
        }
    }

    fun markProcessing() = markThinking()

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
            (lang == "en" || lang == "ur" || lang == "hi") && !isLikelyFemaleVoice(voice)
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
            LanguageMode.HINDI -> Locale("hi", "IN")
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
        if (clean.isEmpty()) {
            notifyHandsFreeCycleCompleteWithoutSpeech()
            return
        }

        val now = System.currentTimeMillis()
        if (clean == lastSpokenText && (now - lastSpokenAtMs) < 2500L && (_isSpeaking.value || isPreparingSpeech || (now - lastSpokenAtMs) < 1500L)) {
            Log.d(TAG, "Skipped duplicate spoken reply within dedup window.")
            if (!_isSpeaking.value && !isPreparingSpeech) {
                notifyHandsFreeCycleCompleteWithoutSpeech()
            }
            return
        }
        lastSpokenText = clean
        lastSpokenAtMs = now
        isProcessingResponse = false

        if (interruptPrevious) {
            interruptSpeakingInternal(rearmHandsFreeAfter = false)
        }

        // Stop recognition immediately and block any re-arm before audio synthesis or playback starts
        isPreparingSpeech = true
        _isSpeaking.value = true
        handsFreeRearmJob?.cancel()
        activeTurnToken++
        stopRecognizerInternal(keepHandsFreeActive = true)

        if (neuralVoiceEnabled && hasActiveNetwork()) {
            _voiceLoopState.value = VoiceLoopState.SPEAKING
            neuralSpeakJob = ioScope.launch {
                val res = neuralTts.synthesizeAndPlay(
                    text = clean.take(1800),
                    languageMode = currentLanguageMode,
                    voiceName = geminiNeuralVoiceName,
                    speechRate = currentRate,
                    onStart = {
                        mainScope.launch {
                            isPreparingSpeech = false
                            _ttsBackendMode.value = TtsBackendMode.GEMINI_NEURAL
                            _ttsStatusDetail.value = "Speaking with Gemini Neural Male Voice ($geminiNeuralVoiceName)."
                            _isSpeaking.value = true
                            _voiceLoopState.value = VoiceLoopState.SPEAKING
                        }
                    },
                    onAmplitude = { amp ->
                        _rmsDb.value = amp
                    },
                    onSpectrum = { bands ->
                        _audioSpectrum.value = bands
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
            "On-device Android TTS active (prosody-paced audio-reactive playback)."
        } else {
            "Offline — using on-device Android TTS fallback (audio-reactive prosody)."
        }
        speakWithAndroidTtsProsody(clean, interruptPrevious)
    }

    private fun speakWithAndroidTtsProsody(clean: String, interruptPrevious: Boolean) {
        val engine = tts
        if (engine == null) {
            reportTtsFailure("Android Text-to-Speech engine is unavailable.")
            return
        }
        if (!_ttsReady.value) {
            pendingSpeechAfterTtsInit = clean
            _isSpeaking.value = true
            isPreparingSpeech = true
            _voiceLoopState.value = VoiceLoopState.SPEAKING
            ttsTimeoutJob?.cancel()
            ttsTimeoutJob = mainScope.launch {
                delay(4000L)
                if (!_ttsReady.value && pendingSpeechAfterTtsInit != null) {
                    pendingSpeechAfterTtsInit = null
                    reportTtsFailure("Text-to-Speech engine did not finish initializing on this device.")
                }
            }
            return
        }

        val chunks = segmentForProsody(clean.take(3600))
        if (chunks.isEmpty()) {
            onSpeechCompleted()
            return
        }

        if (interruptPrevious) {
            androidSpeakJob?.cancel()
            neuralTts.stopPlayback()
            engine.stop()
        }

        isPreparingSpeech = false
        _isSpeaking.value = true
        _voiceLoopState.value = VoiceLoopState.SPEAKING

        androidSpeakJob = ioScope.launch {
            var completedViaSynth = true
            for ((idx, chunk) in chunks.withIndex()) {
                if (!_isSpeaking.value) {
                    completedViaSynth = false
                    break
                }
                val pitch = (currentPitch * chunk.pitchMultiplier).coerceIn(0.55f, 0.90f)
                val rate = (currentRate * chunk.rateMultiplier).coerceIn(0.70f, 1.30f)
                val synthFile = File(appContext.cacheDir, "ghost_tts_${UUID.randomUUID()}.wav")
                val uttId = "SYNTH_${UUID.randomUUID()}"
                val doneSignal = CompletableDeferred<Boolean>()
                pendingSynthUtterances[uttId] = doneSignal
                try {
                    engine.setPitch(pitch)
                    engine.setSpeechRate(rate)
                    val code = engine.synthesizeToFile(chunk.text, null, synthFile, uttId)
                    if (code != TextToSpeech.SUCCESS) {
                        pendingSynthUtterances.remove(uttId)
                        completedViaSynth = false
                        break
                    }
                    val ok = withTimeoutOrNull(2600L) { doneSignal.await() } ?: false
                    if (!ok || !synthFile.exists() || synthFile.length() <= 44L) {
                        completedViaSynth = false
                        break
                    }
                    val rawBytes = synthFile.readBytes()
                    val (pcm, sampleRate) = GhostNeuralTtsClient.normalizeAudioToPcm16(rawBytes, "audio/wav")
                    neuralTts.playPcm16MonoBlocking(
                        pcmBytes = pcm,
                        sampleRateHz = sampleRate,
                        onAmplitude = { _rmsDb.value = it },
                        onSpectrum = { _audioSpectrum.value = it }
                    )
                    if (chunk.pauseAfterMs > 0L && idx < chunks.lastIndex && _isSpeaking.value) {
                        _rmsDb.value = 0f
                        _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
                        delay(chunk.pauseAfterMs)
                    }
                } catch (_: Exception) {
                    completedViaSynth = false
                    break
                } finally {
                    pendingSynthUtterances.remove(uttId)
                    runCatching { synthFile.delete() }
                }
            }

            if (completedViaSynth) {
                mainScope.launch { onSpeechCompleted() }
            } else if (_isSpeaking.value) {
                // Direct fallback to TextToSpeech.speak driven by onRangeStart / onAudioAvailable
                mainScope.launch {
                    speakViaDirectSystemTts(engine, chunks, clean.length, interruptPrevious = true)
                }
            }
        }
    }

    private fun speakViaDirectSystemTts(
        engine: TextToSpeech,
        chunks: List<ProsodyChunk>,
        totalChars: Int,
        interruptPrevious: Boolean
    ) {
        if (interruptPrevious) engine.stop()
        var enqueuedOk = true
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
            val code = engine.speak(chunk.text, queueMode, null, uttId)
            if (code == TextToSpeech.ERROR) {
                enqueuedOk = false
            }

            if (chunk.pauseAfterMs > 0L) {
                val pauseId = if (isLast) "${UUID.randomUUID()}_FINAL" else UUID.randomUUID().toString()
                engine.playSilentUtterance(chunk.pauseAfterMs, TextToSpeech.QUEUE_ADD, pauseId)
            }
        }
        if (!enqueuedOk) {
            reportTtsFailure("Android Text-to-Speech rejected speech playback.")
        } else {
            // Safety watchdog so hands-free never deadlocks in SPEAKING if an OEM engine drops onDone
            ttsTimeoutJob?.cancel()
            val expectedTimeoutMs = (4_500L + (totalChars * 140L)).coerceIn(6_000L, 45_000L)
            ttsTimeoutJob = mainScope.launch {
                delay(expectedTimeoutMs)
                if (_isSpeaking.value) {
                    Log.w(TAG, "Direct TTS completion watchdog elapsed after ${expectedTimeoutMs}ms; unlocking hands-free loop.")
                    onSpeechCompleted()
                }
            }
        }
    }

    fun interruptSpeaking() {
        interruptSpeakingInternal(rearmHandsFreeAfter = true)
    }

    private fun interruptSpeakingInternal(rearmHandsFreeAfter: Boolean) {
        ttsTimeoutJob?.cancel()
        ttsTimeoutJob = null
        pendingSpeechAfterTtsInit = null
        neuralSpeakJob?.cancel()
        neuralSpeakJob = null
        androidSpeakJob?.cancel()
        androidSpeakJob = null
        pendingSynthUtterances.values.forEach { it.complete(false) }
        pendingSynthUtterances.clear()
        neuralTts.stopPlayback()
        try {
            tts?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping TTS: ${e.message}")
        } finally {
            isPreparingSpeech = false
            _isSpeaking.value = false
            _rmsDb.value = 0f
            _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
            if (rearmHandsFreeAfter &&
                canArmRecognizer(
                    isHandsFreeActive = _isHandsFreeActive.value,
                    isHandsFreePaused = _isHandsFreePaused.value,
                    isSpeaking = false,
                    isPreparingSpeech = false,
                    isProcessingResponse = isProcessingResponse,
                    isListening = _isListening.value
                )
            ) {
                scheduleHandsFreeRearm(650L)
            } else if (rearmHandsFreeAfter && !_isListening.value && !isProcessingResponse) {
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
        hasEverStopped = false
        isProcessingResponse = false
        consecutiveSilentTurns = 0
        consecutiveWakeMisses = 0
        urduLocaleFallbackUsed = false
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

        hasEverStopped = false
        _isHandsFreeActive.value = true
        _isHandsFreePaused.value = false
        isProcessingResponse = false
        consecutiveSilentTurns = 0
        consecutiveWakeMisses = 0
        urduLocaleFallbackUsed = false
        _voiceError.value = null
        handsFreeRearmJob?.cancel()

        beginRecognizerTurn(
            languageMode = languageMode,
            onFinalResult = { spoken -> handleHandsFreeUtterance(spoken) },
            onError = onError
        )
    }

    fun pauseHandsFree() {
        activeTurnToken++
        isProcessingResponse = false
        handsFreeRearmJob?.cancel()
        if (_isHandsFreeActive.value) {
            _isHandsFreePaused.value = true
        }
        stopRecognizerInternal(keepHandsFreeActive = true)
        _voiceLoopState.value = VoiceLoopState.PAUSED
    }

    fun stopHandsFreeLoop() {
        activeTurnToken++
        hasEverStopped = true
        isProcessingResponse = false
        consecutiveSilentTurns = 0
        consecutiveWakeMisses = 0
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        handsFreeOnCommand = null
        handsFreeOnError = null
        stopRecognizerInternal(keepHandsFreeActive = false)
        interruptSpeakingInternal(rearmHandsFreeAfter = false)
        _voiceLoopState.value = VoiceLoopState.STOPPED
    }

    fun stopHandsFreeListeningAndKeepVoiceConfirmation() {
        activeTurnToken++
        hasEverStopped = true
        consecutiveSilentTurns = 0
        consecutiveWakeMisses = 0
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        handsFreeOnCommand = null
        handsFreeOnError = null
        stopRecognizerInternal(keepHandsFreeActive = false)
    }

    private fun handleHandsFreeUtterance(spoken: String) {
        consecutiveSilentTurns = 0
        val extracted = extractCommandIfWakeWordMatches(
            spoken = spoken,
            wakeWord = handsFreeWakeWord,
            requireWakeWord = handsFreeRequireWakeWord
        )
        if (extracted == null) {
            consecutiveWakeMisses++
            if (_isHandsFreeActive.value && !_isHandsFreePaused.value) {
                scheduleHandsFreeRearm(750L)
            }
            return
        }
        consecutiveWakeMisses = 0
        isProcessingResponse = true
        handsFreeRearmJob?.cancel()
        _voiceLoopState.value = VoiceLoopState.THINKING
        handsFreeOnCommand?.invoke(extracted)
        // Re-arming NEVER happens here on a blind timer.
        // Either onSpeechCompleted() re-arms after voice reply finishes, or
        // notifyHandsFreeCycleCompleteWithoutSpeech() re-arms when a silent/error cycle completes.
    }

    fun notifyHandsFreeCycleCompleteWithoutSpeech() {
        isProcessingResponse = false
        if (canArmRecognizer(
                isHandsFreeActive = _isHandsFreeActive.value,
                isHandsFreePaused = _isHandsFreePaused.value,
                isSpeaking = _isSpeaking.value,
                isPreparingSpeech = isPreparingSpeech,
                isProcessingResponse = false,
                isListening = _isListening.value
            )
        ) {
            scheduleHandsFreeRearm(650L)
        } else if (!_isHandsFreeActive.value && !_isSpeaking.value && !isPreparingSpeech && !_isListening.value) {
            _voiceLoopState.value = if (hasEverStopped) VoiceLoopState.STOPPED else VoiceLoopState.IDLE
        }
    }

    internal fun simulateRecognizerErrorForTest(errorCode: Int) {
        handleRecognizerErrorInternal(
            error = errorCode,
            languageMode = currentLanguageMode,
            onError = { handsFreeOnError?.invoke(it) },
            suppressActualRecognizerRestart = true
        )
    }

    internal fun simulateRecognizerResultForTest(text: String) {
        consecutiveSilentTurns = 0
        _isListening.value = false
        _partialTranscript.value = text
        if (text.isNotBlank()) {
            handleHandsFreeUtterance(text)
        }
    }

    private fun scheduleHandsFreeRearm(delayMs: Long) {
        handsFreeRearmJob?.cancel()
        if (!_isHandsFreeActive.value || _isHandsFreePaused.value) return
        handsFreeRearmJob = mainScope.launch {
            delay(delayMs)
            if (canArmRecognizer(
                    isHandsFreeActive = _isHandsFreeActive.value,
                    isHandsFreePaused = _isHandsFreePaused.value,
                    isSpeaking = _isSpeaking.value,
                    isPreparingSpeech = isPreparingSpeech,
                    isProcessingResponse = isProcessingResponse,
                    isListening = _isListening.value
                )
            ) {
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
        onError: (String) -> Unit,
        overrideLanguageTag: String? = null
    ) {
        val startOnMain = {
            if (_isHandsFreeActive.value && _isHandsFreePaused.value) {
                // Never start recognizer while paused
            } else if (isProcessingResponse) {
                Log.d(TAG, "Recognizer start suppressed: response processing active.")
            } else if (_isSpeaking.value || isPreparingSpeech) {
                if (!_isHandsFreeActive.value) {
                    interruptSpeakingInternal(rearmHandsFreeAfter = false)
                } else {
                    Log.d(TAG, "Recognizer start deferred: TTS currently speaking.")
                }
            } else if (_isListening.value && speechRecognizer != null) {
                Log.d(TAG, "Recognizer already listening; ignored duplicate start.")
            } else {
                startFreshRecognizer(languageMode, onFinalResult, onError, overrideLanguageTag)
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            startOnMain()
        } else {
            mainScope.launch { startOnMain() }
        }
    }

    private fun startFreshRecognizer(
        languageMode: LanguageMode,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit,
        overrideLanguageTag: String?
    ) {
        _voiceError.value = null
        _partialTranscript.value = ""

        val isAvailable = speechAvailabilityOverride ?: SpeechRecognizer.isRecognitionAvailable(appContext)
        if (!isAvailable) {
            val msg = "Speech recognition service is not available on this device."
            _voiceError.value = msg
            _voiceLoopState.value = VoiceLoopState.ERROR
            _isHandsFreeActive.value = false
            onError(msg)
            return
        }

        val turnToken = ++activeTurnToken
        try {
            try {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            }
            speechRecognizer = null

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (turnToken != activeTurnToken) return
                    _isListening.value = true
                    _voiceLoopState.value = VoiceLoopState.LISTENING
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    if (turnToken != activeTurnToken) return
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _rmsDb.value = normalized
                    _audioSpectrum.value = deriveSpectrumFromScalar(normalized, phaseSeed = (normalized * 100f).toInt())
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (turnToken != activeTurnToken) return
                    _isListening.value = false
                    _rmsDb.value = 0f
                    _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
                }

                override fun onError(error: Int) {
                    if (turnToken != activeTurnToken) return
                    handleRecognizerErrorInternal(
                        error = error,
                        languageMode = languageMode,
                        onError = onError,
                        suppressActualRecognizerRestart = false
                    )
                }

                override fun onResults(results: Bundle?) {
                    if (turnToken != activeTurnToken) return
                    _isListening.value = false
                    _rmsDb.value = 0f
                    _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull().orEmpty().trim()
                    _partialTranscript.value = text
                    if (text.isNotEmpty()) {
                        consecutiveSilentTurns = 0
                        _voiceLoopState.value = VoiceLoopState.THINKING
                        onFinalResult(text)
                    } else {
                        handleRecognizerErrorInternal(
                            error = SpeechRecognizer.ERROR_NO_MATCH,
                            languageMode = languageMode,
                            onError = onError,
                            suppressActualRecognizerRestart = false
                        )
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (turnToken != activeTurnToken) return
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull().orEmpty()
                    if (text.isNotEmpty()) {
                        _partialTranscript.value = text
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val langTag = overrideLanguageTag ?: when (languageMode) {
                LanguageMode.URDU -> "ur-PK"
                LanguageMode.ROMAN_URDU -> "en-PK"
                LanguageMode.HINDI -> "hi-IN"
                LanguageMode.ENGLISH -> "en-US"
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            }
            recognizer.startListening(intent)
            _isListening.value = true
            _voiceLoopState.value = VoiceLoopState.LISTENING
        } catch (e: Exception) {
            _isListening.value = false
            val msg = e.localizedMessage ?: "Failed to start microphone recognition."
            _voiceError.value = msg
            _voiceLoopState.value = VoiceLoopState.ERROR
            _isHandsFreeActive.value = false
            onError(msg)
        }
    }

    private fun handleRecognizerErrorInternal(
        error: Int,
        languageMode: LanguageMode,
        onError: (String) -> Unit,
        suppressActualRecognizerRestart: Boolean
    ) {
        _isListening.value = false
        _rmsDb.value = 0f

        val isSilenceLike = error == SpeechRecognizer.ERROR_NO_MATCH ||
            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        if (isSilenceLike) {
            consecutiveSilentTurns++
        }

        val decision = resolveRecognizerErrorDecision(
            errorCode = error,
            isHandsFreeActive = _isHandsFreeActive.value,
            isHandsFreePaused = _isHandsFreePaused.value,
            consecutiveSilentTurnsAfterError = consecutiveSilentTurns,
            languageMode = languageMode,
            localeFallbackAlreadyUsed = urduLocaleFallbackUsed
        )

        when (decision) {
            HandsFreeErrorDecision.RETRY_FALLBACK_LOCALE -> {
                urduLocaleFallbackUsed = true
                if (!suppressActualRecognizerRestart) {
                    beginRecognizerTurn(
                        languageMode = languageMode,
                        onFinalResult = { spoken ->
                            if (_isHandsFreeActive.value) handleHandsFreeUtterance(spoken) else handsFreeOnCommand?.invoke(spoken)
                        },
                        onError = onError,
                        overrideLanguageTag = "en-PK"
                    )
                }
            }
            HandsFreeErrorDecision.REARM_AFTER_BACKOFF -> {
                val backoffMs = when {
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 900L
                    consecutiveSilentTurns > 3 -> 1400L
                    else -> 650L
                }
                if (!suppressActualRecognizerRestart) {
                    scheduleHandsFreeRearm(backoffMs)
                }
            }
            HandsFreeErrorDecision.PAUSE_AFTER_SILENCE -> {
                handsFreeRearmJob?.cancel()
                _isHandsFreePaused.value = true
                _voiceLoopState.value = VoiceLoopState.PAUSED
                _voiceError.value = null
                try {
                    speechRecognizer?.destroy()
                } catch (_: Exception) {
                }
                speechRecognizer = null
            }
            HandsFreeErrorDecision.STOP_ON_FATAL_ERROR -> {
                val msg = mapSpeechError(error)
                handsFreeRearmJob?.cancel()
                _isHandsFreeActive.value = false
                _isHandsFreePaused.value = false
                _voiceError.value = msg
                _voiceLoopState.value = VoiceLoopState.ERROR
                onError(msg)
            }
            HandsFreeErrorDecision.IDLE_SINGLE_TURN -> {
                if (!isSilenceLike) {
                    val msg = mapSpeechError(error)
                    _voiceError.value = msg
                    _voiceLoopState.value = VoiceLoopState.ERROR
                    onError(msg)
                } else {
                    _voiceLoopState.value = VoiceLoopState.IDLE
                }
            }
        }
    }

    fun stopListening() {
        activeTurnToken++
        isProcessingResponse = false
        consecutiveSilentTurns = 0
        consecutiveWakeMisses = 0
        _isHandsFreeActive.value = false
        _isHandsFreePaused.value = false
        handsFreeRearmJob?.cancel()
        stopRecognizerInternal(keepHandsFreeActive = false)
    }

    private fun stopRecognizerInternal(keepHandsFreeActive: Boolean) {
        val stopOnMain = {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            } finally {
                speechRecognizer = null
                _isListening.value = false
                _rmsDb.value = 0f
                if (!_isSpeaking.value) {
                    _audioSpectrum.value = GhostNeuralTtsClient.ZERO_SPECTRUM
                }
                if (!keepHandsFreeActive && !_isSpeaking.value && !isPreparingSpeech && !isProcessingResponse) {
                    _voiceLoopState.value = if (hasEverStopped) VoiceLoopState.STOPPED else VoiceLoopState.IDLE
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopOnMain()
        } else {
            mainScope.launch { stopOnMain() }
        }
    }

    fun release() {
        activeTurnToken++
        handsFreeRearmJob?.cancel()
        ttsTimeoutJob?.cancel()
        neuralSpeakJob?.cancel()
        androidSpeakJob?.cancel()
        pendingSynthUtterances.values.forEach { it.complete(false) }
        pendingSynthUtterances.clear()
        neuralTts.stopPlayback()
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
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
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Speech recognition language pack unavailable on device."
        else -> "Speech recognition error ($code)."
    }

    companion object {
        internal const val MAX_CONSECUTIVE_SILENT_TURNS = 1
        internal const val MAX_WAKE_WORD_MISSES_BEFORE_PAUSE = 2

        internal fun deriveSpectrumFromScalar(level: Float, phaseSeed: Int = 0): List<Float> {
            val clamped = level.coerceIn(0f, 1f)
            if (clamped <= 0.01f) return GhostNeuralTtsClient.ZERO_SPECTRUM
            return List(12) { idx ->
                val centerWeight = 1f - (kotlin.math.abs(idx - 5.5f) / 7.5f)
                val ripple = 0.72f + 0.28f * kotlin.math.abs(kotlin.math.sin((idx * 0.65f) + (phaseSeed * 0.35f)))
                (clamped * centerWeight * ripple).coerceIn(0.04f, 1f)
            }
        }

        internal fun canArmRecognizer(
            isHandsFreeActive: Boolean,
            isHandsFreePaused: Boolean,
            isSpeaking: Boolean,
            isPreparingSpeech: Boolean,
            isProcessingResponse: Boolean,
            isListening: Boolean
        ): Boolean {
            return isHandsFreeActive &&
                !isHandsFreePaused &&
                !isSpeaking &&
                !isPreparingSpeech &&
                !isProcessingResponse &&
                !isListening
        }

        internal fun resolveRecognizerErrorDecision(
            errorCode: Int,
            isHandsFreeActive: Boolean,
            isHandsFreePaused: Boolean,
            consecutiveSilentTurnsAfterError: Int,
            languageMode: LanguageMode,
            localeFallbackAlreadyUsed: Boolean
        ): HandsFreeErrorDecision {
            val isLocaleError = errorCode == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
            if (isLocaleError &&
                (languageMode == LanguageMode.URDU || languageMode == LanguageMode.HINDI) &&
                !localeFallbackAlreadyUsed
            ) {
                return HandsFreeErrorDecision.RETRY_FALLBACK_LOCALE
            }
            if (!isHandsFreeActive) {
                return HandsFreeErrorDecision.IDLE_SINGLE_TURN
            }
            if (isHandsFreePaused) {
                return HandsFreeErrorDecision.PAUSE_AFTER_SILENCE
            }
            if (errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                errorCode == SpeechRecognizer.ERROR_AUDIO ||
                errorCode == SpeechRecognizer.ERROR_CLIENT ||
                errorCode == SpeechRecognizer.ERROR_NETWORK ||
                errorCode == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                errorCode == SpeechRecognizer.ERROR_SERVER ||
                isLocaleError
            ) {
                return HandsFreeErrorDecision.STOP_ON_FATAL_ERROR
            }
            if (errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
                errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                errorCode == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            ) {
                // Continuous hands-free mode keeps listening automatically without trapping user on a Resume button.
                return HandsFreeErrorDecision.REARM_AFTER_BACKOFF
            }
            return HandsFreeErrorDecision.REARM_AFTER_BACKOFF
        }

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
