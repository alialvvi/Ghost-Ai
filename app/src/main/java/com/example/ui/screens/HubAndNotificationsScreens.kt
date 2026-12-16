package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.auth.authProviderLabel
import com.example.auth.changeEmailPassword
import com.example.auth.hasPasswordProvider
import com.example.auth.signOut
import com.example.auth.updateUserDisplayName
import com.example.automation.SettingsPanel
import com.example.comms.GhostNotificationListenerService
import com.example.ui.components.*
import com.example.ui.navigation.GhostRoute
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class HubRowItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val route: String,
    val badge: String? = null,
    val badgeActive: Boolean = false
)

@Composable
fun ActionsHubScreen(
    viewModel: GhostViewModel,
    onNavigate: (String) -> Unit
) {
    val a11yOn by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val visionOn by viewModel.screenCaptureActive.collectAsStateWithLifecycle()
    val voiceOn by viewModel.handsFreeServiceRunning.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val macros by viewModel.macros.collectAsStateWithLifecycle()
    val logs by viewModel.automationLogs.collectAsStateWithLifecycle()

    val overlayOn by viewModel.overlayRunning.collectAsStateWithLifecycle()

    val controlRows = listOf(
        HubRowItem("Floating Companion", "Movable neon-red ghost orb, tap controls & overlay mode", Icons.Outlined.BubbleChart, GhostRoute.COMPANION, if (overlayOn) "LIVE" else null, overlayOn),
        HubRowItem("Phone Control Center", "Volume, brightness, flashlight, apps & system panels", Icons.Outlined.Tune, GhostRoute.COMMANDS),
        HubRowItem("Accessibility & Comms", "Numbered element badges, gestures, calls, SMS & WhatsApp", Icons.Outlined.TouchApp, GhostRoute.AUTOMATION, if (a11yOn) "A11Y ON" else "SETUP", a11yOn),
        HubRowItem("Macros & Routines", "${macros.size} automated presets & custom routines", Icons.Outlined.Bolt, GhostRoute.MACROS),
        HubRowItem("Live Screen Vision", "Consented screen OCR, element ID & action suggestions", Icons.Outlined.Visibility, GhostRoute.LIVE_VISION, if (visionOn) "LIVE" else null, visionOn),
        HubRowItem("Camera Intelligence", "Front/rear CameraX OCR, QR & object understanding", Icons.Outlined.PhotoCamera, GhostRoute.CAMERA),
        HubRowItem("Ghost Voice HUD", "Deep male voice recognition & hands-free service", Icons.Outlined.GraphicEq, GhostRoute.VOICE, if (voiceOn) "SERVICE" else null, voiceOn)
    )

    val productivityRows = listOf(
        HubRowItem("Notes & Tasks", "${tasks.count { !it.completed }} open tasks • synced vault", Icons.Outlined.Checklist, GhostRoute.NOTES_TASKS),
        HubRowItem("Reminders & Agenda", "${reminders.count { it.enabled }} active exact alarms", Icons.Outlined.Alarm, GhostRoute.REMINDERS),
        HubRowItem("Personal Memory", "${memories.size} long-term personal facts", Icons.Outlined.Psychology, GhostRoute.MEMORY),
        HubRowItem("Notifications & Activity", "${logs.size} recent automation events", Icons.Outlined.Notifications, GhostRoute.NOTIFICATIONS)
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Command & Action Modules", style = MaterialTheme.typography.headlineLarge, color = GhostWhite)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Control Android hardware, run Accessibility workflows, inspect screens, and manage memory.",
                style = MaterialTheme.typography.bodyMedium,
                color = GhostSilver
            )
        }

        item {
            Text("DEVICE & VISION CONTROL", style = MaterialTheme.typography.labelMedium, color = GhostCrimsonBright)
        }
        items(controlRows, key = { it.route }) { item ->
            HubNavCard(item = item, onClick = { onNavigate(item.route) })
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text("PRODUCTIVITY & MEMORY", style = MaterialTheme.typography.labelMedium, color = GhostCrimsonBright)
        }
        items(productivityRows, key = { it.route }) { item ->
            HubNavCard(item = item, onClick = { onNavigate(item.route) })
        }
    }
}

@Composable
fun ProfileHubScreen(
    viewModel: GhostViewModel,
    onNavigate: (String) -> Unit,
    onSignedOut: () -> Unit,
    adminViewModel: com.example.viewmodel.GhostAdminViewModel? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val backupVerification by viewModel.backupVerification.collectAsStateWithLifecycle()
    val entitlementState = adminViewModel?.effectiveEntitlement?.collectAsStateWithLifecycle()
    val globalConfigState = adminViewModel?.globalConfig?.collectAsStateWithLifecycle()
    val releasesState = adminViewModel?.apkReleases?.collectAsStateWithLifecycle()
    val adminBannerState = adminViewModel?.bannerMessage?.collectAsStateWithLifecycle()
    val adminErrorState = adminViewModel?.errorMessage?.collectAsStateWithLifecycle()

    var user by remember { mutableStateOf(Firebase.auth.currentUser) }
    val grantedPerms = permissions.count { it.isGranted }
    val entitlement = entitlementState?.value
    val globalConfig = globalConfigState?.value
    val latestRelease = releasesState?.value?.firstOrNull()

    var showLicenseDialog by remember { mutableStateOf(false) }
    var licenseDraft by remember { mutableStateOf("") }
    var showEditProfileDialog by remember { mutableStateOf(false) }
    var editNameDraft by remember(user?.displayName) { mutableStateOf(user?.displayName.orEmpty()) }
    var editNicknameDraft by remember(settings.userNickname) { mutableStateOf(settings.userNickname) }

    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var currentPwdDraft by remember { mutableStateOf("") }
    var newPwdDraft by remember { mutableStateOf("") }
    var confirmPwdDraft by remember { mutableStateOf("") }
    var showPwdFields by remember { mutableStateOf(false) }
    var profileBusy by remember { mutableStateOf(false) }
    var profileSuccess by remember { mutableStateOf<String?>(null) }
    var profileError by remember { mutableStateOf<String?>(null) }

    var renameDraft by remember(settings.customAssistantName, globalConfig?.assistantName) {
        mutableStateOf(settings.customAssistantName.ifBlank { globalConfig?.assistantName ?: "GHOST AI" })
    }

    if (showEditProfileDialog) {
        AlertDialog(
            onDismissRequest = { showEditProfileDialog = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Edit Profile", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editNameDraft,
                        onValueChange = { editNameDraft = it },
                        label = { Text("Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_profile_name_input"),
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = editNicknameDraft,
                        onValueChange = { editNicknameDraft = it },
                        label = { Text("Assistant Greeting Nickname") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_profile_nickname_input"),
                        colors = ghostTextFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !profileBusy && editNameDraft.trim().length >= 2,
                    onClick = {
                        showEditProfileDialog = false
                        profileBusy = true
                        profileError = null
                        profileSuccess = null
                        scope.launch {
                            val res = updateUserDisplayName(editNameDraft)
                            viewModel.updateSettings { it.copy(userNickname = editNicknameDraft.trim()) }
                            if (res.isSuccess) {
                                adminViewModel?.repo?.ensureUserAndDeviceRegistered()
                                user = Firebase.auth.currentUser
                                profileSuccess = "Profile updated & synced."
                            } else {
                                profileError = res.exceptionOrNull()?.localizedMessage ?: "Failed to update profile."
                            }
                            profileBusy = false
                        }
                    }
                ) { Text("Save", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showEditProfileDialog = false }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    if (showChangePasswordDialog) {
        AlertDialog(
            onDismissRequest = { showChangePasswordDialog = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Password, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Change Account Password", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = currentPwdDraft,
                        onValueChange = { currentPwdDraft = it },
                        label = { Text("Current Password") },
                        singleLine = true,
                        visualTransformation = if (showPwdFields) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = newPwdDraft,
                        onValueChange = { newPwdDraft = it },
                        label = { Text("New Password (8+ chars, letter+num)") },
                        singleLine = true,
                        visualTransformation = if (showPwdFields) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = confirmPwdDraft,
                        onValueChange = { confirmPwdDraft = it },
                        label = { Text("Confirm New Password") },
                        singleLine = true,
                        visualTransformation = if (showPwdFields) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = ghostTextFieldColors()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = showPwdFields,
                            onCheckedChange = { showPwdFields = it }
                        )
                        Text("Show passwords", style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !profileBusy && currentPwdDraft.isNotEmpty() && newPwdDraft.isNotEmpty(),
                    onClick = {
                        showChangePasswordDialog = false
                        profileBusy = true
                        profileError = null
                        profileSuccess = null
                        scope.launch {
                            val res = changeEmailPassword(currentPwdDraft, newPwdDraft, confirmPwdDraft)
                            currentPwdDraft = ""
                            newPwdDraft = ""
                            confirmPwdDraft = ""
                            profileBusy = false
                            res.onSuccess {
                                profileSuccess = "Account password updated securely."
                            }.onFailure { err ->
                                profileError = err.localizedMessage ?: "Password update failed."
                            }
                        }
                    }
                ) { Text("Update Password", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showChangePasswordDialog = false
                    currentPwdDraft = ""
                    newPwdDraft = ""
                    confirmPwdDraft = ""
                }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    if (showLicenseDialog && adminViewModel != null) {
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Key, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Activate or Upgrade License", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a GHOST AI license key to activate or extend your device subscription.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostSilver
                    )
                    OutlinedTextField(
                        value = licenseDraft,
                        onValueChange = { licenseDraft = it.uppercase() },
                        label = { Text("License Key") },
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = licenseDraft.trim().length >= 10,
                    onClick = {
                        adminViewModel.activateLicenseKey(licenseDraft)
                        licenseDraft = ""
                        showLicenseDialog = false
                    }
                ) { Text("Verify & Bind", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showLicenseDialog = false }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    val overlayOn by viewModel.overlayRunning.collectAsStateWithLifecycle()
    val bgStatus by viewModel.backgroundStatus.collectAsStateWithLifecycle()

    val systemCards = buildList {
        add(HubRowItem("Floating Companion", "Overlay orb position, mic mute & over-app panel", Icons.Outlined.BubbleChart, GhostRoute.COMPANION, if (overlayOn) "LIVE" else null, overlayOn))
        add(HubRowItem("Background & Battery Ops", "Battery exemption, OPPO/ColorOS guide & Voice service", Icons.Outlined.BatteryChargingFull, GhostRoute.BATTERY_BACKGROUND, if (bgStatus.batteryOptimizationExempt) "EXEMPT" else "CHECK", bgStatus.batteryOptimizationExempt))
        add(HubRowItem("Permission Center", "$grantedPerms of ${permissions.size} permissions active", Icons.Outlined.Shield, GhostRoute.PERMISSIONS, "$grantedPerms/${permissions.size}", grantedPerms == permissions.size))
        add(HubRowItem("Settings & Privacy", "AI model (${settings.aiModel}), male voice, sync & confirmations", Icons.Outlined.Settings, GhostRoute.SETTINGS))
        add(HubRowItem("Backup & Restore", backupVerification?.let { if (it.valid) "Last backup verified" else "Verification error" } ?: "AES-256-GCM encrypted local vault export/import", Icons.Outlined.Lock, GhostRoute.SETTINGS))
        add(HubRowItem("Notifications & Activity", "Live reader, automation logs & error history", Icons.Outlined.Notifications, GhostRoute.NOTIFICATIONS))
        add(HubRowItem("System Diagnostics", "Cloud connectivity, Room telemetry & feature checklist", Icons.Outlined.MonitorHeart, GhostRoute.DIAGNOSTICS, if (isOnline) "ONLINE" else "OFFLINE", isOnline))
        if (adminViewModel != null) {
            add(
                HubRowItem(
                    title = "Super Admin Console",
                    subtitle = "Licenses, trials, users/devices, Ghost identity & APK releases",
                    icon = Icons.Outlined.AdminPanelSettings,
                    route = GhostRoute.ADMIN,
                    badge = if (entitlement?.status == com.example.admin.EntitlementStatus.SUPER_ADMIN) "OWNER" else "LOCKED",
                    badgeActive = entitlement?.status == com.example.admin.EntitlementStatus.SUPER_ADMIN
                )
            )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Operator Profile", style = MaterialTheme.typography.headlineLarge, color = GhostWhite)
        }

        if (!profileSuccess.isNullOrBlank()) {
            item { GhostSuccessBanner(message = profileSuccess!!) }
        }
        if (!profileError.isNullOrBlank()) {
            item { GhostErrorBanner(message = profileError!!) }
        }
        if (!adminBannerState?.value.isNullOrBlank()) {
            item { GhostSuccessBanner(message = adminBannerState!!.value!!) }
        }
        if (!adminErrorState?.value.isNullOrBlank()) {
            item { GhostErrorBanner(message = adminErrorState!!.value!!) }
        }

        item {
            GhostCard(accentBorder = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val photoUrl = user?.photoUrl
                    if (photoUrl != null) {
                        AsyncImage(
                            model = photoUrl,
                            contentDescription = "Operator Profile Photo",
                            placeholder = painterResource(id = R.drawable.ghost_official_logo),
                            error = painterResource(id = R.drawable.ghost_official_logo),
                            fallback = painterResource(id = R.drawable.ghost_official_logo),
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.5.dp, GhostCrimson, RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Image(
                            painter = painterResource(id = R.drawable.ghost_official_logo),
                            contentDescription = "GHOST AI Brand Emblem",
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.5.dp, GhostCrimson, RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            user?.displayName?.takeIf { it.isNotBlank() } ?: "GHOST Operator",
                            style = MaterialTheme.typography.titleLarge,
                            color = GhostWhite
                        )
                        Text(
                            user?.email ?: (user?.uid ?: "Authenticated Session"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = GhostSilver
                        )
                        if (settings.userNickname.isNotBlank()) {
                            Text(
                                "Nickname: ${settings.userNickname}",
                                style = MaterialTheme.typography.labelSmall,
                                color = GhostCrimsonBright
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            StatusBadge(
                                label = if (user?.isEmailVerified == true) "VERIFIED" else "UNVERIFIED",
                                active = user?.isEmailVerified == true,
                                activeColor = GhostSuccess,
                                inactiveColor = GhostWarning
                            )
                            StatusBadge(
                                label = authProviderLabel(user),
                                active = true,
                                activeColor = GhostCrimsonBright
                            )
                            StatusBadge(
                                label = if (isOnline) "ONLINE" else "OFFLINE",
                                active = isOnline,
                                activeColor = GhostSuccess,
                                inactiveColor = GhostWarning
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GhostOutlinedButton(
                        text = "Edit Profile",
                        icon = Icons.Outlined.Edit,
                        modifier = Modifier.weight(1f).testTag("profile_edit_button"),
                        onClick = {
                            editNameDraft = user?.displayName.orEmpty()
                            editNicknameDraft = settings.userNickname
                            showEditProfileDialog = true
                        }
                    )
                    if (hasPasswordProvider(user)) {
                        GhostOutlinedButton(
                            text = "Change Password",
                            icon = Icons.Outlined.Password,
                            modifier = Modifier.weight(1f).testTag("profile_change_password_button"),
                            onClick = { showChangePasswordDialog = true }
                        )
                    }
                }
                if (!hasPasswordProvider(user)) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Signed in via Google Identity — manage password in Google Account settings.",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostDimGrey
                    )
                }
            }
        }

        if (entitlement != null && adminViewModel != null) {
            item {
                GhostCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("License & Subscription", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        StatusBadge(
                            label = entitlement.status.name.replace('_', ' '),
                            active = entitlement.hasAppAccess,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(entitlement.headline, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                    Text(entitlement.detail, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    if (entitlement.expiresAtMillis != null && entitlement.expiresAtMillis > 0L) {
                        Text(
                            "Valid until: ${fmtDateTime(entitlement.expiresAtMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostSuccess
                        )
                    }
                    Text("Device ID: ${adminViewModel.deviceFingerprint}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                    Spacer(modifier = Modifier.height(10.dp))
                    GhostOutlinedButton(
                        text = "Enter / Upgrade License Key",
                        icon = Icons.Outlined.Key,
                        modifier = Modifier.fillMaxWidth().testTag("profile_activate_license"),
                        onClick = { showLicenseDialog = true }
                    )
                }
            }
        }

        if (globalConfig != null) {
            item {
                GhostCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Assistant Identity", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        StatusBadge(
                            label = if (globalConfig.allowUserAssistantRename) "CUSTOMIZABLE" else "ADMIN LOCKED",
                            active = globalConfig.allowUserAssistantRename
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (globalConfig.allowUserAssistantRename) {
                        OutlinedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it },
                            label = { Text("Custom Assistant Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ghostTextFieldColors(),
                            trailingIcon = {
                                TextButton(onClick = {
                                    viewModel.updateSettings { it.copy(customAssistantName = renameDraft.trim()) }
                                }) { Text("Save", color = GhostCrimsonBright) }
                            }
                        )
                    } else {
                        Text(
                            "Global Name: ${globalConfig.assistantName} • Wake: \"${globalConfig.defaultWakeWord}\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostSilver
                        )
                    }
                    if (latestRelease != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = GhostSurfaceBorder.copy(alpha = 0.4f))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Latest Release: v${latestRelease.versionName} (${latestRelease.versionCode}) • ${latestRelease.buildStatus}",
                            style = MaterialTheme.typography.labelMedium,
                            color = GhostSilver
                        )
                    }
                }
            }
        }

        items(systemCards, key = { it.title }) { item ->
            HubNavCard(item = item, onClick = { onNavigate(item.route) })
        }

        item {
            GhostOutlinedButton(
                text = "Sign Out",
                icon = Icons.Outlined.Logout,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_sign_out_button"),
                onClick = { signOut(credentialManager, scope) { onSignedOut() } }
            )
        }
    }
}

private fun fmtDateTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
fun NotificationsActivityScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val notifConnected by viewModel.notificationListenerConnected.collectAsStateWithLifecycle()
    val activeNotifications by viewModel.activeNotifications.collectAsStateWithLifecycle()
    val automationLogs by viewModel.automationLogs.collectAsStateWithLifecycle()
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var replyTargetKey by remember { mutableStateOf<String?>(null) }
    var replyDraft by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }

    if (replyTargetKey != null) {
        AlertDialog(
            onDismissRequest = { replyTargetKey = null },
            containerColor = GhostCharcoal,
            title = { Text("Reply to Notification", color = GhostWhite) },
            text = {
                OutlinedTextField(
                    value = replyDraft,
                    onValueChange = { replyDraft = it },
                    placeholder = { Text("Enter message...", color = GhostSilver) },
                    colors = ghostTextFieldColors()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = replyDraft.isNotBlank(),
                    onClick = {
                        GhostNotificationListenerService.instance?.replyToNotification(replyTargetKey!!, replyDraft)
                        replyDraft = ""
                        replyTargetKey = null
                    }
                ) { Text("Send", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { replyTargetKey = null }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Notifications & Activity",
            subtitle = "Live Reader, Automation Runs & Telemetry",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (notifConnected) "LISTENER ON" else "LISTENER OFF",
                    active = notifConnected
                )
            }
        )

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = GhostObsidian,
            contentColor = GhostWhite
        ) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Notifications (${activeNotifications.size})") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Automation (${automationLogs.size})") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("System (${diagnosticLogs.size})") })
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    if (!notifConnected) {
                        item {
                            GhostPermissionGateCard(
                                icon = Icons.Outlined.NotificationsActive,
                                title = "Notification Listener Access",
                                explanation = "Grant Notification Access in Android Settings so GHOST AI can read incoming notifications for Briefings and quick replies.",
                                actionLabel = "Open Notification Access Settings",
                                onGrant = { viewModel.phoneControl.openSettingsPanel(SettingsPanel.NOTIFICATION_LISTENER) }
                            )
                        }
                    }
                    if (activeNotifications.isEmpty()) {
                        item {
                            GhostEmptyState(
                                icon = Icons.Outlined.NotificationsNone,
                                title = "No Active Notifications",
                                message = if (notifConnected) "Incoming device notifications will appear here." else "Enable Notification Listener above to monitor alerts."
                            )
                        }
                    } else {
                        items(activeNotifications, key = { it.key }) { notif ->
                            GhostCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(notif.title.ifBlank { notif.packageName }, style = MaterialTheme.typography.titleMedium, color = GhostWhite, modifier = Modifier.weight(1f))
                                    Text(fmt.format(Date(notif.postTime)), style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                                }
                                if (notif.text.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(notif.text, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                                }
                                if (notif.canReply) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    GhostOutlinedButton(
                                        text = "Quick Reply",
                                        icon = Icons.Outlined.Reply,
                                        onClick = { replyTargetKey = notif.key }
                                    )
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (automationLogs.isEmpty()) {
                        item {
                            GhostEmptyState(
                                icon = Icons.Outlined.Bolt,
                                title = "No Automation Runs Logged",
                                message = "Commands, Accessibility gestures, and Macros are recorded here."
                            )
                        }
                    } else {
                        items(automationLogs, key = { it.id }) { log ->
                            GhostCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusBadge(
                                        label = "${log.source} • ${log.status}",
                                        active = log.status == "SUCCESS",
                                        activeColor = GhostSuccess,
                                        inactiveColor = GhostWarning
                                    )
                                    Text(fmt.format(Date(log.timestamp)), style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(log.summary, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
                            }
                        }
                    }
                }
                2 -> {
                    if (diagnosticLogs.isEmpty()) {
                        item {
                            GhostEmptyState(
                                icon = Icons.Outlined.MonitorHeart,
                                title = "No System Events",
                                message = "Initialization, sync, and diagnostic events appear here."
                            )
                        }
                    } else {
                        items(diagnosticLogs, key = { it.id }) { d ->
                            GhostCard(accentBorder = d.level == "ERROR") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${d.level} / ${d.component}", style = MaterialTheme.typography.labelMedium, color = if (d.level == "ERROR") GhostCrimsonBright else GhostSuccess)
                                    Text(fmt.format(Date(d.timestamp)), style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(d.message, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubNavCard(
    item: HubRowItem,
    onClick: () -> Unit
) {
    GhostCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hub_${item.route}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GhostCrimsonSubtle)
                    .border(1.dp, GhostCrimson.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(item.icon, contentDescription = null, tint = GhostCrimsonBright)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite, fontWeight = FontWeight.SemiBold)
                Text(item.subtitle, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
            }
            if (item.badge != null) {
                StatusBadge(label = item.badge, active = item.badgeActive, activeColor = GhostSuccess, inactiveColor = GhostCrimsonBright)
                Spacer(modifier = Modifier.width(6.dp))
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Open ${item.title}", tint = GhostSilver)
        }
    }
}
