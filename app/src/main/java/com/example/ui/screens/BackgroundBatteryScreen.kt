package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.permissions.GhostPermissionCatalog
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun BackgroundBatteryScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.backgroundStatus.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBackgroundStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Background & Battery Ops",
            subtitle = "${status.manufacturer.ifBlank { "Android" }} • API ${status.sdkInt} (${status.androidRelease})",
            onBack = onBack,
            actions = {
                IconButton(
                    onClick = { viewModel.refreshBackgroundStatus() },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Background Status", tint = GhostWhite)
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GhostCard(accentBorder = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live Service & Power Health", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    StatusBadge(
                        label = if (status.batteryOptimizationExempt) "UNRESTRICTED" else "OPTIMIZED",
                        active = status.batteryOptimizationExempt,
                        activeColor = GhostSuccess,
                        inactiveColor = GhostWarning
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                BgStatusRow(
                    label = "Battery Optimization Exemption",
                    value = if (status.batteryOptimizationExempt) "EXEMPTED" else "RESTRICTED BY DOZE",
                    healthy = status.batteryOptimizationExempt
                )
                BgStatusRow(
                    label = "Android Background Restriction",
                    value = if (status.backgroundRestricted) "RESTRICTED" else "ALLOWED",
                    healthy = !status.backgroundRestricted
                )
                BgStatusRow(
                    label = "Device Power Save Mode",
                    value = if (status.powerSaveMode) "ON (THROTTLED)" else "OFF",
                    healthy = !status.powerSaveMode
                )
                BgStatusRow(
                    label = "Battery Level",
                    value = if (status.batteryPercent >= 0) "${status.batteryPercent}% ${if (status.isCharging) "(Charging)" else ""}" else "Unknown",
                    healthy = status.batteryPercent > 15 || status.isCharging
                )
                BgStatusRow(
                    label = "Voice Foreground Service",
                    value = if (status.voiceServiceRunning) "RUNNING" else "STOPPED",
                    healthy = status.voiceServiceRunning
                )
                BgStatusRow(
                    label = "Floating Companion Service",
                    value = if (status.overlayServiceRunning) "RUNNING" else "STOPPED",
                    healthy = status.overlayServiceRunning
                )
                BgStatusRow(
                    label = "Live Screen Vision Service",
                    value = if (status.screenCaptureRunning) "ACTIVE" else "IDLE",
                    healthy = status.screenCaptureRunning
                )
            }

            // Battery Optimization Actions (Play-Policy compliant system screen)
            GhostCard {
                Text("Battery Exemption & Service Controls", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Open Android's Battery Optimization list and set GHOST AI to 'Don't optimize' / 'Unrestricted' so foreground services stay reliable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                GhostPrimaryButton(
                    text = if (status.batteryOptimizationExempt) "Battery Settings (Exempted)" else "Open Battery Optimization Settings",
                    icon = Icons.Outlined.BatteryChargingFull,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "bg_battery_exemption_button",
                    onClick = { GhostPermissionCatalog.openSpecialSettings(context, "battery_opt") }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = if (status.voiceServiceRunning) "Restart Voice Service" else "Start Voice Service",
                        icon = Icons.Outlined.RestartAlt,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.restartVoiceService() }
                    )
                    GhostOutlinedButton(
                        text = "Stop Voice",
                        icon = Icons.Outlined.StopCircle,
                        enabled = status.voiceServiceRunning,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.toggleHandsFreeService(false) }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        text = "App Info & Battery",
                        icon = Icons.Outlined.AppSettingsAlt,
                        modifier = Modifier.weight(1f),
                        onClick = { GhostPermissionCatalog.openAppDetailsSettings(context) }
                    )
                    GhostOutlinedButton(
                        text = "Permission Center",
                        icon = Icons.Outlined.Shield,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenPermissions
                    )
                }
            }

            // Honest Screen-Off Listening Controls
            GhostCard(accentBorder = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Screen-Off Hands-Free Mode", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text(
                            status.screenOffStatusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status.screenOffListeningPermitted) GhostSuccess else GhostWarning
                        )
                    }
                    Switch(
                        checked = settings.screenOffListeningEnabled,
                        onCheckedChange = { viewModel.toggleScreenOffListening(it) },
                        modifier = Modifier.testTag("bg_screen_off_switch"),
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Transparency Note: Android restricts unprivileged background mic capture, and screen-off hardware wake-word listening depends on OEM DSP/battery policies. Never records silently — a visible foreground notification is always active while enabled.",
                    style = MaterialTheme.typography.labelSmall,
                    color = GhostSilver
                )
            }

            // OPPO / ColorOS Android 10 & OEM Guidance
            GhostCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PhoneAndroid, contentDescription = null, tint = GhostCrimsonBright)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (status.isOppoOrColorOs) "OPPO / ColorOS Detected — Required Setup" else "OPPO / ColorOS (Android 10) & OEM Guidance",
                        style = MaterialTheme.typography.titleMedium,
                        color = GhostWhite,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OemGuideStep("1. App Battery Management", "Open App Info -> Battery Usage -> Toggle ON 'Allow Background Activity' and 'Allow Auto-Launch'.")
                OemGuideStep("2. Lock in Recent Apps", "Open Recent Apps switcher -> Tap the GHOST AI menu dots -> Select 'Lock' so ColorOS does not swipe-kill the service.")
                OemGuideStep("3. Floating Window Permission", "ColorOS -> Settings -> App Management -> Display over other apps -> Allow GHOST AI.")
                OemGuideStep("4. High-Performance Notice", "Manufacturers enforce aggressive power saving differently; background & screen-off persistence varies across OEM ROMs.")
                Spacer(modifier = Modifier.height(8.dp))
                GhostOutlinedButton(
                    text = "Open Android Settings",
                    icon = Icons.Outlined.Settings,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun BgStatusRow(label: String, value: String, healthy: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = GhostOffWhite, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelSmall, color = if (healthy) GhostSuccess else GhostWarning, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun OemGuideStep(title: String, detail: String) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = GhostCrimsonBright, fontWeight = FontWeight.Bold)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
    }
}
