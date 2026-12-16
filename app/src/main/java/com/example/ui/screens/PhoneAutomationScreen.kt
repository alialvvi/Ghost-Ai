package com.example.ui.screens

import android.Manifest
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.automation.GhostAccessibilityService
import com.example.automation.SettingsPanel
import com.example.comms.GhostNotificationListenerService
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun PhoneAutomationScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val a11yConnected by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val nodes by viewModel.accessibilityNodes.collectAsStateWithLifecycle()
    val overlayRunning by viewModel.overlayRunning.collectAsStateWithLifecycle()
    val notifConnected by viewModel.notificationListenerConnected.collectAsStateWithLifecycle()
    val notifications by viewModel.activeNotifications.collectAsStateWithLifecycle()

    var tapInput by remember { mutableStateOf("") }
    var typeInput by remember { mutableStateOf("") }
    var contactQuery by remember { mutableStateOf("") }
    var commTarget by remember { mutableStateOf("") }
    var commMessage by remember { mutableStateOf("") }
    var replyTargetKey by remember { mutableStateOf<String?>(null) }
    var replyText by remember { mutableStateOf("") }

    var contactsPermGranted by remember { mutableStateOf(viewModel.comms.hasPermission(Manifest.permission.READ_CONTACTS)) }
    val contactsPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsPermGranted = granted
        viewModel.refreshPermissions()
    }
    val contacts = remember(contactQuery, contactsPermGranted) {
        if (contactsPermGranted) viewModel.comms.lookupContacts(contactQuery) else emptyList()
    }

    if (replyTargetKey != null) {
        AlertDialog(
            onDismissRequest = { replyTargetKey = null },
            containerColor = GhostCharcoal,
            title = { Text("Reply to Notification", color = GhostWhite) },
            text = {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { replyText = it },
                    placeholder = { Text("Enter reply message...", color = GhostSilver) },
                    colors = ghostTextFieldColors()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val key = replyTargetKey!!
                    GhostNotificationListenerService.instance?.replyToNotification(key, replyText)
                    replyText = ""
                    replyTargetKey = null
                }) {
                    Text("Send Reply", color = GhostCrimsonBright)
                }
            },
            dismissButton = {
                TextButton(onClick = { replyTargetKey = null }) {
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
            title = "Automation & Comms",
            subtitle = "Accessibility Engine, Overlay, Calls & Messaging",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (a11yConnected) "A11Y ON" else "A11Y OFF",
                    active = a11yConnected
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!a11yConnected) {
                GhostPermissionGateCard(
                    icon = Icons.Outlined.AccessibilityNew,
                    title = "Accessibility Service",
                    explanation = "Enable GHOST AI in Android Accessibility Settings to read screen text, show numbered element badges, and run gestures, taps, and typing.",
                    actionLabel = "Enable Accessibility Service",
                    onGrant = { viewModel.phoneControl.openSettingsPanel(SettingsPanel.ACCESSIBILITY) }
                )
            } else {
                GhostCard(accentBorder = true) {
                    Text("Accessibility Automation Engine", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Service is active. Numbered element badges, gestures, typing, and global navigation are ready.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GhostSilver
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostOutlinedButton("Back", { viewModel.executeDirectCommand("back") }, Modifier.weight(1f))
                        GhostOutlinedButton("Home", { viewModel.executeDirectCommand("home") }, Modifier.weight(1f))
                        GhostOutlinedButton("Recents", { viewModel.executeDirectCommand("recents") }, Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostOutlinedButton("Scroll Up", { viewModel.executeDirectCommand("scroll up") }, Modifier.weight(1f))
                        GhostOutlinedButton("Scroll Down", { viewModel.executeDirectCommand("scroll down") }, Modifier.weight(1f))
                        GhostOutlinedButton("Screenshot", { viewModel.executeDirectCommand("screenshot") }, Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostOutlinedButton("Swipe L", { viewModel.executeDirectCommand("swipe left") }, Modifier.weight(1f))
                        GhostOutlinedButton("Swipe R", { viewModel.executeDirectCommand("swipe right") }, Modifier.weight(1f))
                        GhostOutlinedButton("Copy Screen", {
                            GhostAccessibilityService.instance?.copyScreenSummaryToClipboard()
                        }, Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = tapInput,
                        onValueChange = { tapInput = it },
                        label = { Text("Tap by Visible Text or Badge #") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = ghostTextFieldColors(),
                        trailingIcon = {
                            TextButton(onClick = {
                                if (tapInput.isNotBlank()) viewModel.executeDirectCommand("tap $tapInput")
                            }) { Text("Tap", color = GhostCrimsonBright) }
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = typeInput,
                        onValueChange = { typeInput = it },
                        label = { Text("Type into Focused Field") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = ghostTextFieldColors(),
                        trailingIcon = {
                            TextButton(onClick = {
                                if (typeInput.isNotBlank()) viewModel.executeDirectCommand("type $typeInput")
                            }) { Text("Type", color = GhostCrimsonBright) }
                        }
                    )
                }
            }

            // Numbered Element Badges Inspector
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Numbered Screen Badges (${nodes.count { it.badgeNumber > 0 }})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    TextButton(onClick = { GhostAccessibilityService.instance?.refreshScreenNodes() }) {
                        Text("Refresh", color = GhostCrimsonBright)
                    }
                }
                if (nodes.isEmpty()) {
                    Text("No active UI nodes captured.", style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                } else {
                    nodes.filter { it.badgeNumber > 0 }.take(10).forEach { node ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(color = GhostCrimson, shape = RoundedCornerShape(6.dp)) {
                                Text(
                                    text = "#${node.badgeNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = GhostWhite,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = node.displayLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = GhostWhite,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                GhostAccessibilityService.instance?.clickByBadgeNumber(node.badgeNumber)
                            }) {
                                Text("Tap", color = GhostCrimsonBright)
                            }
                        }
                    }
                }
            }

            // Floating Assistant Overlay Control
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Floating Assistant Orb Overlay", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text(
                            "Draggable quick-voice orb over other apps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GhostSilver
                        )
                    }
                    Switch(
                        checked = overlayRunning,
                        onCheckedChange = { enable ->
                            if (enable && !Settings.canDrawOverlays(context)) {
                                viewModel.phoneControl.openSettingsPanel(SettingsPanel.OVERLAY)
                            } else {
                                viewModel.toggleOverlayService(enable)
                            }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
            }

            // Calls, Contacts, SMS & WhatsApp Workflows
            GhostCard {
                Text("Calls, Contacts, SMS & WhatsApp", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "All call & message actions require your explicit confirmation before dispatch.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = commTarget,
                    onValueChange = { commTarget = it },
                    label = { Text("Contact Name or Phone Number") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = commMessage,
                    onValueChange = { commMessage = it },
                    label = { Text("Message Text (SMS / WhatsApp)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostPrimaryButton(
                        text = "Call",
                        icon = Icons.Outlined.Call,
                        modifier = Modifier.weight(1f),
                        enabled = commTarget.isNotBlank(),
                        onClick = { viewModel.executeDirectCommand("call $commTarget") }
                    )
                    GhostOutlinedButton(
                        text = "WhatsApp",
                        icon = Icons.Outlined.Forum,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.executeDirectCommand("whatsapp $commTarget: $commMessage") }
                    )
                    GhostOutlinedButton(
                        text = "SMS",
                        icon = Icons.Outlined.Sms,
                        modifier = Modifier.weight(1f),
                        enabled = commTarget.isNotBlank(),
                        onClick = { viewModel.executeDirectCommand("sms $commTarget: $commMessage") }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = "Create Contact",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.comms.launchCreateContact(commTarget, "") }
                    )
                    GhostOutlinedButton(
                        text = "Open Dialer",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.phoneControl.launchDialer(commTarget) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                if (!contactsPermGranted) {
                    GhostOutlinedButton(
                        text = "Allow Contacts Lookup",
                        icon = Icons.Outlined.Contacts,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Contacts access is optional and requested only when you want name-to-number search. Raw phone numbers and Dialer/SMS composer always work without it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostSilver
                    )
                } else {
                    OutlinedTextField(
                        value = contactQuery,
                        onValueChange = { contactQuery = it },
                        placeholder = { Text("Search contacts by name or number...", color = GhostSilver) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                    if (contacts.isNotEmpty()) {
                        contacts.take(4).forEach { c ->
                            TextButton(onClick = { commTarget = c.phoneNumber }) {
                                Text("${c.name} (${c.phoneNumber})", color = GhostOffWhite)
                            }
                        }
                    }
                }
            }

            // Live Notifications & Replies
            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Notification Reader (${notifications.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    if (!notifConnected) {
                        TextButton(onClick = {
                            viewModel.phoneControl.openSettingsPanel(SettingsPanel.NOTIFICATION_LISTENER)
                        }) {
                            Text("Enable Access", color = GhostCrimsonBright)
                        }
                    }
                }
                if (notifications.isEmpty()) {
                    Text(
                        if (notifConnected) "No active notifications." else "Notification Listener access disabled.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GhostSilver
                    )
                } else {
                    notifications.take(6).forEach { notif ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Text(notif.title.ifBlank { notif.packageName }, style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                            Text(notif.text, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                            if (notif.canReply) {
                                TextButton(onClick = { replyTargetKey = notif.key }) {
                                    Text("Quick Reply", color = GhostCrimsonBright)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
