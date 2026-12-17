package com.example

import android.content.Context
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.GhostBackgroundState
import com.example.ui.components.GhostBackgroundVisualizer
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.GhostAiTheme
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GhostBrandingUiTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun ensureTestFirebaseApp() {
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
    }

    @Test
    fun splashScreen_showsStartupBrandingAndCompletesSmoothly() {
        var finished = false
        composeTestRule.setContent {
            GhostAiTheme {
                SplashScreen(onFinished = { finished = true })
            }
        }

        composeTestRule.onNodeWithText("GHOST AI").assertIsDisplayed()
        composeTestRule.onNodeWithText("PERSONAL AI OPERATING SYSTEM").assertIsDisplayed()
        composeTestRule.onNodeWithTag("splash_developer_branding").assertExists()
        composeTestRule.onNodeWithText("Developed by Ali").assertExists()

        composeTestRule.mainClock.advanceTimeBy(3000L)
        composeTestRule.waitForIdle()
        assertTrue("Splash animation should finish promptly into the app", finished)
    }

    @Test
    fun authScreen_showsDevelopedByAli_onBothLoginAndCreateAccountTabs() {
        ensureTestFirebaseApp()
        composeTestRule.setContent {
            GhostAiTheme {
                AuthScreen(onAuthSuccess = {})
            }
        }

        // Login tab
        composeTestRule.onNodeWithTag("auth_tab_login").assertIsDisplayed()
        composeTestRule.onNodeWithTag("auth_developer_branding").assertExists()
        composeTestRule.onNodeWithText("Developed by Ali").assertExists()

        // Create Account (Registration) tab
        composeTestRule.onNodeWithTag("auth_tab_register").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auth_create_account_button").assertExists()
        composeTestRule.onNodeWithTag("auth_developer_branding").assertExists()
        composeTestRule.onNodeWithText("Developed by Ali").assertExists()
    }

    @Test
    fun backgroundVisualizer_rendersAllSixAnimationStatesSmoothlyWithoutErrors() {
        val currentState = mutableStateOf(GhostBackgroundState.IDLE)
        val audioLevel = mutableFloatStateOf(0f)
        val spectrum = mutableStateOf(List(12) { 0f })

        composeTestRule.setContent {
            GhostAiTheme {
                GhostBackgroundVisualizer(
                    state = currentState.value,
                    audioLevel = audioLevel.floatValue,
                    audioSpectrum = spectrum.value
                )
            }
        }

        val testCases = listOf(
            Triple(GhostBackgroundState.IDLE, 0f, List(12) { 0f }),
            Triple(GhostBackgroundState.LISTENING, 0.35f, List(12) { 0.3f }),
            Triple(GhostBackgroundState.THINKING, 0f, List(12) { 0f }),
            Triple(GhostBackgroundState.SPEAKING, 0.85f, List(12) { idx -> 0.4f + (idx % 4) * 0.15f }),
            Triple(GhostBackgroundState.PAUSED, 0f, List(12) { 0f }),
            Triple(GhostBackgroundState.ERROR, 0f, List(12) { 0f })
        )

        testCases.forEach { (st, rms, spec) ->
            currentState.value = st
            audioLevel.floatValue = rms
            spectrum.value = spec
            composeTestRule.mainClock.advanceTimeBy(250L)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("ghost_background_visualizer")
                .assertExists()
                .assert(
                    SemanticsMatcher("stateDescription contains ${st.label}") { node ->
                        node.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
                            ?.contains(st.label) == true
                    }
                )
        }
    }
}
