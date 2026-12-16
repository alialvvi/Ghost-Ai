package com.example

import android.Manifest
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiEngineMode
import com.example.ai.ApiConnectionState
import com.example.ai.GeminiKeyStore
import com.example.ai.GhostPersonaFormatter
import com.example.ai.NaturalNameThrottler
import com.example.automation.CommandIntent
import com.example.automation.GhostCommandInterpreter
import com.example.automation.PhoneControlEngine
import com.example.data.preferences.GhostCustomNameVault
import com.example.data.preferences.LanguageMode
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import com.example.permissions.GhostPermissionCatalog
import com.example.permissions.PermissionCategory
import com.example.voice.GhostNeuralTtsClient
import com.example.voice.GhostVoiceEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
}
