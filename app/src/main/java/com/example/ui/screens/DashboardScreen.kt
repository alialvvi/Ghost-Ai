package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.GhostPersonaFormatter
import com.example.ui.components.*
import com.example.ui.navigation.GhostRoute
import com.example.ui.theme.*
import com.example.viewmodel.AiStreamState
import com.example.viewmodel.GeminiConnectionBadgeState
import com.example.viewmodel.GhostViewModel
import com.example.voice.VoiceLoopState
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class QuickActionItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val route: String,
    val liveBadge: String? = null
)

@Composable
fun DashboardScreen(
    viewModel: GhostViewModel,
    onNavigate: (String) -> Unit,
    globalConfig: com.example.admin.GlobalAppConfig = com.example.admin.GlobalAppConfig()
) {
    val context = LocalContext.current
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isHandsFreePaused by viewModel.isHandsFreePaused.collectAsStateWithLifecycle()
    val voiceLoopState by viewModel.voiceLoopState.collectAsStateWithLifecycle()
    val voiceRms by viewModel.voiceRms.collectAsStateWithLifecycle()
    val audioSpectrum by viewModel.audioSpectrum.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceError.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val accessibilityOn by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val visionActive by viewModel.screenCaptureActive.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val chatSessions by viewModel.chatSessions.collectAsStateWithLifecycle()
    val automationLogs by viewModel.automationLogs.collectAsStateWithLifecycle()
    val activeNotifications by viewModel.activeNotifications.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val isHandsFreeActive by viewModel.isHandsFreeActive.collectAsStateWithLifecycle()
    val ttsReady by viewModel.ttsReady.collectAsStateWithLifecycle()
    val liveServices by viewModel.liveServiceStatus.collectAsStateWithLifecycle()

    var homePrompt by remember { mutableStateOf("") }
    var showMicPermissionRationale by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startHandsFreeListening()
    }

    val assistantState = remember(isOnline, isListening, isSpeaking, streamState) {
        when {
            isListening -> GhostAssistantState.LISTENING
            streamState is AiStreamState.Loading || streamState is AiStreamState.Streaming -> GhostAssistantState.THINKING
            isSpeaking -> GhostAssistantState.SPEAKING
            isOnline -> GhostAssistantState.ONLINE
            else -> GhostAssistantState.OFFLINE
        }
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

    val firstName = remember {
        Firebase.auth.currentUser?.displayName
            ?.trim()
            ?.substringBefore(' ')
            ?.takeIf { it.isNotBlank() }
            ?: "Operator"
    }

    val greeting = remember(settings.userNickname, firstName, settings.languageMode) {
        GhostPersonaFormatter.formatDashboardGreeting(
            customName = settings.userNickname,
            fallbackName = firstName,
            languageMode = settings.languageMode
        )
    }

    val quickActions = listOf(
        QuickActionItem("AI Chat", "Gemini Brain", Icons.AutoMirrored.Outlined.Chat, GhostRoute.CHAT),
        QuickActionItem("Live Vision", "Screen AI", Icons.Outlined.Visibility, GhostRoute.LIVE_VISION, if (visionActive) "LIVE" else null),
        QuickActionItem("Phone Control", "System HUD", Icons.Outlined.Tune, GhostRoute.COMMANDS),
        QuickActionItem("Automation", "A11y & Comms", Icons.Outlined.TouchApp, GhostRoute.AUTOMATION, if (accessibilityOn) "ON" else null),
        QuickActionItem("Camera", "OCR & QR", Icons.Outlined.PhotoCamera, GhostRoute.CAMERA),
        QuickActionItem("Memory", "${memories.size} Facts", Icons.Outlined.Psychology, GhostRoute.MEMORY)
    )

    val contextualSuggestions = remember(tasks.size, reminders.size, accessibilityOn) {
        buildList {
            add("Floating Companion" to { onNavigate(GhostRoute.COMPANION) })
            add("Morning briefing" to { viewModel.executeDirectCommand("morning briefing") })
            add("Check ${tasks.count { !it.completed }} tasks" to { onNavigate(GhostRoute.NOTES_TASKS) })
            add("Upcoming reminders (${reminders.count { it.enabled }})" to { onNavigate(GhostRoute.REMINDERS) })
            if (accessibilityOn) {
                add("Read current screen" to { viewModel.executeDirectCommand("read screen") })
            } else {
                add("Permission Center" to { onNavigate(GhostRoute.PERMISSIONS) })
            }
            add("Open Coding Studio" to { onNavigate(GhostRoute.WORKSPACES) })
        }
    }

    if (showMicPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showMicPermissionRationale = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Mic, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Enable Voice Microphone", color = GhostWhite) },
            text = {
                Text(
                    "GHOST AI uses your microphone only while listening to your voice command.",
                    color = GhostSilver
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showMicPermissionRationale = false
                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text("Allow Microphone", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showMicPermissionRationale = false }) {
                    Text("Not Now", color = GhostSilver)
                }
            }
        )
    }

    val timeFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
    ) {
        GhostBackgroundVisualizer(
            state = bgState,
            audioLevel = voiceRms,
            audioSpectrum = audioSpectrum,
            readabilityScrimAlpha = 0.40f,
            centerVerticalBias = 0.28f,
            visualizerTestTag = "dashboard_background_visualizer"
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1 & 2. Header: GHOST AI logo + name, Notifications & Profile controls
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Image(
                            painter = painterResource(id = R.drawable.ghost_official_logo),
                            contentDescription = "GHOST AI Logo",
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, if (isOnline) GhostCrimson else GhostSurfaceBorder, RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            val resolvedTitle = if (globalConfig.allowUserAssistantRename && settings.customAssistantName.isNotBlank()) {
                                settings.customAssistantName
                            } else {
                                globalConfig.assistantName.ifBlank { "GHOST AI" }
                            }
                            Text(
                                text = resolvedTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                color = GhostWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${settings.aiModel.uppercase()} • ${settings.languageMode.label.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = GhostSilver,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val unread = activeNotifications.size + automationLogs.count { it.status != "SUCCESS" }
                        BadgedBox(
                            badge = {
                                if (unread > 0) {
                                    Badge(containerColor = GhostCrimson, contentColor = GhostWhite) {
                                        Text(unread.coerceAtMost(99).toString())
                                    }
                                }
                            }
                        ) {
                            IconButton(
                                onClick = { onNavigate(GhostRoute.NOTIFICATIONS) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_notifications_button")
                                    .clip(CircleShape)
                                    .background(GhostCharcoal)
                                    .border(1.dp, GhostSurfaceBorder, CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Notifications,
                                    contentDescription = "Notifications and Activity History",
                                    tint = GhostWhite
                                )
                            }
                        }

                        IconButton(
                            onClick = { onNavigate(GhostRoute.PROFILE) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("home_profile_button")
                                .clip(CircleShape)
                                .background(GhostCharcoal)
                                .border(1.dp, GhostCrimson.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AccountCircle,
                                contentDescription = "Profile and System Settings",
                                tint = GhostWhite
                            )
                        }
                    }
                }
            }

            // 10. Greeting & Contextual Suggestions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.headlineLarge,
                        color = GhostWhite
                    )
                    Text(
                        text = globalConfig.greetingBanner.ifBlank { "All neural, voice, vision, and phone automation subsystems standing by." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = GhostSilver
                    )
                    // Truthful per-service runtime status (never hardcodes a generic ONLINE MODE claim)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("dashboard_service_status_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge(
                            label = "Gemini: ${liveServices.geminiStatus.label}",
                            active = liveServices.geminiStatus == GeminiConnectionBadgeState.CONNECTED,
                            activeColor = GhostSuccess,
                            inactiveColor = if (liveServices.geminiStatus == GeminiConnectionBadgeState.ERROR) GhostCrimsonBright else GhostWarning
                        )
                        StatusBadge(
                            label = if (liveServices.webSearchAvailable) "Web Search: Available" else "Web Search: Unavailable",
                            active = liveServices.webSearchAvailable,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostSilver
                        )
                        StatusBadge(
                            label = if (liveServices.youtubeSearchAvailable) "YouTube: Available" else "YouTube: Unavailable",
                            active = liveServices.youtubeSearchAvailable,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostSilver
                        )
                        StatusBadge(
                            label = if (liveServices.visionOcrAvailable) "Vision OCR: Available" else "Vision OCR: Unavailable",
                            active = liveServices.visionOcrAvailable,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostSilver
                        )
                        StatusBadge(
                            label = if (liveServices.cloudSyncConnected) "Cloud Sync: Connected" else "Cloud Sync: Disconnected",
                            active = liveServices.cloudSyncConnected,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostSilver
                        )
                    }
                    Text(
                        text = liveServices.geminiDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (liveServices.geminiStatus) {
                            GeminiConnectionBadgeState.CONNECTED -> GhostSuccess
                            GeminiConnectionBadgeState.ERROR -> GhostCrimsonBright
                            GeminiConnectionBadgeState.DISCONNECTED -> GhostWarning
                        }
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        contextualSuggestions.forEach { (label, action) ->
                            AssistChip(
                                onClick = action,
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Bolt,
                                        contentDescription = null,
                                        tint = GhostCrimsonBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = GhostCharcoal,
                                    labelColor = GhostWhite
                                ),
                                border = AssistChipDefaults.assistChipBorder(
                                    enabled = true,
                                    borderColor = GhostSurfaceBorder
                                )
                            )
                        }
                    }
                }
            }

            // 3, 4 & 5. Centerpiece Animated AI Voice Orb + Status + Talk to GHOST Button
            item {
                GhostCard(
                    accentBorder = true,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedContent(targetState = assistantState, label = "assistantStatusAnim") { st ->
                            StatusBadge(
                                label = st.label.uppercase(),
                                active = st != GhostAssistantState.OFFLINE,
                                activeColor = when (st) {
                                    GhostAssistantState.ONLINE -> GhostSuccess
                                    GhostAssistantState.LISTENING,
                                    GhostAssistantState.THINKING,
                                    GhostAssistantState.SPEAKING -> GhostCrimsonBright
                                    GhostAssistantState.OFFLINE -> GhostWarning
                                },
                                inactiveColor = GhostWarning
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        GhostVoiceOrb(
                            state = assistantState,
                            rms = voiceRms,
                            size = 192.dp,
                            onClick = { onNavigate(GhostRoute.VOICE) },
                            modifier = Modifier.testTag("dashboard_orb_button")
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        val hasMicPermission = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        val speakerStatusText = when {
                            voiceError != null && !ttsReady -> "Error"
                            isSpeaking -> "Speaking"
                            !settings.autoSpeakReplies -> "Off"
                            ttsReady -> "Ready"
                            else -> "Initializing"
                        }
                        val handsFreeLabel = when {
                            isHandsFreePaused -> "Paused"
                            isHandsFreeActive -> "Active"
                            voiceLoopState == VoiceLoopState.STOPPED -> "Stopped"
                            else -> "Idle"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("dashboard_voice_telemetry_row"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusBadge(
                                label = "Mic: ${if (hasMicPermission) "Granted" else "Required"}",
                                active = hasMicPermission,
                                activeColor = GhostSuccess,
                                inactiveColor = GhostWarning
                            )
                            StatusBadge(
                                label = "Hands-Free: $handsFreeLabel",
                                active = isHandsFreeActive && !isHandsFreePaused,
                                activeColor = GhostCrimsonBright,
                                inactiveColor = GhostSilver
                            )
                            StatusBadge(
                                label = "TTS: $speakerStatusText",
                                active = settings.autoSpeakReplies && ttsReady && voiceError == null,
                                activeColor = GhostSuccess,
                                inactiveColor = if (voiceError != null) GhostCrimsonBright else GhostWarning
                            )
                            StatusBadge(
                                label = "State: ${voiceLoopState.label}",
                                active = voiceLoopState == VoiceLoopState.LISTENING || voiceLoopState == VoiceLoopState.SPEAKING,
                                activeColor = GhostCrimsonBright,
                                inactiveColor = GhostSilver
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GhostPrimaryButton(
                                text = when {
                                    isListening -> "Pause"
                                    isSpeaking -> "Stop Voice"
                                    else -> "Start Hands-Free"
                                },
                                icon = when {
                                    isListening -> Icons.Outlined.Pause
                                    isSpeaking -> Icons.Outlined.VolumeOff
                                    else -> Icons.Outlined.Mic
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "talk_to_ghost_button",
                                onClick = {
                                    when {
                                        isListening -> viewModel.pauseHandsFreeListening()
                                        isSpeaking -> viewModel.interruptVoiceSpeaking()
                                        else -> {
                                            if (hasMicPermission) viewModel.startHandsFreeListening()
                                            else showMicPermissionRationale = true
                                        }
                                    }
                                }
                            )

                            if (isHandsFreeActive || isSpeaking || isListening) {
                                GhostOutlinedButton(
                                    text = "Stop",
                                    icon = Icons.Outlined.StopCircle,
                                    modifier = Modifier.testTag("dashboard_stop_voice_button"),
                                    onClick = { viewModel.stopVoicePlaybackAndListening() }
                                )
                            }

                            IconButton(
                                onClick = { onNavigate(GhostRoute.VOICE) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(GhostPureBlack)
                                    .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(14.dp))
                            ) {
                                Icon(
                                    Icons.Outlined.GraphicEq,
                                    contentDescription = "Open Ghost Voice HUD",
                                    tint = GhostCrimsonBright
                                )
                            }
                        }
                    }
                }
            }

            // 6. AI Text Input Field
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = homePrompt,
                        onValueChange = { homePrompt = it },
                        placeholder = { Text("Ask GHOST AI or type a device command...", color = GhostSilver) },
                        leadingIcon = {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = GhostCrimsonBright)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_ai_input"),
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    IconButton(
                        onClick = {
                            val prompt = homePrompt.trim()
                            if (prompt.isNotEmpty()) {
                                homePrompt = ""
                                viewModel.sendUserMessage(prompt)
                                onNavigate(GhostRoute.CHAT)
                            }
                        },
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("home_ai_send")
                            .clip(RoundedCornerShape(16.dp))
                            .background(GhostCrimson)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Send to GHOST AI",
                            tint = GhostWhite
                        )
                    }
                }
            }

            // 7. Quick Actions Grid (6 required cards)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Actions", style = MaterialTheme.typography.titleLarge, color = GhostWhite)
                    quickActions.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { tile ->
                                QuickActionCard(
                                    item = tile,
                                    onClick = { onNavigate(tile.route) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 8. Recent Conversations
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recent Conversations", style = MaterialTheme.typography.titleLarge, color = GhostWhite)
                        TextButton(onClick = { onNavigate(GhostRoute.CHAT) }) {
                            Text("Open Chat", color = GhostCrimsonBright)
                        }
                    }

                    if (chatSessions.isEmpty()) {
                        GhostEmptyState(
                            icon = Icons.AutoMirrored.Outlined.Chat,
                            title = "No Conversations Yet",
                            message = "Start a neural chat or voice session above to build context-aware history.",
                            actionLabel = "New Chat",
                            onAction = { onNavigate(GhostRoute.CHAT) }
                        )
                    } else {
                        chatSessions.take(3).forEach { session ->
                            GhostCard(
                                onClick = {
                                    viewModel.selectChatSession(session.id)
                                    onNavigate(GhostRoute.CHAT)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(
                                            Icons.Outlined.Forum,
                                            contentDescription = null,
                                            tint = GhostCrimsonBright,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                session.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = GhostWhite,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                session.lastMessagePreview.ifBlank { "Ready for input (${session.modelName})" },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = GhostSilver,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        timeFormat.format(Date(session.updatedAt)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = GhostDimGrey
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 9. Recent Automation Activity
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recent Automation Activity", style = MaterialTheme.typography.titleLarge, color = GhostWhite)
                        TextButton(onClick = { onNavigate(GhostRoute.NOTIFICATIONS) }) {
                            Text("View All", color = GhostCrimsonBright)
                        }
                    }

                    if (automationLogs.isEmpty()) {
                        GhostEmptyState(
                            icon = Icons.Outlined.History,
                            title = "No Automation Activity",
                            message = "Device commands, Accessibility gestures, and Macro runs appear here."
                        )
                    } else {
                        GhostCard {
                            automationLogs.take(4).forEachIndexed { idx, log ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusBadge(
                                        label = log.status,
                                        active = log.status == "SUCCESS",
                                        activeColor = GhostSuccess,
                                        inactiveColor = GhostWarning
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = log.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = GhostOffWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (idx < minOf(3, automationLogs.lastIndex)) {
                                    HorizontalDivider(color = GhostSurfaceBorder.copy(alpha = 0.5f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionCard(
    item: QuickActionItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    GhostCard(
        onClick = onClick,
        modifier = modifier.testTag("tile_${item.route}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GhostCrimsonSubtle)
                    .border(1.dp, GhostCrimson.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = GhostCrimsonBright,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (item.liveBadge != null) {
                Text(
                    text = item.liveBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = GhostCrimsonBright,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = GhostWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = item.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = GhostSilver,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
