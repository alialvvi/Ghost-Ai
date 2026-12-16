package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.example.ai.configureAppCheck
import com.example.ui.navigation.GhostMainShell
import com.example.ui.navigation.GhostRoute
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.GhostAiTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {

    private var deepRouteState by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must configure Firebase App Check with intent extras before any Firebase AI or Compose access
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        deepRouteState = resolveRouteFromIntent(intent)
        val launchedViaShortcut = deepRouteState != null

        setContent {
            GhostAiTheme {
                var showSplash by remember { mutableStateOf(!launchedViaShortcut) }
                var currentUser by remember { mutableStateOf<FirebaseUser?>(Firebase.auth.currentUser) }
                var emailVerifiedState by remember { mutableStateOf(Firebase.auth.currentUser?.isEmailVerified == true) }
                var showAdminFromAuth by remember { mutableStateOf(false) }

                DisposableEffect(Unit) {
                    val listener = FirebaseAuth.AuthStateListener { auth ->
                        currentUser = auth.currentUser
                        emailVerifiedState = auth.currentUser?.isEmailVerified == true
                    }
                    Firebase.auth.addAuthStateListener(listener)
                    onDispose {
                        Firebase.auth.removeAuthStateListener(listener)
                    }
                }

                when {
                    showSplash -> {
                        SplashScreen(onFinished = { showSplash = false })
                    }
                    showAdminFromAuth -> {
                        val authAdminKey = currentUser?.uid ?: "unauth"
                        val adminVm: com.example.viewmodel.GhostAdminViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                            key = "auth_admin_$authAdminKey",
                            factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                                @Suppress("UNCHECKED_CAST")
                                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                                    return com.example.viewmodel.GhostAdminViewModel(applicationContext, authAdminKey) as T
                                }
                            }
                        )
                        androidx.activity.compose.BackHandler { showAdminFromAuth = false }
                        com.example.ui.screens.AdminAuthScreen(
                            adminViewModel = adminVm,
                            onBack = { showAdminFromAuth = false },
                            onExitSignedOut = { showAdminFromAuth = false }
                        )
                    }
                    currentUser == null -> {
                        AuthScreen(
                            onAuthSuccess = {
                                val user = Firebase.auth.currentUser
                                currentUser = user
                                emailVerifiedState = user?.isEmailVerified == true
                            },
                            onOpenSuperAdmin = { showAdminFromAuth = true }
                        )
                    }
                    !emailVerifiedState -> {
                        com.example.ui.screens.EmailVerificationGateScreen(
                            userEmail = currentUser?.email.orEmpty(),
                            onVerified = {
                                val user = Firebase.auth.currentUser
                                currentUser = user
                                emailVerifiedState = user?.isEmailVerified == true
                            },
                            onSignedOut = {
                                currentUser = null
                                emailVerifiedState = false
                            }
                        )
                    }
                    else -> {
                        val uid = currentUser!!.uid
                        key(uid) {
                            GhostMainShell(
                                userId = uid,
                                startRouteOverride = deepRouteState,
                                onSignedOut = {
                                    currentUser = null
                                    emailVerifiedState = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resolveRouteFromIntent(intent)?.let { route ->
            deepRouteState = route
        }
    }

    private fun resolveRouteFromIntent(intent: Intent?): String? {
        return when (intent?.action) {
            "com.example.action.VOICE" -> GhostRoute.VOICE
            "com.example.action.CHAT" -> GhostRoute.CHAT
            "com.example.action.CAMERA" -> GhostRoute.CAMERA
            "com.example.action.COMMANDS" -> GhostRoute.COMMANDS
            "com.example.action.VISION" -> GhostRoute.LIVE_VISION
            "com.example.action.REMINDERS" -> GhostRoute.REMINDERS
            "com.example.action.COMPANION" -> GhostRoute.COMPANION
            "com.example.action.BATTERY" -> GhostRoute.BATTERY_BACKGROUND
            else -> null
        }
    }
}
