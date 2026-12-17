package com.example.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.GhostAiRepository
import com.example.ai.GhostPersonaFormatter
import com.example.ai.NaturalNameThrottler
import com.example.automation.CommandIntent
import com.example.automation.GhostCommandInterpreter
import com.example.automation.PhoneControlEngine
import com.example.data.preferences.GhostPreferencesRepository
import com.example.data.preferences.LanguageMode
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class GhostVoiceService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeBgRequestJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var voiceEngine: GhostVoiceEngine? = null
    private var aiRepo: GhostAiRepository? = null
    private var prefsRepo: GhostPreferencesRepository? = null
    private var phoneControl: PhoneControlEngine? = null
    private val nameThrottler = NaturalNameThrottler()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        prefsRepo = GhostPreferencesRepository(this)
        aiRepo = GhostAiRepository(this)
        phoneControl = PhoneControlEngine(this)
        voiceEngine = GhostVoiceEngine(this)

        serviceScope.launch {
            voiceEngine?.voiceLoopState?.collectLatest { loop ->
                if (!GhostCompanionBus.hasRegisteredHandler()) {
                    when (loop) {
                        VoiceLoopState.LISTENING ->
                            GhostCompanionBus.updateState(CompanionOrbState.LISTENING, "Hands-free listening...")
                        VoiceLoopState.PAUSED ->
                            GhostCompanionBus.updateState(CompanionOrbState.PAUSED, "Hands-free paused")
                        VoiceLoopState.PROCESSING ->
                            GhostCompanionBus.updateState(CompanionOrbState.THINKING, "Processing...")
                        VoiceLoopState.SPEAKING ->
                            GhostCompanionBus.updateState(CompanionOrbState.SPEAKING, "Speaking...")
                        VoiceLoopState.ERROR -> Unit
                        VoiceLoopState.IDLE ->
                            GhostCompanionBus.updateState(CompanionOrbState.IDLE, "Ready • Tap orb for controls")
                    }
                }
            }
        }

        serviceScope.launch {
            voiceEngine?.rmsDb?.collectLatest { rms ->
                if (!GhostCompanionBus.hasRegisteredHandler()) {
                    GhostCompanionBus.updateRms(rms)
                }
            }
        }

        serviceScope.launch {
            GhostCompanionBus.orbState.collectLatest {
                updateNotificationIfRunning()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val wakeWordExtra = intent?.getStringExtra(EXTRA_WAKE_WORD)?.takeIf { it.isNotBlank() }
        val wakeWord = wakeWordExtra ?: _activeWakeWord.value

        when (intent?.action) {
            ACTION_STOP -> {
                if (GhostCompanionBus.hasRegisteredHandler()) {
                    GhostCompanionBus.dispatchStopListening(this)
                }
                stopHandsFree()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                _isPaused.value = true
                if (GhostCompanionBus.hasRegisteredHandler()) {
                    GhostCompanionBus.dispatchPauseListening(this)
                } else {
                    voiceEngine?.pauseHandsFree()
                    GhostCompanionBus.updateState(CompanionOrbState.PAUSED, "Hands-free paused")
                }
                ensureForeground(wakeWord)
                return START_STICKY
            }
            ACTION_RESUME -> {
                _isPaused.value = false
                ensureForeground(wakeWord)
                if (GhostCompanionBus.hasRegisteredHandler()) {
                    GhostCompanionBus.dispatchResumeListening(this)
                } else {
                    startBackgroundHandsFreeLoop()
                }
                return START_STICKY
            }
            ACTION_TRIGGER_LISTEN -> {
                val launch = Intent(this, MainActivity::class.java).apply {
                    action = "com.example.action.VOICE"
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(launch)
                ensureForeground(wakeWord)
                return START_STICKY
            }
            ACTION_COMPANION_STOP -> {
                voiceEngine?.stopHandsFreeLoop()
                _isPaused.value = false
                GhostCompanionBus.updateState(CompanionOrbState.IDLE, "Listening stopped")
                ensureForeground(wakeWord)
                return START_STICKY
            }
            ACTION_COMPANION_LISTEN -> {
                _isPaused.value = false
                ensureForeground(wakeWord)
                startBackgroundHandsFreeLoop()
                return START_STICKY
            }
            ACTION_FOREGROUND_KEEPALIVE -> {
                _isPaused.value = false
                ensureForeground(wakeWord)
                return START_STICKY
            }
        }

        // Default ACTION_START (or system STICKY restart)
        _isPaused.value = false
        ensureForeground(wakeWord)
        if (!GhostCompanionBus.hasRegisteredHandler()) {
            startBackgroundHandsFreeLoop()
        }
        return START_STICKY
    }

    private fun ensureForeground(wakeWord: String) {
        _activeWakeWord.value = wakeWord
        val notification = buildNotification(wakeWord)

        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && micGranted) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireShortWakeLock()
        _isRunning.value = true
    }

    private fun startBackgroundHandsFreeLoop() {
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            GhostCompanionBus.updateState(
                CompanionOrbState.ERROR,
                status = "Microphone denied",
                error = "Microphone permission is required. Open Permission Center to grant RECORD_AUDIO."
            )
            return
        }
        if (GhostCompanionBus.isMicMuted.value) {
            GhostCompanionBus.updateState(
                CompanionOrbState.PAUSED,
                status = "Microphone muted",
                error = "Unmute microphone to resume listening."
            )
            return
        }

        val engine = voiceEngine ?: return
        serviceScope.launch {
            val cfg = prefsRepo?.getSettingsOnce()
            val lang = cfg?.languageMode ?: LanguageMode.ENGLISH
            val wakeWord = (cfg?.wakeWord ?: _activeWakeWord.value).ifBlank { "Hey Ghost" }
            val requireWake = cfg?.wakeWordRequiredInHandsFree ?: false

            val customUserName = cfg?.userNickname.orEmpty()
            GhostCompanionBus.setCustomUserName(this@GhostVoiceService, customUserName)

            _activeWakeWord.value = wakeWord
            engine.applyVoiceConfiguration(
                languageMode = lang,
                pitch = cfg?.voicePitch ?: 0.74f,
                rate = cfg?.voiceRate ?: 0.94f,
                preferredVoiceName = cfg?.preferredMaleVoiceName ?: "",
                geminiVoiceName = cfg?.geminiSpeechVoiceName ?: "Charon",
                enableNeuralVoice = cfg?.neuralVoiceEnabled ?: true
            )
            val listeningBanner = if (requireWake) {
                "Listening for \"$wakeWord\"..."
            } else {
                GhostPersonaFormatter.formatListeningAcknowledgement(customUserName, lang)
            }
            GhostCompanionBus.updateState(
                CompanionOrbState.LISTENING,
                status = listeningBanner
            )
            engine.startHandsFreeLoop(
                languageMode = lang,
                requireWakeWord = requireWake,
                wakeWord = wakeWord,
                onCommandRecognized = { command ->
                    GhostCompanionBus.updateTranscript(command)
                    handleBackgroundSpokenCommand(
                        cleanedCommand = command,
                        modelName = cfg?.aiModel ?: "gemini-4-hydrogen",
                        languageMode = lang,
                        customUserName = customUserName,
                        speakReply = cfg?.autoSpeakReplies ?: true
                    )
                },
                onError = { err ->
                    GhostCompanionBus.updateState(CompanionOrbState.ERROR, "Voice error", err)
                }
            )
        }
    }

    private fun handleBackgroundSpokenCommand(
        cleanedCommand: String,
        modelName: String,
        languageMode: LanguageMode,
        customUserName: String,
        speakReply: Boolean
    ) {
        val parsed = GhostCommandInterpreter.parse(cleanedCommand)
        val pc = phoneControl
        if (parsed !is CommandIntent.GeneralAiQuery && pc != null) {
            val rawMsg = when (parsed) {
                is CommandIntent.VolumeUp -> pc.volumeUp().message
                is CommandIntent.VolumeDown -> pc.volumeDown().message
                is CommandIntent.Mute -> pc.muteVolume().message
                is CommandIntent.Unmute -> pc.unmuteVolume().message
                is CommandIntent.SetBrightness -> pc.setBrightnessPercent(parsed.percent).message
                is CommandIntent.ToggleFlashlight -> pc.toggleFlashlight(parsed.enable).message
                is CommandIntent.OpenApp -> pc.openAppByNameOrPackage(parsed.target).message
                is CommandIntent.OpenCamera -> pc.launchSystemCamera().message
                is CommandIntent.OpenDialer -> pc.launchDialer(parsed.number).message
                is CommandIntent.OpenSettings -> pc.openSettingsPanel(parsed.panel).message
                is CommandIntent.SearchWeb -> pc.openWebSearch(parsed.query).message
                is CommandIntent.SearchYouTube -> pc.openYouTubeSearch(parsed.query).message
                else -> "Open GHOST AI full assistant to complete this action."
            }
            val includeName = nameThrottler.shouldIncludeName(customUserName)
            val localMsg = GhostPersonaFormatter.personalizeCommandOutcome(rawMsg, customUserName, languageMode, includeName)
            GhostCompanionBus.updateReply(localMsg)
            if (speakReply) {
                voiceEngine?.speak(localMsg)
            } else {
                voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
            }
            return
        }

        val repo = aiRepo ?: return
        if (!repo.isOnline.value) {
            val offlineMsg = GhostPersonaFormatter.personalizeCommandOutcome(
                "GHOST AI is offline. Local phone commands work, while Gemini chat requires internet.",
                customUserName,
                languageMode,
                nameThrottler.shouldIncludeName(customUserName)
            )
            GhostCompanionBus.updateReply(offlineMsg)
            if (speakReply) {
                voiceEngine?.speak(offlineMsg)
            } else {
                voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
            }
            return
        }

        activeBgRequestJob?.cancel()
        activeBgRequestJob = serviceScope.launch {
            voiceEngine?.markProcessing()
            GhostCompanionBus.updateState(CompanionOrbState.THINKING, "Processing...")
            try {
                val langRule = when (languageMode) {
                    LanguageMode.ENGLISH -> "Respond concisely in crisp English."
                    LanguageMode.URDU -> "Respond concisely in natural Urdu (اردو script)."
                    LanguageMode.ROMAN_URDU -> "Respond concisely in natural Roman Urdu (e.g., 'Ji ..., abhi karta hoon')."
                }
                val nameRule = GhostPersonaFormatter.buildCustomNameSystemRule(customUserName, languageMode)
                var reply = ""
                repo.streamTextPrompt(
                    modelName = modelName,
                    systemPrompt = "You are GHOST AI, a calm, authoritative, natural male personal assistant. Give concise, emotionally natural spoken responses. $langRule\n$nameRule",
                    prompt = cleanedCommand
                ).collect { acc -> reply = acc }
                val cleanReply = reply.trim()
                if (cleanReply.isEmpty()) {
                    GhostCompanionBus.updateState(
                        CompanionOrbState.ERROR,
                        status = "Gemini error",
                        error = "Gemini returned an empty voice response."
                    )
                    voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
                    return@launch
                }
                if (customUserName.isNotBlank() && cleanReply.contains(customUserName, ignoreCase = true)) {
                    nameThrottler.recordExternalNamedReply()
                }
                GhostCompanionBus.updateReply(cleanReply)
                if (speakReply) {
                    voiceEngine?.speak(cleanReply)
                } else {
                    voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
                throw e
            } catch (e: Exception) {
                GhostCompanionBus.updateState(
                    CompanionOrbState.ERROR,
                    status = "Gemini error",
                    error = GhostAiRepository.formatFriendlyError(e)
                )
                voiceEngine?.notifyHandsFreeCycleCompleteWithoutSpeech()
            }
        }
    }

    private fun acquireShortWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GhostAI::VoiceServiceLock")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(10 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopHandsFree() {
        activeBgRequestJob?.cancel()
        _isRunning.value = false
        _isPaused.value = false
        voiceEngine?.stopHandsFreeLoop()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        _isRunning.value = false
        _isPaused.value = false
        serviceScope.cancel()
        voiceEngine?.release()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "GHOST Voice Active Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Transparent indicator while GHOST AI hands-free voice listener is active."
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotificationIfRunning() {
        if (!_isRunning.value) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification(_activeWakeWord.value))
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(wakeWord: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java).apply {
                action = "com.example.action.VOICE"
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, GhostVoiceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val orbState = GhostCompanionBus.orbState.value
        val paused = _isPaused.value || orbState == CompanionOrbState.PAUSED

        val pauseOrResumeIntent = PendingIntent.getService(
            this,
            104,
            Intent(this, GhostVoiceService::class.java).apply {
                action = if (paused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (orbState) {
            CompanionOrbState.LISTENING -> "GHOST Hands-Free Listening"
            CompanionOrbState.PAUSED -> "GHOST Voice Paused"
            CompanionOrbState.THINKING -> "GHOST Processing Command..."
            CompanionOrbState.SPEAKING -> "GHOST Speaking..."
            CompanionOrbState.ERROR -> "GHOST Voice Needs Attention"
            CompanionOrbState.IDLE -> "GHOST Hands-Free Ready"
        }

        val subtitle = when {
            paused -> "Microphone paused • Tap Resume or Stop"
            else -> "Wake word: \"$wakeWord\" • Transparent mic mode"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ghost_notification)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.ghost_official_logo))
            .setColor(0xFFFF173D.toInt())
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, if (paused) "Resume" else "Pause", pauseOrResumeIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ghost_voice_service_channel"
        private const val NOTIFICATION_ID = 4001
        const val ACTION_START = "com.example.voice.START"
        const val ACTION_FOREGROUND_KEEPALIVE = "com.example.voice.KEEPALIVE"
        const val ACTION_PAUSE = "com.example.voice.PAUSE"
        const val ACTION_RESUME = "com.example.voice.RESUME"
        const val ACTION_STOP = "com.example.voice.STOP"
        const val ACTION_TRIGGER_LISTEN = "com.example.voice.LISTEN"
        const val ACTION_COMPANION_LISTEN = "com.example.voice.COMPANION_LISTEN"
        const val ACTION_COMPANION_STOP = "com.example.voice.COMPANION_STOP"
        const val EXTRA_WAKE_WORD = "extra_wake_word"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isPaused = MutableStateFlow(false)
        val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

        private val _activeWakeWord = MutableStateFlow("Hey Ghost")
        val activeWakeWord: StateFlow<String> = _activeWakeWord.asStateFlow()

        fun start(context: Context, wakeWord: String, keepAliveOnly: Boolean = false) {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = if (keepAliveOnly) ACTION_FOREGROUND_KEEPALIVE else ACTION_START
                putExtra(EXTRA_WAKE_WORD, wakeWord)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pause(context: Context) {
            context.startService(Intent(context, GhostVoiceService::class.java).apply {
                action = ACTION_PAUSE
            })
        }

        fun resume(context: Context, wakeWord: String) {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = ACTION_RESUME
                putExtra(EXTRA_WAKE_WORD, wakeWord)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, GhostVoiceService::class.java).apply {
                action = ACTION_STOP
            })
        }
    }
}
