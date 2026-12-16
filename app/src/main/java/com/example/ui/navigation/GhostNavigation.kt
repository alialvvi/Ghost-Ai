package com.example.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostAdminViewModel
import com.example.viewmodel.GhostViewModel
import com.example.viewmodel.PendingSensitiveAction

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

    LaunchedEffect(startRouteOverride) {
        if (!startRouteOverride.isNullOrBlank() && startRouteOverride != currentRoute) {
            navController.navigate(startRouteOverride) {
                launchSingleTop = true
            }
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
            is PendingSensitiveAction.Sms -> "Confirm SMS Dispatch" to "Send SMS to \"${action.target}\":\n\"${action.message}\""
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
                            onSignedOut = onSignedOut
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
    }
}
