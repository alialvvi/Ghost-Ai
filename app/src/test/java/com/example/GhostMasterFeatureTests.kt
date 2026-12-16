package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.automation.CommandIntent
import com.example.automation.GhostCommandInterpreter
import com.example.automation.PhoneControlEngine
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import com.example.permissions.GhostPermissionCatalog
import com.example.permissions.PermissionCategory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GhostMasterFeatureTests {

    @Test
    fun permissionCatalog_coversAllElevenCategoriesAndHandlesDeniedPermissionsSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = GhostPermissionCatalog.evaluateAll(context)
        val categories = items.map { it.category }.toSet()

        PermissionCategory.entries.forEach { cat ->
            assertTrue("Missing permission category $cat", cat in categories)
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
    fun floatingCompanionBus_persistsPositionMuteAndTransitions() {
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
    fun voiceEngine_initializesSafelyAndTracksMaleVoiceAvailability() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val voiceEngine = com.example.voice.GhostVoiceEngine(context)
        voiceEngine.applyVoiceConfiguration(
            languageMode = com.example.data.preferences.LanguageMode.ENGLISH,
            pitch = 1.6f, // Attempt high pitch above 0.90f
            rate = 0.94f,
            preferredVoiceName = ""
        )
        assertFalse(voiceEngine.hasVerifiedMaleVoice.value)
        assertTrue(voiceEngine.activeVoiceName.value.contains("0.90") || voiceEngine.activeVoiceName.value.contains("Deep"))
        voiceEngine.release()
    }
}
