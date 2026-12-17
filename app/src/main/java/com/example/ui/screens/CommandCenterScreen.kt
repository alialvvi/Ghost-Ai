package com.example.ui.screens

import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.automation.SettingsPanel
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun CommandCenterScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val torchEnabled by viewModel.torchEnabled.collectAsStateWithLifecycle()
    val logs by viewModel.automationLogs.collectAsStateWithLifecycle()
    val commandFeedback by viewModel.commandFeedback.collectAsStateWithLifecycle()

    var commandInput by remember { mutableStateOf("") }
    var brightnessSlider by remember { mutableFloatStateOf(70f) }
    var appSearch by remember { mutableStateOf("") }
    val installedApps = remember { viewModel.phoneControl.getLaunchableApps() }
    val filteredApps = remember(appSearch, installedApps) {
        if (appSearch.isBlank()) installedApps.take(12)
        else installedApps.filter { it.label.contains(appSearch, true) }.take(12)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Phone Control",
            subtitle = "Native Device Controls & Settings Router",
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            commandFeedback?.let { feedback ->
                if (feedback.isSuccess) {
                    GhostSuccessBanner(message = feedback.message)
                } else {
                    GhostErrorBanner(message = feedback.message)
                }
            }

            // Natural language command bar
            GhostCard(accentBorder = true) {
                Text("Natural Language Command", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    placeholder = { Text("e.g. 'volume up', 'flashlight on', 'open wifi settings'", color = GhostSilver) },
                    modifier = Modifier.fillMaxWidth().testTag("command_center_input"),
                    singleLine = true,
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(10.dp))
                GhostPrimaryButton(
                    text = "Execute Command",
                    icon = Icons.Outlined.PlayArrow,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "execute_command_button",
                    onClick = {
                        if (commandInput.isNotBlank()) {
                            viewModel.executeDirectCommand(commandInput)
                            commandInput = ""
                        }
                    }
                )
            }

            // Volume & Display
            GhostCard {
                Text("Audio & Display Controls", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("Vol +", { viewModel.executeDirectCommand("volume up") }, Modifier.weight(1f), Icons.Outlined.VolumeUp)
                    GhostOutlinedButton("Vol -", { viewModel.executeDirectCommand("volume down") }, Modifier.weight(1f), Icons.Outlined.VolumeDown)
                    GhostOutlinedButton("Mute", { viewModel.executeDirectCommand("mute") }, Modifier.weight(1f), Icons.Outlined.VolumeOff)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("Unmute", { viewModel.executeDirectCommand("unmute") }, Modifier.weight(1f))
                    GhostOutlinedButton(
                        if (torchEnabled) "Torch OFF" else "Torch ON",
                        { viewModel.executeDirectCommand(if (torchEnabled) "flashlight off" else "flashlight on") },
                        Modifier.weight(1f),
                        Icons.Outlined.FlashlightOn
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Brightness: ${brightnessSlider.toInt()}%", style = MaterialTheme.typography.labelMedium, color = GhostSilver)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = brightnessSlider,
                        onValueChange = { brightnessSlider = it },
                        valueRange = 5f..100f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = GhostCrimson, activeTrackColor = GhostCrimson)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.executeDirectCommand("brightness ${brightnessSlider.toInt()}") },
                        colors = ButtonDefaults.buttonColors(containerColor = GhostCrimson, contentColor = GhostWhite)
                    ) {
                        Text("Apply")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("DND ON", { viewModel.executeDirectCommand("dnd on") }, Modifier.weight(1f))
                    GhostOutlinedButton("DND OFF", { viewModel.executeDirectCommand("dnd off") }, Modifier.weight(1f))
                    GhostOutlinedButton("Wake", { viewModel.executeDirectCommand("wake screen") }, Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("Rotate ON", { viewModel.executeDirectCommand("auto rotation on") }, Modifier.weight(1f))
                    GhostOutlinedButton("Rotate OFF", { viewModel.executeDirectCommand("auto rotation off") }, Modifier.weight(1f))
                    GhostOutlinedButton("Vibrate", {
                        viewModel.executePhoneControlAction {
                            viewModel.phoneControl.setRingerMode(AudioManager.RINGER_MODE_VIBRATE)
                        }
                    }, Modifier.weight(1f))
                }
            }

            // Quick Launchers & System Panels
            GhostCard {
                Text("System Actions & Settings Panels", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Restricted Android toggles open the official Settings panel transparently without claiming silent execution.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("Dialer", { viewModel.executeDirectCommand("dial") }, Modifier.weight(1f), Icons.Outlined.Call)
                    GhostOutlinedButton("Camera", { viewModel.executeDirectCommand("open camera") }, Modifier.weight(1f), Icons.Outlined.PhotoCamera)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton("Notif Shade", { viewModel.executeDirectCommand("notification shade") }, Modifier.weight(1f))
                    GhostOutlinedButton("Quick Settings", { viewModel.executeDirectCommand("quick settings") }, Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(
                        listOf(
                            SettingsPanel.MAIN_SETTINGS,
                            SettingsPanel.WIFI,
                            SettingsPanel.BLUETOOTH,
                            SettingsPanel.HOTSPOT,
                            SettingsPanel.AIRPLANE_MODE,
                            SettingsPanel.MOBILE_NETWORK,
                            SettingsPanel.BATTERY,
                            SettingsPanel.SECURITY,
                            SettingsPanel.APP_LOCK_OR_DETAILS,
                            SettingsPanel.AUTOSTART_BATTERY
                        )
                    ) { panel ->
                        AssistChip(
                            onClick = {
                                viewModel.executePhoneControlAction {
                                    viewModel.phoneControl.openSettingsPanel(panel)
                                }
                            },
                            label = { Text(panel.displayName) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = GhostPureBlack,
                                labelColor = GhostWhite
                            )
                        )
                    }
                }
            }

            // Installed Applications Launcher
            GhostCard {
                Text("Installed Applications (${installedApps.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = appSearch,
                    onValueChange = { appSearch = it },
                    placeholder = { Text("Search installed apps to launch...", color = GhostSilver) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (filteredApps.isEmpty()) {
                    Text("No matching launchable applications found.", style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filteredApps, key = { it.packageName }) { app ->
                            AssistChip(
                                onClick = {
                                    viewModel.executePhoneControlAction {
                                        viewModel.phoneControl.openAppByNameOrPackage(app.packageName)
                                    }
                                },
                                label = { Text(app.label) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Launch, null, modifier = Modifier.size(16.dp), tint = GhostCrimsonBright) },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = GhostPureBlack,
                                    labelColor = GhostWhite
                                )
                            )
                        }
                    }
                }
            }

            // Recent Execution Log
            if (logs.isEmpty()) {
                GhostEmptyState(
                    icon = Icons.Outlined.Terminal,
                    title = "No Commands Executed Yet",
                    message = "Run a phone control command above to see execution history."
                )
            } else {
                GhostCard {
                    Text("Command Execution Log", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(6.dp))
                    logs.take(8).forEach { log ->
                        Text(
                            text = "[${log.status}] ${log.summary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostOffWhite,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
