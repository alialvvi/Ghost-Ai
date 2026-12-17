package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.AiEngineMode
import com.example.ai.ApiConnectionState
import com.example.ai.GhostPersonaFormatter
import com.example.ai.SUPPORTED_GHOST_MODELS
import com.example.auth.signOut
import com.example.data.preferences.GhostCustomNameVault
import com.example.data.preferences.LanguageMode
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit,
    onOpenAiApiSettings: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiConfig by viewModel.geminiApiConfig.collectAsStateWithLifecycle()
    val backupResult by viewModel.backupVerification.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
    val currentUser = Firebase.auth.currentUser

    var cityDraft by remember(settings.weatherCity) { mutableStateOf(settings.weatherCity) }
    var nicknameDraft by remember(settings.userNickname) { mutableStateOf(settings.userNickname) }
    var isEditingCustomName by remember(settings.userNickname) { mutableStateOf(settings.userNickname.isBlank()) }
    var customNameError by remember { mutableStateOf<String?>(null) }
    var customNameSuccess by remember { mutableStateOf<String?>(null) }
    var assistantNameDraft by remember(settings.customAssistantName) { mutableStateOf(settings.customAssistantName) }
    var wakeWordDraft by remember(settings.wakeWord) { mutableStateOf(settings.wakeWord) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null && passphrase.length >= 6) {
            viewModel.exportEncryptedBackup(uri, passphrase)
            passphrase = ""
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && passphrase.length >= 6) {
            viewModel.restoreEncryptedBackup(uri, passphrase)
            passphrase = ""
        }
    }

    if (showExportDialog || showRestoreDialog) {
        val isExport = showExportDialog
        AlertDialog(
            onDismissRequest = { showExportDialog = false; showRestoreDialog = false; passphrase = "" },
            containerColor = GhostCharcoal,
            title = {
                Text(
                    if (isExport) "Export AES-256-GCM Backup" else "Restore Encrypted Backup",
                    color = GhostWhite
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a passphrase (minimum 6 characters). Passphrases are never saved.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GhostSilver
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Backup Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passphrase.length >= 6,
                    onClick = {
                        showExportDialog = false
                        showRestoreDialog = false
                        if (isExport) {
                            exportBackupLauncher.launch("ghost_ai_backup.ghostbak")
                        } else {
                            restoreBackupLauncher.launch(arrayOf("*/*"))
                        }
                    }
                ) { Text(if (isExport) "Choose File" else "Select Backup", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false; showRestoreDialog = false; passphrase = "" }) {
                    Text("Cancel", color = GhostSilver)
                }
            }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = GhostCharcoal,
            title = { Text("Clear All Local Assistant Data?", color = GhostCrimsonBright) },
            text = {
                Text(
                    "This wipes local chats, memories, notes, tasks, reminders, and resets preferences. Cloud records remain untouched unless deleted individually.",
                    color = GhostOffWhite
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    viewModel.clearAllLocalData()
                }) { Text("Clear Local Data", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(title = "Settings & Privacy", subtitle = "AI, Male Voice, Sync & Encrypted Vault", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GhostCard(accentBorder = true) {
                Text("Account & Security", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "Authenticated Operator", style = MaterialTheme.typography.bodyLarge, color = GhostOffWhite)
                Text(currentUser?.email ?: (currentUser?.uid ?: ""), style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Provider: ${com.example.auth.authProviderLabel(currentUser)} • ${if (currentUser?.isEmailVerified == true) "Email Verified" else "Unverified"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = GhostCrimsonBright
                )
                Spacer(modifier = Modifier.height(10.dp))
                GhostOutlinedButton(
                    text = "Sign Out",
                    icon = Icons.AutoMirrored.Outlined.Logout,
                    modifier = Modifier.fillMaxWidth().testTag("sign_out_button"),
                    onClick = { signOut(credentialManager, scope) { onSignedOut() } }
                )
            }

            GhostCard(accentBorder = true, onClick = onOpenAiApiSettings) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Key, contentDescription = null, tint = GhostCrimsonBright)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("AI & API", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            val activeModelLabel = if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                                apiConfig.personalModelId.ifBlank { "Auto-verify via API" }
                            } else {
                                settings.aiModel
                            }
                            Text(
                                text = if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY && apiConfig.hasSavedKey) {
                                    "Personal Key (${apiConfig.maskedKey}) • $activeModelLabel"
                                } else {
                                    "${apiConfig.engineMode.label} • $activeModelLabel"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = GhostSilver
                            )
                        }
                    }
                    StatusBadge(
                        label = apiConfig.connectionState.badgeLabel,
                        active = apiConfig.connectionState == ApiConnectionState.CONNECTED ||
                            apiConfig.connectionState == ApiConnectionState.READY_KEYLESS,
                        activeColor = GhostSuccess,
                        inactiveColor = GhostWarning
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                GhostPrimaryButton(
                    text = "Configure Gemini API Key & Status",
                    icon = Icons.Outlined.AutoAwesome,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "settings_open_ai_api_button",
                    onClick = onOpenAiApiSettings
                )
            }

            val verifiedPersonalModels by viewModel.verifiedPersonalModels.collectAsStateWithLifecycle()
            GhostCard {
                Text(
                    if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) "Personal API Model & Language"
                    else "Firebase AI Model & Language",
                    style = MaterialTheme.typography.titleMedium,
                    color = GhostWhite
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                    if (verifiedPersonalModels.isEmpty()) {
                        Text(
                            text = "Open Settings > AI & API and tap Refresh Supported Models to load verified Gemini text-generation models.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostWarning
                        )
                    } else {
                        verifiedPersonalModels.forEach { spec ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = apiConfig.personalModelId == spec.id,
                                    onClick = { viewModel.setPersonalGeminiModel(spec.id) }
                                )
                                Column {
                                    Text(spec.id, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                                    Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                                }
                            }
                        }
                    }
                } else {
                    SUPPORTED_GHOST_MODELS.forEach { spec ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.aiModel == spec.id,
                                onClick = { viewModel.updateSettings { it.copy(aiModel = spec.id) } }
                            )
                            Column {
                                Text(spec.label, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                                Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanguageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.languageMode == mode,
                            onClick = { viewModel.updateSettings { it.copy(languageMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }

            GhostCard {
                Text("Privacy & Automation Controls", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                SettingSwitchRow(
                    title = "Firebase Cloud Sync",
                    subtitle = "Sync memories, notes, tasks & macros ($cloudSyncState)",
                    checked = settings.cloudSyncEnabled,
                    onChange = { en -> viewModel.updateSettings { it.copy(cloudSyncEnabled = en) } }
                )
                SettingSwitchRow(
                    title = "Confirm Sensitive Actions",
                    subtitle = "Require explicit confirmation before calls, SMS, WhatsApp, or high-impact macros",
                    checked = settings.confirmSensitiveActions,
                    onChange = { en -> viewModel.updateSettings { it.copy(confirmSensitiveActions = en) } }
                )
                SettingSwitchRow(
                    title = "Auto-Speak AI Replies",
                    subtitle = "Read assistant responses aloud automatically through speaker",
                    checked = settings.autoSpeakReplies,
                    onChange = { en -> viewModel.setAutoSpeakReplies(en) }
                )
                Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cityDraft,
                        onValueChange = { cityDraft = it },
                        label = { Text("Briefing Weather City") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = ghostTextFieldColors(),
                        trailingIcon = {
                            TextButton(onClick = {
                                viewModel.updateSettings { it.copy(weatherCity = cityDraft.ifBlank { "Karachi" }) }
                            }) { Text("Save", color = GhostCrimsonBright) }
                        }
                    )
            }

            GhostCard(accentBorder = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Personalization", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text(
                            "What should Ghost AI call you?",
                            style = MaterialTheme.typography.bodyLarge,
                            color = GhostCrimsonBright
                        )
                    }
                    StatusBadge(
                        label = if (settings.userNickname.isNotBlank()) "SET" else "DEFAULT",
                        active = settings.userNickname.isNotBlank(),
                        activeColor = GhostSuccess,
                        inactiveColor = GhostSilver
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Enter any custom name or nickname. Ghost AI will naturally weave it into text chats, voice replies, and the floating companion across Urdu, Roman Urdu, and English without changing your Firebase account name or email.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )

                val previewCandidate = if (isEditingCustomName) nicknameDraft else settings.userNickname
                if (previewCandidate.trim().isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GhostPureBlack, RoundedCornerShape(10.dp))
                            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Text(
                                "Natural Preview (${settings.languageMode.label})",
                                style = MaterialTheme.typography.labelSmall,
                                color = GhostSilver
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                GhostPersonaFormatter.formatSamplePreview(previewCandidate, settings.languageMode),
                                style = MaterialTheme.typography.bodyMedium,
                                color = GhostWhite
                            )
                        }
                    }
                }

                if (!customNameError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostErrorBanner(message = customNameError!!)
                }
                if (!customNameSuccess.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostSuccessBanner(message = customNameSuccess!!)
                }

                Spacer(modifier = Modifier.height(10.dp))
                if (isEditingCustomName || settings.userNickname.isBlank()) {
                    OutlinedTextField(
                        value = nicknameDraft,
                        onValueChange = { input ->
                            nicknameDraft = input.take(GhostCustomNameVault.MAX_NAME_LENGTH)
                            customNameError = null
                        },
                        label = { Text("Custom Name or Nickname") },
                        placeholder = { Text("e.g., Boss, Ali, Commander") },
                        supportingText = {
                            Text(
                                "${nicknameDraft.trim().length}/${GhostCustomNameVault.MAX_NAME_LENGTH} characters",
                                color = GhostSilver
                            )
                        },
                        modifier = Modifier.fillMaxWidth().testTag("settings_custom_name_input"),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GhostPrimaryButton(
                            text = "Save",
                            icon = Icons.Outlined.Check,
                            modifier = Modifier.weight(1f),
                            testTag = "settings_custom_name_save_btn",
                            onClick = {
                                val res = viewModel.saveCustomUserName(nicknameDraft)
                                res.onSuccess { saved ->
                                    nicknameDraft = saved
                                    isEditingCustomName = false
                                    customNameError = null
                                    customNameSuccess = "Saved! Ghost AI will naturally call you \"$saved\"."
                                }.onFailure { err ->
                                    customNameSuccess = null
                                    customNameError = err.localizedMessage ?: "Enter a valid custom name."
                                }
                            }
                        )
                        if (settings.userNickname.isNotBlank()) {
                            GhostOutlinedButton(
                                text = "Cancel",
                                icon = Icons.Outlined.Close,
                                modifier = Modifier.weight(0.75f).testTag("settings_custom_name_cancel_btn"),
                                onClick = {
                                    nicknameDraft = settings.userNickname
                                    isEditingCustomName = false
                                    customNameError = null
                                }
                            )
                        }
                    }
                    if (settings.userNickname.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        GhostOutlinedButton(
                            text = "Reset Custom Name",
                            icon = Icons.Outlined.RestartAlt,
                            modifier = Modifier.fillMaxWidth().testTag("settings_custom_name_reset_btn"),
                            onClick = {
                                viewModel.resetCustomUserName()
                                nicknameDraft = ""
                                isEditingCustomName = true
                                customNameError = null
                                customNameSuccess = "Custom name cleared. Using default greeting."
                            }
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GhostPureBlack, RoundedCornerShape(12.dp))
                            .border(1.dp, GhostCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Currently calling you", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            Text(
                                settings.userNickname,
                                style = MaterialTheme.typography.titleLarge,
                                color = GhostWhite
                            )
                        }
                        Icon(Icons.Outlined.PersonOutline, contentDescription = null, tint = GhostCrimsonBright)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GhostPrimaryButton(
                            text = "Edit",
                            icon = Icons.Outlined.Edit,
                            modifier = Modifier.weight(1f),
                            testTag = "settings_custom_name_edit_btn",
                            onClick = {
                                nicknameDraft = settings.userNickname
                                isEditingCustomName = true
                                customNameError = null
                                customNameSuccess = null
                            }
                        )
                        GhostOutlinedButton(
                            text = "Reset",
                            icon = Icons.Outlined.RestartAlt,
                            modifier = Modifier.weight(1f).testTag("settings_custom_name_reset_btn"),
                            onClick = {
                                viewModel.resetCustomUserName()
                                nicknameDraft = ""
                                isEditingCustomName = true
                                customNameError = null
                                customNameSuccess = "Custom name cleared. Using default greeting."
                            }
                        )
                    }
                }
            }

            GhostCard {
                Text("Assistant Identity & Wake Word", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = assistantNameDraft,
                    onValueChange = { assistantNameDraft = it },
                    label = { Text("Custom Assistant Name") },
                    placeholder = { Text("GHOST AI") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        TextButton(onClick = {
                            viewModel.updateSettings { it.copy(customAssistantName = assistantNameDraft.trim()) }
                        }) { Text("Save", color = GhostCrimsonBright) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = wakeWordDraft,
                    onValueChange = { wakeWordDraft = it },
                    label = { Text("Supported Wake Word") },
                    placeholder = { Text("Hey Ghost") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        TextButton(onClick = {
                            viewModel.updateSettings { it.copy(wakeWord = wakeWordDraft.ifBlank { "Hey Ghost" }.trim()) }
                        }) { Text("Save", color = GhostCrimsonBright) }
                    }
                )
            }

            GhostCard {
                Text("Offline vs Online Capabilities", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "• Offline: Device control commands (volume, flashlight, brightness, open apps, settings panels), Accessibility automation, Macros, Notes, Tasks, Reminders, Memory Vault, AES-256-GCM Backup, and offline device speech where language packs are installed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostOffWhite
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "• Online: Gemini conversational reasoning, Live Vision OCR, Camera AI, Workspaces (Coding, Study, Marketing, Markets), Web & YouTube search, and Firebase Cloud Sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
            }

            GhostCard(accentBorder = true) {
                Text("AES-256-GCM Encrypted Backup & Restore", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Exports memories, notes, tasks, reminders, and settings using PBKDF2WithHmacSHA256 + AES-256-GCM + SHA-256 tamper verification.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostPrimaryButton(
                        text = "Export Backup",
                        icon = Icons.Outlined.Lock,
                        modifier = Modifier.weight(1f),
                        testTag = "export_backup_button",
                        onClick = { showExportDialog = true }
                    )
                    GhostOutlinedButton(
                        text = "Restore",
                        icon = Icons.Outlined.Restore,
                        modifier = Modifier.weight(1f),
                        onClick = { showRestoreDialog = true }
                    )
                }
                backupResult?.let { res ->
                    Spacer(modifier = Modifier.height(10.dp))
                    if (res.valid) {
                        GhostSuccessBanner(message = "Verified: ${res.countsSummary}")
                    } else {
                        GhostErrorBanner(message = res.error ?: "Backup verification failed.")
                    }
                }
            }

            GhostCard {
                GhostOutlinedButton(
                    text = "Clear All Local Data",
                    icon = Icons.Outlined.DeleteForever,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showClearDialog = true }
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
        )
    }
}

@Composable
fun DiagnosticsScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val a11y by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val notif by viewModel.notificationListenerConnected.collectAsStateWithLifecycle()
    val voiceSvc by viewModel.handsFreeServiceRunning.collectAsStateWithLifecycle()
    val visionSvc by viewModel.screenCaptureActive.collectAsStateWithLifecycle()
    val overlaySvc by viewModel.overlayRunning.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val macros by viewModel.macros.collectAsStateWithLifecycle()
    val sessions by viewModel.chatSessions.collectAsStateWithLifecycle()
    val logs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val geminiDiag by viewModel.geminiDiagState.collectAsStateWithLifecycle()
    val geminiBusy by viewModel.geminiDiagBusy.collectAsStateWithLifecycle()
    val apiConfig by viewModel.geminiApiConfig.collectAsStateWithLifecycle()

    val uid = Firebase.auth.currentUser?.uid ?: "Signed Out"
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val checklist = listOf(
        "1. App Foundation, Official Logo, Splash & M3 Theme" to "COMPLETE",
        "2. Gemini AI (Firebase AI Logic + Encrypted Key Vault)" to "COMPLETE",
        "3. Natural Male Voice TTS (Gemini Neural + Prosody Fallback)" to "COMPLETE",
        "4. Animated AI Companion Orb & Responsive Back Overlay" to "COMPLETE",
        "5. Hands-Free Continuous Voice & Wake-Word Service" to "COMPLETE",
        "6. Accessibility Automation Service & Numbered Badges" to "COMPLETE",
        "7. Consented Live Screen Vision (MediaProjection)" to "COMPLETE",
        "8. Camera Intelligence (CameraX Front/Rear + OCR/QR/VQA)" to "COMPLETE",
        "9. Calls, Contacts, Composer SMS, Notifications & WhatsApp" to "COMPLETE",
        "10. Long-Term Memory, Notes, Tasks & Exact Reminders" to "COMPLETE",
        "11. Least-Privilege Audited Permissions & Battery/OEM Ops" to "COMPLETE",
        "12. Workspaces, Macros, AES-256 Backup & Super Admin" to "COMPLETE"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(title = "System Diagnostics", subtitle = "Telemetry, API Compatibility & Feature Checklist", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GhostCard(accentBorder = true) {
                Text("Runtime & Cloud Health", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                DiagRow("Network Connectivity", if (isOnline) "ONLINE" else "OFFLINE", isOnline)
                DiagRow("Firebase Auth Session", uid.take(12), uid != "Signed Out")
                DiagRow("Android SDK Level", "API ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})", Build.VERSION.SDK_INT >= 26)
                DiagRow("Permissions Granted", "${permissions.count { it.isGranted }} / ${permissions.size}", true)
                DiagRow("Accessibility Service", if (a11y) "CONNECTED" else "DISABLED", a11y)
                DiagRow("Notification Listener", if (notif) "CONNECTED" else "DISABLED", notif)
                DiagRow("Hands-Free Voice Service", if (voiceSvc) "RUNNING" else "IDLE", voiceSvc)
                DiagRow("Live Screen Vision", if (visionSvc) "ACTIVE" else "IDLE", visionSvc)
                DiagRow("Floating Orb Overlay", if (overlaySvc) "ACTIVE" else "IDLE", overlaySvc)
            }

            GhostCard {
                Text("Gemini AI & App Check Status", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                DiagRow("AI Backend Mode", apiConfig.engineMode.label, true)
                if (apiConfig.hasSavedKey) {
                    DiagRow("Encrypted Key (Masked)", apiConfig.maskedKey, true)
                }
                DiagRow(
                    "Active AI Model",
                    if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                        apiConfig.personalModelId.ifBlank { "Not verified yet" }
                    } else {
                        settings.aiModel
                    },
                    true
                )
                DiagRow("Build / App Check Mode", if (com.example.BuildConfig.DEBUG) "DEBUG PROVIDER" else "RECAPTCHA ENTERPRISE", true)
                Spacer(modifier = Modifier.height(8.dp))
                GhostPrimaryButton(
                    text = if (geminiBusy) "Testing Gemini Connection..." else "Test Gemini Connection",
                    icon = Icons.Outlined.AutoAwesome,
                    enabled = !geminiBusy,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "diag_test_gemini_button",
                    onClick = { viewModel.runGeminiDiagnosticTest() }
                )
                geminiDiag?.let { res ->
                    Spacer(modifier = Modifier.height(10.dp))
                    if (res.success) {
                        GhostSuccessBanner(message = "Connected (${res.modelUsed}, ${res.latencyMs}ms): ${res.detail}")
                    } else {
                        GhostErrorBanner(message = "Failed (${res.modelUsed}): ${res.detail}")
                    }
                }
            }

            GhostCard {
                Text("Local Room Database Telemetry", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Sessions: ${sessions.size} • Memories: ${memories.size} • Notes: ${notes.size} • Tasks: ${tasks.size} • Reminders: ${reminders.size} • Macros: ${macros.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = GhostOffWhite
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Android 8.0+ / Android 10 Compatibility: Foreground notification channels configured; exact alarm / MediaProjection / CameraX / Scoped Storage SAF & Photo Picker flows gated safely by API level.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
            }

            GhostCard {
                Text("Feature Completion Checklist", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                checklist.forEach { (item, status) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite, modifier = Modifier.weight(1f))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(status, style = MaterialTheme.typography.labelSmall, color = GhostSuccess)
                    }
                }
            }

            GhostCard {
                Text("Recent Diagnostic Logs (${logs.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                if (logs.isEmpty()) {
                    Text("No events logged yet.", style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                } else {
                    logs.take(15).forEach { log ->
                        Text(
                            "[${fmt.format(Date(log.timestamp))}] ${log.level}/${log.component}: ${log.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (log.level == "ERROR") GhostCrimsonBright else GhostSilver,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, healthy: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
        Text(value, style = MaterialTheme.typography.labelMedium, color = if (healthy) GhostSuccess else GhostWarning)
    }
}
