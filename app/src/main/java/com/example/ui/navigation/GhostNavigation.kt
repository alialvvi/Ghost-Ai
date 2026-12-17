package com.example.ui.navigation

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.GhostPersonaFormatter
import com.example.ui.components.*
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GhostAdminViewModel
import com.example.viewmodel.GhostViewModel
import com.example.viewmodel.PendingSensitiveAction
import com.example.voice.VoiceLoopState
import kotlin.math.abs
import kotlin.math.sin

object GhostRoute {
    const val DASHBOARD = "dashboard"
    const val CHAT = "chat"
    const val ACTIONS = "actions"
    const val WORKSPACES = "workspaces"
    const val PROFILE = "profile"

    // Dedicated subsystems
    const val VOICE = "voice"
    const val COMMANDS = "commands"
    const val LIVE_VISION = "live_vision"
    const val CAMERA = "camera"
    const val AUTOMATION = "automation"
    const val MEMORY = "memory"
    const val NOTES_TASKS = "notes_tasks"
    const val REMINDERS = "reminders"
    const val MACROS = "macros"
    const val PERMISSIONS = "permissions"
    const val COMPANION = "floating_companion"
    const val BATTERY_BACKGROUND = "battery_background"
    const val SETTINGS = "settings"
    const val AI_API_SETTINGS = "ai_api_settings"
    const val DIAGNOSTICS = "diagnostics"
    const val NOTIFICATIONS = "notifications"
    const val ADMIN = "super_admin"
}

private data class TopNavTab(
    val route: String,
    val label: String,
    val icon: ImageVector
)

// Exact 5 requested Bottom Navigation items: Home, Chat, Actions, Workspaces, Profile
private val primaryTabs = listOf(
    TopNavTab(GhostRoute.DASHBOARD, "Home", Icons.Outlined.Home),
    TopNavTab(GhostRoute.CHAT, "Chat", Icons.AutoMirrored.Outlined.Chat),
    TopNavTab(GhostRoute.ACTIONS, "Actions", Icons.Outlined.Bolt),
    TopNavTab(GhostRoute.WORKSPACES, "Workspaces", Icons.Outlined.Workspaces),
    TopNavTab(GhostRoute.PROFILE, "Profile", Icons.Outlined.Person)
)

@Composable
fun GhostMainShell(
    userId: String,
    startRouteOverride: String? = null,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: GhostViewModel = viewModel(
        key = userId,
        factory = viewModelFactory {
            initializer { GhostViewModel(context.applicationContext, userId) }
        }
    )
    val adminViewModel: GhostAdminViewModel = viewModel(
        key = "admin_$userId",
        factory = viewModelFactory {
            initializer { GhostAdminViewModel(context.applicationContext, userId) }
        }
    )

    val initialSyncDone by adminViewModel.initialSyncDone.collectAsStateWithLifecycle()
    val entitlement by adminViewModel.effectiveEntitlement.collectAsStateWithLifecycle()
    val globalConfig by adminViewModel.globalConfig.collectAsStateWithLifecycle()
    val userSettings by viewModel.settings.collectAsStateWithLifecycle()
    var openAdminFromGate by remember { mutableStateOf(false) }

    LaunchedEffect(globalConfig, userSettings.customAssistantName, userSettings.userNickname) {
        viewModel.applyGlobalIdentity(globalConfig, userSettings.customAssistantName, userSettings.userNickname)
    }

    if (!initialSyncDone) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GhostPureBlack),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(color = GhostCrimson)
                Text("Verifying GHOST license & security state...", color = GhostSilver)
            }
        }
        return
    }

    if (!entitlement.hasAppAccess) {
        if (openAdminFromGate) {
            BackHandler { openAdminFromGate = false }
            AdminAuthScreen(
                adminViewModel = adminViewModel,
                onBack = { openAdminFromGate = false },
                onExitSignedOut = {
                    openAdminFromGate = false
                    onSignedOut()
                }
            )
        } else {
            LicenseGateScreen(
                adminViewModel = adminViewModel,
                onOpenSuperAdmin = { openAdminFromGate = true },
                onSignedOut = onSignedOut
            )
        }
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: GhostRoute.DASHBOARD
    val showTopLevelNav = primaryTabs.any { it.route == currentRoute }

    val pendingAction by viewModel.pendingSensitiveAction.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showBackCompanionOverlay by remember { mutableStateOf(false) }

    // Pressing Back on Home (Dashboard) launches the animated AI assistant companion overlay
    // instead of dropping to a plain circle or quitting abruptly.
    BackHandler(enabled = currentRoute == GhostRoute.DASHBOARD && pendingAction == null) {
        showBackCompanionOverlay = !showBackCompanionOverlay
    }

    LaunchedEffect(startRouteOverride) {
        if (!startRouteOverride.isNullOrBlank() && startRouteOverride != currentRoute) {
            navController.navigate(startRouteOverride) {
                launchSingleTop = true
            }
        }
    }

    val pendingNavigationRoute by viewModel.pendingNavigationRoute.collectAsStateWithLifecycle()
    LaunchedEffect(pendingNavigationRoute) {
        val targetRoute = pendingNavigationRoute
        if (!targetRoute.isNullOrBlank()) {
            showBackCompanionOverlay = false
            if (targetRoute != currentRoute) {
                navController.navigate(targetRoute) {
                    launchSingleTop = true
                }
            }
            viewModel.consumeNavigationRoute()
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    pendingAction?.let { action ->
        val (title, body) = when (action) {
            is PendingSensitiveAction.Call -> "Confirm Phone Call" to "Initiate a call to \"${action.target}\"?"
            is PendingSensitiveAction.WhatsApp -> "Confirm WhatsApp Action" to "Open WhatsApp message to \"${action.target}\":\n\"${action.message}\""
            is PendingSensitiveAction.Sms -> "Confirm SMS Dispatch" to "Open SMS composer for \"${action.target}\":\n\"${action.message}\""
            is PendingSensitiveAction.RunMacro -> "Confirm Macro Execution" to "Execute macro \"${action.macro.name}\" (${action.macro.description})?"
        }
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingSensitiveAction() },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Security, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text(title, color = GhostWhite) },
            text = { Text(body, color = GhostOffWhite) },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmPendingSensitiveAction() }) {
                    Text("Confirm", color = GhostCrimsonBright)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingSensitiveAction() }) {
                    Text("Cancel", color = GhostSilver)
                }
            }
        )
    }

    fun navigateTo(route: String) {
        showBackCompanionOverlay = false
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
    ) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            containerColor = GhostPureBlack,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = GhostCharcoalElevated,
                        contentColor = GhostWhite,
                        actionColor = GhostCrimsonBright
                    )
                }
            },
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(
                        containerColor = GhostObsidian,
                        contentColor = GhostWhite,
                        tonalElevation = 0.dp
                    ) {
                        primaryTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    showBackCompanionOverlay = false
                                    navController.navigate(tab.route) {
                                        popUpTo(GhostRoute.DASHBOARD) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = GhostCrimsonBright,
                                    selectedTextColor = GhostCrimsonBright,
                                    indicatorColor = GhostCrimsonSubtle,
                                    unselectedIconColor = GhostSilver,
                                    unselectedTextColor = GhostSilver
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (showTopLevelNav && !useRail) innerPadding.calculateBottomPadding() else 0.dp)
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail(
                        containerColor = GhostObsidian,
                        contentColor = GhostWhite,
                        modifier = Modifier.statusBarsPadding().navigationBarsPadding()
                    ) {
                        primaryTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    showBackCompanionOverlay = false
                                    navController.navigate(tab.route) {
                                        popUpTo(GhostRoute.DASHBOARD) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = GhostCrimsonBright,
                                    selectedTextColor = GhostCrimsonBright,
                                    indicatorColor = GhostCrimsonSubtle,
                                    unselectedIconColor = GhostSilver,
                                    unselectedTextColor = GhostSilver
                                )
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = GhostRoute.DASHBOARD,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                ) {
                    composable(GhostRoute.DASHBOARD) {
                        DashboardScreen(
                            viewModel = viewModel,
                            onNavigate = ::navigateTo,
                            globalConfig = globalConfig
                        )
                    }
                    composable(GhostRoute.CHAT) {
                        AiChatScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.ACTIONS) {
                        ActionsHubScreen(viewModel = viewModel, onNavigate = ::navigateTo)
                    }
                    composable(GhostRoute.WORKSPACES) {
                        WorkspacesScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onOpenCamera = { navigateTo(GhostRoute.CAMERA) }
                        )
                    }
                    composable(GhostRoute.PROFILE) {
                        ProfileHubScreen(
                            viewModel = viewModel,
                            onNavigate = ::navigateTo,
                            onSignedOut = onSignedOut,
                            adminViewModel = adminViewModel
                        )
                    }
                    composable(GhostRoute.VOICE) {
                        VoiceAssistantScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.COMMANDS) {
                        CommandCenterScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.LIVE_VISION) {
                        LiveVisionScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.CAMERA) {
                        CameraAssistantScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.AUTOMATION) {
                        PhoneAutomationScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.MEMORY) {
                        MemoryScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.NOTES_TASKS) {
                        NotesTasksScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.REMINDERS) {
                        RemindersScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.MACROS) {
                        MacroAutomationScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.PERMISSIONS) {
                        PermissionManagerScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onOpenBatteryBackground = { navigateTo(GhostRoute.BATTERY_BACKGROUND) }
                        )
                    }
                    composable(GhostRoute.COMPANION) {
                        FloatingCompanionScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onOpenVoiceHud = { navigateTo(GhostRoute.VOICE) },
                            onOpenBatteryBackground = { navigateTo(GhostRoute.BATTERY_BACKGROUND) }
                        )
                    }
                    composable(GhostRoute.BATTERY_BACKGROUND) {
                        BackgroundBatteryScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onOpenPermissions = { navigateTo(GhostRoute.PERMISSIONS) }
                        )
                    }
                    composable(GhostRoute.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onOpenAiApiSettings = { navigateTo(GhostRoute.AI_API_SETTINGS) },
                            onSignedOut = onSignedOut
                        )
                    }
                    composable(GhostRoute.AI_API_SETTINGS) {
                        AiApiSettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(GhostRoute.DIAGNOSTICS) {
                        DiagnosticsScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.NOTIFICATIONS) {
                        NotificationsActivityScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                    }
                    composable(GhostRoute.ADMIN) {
                        AdminAuthScreen(
                            adminViewModel = adminViewModel,
                            onBack = { navController.popBackStack() },
                            onExitSignedOut = onSignedOut
                        )
                    }
                }
            }
        }

        // Animated Floating AI Assistant Companion Overlay (triggered on Dashboard Back)
        AnimatedVisibility(
            visible = showBackCompanionOverlay,
            enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.90f, animationSpec = tween(220)),
            exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.92f, animationSpec = tween(160))
        ) {
            AnimatedBackCompanionOverlay(
                viewModel = viewModel,
                onDismiss = { showBackCompanionOverlay = false },
                onOpenVoiceHud = {
                    showBackCompanionOverlay = false
                    navigateTo(GhostRoute.VOICE)
                },
                onExitApp = {
                    showBackCompanionOverlay = false
                    (context as? Activity)?.finish()
                }
            )
        }
    }
}

@Composable
private fun AnimatedBackCompanionOverlay(
    viewModel: GhostViewModel,
    onDismiss: () -> Unit,
    onOpenVoiceHud: () -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val voiceLoopState by viewModel.voiceLoopState.collectAsStateWithLifecycle()
    val isHandsFreeActive by viewModel.isHandsFreeActive.collectAsStateWithLifecycle()
    val isHandsFreePaused by viewModel.isHandsFreePaused.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val rms by viewModel.voiceRms.collectAsStateWithLifecycle()
    val audioSpectrum by viewModel.audioSpectrum.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceError.collectAsStateWithLifecycle()
    val transcript by viewModel.partialTranscript.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startHandsFreeListening()
    }

    val bgState = remember(voiceLoopState, isSpeaking, isListening, isHandsFreePaused, streamState, voiceError) {
        resolveGhostBackgroundState(
            voiceLoopState = voiceLoopState,
            isSpeaking = isSpeaking,
            isListening = isListening,
            isHandsFreePaused = isHandsFreePaused,
            streamState = streamState,
            voiceError = voiceError
        )
    }

    val orbVisualState = remember(isOnline, voiceLoopState, streamState) {
        when {
            voiceLoopState == VoiceLoopState.LISTENING -> GhostAssistantState.LISTENING
            voiceLoopState == VoiceLoopState.THINKING ||
                streamState is AiStreamState.Loading ||
                streamState is AiStreamState.Streaming -> GhostAssistantState.THINKING
            voiceLoopState == VoiceLoopState.SPEAKING -> GhostAssistantState.SPEAKING
            !isOnline -> GhostAssistantState.OFFLINE
            else -> GhostAssistantState.ONLINE
        }
    }

    val statusLabel = when {
        voiceLoopState == VoiceLoopState.LISTENING -> "LISTENING HANDS-FREE"
        voiceLoopState == VoiceLoopState.PAUSED || isHandsFreePaused -> "PAUSED"
        voiceLoopState == VoiceLoopState.THINKING || streamState is AiStreamState.Loading -> "THINKING"
        voiceLoopState == VoiceLoopState.SPEAKING -> "SPEAKING"
        voiceLoopState == VoiceLoopState.STOPPED -> "STOPPED"
        !isOnline -> "OFFLINE READY"
        else -> "GHOST AI COMPANION"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.80f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .border(1.5.dp, GhostCrimsonBright.copy(alpha = 0.85f), RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("back_companion_overlay")
        ) {
            GhostBackgroundVisualizer(
                state = bgState,
                audioLevel = rms,
                audioSpectrum = audioSpectrum,
                readabilityScrimAlpha = 0.28f,
                centerVerticalBias = 0.40f,
                visualizerTestTag = "companion_background_visualizer",
                modifier = Modifier.matchParentSize()
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusBadge(
                    label = statusLabel,
                    active = voiceLoopState != VoiceLoopState.PAUSED && isOnline,
                    activeColor = if (voiceLoopState == VoiceLoopState.LISTENING || voiceLoopState == VoiceLoopState.SPEAKING) {
                        GhostCrimsonBright
                    } else {
                        GhostSuccess
                    },
                    inactiveColor = GhostWarning
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close Companion", tint = GhostSilver)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            GhostVoiceOrb(
                state = orbVisualState,
                rms = rms,
                size = 164.dp,
                onClick = {
                    val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    when {
                        !hasMic -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        isHandsFreePaused || !isHandsFreeActive -> viewModel.startHandsFreeListening()
                        else -> viewModel.pauseHandsFreeListening()
                    }
                },
                modifier = Modifier.testTag("back_companion_orb")
            )

            Spacer(modifier = Modifier.height(12.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
            ) {
                val barCount = 24
                val gap = 5.dp.toPx()
                val barW = (size.width - gap * (barCount - 1)) / barCount
                val level = when {
                    isListening -> rms.coerceAtLeast(0.28f)
                    isSpeaking -> rms.coerceAtLeast(0.58f)
                    voiceLoopState == VoiceLoopState.THINKING -> 0.38f
                    isHandsFreePaused -> 0.06f
                    else -> 0.14f
                }
                for (i in 0 until barCount) {
                    val wave = abs(sin((i * 0.50f) + level * 6.5f))
                    val barH = (size.height * (0.14f + 0.86f * level * wave)).coerceIn(5f, size.height)
                    val x = i * (barW + gap)
                    val y = (size.height - barH) / 2f
                    drawRoundRect(
                        color = if (i % 4 == 0) GhostWhite else GhostCrimsonBright,
                        topLeft = Offset(x, y),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = when {
                    transcript.isNotBlank() -> "\"$transcript\""
                    isHandsFreePaused -> GhostPersonaFormatter.formatPausedMessage(settings.userNickname, settings.languageMode)
                    isHandsFreeActive -> GhostPersonaFormatter.formatListeningAcknowledgement(settings.userNickname, settings.languageMode)
                    settings.userNickname.isNotBlank() ->
                        "Ready for you, ${settings.userNickname}. Tap the orb or Hands-Free to talk."
                    else -> "Tap the orb or Hands-Free to speak with GHOST AI."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = GhostOffWhite,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GhostPrimaryButton(
                    text = when {
                        isHandsFreePaused || !isHandsFreeActive -> "Start"
                        else -> "Pause"
                    },
                    icon = when {
                        isHandsFreePaused || !isHandsFreeActive -> Icons.Outlined.Mic
                        else -> Icons.Outlined.Pause
                    },
                    modifier = Modifier.weight(1f),
                    testTag = "back_companion_primary_btn",
                    onClick = {
                        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        when {
                            !hasMic -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            isHandsFreePaused || !isHandsFreeActive -> viewModel.startHandsFreeListening()
                            else -> viewModel.pauseHandsFreeListening()
                        }
                    }
                )
                GhostOutlinedButton(
                    text = "Stop",
                    icon = Icons.Outlined.StopCircle,
                    enabled = isHandsFreeActive || isSpeaking || isListening,
                    modifier = Modifier.weight(0.75f),
                    onClick = { viewModel.stopVoicePlaybackAndListening() }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GhostOutlinedButton(
                    text = "Voice HUD",
                    icon = Icons.Outlined.GraphicEq,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenVoiceHud
                )
                GhostOutlinedButton(
                    text = "Exit App",
                    icon = Icons.AutoMirrored.Outlined.ExitToApp,
                    modifier = Modifier.weight(1f).testTag("back_companion_exit_btn"),
                    onClick = onExitApp
                )
            }
            }
        }
    }
}
