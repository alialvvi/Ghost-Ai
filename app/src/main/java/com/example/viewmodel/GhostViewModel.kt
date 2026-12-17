package com.example.viewmodel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiEngineMode
import com.example.ai.ApiConnectionState
import com.example.ai.GeminiApiConfigUiState
import com.example.ai.GeminiDiagnosticResult
import com.example.ai.GhostAiRepository
import com.example.ai.GhostPersonaFormatter
import com.example.ai.NaturalNameThrottler
import com.example.ai.VerifiedGeminiModel
import com.example.automation.*
import com.example.comms.*
import com.example.data.local.*
import com.example.data.preferences.GhostCustomNameVault
import com.example.data.preferences.GhostPreferencesRepository
import com.example.data.preferences.GhostSettings
import com.example.data.preferences.LanguageMode
import com.example.data.remote.GhostCloudRepository
import com.example.macros.MacroEngine
import com.example.macros.MacroExecutionReport
import com.example.overlay.CompanionCommandHandler
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import com.example.overlay.GhostOverlayService
import com.example.permissions.BackgroundOperationStatus
import com.example.permissions.GhostPermissionCatalog
import com.example.permissions.GhostPermissionItem
import com.example.reminders.ReminderScheduler
import com.example.security.BackupVerificationResult
import com.example.security.EncryptedBackupManager
import com.example.security.GhostBackupPayload
import com.example.vision.ScreenCaptureService
import com.example.voice.GhostVoiceEngine
import com.example.voice.GhostVoiceService
import com.example.voice.MaleVoiceOption
import com.example.voice.TtsBackendMode
import com.example.voice.VoiceLoopState
import com.example.workspaces.DocumentVaultEngine
import com.example.workspaces.ImportedDocument
import com.example.workspaces.MarketDataService
import com.example.workspaces.MarketSnapshot
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val TAG = "GhostViewModel"

sealed interface AiStreamState {
    data object Idle : AiStreamState
    data object Loading : AiStreamState
    data class Streaming(val partialText: String) : AiStreamState
    data class Error(val message: String) : AiStreamState
}

data class CommandFeedbackUi(
    val message: String,
    val isSuccess: Boolean,
    val openedSettingsOnly: Boolean = false
)

enum class GeminiConnectionBadgeState(val label: String) {
    CONNECTED("Connected"),
    DISCONNECTED("Disconnected"),
    ERROR("Error")
}

data class LiveServiceStatusSummary(
    val geminiStatus: GeminiConnectionBadgeState,
    val geminiDetail: String,
    val webSearchAvailable: Boolean,
    val youtubeSearchAvailable: Boolean,
    val visionOcrAvailable: Boolean,
    val cloudSyncConnected: Boolean
)

sealed interface PendingSensitiveAction {
    data class Call(val target: String) : PendingSensitiveAction
    data class WhatsApp(val target: String, val message: String) : PendingSensitiveAction
    data class Sms(val target: String, val message: String) : PendingSensitiveAction
    data class RunMacro(val macro: MacroEntity) : PendingSensitiveAction
}

data class StudyFlashcard(val front: String, val back: String)
data class StudyQuizQuestion(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

data class StudyPackUi(
    val topic: String,
    val summary: String,
    val flashcards: List<StudyFlashcard>,
    val quiz: List<StudyQuizQuestion>,
    val studyPlanSteps: List<String>
)

data class MarketingCalendarDay(val day: String, val channel: String, val deliverable: String)
data class MarketingCampaignUi(
    val campaignName: String,
    val targetAudience: String,
    val hooks: List<String>,
    val captions: List<String>,
    val calendarDays: List<MarketingCalendarDay>,
    val reportSummary: String
)

class GhostViewModel(
    private val appContext: Context,
    private val userId: String
) : ViewModel() {

    val database = GhostDatabase.getInstance(appContext)
    val prefsRepo = GhostPreferencesRepository(appContext)
    val customNameVault = GhostCustomNameVault(appContext)
    val cloudRepo = GhostCloudRepository(appContext)
    val aiRepo = GhostAiRepository(appContext)
    val geminiApiConfig: StateFlow<GeminiApiConfigUiState> = aiRepo.keyStore.uiState
    val verifiedPersonalModels: StateFlow<List<VerifiedGeminiModel>> = aiRepo.keyStore.verifiedPersonalModels
    val voiceEngine = GhostVoiceEngine(appContext, aiRepo.keyStore)
    val phoneControl = PhoneControlEngine(appContext)
    val comms = CommunicationsManager(appContext)
    val macroEngine = MacroEngine(phoneControl, comms, voiceEngine, database)
    private val nameThrottler = NaturalNameThrottler()
    private var activeChatJob: Job? = null
    private var chatTurnGeneration: Long = 0L
    private var lastSubmittedPrompt: String = ""
    private var lastSubmittedAtMs: Long = 0L

    val settings: StateFlow<GhostSettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GhostSettings())

    val isOnline: StateFlow<Boolean> = aiRepo.isOnline

    val chatSessions: StateFlow<List<ChatSessionEntity>> = database.chatDao().observeSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeSessionId = MutableStateFlow("default_session")
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeMessages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sid -> database.chatDao().observeMessages(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _chatStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val chatStreamState: StateFlow<AiStreamState> = _chatStreamState.asStateFlow()

    val memories: StateFlow<List<MemoryFactEntity>> = database.memoryDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes: StateFlow<List<NoteEntity>> = database.noteDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tasks: StateFlow<List<TaskEntity>> = database.taskDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reminders: StateFlow<List<ReminderEntity>> = database.reminderDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val macros: StateFlow<List<MacroEntity>> = database.macroDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val automationLogs: StateFlow<List<AutomationLogEntity>> = database.macroDao().observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val codingSessions: StateFlow<List<CodingSessionEntity>> = database.workspaceDao().observeCodingSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val wikiEntries: StateFlow<List<WikiEntryEntity>> = database.workspaceDao().observeWikiEntries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnosticLogs: StateFlow<List<DiagnosticLogEntity>> = database.workspaceDao().observeDiagnostics()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Live Service & Voice States
    val isListening: StateFlow<Boolean> = voiceEngine.isListening
    val isSpeaking: StateFlow<Boolean> = voiceEngine.isSpeaking
    val voiceLoopState: StateFlow<VoiceLoopState> = voiceEngine.voiceLoopState
    val isHandsFreeActive: StateFlow<Boolean> = voiceEngine.isHandsFreeActive
    val isHandsFreePaused: StateFlow<Boolean> = voiceEngine.isHandsFreePaused
    val ttsReady: StateFlow<Boolean> = voiceEngine.ttsReady
    val voiceRms: StateFlow<Float> = voiceEngine.rmsDb
    val audioSpectrum: StateFlow<List<Float>> = voiceEngine.audioSpectrum
    val partialTranscript: StateFlow<String> = voiceEngine.partialTranscript
    val availableMaleVoices: StateFlow<List<MaleVoiceOption>> = voiceEngine.availableMaleVoices
    val hasVerifiedMaleVoice: StateFlow<Boolean> = voiceEngine.hasVerifiedMaleVoice
    val activeVoiceName: StateFlow<String> = voiceEngine.activeVoiceName
    val ttsBackendMode: StateFlow<TtsBackendMode> = voiceEngine.ttsBackendMode
    val ttsStatusDetail: StateFlow<String> = voiceEngine.ttsStatusDetail
    val voiceError: StateFlow<String?> = voiceEngine.voiceError
    val handsFreeServiceRunning: StateFlow<Boolean> = GhostVoiceService.isRunning
    val accessibilityConnected: StateFlow<Boolean> = GhostAccessibilityService.isConnected
    val accessibilityNodes: StateFlow<List<AccessibleUiNode>> = GhostAccessibilityService.screenNodes
    val notificationListenerConnected: StateFlow<Boolean> = GhostNotificationListenerService.isConnected
    val activeNotifications: StateFlow<List<CapturedNotification>> = GhostNotificationListenerService.notifications
    val screenCaptureActive: StateFlow<Boolean> = ScreenCaptureService.isActive
    val latestScreenBitmap: StateFlow<Bitmap?> = ScreenCaptureService.latestFrame
    val overlayRunning: StateFlow<Boolean> = GhostOverlayService.isRunning
    val torchEnabled: StateFlow<Boolean> = phoneControl.torchEnabled

    // UI transient feedback states
    private val _pendingSensitiveAction = MutableStateFlow<PendingSensitiveAction?>(null)
    val pendingSensitiveAction: StateFlow<PendingSensitiveAction?> = _pendingSensitiveAction.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _lastMacroReport = MutableStateFlow<MacroExecutionReport?>(null)
    val lastMacroReport: StateFlow<MacroExecutionReport?> = _lastMacroReport.asStateFlow()

    // Vision / Camera / Workspace AI outputs
    private val _visionOutput = MutableStateFlow("")
    val visionOutput: StateFlow<String> = _visionOutput.asStateFlow()

    private val _visionBusy = MutableStateFlow(false)
    val visionBusy: StateFlow<Boolean> = _visionBusy.asStateFlow()

    private val _cameraOutput = MutableStateFlow("")
    val cameraOutput: StateFlow<String> = _cameraOutput.asStateFlow()

    private val _cameraBusy = MutableStateFlow(false)
    val cameraBusy: StateFlow<Boolean> = _cameraBusy.asStateFlow()

    private val _lastCapturedPhoto = MutableStateFlow<Bitmap?>(null)
    val lastCapturedPhoto: StateFlow<Bitmap?> = _lastCapturedPhoto.asStateFlow()

    // Workspace States
    private val _codingOutput = MutableStateFlow("")
    val codingOutput: StateFlow<String> = _codingOutput.asStateFlow()

    private val _codingBusy = MutableStateFlow(false)
    val codingBusy: StateFlow<Boolean> = _codingBusy.asStateFlow()

    private val _studyPack = MutableStateFlow<StudyPackUi?>(null)
    val studyPack: StateFlow<StudyPackUi?> = _studyPack.asStateFlow()

    private val _studyBusy = MutableStateFlow(false)
    val studyBusy: StateFlow<Boolean> = _studyBusy.asStateFlow()

    private val _studyError = MutableStateFlow<String?>(null)
    val studyError: StateFlow<String?> = _studyError.asStateFlow()

    private val _importedDocument = MutableStateFlow<ImportedDocument?>(null)
    val importedDocument: StateFlow<ImportedDocument?> = _importedDocument.asStateFlow()

    private val _documentSummary = MutableStateFlow("")
    val documentSummary: StateFlow<String> = _documentSummary.asStateFlow()

    private val _documentBusy = MutableStateFlow(false)
    val documentBusy: StateFlow<Boolean> = _documentBusy.asStateFlow()

    private val _marketSnapshot = MutableStateFlow<MarketSnapshot?>(null)
    val marketSnapshot: StateFlow<MarketSnapshot?> = _marketSnapshot.asStateFlow()

    private val _marketResearch = MutableStateFlow("")
    val marketResearch: StateFlow<String> = _marketResearch.asStateFlow()

    private val _marketBusy = MutableStateFlow(false)
    val marketBusy: StateFlow<Boolean> = _marketBusy.asStateFlow()

    private val _marketingCampaign = MutableStateFlow<MarketingCampaignUi?>(null)
    val marketingCampaign: StateFlow<MarketingCampaignUi?> = _marketingCampaign.asStateFlow()

    private val _marketingBusy = MutableStateFlow(false)
    val marketingBusy: StateFlow<Boolean> = _marketingBusy.asStateFlow()

    private val _visualScanOutput = MutableStateFlow("")
    val visualScanOutput: StateFlow<String> = _visualScanOutput.asStateFlow()

    private val _visualScanBusy = MutableStateFlow(false)
    val visualScanBusy: StateFlow<Boolean> = _visualScanBusy.asStateFlow()

    private val _permissions = MutableStateFlow<List<GhostPermissionItem>>(emptyList())
    val permissions: StateFlow<List<GhostPermissionItem>> = _permissions.asStateFlow()

    private val _backgroundStatus = MutableStateFlow(GhostPermissionCatalog.evaluateBackgroundOperation(appContext))
    val backgroundStatus: StateFlow<BackgroundOperationStatus> = _backgroundStatus.asStateFlow()

    private val _backupVerification = MutableStateFlow<BackupVerificationResult?>(null)
    val backupVerification: StateFlow<BackupVerificationResult?> = _backupVerification.asStateFlow()

    private val _cloudSyncState = MutableStateFlow("Idle")
    val cloudSyncState: StateFlow<String> = _cloudSyncState.asStateFlow()

    private val _geminiDiagState = MutableStateFlow<com.example.ai.GeminiDiagnosticResult?>(null)
    val geminiDiagState: StateFlow<com.example.ai.GeminiDiagnosticResult?> = _geminiDiagState.asStateFlow()

    private val _geminiDiagBusy = MutableStateFlow(false)
    val geminiDiagBusy: StateFlow<Boolean> = _geminiDiagBusy.asStateFlow()

    private val _modelsRefreshBusy = MutableStateFlow(false)
    val modelsRefreshBusy: StateFlow<Boolean> = _modelsRefreshBusy.asStateFlow()

    private val _commandFeedback = MutableStateFlow<CommandFeedbackUi?>(null)
    val commandFeedback: StateFlow<CommandFeedbackUi?> = _commandFeedback.asStateFlow()

    private val _pendingNavigationRoute = MutableStateFlow<String?>(null)
    val pendingNavigationRoute: StateFlow<String?> = _pendingNavigationRoute.asStateFlow()

    private val _lastGeminiCallSucceeded = MutableStateFlow<Boolean?>(null)
    val lastGeminiCallSucceeded: StateFlow<Boolean?> = _lastGeminiCallSucceeded.asStateFlow()

    val liveServiceStatus: StateFlow<LiveServiceStatusSummary> = combine(
        isOnline,
        geminiApiConfig,
        _geminiDiagState,
        _chatStreamState,
        settings,
        _cloudSyncState,
        _lastGeminiCallSucceeded,
        screenCaptureActive,
        accessibilityConnected
    ) { values ->
        val online = values[0] as Boolean
        val apiCfg = values[1] as GeminiApiConfigUiState
        val diag = values[2] as GeminiDiagnosticResult?
        val stream = values[3] as AiStreamState
        val cfg = values[4] as GhostSettings
        val syncState = values[5] as String
        val lastCallOk = values[6] as Boolean?
        val screenCapOn = values[7] as Boolean
        val a11yOn = values[8] as Boolean

        evaluateLiveServiceStatus(
            isOnline = online,
            apiConfig = apiCfg,
            diagResult = diag,
            streamState = stream,
            lastGeminiCallSucceeded = lastCallOk,
            webSearchCapable = phoneControl.isWebSearchAvailable(),
            youtubeSearchCapable = phoneControl.isYouTubeSearchAvailable(),
            hasCameraOrVisionHardware = phoneControl.hasCameraHardware() || screenCapOn || a11yOn,
            cloudSyncEnabled = cfg.cloudSyncEnabled,
            hasSignedInUser = Firebase.auth.currentUser != null,
            cloudSyncState = syncState
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        LiveServiceStatusSummary(
            geminiStatus = GeminiConnectionBadgeState.DISCONNECTED,
            geminiDetail = "Checking Gemini connection...",
            webSearchAvailable = false,
            youtubeSearchAvailable = false,
            visionOcrAvailable = false,
            cloudSyncConnected = false
        )
    )

    fun consumeNavigationRoute() {
        _pendingNavigationRoute.value = null
    }

    fun setAiEngineMode(mode: AiEngineMode) {
        aiRepo.keyStore.setEngineMode(mode)
        _statusBanner.value = "Switched AI backend to ${mode.label}."
    }

    fun setPersonalGeminiModel(modelId: String) {
        aiRepo.keyStore.setPersonalModelId(modelId)
    }

    fun savePersonalGeminiApiKey(rawKey: String): Result<String> {
        val result = aiRepo.keyStore.saveApiKey(rawKey, switchToPersonalMode = true)
        result.onSuccess { masked ->
            _statusBanner.value = "Saved encrypted Gemini API key ($masked)."
            logDiagnostic("INFO", "GeminiAPI", "Encrypted Gemini API key saved ($masked).")
            refreshGeminiModels()
        }
        return result
    }

    fun removePersonalGeminiApiKey() {
        aiRepo.keyStore.removeApiKey()
        _geminiDiagState.value = null
        _statusBanner.value = "Gemini API key removed. Switched to Firebase AI Logic."
        logDiagnostic("INFO", "GeminiAPI", "Personal Gemini API key removed from Keystore.")
    }

    fun refreshGeminiModels(candidateKeyOrNull: String? = null) {
        val rawKey = candidateKeyOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: aiRepo.keyStore.getDecryptedApiKeyOrNull()
        if (rawKey.isNullOrBlank()) {
            _statusBanner.value = "Enter or save a Gemini API key to fetch verified models."
            return
        }
        viewModelScope.launch {
            _modelsRefreshBusy.value = true
            try {
                val models = aiRepo.fetchSupportedPersonalModels(rawKey)
                if (models.isNotEmpty()) {
                    val current = aiRepo.keyStore.getPersonalModelId()
                    if (models.none { it.id.equals(current, ignoreCase = true) }) {
                        aiRepo.keyStore.setPersonalModelId(models.first().id)
                    }
                    _statusBanner.value = "Verified ${models.size} supported Gemini models from official API."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusBanner.value = GhostAiRepository.formatFriendlyError(e)
            } finally {
                _modelsRefreshBusy.value = false
            }
        }
    }

    fun activeModelId(): String {
        val apiCfg = geminiApiConfig.value
        return if (apiCfg.engineMode == AiEngineMode.PERSONAL_API_KEY) {
            apiCfg.personalModelId.ifBlank { "Auto-verify via API" }
        } else {
            settings.value.aiModel
        }
    }

    fun testGeminiApiConnection(candidateKeyOrNull: String? = null) {
        if (_geminiDiagBusy.value) return
        viewModelScope.launch {
            _geminiDiagBusy.value = true
            try {
                aiRepo.keyStore.markTesting()
                val cfg = geminiApiConfig.value
                val res = if (!candidateKeyOrNull.isNullOrBlank() || cfg.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                    aiRepo.testPersonalApiKey(candidateKeyOrNull, cfg.personalModelId)
                } else {
                    aiRepo.pingGemini(settings.value.aiModel)
                }
                _geminiDiagState.value = res
                _lastGeminiCallSucceeded.value = res.success
                logDiagnostic(
                    level = if (res.success) "INFO" else "ERROR",
                    component = "GeminiAPI",
                    message = "${res.modelUsed} (${res.latencyMs}ms): ${res.detail}"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val friendly = GhostAiRepository.formatFriendlyError(e)
                _lastGeminiCallSucceeded.value = false
                _geminiDiagState.value = GeminiDiagnosticResult(false, activeModelId(), 0L, friendly)
            } finally {
                _geminiDiagBusy.value = false
            }
        }
    }

    fun runGeminiDiagnosticTest() {
        testGeminiApiConnection(null)
    }

    private val companionHandler = object : CompanionCommandHandler {
        override fun onStartListeningFromCompanion() {
            startHandsFreeListening()
        }

        override fun onPauseListeningFromCompanion() {
            pauseHandsFreeListening()
        }

        override fun onStopListeningFromCompanion() {
            stopHandsFreeListening()
        }

        override fun onToggleMicMuteFromCompanion() {
            toggleMicMute()
        }
    }

    init {
        GhostCompanionBus.loadSavedState(appContext)
        GhostCompanionBus.registerHandler(companionHandler)

        viewModelScope.launch {
            ensureDefaultSession()
            macroEngine.ensureBuiltInPresetsSeeded()
            refreshPermissions()
            restoreCustomUserNameOnStartup()
            logDiagnostic("INFO", "Core", "GHOST AI Engine initialized for user ${userId.take(8)} on API ${Build.VERSION.SDK_INT}.")
        }

        viewModelScope.launch {
            settings.collectLatest { cfg ->
                GhostCompanionBus.setMicMuted(appContext, cfg.micMuted)
                GhostCompanionBus.setCustomUserName(appContext, cfg.userNickname)
                voiceEngine.applyVoiceConfiguration(
                    languageMode = cfg.languageMode,
                    pitch = cfg.voicePitch,
                    rate = cfg.voiceRate,
                    preferredVoiceName = cfg.preferredMaleVoiceName,
                    geminiVoiceName = cfg.geminiSpeechVoiceName,
                    enableNeuralVoice = cfg.neuralVoiceEnabled
                )
            }
        }

        viewModelScope.launch {
            combine(
                voiceEngine.voiceLoopState,
                _chatStreamState,
                voiceEngine.voiceError
            ) { loopState, stream, err ->
                val cfg = settings.value
                when {
                    !err.isNullOrBlank() && loopState == VoiceLoopState.ERROR ->
                        Triple(CompanionOrbState.ERROR, "Voice error", err)
                    loopState == VoiceLoopState.LISTENING ->
                        Triple(
                            CompanionOrbState.LISTENING,
                            if (cfg.userNickname.isNotBlank()) {
                                GhostPersonaFormatter.formatListeningAcknowledgement(cfg.userNickname, cfg.languageMode)
                            } else if (voiceEngine.isHandsFreeActive.value) {
                                "Hands-Free Listening..."
                            } else {
                                "Listening..."
                            },
                            null
                        )
                    loopState == VoiceLoopState.PAUSED ->
                        Triple(
                            CompanionOrbState.PAUSED,
                            GhostPersonaFormatter.formatPausedMessage(cfg.userNickname, cfg.languageMode),
                            null
                        )
                    stream is AiStreamState.Loading || stream is AiStreamState.Streaming || loopState == VoiceLoopState.THINKING ->
                        Triple(CompanionOrbState.THINKING, "Thinking...", null)
                    stream is AiStreamState.Error ->
                        Triple(CompanionOrbState.ERROR, "AI error", stream.message)
                    loopState == VoiceLoopState.SPEAKING ->
                        Triple(CompanionOrbState.SPEAKING, "Speaking...", null)
                    cfg.micMuted ->
                        Triple(CompanionOrbState.PAUSED, "Microphone muted", null)
                    loopState == VoiceLoopState.STOPPED ->
                        Triple(CompanionOrbState.IDLE, "Stopped • Tap orb to start", null)
                    else ->
                        Triple(
                            CompanionOrbState.IDLE,
                            if (cfg.userNickname.isNotBlank()) "Ready for ${cfg.userNickname} • Tap orb for controls" else "Ready • Tap orb for controls",
                            null
                        )
                }
            }.collectLatest { (orbState, status, error) ->
                GhostCompanionBus.updateState(orbState, status, error)
            }
        }

        viewModelScope.launch {
            voiceEngine.rmsDb.collectLatest { rms ->
                GhostCompanionBus.updateRms(rms)
            }
        }

        viewModelScope.launch {
            voiceEngine.partialTranscript.collectLatest { partial ->
                if (partial.isNotBlank()) GhostCompanionBus.updateTranscript(partial)
            }
        }

        // Observe Cloud Sync updates only while signed in with matching UID
        startCloudListenersIfEnabled()
    }

    private suspend fun restoreCustomUserNameOnStartup() {
        val vaultName = customNameVault.loadCustomName(userId)
        val currentSettingsName = prefsRepo.getSettingsOnce().userNickname
        if (vaultName.isNotBlank() && vaultName != currentSettingsName) {
            prefsRepo.updateSettings { it.copy(userNickname = vaultName) }
            GhostCompanionBus.setCustomUserName(appContext, vaultName)
        } else if (currentSettingsName.isNotBlank()) {
            GhostCompanionBus.setCustomUserName(appContext, currentSettingsName)
        }
    }

    fun saveCustomUserName(rawName: String): Result<String> {
        val validationError = GhostCustomNameVault.validateCustomName(rawName)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val clean = customNameVault.saveCustomName(userId, rawName)
        nameThrottler.reset()
        GhostCompanionBus.setCustomUserName(appContext, clean)
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(userNickname = clean) }
            if (settings.value.cloudSyncEnabled && Firebase.auth.currentUser?.uid == userId) {
                cloudRepo.syncCustomUserName(clean)
            }
            logDiagnostic("INFO", "Personalization", "Custom user name saved locally and synced.")
        }
        _statusBanner.value = "Saved! Ghost AI will call you $clean."
        return Result.success(clean)
    }

    fun resetCustomUserName() {
        customNameVault.resetCustomName(userId)
        nameThrottler.reset()
        GhostCompanionBus.setCustomUserName(appContext, "")
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(userNickname = "") }
            if (settings.value.cloudSyncEnabled && Firebase.auth.currentUser?.uid == userId) {
                cloudRepo.clearCustomUserName()
            }
            logDiagnostic("INFO", "Personalization", "Custom user name reset to default.")
        }
        _statusBanner.value = "Custom name reset to default."
    }

    private fun startCloudListenersIfEnabled() {
        val currentUid = Firebase.auth.currentUser?.uid
        if (currentUid.isNullOrBlank() || currentUid != userId) return

        viewModelScope.launch {
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.fetchCustomUserName().onSuccess { cloudName ->
                    if (cloudName.isNotBlank()) {
                        customNameVault.saveCustomName(userId, cloudName)
                        prefsRepo.updateSettings { it.copy(userNickname = cloudName) }
                        GhostCompanionBus.setCustomUserName(appContext, cloudName)
                    }
                }
            }
        }

        viewModelScope.launch {
            cloudRepo.observeMemories()
                .catch { e ->
                    if (e is CancellationException && generateSequence<Throwable>(e) { it.cause }.none { it is com.google.firebase.firestore.FirebaseFirestoreException }) {
                        throw e
                    }
                    logDiagnostic("WARN", "CloudSync", "Memory sync listener: ${e.message}")
                }
                .collect { remote ->
                    remote.forEach { item ->
                        if (item.id == GhostCloudRepository.CUSTOM_USER_NAME_DOC_ID) {
                            val syncedName = GhostCustomNameVault.sanitizeCustomName(item.content)
                            if (syncedName.isNotBlank()) {
                                customNameVault.saveCustomName(userId, syncedName)
                                if (prefsRepo.getSettingsOnce().userNickname != syncedName) {
                                    prefsRepo.updateSettings { it.copy(userNickname = syncedName) }
                                }
                                GhostCompanionBus.setCustomUserName(appContext, syncedName)
                            }
                        } else {
                            database.memoryDao().upsert(
                                MemoryFactEntity(
                                    id = item.id,
                                    category = item.category,
                                    title = item.title,
                                    content = item.content,
                                    tagsCsv = item.tags.joinToString(", "),
                                    createdAt = item.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                                    updatedAt = item.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
        }

        viewModelScope.launch {
            cloudRepo.observeNotes()
                .catch { e ->
                    if (e is CancellationException && generateSequence<Throwable>(e) { it.cause }.none { it is com.google.firebase.firestore.FirebaseFirestoreException }) throw e
                    logDiagnostic("WARN", "CloudSync", "Notes sync listener: ${e.message}")
                }
                .collect { remote ->
                    remote.forEach { item ->
                        database.noteDao().upsert(
                            NoteEntity(
                                id = item.id,
                                title = item.title,
                                content = item.content,
                                pinned = item.pinned,
                                createdAt = item.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                                updatedAt = item.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
                            )
                        )
                    }
                }
        }

        viewModelScope.launch {
            cloudRepo.observeTasks()
                .catch { e ->
                    if (e is CancellationException && generateSequence<Throwable>(e) { it.cause }.none { it is com.google.firebase.firestore.FirebaseFirestoreException }) throw e
                    logDiagnostic("WARN", "CloudSync", "Tasks sync listener: ${e.message}")
                }
                .collect { remote ->
                    remote.forEach { item ->
                        database.taskDao().upsert(
                            TaskEntity(
                                id = item.id,
                                title = item.title,
                                notes = item.notes,
                                completed = item.completed,
                                priority = item.priority,
                                dueAtMillis = item.dueAtMillis,
                                createdAt = item.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                                updatedAt = item.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
                            )
                        )
                    }
                }
        }
    }

    private suspend fun ensureDefaultSession() {
        val sessions = database.chatDao().observeSessions().first()
        if (sessions.isEmpty()) {
            val defaultSession = ChatSessionEntity(
                id = "default_session",
                title = "Primary Command Session",
                modelName = activeModelId()
            )
            database.chatDao().upsertSession(defaultSession)
        } else {
            _activeSessionId.value = sessions.first().id
        }
    }

    fun createNewChatSession(title: String = "Session ${System.currentTimeMillis() % 1000}") {
        viewModelScope.launch {
            val session = ChatSessionEntity(
                title = title,
                modelName = activeModelId()
            )
            database.chatDao().upsertSession(session)
            _activeSessionId.value = session.id
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncChatSession(session)
            }
        }
    }

    fun selectChatSession(sessionId: String) {
        _activeSessionId.value = sessionId
    }

    fun deleteChatSession(sessionId: String) {
        viewModelScope.launch {
            database.chatDao().deleteMessagesForSession(sessionId)
            database.chatDao().deleteSession(sessionId)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("chatSessions", sessionId)
            }
            ensureDefaultSession()
        }
    }

    fun sendUserMessage(rawInput: String, speakReply: Boolean = settings.value.autoSpeakReplies) {
        val text = rawInput.trim()
        if (text.isEmpty()) return

        val now = System.currentTimeMillis()
        if (text == lastSubmittedPrompt && (now - lastSubmittedAtMs) < 1500L && activeChatJob?.isActive == true) {
            Log.d(TAG, "Ignored duplicate simultaneous chat request.")
            return
        }
        lastSubmittedPrompt = text
        lastSubmittedAtMs = now

        val turnGen = ++chatTurnGeneration
        activeChatJob?.cancel()
        activeChatJob = viewModelScope.launch {
            val sid = _activeSessionId.value
            val userMsg = ChatMessageEntity(sessionId = sid, role = "user", content = text)
            database.chatDao().insertMessage(userMsg)

            val parsed = GhostCommandInterpreter.parse(text)
            if (parsed !is CommandIntent.GeneralAiQuery) {
                val handled = executeInterpretedCommand(parsed, sid, speakReply)
                if (handled) {
                    _chatStreamState.value = AiStreamState.Idle
                    return@launch
                }
            }

            val cfg = settings.value
            val normalizedPing = text.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
            val pureWakeOrGreeting = normalizedPing in setOf(
                "hey ghost",
                "hi ghost",
                "hello ghost",
                "ghost",
                "ghost ai",
                "sun rahe ho",
                "are you listening",
                "assalam o alaikum",
                "assalamualaikum"
            )
            if (pureWakeOrGreeting) {
                val quickReply = GhostPersonaFormatter.formatListeningAcknowledgement(cfg.userNickname, cfg.languageMode)
                nameThrottler.recordExternalNamedReply()
                database.chatDao().insertMessage(ChatMessageEntity(sessionId = sid, role = "model", content = quickReply))
                GhostCompanionBus.updateReply(quickReply)
                updateSessionPreview(sid, quickReply)
                _chatStreamState.value = AiStreamState.Idle
                if (speakReply) voiceEngine.speak(quickReply)
                else voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
                return@launch
            }

            // Route to Gemini AI Logic with streaming + split-timeout failover & model recovery
            _chatStreamState.value = AiStreamState.Loading
            val history = database.chatDao().getMessagesOnce(sid)
            val mems = database.memoryDao().getAllOnce()

            if (!isOnline.value) {
                val baseOffline = "GHOST AI is currently offline. Local phone controls, Accessibility actions, Notes, Tasks, Memory search, and Encrypted Backup remain active; Gemini cloud reasoning requires an internet connection."
                val offlineMsg = GhostPersonaFormatter.personalizeCommandOutcome(
                    baseOffline,
                    cfg.userNickname,
                    cfg.languageMode,
                    nameThrottler.shouldIncludeName(cfg.userNickname)
                )
                database.chatDao().insertMessage(ChatMessageEntity(sessionId = sid, role = "model", content = offlineMsg))
                GhostCompanionBus.updateReply(offlineMsg)
                _chatStreamState.value = AiStreamState.Idle
                if (speakReply) voiceEngine.speak(offlineMsg)
                else voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
                return@launch
            }

            try {
                voiceEngine.markThinking()
                var finalReply = ""
                aiRepo.streamChatReply(
                    modelName = cfg.aiModel,
                    languageMode = cfg.languageMode,
                    memories = mems,
                    history = history.dropLast(1),
                    userPrompt = text,
                    onModelRecovered = { recoveredModel ->
                        logDiagnostic("INFO", "GeminiAPI", "Auto-switched to verified model: $recoveredModel")
                        if (geminiApiConfig.value.engineMode == AiEngineMode.FIREBASE_AI_LOGIC &&
                            settings.value.aiModel != recoveredModel
                        ) {
                            updateSettings { it.copy(aiModel = recoveredModel) }
                        }
                    }
                ).collect { accumulated ->
                    finalReply = accumulated
                    _chatStreamState.value = AiStreamState.Streaming(accumulated)
                }

                val cleanReply = finalReply.trim()
                if (cleanReply.isEmpty()) {
                    throw IllegalStateException("Gemini returned an empty response.")
                }

                _lastGeminiCallSucceeded.value = true
                if (cfg.userNickname.isNotBlank() && cleanReply.contains(cfg.userNickname, ignoreCase = true)) {
                    nameThrottler.recordExternalNamedReply()
                }
                database.chatDao().insertMessage(
                    ChatMessageEntity(sessionId = sid, role = "model", content = cleanReply)
                )
                GhostCompanionBus.updateReply(cleanReply)
                updateSessionPreview(sid, cleanReply)
                _chatStreamState.value = AiStreamState.Idle
                if (speakReply) {
                    voiceEngine.speak(cleanReply)
                } else {
                    voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
                }
            } catch (e: CancellationException) {
                if (turnGen == chatTurnGeneration) {
                    if (_chatStreamState.value is AiStreamState.Loading || _chatStreamState.value is AiStreamState.Streaming) {
                        _chatStreamState.value = AiStreamState.Idle
                    }
                    voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
                }
                throw e
            } catch (e: Exception) {
                val msg = GhostAiRepository.formatFriendlyError(e)
                Log.e(TAG, "AI chat failed", e)
                logDiagnostic("ERROR", "GeminiAI", msg)
                _lastGeminiCallSucceeded.value = false
                _chatStreamState.value = AiStreamState.Error(msg)
                database.chatDao().insertMessage(
                    ChatMessageEntity(
                        sessionId = sid,
                        role = "system",
                        content = "AI Error: $msg"
                    )
                )
                voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
            } finally {
                if (turnGen == chatTurnGeneration &&
                    (_chatStreamState.value is AiStreamState.Loading || _chatStreamState.value is AiStreamState.Streaming)
                ) {
                    _chatStreamState.value = AiStreamState.Idle
                }
            }
        }
    }

    private suspend fun updateSessionPreview(sessionId: String, preview: String) {
        val current = chatSessions.value.firstOrNull { it.id == sessionId } ?: return
        val updated = current.copy(
            lastMessagePreview = preview.take(120),
            modelName = activeModelId(),
            updatedAt = System.currentTimeMillis()
        )
        database.chatDao().upsertSession(updated)
        if (settings.value.cloudSyncEnabled) {
            cloudRepo.syncChatSession(updated)
        }
    }

    private suspend fun executeInterpretedCommand(
        intent: CommandIntent,
        sessionId: String?,
        speakReply: Boolean
    ): Boolean {
        val outcome: ActionOutcome = when (intent) {
            is CommandIntent.VolumeUp -> phoneControl.volumeUp()
            is CommandIntent.VolumeDown -> phoneControl.volumeDown()
            is CommandIntent.Mute -> phoneControl.muteVolume()
            is CommandIntent.Unmute -> phoneControl.unmuteVolume()
            is CommandIntent.SetBrightness -> phoneControl.setBrightnessPercent(intent.percent)
            is CommandIntent.SetDnd -> phoneControl.setDoNotDisturb(intent.enabled)
            is CommandIntent.SetAutoRotate -> phoneControl.setAutoRotation(intent.enabled)
            is CommandIntent.SetRinger -> phoneControl.setRingerMode(intent.mode)
            is CommandIntent.WakeScreen -> phoneControl.wakeScreenBriefly()
            is CommandIntent.ToggleFlashlight -> phoneControl.toggleFlashlight(intent.enable)
            is CommandIntent.OpenApp -> phoneControl.openAppByNameOrPackage(intent.target)
            is CommandIntent.NavigateInApp -> {
                _pendingNavigationRoute.value = intent.route
                ActionOutcome(true, "Opened ${intent.label}.")
            }
            is CommandIntent.OpenDialer -> phoneControl.launchDialer(intent.number)
            is CommandIntent.OpenCamera -> {
                val hasCamPerm = ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                _pendingNavigationRoute.value = "camera"
                if (hasCamPerm) {
                    ActionOutcome(true, "Opened Camera screen.")
                } else {
                    ActionOutcome(
                        success = false,
                        message = "Camera permission required. Opened Camera screen to request access.",
                        openedSettingsOnly = true
                    )
                }
            }
            is CommandIntent.TellTime -> phoneControl.getCurrentFormattedTime()
            is CommandIntent.StopListening -> {
                if (speakReply) {
                    voiceEngine.stopHandsFreeListeningAndKeepVoiceConfirmation()
                } else {
                    voiceEngine.stopHandsFreeLoop()
                }
                if (handsFreeServiceRunning.value) {
                    GhostVoiceService.stop(appContext)
                }
                ActionOutcome(true, "Stopped listening.")
            }
            is CommandIntent.TakeScreenshot -> phoneControl.takeScreenshotWithConsent()
            is CommandIntent.OpenNotifications -> phoneControl.openNotificationShade()
            is CommandIntent.OpenQuickSettings -> phoneControl.openQuickSettings()
            is CommandIntent.OpenSettings -> phoneControl.openSettingsPanel(intent.panel)

            is CommandIntent.Back -> accessibilityCallOutcome { it.performBack() }
            is CommandIntent.Home -> accessibilityCallOutcome { it.performHome() }
            is CommandIntent.Recents -> accessibilityCallOutcome { it.performRecents() }
            is CommandIntent.ScrollDown -> accessibilityCallOutcome { it.scrollDown() }
            is CommandIntent.ScrollUp -> accessibilityCallOutcome { it.scrollUp() }
            is CommandIntent.SwipeLeft -> accessibilityCallOutcome { it.swipeLeft() }
            is CommandIntent.SwipeRight -> accessibilityCallOutcome { it.swipeRight() }
            is CommandIntent.ClearText -> accessibilityCallOutcome { it.clearFocusedText() }
            is CommandIntent.DeleteLastWord -> accessibilityCallOutcome { it.deleteLastWord() }
            is CommandIntent.TypeText -> accessibilityCallOutcome { it.typeText(intent.text) }
            is CommandIntent.TapText -> accessibilityCallOutcome { it.clickByText(intent.target) }
            is CommandIntent.TapBadge -> accessibilityCallOutcome { it.clickByBadgeNumber(intent.number) }
            is CommandIntent.ReadScreen -> {
                val svc = GhostAccessibilityService.instance
                if (svc == null) {
                    ActionOutcome(false, "Accessibility Service not enabled. Enable GHOST AI in Accessibility Settings.")
                } else {
                    val txt = svc.readAccessibleScreenText()
                    if (txt.isBlank()) ActionOutcome(false, "No readable text found on the active screen.")
                    else ActionOutcome(true, txt)
                }
            }
            is CommandIntent.StopAutomation -> {
                macroEngine.requestStop()
                GhostAccessibilityService.instance?.stopAutomation()
                ActionOutcome(true, "Automation halted.")
            }

            is CommandIntent.RememberFact -> {
                if (intent.text.isBlank()) {
                    ActionOutcome(false, "Specify what fact should be remembered.")
                } else {
                    val fact = MemoryFactEntity(
                        category = MemoryCategory.PERSONAL.name,
                        title = intent.text.take(48),
                        content = intent.text,
                        tagsCsv = "assistant, saved"
                    )
                    saveMemoryFact(fact)
                    ActionOutcome(true, "Remembered under Personal memory: \"${intent.text}\"")
                }
            }
            is CommandIntent.ForgetFact -> {
                val removed = database.memoryDao().deleteMatching(intent.query)
                if (removed > 0) ActionOutcome(true, "Removed $removed memory record(s) matching \"${intent.query}\".")
                else ActionOutcome(false, "No saved memory records matched \"${intent.query}\".")
            }
            is CommandIntent.SearchMemory -> {
                val found = database.memoryDao().search(intent.query)
                if (found.isEmpty()) ActionOutcome(false, "No saved facts matched \"${intent.query}\".")
                else ActionOutcome(true, "Found ${found.size} memory fact(s):\n" + found.joinToString("\n") { "• [${it.category}] ${it.title}: ${it.content}" })
            }
            is CommandIntent.ShowMemory -> {
                val all = database.memoryDao().getAllOnce()
                if (all.isEmpty()) ActionOutcome(false, "Your long-term memory is empty.")
                else ActionOutcome(true, "Saved Memory (${all.size}):\n" + all.take(10).joinToString("\n") { "• [${it.category}] ${it.title}: ${it.content}" })
            }
            is CommandIntent.CreateNote -> {
                if (intent.content.isBlank()) {
                    ActionOutcome(false, "Note text cannot be empty.")
                } else {
                    val note = NoteEntity(title = intent.content.take(40), content = intent.content)
                    saveNote(note)
                    ActionOutcome(true, "Saved note: \"${note.title}\"")
                }
            }
            is CommandIntent.CreateTask -> {
                if (intent.title.isBlank()) {
                    ActionOutcome(false, "Task title cannot be empty.")
                } else {
                    val task = TaskEntity(title = intent.title)
                    saveTask(task)
                    ActionOutcome(true, "Added task: \"${task.title}\"")
                }
            }
            is CommandIntent.RunMacro -> {
                val target = macros.value.firstOrNull { it.name.contains(intent.macroName, ignoreCase = true) }
                if (target != null) {
                    triggerMacro(target)
                    ActionOutcome(true, "Dispatched macro: ${target.name}")
                } else {
                    ActionOutcome(false, "Macro \"${intent.macroName}\" not found.")
                }
            }

            is CommandIntent.ConfirmCall -> {
                _pendingSensitiveAction.value = PendingSensitiveAction.Call(intent.target)
                ActionOutcome(true, "Confirmation required before calling ${intent.target}.")
            }
            is CommandIntent.ConfirmWhatsApp -> {
                _pendingSensitiveAction.value = PendingSensitiveAction.WhatsApp(intent.target, intent.message)
                ActionOutcome(true, "Confirmation required before opening WhatsApp for ${intent.target}.")
            }
            is CommandIntent.ConfirmSms -> {
                _pendingSensitiveAction.value = PendingSensitiveAction.Sms(intent.target, intent.message)
                ActionOutcome(true, "Confirmation required before sending SMS to ${intent.target}.")
            }
            is CommandIntent.SearchWeb -> phoneControl.openWebSearch(intent.query)
            is CommandIntent.SearchYouTube -> phoneControl.openYouTubeSearch(intent.query)
            CommandIntent.GeneralAiQuery -> return false
        }

        recordCommandOutcome(outcome, sessionId, speakReply)
        return true
    }

    private suspend fun recordCommandOutcome(
        outcome: ActionOutcome,
        sessionId: String?,
        speakReply: Boolean
    ) {
        val rawOutcome = outcome.message
        val cfg = settings.value
        val personalizedOutcome = GhostPersonaFormatter.personalizeCommandOutcome(
            outcome = rawOutcome,
            customName = cfg.userNickname,
            languageMode = cfg.languageMode,
            includeNameNow = nameThrottler.shouldIncludeName(cfg.userNickname)
        )

        GhostCompanionBus.updateReply(personalizedOutcome)

        val logStatus = when {
            !outcome.success && outcome.openedSettingsOnly -> "RESTRICTED"
            !outcome.success -> "FAILED"
            outcome.openedSettingsOnly -> "PANEL_OPENED"
            else -> "SUCCESS"
        }

        database.macroDao().insertLog(
            AutomationLogEntity(
                source = "COMMAND",
                summary = personalizedOutcome.take(220),
                status = logStatus
            )
        )

        if (sessionId != null) {
            database.chatDao().insertMessage(
                ChatMessageEntity(
                    sessionId = sessionId,
                    role = "model",
                    content = personalizedOutcome,
                    actionSummary = if (outcome.success) "Command Router" else "Command Router ($logStatus)"
                )
            )
            updateSessionPreview(sessionId, personalizedOutcome)
        }
        _commandFeedback.value = CommandFeedbackUi(
            message = personalizedOutcome,
            isSuccess = outcome.success,
            openedSettingsOnly = outcome.openedSettingsOnly
        )
        _statusBanner.value = personalizedOutcome
        if (speakReply) voiceEngine.speak(personalizedOutcome)
        else voiceEngine.notifyHandsFreeCycleCompleteWithoutSpeech()
    }

    private fun accessibilityCallOutcome(block: (GhostAccessibilityService) -> Boolean): ActionOutcome {
        val svc = GhostAccessibilityService.instance
            ?: return ActionOutcome(false, "Accessibility Service not enabled. Enable GHOST AI Accessibility Service first.")
        val ok = block(svc)
        return if (ok) {
            ActionOutcome(true, "Accessibility action executed.")
        } else {
            ActionOutcome(false, "Target element or gesture was unavailable on the current screen.")
        }
    }

    fun executePhoneControlAction(block: () -> ActionOutcome) {
        viewModelScope.launch {
            val outcome = block()
            recordCommandOutcome(outcome, sessionId = null, speakReply = settings.value.autoSpeakReplies)
        }
    }

    fun executeDirectCommand(commandText: String) {
        val clean = commandText.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val parsed = GhostCommandInterpreter.parse(clean)
            if (parsed is CommandIntent.GeneralAiQuery) {
                val msg = "Unsupported device command \"$clean\". Use AI Chat for open-ended queries, or enter a valid command (e.g., 'volume up', 'dial', 'open settings', 'battery settings', 'scroll down')."
                database.macroDao().insertLog(
                    AutomationLogEntity(source = "COMMAND", summary = msg.take(220), status = "UNSUPPORTED")
                )
                _commandFeedback.value = CommandFeedbackUi(message = msg, isSuccess = false)
                _statusBanner.value = msg
            } else {
                executeInterpretedCommand(parsed, null, settings.value.autoSpeakReplies)
            }
        }
    }

    fun confirmPendingSensitiveAction() {
        val pending = _pendingSensitiveAction.value ?: return
        _pendingSensitiveAction.value = null
        viewModelScope.launch {
            when (pending) {
                is PendingSensitiveAction.Call -> {
                    val res = comms.initiateCallAfterConfirmation(pending.target)
                    _commandFeedback.value = CommandFeedbackUi(res.message, res.success)
                    _statusBanner.value = res.message
                }
                is PendingSensitiveAction.WhatsApp -> {
                    val res = comms.launchWhatsApp(pending.target, pending.message)
                    _commandFeedback.value = CommandFeedbackUi(res.message, res.success)
                    _statusBanner.value = res.message
                }
                is PendingSensitiveAction.Sms -> {
                    val res = comms.sendSmsAfterConfirmation(pending.target, pending.message)
                    _commandFeedback.value = CommandFeedbackUi(res.message, res.success)
                    _statusBanner.value = res.message
                }
                is PendingSensitiveAction.RunMacro -> {
                    val report = macroEngine.runMacro(pending.macro, settings.value)
                    _lastMacroReport.value = report
                    _commandFeedback.value = CommandFeedbackUi("Completed ${report.macroName}", !report.cancelled)
                    _statusBanner.value = "Completed ${report.macroName}"
                }
            }
        }
    }

    fun dismissPendingSensitiveAction() {
        _pendingSensitiveAction.value = null
    }

    // Voice Controls (single-turn from AI Chat mic button vs continuous Hands-Free orb/service)
    fun startVoiceListening() {
        if (settings.value.micMuted || GhostCompanionBus.isMicMuted.value) {
            val msg = "Microphone is muted in Floating Companion / Voice controls."
            _statusBanner.value = msg
            GhostCompanionBus.updateState(CompanionOrbState.PAUSED, "Microphone muted", msg)
            return
        }
        val cfg = settings.value
        voiceEngine.startListening(
            languageMode = cfg.languageMode,
            onFinalResult = { spoken ->
                GhostCompanionBus.updateTranscript(spoken)
                sendUserMessage(spoken, speakReply = settings.value.autoSpeakReplies)
            },
            onError = { err ->
                _statusBanner.value = err
            }
        )
    }

    fun startHandsFreeListening() {
        if (settings.value.micMuted || GhostCompanionBus.isMicMuted.value) {
            val msg = "Microphone is muted in Floating Companion / Voice controls."
            _statusBanner.value = msg
            GhostCompanionBus.updateState(CompanionOrbState.PAUSED, "Microphone muted", msg)
            return
        }
        val cfg = settings.value
        GhostVoiceService.start(appContext, cfg.wakeWord, keepAliveOnly = true)
        voiceEngine.startHandsFreeLoop(
            languageMode = cfg.languageMode,
            requireWakeWord = cfg.wakeWordRequiredInHandsFree,
            wakeWord = cfg.wakeWord,
            onCommandRecognized = { command ->
                GhostCompanionBus.updateTranscript(command)
                sendUserMessage(command, speakReply = settings.value.autoSpeakReplies)
            },
            onError = { err ->
                _statusBanner.value = err
                GhostCompanionBus.updateState(CompanionOrbState.ERROR, "Voice error", err)
            }
        )
    }

    fun pauseHandsFreeListening() {
        voiceEngine.pauseHandsFree()
    }

    fun stopHandsFreeListening() {
        voiceEngine.stopHandsFreeLoop()
        if (handsFreeServiceRunning.value) {
            GhostVoiceService.stop(appContext)
        }
    }

    fun stopVoiceListening() = stopHandsFreeListening()
    fun interruptVoiceSpeaking() = voiceEngine.interruptSpeaking()

    fun stopVoicePlaybackAndListening() {
        chatTurnGeneration++
        activeChatJob?.cancel()
        if (_chatStreamState.value is AiStreamState.Loading || _chatStreamState.value is AiStreamState.Streaming) {
            _chatStreamState.value = AiStreamState.Idle
        }
        voiceEngine.interruptSpeaking()
        stopHandsFreeListening()
        _statusBanner.value = "Voice playback and listening stopped."
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        if (!enabled) {
            voiceEngine.interruptSpeaking()
        }
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(autoSpeakReplies = enabled) }
            _statusBanner.value = if (enabled) {
                "Speaker voice replies enabled."
            } else {
                "Speaker voice replies turned OFF."
            }
        }
    }

    fun toggleAutoSpeakReplies() {
        setAutoSpeakReplies(!settings.value.autoSpeakReplies)
    }

    fun toggleMicMute() {
        val next = !settings.value.micMuted
        if (next) {
            voiceEngine.interruptSpeaking()
            voiceEngine.pauseHandsFree()
        }
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(micMuted = next) }
            GhostCompanionBus.setMicMuted(appContext, next)
            _statusBanner.value = if (next) "Audio muted and playback stopped." else "Microphone unmuted."
        }
    }

    fun toggleScreenOffListening(enable: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(screenOffListeningEnabled = enable) }
            if (enable && !handsFreeServiceRunning.value) {
                GhostVoiceService.start(appContext, settings.value.wakeWord, keepAliveOnly = true)
            }
            refreshBackgroundStatus()
        }
    }

    fun toggleHandsFreeService(enable: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(handsFreeListeningEnabled = enable) }
            if (enable) {
                startHandsFreeListening()
            } else {
                stopHandsFreeListening()
            }
            refreshBackgroundStatus()
        }
    }

    fun restartVoiceService() {
        viewModelScope.launch {
            stopHandsFreeListening()
            prefsRepo.updateSettings { it.copy(handsFreeListeningEnabled = true) }
            startHandsFreeListening()
            _statusBanner.value = "Restarted GHOST Hands-Free Voice Service."
            refreshBackgroundStatus()
        }
    }

    fun toggleOverlayService(enable: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(floatingOverlayEnabled = enable) }
            if (enable) {
                GhostOverlayService.start(appContext)
            } else {
                GhostOverlayService.stop(appContext)
            }
            refreshBackgroundStatus()
        }
    }

    fun resetOverlayPosition() {
        GhostCompanionBus.resetPosition(appContext)
        if (overlayRunning.value) {
            GhostOverlayService.resetPosition(appContext)
        }
        _statusBanner.value = "Floating Companion orb position reset to default."
    }

    // Memory / Notes / Tasks / Reminders CRUD with optional Cloud Sync
    fun saveMemoryFact(fact: MemoryFactEntity) {
        viewModelScope.launch {
            val updated = fact.copy(updatedAt = System.currentTimeMillis())
            database.memoryDao().upsert(updated)
            if (settings.value.cloudSyncEnabled) {
                _cloudSyncState.value = "Syncing..."
                val res = cloudRepo.syncMemory(updated)
                _cloudSyncState.value = if (res.isSuccess) "Synced" else "Local Only (Sync error)"
            }
        }
    }

    fun deleteMemoryFact(id: String) {
        viewModelScope.launch {
            database.memoryDao().deleteById(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("memories", id)
            }
        }
    }

    fun saveNote(note: NoteEntity) {
        viewModelScope.launch {
            val updated = note.copy(updatedAt = System.currentTimeMillis())
            database.noteDao().upsert(updated)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncNote(updated)
            }
        }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch {
            database.noteDao().deleteById(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("notes", id)
            }
        }
    }

    fun saveTask(task: TaskEntity) {
        viewModelScope.launch {
            val updated = task.copy(updatedAt = System.currentTimeMillis())
            database.taskDao().upsert(updated)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncTask(updated)
            }
        }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch {
            database.taskDao().deleteById(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("tasks", id)
            }
        }
    }

    fun saveReminder(reminder: ReminderEntity) {
        viewModelScope.launch {
            val updated = reminder.copy(updatedAt = System.currentTimeMillis())
            database.reminderDao().upsert(updated)
            ReminderScheduler.scheduleReminder(appContext, updated)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncReminder(updated)
            }
        }
    }

    fun deleteReminder(id: String) {
        viewModelScope.launch {
            ReminderScheduler.cancelReminder(appContext, id)
            database.reminderDao().deleteById(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("reminders", id)
            }
        }
    }

    // Macros
    fun triggerMacro(macro: MacroEntity) {
        if (macro.requiresConfirmation && settings.value.confirmSensitiveActions) {
            _pendingSensitiveAction.value = PendingSensitiveAction.RunMacro(macro)
            return
        }
        viewModelScope.launch {
            val report = macroEngine.runMacro(macro, settings.value)
            _lastMacroReport.value = report
        }
    }

    fun stopMacro() = macroEngine.requestStop()

    fun saveCustomMacro(name: String, description: String, stepType: String, stepArg: String, confirm: Boolean) {
        viewModelScope.launch {
            val steps = JSONArray().apply {
                put(JSONObject().put("type", stepType).put("arg", stepArg))
            }.toString()
            val macro = MacroEntity(
                name = name.trim(),
                description = description.trim(),
                category = "CUSTOM",
                stepsJson = steps,
                requiresConfirmation = confirm,
                isBuiltIn = false
            )
            database.macroDao().upsert(macro)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncMacro(macro)
            }
        }
    }

    fun deleteMacro(id: String) {
        viewModelScope.launch {
            database.macroDao().deleteById(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("macros", id)
            }
        }
    }

    // Live Screen Vision
    fun requestScreenFrame() {
        ScreenCaptureService.requestFrame(appContext)
    }

    fun analyzeCurrentScreen(prompt: String) {
        val frame = latestScreenBitmap.value
        val accessibilityText = GhostAccessibilityService.instance?.readAccessibleScreenText().orEmpty()
        if (frame == null && accessibilityText.isBlank()) {
            _visionOutput.value = "No captured screen frame or Accessibility text available. Start Live Vision (with consent) or enable Accessibility Service."
            return
        }
        viewModelScope.launch {
            _visionBusy.value = true
            _visionOutput.value = ""
            try {
                val fullPrompt = buildString {
                    append(prompt)
                    if (accessibilityText.isNotBlank()) {
                        append("\n\nAccessible UI Tree:\n")
                        append(accessibilityText.take(3000))
                    }
                }
                val flow = if (frame != null) {
                    aiRepo.streamMultimodalBitmap(
                        modelName = settings.value.aiModel,
                        bitmap = frame,
                        prompt = fullPrompt,
                        systemPrompt = "You are GHOST Live Vision. Extract OCR text, identify buttons/labels, explain the screen, and suggest clear next actions."
                    )
                } else {
                    aiRepo.streamTextPrompt(
                        modelName = settings.value.aiModel,
                        prompt = fullPrompt
                    )
                }
                flow.collect { _visionOutput.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _visionOutput.value = "Live Vision error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _visionBusy.value = false
            }
        }
    }

    // Camera Intelligence
    fun analyzeCameraBitmap(bitmap: Bitmap, modePrompt: String) {
        _lastCapturedPhoto.value = bitmap
        viewModelScope.launch {
            _cameraBusy.value = true
            _cameraOutput.value = ""
            try {
                aiRepo.streamMultimodalBitmap(
                    modelName = settings.value.aiModel,
                    bitmap = bitmap,
                    prompt = modePrompt,
                    systemPrompt = "You are GHOST Camera Intelligence. Perform accurate object understanding, OCR, QR/barcode decoding, document scanning, label reading, or visual Q&A."
                ).collect { _cameraOutput.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _cameraOutput.value = "Camera AI error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _cameraBusy.value = false
            }
        }
    }

    // Workspace A: Coding Studio
    fun runCodingStudioTask(taskType: String, language: String, code: String, prompt: String) {
        viewModelScope.launch {
            _codingBusy.value = true
            _codingOutput.value = ""
            try {
                val fullPrompt = "Task: $taskType\nLanguage: $language\nInstruction: $prompt\n\nCode/Error:\n$code"
                aiRepo.streamTextPrompt(
                    modelName = settings.value.aiModel,
                    systemPrompt = "You are GHOST Coding Studio, an elite senior systems and mobile architect. Generate clean, production-grade code and concise explanations.",
                    prompt = fullPrompt
                ).collect { _codingOutput.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _codingOutput.value = "Coding Studio error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _codingBusy.value = false
            }
        }
    }

    fun saveCodingSession(title: String, language: String, code: String, notes: String) {
        viewModelScope.launch {
            val session = CodingSessionEntity(
                title = title.ifBlank { "$language Snippet" },
                language = language,
                code = code,
                notes = notes
            )
            database.workspaceDao().upsertCodingSession(session)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncCodingSession(session)
            }
            _statusBanner.value = "Saved coding session \"${session.title}\"."
        }
    }

    // Workspace B: Study Workspace
    fun generateStudyPack(topic: String, difficulty: String) {
        viewModelScope.launch {
            _studyBusy.value = true
            _studyError.value = null
            try {
                val jsonStr = aiRepo.generateStructuredJson(
                    modelName = settings.value.aiModel,
                    schema = GhostAiRepository.studyPackSchema,
                    prompt = "Create a comprehensive $difficulty study pack for: $topic. Include 4 flashcards, 3 multiple-choice quiz questions, and 4 study plan steps.",
                    maxTokens = 4096
                )
                val obj = JSONObject(jsonStr)
                val cardsArr = obj.getJSONArray("flashcards")
                val cards = (0 until cardsArr.length()).map { i ->
                    val c = cardsArr.getJSONObject(i)
                    StudyFlashcard(c.getString("front"), c.getString("back"))
                }
                val quizArr = obj.getJSONArray("quiz")
                val quiz = (0 until quizArr.length()).map { i ->
                    val q = quizArr.getJSONObject(i)
                    val optsArr = q.getJSONArray("options")
                    val opts = (0 until optsArr.length()).map { j -> optsArr.getString(j) }
                    StudyQuizQuestion(
                        question = q.getString("question"),
                        options = opts,
                        correctIndex = q.optInt("correctIndex", 0),
                        explanation = q.optString("explanation", "")
                    )
                }
                val planArr = obj.getJSONArray("studyPlanSteps")
                val plan = (0 until planArr.length()).map { planArr.getString(it) }

                _studyPack.value = StudyPackUi(
                    topic = obj.getString("topic"),
                    summary = obj.getString("summary"),
                    flashcards = cards,
                    quiz = quiz,
                    studyPlanSteps = plan
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _studyError.value = GhostAiRepository.formatFriendlyError(e)
            } finally {
                _studyBusy.value = false
            }
        }
    }

    fun explainWhiteboardBitmap(bitmap: Bitmap) {
        viewModelScope.launch {
            _studyBusy.value = true
            _studyError.value = null
            try {
                val buffer = StringBuilder()
                aiRepo.streamMultimodalBitmap(
                    modelName = settings.value.aiModel,
                    bitmap = bitmap,
                    prompt = "Read and explain the diagram, math, or notes drawn on this whiteboard.",
                    systemPrompt = "You are GHOST Study Tutor."
                ).collect { buffer.append(it) }
                _studyPack.value = StudyPackUi(
                    topic = "Whiteboard Analysis",
                    summary = buffer.toString(),
                    flashcards = emptyList(),
                    quiz = emptyList(),
                    studyPlanSteps = emptyList()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _studyError.value = GhostAiRepository.formatFriendlyError(e)
            } finally {
                _studyBusy.value = false
            }
        }
    }

    // Workspace C: Documents Vault
    fun inspectDocumentUri(uri: Uri) {
        viewModelScope.launch {
            _documentBusy.value = true
            try {
                val doc = withContext(Dispatchers.IO) {
                    DocumentVaultEngine.inspectDocument(appContext, uri)
                }
                _importedDocument.value = doc
                _documentSummary.value = ""
            } catch (e: Exception) {
                _statusBanner.value = "Document read error: ${e.localizedMessage}"
            } finally {
                _documentBusy.value = false
            }
        }
    }

    fun summarizeImportedDocument() {
        val doc = _importedDocument.value ?: return
        viewModelScope.launch {
            _documentBusy.value = true
            _documentSummary.value = ""
            try {
                val flow = if (doc.pdfPreviewBitmap != null) {
                    aiRepo.streamMultimodalBitmap(
                        modelName = settings.value.aiModel,
                        bitmap = doc.pdfPreviewBitmap,
                        prompt = "Summarize this PDF document (${doc.fileName}, ${doc.pageCount} pages) and extract key action items."
                    )
                } else {
                    aiRepo.streamTextPrompt(
                        modelName = settings.value.aiModel,
                        prompt = "Summarize and organize key takeaways from ${doc.fileName}:\n\n${doc.extractedText.take(15000)}"
                    )
                }
                flow.collect { _documentSummary.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _documentSummary.value = "Summary error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _documentBusy.value = false
            }
        }
    }

    fun exportTextAsPdf(uri: Uri, title: String, body: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                DocumentVaultEngine.writePdfToUri(appContext, uri, title, body)
            }
            _statusBanner.value = if (ok) "PDF created and saved successfully." else "Failed to write PDF file."
        }
    }

    // Workspace D: Markets Workspace
    fun refreshMarkets() {
        viewModelScope.launch {
            _marketBusy.value = true
            _marketSnapshot.value = MarketDataService.fetchCryptoMarketSnapshot()
            _marketBusy.value = false
        }
    }

    fun researchMarketAsset(query: String) {
        viewModelScope.launch {
            _marketBusy.value = true
            _marketResearch.value = ""
            try {
                aiRepo.streamTextPrompt(
                    modelName = settings.value.aiModel,
                    systemPrompt = "You are GHOST Financial Research Analyst. Provide educational stock/crypto thesis, risk factors, and volatility disclaimers. Never fabricate live prices.",
                    prompt = "Provide structured market research, bull/bear thesis, and risk explanation for: $query"
                ).collect { _marketResearch.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _marketResearch.value = "Market research error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _marketBusy.value = false
            }
        }
    }

    // Workspace E: Marketing Studio
    fun generateMarketingCampaign(product: String, goal: String) {
        viewModelScope.launch {
            _marketingBusy.value = true
            try {
                val jsonStr = aiRepo.generateStructuredJson(
                    modelName = settings.value.aiModel,
                    schema = GhostAiRepository.marketingCampaignSchema,
                    prompt = "Build a marketing campaign for \"$product\" with goal \"$goal\". Include 3 hooks, 3 captions, a 4-day content calendar, and a strategy report.",
                    maxTokens = 4096
                )
                val obj = JSONObject(jsonStr)
                val hooks = obj.getJSONArray("hooks").let { arr -> (0 until arr.length()).map { arr.getString(it) } }
                val captions = obj.getJSONArray("captions").let { arr -> (0 until arr.length()).map { arr.getString(it) } }
                val days = obj.getJSONArray("calendarDays").let { arr ->
                    (0 until arr.length()).map {
                        val d = arr.getJSONObject(it)
                        MarketingCalendarDay(d.getString("day"), d.getString("channel"), d.getString("deliverable"))
                    }
                }
                _marketingCampaign.value = MarketingCampaignUi(
                    campaignName = obj.getString("campaignName"),
                    targetAudience = obj.getString("targetAudience"),
                    hooks = hooks,
                    captions = captions,
                    calendarDays = days,
                    reportSummary = obj.getString("reportSummary")
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusBanner.value = "Marketing Studio error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _marketingBusy.value = false
            }
        }
    }

    // Workspace F: Visual Scan
    fun analyzeVisualScanBitmap(bitmap: Bitmap, prompt: String) {
        viewModelScope.launch {
            _visualScanBusy.value = true
            _visualScanOutput.value = ""
            try {
                aiRepo.streamMultimodalBitmap(
                    modelName = settings.value.aiModel,
                    bitmap = bitmap,
                    prompt = prompt
                ).collect { _visualScanOutput.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _visualScanOutput.value = "Visual Scan error: ${GhostAiRepository.formatFriendlyError(e)}"
            } finally {
                _visualScanBusy.value = false
            }
        }
    }

    // Workspace G: Living Wiki
    fun saveWikiEntry(title: String, topic: String, summary: String, body: String) {
        viewModelScope.launch {
            val entry = WikiEntryEntity(
                title = title.trim(),
                topic = topic.ifBlank { "General" }.trim(),
                summary = summary.trim(),
                body = body.trim()
            )
            database.workspaceDao().upsertWikiEntry(entry)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.syncWikiEntry(entry)
            }
        }
    }

    fun deleteWikiEntry(id: String) {
        viewModelScope.launch {
            database.workspaceDao().deleteWikiEntry(id)
            if (settings.value.cloudSyncEnabled) {
                cloudRepo.deleteDocument("wikiEntries", id)
            }
        }
    }

    // Encrypted Backup & Restore
    fun exportEncryptedBackup(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            try {
                val payload = GhostBackupPayload(
                    exportedAt = System.currentTimeMillis(),
                    memories = database.memoryDao().getAllOnce(),
                    notes = database.noteDao().getAllOnce(),
                    tasks = database.taskDao().getAllOnce(),
                    reminders = database.reminderDao().getAllOnce(),
                    settings = settings.value
                )
                val encryptedJson = withContext(Dispatchers.Default) {
                    EncryptedBackupManager.encryptBackup(payload, passphrase)
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(encryptedJson.toByteArray(Charsets.UTF_8))
                    }
                }
                _backupVerification.value = BackupVerificationResult(
                    valid = true,
                    exportedAt = payload.exportedAt,
                    countsSummary = "Exported ${payload.memories.size} facts, ${payload.notes.size} notes, ${payload.tasks.size} tasks, ${payload.reminders.size} reminders (AES-256-GCM)."
                )
                _statusBanner.value = "Encrypted AES-256-GCM backup exported."
            } catch (e: Exception) {
                _statusBanner.value = "Backup export failed: ${e.localizedMessage}"
            }
        }
    }

    fun restoreEncryptedBackup(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                }
                val (payload, verification) = withContext(Dispatchers.Default) {
                    EncryptedBackupManager.decryptAndVerifyBackup(json, passphrase)
                }
                payload.memories.forEach { database.memoryDao().upsert(it) }
                payload.notes.forEach { database.noteDao().upsert(it) }
                payload.tasks.forEach { database.taskDao().upsert(it) }
                payload.reminders.forEach {
                    database.reminderDao().upsert(it)
                    ReminderScheduler.scheduleReminder(appContext, it)
                }
                prefsRepo.updateSettings { payload.settings }
                _backupVerification.value = verification
                _statusBanner.value = "Backup verified & restored: ${verification.countsSummary}"
            } catch (e: Exception) {
                _backupVerification.value = BackupVerificationResult(
                    valid = false,
                    exportedAt = 0L,
                    countsSummary = "",
                    error = e.localizedMessage ?: "Decryption or SHA-256 verification failed."
                )
                _statusBanner.value = "Backup restore failed: ${e.localizedMessage}"
            }
        }
    }

    fun clearAllLocalData() {
        viewModelScope.launch {
            database.chatDao().clearAllMessages()
            database.chatDao().clearAllSessions()
            database.memoryDao().clearAll()
            database.noteDao().clearAll()
            database.taskDao().clearAll()
            database.reminderDao().clearAll()
            database.macroDao().clearLogs()
            database.workspaceDao().clearDiagnostics()
            prefsRepo.resetDefaults()
            customNameVault.resetCustomName(userId)
            nameThrottler.reset()
            GhostCompanionBus.setCustomUserName(appContext, "")
            ensureDefaultSession()
            _statusBanner.value = "All local assistant data and preferences cleared."
        }
    }

    fun updateSettings(transform: (GhostSettings) -> GhostSettings) {
        viewModelScope.launch {
            prefsRepo.updateSettings(transform)
        }
    }

    fun refreshPermissions() {
        _permissions.value = GhostPermissionCatalog.evaluateAll(appContext)
        refreshBackgroundStatus()
    }

    fun refreshBackgroundStatus() {
        _backgroundStatus.value = GhostPermissionCatalog.evaluateBackgroundOperation(appContext)
    }

    fun logDiagnostic(level: String, component: String, message: String) {
        viewModelScope.launch {
            database.workspaceDao().insertDiagnostic(
                DiagnosticLogEntity(level = level, component = component, message = message)
            )
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun applyGlobalIdentity(
        config: com.example.admin.GlobalAppConfig,
        userCustomName: String,
        userNickname: String = ""
    ) {
        val resolvedName = if (config.allowUserAssistantRename && userCustomName.isNotBlank()) {
            userCustomName
        } else {
            config.assistantName.ifBlank { "GHOST AI" }
        }
        aiRepo.updateAssistantIdentity(resolvedName, config.personalityPrompt, userNickname)
    }

    fun clearMacroReport() {
        _lastMacroReport.value = null
    }

    override fun onCleared() {
        GhostCompanionBus.registerHandler(null)
        voiceEngine.release()
        super.onCleared()
    }

    companion object {
        fun evaluateLiveServiceStatus(
            isOnline: Boolean,
            apiConfig: GeminiApiConfigUiState,
            diagResult: GeminiDiagnosticResult?,
            streamState: AiStreamState,
            lastGeminiCallSucceeded: Boolean?,
            webSearchCapable: Boolean,
            youtubeSearchCapable: Boolean,
            hasCameraOrVisionHardware: Boolean,
            cloudSyncEnabled: Boolean,
            hasSignedInUser: Boolean,
            cloudSyncState: String
        ): LiveServiceStatusSummary {
            val geminiPair: Pair<GeminiConnectionBadgeState, String> = when {
                !isOnline -> GeminiConnectionBadgeState.DISCONNECTED to "Disconnected (Offline)"
                apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY && !apiConfig.hasSavedKey ->
                    GeminiConnectionBadgeState.DISCONNECTED to "Disconnected (No Personal Key)"
                diagResult != null && !diagResult.success ->
                    GeminiConnectionBadgeState.ERROR to "Error: ${diagResult.detail.take(80)}"
                streamState is AiStreamState.Error ->
                    GeminiConnectionBadgeState.ERROR to "Error: ${streamState.message.take(80)}"
                apiConfig.connectionState == ApiConnectionState.FAILED ->
                    GeminiConnectionBadgeState.ERROR to "Error: ${apiConfig.statusDetail.take(80)}"
                lastGeminiCallSucceeded == false ->
                    GeminiConnectionBadgeState.ERROR to "Error on last request"
                diagResult?.success == true ||
                    apiConfig.connectionState == ApiConnectionState.CONNECTED ||
                    lastGeminiCallSucceeded == true ->
                    GeminiConnectionBadgeState.CONNECTED to "Connected (${diagResult?.modelUsed ?: apiConfig.personalModelId.ifBlank { "Verified" }})"
                apiConfig.engineMode == AiEngineMode.FIREBASE_AI_LOGIC ->
                    GeminiConnectionBadgeState.CONNECTED to "Connected (Firebase AI Logic)"
                else ->
                    GeminiConnectionBadgeState.DISCONNECTED to "Key Saved (Tap Test in API Settings)"
            }

            val geminiOk = geminiPair.first == GeminiConnectionBadgeState.CONNECTED
            val syncConnected = isOnline && cloudSyncEnabled && hasSignedInUser &&
                !cloudSyncState.contains("error", ignoreCase = true)

            return LiveServiceStatusSummary(
                geminiStatus = geminiPair.first,
                geminiDetail = geminiPair.second,
                webSearchAvailable = isOnline && webSearchCapable,
                youtubeSearchAvailable = isOnline && youtubeSearchCapable,
                visionOcrAvailable = isOnline && geminiOk && hasCameraOrVisionHardware,
                cloudSyncConnected = syncConnected
            )
        }
    }
}
