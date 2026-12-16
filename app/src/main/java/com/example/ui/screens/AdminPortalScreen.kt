package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostAdminViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val adminTabs = listOf(
    "Overview",
    "Licenses",
    "Trials",
    "Users & Devices",
    "Identity",
    "Releases"
)

@Composable
fun AdminPortalScreen(
    adminViewModel: GhostAdminViewModel,
    onBackToApp: () -> Unit,
    onAdminLoggedOut: () -> Unit
) {
    val allUsers by adminViewModel.allUsers.collectAsStateWithLifecycle()
    val allDevices by adminViewModel.allDevices.collectAsStateWithLifecycle()
    val allLicenses by adminViewModel.allLicenses.collectAsStateWithLifecycle()
    val auditLogs by adminViewModel.auditLogs.collectAsStateWithLifecycle()
    val trialLocks by adminViewModel.trialAbuseLocks.collectAsStateWithLifecycle()
    val globalConfig by adminViewModel.globalConfig.collectAsStateWithLifecycle()
    val apkReleases by adminViewModel.apkReleases.collectAsStateWithLifecycle()
    val historyEvents by adminViewModel.selectedLicenseHistory.collectAsStateWithLifecycle()
    val isBusy by adminViewModel.isBusy.collectAsStateWithLifecycle()
    val banner by adminViewModel.bannerMessage.collectAsStateWithLifecycle()
    val error by adminViewModel.errorMessage.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var curPass by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    var confirmPass by remember { mutableStateOf("") }

    if (showChangePasswordDialog) {
        AlertDialog(
            onDismissRequest = { showChangePasswordDialog = false },
            containerColor = GhostCharcoal,
            title = { Text("Change Super Admin Password", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = curPass,
                        onValueChange = { curPass = it },
                        label = { Text("Current Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it },
                        label = { Text("New Password (10+ chars, Aa1)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = { confirmPass = it },
                        label = { Text("Confirm New Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = ghostTextFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = curPass.isNotBlank() && newPass.length >= 10 && newPass == confirmPass,
                    onClick = {
                        adminViewModel.changeAdminPassword(curPass, newPass, confirmPass)
                        showChangePasswordDialog = false
                        curPass = ""
                        newPass = ""
                        confirmPass = ""
                    }
                ) { Text("Update Password", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showChangePasswordDialog = false }) { Text("Cancel", color = GhostSilver) }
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
            title = "Super Admin Console",
            subtitle = INITIAL_SUPER_ADMIN_EMAIL,
            onBack = onBackToApp,
            actions = {
                IconButton(onClick = { showChangePasswordDialog = true }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Password, contentDescription = "Change Admin Password", tint = GhostWhite)
                }
                IconButton(onClick = onAdminLoggedOut, modifier = Modifier.size(44.dp).testTag("admin_logout_button")) {
                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = "Lock & Logout Admin", tint = GhostCrimsonBright)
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
            adminTabs.forEachIndexed { idx, label ->
                FilterChip(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = GhostCrimson,
                        selectedLabelColor = GhostWhite,
                        containerColor = GhostCharcoal,
                        labelColor = GhostSilver
                    )
                )
            }
        }

        if (!banner.isNullOrBlank()) {
            GhostSuccessBanner(message = banner!!, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (!error.isNullOrBlank()) {
            GhostErrorBanner(message = error!!, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (isBusy) {
            GhostLoadingBanner("Syncing with Firebase Admin backend...", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }

        when (selectedTab) {
            0 -> AdminOverviewTab(allUsers, allDevices, allLicenses, auditLogs)
            1 -> AdminLicensesTab(adminViewModel, allLicenses, allUsers, historyEvents)
            2 -> AdminTrialsTab(adminViewModel, globalConfig, allUsers, trialLocks)
            3 -> AdminUsersDevicesTab(adminViewModel, allUsers, allDevices, allLicenses)
            4 -> AdminIdentityTab(adminViewModel, globalConfig)
            5 -> AdminReleasesTab(adminViewModel, apkReleases)
        }
    }
}

@Composable
private fun AdminOverviewTab(
    users: List<RegisteredUserRecord>,
    devices: List<RegisteredDeviceRecord>,
    licenses: List<LicenseRecord>,
    auditLogs: List<AdminAuditLogRecord>
) {
    val now = System.currentTimeMillis()
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val activeUsers = users.count { it.accountStatus == "ACTIVE" }
    val suspendedUsers = users.count { it.accountStatus == "SUSPENDED" }
    val activeLicenses = licenses.count { it.status == LicenseStatus.ACTIVE.name && (it.lifetime || it.expiresAtMillis == 0L || it.expiresAtMillis > now) }
    val expiredLicenses = licenses.count { it.status == LicenseStatus.EXPIRED.name || (it.status == LicenseStatus.ACTIVE.name && !it.lifetime && it.expiresAtMillis in 1..now) }
    val suspendedLicenses = licenses.count { it.status == LicenseStatus.SUSPENDED.name || it.status == LicenseStatus.REVOKED.name }
    val activeTrials = users.count { it.entitlementType == "TRIAL" && it.licenseStatus == "TRIAL_ACTIVE" && it.trialExpiresAtMillis > now }
    val activeDevices = devices.count { it.status == "ACTIVE" }
    val recentActivations = licenses.filter { it.activatedAtMillis > 0L }.sortedByDescending { it.activatedAtMillis }.take(8)

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader("Live Telemetry Overview")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Total Users", users.size.toString(), Icons.Outlined.Group, Modifier.weight(1f))
                MetricTile("Active Users", activeUsers.toString(), Icons.Outlined.Person, Modifier.weight(1f), GhostSuccess)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Suspended Users", suspendedUsers.toString(), Icons.Outlined.PersonOff, Modifier.weight(1f), GhostCrimsonBright)
                MetricTile("Active Licenses", activeLicenses.toString(), Icons.Outlined.VerifiedUser, Modifier.weight(1f), GhostSuccess)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Expired Licenses", expiredLicenses.toString(), Icons.Outlined.TimerOff, Modifier.weight(1f), GhostWarning)
                MetricTile("Suspended Keys", suspendedLicenses.toString(), Icons.Outlined.Block, Modifier.weight(1f), GhostCrimsonBright)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Active Trials", activeTrials.toString(), Icons.Outlined.Bolt, Modifier.weight(1f), GhostCrimsonBright)
                MetricTile("Active Devices", activeDevices.toString(), Icons.Outlined.PhoneAndroid, Modifier.weight(1f), GhostSilver)
            }
        }

        item { SectionHeader("Recent License Activations") }
        if (recentActivations.isEmpty()) {
            item {
                GhostEmptyState(
                    icon = Icons.Outlined.Key,
                    title = "No Activations Yet",
                    message = "Activated user keys and bound hardware devices appear here."
                )
            }
        } else {
            items(recentActivations, key = { "act_${it.licenseKey}" }) { lic ->
                GhostCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(lic.licenseKey, style = MaterialTheme.typography.titleSmall, color = GhostWhite, fontWeight = FontWeight.Bold)
                        StatusBadge(label = lic.status, active = lic.status == "ACTIVE", activeColor = GhostSuccess, inactiveColor = GhostCrimsonBright)
                    }
                    Text("User: ${lic.assignedEmail.ifBlank { lic.assignedUserId }}", style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    Text(
                        "Device: ${lic.boundDeviceId.ifBlank { "Unbound" }} • Activated ${fmt.format(Date(lic.activatedAtMillis))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostDimGrey
                    )
                }
            }
        }

        item { SectionHeader("Recent Super Admin Activity") }
        if (auditLogs.isEmpty()) {
            item {
                GhostEmptyState(
                    icon = Icons.Outlined.History,
                    title = "No Audit Entries Yet",
                    message = "All admin logins, license grants, and security events are logged here."
                )
            }
        } else {
            items(auditLogs.take(15), key = { it.id.ifBlank { "${it.action}_${it.details.hashCode()}" } }) { log ->
                GhostCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(log.action, style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                        StatusBadge(
                            label = log.severity,
                            active = log.severity == "INFO",
                            activeColor = GhostSilver,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(log.details, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    Text("${log.actorEmail} • ${log.targetType}:${log.targetId}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = GhostWhite
) {
    GhostCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.headlineMedium, color = tint, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
    }
}

@Composable
private fun AdminLicensesTab(
    adminViewModel: GhostAdminViewModel,
    licenses: List<LicenseRecord>,
    users: List<RegisteredUserRecord>,
    historyEvents: List<LicenseHistoryEvent>
) {
    val clipboard = LocalClipboardManager.current
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }

    var selectedPlan by remember { mutableStateOf(LicensePlanType.THIRTY_DAYS) }
    var customDaysText by remember { mutableStateOf("45") }
    var notes by remember { mutableStateOf("") }
    var selectedAssignee by remember { mutableStateOf<RegisteredUserRecord?>(null) }
    var showAssigneePicker by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") }
    var assignTargetLicense by remember { mutableStateOf<LicenseRecord?>(null) }
    var historyTargetKey by remember { mutableStateOf<String?>(null) }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) adminViewModel.exportLicensesCsvToUri(uri)
    }

    if (showAssigneePicker || assignTargetLicense != null) {
        AlertDialog(
            onDismissRequest = {
                showAssigneePicker = false
                assignTargetLicense = null
            },
            containerColor = GhostCharcoal,
            title = { Text(if (assignTargetLicense != null) "Assign ${assignTargetLicense!!.licenseKey}" else "Pre-Assign License to User", color = GhostWhite) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (assignTargetLicense == null) {
                        item {
                            TextButton(onClick = {
                                selectedAssignee = null
                                showAssigneePicker = false
                            }) { Text("Leave Unassigned (Anyone with key can activate)", color = GhostCrimsonBright) }
                        }
                    }
                    items(users, key = { it.userId }) { user ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(GhostObsidian)
                                .clickable {
                                    if (assignTargetLicense != null) {
                                        adminViewModel.assignLicenseToUser(assignTargetLicense!!, user)
                                        assignTargetLicense = null
                                    } else {
                                        selectedAssignee = user
                                        showAssigneePicker = false
                                    }
                                }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(user.displayName, style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                                Text(user.email, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                            }
                            Text(user.entitlementType, style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showAssigneePicker = false
                    assignTargetLicense = null
                }) { Text("Close", color = GhostSilver) }
            }
        )
    }

    if (historyTargetKey != null) {
        AlertDialog(
            onDismissRequest = { historyTargetKey = null },
            containerColor = GhostCharcoal,
            title = { Text("History: $historyTargetKey", color = GhostWhite) },
            text = {
                if (historyEvents.isEmpty()) {
                    Text("No history events recorded yet.", color = GhostSilver)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(historyEvents, key = { it.id.ifBlank { "${it.action}_${it.details.hashCode()}" } }) { ev ->
                            Column(modifier = Modifier.fillMaxWidth().background(GhostObsidian, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text(ev.action, style = MaterialTheme.typography.labelLarge, color = GhostCrimsonBright)
                                Text(ev.details, style = MaterialTheme.typography.bodySmall, color = GhostWhite)
                                Text("Actor: ${ev.actorEmail} • Device: ${ev.deviceId.ifBlank { "-" }}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { historyTargetKey = null }) { Text("Close", color = GhostCrimsonBright) }
            }
        )
    }

    val filtered = remember(licenses, searchQuery, statusFilter) {
        licenses.filter { lic ->
            val matchesStatus = statusFilter == "ALL" || lic.status == statusFilter
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isBlank() ||
                lic.licenseKey.lowercase().contains(q) ||
                lic.assignedEmail.lowercase().contains(q) ||
                lic.boundDeviceId.lowercase().contains(q) ||
                lic.notes.lowercase().contains(q)
            matchesStatus && matchesQuery
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GhostCard(accentBorder = true) {
                Text("License Key Generator", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LicensePlanType.entries.forEach { plan ->
                        FilterChip(
                            selected = selectedPlan == plan,
                            onClick = { selectedPlan = plan },
                            label = { Text(plan.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = GhostCrimson,
                                selectedLabelColor = GhostWhite,
                                containerColor = GhostObsidian,
                                labelColor = GhostSilver
                            )
                        )
                    }
                }
                if (selectedPlan == LicensePlanType.CUSTOM) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customDaysText,
                        onValueChange = { customDaysText = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Custom Validity (Days from today)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ghostTextFieldColors()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Optional License Note / Customer Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostOutlinedButton(
                        text = selectedAssignee?.email?.substringBefore('@') ?: "Assignee: Any",
                        icon = Icons.Outlined.PersonAdd,
                        modifier = Modifier.weight(1f),
                        onClick = { showAssigneePicker = true }
                    )
                    GhostPrimaryButton(
                        text = "Generate Key",
                        icon = Icons.Outlined.VpnKey,
                        modifier = Modifier.weight(1f).testTag("admin_generate_license_button"),
                        onClick = {
                            adminViewModel.generateLicense(
                                plan = selectedPlan,
                                customDays = customDaysText.toIntOrNull(),
                                customExpiresAtMillis = null,
                                assignToUser = selectedAssignee,
                                notes = notes
                            )
                            notes = ""
                        }
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search key, email, device...", color = GhostSilver) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = ghostTextFieldColors()
                )
                GhostOutlinedButton(
                    text = "Export",
                    icon = Icons.Outlined.Download,
                    onClick = { exportCsvLauncher.launch("ghost_ai_licenses.csv") }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("ALL") + LicenseStatus.entries.map { it.name }).forEach { st ->
                    FilterChip(
                        selected = statusFilter == st,
                        onClick = { statusFilter = st },
                        label = { Text(st) },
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

        if (filtered.isEmpty()) {
            item {
                GhostEmptyState(
                    icon = Icons.Outlined.Key,
                    title = "No Licenses Match Filter",
                    message = "Generate a new key above or clear the search filter."
                )
            }
        } else {
            items(filtered, key = { it.licenseKey }) { lic ->
                GhostCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(lic.licenseKey, style = MaterialTheme.typography.titleSmall, color = GhostWhite, fontWeight = FontWeight.Bold)
                            Text(
                                "${LicensePlanType.fromCode(lic.planType).label} • ${if (lic.lifetime || lic.expiresAtMillis == 0L) "No Expiry" else "Exp ${fmt.format(Date(lic.expiresAtMillis))}"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = GhostSilver
                            )
                        }
                        IconButton(onClick = { clipboard.setText(AnnotatedString(lic.licenseKey)) }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy License Key", tint = GhostSilver)
                        }
                        StatusBadge(
                            label = lic.status,
                            active = lic.status == LicenseStatus.ACTIVE.name,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "User: ${lic.assignedEmail.ifBlank { "Unassigned" }} | Device: ${lic.boundDeviceId.ifBlank { "Unbound" }} | Activations: ${lic.activationCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostSilver
                    )
                    if (lic.notes.isNotBlank()) {
                        Text("Note: ${lic.notes}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallAdminChip("Assign User") { assignTargetLicense = lic }
                        if (lic.status == LicenseStatus.ACTIVE.name) {
                            SmallAdminChip("Suspend") { adminViewModel.updateLicenseLifecycle(lic, LicenseStatus.SUSPENDED) }
                            SmallAdminChip("Deactivate") { adminViewModel.updateLicenseLifecycle(lic, LicenseStatus.DEACTIVATED) }
                            SmallAdminChip("Revoke") { adminViewModel.updateLicenseLifecycle(lic, LicenseStatus.REVOKED, unbindDevice = true) }
                        } else {
                            SmallAdminChip("Activate / Restore") { adminViewModel.updateLicenseLifecycle(lic, LicenseStatus.ACTIVE) }
                        }
                        if (lic.boundDeviceId.isNotBlank()) {
                            SmallAdminChip("Unbind Device") { adminViewModel.updateLicenseLifecycle(lic, LicenseStatus.fromRaw(lic.status), unbindDevice = true) }
                        }
                        SmallAdminChip("History") {
                            adminViewModel.loadLicenseHistory(lic.licenseKey)
                            historyTargetKey = lic.licenseKey
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminTrialsTab(
    adminViewModel: GhostAdminViewModel,
    config: GlobalAppConfig,
    users: List<RegisteredUserRecord>,
    trialLocks: List<TrialAbuseLockRecord>
) {
    var trialEnabled by remember(config.trialEnabled) { mutableStateOf(config.trialEnabled) }
    var trialDaysDraft by remember(config.trialDurationDays) { mutableStateOf(config.trialDurationDays.toString()) }
    var eligibility by remember(config.trialEligibilityMode) { mutableStateOf(TrialEligibilityMode.fromRaw(config.trialEligibilityMode)) }
    var convertUser by remember { mutableStateOf<RegisteredUserRecord?>(null) }

    if (convertUser != null) {
        AlertDialog(
            onDismissRequest = { convertUser = null },
            containerColor = GhostCharcoal,
            title = { Text("Convert Trial to Paid License", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Select a license plan to generate and assign to ${convertUser!!.email}:", color = GhostSilver, style = MaterialTheme.typography.bodySmall)
                    listOf(
                        LicensePlanType.SEVEN_DAYS,
                        LicensePlanType.THIRTY_DAYS,
                        LicensePlanType.NINETY_DAYS,
                        LicensePlanType.THREE_SIXTY_FIVE_DAYS,
                        LicensePlanType.LIFETIME
                    ).forEach { plan ->
                        GhostOutlinedButton(
                            text = plan.label,
                            icon = Icons.Outlined.VpnKey,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                adminViewModel.convertTrialToPaid(convertUser!!, plan)
                                convertUser = null
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { convertUser = null }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    val now = System.currentTimeMillis()
    val activeTrials = users.filter { it.entitlementType == "TRIAL" && it.licenseStatus == "TRIAL_ACTIVE" && it.trialExpiresAtMillis > now }
    val expiredTrials = users.filter { it.trialUsed && (it.licenseStatus == "TRIAL_EXPIRED" || (it.entitlementType == "TRIAL" && it.trialExpiresAtMillis in 1..now)) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GhostCard(accentBorder = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Free Trial System", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text("Server-enforced via Firestore rules", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                    }
                    Switch(
                        checked = trialEnabled,
                        onCheckedChange = { trialEnabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = trialDaysDraft,
                    onValueChange = { trialDaysDraft = it.filter { c -> c.isDigit() }.take(2) },
                    label = { Text("Trial Duration (Days, 1–90)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text("Trial Eligibility", style = MaterialTheme.typography.labelLarge, color = GhostSilver)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrialEligibilityMode.entries.forEach { mode ->
                        FilterChip(
                            selected = eligibility == mode,
                            onClick = { eligibility = mode },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = GhostCrimson,
                                selectedLabelColor = GhostWhite,
                                containerColor = GhostObsidian,
                                labelColor = GhostSilver
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                GhostPrimaryButton(
                    text = "Save Trial Policy",
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.fillMaxWidth().testTag("admin_save_trial_policy"),
                    onClick = {
                        adminViewModel.saveTrialPolicy(
                            enabled = trialEnabled,
                            durationDays = trialDaysDraft.toIntOrNull()?.coerceIn(1, 90) ?: 7,
                            eligibilityMode = eligibility
                        )
                    }
                )
            }
        }

        item { SectionHeader("Active Trial Users (${activeTrials.size})") }
        if (activeTrials.isEmpty()) {
            item {
                GhostEmptyState(Icons.Outlined.Bolt, "No Active Trials", "Users on an active server trial appear here.")
            }
        } else {
            items(activeTrials, key = { "tr_act_${it.userId}" }) { user ->
                GhostCard {
                    Text(user.displayName, style = MaterialTheme.typography.titleSmall, color = GhostWhite)
                    Text(user.email, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    val remDays = ((user.trialExpiresAtMillis - now) / DAY_IN_MILLIS).coerceAtLeast(0L) + 1
                    Text("$remDays day(s) remaining • Device ${user.primaryDeviceId.take(14)}", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostOutlinedButton(
                        text = "Convert Trial to Paid License",
                        icon = Icons.Outlined.Upgrade,
                        onClick = { convertUser = user }
                    )
                }
            }
        }

        item { SectionHeader("Expired Trials (${expiredTrials.size})") }
        if (expiredTrials.isEmpty()) {
            item {
                GhostEmptyState(Icons.Outlined.TimerOff, "No Expired Trials", "Expired trial accounts will list here.")
            }
        } else {
            items(expiredTrials, key = { "tr_exp_${it.userId}" }) { user ->
                GhostCard {
                    Text(user.email, style = MaterialTheme.typography.titleSmall, color = GhostWhite)
                    Text("Device ${user.primaryDeviceId.take(16)}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                    Spacer(modifier = Modifier.height(6.dp))
                    GhostOutlinedButton(
                        text = "Convert to Paid License",
                        icon = Icons.Outlined.VpnKey,
                        onClick = { convertUser = user }
                    )
                }
            }
        }

        item { SectionHeader("Anti-Abuse Hardware Trial Locks (${trialLocks.size})") }
        items(trialLocks, key = { it.deviceId }) { lock ->
            GhostCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(lock.deviceId, style = MaterialTheme.typography.labelLarge, color = GhostWhite)
                        Text("First UID: ${lock.firstUserId}", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                    }
                    SmallAdminChip("Clear Lock") { adminViewModel.clearTrialAbuseLock(lock.deviceId) }
                }
            }
        }
    }
}

@Composable
internal fun SmallAdminChip(
    label: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(GhostCharcoalElevated)
            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = GhostOffWhite)
    }
}
