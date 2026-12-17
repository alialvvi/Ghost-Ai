package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.AiEngineMode
import com.example.ai.ApiConnectionState
import com.example.ai.GeminiKeyStore
import com.example.ai.SUPPORTED_GHOST_MODELS
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AiApiSettingsScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val apiConfig by viewModel.geminiApiConfig.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val diagBusy by viewModel.geminiDiagBusy.collectAsStateWithLifecycle()
    val diagResult by viewModel.geminiDiagState.collectAsStateWithLifecycle()
    val verifiedPersonalModels by viewModel.verifiedPersonalModels.collectAsStateWithLifecycle()
    val modelsRefreshBusy by viewModel.modelsRefreshBusy.collectAsStateWithLifecycle()

    var editingKey by remember(apiConfig.hasSavedKey) { mutableStateOf(!apiConfig.hasSavedKey) }
    var keyDraft by remember { mutableStateOf("") }
    var showDraftPlaintext by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val fmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Remove Saved Gemini API Key?", color = GhostWhite) },
            text = {
                Text(
                    "GHOST AI will securely erase the encrypted API key from this device and switch back to Firebase AI Logic (App Check).",
                    color = GhostSilver
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRemoveDialog = false
                    keyDraft = ""
                    localError = null
                    viewModel.removePersonalGeminiApiKey()
                    editingKey = true
                }) {
                    Text("Remove Key", color = GhostCrimsonBright)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDialog = false }) {
                    Text("Cancel", color = GhostSilver)
                }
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
            title = "AI & Gemini API",
            subtitle = "Engine Provider, Encrypted Key Vault & Live Verification",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = apiConfig.connectionState.badgeLabel,
                    active = apiConfig.connectionState == ApiConnectionState.CONNECTED ||
                        apiConfig.connectionState == ApiConnectionState.READY_KEYLESS,
                    activeColor = GhostSuccess,
                    inactiveColor = if (apiConfig.connectionState == ApiConnectionState.FAILED) GhostCrimsonBright else GhostWarning
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live Connection Summary Card
            GhostCard(accentBorder = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Gemini Service Status", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    StatusBadge(
                        label = if (isOnline) "NETWORK ONLINE" else "OFFLINE",
                        active = isOnline,
                        activeColor = GhostSuccess,
                        inactiveColor = GhostWarning
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val displayedModel = if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                    apiConfig.personalModelId.ifBlank { "Not verified yet (tap Refresh Supported Models)" }
                } else {
                    settings.aiModel
                }
                Text(
                    text = "Active Provider: ${apiConfig.engineMode.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostOffWhite,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("active_provider_label")
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Selected Model: $displayedModel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostCrimsonBright,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("active_model_label")
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = apiConfig.statusDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (apiConfig.connectionState) {
                        ApiConnectionState.FAILED -> GhostCrimsonBright
                        ApiConnectionState.CONNECTED, ApiConnectionState.READY_KEYLESS -> GhostSuccess
                        else -> GhostSilver
                    }
                )
                if (apiConfig.lastTestedAtMillis > 0L) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Last checked: ${fmt.format(Date(apiConfig.lastTestedAtMillis))} • Model: ${apiConfig.lastTestedModel.ifBlank { displayedModel }} • Latency: ${apiConfig.lastLatencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostSilver
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                GhostPrimaryButton(
                    text = if (diagBusy) "Verifying Live Connection..." else "Test Gemini Connection",
                    icon = Icons.Outlined.NetworkCheck,
                    enabled = !diagBusy,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "ai_api_test_connection_button",
                    onClick = {
                        localError = null
                        val typed = if (editingKey && keyDraft.isNotBlank()) keyDraft.trim() else null
                        viewModel.testGeminiApiConnection(typed)
                    }
                )
                diagResult?.let { res ->
                    Spacer(modifier = Modifier.height(10.dp))
                    if (res.success) {
                        GhostSuccessBanner(message = "Verified (${res.modelUsed}, ${res.latencyMs}ms): ${res.detail}")
                    } else {
                        GhostErrorBanner(message = "Verification failed (${res.modelUsed}): ${res.detail}")
                    }
                }
            }

            // 2. Active AI Engine Selection
            GhostCard {
                Text("AI Connection Mode", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Choose between keyless Firebase AI Logic (App Check) or your own encrypted Personal Gemini API Key.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                AiEngineMode.entries.forEach { mode ->
                    val selected = apiConfig.engineMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) GhostCrimsonSubtle else GhostPureBlack)
                            .border(
                                1.dp,
                                if (selected) GhostCrimson else GhostSurfaceBorder,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { viewModel.setAiEngineMode(mode) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { viewModel.setAiEngineMode(mode) },
                            colors = RadioButtonDefaults.colors(selectedColor = GhostCrimsonBright)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                            Text(mode.description, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                        }
                    }
                }
            }

            // 3. Encrypted Personal Gemini API Key Management
            GhostCard(accentBorder = apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                Text("Gemini API Key Vault", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Keys are encrypted on-device with Android Keystore (AES-256-GCM). Saved keys are always masked and never displayed in full.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (apiConfig.hasSavedKey) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(GhostPureBlack)
                            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Saved Key (Masked)", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            Text(
                                text = apiConfig.maskedKey,
                                style = MaterialTheme.typography.titleMedium,
                                color = GhostWhite,
                                modifier = Modifier.testTag("saved_masked_api_key")
                            )
                        }
                        Icon(Icons.Outlined.Lock, contentDescription = "Hardware encrypted", tint = GhostSuccess)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostOutlinedButton(
                            text = if (editingKey) "Cancel Change" else "Change Key",
                            icon = Icons.Outlined.Edit,
                            modifier = Modifier.weight(1f).testTag("change_api_key_button"),
                            onClick = {
                                editingKey = !editingKey
                                keyDraft = ""
                                localError = null
                            }
                        )
                        GhostOutlinedButton(
                            text = "Remove Key",
                            icon = Icons.Outlined.DeleteOutline,
                            modifier = Modifier.weight(1f).testTag("remove_api_key_button"),
                            onClick = { showRemoveDialog = true }
                        )
                    }
                }

                if (editingKey) {
                    if (apiConfig.hasSavedKey) Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = {
                            keyDraft = it
                            localError = null
                        },
                        label = { Text(if (apiConfig.hasSavedKey) "Enter Replacement Gemini API Key" else "Paste Gemini API Key") },
                        placeholder = { Text("AIza...", color = GhostDimGrey) },
                        singleLine = true,
                        visualTransformation = if (showDraftPlaintext) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gemini_api_key_input"),
                        colors = ghostTextFieldColors(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showDraftPlaintext = !showDraftPlaintext },
                                modifier = Modifier.testTag("toggle_api_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showDraftPlaintext) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showDraftPlaintext) "Hide API key" else "Show API key",
                                    tint = GhostCrimsonBright
                                )
                            }
                        }
                    )

                    if (!localError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        GhostErrorBanner(message = localError!!)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    GhostPrimaryButton(
                        text = "Save Encrypted Key",
                        icon = Icons.Outlined.Save,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "save_api_key_button",
                        onClick = {
                            val err = GeminiKeyStore.validateKeyFormat(keyDraft)
                            if (err != null) {
                                localError = err
                            } else {
                                val res = viewModel.savePersonalGeminiApiKey(keyDraft)
                                if (res.isSuccess) {
                                    keyDraft = ""
                                    showDraftPlaintext = false
                                    editingKey = false
                                    localError = null
                                } else {
                                    localError = res.exceptionOrNull()?.localizedMessage ?: "Unable to save key."
                                }
                            }
                        }
                    )
                }
            }

            // 4. Model Selection (Active Provider)
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) "Gemini REST API Model"
                        else "Firebase AI Logic Model",
                        style = MaterialTheme.typography.titleMedium,
                        color = GhostWhite
                    )
                    if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                        StatusBadge(
                            label = if (apiConfig.modelsVerifiedFromApi) "LIVE VERIFIED (${verifiedPersonalModels.size})" else "UNVERIFIED",
                            active = apiConfig.modelsVerifiedFromApi,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostWarning
                        )
                    } else {
                        StatusBadge(
                            label = "APP CHECK CATALOG",
                            active = true,
                            activeColor = GhostSuccess
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                    if (verifiedPersonalModels.isEmpty()) {
                        Text(
                            text = if (apiConfig.personalModelId.isNotBlank()) {
                                "Saved selection (${apiConfig.personalModelId}) has not been verified against /v1beta/models yet. Tap Refresh Supported Models or Test Gemini Connection to load supported text-generation models."
                            } else {
                                "No verified Gemini REST models loaded yet. Enter or save your API key and tap Refresh Supported Models to query official /v1beta/models."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostWarning
                        )
                    } else {
                        verifiedPersonalModels.forEach { spec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.setPersonalGeminiModel(spec.id) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = apiConfig.personalModelId == spec.id,
                                    onClick = { viewModel.setPersonalGeminiModel(spec.id) },
                                    colors = RadioButtonDefaults.colors(selectedColor = GhostCrimsonBright)
                                )
                                Column {
                                    Text(spec.id, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                                    Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostOutlinedButton(
                        text = if (modelsRefreshBusy) "Fetching Official Models..." else "Refresh Supported Models",
                        icon = Icons.Outlined.Sync,
                        enabled = !modelsRefreshBusy && (apiConfig.hasSavedKey || keyDraft.isNotBlank()),
                        modifier = Modifier.fillMaxWidth().testTag("refresh_gemini_models_button"),
                        onClick = {
                            val typed = if (editingKey && keyDraft.isNotBlank()) keyDraft.trim() else null
                            viewModel.refreshGeminiModels(typed)
                        }
                    )
                } else {
                    Text(
                        text = "Firebase AI Logic uses keyless App Check attestation with Firebase-supported Gemini models.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostSilver
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SUPPORTED_GHOST_MODELS.forEach { spec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateSettings { it.copy(aiModel = spec.id) } }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.aiModel == spec.id,
                                onClick = { viewModel.updateSettings { it.copy(aiModel = spec.id) } },
                                colors = RadioButtonDefaults.colors(selectedColor = GhostCrimsonBright)
                            )
                            Column {
                                Text(spec.label, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                                Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            }
                        }
                    }
                }
            }
        }
    }
}
