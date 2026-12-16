package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.preferences.LanguageMode
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GhostViewModel
import kotlin.math.sin

@Composable
fun VoiceAssistantScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val rms by viewModel.voiceRms.collectAsStateWithLifecycle()
    val transcript by viewModel.partialTranscript.collectAsStateWithLifecycle()
    val maleVoices by viewModel.availableMaleVoices.collectAsStateWithLifecycle()
    val hasVerifiedMaleVoice by viewModel.hasVerifiedMaleVoice.collectAsStateWithLifecycle()
    val activeVoice by viewModel.activeVoiceName.collectAsStateWithLifecycle()
    val handsFreeRunning by viewModel.handsFreeServiceRunning.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceError.collectAsStateWithLifecycle()

    var wakeWordDraft by remember(settings.wakeWord) { mutableStateOf(settings.wakeWord) }
    var assistantNameDraft by remember(settings.customAssistantName) { mutableStateOf(settings.customAssistantName.ifBlank { "GHOST AI" }) }
    var showMicExplanation by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceListening()
    }

    val voiceOrbState = remember(isOnline, isListening, isSpeaking, streamState) {
        when {
            isListening -> GhostAssistantState.LISTENING
            streamState is AiStreamState.Loading || streamState is AiStreamState.Streaming -> GhostAssistantState.THINKING
            isSpeaking -> GhostAssistantState.SPEAKING
            isOnline -> GhostAssistantState.ONLINE
            else -> GhostAssistantState.OFFLINE
        }
    }

    if (showMicExplanation) {
        AlertDialog(
            onDismissRequest = { showMicExplanation = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Mic, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Microphone Permission", color = GhostWhite) },
            text = {
                Text(
                    "GHOST Voice activates your microphone only when you press Talk to GHOST or enable the transparent Hands-Free foreground service.",
                    color = GhostSilver
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showMicExplanation = false
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Text("Allow Microphone", color = GhostCrimsonBright)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMicExplanation = false }) {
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
            title = "Ghost Voice",
            subtitle = "Male-Only Deep Neural Personality",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (handsFreeRunning) "SERVICE ON" else "ON-DEMAND",
                    active = handsFreeRunning,
                    activeColor = GhostCrimsonBright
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
            GhostCard(accentBorder = true) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    StatusBadge(
                        label = voiceOrbState.label.uppercase(),
                        active = voiceOrbState != GhostAssistantState.OFFLINE,
                        activeColor = if (voiceOrbState == GhostAssistantState.ONLINE) GhostSuccess else GhostCrimsonBright,
                        inactiveColor = GhostWarning
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    GhostVoiceOrb(
                        state = voiceOrbState,
                        rms = rms,
                        size = 180.dp,
                        onClick = {
                            if (isListening) viewModel.stopVoiceListening()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                viewModel.startVoiceListening()
                            } else showMicExplanation = true
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        val barCount = 30
                        val gap = 5.dp.toPx()
                        val barWidth = (size.width - gap * (barCount - 1)) / barCount
                        val level = when {
                            isListening -> rms.coerceAtLeast(0.22f)
                            isSpeaking -> 0.58f
                            else -> 0.10f
                        }
                        for (i in 0 until barCount) {
                            val wave = kotlin.math.abs(sin((i * 0.45f) + level * 6f))
                            val barH = (size.height * (0.16f + 0.84f * level * wave)).coerceIn(6f, size.height)
                            val x = i * (barWidth + gap)
                            val y = (size.height - barH) / 2f
                            drawRoundRect(
                                color = if (i % 4 == 0) GhostWhite else GhostCrimson,
                                topLeft = Offset(x, y),
                                size = Size(barWidth, barH),
                                cornerRadius = CornerRadius(6f, 6f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (transcript.isNotBlank()) {
                        Text(
                            text = "\"$transcript\"",
                            style = MaterialTheme.typography.titleMedium,
                            color = GhostWhite
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    if (voiceError != null) {
                        GhostErrorBanner(message = voiceError!!)
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    IconButton(
                        onClick = {
                            if (isListening) {
                                viewModel.stopVoiceListening()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) viewModel.startVoiceListening()
                                else showMicExplanation = true
                            }
                        },
                        modifier = Modifier
                            .size(68.dp)
                            .testTag("voice_mic_button")
                            .clip(CircleShape)
                            .background(if (isListening) GhostWhite else GhostCrimson)
                            .border(2.dp, GhostCrimsonBright, CircleShape)
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Outlined.Stop else Icons.Outlined.Mic,
                            contentDescription = "Toggle Ghost Listening",
                            tint = if (isListening) GhostPureBlack else GhostWhite,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GhostOutlinedButton(
                            text = if (settings.micMuted) "Unmute" else "Mute",
                            icon = if (settings.micMuted) Icons.Outlined.MicOff else Icons.Outlined.MicNone,
                            modifier = Modifier.weight(1f).testTag("voice_mute_button"),
                            onClick = { viewModel.toggleMicMute() }
                        )

                        GhostOutlinedButton(
                            text = "Stop",
                            icon = Icons.Outlined.VolumeOff,
                            enabled = isSpeaking,
                            modifier = Modifier.weight(1f),
                            onClick = { viewModel.interruptVoiceSpeaking() }
                        )

                        GhostOutlinedButton(
                            text = "Test",
                            icon = Icons.Outlined.RecordVoiceOver,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                viewModel.voiceEngine.speak(
                                    when (settings.languageMode) {
                                        LanguageMode.URDU -> "Assalam-o-Alaikum. Main Ghost AI hoon, aap ka personal assistant."
                                        LanguageMode.ROMAN_URDU -> "Ghost AI online hai. Batayein main aap ki kya madad kar sakta hoon."
                                        LanguageMode.ENGLISH -> "Ghost AI online. Deep male voice calibration nominal. Ready for your command."
                                    }
                                )
                            }
                        )
                    }
                }
            }

            // Language & Male Voice Profile
            GhostCard {
                Text("Male Voice Calibration", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Active profile: $activeVoice (Female voices strictly excluded)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                if (!hasVerifiedMaleVoice) {
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostCard(accentBorder = false) {
                        Text(
                            text = "Device TTS Limitation: No explicitly tagged male voice pack detected in the current Android TTS engine. Using deep male pitch calibration (0.55–0.90) with female voices filtered out.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostWarning
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        GhostOutlinedButton(
                            text = "Open Android TTS Settings",
                            icon = Icons.Outlined.RecordVoiceOver,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val intent = android.content.Intent("com.android.settings.TTS_SETTINGS")
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(intent) }
                                    .onFailure {
                                        context.startActivity(
                                            android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("Language Mode", style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanguageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.languageMode == mode,
                            onClick = { viewModel.updateSettings { it.copy(languageMode = mode) } },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = GhostCrimson,
                                selectedLabelColor = GhostWhite,
                                containerColor = GhostPureBlack,
                                labelColor = GhostSilver
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    "Deep Male Pitch: ${"%.2f".format(settings.voicePitch)} (0.55 – 0.90)",
                    style = MaterialTheme.typography.labelMedium,
                    color = GhostWhite
                )
                Slider(
                    value = settings.voicePitch,
                    onValueChange = { p -> viewModel.updateSettings { it.copy(voicePitch = p) } },
                    valueRange = 0.55f..0.90f,
                    colors = SliderDefaults.colors(thumbColor = GhostCrimson, activeTrackColor = GhostCrimson)
                )

                Text(
                    "Speaking Speed: ${"%.2f".format(settings.voiceRate)}x",
                    style = MaterialTheme.typography.labelMedium,
                    color = GhostWhite
                )
                Slider(
                    value = settings.voiceRate,
                    onValueChange = { r -> viewModel.updateSettings { it.copy(voiceRate = r) } },
                    valueRange = 0.70f..1.30f,
                    colors = SliderDefaults.colors(thumbColor = GhostCrimson, activeTrackColor = GhostCrimson)
                )

                if (maleVoices.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Device Male Voices", style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                    Spacer(modifier = Modifier.height(6.dp))
                    maleVoices.take(5).forEach { opt ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.preferredMaleVoiceName == opt.name,
                                onClick = { viewModel.updateSettings { it.copy(preferredMaleVoiceName = opt.name) } },
                                colors = RadioButtonDefaults.colors(selectedColor = GhostCrimson)
                            )
                            Text(opt.label, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
                        }
                    }
                }
            }

            // Transparent Hands-Free Foreground Service & Wake Word
            GhostCard {
                Text("Hands-Free & Wake Word Service", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Always-on readiness displays a persistent Android foreground notification with quick Listen and Stop controls.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = assistantNameDraft,
                    onValueChange = { assistantNameDraft = it },
                    label = { Text("Custom Assistant Name") },
                    modifier = Modifier.fillMaxWidth().testTag("voice_assistant_name_input"),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        TextButton(onClick = {
                            viewModel.updateSettings { it.copy(customAssistantName = assistantNameDraft.trim()) }
                        }) {
                            Text("Save", color = GhostCrimsonBright)
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = wakeWordDraft,
                    onValueChange = { wakeWordDraft = it },
                    label = { Text("Wake Word Phrase") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        TextButton(onClick = {
                            viewModel.updateSettings { it.copy(wakeWord = wakeWordDraft) }
                        }) {
                            Text("Save", color = GhostCrimsonBright)
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Foreground Voice Service", style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                    Switch(
                        checked = handsFreeRunning,
                        onCheckedChange = { enable ->
                            if (enable && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                showMicExplanation = true
                            } else {
                                viewModel.toggleHandsFreeService(enable)
                            }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-Speak AI Replies", style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                    Switch(
                        checked = settings.autoSpeakReplies,
                        onCheckedChange = { enabled ->
                            viewModel.updateSettings { it.copy(autoSpeakReplies = enabled) }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
            }
        }
    }
}
