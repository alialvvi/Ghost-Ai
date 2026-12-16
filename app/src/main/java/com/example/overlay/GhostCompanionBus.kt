package com.example.overlay

import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.voice.GhostVoiceService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CompanionOrbState(val label: String) {
    IDLE("IDLE"),
    LISTENING("LISTENING"),
    PAUSED("PAUSED"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    ERROR("ERROR")
}

interface CompanionCommandHandler {
    fun onStartListeningFromCompanion()
    fun onPauseListeningFromCompanion()
    fun onResumeListeningFromCompanion()
    fun onStopListeningFromCompanion()
    fun onToggleMicMuteFromCompanion()
}

object GhostCompanionBus {

    private const val PREFS_NAME = "ghost_companion_prefs"
    private const val KEY_POS_X = "orb_pos_x"
    private const val KEY_POS_Y = "orb_pos_y"
    private const val KEY_MIC_MUTED = "companion_mic_muted"
    private const val KEY_CUSTOM_USER_NAME = "companion_custom_user_name"

    private val _orbState = MutableStateFlow(CompanionOrbState.IDLE)
    val orbState: StateFlow<CompanionOrbState> = _orbState.asStateFlow()

    private val _isMicMuted = MutableStateFlow(false)
    val isMicMuted: StateFlow<Boolean> = _isMicMuted.asStateFlow()

    private val _statusText = MutableStateFlow("Ready • Tap orb for controls")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _errorText = MutableStateFlow<String?>(null)
    val errorText: StateFlow<String?> = _errorText.asStateFlow()

    private val _lastTranscript = MutableStateFlow("")
    val lastTranscript: StateFlow<String> = _lastTranscript.asStateFlow()

    private val _lastReply = MutableStateFlow("")
    val lastReply: StateFlow<String> = _lastReply.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _position = MutableStateFlow(24 to 260)
    val position: StateFlow<Pair<Int, Int>> = _position.asStateFlow()

    private val _customUserName = MutableStateFlow("")
    val customUserName: StateFlow<String> = _customUserName.asStateFlow()

    @Volatile
    private var activeHandler: CompanionCommandHandler? = null

    fun registerHandler(handler: CompanionCommandHandler?) {
        activeHandler = handler
    }

    fun hasRegisteredHandler(): Boolean = activeHandler != null

    fun updateState(
        state: CompanionOrbState,
        status: String? = null,
        error: String? = null
    ) {
        _orbState.value = state
        if (status != null) _statusText.value = status
        _errorText.value = error
    }

    fun updateRms(rms: Float) {
        _rmsLevel.value = rms.coerceIn(0f, 1f)
    }

    fun updateTranscript(transcript: String) {
        _lastTranscript.value = transcript
    }

    fun updateReply(reply: String) {
        _lastReply.value = reply
    }

    fun setMicMuted(context: Context, muted: Boolean) {
        _isMicMuted.value = muted
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MIC_MUTED, muted)
            .apply()
        if (muted && _orbState.value == CompanionOrbState.LISTENING) {
            _orbState.value = CompanionOrbState.IDLE
            _statusText.value = "Microphone muted"
        } else if (muted) {
            _statusText.value = "Microphone muted"
        } else if (_orbState.value == CompanionOrbState.IDLE) {
            _statusText.value = "Ready • Tap orb for controls"
        }
    }

    fun setCustomUserName(context: Context, customName: String) {
        val clean = com.example.data.preferences.GhostCustomNameVault.sanitizeCustomName(customName)
        _customUserName.value = clean
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_USER_NAME, clean)
            .apply()
    }

    fun loadSavedState(context: Context): Pair<Int, Int> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val x = prefs.getInt(KEY_POS_X, 24)
        val y = prefs.getInt(KEY_POS_Y, 260)
        _position.value = x to y
        _isMicMuted.value = prefs.getBoolean(KEY_MIC_MUTED, false)
        _customUserName.value = com.example.data.preferences.GhostCustomNameVault.sanitizeCustomName(
            prefs.getString(KEY_CUSTOM_USER_NAME, "").orEmpty()
        )
        return x to y
    }

    fun savePosition(context: Context, x: Int, y: Int) {
        _position.value = x to y
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_POS_X, x)
            .putInt(KEY_POS_Y, y)
            .apply()
    }

    fun resetPosition(context: Context): Pair<Int, Int> {
        savePosition(context, 24, 260)
        return 24 to 260
    }

    fun dispatchStartListening(context: Context) {
        if (_isMicMuted.value) {
            updateState(
                CompanionOrbState.ERROR,
                status = "Microphone is muted",
                error = "Unmute microphone in Companion controls before listening."
            )
            return
        }
        val handler = activeHandler
        if (handler != null) {
            handler.onStartListeningFromCompanion()
        } else {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = GhostVoiceService.ACTION_COMPANION_LISTEN
            }
            startServiceSafely(context, intent)
        }
    }

    fun dispatchPauseListening(context: Context) {
        val handler = activeHandler
        if (handler != null) {
            handler.onPauseListeningFromCompanion()
        } else {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = GhostVoiceService.ACTION_PAUSE
            }
            startServiceSafely(context, intent)
        }
    }

    fun dispatchResumeListening(context: Context) {
        if (_isMicMuted.value) {
            updateState(
                CompanionOrbState.ERROR,
                status = "Microphone is muted",
                error = "Unmute microphone in Companion controls before resuming."
            )
            return
        }
        val handler = activeHandler
        if (handler != null) {
            handler.onResumeListeningFromCompanion()
        } else {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = GhostVoiceService.ACTION_RESUME
            }
            startServiceSafely(context, intent)
        }
    }

    fun dispatchStopListening(context: Context) {
        val handler = activeHandler
        if (handler != null) {
            handler.onStopListeningFromCompanion()
        } else {
            val intent = Intent(context, GhostVoiceService::class.java).apply {
                action = GhostVoiceService.ACTION_COMPANION_STOP
            }
            startServiceSafely(context, intent)
        }
    }

    fun dispatchToggleMute(context: Context) {
        val handler = activeHandler
        if (handler != null) {
            handler.onToggleMicMuteFromCompanion()
        } else {
            val next = !_isMicMuted.value
            setMicMuted(context, next)
            if (next) {
                val intent = Intent(context, GhostVoiceService::class.java).apply {
                    action = GhostVoiceService.ACTION_COMPANION_STOP
                }
                startServiceSafely(context, intent)
            }
        }
    }

    private fun startServiceSafely(context: Context, intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            updateState(
                CompanionOrbState.ERROR,
                status = "Service error",
                error = e.localizedMessage ?: "Unable to start Ghost Voice service."
            )
        }
    }
}
