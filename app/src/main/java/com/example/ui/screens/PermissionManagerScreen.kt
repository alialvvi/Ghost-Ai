package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.permissions.GhostPermissionCatalog
import com.example.permissions.GhostPermissionItem
import com.example.permissions.PermissionCategory
import com.example.permissions.PermissionKind
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun PermissionManagerScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit,
    onOpenBatteryBackground: () -> Unit = {}
) {
    val context = LocalContext.current
    val items by viewModel.permissions.collectAsStateWithLifecycle()
    var explainingItem by remember { mutableStateOf<GhostPermissionItem?>(null) }
    var selectedCategory by remember { mutableStateOf<PermissionCategory?>(null) }
    var expandedTroubleId by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions()
    }

    val singlePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val multiPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }

    if (explainingItem != null) {
        val target = explainingItem!!
        AlertDialog(
            onDismissRequest = { explainingItem = null },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.Shield, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Allow ${target.title}", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.explanation, color = GhostOffWhite, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "If denied: ${target.featureAffected}",
                        color = GhostWarning,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    explainingItem = null
                    when (target.kind) {
                        PermissionKind.SPECIAL_SETTINGS -> {
                            GhostPermissionCatalog.openSpecialSettings(context, target.id)
                        }
                        PermissionKind.BATTERY_BACKGROUND_PAGE -> {
                            onOpenBatteryBackground()
                        }
                        PermissionKind.ZERO_PERMISSION_API -> {
                            GhostPermissionCatalog.openAppDetailsSettings(context)
                        }
                        PermissionKind.RUNTIME -> {
                            if (target.runtimePermissionsGroup.isNotEmpty()) {
                                multiPermLauncher.launch(target.runtimePermissionsGroup.toTypedArray())
                            } else {
                                target.runtimePermission?.let { singlePermLauncher.launch(it) }
                            }
                        }
                    }
                }) {
                    Text(
                        when (target.kind) {
                            PermissionKind.SPECIAL_SETTINGS -> "Open Special Settings"
                            PermissionKind.BATTERY_BACKGROUND_PAGE -> "Open Battery Page"
                            PermissionKind.ZERO_PERMISSION_API -> "Open App Settings"
                            PermissionKind.RUNTIME -> "Allow Permission"
                        },
                        color = GhostCrimsonBright
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { explainingItem = null }) {
                    Text("Not Now", color = GhostSilver)
                }
            }
        )
    }

    val filtered = remember(items, selectedCategory) {
        if (selectedCategory == null) items else items.filter { it.category == selectedCategory }
    }
    val grantedCount = items.count { it.isGranted }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Permission Center",
            subtitle = "$grantedCount of ${items.size} capabilities ready",
            onBack = onBack,
            actions = {
                IconButton(onClick = { viewModel.refreshPermissions() }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh permission status", tint = GhostWhite)
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("All (${items.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = GhostCrimson,
                    selectedLabelColor = GhostWhite,
                    containerColor = GhostCharcoal,
                    labelColor = GhostSilver
                )
            )
            PermissionCategory.entries.forEach { cat ->
                val count = items.count { it.category == cat }
                if (count > 0) {
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text("${cat.label} ($count)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = GhostCrimson,
                            selectedLabelColor = GhostWhite,
                            containerColor = GhostCharcoal,
                            labelColor = GhostSilver
                        )
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                GhostCard(accentBorder = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Contextual Privacy & Play Compliance", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            Text(
                                "Permissions are requested only when you activate their feature—never spammed on startup.",
                                style = MaterialTheme.typography.bodySmall,
                                color = GhostSilver
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GhostOutlinedButton(
                        text = "Background, Battery & OPPO/ColorOS Guide",
                        icon = Icons.Outlined.BatteryChargingFull,
                        modifier = Modifier.fillMaxWidth().testTag("open_battery_guide_button"),
                        onClick = onOpenBatteryBackground
                    )
                }
            }

            items(filtered, key = { it.id }) { item ->
                val showTrouble = expandedTroubleId == item.id
                GhostCard(accentBorder = !item.isGranted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.category.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                            Text(item.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusBadge(
                            label = item.statusBadge,
                            active = item.isGranted,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostWarning
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Why required:", style = MaterialTheme.typography.labelSmall, color = GhostWhite)
                    Text(item.explanation, style = MaterialTheme.typography.bodySmall, color = GhostOffWhite)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("If denied:", style = MaterialTheme.typography.labelSmall, color = GhostWarning)
                    Text(item.featureAffected, style = MaterialTheme.typography.bodySmall, color = GhostSilver)

                    if (showTrouble) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = GhostPureBlack,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                Text("Troubleshooting", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(item.troubleshooting, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GhostPrimaryButton(
                            text = when {
                                item.kind == PermissionKind.BATTERY_BACKGROUND_PAGE -> "Battery Settings"
                                item.isGranted -> "Re-check / Manage"
                                else -> "Allow Permission"
                            },
                            icon = Icons.Outlined.VerifiedUser,
                            modifier = Modifier.weight(1f),
                            testTag = "perm_btn_${item.id}",
                            onClick = { explainingItem = item }
                        )
                        GhostOutlinedButton(
                            text = "Android Settings",
                            icon = Icons.Outlined.Settings,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (item.kind == PermissionKind.SPECIAL_SETTINGS) {
                                    GhostPermissionCatalog.openSpecialSettings(context, item.id)
                                } else {
                                    GhostPermissionCatalog.openAppDetailsSettings(context)
                                }
                            }
                        )
                    }
                    TextButton(
                        onClick = { expandedTroubleId = if (showTrouble) null else item.id },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Icon(
                            if (showTrouble) Icons.Outlined.ExpandLess else Icons.Outlined.HelpOutline,
                            contentDescription = null,
                            tint = GhostSilver,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (showTrouble) "Hide Troubleshooting" else "Troubleshooting", color = GhostSilver)
                    }
                }
            }
        }
    }
}
