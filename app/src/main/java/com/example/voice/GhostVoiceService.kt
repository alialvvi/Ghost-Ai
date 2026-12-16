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
import com.example.automation.CommandIntent
import com.example.automation.GhostCommandInterpreter
import com.example.automation.PhoneControlEngine
import com.example.data.preferences.GhostPreferencesRepository
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class GhostVoiceService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var wakeLock: PowerManager.WakeLock? = null
    private var voiceEngine: GhostVoiceEngine? = null
    private var aiRepo: GhostAiRepository? = null
    private var prefsRepo: GhostPreferencesRepository? = null
    private var phoneControl: PhoneControlEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        prefsRepo = GhostPreferencesRepository(this)
        aiRepo = GhostAiRepository(this)
        phoneControl = PhoneControlEngine(this)
        voiceEngine = GhostVoiceEngine(this)

        serviceScope.launch {
            voiceEngine?.isSpeaking?.collectLatest { speaking ->
                if (speaking) {
                    GhostCompanionBus.updateState(CompanionOrbState.SPEAKING, "Speaking...")
                } else if (GhostCompanionBus.orbState.value == CompanionOrbState.SPEAKING) {
                    GhostCompanionBus.updateState(CompanionOrbState.IDLE, "Ready • Tap orb for controls")
                }
            }
        }
        serviceScope.launch {
            voiceEngine?.rmsDb?.collectLatest { rms ->
                GhostCompanionBus.updateRms(rms)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopHandsFree()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_LISTEN -> {
                val launch = Intent(this, MainActivity::class.java).apply {
                    action = "com.example.action.VOICE"
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(launch)
            }
            ACTION_COMPANION_STOP -> {
                voiceEngine?.stopListening()
                voiceEngine?.interruptSpeaking()
                GhostCompanionBus.updateState(CompanionOrbState.IDLE, "Listening stopped")
            }
            ACTION_COMPANION_LISTEN -> {
                ensureForeground(intent.getStringExtra(EXTRA_WAKE_WORD) ?: _activeWakeWord.value)
                startCompanionListeningCycle()
                return START_STICKY
            }
        }

        val wakeWord = intent?.getStringExtra(EXTRA_WAKE_WORD) ?: _activeWakeWord.value
        ensureForeground(wakeWord)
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

    private fun startCompanionListeningCycle() {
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
                CompanionOrbState.ERROR,
                status = "Microphone muted",
                error = "Unmute microphone before listening."
            )
            return
        }

        val engine = voiceEngine ?: return
        serviceScope.launch {
            val cfg = prefsRepo?.getSettingsOnce()
            engine.applyVoiceConfiguration(
                languageMode = cfg?.languageMode ?: com.example.data.preferences.LanguageMode.ENGLISH,
                pitch = cfg?.voicePitch ?: 0.72f,
                rate = cfg?.voiceRate ?: 0.94f,
                preferredVoiceName = cfg?.preferredMaleVoiceName ?: ""
            )
            GhostCompanionBus.updateState(CompanionOrbState.LISTENING, "Listening...")
            engine.startListening(
                languageMode = cfg?.languageMode ?: com.example.data.preferences.LanguageMode.ENGLISH,
                onFinalResult = { spoken ->
                    GhostCompanionBus.updateTranscript(spoken)
                    handleBackgroundSpokenCommand(spoken, cfg?.aiModel ?: "gemini-4-hydrogen")
                },
                onError = { err ->
                    GhostCompanionBus.updateState(CompanionOrbState.ERROR, "Voice error", err)
                }
            )
        }
    }

    private fun handleBackgroundSpokenCommand(spoken: String, modelName: String) {
        val cleaned = stripWakeWordIfPresent(spoken, _activeWakeWord.value)
        val parsed = GhostCommandInterpreter.parse(cleaned)
        val pc = phoneControl
        if (parsed !is CommandIntent.GeneralAiQuery && pc != null) {
            val localMsg = when (parsed) {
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
            GhostCompanionBus.updateReply(localMsg)
            voiceEngine?.speak(localMsg)
            if (voiceEngine?.isSpeaking?.value != true) {
                GhostCompanionBus.updateState(CompanionOrbState.IDLE, localMsg)
            }
            return
        }

        val repo = aiRepo ?: return
        if (!repo.isOnline.value) {
            val offlineMsg = "GHOST AI is offline. Local phone commands work, while Gemini chat requires internet."
            GhostCompanionBus.updateReply(offlineMsg)
            GhostCompanionBus.updateState(CompanionOrbState.IDLE, offlineMsg)
            voiceEngine?.speak(offlineMsg)
            return
        }

        serviceScope.launch {
            GhostCompanionBus.updateState(CompanionOrbState.THINKING, "Thinking...")
            try {
                var reply = ""
                repo.streamTextPrompt(
                    modelName = modelName,
                    systemPrompt = "You are GHOST AI Floating Companion. Give a concise, direct spoken answer.",
                    prompt = cleaned
                ).collect { acc -> reply = acc }
                GhostCompanionBus.updateReply(reply)
                voiceEngine?.speak(reply)
            } catch (e: Exception) {
                GhostCompanionBus.updateState(
                    CompanionOrbState.ERROR,
                    status = "Gemini error",
                    error = e.localizedMessage ?: "Failed to query Gemini AI."
                )
            }
        }
    }

    private fun stripWakeWordIfPresent(text: String, wakeWord: String): String {
        val trimmed = text.trim()
        val ww = wakeWord.trim()
        if (ww.isNotBlank() && trimmed.startsWith(ww, ignoreCase = true)) {
            return trimmed.drop(ww.length).trim(' ', ',', ':').ifBlank { trimmed }
        }
        return trimmed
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
        _isRunning.value = false
        voiceEngine?.stopListening()
        voiceEngine?.interruptSpeaking()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        _isRunning.value = false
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

        val listenIntent = PendingIntent.getService(
            this,
            103,
            Intent(this, GhostVoiceService::class.java).apply { action = ACTION_TRIGGER_LISTEN },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ghost_notification)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.ghost_official_logo))
            .setColor(0xFFFF173D.toInt())
            .setContentTitle("GHOST Voice Active")
            .setContentText("Wake word: \"$wakeWord\" • Tap to speak")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Listen Now", listenIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ghost_voice_service_channel"
        private const val NOTIFICATION_ID = 4001
        const val ACTION_START = "com.example.voice.START"
        const val ACTION_STOP = "com.example.voice.STOP"
        const val ACTION_TRIGGER_LISTEN = "com.example.voice.LISTEN"
        const val ACTION_COMPANION_LISTEN = "com.example.voice.COMPANION_LISTEN"
        const val ACTION_COMPANION_STOP = "com.example.voice.COMPANION_STOP"
        const val EXTRA_WAKE_WORD = "extra_wake_word"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _activeWakeWord = MutableStateFlow("Hey Ghost")
        val activeWakeWord: StateFlow<String> = _activeWakeWord.asStateFlow()

        fun start(context: Context, wakeWord: String) {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = ACTION_START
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
