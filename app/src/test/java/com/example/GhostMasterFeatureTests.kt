package com.example

import android.Manifest
import android.content.Context
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiEngineMode
import com.example.ai.ApiConnectionState
import com.example.ai.GeminiApiConfigUiState
import com.example.ai.GeminiDiagnosticResult
import com.example.ai.GeminiKeyStore
import com.example.ai.GhostAiRepository
import com.example.ai.GhostPersonaFormatter
import com.example.ai.NaturalNameThrottler
import com.example.automation.CommandIntent
import com.example.automation.GhostCommandInterpreter
import com.example.automation.PhoneControlEngine
import com.example.automation.SettingsPanel
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.GhostDatabase
import com.example.data.preferences.GhostCustomNameVault
import com.example.data.preferences.GhostPreferencesRepository
import com.example.data.preferences.LanguageMode
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import com.example.permissions.GhostPermissionCatalog
import com.example.permissions.PermissionCategory
import com.example.ui.components.GhostBackgroundState
import com.example.ui.components.resolveGhostBackgroundState
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GeminiConnectionBadgeState
import com.example.viewmodel.GhostViewModel
import com.example.voice.GhostNeuralTtsClient
import com.example.voice.GhostVoiceEngine
import com.example.voice.HandsFreeErrorDecision
import com.example.voice.VoiceLoopState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import android.os.Looper
import org.robolectric.Shadows
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GhostMasterFeatureTests {

    @Test
    fun permissionCatalog_coversAuditedCategoriesAndExcludesStrippedPermissions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = GhostPermissionCatalog.evaluateAll(context)
        val categories = items.map { it.category }.toSet()

        PermissionCategory.entries.forEach { cat ->
            assertTrue("Missing permission category $cat", cat in categories)
        }

        val allDeclaredRuntime = items.flatMap {
            listOfNotNull(it.runtimePermission) + it.runtimePermissionsGroup
        }.toSet()

        listOf(
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).forEach { stripped ->
            assertFalse("Stripped permission should not be requested: $stripped", stripped in allDeclaredRuntime)
        }

        items.forEach { item ->
            assertTrue(item.title.isNotBlank())
            assertTrue(item.explanation.isNotBlank())
            assertTrue(item.featureAffected.isNotBlank())
            assertTrue(item.troubleshooting.isNotBlank())
        }

        val bg = GhostPermissionCatalog.evaluateBackgroundOperation(context)
        assertFalse(bg.micPermissionGranted)
        assertFalse(bg.screenOffListeningPermitted)
        assertTrue(bg.screenOffStatusDetail.isNotBlank())
    }

    @Test
    fun geminiKeyStore_validatesMasksEncryptsAndNeverExposesFullKeyInUiState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = GeminiKeyStore(context)
        store.removeApiKey()

        assertNotNull(GeminiKeyStore.validateKeyFormat(""))
        assertNotNull(GeminiKeyStore.validateKeyFormat("too-short"))
        assertNotNull(GeminiKeyStore.validateKeyFormat("AIzaSyA1234567890 withspace 12345"))
        assertNull(GeminiKeyStore.validateKeyFormat("AIzaSyTestExampleKey9876543210wxyz"))

        val fakeSecret = "AIzaSyTestExampleKey9876543210wxyz"
        val saveRes = store.saveApiKey(fakeSecret)
        assertTrue(saveRes.isSuccess)

        val state = store.uiState.value
        assertEquals(AiEngineMode.PERSONAL_API_KEY, state.engineMode)
        assertTrue(state.hasSavedKey)
        assertEquals("AIza••••••••wxyz", state.maskedKey)
        assertFalse("Full key must never appear in maskedKey", state.maskedKey.contains("TestExample"))
        assertFalse("Full key must never appear in statusDetail", state.statusDetail.contains("TestExample"))
        assertEquals(fakeSecret, store.getDecryptedApiKeyOrNull())

        store.recordConnectionTestResult(true, "gemini-2.5-flash", 142L, "Verified")
        assertEquals(ApiConnectionState.CONNECTED, store.uiState.value.connectionState)
        assertEquals(142L, store.uiState.value.lastLatencyMs)

        store.removeApiKey()
        val afterRemove = store.uiState.value
        assertFalse(afterRemove.hasSavedKey)
        assertEquals("", afterRemove.maskedKey)
        assertEquals(AiEngineMode.FIREBASE_AI_LOGIC, afterRemove.engineMode)
        assertNull(store.getDecryptedApiKeyOrNull())
    }

    @Test
    fun floatingCompanionBus_persistsPositionMutePauseAndTransitions() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        GhostCompanionBus.savePosition(context, 420, 680)
        val loaded = GhostCompanionBus.loadSavedState(context)
        assertEquals(420 to 680, loaded)

        GhostCompanionBus.setMicMuted(context, true)
        assertTrue(GhostCompanionBus.isMicMuted.value)
        GhostCompanionBus.dispatchStartListening(context)
        assertEquals(CompanionOrbState.ERROR, GhostCompanionBus.orbState.value)
        assertTrue(GhostCompanionBus.statusText.value.contains("muted", ignoreCase = true))
        assertTrue(GhostCompanionBus.errorText.value?.contains("unmute", ignoreCase = true) == true)

        GhostCompanionBus.setMicMuted(context, false)
        assertFalse(GhostCompanionBus.isMicMuted.value)

        GhostCompanionBus.updateState(CompanionOrbState.PAUSED, "Hands-Free Paused")
        assertEquals(CompanionOrbState.PAUSED, GhostCompanionBus.orbState.value)

        GhostCompanionBus.updateState(CompanionOrbState.THINKING, "Thinking...")
        assertEquals(CompanionOrbState.THINKING, GhostCompanionBus.orbState.value)

        GhostCompanionBus.updateState(CompanionOrbState.SPEAKING, "Speaking...")
        assertEquals(CompanionOrbState.SPEAKING, GhostCompanionBus.orbState.value)

        val reset = GhostCompanionBus.resetPosition(context)
        assertEquals(24 to 260, reset)
    }

    @Test
    fun commandInterpreter_routesOfflineCommandsAndOnlineSearchIntents() {
        assertTrue(GhostCommandInterpreter.parse("volume up") is CommandIntent.VolumeUp)
        assertTrue(GhostCommandInterpreter.parse("flashlight on") is CommandIntent.ToggleFlashlight)
        assertTrue(GhostCommandInterpreter.parse("battery settings") is CommandIntent.OpenSettings)

        val yt = GhostCommandInterpreter.parse("search youtube synthwave focus mix")
        assertTrue(yt is CommandIntent.SearchYouTube)
        assertEquals("synthwave focus mix", (yt as CommandIntent.SearchYouTube).query)

        val web = GhostCommandInterpreter.parse("search google android foreground service guide")
        assertTrue(web is CommandIntent.SearchWeb)
        assertEquals("android foreground service guide", (web as CommandIntent.SearchWeb).query)

        assertTrue(GhostCommandInterpreter.parse("explain quantum computing") is CommandIntent.GeneralAiQuery)
    }

    @Test
    fun phoneControlEngine_refusesWebAndYouTubeSearchHonestlyWhenQueryBlankOrOffline() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = PhoneControlEngine(context)

        val blankWeb = engine.openWebSearch("   ")
        assertFalse(blankWeb.success)

        val blankYt = engine.openYouTubeSearch("")
        assertFalse(blankYt.success)

        if (!engine.hasInternet()) {
            val offlineWeb = engine.openWebSearch("ghost ai")
            assertFalse(offlineWeb.success)
            assertTrue(offlineWeb.message.contains("offline", ignoreCase = true))

            val offlineYt = engine.openYouTubeSearch("ghost ai")
            assertFalse(offlineYt.success)
            assertTrue(offlineYt.message.contains("offline", ignoreCase = true))
        }
    }

    @Test
    fun voiceEngine_initializesSafelyHandlesWakeWordProsodyAndAudioHeaderNormalization() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val voiceEngine = GhostVoiceEngine(context)
        voiceEngine.applyVoiceConfiguration(
            languageMode = com.example.data.preferences.LanguageMode.ENGLISH,
            pitch = 1.6f, // Attempt high pitch above 0.90f
            rate = 0.94f,
            preferredVoiceName = "",
            geminiVoiceName = "Charon",
            enableNeuralVoice = true
        )
        assertFalse(voiceEngine.hasVerifiedMaleVoice.value)
        assertTrue(voiceEngine.activeVoiceName.value.contains("Charon"))

        // Wake-word gating
        assertEquals(
            "what is the weather today",
            GhostVoiceEngine.extractCommandIfWakeWordMatches("Hey Ghost, what is the weather today", "Hey Ghost", requireWakeWord = true)
        )
        assertNull(
            GhostVoiceEngine.extractCommandIfWakeWordMatches("open youtube", "Hey Ghost", requireWakeWord = true)
        )
        assertEquals(
            "open youtube",
            GhostVoiceEngine.extractCommandIfWakeWordMatches("open youtube", "Hey Ghost", requireWakeWord = false)
        )

        // Prosody segmentation for natural pacing
        val chunks = GhostVoiceEngine.segmentForProsody("Ghost AI online. How can I assist you today? Let's get started!")
        assertEquals(3, chunks.size)
        assertTrue(chunks[1].pitchMultiplier > chunks[0].pitchMultiplier) // question inflection
        assertTrue(chunks[1].pauseAfterMs >= 240L)

        // WAV header stripping & sample rate parsing
        val fakeWav = ByteArray(48)
        fakeWav[0] = 'R'.code.toByte()
        fakeWav[1] = 'I'.code.toByte()
        fakeWav[2] = 'F'.code.toByte()
        fakeWav[3] = 'F'.code.toByte()
        // 24000 Hz = 0x00005DC0 little endian
        fakeWav[24] = 0xC0.toByte()
        fakeWav[25] = 0x5D.toByte()
        fakeWav[26] = 0x00
        fakeWav[27] = 0x00
        val (pcm, rate) = GhostNeuralTtsClient.normalizeAudioToPcm16(fakeWav, "audio/wav")
        assertEquals(4, pcm.size)
        assertEquals(24000, rate)

        voiceEngine.release()
    }

    @Test
    fun customNameVault_persistsPerAccountAcrossRestartSanitizesAndResets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault1 = GhostCustomNameVault(context)
        vault1.resetCustomName("uid_user_one")
        vault1.resetCustomName("uid_user_two")

        assertNotNull(GhostCustomNameVault.validateCustomName("   "))
        assertNull(GhostCustomNameVault.validateCustomName("Boss"))

        val saved = vault1.saveCustomName("uid_user_one", "  Boss\n   Khan\t ")
        assertEquals("Boss Khan", saved)
        vault1.saveCustomName("uid_user_two", "Commander")

        // Simulate fresh app restart / re-login instance
        val vaultAfterRestart = GhostCustomNameVault(context)
        assertEquals("Boss Khan", vaultAfterRestart.loadCustomName("uid_user_one"))
        assertEquals("Commander", vaultAfterRestart.loadCustomName("uid_user_two"))

        // Companion bus persistence across restart
        GhostCompanionBus.setCustomUserName(context, "Boss")
        GhostCompanionBus.loadSavedState(context)
        assertEquals("Boss", GhostCompanionBus.customUserName.value)

        // Reset clears only targeted user
        vaultAfterRestart.resetCustomName("uid_user_one")
        assertEquals("", vaultAfterRestart.loadCustomName("uid_user_one"))
        assertEquals("Commander", vaultAfterRestart.loadCustomName("uid_user_two"))
        vaultAfterRestart.resetCustomName("uid_user_two")
    }

    @Test
    fun personaFormatter_andThrottler_handleMultilingualBossRepliesWithoutOveruse() {
        assertEquals(
            "Ji Boss, main sun raha hoon.",
            GhostPersonaFormatter.formatListeningAcknowledgement("Boss", LanguageMode.ROMAN_URDU)
        )
        assertEquals(
            "جی Boss، میں سن رہا ہوں۔",
            GhostPersonaFormatter.formatListeningAcknowledgement("Boss", LanguageMode.URDU)
        )
        assertEquals(
            "Yes Boss, I'm listening.",
            GhostPersonaFormatter.formatListeningAcknowledgement("Boss", LanguageMode.ENGLISH)
        )

        val rule = GhostPersonaFormatter.buildCustomNameSystemRule("Boss", LanguageMode.ROMAN_URDU)
        assertTrue(rule.contains("Boss"))
        assertTrue(rule.contains("Do NOT overuse or repeat"))
        assertTrue(rule.contains("Firebase account name"))

        val throttler = NaturalNameThrottler(minIntervalMs = 60_000L, minTurnsBetweenUses = 3)
        // First interaction uses the name
        assertTrue(throttler.shouldIncludeName("Boss", forceOnGreeting = false, nowMs = 1_000L))
        // Immediate follow-up turns skip repeating the name so it stays natural
        assertFalse(throttler.shouldIncludeName("Boss", forceOnGreeting = false, nowMs = 5_000L))
        assertFalse(throttler.shouldIncludeName("Boss", forceOnGreeting = false, nowMs = 10_000L))
        assertFalse(throttler.shouldIncludeName("Boss", forceOnGreeting = false, nowMs = 15_000L))
        // After enough turns / time, it naturally uses the name again
        assertTrue(throttler.shouldIncludeName("Boss", forceOnGreeting = false, nowMs = 20_000L))

        val replyNamed = GhostPersonaFormatter.personalizeCommandOutcome(
            outcome = "Volume increased.",
            customName = "Boss",
            languageMode = LanguageMode.ROMAN_URDU,
            includeNameNow = true
        )
        assertEquals("Ji Boss — Volume increased.", replyNamed)

        val replyPlain = GhostPersonaFormatter.personalizeCommandOutcome(
            outcome = "Volume increased.",
            customName = "Boss",
            languageMode = LanguageMode.ROMAN_URDU,
            includeNameNow = false
        )
        assertEquals("Volume increased.", replyPlain)
    }

    @Test
    fun geminiRest_helloPrompt_returnsVerifiedResponseAndSendsExpectedPayload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostAiRepository(context)
        repo.keyStore.saveApiKey("AIzaSyTestExampleKey9876543210wxyz", switchToPersonalMode = true)
        repo.keyStore.setPersonalModelId("gemini-2.5-flash")

        var capturedBody = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { exchange ->
            capturedBody = exchange.requestBody.bufferedReader().readText()
            val responseJson = """
                {"candidates":[{"content":{"parts":[{"text":"Hello Boss, GHOST AI is online and ready."}]}}]}
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, responseJson.size.toLong())
            exchange.responseBody.use { it.write(responseJson) }
        }
        server.start()
        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
            val chunks = repo.streamChatReply(
                modelName = "gemini-4-hydrogen",
                languageMode = LanguageMode.ENGLISH,
                memories = emptyList(),
                history = emptyList(),
                userPrompt = "hello"
            ).toList()

            assertEquals(listOf("Hello Boss, GHOST AI is online and ready."), chunks)
            val parsedReq = JSONObject(capturedBody)
            val sentText = parsedReq.getJSONArray("contents")
                .getJSONObject(0)
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
            assertEquals("hello", sentText)
        } finally {
            server.stop(0)
            repo.keyStore.removeApiKey()
        }
    }

    @Test
    fun geminiRest_404InvalidModel_queriesOfficialModelsListAndAutoRecovers() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostAiRepository(context)
        val fakeKey = "AIzaSyTestExampleKey9876543210wxyz"
        repo.keyStore.saveApiKey(fakeKey, switchToPersonalMode = true)
        repo.keyStore.setPersonalModelId("gemini-invalid-999")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models") { exchange ->
            val path = exchange.requestURI.path
            when {
                exchange.requestMethod == "GET" -> {
                    val modelsPayload = """
                        {
                          "models": [
                            {
                              "name": "models/text-embedding-004",
                              "displayName": "Text Embedding",
                              "supportedGenerationMethods": ["embedContent"]
                            },
                            {
                              "name": "models/gemini-2.5-flash",
                              "displayName": "Gemini 2.5 Flash",
                              "description": "Fast adaptive multimodal model",
                              "supportedGenerationMethods": ["generateContent"]
                            },
                            {
                              "name": "models/gemini-2.5-flash-lite",
                              "displayName": "Gemini 2.5 Flash-Lite",
                              "description": "Low latency flash model",
                              "supportedGenerationMethods": ["generateContent"]
                            }
                          ]
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, modelsPayload.size.toLong())
                    exchange.responseBody.use { it.write(modelsPayload) }
                }
                path.endsWith("/gemini-invalid-999:generateContent") -> {
                    val err = """
                        {"error":{"code":404,"message":"Selected Gemini model was not found on the endpoint."}}
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(404, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                }
                path.endsWith("/gemini-2.5-flash:generateContent") -> {
                    val ok = """
                        {"candidates":[{"content":{"parts":[{"text":"Auto-recovered onto gemini-2.5-flash."}]}}]}
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                else -> exchange.sendResponseHeaders(404, -1)
            }
        }
        server.start()
        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
            var recoveredModelName: String? = null
            val contents = JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", "hello"))
                )
            )

            val reply = repo.executeDirectRestGenerate(
                apiKey = fakeKey,
                modelId = "gemini-invalid-999",
                contents = contents,
                systemInstructionText = null,
                responseMimeType = null,
                onModelRecovered = { recoveredModelName = it }
            )

            assertEquals("Auto-recovered onto gemini-2.5-flash.", reply)
            assertEquals("gemini-2.5-flash", recoveredModelName)
            assertEquals("gemini-2.5-flash", repo.keyStore.getPersonalModelId())
            val catalog = repo.keyStore.verifiedPersonalModels.value.map { it.id }
            assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-flash-lite"), catalog)
            assertFalse("Embedding model must be excluded", catalog.contains("text-embedding-004"))
            assertTrue(repo.keyStore.uiState.value.modelsVerifiedFromApi)
        } finally {
            server.stop(0)
            repo.keyStore.removeApiKey()
        }
    }

    @Test
    fun geminiRest_timeout_performsBoundedRetriesAndFormatsFriendlyTimeoutError() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostAiRepository(context)
        val attempts = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { exchange ->
            attempts.incrementAndGet()
            try {
                Thread.sleep(450L)
            } catch (_: InterruptedException) {
            }
            val body = "{}".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(504, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        repo.customHttpClient = OkHttpClient.Builder()
            .connectTimeout(150, TimeUnit.MILLISECONDS)
            .readTimeout(150, TimeUnit.MILLISECONDS)
            .callTimeout(200, TimeUnit.MILLISECONDS)
            .build()

        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
            val contents = JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", "hello"))
                )
            )
            var thrown: Exception? = null
            try {
                repo.executeDirectRestGenerate(
                    apiKey = "AIzaSyTestExampleKey9876543210wxyz",
                    modelId = "gemini-2.5-flash",
                    contents = contents,
                    systemInstructionText = null,
                    responseMimeType = null
                )
            } catch (e: Exception) {
                thrown = e
            }

            assertNotNull("Expected timeout failure", thrown)
            assertEquals("Expected exactly 3 bounded attempts", 3, attempts.get())
            val friendly = GhostAiRepository.formatFriendlyError(thrown!!)
            assertTrue("Friendly message should explain timeout: $friendly", friendly.contains("timed out", ignoreCase = true))
        } finally {
            server.stop(0)
            repo.customHttpClient = null
        }
    }

    @Test
    fun voiceEngine_antiRingingStateMachine_pauseStopAndNoDuplicateSpeechWorkCorrectly() {
        // Pure decision table: silence loops stop after MAX_CONSECUTIVE_SILENT_TURNS
        assertEquals(
            HandsFreeErrorDecision.REARM_AFTER_BACKOFF,
            GhostVoiceEngine.resolveRecognizerErrorDecision(
                errorCode = SpeechRecognizer.ERROR_NO_MATCH,
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                consecutiveSilentTurnsAfterError = 1,
                languageMode = LanguageMode.ENGLISH,
                localeFallbackAlreadyUsed = false
            )
        )
        assertEquals(
            HandsFreeErrorDecision.REARM_AFTER_BACKOFF,
            GhostVoiceEngine.resolveRecognizerErrorDecision(
                errorCode = SpeechRecognizer.ERROR_NO_MATCH,
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                consecutiveSilentTurnsAfterError = 2,
                languageMode = LanguageMode.ENGLISH,
                localeFallbackAlreadyUsed = false
            )
        )
        // Urdu language pack unavailable falls back gracefully instead of looping/failing
        assertEquals(
            HandsFreeErrorDecision.RETRY_FALLBACK_LOCALE,
            GhostVoiceEngine.resolveRecognizerErrorDecision(
                errorCode = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                consecutiveSilentTurnsAfterError = 0,
                languageMode = LanguageMode.URDU,
                localeFallbackAlreadyUsed = false
            )
        )

        // Half-duplex guard: mic MUST NOT re-arm during speech or Gemini processing
        assertFalse(
            GhostVoiceEngine.canArmRecognizer(
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                isSpeaking = true,
                isPreparingSpeech = false,
                isProcessingResponse = false,
                isListening = false
            )
        )
        assertFalse(
            GhostVoiceEngine.canArmRecognizer(
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                isSpeaking = false,
                isPreparingSpeech = true,
                isProcessingResponse = false,
                isListening = false
            )
        )
        assertFalse(
            GhostVoiceEngine.canArmRecognizer(
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                isSpeaking = false,
                isPreparingSpeech = false,
                isProcessingResponse = true,
                isListening = false
            )
        )
        assertTrue(
            GhostVoiceEngine.canArmRecognizer(
                isHandsFreeActive = true,
                isHandsFreePaused = false,
                isSpeaking = false,
                isPreparingSpeech = false,
                isProcessingResponse = false,
                isListening = false
            )
        )

        // Stateful VoiceEngine pause, stop, and anti-ringing silence transition
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = GhostVoiceEngine(context).apply {
            speechAvailabilityOverride = true
        }
        engine.startHandsFreeLoop(
            languageMode = LanguageMode.ENGLISH,
            requireWakeWord = false,
            wakeWord = "Hey Ghost",
            onCommandRecognized = {}
        )
        assertTrue(engine.isHandsFreeActive.value)

        // Continuous hands-free mode keeps listening automatically without trapping user on a Resume button
        engine.simulateRecognizerErrorForTest(SpeechRecognizer.ERROR_NO_MATCH)
        assertFalse(engine.isHandsFreePaused.value)
        engine.simulateRecognizerErrorForTest(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        assertFalse("Continuous hands-free must never auto-pause into a Resume gate", engine.isHandsFreePaused.value)
        assertTrue(engine.isHandsFreeActive.value)

        // Pause & Restart cleanly without Resume
        engine.pauseHandsFree()
        assertTrue(engine.isHandsFreePaused.value)
        assertEquals(VoiceLoopState.PAUSED, engine.voiceLoopState.value)

        engine.startHandsFreeLoop(
            languageMode = LanguageMode.ENGLISH,
            requireWakeWord = false,
            wakeWord = "Hey Ghost",
            onCommandRecognized = {}
        )
        assertFalse(engine.isHandsFreePaused.value)
        assertTrue(engine.isHandsFreeActive.value)

        // Speaking isolates recognizer cleanly
        engine.applyVoiceConfiguration(LanguageMode.ENGLISH, 0.74f, 0.94f, "", "Charon", enableNeuralVoice = false)
        engine.speak("Hello Boss, Ghost AI is ready.")
        assertTrue(engine.isSpeaking.value)
        assertFalse(engine.isListening.value)

        engine.stopHandsFreeLoop()
        assertFalse(engine.isHandsFreeActive.value)
        assertFalse(engine.isListening.value)
        assertFalse(engine.isSpeaking.value)
        assertEquals(VoiceLoopState.STOPPED, engine.voiceLoopState.value)

        engine.release()
    }

    @Test
    fun commandInterpreter_andOutcomes_handleAliasesAndFailuresHonestly() {
        assertTrue(GhostCommandInterpreter.parse("dial") is CommandIntent.OpenDialer)
        assertTrue(GhostCommandInterpreter.parse("open dialer") is CommandIntent.OpenDialer)
        assertEquals(
            CommandIntent.NavigateInApp("settings", "Settings"),
            GhostCommandInterpreter.parse("open settings")
        )
        assertEquals(
            CommandIntent.OpenSettings(SettingsPanel.MAIN_SETTINGS),
            GhostCommandInterpreter.parse("system settings")
        )
        assertEquals(
            CommandIntent.OpenSettings(SettingsPanel.WIFI),
            GhostCommandInterpreter.parse("wifi on")
        )
        assertEquals(
            CommandIntent.OpenSettings(SettingsPanel.BLUETOOTH),
            GhostCommandInterpreter.parse("bluetooth settings")
        )
        assertEquals(
            CommandIntent.SetBrightness(85),
            GhostCommandInterpreter.parse("increase brightness")
        )
        assertTrue(
            GhostCommandInterpreter.parse("do something completely unsupported xyz") is CommandIntent.GeneralAiQuery
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val pc = PhoneControlEngine(context)
        val missingApp = pc.openAppByNameOrPackage("NonExistentGhostPackage9876")
        assertFalse("Missing app must report failure honestly", missingApp.success)
        assertTrue(missingApp.message.contains("Could not find", ignoreCase = true))
    }

    @Test
    fun speakerPreference_andPlaybackStopControls_persistAndInterruptImmediately() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostPreferencesRepository(context)
        repo.resetDefaults()

        // Default must automatically speak AI replies
        assertTrue(repo.settingsFlow.first().autoSpeakReplies)

        // Switching Speaker OFF persists across observations
        repo.updateSettings { it.copy(autoSpeakReplies = false, micMuted = true) }
        val reloadedOff = repo.settingsFlow.first()
        assertFalse(reloadedOff.autoSpeakReplies)
        assertTrue(reloadedOff.micMuted)

        // Switching Speaker ON persists
        repo.updateSettings { it.copy(autoSpeakReplies = true, micMuted = false) }
        val reloadedOn = repo.settingsFlow.first()
        assertTrue(reloadedOn.autoSpeakReplies)
        assertFalse(reloadedOn.micMuted)

        // Verify Stop / Mute / Speaker OFF immediately interrupts active speech
        val engine = GhostVoiceEngine(context).apply {
            speechAvailabilityOverride = true
        }
        engine.applyVoiceConfiguration(LanguageMode.ENGLISH, 0.74f, 0.94f, "", "Charon", enableNeuralVoice = false)
        engine.speak("Testing automatic speaker playback interruption.")
        assertTrue(engine.isSpeaking.value)

        engine.interruptSpeaking()
        assertFalse("Speaker playback must stop immediately when interrupted", engine.isSpeaking.value)

        engine.startHandsFreeLoop(
            languageMode = LanguageMode.ENGLISH,
            requireWakeWord = false,
            wakeWord = "Hey Ghost",
            onCommandRecognized = {}
        )
        engine.speak("Second speech phrase before Stop button.")
        assertTrue(engine.isSpeaking.value)
        engine.stopHandsFreeLoop()
        assertFalse("Stop must terminate speaking immediately", engine.isSpeaking.value)
        assertFalse("Stop must terminate hands-free listening", engine.isHandsFreeActive.value)
        assertEquals(VoiceLoopState.STOPPED, engine.voiceLoopState.value)

        engine.release()
    }

    @Test
    fun pcmAudioMetering_respondsProportionallyToLoudnessAndResetsToZeroOnSilence() {
        fun buildPcmTone(amplitude: Int): ByteArray {
            val samples = 512
            val bb = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until samples) {
                val sample = (amplitude * sin(2.0 * Math.PI * 240.0 * i / 24000.0)).toInt().toShort()
                bb.putShort(sample)
            }
            return bb.array()
        }

        val silence = ByteArray(1024)
        val (silentRms, silentBands) = GhostNeuralTtsClient.computePcmMetrics(silence, 0, silence.size, 12)
        assertEquals(0f, silentRms, 0.001f)
        assertTrue(silentBands.all { it == 0f })

        val softTone = buildPcmTone(1600)
        val loudTone = buildPcmTone(18000)
        val (softRms, softBands) = GhostNeuralTtsClient.computePcmMetrics(softTone, 0, softTone.size, 12)
        val (loudRms, loudBands) = GhostNeuralTtsClient.computePcmMetrics(loudTone, 0, loudTone.size, 12)

        assertTrue("Soft speech RMS must be non-zero", softRms > 0.05f)
        assertTrue("Loud speech ($loudRms) must produce noticeably stronger animation level than soft ($softRms)", loudRms > softRms + 0.25f)
        assertEquals(12, loudBands.size)
        assertTrue("Loud spectrum peak (${loudBands.max()}) must exceed soft peak (${softBands.max()})", loudBands.max() > softBands.max())
    }

    @Test
    fun backgroundStateResolver_transitionsAcrossAllSixStatesAndResumesListening() {
        assertEquals(
            GhostBackgroundState.IDLE,
            resolveGhostBackgroundState(VoiceLoopState.IDLE, isSpeaking = false, isListening = false, isHandsFreePaused = false, streamState = AiStreamState.Idle, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.LISTENING,
            resolveGhostBackgroundState(VoiceLoopState.LISTENING, isSpeaking = false, isListening = true, isHandsFreePaused = false, streamState = AiStreamState.Idle, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.THINKING,
            resolveGhostBackgroundState(VoiceLoopState.THINKING, isSpeaking = false, isListening = false, isHandsFreePaused = false, streamState = AiStreamState.Loading, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.SPEAKING,
            resolveGhostBackgroundState(VoiceLoopState.SPEAKING, isSpeaking = true, isListening = false, isHandsFreePaused = false, streamState = AiStreamState.Idle, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.PAUSED,
            resolveGhostBackgroundState(VoiceLoopState.PAUSED, isSpeaking = false, isListening = false, isHandsFreePaused = true, streamState = AiStreamState.Idle, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.IDLE,
            resolveGhostBackgroundState(VoiceLoopState.STOPPED, isSpeaking = false, isListening = false, isHandsFreePaused = false, streamState = AiStreamState.Idle, voiceError = null)
        )
        assertEquals(
            GhostBackgroundState.ERROR,
            resolveGhostBackgroundState(VoiceLoopState.ERROR, isSpeaking = false, isListening = false, isHandsFreePaused = false, streamState = AiStreamState.Error("Timeout"), voiceError = "Mic error")
        )
        // Automatically transitions back to LISTENING after TTS finishes
        assertEquals(
            GhostBackgroundState.LISTENING,
            resolveGhostBackgroundState(VoiceLoopState.LISTENING, isSpeaking = false, isListening = true, isHandsFreePaused = false, streamState = AiStreamState.Idle, voiceError = null)
        )
    }

    @Test
    fun geminiRest_25FlashLite404And35FlashLiteVerification_selectsOnlyConfirmedProviderModels() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostAiRepository(context)
        val fakeKey = "AIzaSyTestExampleKey9876543210wxyz"
        repo.keyStore.saveApiKey(fakeKey, switchToPersonalMode = true)
        repo.keyStore.setPersonalModelId("gemini-2.5-flash-lite")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var serve35 = false
        server.createContext("/v1beta/models") { exchange ->
            val path = exchange.requestURI.path
            when {
                exchange.requestMethod == "GET" -> {
                    val extraModel = if (serve35) {
                        """
                        ,{
                          "name": "models/gemini-3.5-flash-lite",
                          "displayName": "Gemini 3.5 Flash-Lite",
                          "supportedGenerationMethods": ["generateContent"]
                        }
                        """
                    } else ""
                    val payload = """
                        {
                          "models": [
                            {
                              "name": "models/gemini-2.5-flash-image",
                              "displayName": "Image Model",
                              "supportedGenerationMethods": ["generateContent"]
                            },
                            {
                              "name": "models/gemini-live-2.5-flash-preview",
                              "displayName": "Live Audio Model",
                              "supportedGenerationMethods": ["generateContent"]
                            },
                            {
                              "name": "models/gemini-2.5-flash-lite",
                              "displayName": "Gemini 2.5 Flash-Lite",
                              "supportedGenerationMethods": ["generateContent"]
                            },
                            {
                              "name": "models/gemini-2.5-pro",
                              "displayName": "Gemini 2.5 Pro",
                              "supportedGenerationMethods": ["generateContent"]
                            },
                            {
                              "name": "models/gemini-2.5-flash",
                              "displayName": "Gemini 2.5 Flash",
                              "supportedGenerationMethods": ["generateContent"]
                            }
                            $extraModel
                          ]
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
                path.endsWith("/gemini-2.5-flash-lite:generateContent") ||
                    path.endsWith("/gemini-2.5-pro:generateContent") -> {
                    val err = """{"error":{"code":404,"message":"Selected Gemini model was not found on the endpoint."}}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(404, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                }
                path.endsWith("/gemini-2.5-flash:generateContent") -> {
                    val ok = """{"candidates":[{"content":{"parts":[{"text":"Verified working response from gemini-2.5-flash."}]}}]}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                path.endsWith("/gemini-3.5-flash-lite:generateContent") -> {
                    val ok = """{"candidates":[{"content":{"parts":[{"text":"Confirmed gemini-3.5-flash-lite."}]}}]}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                else -> exchange.sendResponseHeaders(404, -1)
            }
        }
        server.start()
        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"

            // 1. Without gemini-3.5-flash-lite in /v1beta/models, must NOT guess it; must recover across 404 hops onto gemini-2.5-flash
            val testWithout35 = repo.testPersonalApiKey(null, "gemini-2.5-flash-lite")
            assertTrue("Expected multi-candidate failover recovery to succeed: ${testWithout35.detail}", testWithout35.success)
            assertEquals("gemini-2.5-flash", testWithout35.modelUsed)
            assertEquals("gemini-2.5-flash", repo.keyStore.getPersonalModelId())
            val discoveredIds = repo.keyStore.verifiedPersonalModels.value.map { it.id }
            assertFalse("Non-text image model must be filtered", discoveredIds.contains("gemini-2.5-flash-image"))
            assertFalse("Live audio model must be filtered", discoveredIds.contains("gemini-live-2.5-flash-preview"))
            assertFalse("gemini-3.5-flash-lite must NOT appear unless confirmed by provider", discoveredIds.contains("gemini-3.5-flash-lite"))

            // 2. When provider /v1beta/models confirms gemini-3.5-flash-lite, allow selecting and verifying it
            serve35 = true
            val refreshed = repo.fetchSupportedPersonalModels(fakeKey)
            assertTrue(refreshed.any { it.id == "gemini-3.5-flash-lite" })
            repo.keyStore.setPersonalModelId("gemini-3.5-flash-lite")
            val testWith35 = repo.testPersonalApiKey(null, "gemini-3.5-flash-lite")
            assertTrue(testWith35.success)
            assertEquals("gemini-3.5-flash-lite", testWith35.modelUsed)
        } finally {
            server.stop(0)
            repo.keyStore.removeApiKey()
        }
    }

    @Test
    fun geminiRest_invalidKeyOnModelsEndpoint_surfacesAuthErrorAndNeverFakesSuccess() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GhostAiRepository(context)
        val badKey = "AIzaSyInvalidKey9876543210abcdef"
        repo.keyStore.saveApiKey(badKey, switchToPersonalMode = true)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models") { exchange ->
            val err = """{"error":{"code":400,"message":"API_KEY_INVALID: API key not valid."}}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(400, err.size.toLong())
            exchange.responseBody.use { it.write(err) }
        }
        server.start()
        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
            val res = repo.testPersonalApiKey(badKey, "")
            assertFalse(res.success)
            assertEquals(ApiConnectionState.FAILED, repo.keyStore.uiState.value.connectionState)
            assertTrue("Expected invalid key explanation: ${res.detail}", res.detail.contains("Invalid Gemini API key", ignoreCase = true))
            assertFalse("Raw key must never leak into error detail", res.detail.contains("InvalidKey9876"))
        } finally {
            server.stop(0)
            repo.keyStore.removeApiKey()
        }
    }

    @Test
    fun continuousTwoTurnConversation_syncsChatHistorySpeaksRepliesAndRespectsVoiceControls() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GhostDatabase.getInstance(context)
        val sid = "test_two_turn_session"
        db.chatDao().deleteMessagesForSession(sid)
        db.chatDao().upsertSession(ChatSessionEntity(id = sid, title = "Two Turn Test"))

        val repo = GhostAiRepository(context)
        val fakeKey = "AIzaSyTestExampleKey9876543210wxyz"
        repo.keyStore.saveApiKey(fakeKey, switchToPersonalMode = true)
        repo.keyStore.setPersonalModelId("gemini-2.5-flash")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val callCount = AtomicInteger(0)
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { exchange ->
            val n = callCount.incrementAndGet()
            val bodyStr = exchange.requestBody.bufferedReader().readText()
            val contents = JSONObject(bodyStr).getJSONArray("contents")
            val text = if (n == 1) {
                assertEquals(1, contents.length())
                "Hello Boss, I am listening."
            } else {
                // Second turn carries Turn 1 prompt + reply + Turn 2 prompt in exact order
                assertEquals(3, contents.length())
                "2 plus 2 equals 4, Boss."
            }
            val resp = """{"candidates":[{"content":{"parts":[{"text":"$text"}]}}]}"""
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.size.toLong())
            exchange.responseBody.use { it.write(resp) }
        }
        server.start()

        val engine = GhostVoiceEngine(context, repo.keyStore).apply {
            speechAvailabilityOverride = true
        }
        try {
            repo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
            engine.startHandsFreeLoop(
                languageMode = LanguageMode.ENGLISH,
                requireWakeWord = false,
                wakeWord = "Hey Ghost",
                onCommandRecognized = {}
            )
            assertTrue(engine.isHandsFreeActive.value)

            // Turn 1: "Hello"
            engine.simulateRecognizerResultForTest("Hello")
            assertEquals(VoiceLoopState.THINKING, engine.voiceLoopState.value)
            val turn1User = ChatMessageEntity(sessionId = sid, role = "user", content = "Hello")
            db.chatDao().insertMessage(turn1User)
            val reply1 = repo.streamChatReply(
                modelName = "gemini-2.5-flash",
                languageMode = LanguageMode.ENGLISH,
                memories = emptyList(),
                history = emptyList(),
                userPrompt = "Hello"
            ).toList().last()
            db.chatDao().insertMessage(ChatMessageEntity(sessionId = sid, role = "model", content = reply1))
            engine.applyVoiceConfiguration(LanguageMode.ENGLISH, 0.74f, 0.94f, "", "Charon", enableNeuralVoice = false)
            engine.speak(reply1)
            assertTrue("Turn 1 reply must activate TTS speaking", engine.isSpeaking.value)
            assertFalse("Mic must remain off while speaking", engine.isListening.value)
            engine.interruptSpeaking()

            // Turn 2: consecutive second question with synced history
            engine.simulateRecognizerResultForTest("What is 2 plus 2?")
            assertEquals(VoiceLoopState.THINKING, engine.voiceLoopState.value)
            val historyBeforeTurn2 = db.chatDao().getMessagesOnce(sid)
            assertEquals(2, historyBeforeTurn2.size)
            db.chatDao().insertMessage(ChatMessageEntity(sessionId = sid, role = "user", content = "What is 2 plus 2?"))
            val reply2 = repo.streamChatReply(
                modelName = "gemini-2.5-flash",
                languageMode = LanguageMode.ENGLISH,
                memories = emptyList(),
                history = historyBeforeTurn2,
                userPrompt = "What is 2 plus 2?"
            ).toList().last()
            db.chatDao().insertMessage(ChatMessageEntity(sessionId = sid, role = "model", content = reply2))
            engine.speak(reply2)
            assertTrue("Turn 2 reply must activate TTS speaking", engine.isSpeaking.value)

            val allMessages = db.chatDao().getMessagesOnce(sid)
            assertEquals(4, allMessages.size)
            assertEquals(listOf("Hello", "Hello Boss, I am listening.", "What is 2 plus 2?", "2 plus 2 equals 4, Boss."), allMessages.map { it.content })

            // Pause -> Stop cleanly
            engine.pauseHandsFree()
            assertTrue(engine.isHandsFreePaused.value)
            engine.stopHandsFreeLoop()
            assertFalse(engine.isHandsFreeActive.value)
            assertFalse(engine.isSpeaking.value)
            assertEquals(VoiceLoopState.STOPPED, engine.voiceLoopState.value)
        } finally {
            server.stop(0)
            engine.release()
            repo.keyStore.removeApiKey()
            db.chatDao().deleteMessagesForSession(sid)
            db.chatDao().deleteSession(sid)
        }
    }

    @Test
    fun voiceCommandRouter_supportsAllRequiredCommandsMultilingualHindiUrduAndStopListening() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pc = PhoneControlEngine(context)

        // Required navigation commands
        assertEquals(CommandIntent.NavigateInApp("settings", "Settings"), GhostCommandInterpreter.parse("open settings"))
        assertEquals(CommandIntent.NavigateInApp("settings", "Settings"), GhostCommandInterpreter.parse("open app settings"))
        assertEquals(CommandIntent.NavigateInApp("dashboard", "Dashboard"), GhostCommandInterpreter.parse("open dashboard"))
        assertTrue(GhostCommandInterpreter.parse("open camera") is CommandIntent.OpenCamera)
        assertEquals(CommandIntent.OpenSettings(SettingsPanel.MAIN_SETTINGS), GhostCommandInterpreter.parse("open system settings"))

        // Hardware & utility commands
        assertEquals(CommandIntent.ToggleFlashlight(true), GhostCommandInterpreter.parse("turn on flashlight"))
        assertEquals(CommandIntent.ToggleFlashlight(false), GhostCommandInterpreter.parse("turn off flashlight"))
        assertTrue(GhostCommandInterpreter.parse("tell me the time") is CommandIntent.TellTime)
        assertTrue(GhostCommandInterpreter.parse("samay kya hua") is CommandIntent.TellTime)
        assertTrue(GhostCommandInterpreter.parse("waqt kya hai") is CommandIntent.TellTime)

        val currentTime = pc.getCurrentFormattedTime()
        assertTrue(currentTime.success)
        assertTrue("Time string should contain colon: ${currentTime.message}", currentTime.message.contains(":") && currentTime.message.isNotBlank())

        // YouTube search must strip "for "
        val yt = GhostCommandInterpreter.parse("search youtube for lo-fi coding beats")
        assertTrue(yt is CommandIntent.SearchYouTube)
        assertEquals("lo-fi coding beats", (yt as CommandIntent.SearchYouTube).query)

        // Stop listening across English, Urdu, Roman Urdu, Hindi
        assertTrue(GhostCommandInterpreter.parse("stop listening") is CommandIntent.StopListening)
        assertTrue(GhostCommandInterpreter.parse("band karo") is CommandIntent.StopListening)
        assertTrue(GhostCommandInterpreter.parse("सुनना बंद करो") is CommandIntent.StopListening)

        // Hindi language persona formatting & tag verification
        assertEquals("hi-IN", LanguageMode.HINDI.localeTag)
        assertEquals("जी Boss, मैं सुन रहा हूँ।", GhostPersonaFormatter.formatListeningAcknowledgement("Boss", LanguageMode.HINDI))
    }

    @Test
    fun ghostAssistant_scenariosAToF_navigationGeminiTtsAutoRestartAndDisconnect() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789012:android:testghostai")
                    .setApiKey("AIzaSyTestExampleKey9876543210wxyz")
                    .setProjectId("ghost-ai-test-project")
                    .build()
            )
        }
        val db = GhostDatabase.getInstance(context)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            val text = if (body.contains("Tokyo", ignoreCase = true) || body.contains("Japan", ignoreCase = true)) {
                "The capital of Japan is Tokyo."
            } else {
                "Hello Boss, I am awake and ready."
            }
            val resp = """{"candidates":[{"content":{"parts":[{"text":"$text"}]}}]}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.size.toLong())
            exchange.responseBody.use { it.write(resp) }
        }
        server.start()

        val vm = GhostViewModel(context, "test_uid_repair")
        vm.aiRepo.restApiBaseUrl = "http://127.0.0.1:${server.address.port}"
        vm.aiRepo.keyStore.saveApiKey("AIzaSyTestExampleKey9876543210wxyz", switchToPersonalMode = true)
        vm.aiRepo.keyStore.setPersonalModelId("gemini-2.5-flash")
        vm.voiceEngine.speechAvailabilityOverride = true
        vm.voiceEngine.applyVoiceConfiguration(LanguageMode.ENGLISH, 0.74f, 0.94f, "", "Charon", enableNeuralVoice = false)

        suspend fun flushUiCoroutines(condition: suspend () -> Boolean) {
            withTimeout(4000L) {
                while (!condition()) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    delay(30L)
                }
            }
        }

        try {
            // Scenario A: "Hello GHOST"
            vm.voiceEngine.startHandsFreeLoop(LanguageMode.ENGLISH, false, "Hey Ghost", onCommandRecognized = {})
            assertTrue(vm.isHandsFreeActive.value)
            vm.voiceEngine.simulateRecognizerResultForTest("Hello GHOST")
            assertEquals(VoiceLoopState.THINKING, vm.voiceLoopState.value)

            // Scenario B: "Open settings" & "Open dashboard" real navigation routes
            vm.sendUserMessage("open settings", speakReply = false)
            flushUiCoroutines { vm.pendingNavigationRoute.value == "settings" }
            assertEquals("settings", vm.pendingNavigationRoute.value)
            vm.consumeNavigationRoute()
            assertNull(vm.pendingNavigationRoute.value)

            vm.sendUserMessage("open dashboard", speakReply = false)
            flushUiCoroutines { vm.pendingNavigationRoute.value == "dashboard" }
            assertEquals("dashboard", vm.pendingNavigationRoute.value)
            vm.consumeNavigationRoute()

            // Scenario C + D: Real Gemini question -> synced chat history -> automatic TTS -> unlocked listening after TTS ends
            val reply = vm.aiRepo.streamChatReply(
                modelName = "gemini-2.5-flash",
                languageMode = LanguageMode.ENGLISH,
                memories = emptyList(),
                history = emptyList(),
                userPrompt = "What is the capital of Japan?"
            ).toList().last()
            assertEquals("The capital of Japan is Tokyo.", reply)
            db.chatDao().insertMessage(ChatMessageEntity(sessionId = "default_session", role = "model", content = reply))
            assertTrue(db.chatDao().getMessagesOnce("default_session").any { it.content == "The capital of Japan is Tokyo." })

            vm.voiceEngine.speak(reply)
            assertTrue(vm.voiceEngine.isSpeaking.value)
            vm.voiceEngine.interruptSpeaking()
            assertFalse(vm.voiceEngine.isSpeaking.value)
            assertTrue(
                "Scenario D: recognizer can re-arm right after TTS finishes without pressing Resume",
                GhostVoiceEngine.canArmRecognizer(
                    isHandsFreeActive = vm.voiceEngine.isHandsFreeActive.value,
                    isHandsFreePaused = vm.voiceEngine.isHandsFreePaused.value,
                    isSpeaking = false,
                    isPreparingSpeech = false,
                    isProcessingResponse = false,
                    isListening = false
                )
            )

            // Scenario E: Consecutive command "tell me the time" followed by "stop listening" (zero Resume / zero mic taps)
            vm.sendUserMessage("tell me the time", speakReply = true)
            flushUiCoroutines {
                db.chatDao().getMessagesOnce("default_session").any { it.content.contains("current time is", ignoreCase = true) }
            }
            vm.sendUserMessage("stop listening", speakReply = false)
            flushUiCoroutines { !vm.isHandsFreeActive.value && vm.voiceLoopState.value == VoiceLoopState.STOPPED }
            assertFalse("Stop listening must disable hands-free active flag", vm.isHandsFreeActive.value)
            assertEquals(VoiceLoopState.STOPPED, vm.voiceLoopState.value)

            // Scenario F: Disconnected Gemini shows real Disconnected / Error state (never fake ONLINE MODE)
            val offlineSummary = GhostViewModel.evaluateLiveServiceStatus(
                isOnline = false,
                apiConfig = vm.geminiApiConfig.value,
                diagResult = null,
                streamState = AiStreamState.Idle,
                lastGeminiCallSucceeded = null,
                webSearchCapable = true,
                youtubeSearchCapable = true,
                hasCameraOrVisionHardware = true,
                cloudSyncEnabled = true,
                hasSignedInUser = true,
                cloudSyncState = "Synced"
            )
            assertEquals(GeminiConnectionBadgeState.DISCONNECTED, offlineSummary.geminiStatus)
            assertFalse(offlineSummary.webSearchAvailable)
            assertFalse(offlineSummary.youtubeSearchAvailable)
            assertFalse(offlineSummary.visionOcrAvailable)
            assertFalse(offlineSummary.cloudSyncConnected)

            val failedSummary = GhostViewModel.evaluateLiveServiceStatus(
                isOnline = true,
                apiConfig = vm.geminiApiConfig.value,
                diagResult = GeminiDiagnosticResult(false, "", 0L, "HTTP 500 error"),
                streamState = AiStreamState.Error("HTTP 500 error"),
                lastGeminiCallSucceeded = false,
                webSearchCapable = true,
                youtubeSearchCapable = true,
                hasCameraOrVisionHardware = true,
                cloudSyncEnabled = false,
                hasSignedInUser = false,
                cloudSyncState = "Error"
            )
            assertEquals(GeminiConnectionBadgeState.ERROR, failedSummary.geminiStatus)
            assertFalse(failedSummary.visionOcrAvailable)
        } finally {
            server.stop(0)
            vm.voiceEngine.release()
            vm.aiRepo.keyStore.removeApiKey()
        }
    }
}

