package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.GhostPersonaFormatter
import com.example.automation.SettingsPanel
import com.example.overlay.CompanionOrbState
import com.example.overlay.GhostCompanionBus
import com.example.permissions.GhostPermissionCatalog
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun FloatingCompanionScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit,
    onOpenVoiceHud: () -> Unit,
    onOpenBatteryBackground: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val overlayRunning by viewModel.overlayRunning.collectAsStateWithLifecycle()
    val bgStatus by viewModel.backgroundStatus.collectAsStateWithLifecycle()
    val orbState by GhostCompanionBus.orbState.collectAsStateWithLifecycle()
    val isMicMuted by GhostCompanionBus.isMicMuted.collectAsStateWithLifecycle()
    val statusText by GhostCompanionBus.statusText.collectAsStateWithLifecycle()
    val errorText by GhostCompanionBus.errorText.collectAsStateWithLifecycle()
    val lastTranscript by GhostCompanionBus.lastTranscript.collectAsStateWithLifecycle()
    val lastReply by GhostCompanionBus.lastReply.collectAsStateWithLifecycle()
    val rmsLevel by GhostCompanionBus.rmsLevel.collectAsStateWithLifecycle()
    val savedPos by GhostCompanionBus.position.collectAsStateWithLifecycle()

    var canDrawOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        viewModel.refreshPermissions()
        if (granted) GhostCompanionBus.dispatchStartListening(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canDrawOverlay = Settings.canDrawOverlays(context)
                micGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val assistantVisualState = remember(orbState) {
        when (orbState) {
            CompanionOrbState.LISTENING -> GhostAssistantState.LISTENING
            CompanionOrbState.THINKING -> GhostAssistantState.THINKING
            CompanionOrbState.SPEAKING -> GhostAssistantState.SPEAKING
            CompanionOrbState.PAUSED,
            CompanionOrbState.ERROR -> GhostAssistantState.OFFLINE
            CompanionOrbState.IDLE -> GhostAssistantState.ONLINE
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Floating Companion",
            subtitle = "Neon Orb Bubble Over Other Apps",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (overlayRunning) "ACTIVE" else "INACTIVE",
                    active = overlayRunning,
                    activeColor = GhostSuccess,
                    inactiveColor = GhostSilver
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!canDrawOverlay) {
                GhostPermissionGateCard(
                    icon = Icons.Outlined.Layers,
                    title = "Display Over Other Apps Required",
                    explanation = "Grant 'Display over other apps' so GHOST Floating Companion can hover over Chrome, WhatsApp, or games with tap/drag controls.",
                    actionLabel = "Grant Overlay Permission",
                    testTag = "companion_grant_overlay_button",
                    onGrant = { viewModel.phoneControl.openSettingsPanel(SettingsPanel.OVERLAY) }
                )
            }

            // Live Companion Orb State Preview
            GhostCard(accentBorder = true) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(
                            label = if (isMicMuted && orbState == CompanionOrbState.IDLE) "MIC MUTED" else "STATE: ${orbState.label}",
                            active = orbState != CompanionOrbState.ERROR && !isMicMuted,
                            activeColor = if (orbState == CompanionOrbState.IDLE) GhostSuccess else GhostCrimsonBright,
                            inactiveColor = GhostWarning
                        )
                        Text(
                            text = "Pos: (${savedPos.first}, ${savedPos.second})",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostSilver
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Box(contentAlignment = Alignment.Center) {
                        GhostVoiceOrb(
                            state = assistantVisualState,
                            rms = rmsLevel,
                            size = 154.dp,
                            onClick = {
                                if (micGranted) GhostCompanionBus.dispatchStartListening(context)
                                else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            modifier = Modifier.testTag("companion_preview_orb")
                        )
                        Image(
                            painter = painterResource(id = R.drawable.ghost_official_logo),
                            contentDescription = "Floating Ghost Companion Emblem",
                            modifier = Modifier
                                .size(62.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, GhostCrimsonBright, CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(statusText, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    if (settings.userNickname.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = GhostPersonaFormatter.formatSamplePreview(settings.userNickname, settings.languageMode),
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostCrimsonBright
                        )
                    }
                    if (!errorText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        GhostErrorBanner(message = errorText!!)
                    }
                    if (lastTranscript.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Last heard: \"$lastTranscript\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostSilver
                        )
                    }
                    if (lastReply.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Last response: ${lastReply.take(180)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostOffWhite
                        )
                    }
                }
            }

            // Enable Toggle + Direct Controls
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Floating Companion Overlay", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text(
                            "Runs with a persistent foreground notification when enabled. Tap to open compact panel, drag to move, long-press to hide.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostSilver
                        )
                    }
                    Switch(
                        checked = overlayRunning,
                        onCheckedChange = { enable ->
                            if (enable && !canDrawOverlay) {
                                viewModel.phoneControl.openSettingsPanel(SettingsPanel.OVERLAY)
                            } else {
                                viewModel.toggleOverlayService(enable)
                            }
                        },
                        modifier = Modifier.testTag("companion_overlay_switch"),
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostPrimaryButton(
                        text = when (orbState) {
                            CompanionOrbState.LISTENING -> "Stop Listening"
                            CompanionOrbState.PAUSED -> "Resume Voice"
                            else -> "Hands-Free"
                        },
                        icon = when (orbState) {
                            CompanionOrbState.LISTENING -> Icons.Outlined.StopCircle
                            CompanionOrbState.PAUSED -> Icons.Outlined.PlayArrow
                            else -> Icons.Outlined.Mic
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "companion_listen_button",
                        onClick = {
                            when {
                                orbState == CompanionOrbState.LISTENING -> GhostCompanionBus.dispatchStopListening(context)
                                orbState == CompanionOrbState.PAUSED && micGranted -> GhostCompanionBus.dispatchResumeListening(context)
                                micGranted -> GhostCompanionBus.dispatchStartListening(context)
                                else -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    )
                    GhostOutlinedButton(
                        text = if (orbState == CompanionOrbState.PAUSED) "Resume" else "Pause",
                        icon = if (orbState == CompanionOrbState.PAUSED) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                        modifier = Modifier.weight(1f).testTag("companion_pause_button"),
                        onClick = {
                            if (orbState == CompanionOrbState.PAUSED) {
                                if (micGranted) GhostCompanionBus.dispatchResumeListening(context)
                                else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                GhostCompanionBus.dispatchPauseListening(context)
                            }
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = if (isMicMuted) "Unmute Mic" else "Mute Mic",
                        icon = if (isMicMuted) Icons.Outlined.MicOff else Icons.Outlined.MicNone,
                        modifier = Modifier.weight(1f).testTag("companion_mute_button"),
                        onClick = { viewModel.toggleMicMute() }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = "Reset Position",
                        icon = Icons.Outlined.CenterFocusStrong,
                        modifier = Modifier.weight(1f).testTag("companion_reset_pos_button"),
                        onClick = { viewModel.resetOverlayPosition() }
                    )
                    GhostOutlinedButton(
                        text = "Full Voice HUD",
                        icon = Icons.Outlined.GraphicEq,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenVoiceHud
                    )
                }
            }

            // Gesture & Safety Guide
            GhostCard {
                Text("Orb Interactions & Privacy", style = MaterialTheme.typography.titleMedium, color = GhostWhite, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                CompanionBullet("Tap Orb", "Expands compact dark-charcoal Companion Panel (Start/Stop Listen, Mute Mic, Open Full App, Close Companion).")
                CompanionBullet("Drag Orb", "Moves smoothly across any screen edge and persists last position automatically.")
                CompanionBullet("Long Press", "Triggers tactile vibration & enters Move & Hide mode.")
                CompanionBullet("Zero Secret Recording", "Microphone opens only when you trigger listening or active hands-free mode, showing Android's mic notification/indicator.")
            }

            // Screen-Off & Background Readiness
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Screen-Off / Background Voice", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text(
                            bgStatus.screenOffStatusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (bgStatus.screenOffListeningPermitted) GhostSuccess else GhostWarning
                        )
                    }
                    Switch(
                        checked = settings.screenOffListeningEnabled,
                        onCheckedChange = { enable ->
                            if (enable && !micGranted) {
                                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                viewModel.toggleScreenOffListening(enable)
                            }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = "Background & Battery",
                        icon = Icons.Outlined.BatteryChargingFull,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenBatteryBackground
                    )
                    GhostOutlinedButton(
                        text = "App Settings",
                        icon = Icons.Outlined.Settings,
                        modifier = Modifier.weight(1f),
                        onClick = { GhostPermissionCatalog.openAppDetailsSettings(context) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CompanionBullet(title: String, body: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(GhostCrimsonBright)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.labelMedium, color = GhostWhite)
            Text(body, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
        }
    }
}
