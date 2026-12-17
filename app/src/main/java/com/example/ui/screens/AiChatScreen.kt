package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.AiEngineMode
import com.example.ai.SUPPORTED_GHOST_MODELS
import com.example.data.local.ChatMessageEntity
import com.example.data.preferences.LanguageMode
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GhostViewModel

@Composable
fun AiChatScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val sessions by viewModel.chatSessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiConfig by viewModel.geminiApiConfig.collectAsStateWithLifecycle()
    val verifiedPersonalModels by viewModel.verifiedPersonalModels.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val isHandsFreeActive by viewModel.isHandsFreeActive.collectAsStateWithLifecycle()
    val isHandsFreePaused by viewModel.isHandsFreePaused.collectAsStateWithLifecycle()
    val voiceLoopState by viewModel.voiceLoopState.collectAsStateWithLifecycle()
    val voiceRms by viewModel.voiceRms.collectAsStateWithLifecycle()
    val audioSpectrum by viewModel.audioSpectrum.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceError.collectAsStateWithLifecycle()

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

    var inputText by remember { mutableStateOf("") }
    var showModelMenu by remember { mutableStateOf(false) }
    var showLangMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceListening()
    }

    LaunchedEffect(messages.size, streamState) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
    ) {
        GhostBackgroundVisualizer(
            state = bgState,
            audioLevel = voiceRms,
            audioSpectrum = audioSpectrum,
            readabilityScrimAlpha = 0.44f,
            centerVerticalBias = 0.40f,
            visualizerTestTag = "chat_background_visualizer"
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .navigationBarsPadding()
        ) {
        val activeProviderTag = if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
            "API Key"
        } else {
            "Firebase"
        }
        val activeModelDisplay = if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
            apiConfig.personalModelId.ifBlank { "Auto-verify" }
        } else {
            settings.aiModel
        }
        GhostTopBar(
            title = "AI Brain",
            subtitle = "$activeModelDisplay ($activeProviderTag) • ${settings.languageMode.label}",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (isOnline) "ONLINE" else "OFFLINE",
                    active = isOnline,
                    activeColor = GhostSuccess,
                    inactiveColor = GhostWarning
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box {
                    IconButton(onClick = { showModelMenu = true }) {
                        Icon(Icons.Outlined.Memory, contentDescription = "Select AI Model", tint = GhostWhite)
                    }
                    DropdownMenu(
                        expanded = showModelMenu,
                        onDismissRequest = { showModelMenu = false },
                        containerColor = GhostCharcoalElevated
                    ) {
                        if (apiConfig.engineMode == AiEngineMode.PERSONAL_API_KEY) {
                            if (verifiedPersonalModels.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("Refresh Supported Models", color = GhostCrimsonBright)
                                            Text("Query official /v1beta/models", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                                        }
                                    },
                                    onClick = {
                                        viewModel.refreshGeminiModels()
                                        showModelMenu = false
                                    }
                                )
                            } else {
                                verifiedPersonalModels.forEach { spec ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(spec.id, color = GhostWhite)
                                                Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                                            }
                                        },
                                        onClick = {
                                            viewModel.setPersonalGeminiModel(spec.id)
                                            showModelMenu = false
                                        }
                                    )
                                }
                            }
                        } else {
                            SUPPORTED_GHOST_MODELS.forEach { spec ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(spec.label, color = GhostWhite)
                                            Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                                        }
                                    },
                                    onClick = {
                                        viewModel.updateSettings { it.copy(aiModel = spec.id) }
                                        showModelMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
                Box {
                    IconButton(onClick = { showLangMenu = true }) {
                        Icon(Icons.Outlined.Translate, contentDescription = "Select Language", tint = GhostWhite)
                    }
                    DropdownMenu(
                        expanded = showLangMenu,
                        onDismissRequest = { showLangMenu = false },
                        containerColor = GhostCharcoalElevated
                    ) {
                        LanguageMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label, color = GhostWhite) },
                                onClick = {
                                    viewModel.updateSettings { it.copy(languageMode = mode) }
                                    showLangMenu = false
                                }
                            )
                        }
                    }
                }
            }
        )

        // Multi-session selector row
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                FilledTonalIconButton(
                    onClick = { viewModel.createNewChatSession() },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = GhostCrimson,
                        contentColor = GhostWhite
                    ),
                    modifier = Modifier.size(40.dp).testTag("new_chat_session_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "New Chat Session")
                }
            }
            items(sessions, key = { it.id }) { session ->
                val selected = session.id == activeSessionId
                FilterChip(
                    selected = selected,
                    onClick = { viewModel.selectChatSession(session.id) },
                    label = { Text(session.title, maxLines = 1) },
                    trailingIcon = if (sessions.size > 1) {
                        {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Delete session",
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.deleteChatSession(session.id) }
                            )
                        }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = GhostCrimsonSubtle,
                        selectedLabelColor = GhostWhite,
                        containerColor = GhostCharcoal,
                        labelColor = GhostSilver
                    )
                )
            }
        }

        // Messages list
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    GhostEmptyState(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "GHOST AI Ready",
                        message = "Ask anything in English, Urdu, or Roman Urdu — or issue commands like \"remember my car oil is 5W-30\", \"volume up\", or \"morning briefing\"."
                    )
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatBubble(
                    message = msg,
                    isSpeaking = isSpeaking,
                    onSpeak = { viewModel.voiceEngine.speak(msg.content) },
                    onInterrupt = { viewModel.interruptVoiceSpeaking() }
                )
            }

            when (val st = streamState) {
                is AiStreamState.Loading -> {
                    item { GhostLoadingBanner(message = "GHOST AI is thinking...") }
                }
                is AiStreamState.Streaming -> {
                    item {
                        ChatBubble(
                            message = ChatMessageEntity(
                                sessionId = activeSessionId,
                                role = "model",
                                content = st.partialText
                            ),
                            isSpeaking = isSpeaking,
                            onSpeak = {},
                            onInterrupt = {}
                        )
                    }
                }
                is AiStreamState.Error -> {
                    item { GhostErrorBanner(message = st.message) }
                }
                AiStreamState.Idle -> Unit
            }
        }

        // Speaker ON/OFF, Mute/Unmute & Stop Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GhostObsidian.copy(alpha = 0.92f))
                .border(1.dp, GhostSurfaceBorder.copy(alpha = 0.6f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = settings.autoSpeakReplies,
                onClick = { viewModel.toggleAutoSpeakReplies() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("chat_speaker_toggle"),
                leadingIcon = {
                    Icon(
                        imageVector = if (settings.autoSpeakReplies) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(
                        text = if (settings.autoSpeakReplies) "Speaker ON" else "Speaker OFF",
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = GhostCrimsonSubtle,
                    selectedLabelColor = GhostWhite,
                    selectedLeadingIconColor = GhostCrimsonBright,
                    containerColor = GhostCharcoal,
                    labelColor = GhostSilver,
                    iconColor = GhostSilver
                )
            )

            FilterChip(
                selected = settings.micMuted,
                onClick = { viewModel.toggleMicMute() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("chat_mute_toggle"),
                leadingIcon = {
                    Icon(
                        imageVector = if (settings.micMuted) Icons.Outlined.MicOff else Icons.Outlined.MicNone,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(
                        text = if (settings.micMuted) "Unmute" else "Mute",
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = GhostCrimsonDeep,
                    selectedLabelColor = GhostWhite,
                    selectedLeadingIconColor = GhostWhite,
                    containerColor = GhostCharcoal,
                    labelColor = GhostSilver,
                    iconColor = GhostSilver
                )
            )

            Spacer(modifier = Modifier.weight(1f))

            FilledTonalButton(
                enabled = isSpeaking || isListening || isHandsFreeActive,
                onClick = { viewModel.stopVoicePlaybackAndListening() },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("chat_stop_voice_button"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = GhostCrimson,
                    contentColor = GhostWhite,
                    disabledContainerColor = GhostCharcoal,
                    disabledContentColor = GhostDimGrey
                )
            ) {
                Icon(
                    imageVector = Icons.Outlined.StopCircle,
                    contentDescription = "Stop Voice Playback",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Stop", style = MaterialTheme.typography.labelMedium)
            }
        }

        // Input Composer Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GhostObsidian)
                .border(1.dp, GhostSurfaceBorder)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSpeaking) {
                IconButton(
                    onClick = { viewModel.interruptVoiceSpeaking() },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_interrupt_speaking_button")
                        .clip(CircleShape)
                        .background(GhostCrimsonDeep)
                ) {
                    Icon(Icons.Outlined.VolumeOff, contentDescription = "Interrupt Ghost Voice", tint = GhostWhite)
                }
                Spacer(modifier = Modifier.width(6.dp))
            }

            IconButton(
                onClick = {
                    if (isListening) {
                        viewModel.stopVoiceListening()
                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        viewModel.startVoiceListening()
                    } else {
                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isListening) GhostCrimson else GhostCharcoal)
                    .border(1.dp, if (isListening) GhostCrimsonBright else GhostSurfaceBorder, CircleShape)
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Outlined.Stop else Icons.Outlined.Mic,
                    contentDescription = "Voice Input",
                    tint = GhostWhite
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("Command or ask GHOST AI...", color = GhostSilver) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("chat_input_field"),
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = ghostTextFieldColors()
            )

            Spacer(modifier = Modifier.width(8.dp))

            val isBusySending = streamState is AiStreamState.Loading
            IconButton(
                enabled = !isBusySending,
                onClick = {
                    val toSend = inputText.trim()
                    if (toSend.isNotEmpty() && !isBusySending) {
                        inputText = ""
                        viewModel.sendUserMessage(toSend)
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("chat_send_button")
                    .clip(CircleShape)
                    .background(if (isBusySending) GhostCharcoal else GhostCrimson)
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send Message", tint = GhostWhite)
            }
        }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessageEntity,
    isSpeaking: Boolean,
    onSpeak: () -> Unit,
    onInterrupt: () -> Unit
) {
    val isUser = message.role == "user"
    val alignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
    val bubbleColor = when (message.role) {
        "user" -> GhostCrimsonDeep.copy(alpha = 0.72f)
        "system" -> GhostCharcoalElevated
        else -> GhostCharcoal
    }
    val borderColor = if (isUser) GhostCrimson.copy(alpha = 0.8f) else GhostSurfaceBorder

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
        Column(
            modifier = Modifier
                .widthIn(max = 335.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(bubbleColor)
                .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                .padding(14.dp)
        ) {
            if (!isUser) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = message.actionSummary ?: "GHOST AI",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostCrimsonBright
                    )
                    if (message.content.isNotBlank()) {
                        IconButton(
                            onClick = { if (isSpeaking) onInterrupt() else onSpeak() },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                                contentDescription = "Play voice response",
                                tint = GhostSilver,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                color = GhostWhite
            )
        }
    }
}
