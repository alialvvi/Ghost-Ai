package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.GhostPersonaFormatter
import com.example.data.preferences.LanguageMode
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GhostViewModel
import com.example.voice.GEMINI_MALE_VOICES
import com.example.voice.TtsBackendMode
import com.example.voice.VoiceLoopState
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
    val voiceLoopState by viewModel.voiceLoopState.collectAsStateWithLifecycle()
    val isHandsFreeActive by viewModel.isHandsFreeActive.collectAsStateWithLifecycle()
    val isHandsFreePaused by viewModel.isHandsFreePaused.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val rms by viewModel.voiceRms.collectAsStateWithLifecycle()
    val audioSpectrum by viewModel.audioSpectrum.collectAsStateWithLifecycle()
    val transcript by viewModel.partialTranscript.collectAsStateWithLifecycle()
    val maleVoices by viewModel.availableMaleVoices.collectAsStateWithLifecycle()
    val hasVerifiedMaleVoice by viewModel.hasVerifiedMaleVoice.collectAsStateWithLifecycle()
    val activeVoice by viewModel.activeVoiceName.collectAsStateWithLifecycle()
    val ttsBackendMode by viewModel.ttsBackendMode.collectAsStateWithLifecycle()
    val ttsStatusDetail by viewModel.ttsStatusDetail.collectAsStateWithLifecycle()
    val handsFreeRunning by viewModel.handsFreeServiceRunning.collectAsStateWithLifecycle()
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

    var wakeWordDraft by remember(settings.wakeWord) { mutableStateOf(settings.wakeWord) }
    var assistantNameDraft by remember(settings.customAssistantName) { mutableStateOf(settings.customAssistantName.ifBlank { "GHOST AI" }) }
    var showMicExplanation by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startHandsFreeListening()
    }

    val voiceOrbState = remember(isOnline, voiceLoopState, streamState) {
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

    val stateChipLabel = remember(voiceLoopState, isHandsFreeActive, isHandsFreePaused) {
        when {
            voiceLoopState == VoiceLoopState.LISTENING -> if (isHandsFreeActive) "HANDS-FREE LISTENING" else "LISTENING"
            voiceLoopState == VoiceLoopState.PAUSED || isHandsFreePaused -> "PAUSED"
            voiceLoopState == VoiceLoopState.THINKING -> "THINKING"
            voiceLoopState == VoiceLoopState.SPEAKING -> "SPEAKING"
            voiceLoopState == VoiceLoopState.STOPPED -> "STOPPED"
            voiceLoopState == VoiceLoopState.ERROR -> "VOICE ERROR"
            else -> if (isHandsFreeActive) "HANDS-FREE READY" else "IDLE"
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
                    "GHOST Voice activates your microphone only when you start listening or run the transparent Hands-Free foreground service (never in silent stealth mode).",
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
    ) {
        GhostBackgroundVisualizer(
            state = bgState,
            audioLevel = rms,
            audioSpectrum = audioSpectrum,
            readabilityScrimAlpha = 0.24f,
            centerVerticalBias = 0.34f,
            visualizerTestTag = "voice_background_visualizer"
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .navigationBarsPadding()
        ) {
        GhostTopBar(
            title = "Ghost Voice",
            subtitle = "Hands-Free Loop & Natural Male Voice",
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(GhostPureBlack.copy(alpha = 0.48f))
                    .border(1.dp, GhostCrimson.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                    StatusBadge(
                        label = stateChipLabel,
                        active = voiceLoopState != VoiceLoopState.ERROR && voiceLoopState != VoiceLoopState.PAUSED && isOnline,
                        activeColor = when (voiceLoopState) {
                            VoiceLoopState.LISTENING, VoiceLoopState.SPEAKING, VoiceLoopState.THINKING -> GhostCrimsonBright
                            else -> GhostSuccess
                        },
                        inactiveColor = if (voiceLoopState == VoiceLoopState.PAUSED) GhostWarning else GhostCrimsonBright
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    GhostVoiceOrb(
                        state = voiceOrbState,
                        rms = rms,
                        size = 176.dp,
                        onClick = {
                            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            when {
                                !hasMic -> showMicExplanation = true
                                isHandsFreePaused || !isHandsFreeActive -> viewModel.startHandsFreeListening()
                                else -> viewModel.pauseHandsFreeListening()
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        val barCount = 30
                        val gap = 5.dp.toPx()
                        val barWidth = (size.width - gap * (barCount - 1)) / barCount
                        val level = when {
                            isListening -> rms.coerceAtLeast(0.24f)
                            isSpeaking -> rms.coerceAtLeast(0.55f)
                            voiceLoopState == VoiceLoopState.THINKING -> 0.35f
                            isHandsFreePaused -> 0.06f
                            else -> 0.12f
                        }
                        for (i in 0 until barCount) {
                            val wave = kotlin.math.abs(sin((i * 0.45f) + level * 6f))
                            val barH = (size.height * (0.14f + 0.86f * level * wave)).coerceIn(6f, size.height)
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

                    if (transcript.isBlank() && settings.userNickname.isNotBlank() && isListening) {
                        Text(
                            text = GhostPersonaFormatter.formatListeningAcknowledgement(
                                customName = settings.userNickname,
                                languageMode = settings.languageMode
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = GhostOffWhite
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    if (voiceError != null) {
                        GhostErrorBanner(message = voiceError!!)
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // Primary Continuous Hands-Free Action Button (Start or Pause — never Resume)
                    IconButton(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                showMicExplanation = true
                            } else if (isHandsFreeActive && !isHandsFreePaused) {
                                viewModel.pauseHandsFreeListening()
                            } else {
                                viewModel.startHandsFreeListening()
                            }
                        },
                        modifier = Modifier
                            .size(68.dp)
                            .testTag("voice_mic_button")
                            .clip(CircleShape)
                            .background(
                                when {
                                    isListening -> GhostWhite
                                    isHandsFreePaused -> GhostWarning
                                    else -> GhostCrimson
                                }
                            )
                            .border(2.dp, GhostCrimsonBright, CircleShape)
                    ) {
                        Icon(
                            imageVector = when {
                                isHandsFreeActive && !isHandsFreePaused -> Icons.Outlined.Pause
                                else -> Icons.Outlined.Mic
                            },
                            contentDescription = "Start or Pause Hands-Free Voice",
                            tint = if (isListening || isHandsFreePaused) GhostPureBlack else GhostWhite,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            isHandsFreePaused -> "Paused • Tap Start to listen continuously"
                            isHandsFreeActive -> "Hands-free active • Auto-detects speech and restarts after replies"
                            else -> "Tap Start once for continuous hands-free conversation"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostSilver
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GhostOutlinedButton(
                            text = if (!isHandsFreeActive || isHandsFreePaused) "Start" else "Pause",
                            icon = if (!isHandsFreeActive || isHandsFreePaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                            modifier = Modifier.weight(1f).testTag("voice_start_pause_button"),
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!granted) {
                                    showMicExplanation = true
                                } else if (!isHandsFreeActive || isHandsFreePaused) {
                                    viewModel.startHandsFreeListening()
                                } else {
                                    viewModel.pauseHandsFreeListening()
                                }
                            }
                        )

                        GhostOutlinedButton(
                            text = if (settings.micMuted) "Unmute" else "Mute",
                            icon = if (settings.micMuted) Icons.Outlined.MicOff else Icons.Outlined.MicNone,
                            modifier = Modifier.weight(1f).testTag("voice_mute_button"),
                            onClick = { viewModel.toggleMicMute() }
                        )

                        GhostOutlinedButton(
                            text = "Stop",
                            icon = Icons.Outlined.StopCircle,
                            enabled = isHandsFreeActive || isSpeaking || isListening,
                            modifier = Modifier.weight(1f).testTag("voice_stop_button"),
                            onClick = { viewModel.stopVoicePlaybackAndListening() }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    GhostOutlinedButton(
                        text = if (settings.autoSpeakReplies) "Speaker Replies: ON" else "Speaker Replies: OFF",
                        icon = if (settings.autoSpeakReplies) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                        modifier = Modifier.fillMaxWidth().testTag("voice_speaker_toggle"),
                        onClick = { viewModel.toggleAutoSpeakReplies() }
                    )
            }

            // Natural Male Voice Selection & Honest TTS Disclosure
            GhostCard(accentBorder = ttsBackendMode == TtsBackendMode.GEMINI_NEURAL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Natural Male Voice Engine", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    StatusBadge(
                        label = if (ttsBackendMode.isNeural) "NEURAL" else "FALLBACK",
                        active = ttsBackendMode.isNeural,
                        activeColor = GhostSuccess,
                        inactiveColor = GhostWarning
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Active Voice: $activeVoice (Female voices excluded)",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostOffWhite
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = ttsStatusDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ttsBackendMode.isNeural) GhostSuccess else GhostWarning
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Gemini Neural Male TTS", style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                        Text(
                            "Expressive natural voice (English, Urdu & Roman Urdu). Falls back to prosody-paced Android TTS offline.",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostSilver
                        )
                    }
                    Switch(
                        checked = settings.neuralVoiceEnabled,
                        onCheckedChange = { en -> viewModel.updateSettings { it.copy(neuralVoiceEnabled = en) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }

                if (settings.neuralVoiceEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Neural Male Voice Profile", style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                    Spacer(modifier = Modifier.height(4.dp))
                    GEMINI_MALE_VOICES.forEach { spec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateSettings { it.copy(geminiSpeechVoiceName = spec.id) } }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.geminiSpeechVoiceName == spec.id,
                                onClick = { viewModel.updateSettings { it.copy(geminiSpeechVoiceName = spec.id) } },
                                colors = RadioButtonDefaults.colors(selectedColor = GhostCrimsonBright)
                            )
                            Column {
                                Text(spec.label, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
                                Text(spec.description, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text("Language & Prosody Test", style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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

                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = "Test Active Voice",
                        icon = Icons.Outlined.RecordVoiceOver,
                        modifier = Modifier.weight(1f).testTag("voice_test_button"),
                        onClick = {
                            viewModel.voiceEngine.speak(
                                GhostPersonaFormatter.formatVoiceTestSample(
                                    customName = settings.userNickname,
                                    languageMode = settings.languageMode
                                )
                            )
                        }
                    )
                    GhostOutlinedButton(
                        text = "Silence",
                        icon = Icons.Outlined.VolumeOff,
                        enabled = isSpeaking,
                        modifier = Modifier.weight(0.6f),
                        onClick = { viewModel.interruptVoiceSpeaking() }
                    )
                }

                if (!hasVerifiedMaleVoice) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Offline TTS Note: Your device TTS engine does not expose a tagged male pack; GHOST applies deep male pitch calibration and clause pauses offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostWarning
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    "Deep Male Pitch (Offline Fallback): ${"%.2f".format(settings.voicePitch)} (0.55 – 0.90)",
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
                    Text("Device Male Voices (Offline Engine)", style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                    Spacer(modifier = Modifier.height(4.dp))
                    maleVoices.take(4).forEach { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateSettings { it.copy(preferredMaleVoiceName = opt.name) } }
                                .padding(vertical = 2.dp),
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
                    "Runs continuously with an explicit Android foreground notification (Pause & Stop) while active.",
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
                    modifier = Modifier.fillMaxWidth().testTag("voice_wake_word_input"),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        TextButton(onClick = {
                            viewModel.updateSettings { it.copy(wakeWord = wakeWordDraft.ifBlank { "Hey Ghost" }.trim()) }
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
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Require Wake Word in Hands-Free", style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                        Text(
                            if (settings.wakeWordRequiredInHandsFree) "Only commands starting with \"${settings.wakeWord}\" trigger actions" else "All spoken phrases in hands-free mode respond automatically",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostSilver
                        )
                    }
                    Switch(
                        checked = settings.wakeWordRequiredInHandsFree,
                        onCheckedChange = { req ->
                            viewModel.updateSettings { it.copy(wakeWordRequiredInHandsFree = req) }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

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
                            viewModel.setAutoSpeakReplies(enabled)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
            }
        }
        }
    }
}
