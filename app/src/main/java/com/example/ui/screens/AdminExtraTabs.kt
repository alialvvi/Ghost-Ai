package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.admin.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostAdminViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminUsersDevicesTab(
    adminViewModel: GhostAdminViewModel,
    users: List<RegisteredUserRecord>,
    devices: List<RegisteredDeviceRecord>,
    licenses: List<LicenseRecord>
) {
    var search by remember { mutableStateOf("") }
    var licensePickerUser by remember { mutableStateOf<RegisteredUserRecord?>(null) }

    if (licensePickerUser != null) {
        AlertDialog(
            onDismissRequest = { licensePickerUser = null },
            containerColor = GhostCharcoal,
            title = { Text("Assign License to ${licensePickerUser!!.email}", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick-generate and assign a new key:", color = GhostSilver, style = MaterialTheme.typography.bodySmall)
                    listOf(
                        LicensePlanType.SEVEN_DAYS,
                        LicensePlanType.THIRTY_DAYS,
                        LicensePlanType.THREE_SIXTY_FIVE_DAYS,
                        LicensePlanType.LIFETIME
                    ).forEach { plan ->
                        GhostOutlinedButton(
                            text = "Generate ${plan.label}",
                            icon = Icons.Outlined.VpnKey,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                adminViewModel.generateLicense(plan, null, null, licensePickerUser, "Assigned via User Console")
                                licensePickerUser = null
                            }
                        )
                    }
                    val unassigned = licenses.filter { it.status == LicenseStatus.ACTIVE.name && it.assignedUserId.isBlank() }
                    if (unassigned.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Or bind an existing unassigned key:", color = GhostSilver, style = MaterialTheme.typography.bodySmall)
                        unassigned.take(4).forEach { lic ->
                            SmallAdminChip(lic.licenseKey) {
                                adminViewModel.assignLicenseToUser(lic, licensePickerUser!!)
                                licensePickerUser = null
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { licensePickerUser = null }) { Text("Close", color = GhostSilver) }
            }
        )
    }

    val filteredUsers = remember(users, search) {
        val q = search.trim().lowercase()
        if (q.isBlank()) users else users.filter {
            it.email.lowercase().contains(q) ||
                it.displayName.lowercase().contains(q) ||
                it.userId.lowercase().contains(q) ||
                it.primaryDeviceId.lowercase().contains(q)
        }
    }

    val filteredDevices = remember(devices, search) {
        val q = search.trim().lowercase()
        if (q.isBlank()) devices else devices.filter {
            it.deviceModel.lowercase().contains(q) ||
                it.userEmail.lowercase().contains(q) ||
                it.deviceId.lowercase().contains(q) ||
                it.boundLicenseKey.lowercase().contains(q)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search users, emails, devices, keys...", color = GhostSilver) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = ghostTextFieldColors()
            )
        }

        item { SectionHeader("Registered Users (${filteredUsers.size})") }
        if (filteredUsers.isEmpty()) {
            item { GhostEmptyState(Icons.Outlined.Group, "No Registered Users", "Users signing in with Google appear here.") }
        } else {
            items(filteredUsers, key = { "u_${it.userId}" }) { user ->
                val userDevices = devices.filter { it.userId == user.userId }
                GhostCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            Text(user.email, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                        }
                        StatusBadge(
                            label = user.accountStatus,
                            active = user.accountStatus == "ACTIVE",
                            activeColor = GhostSuccess,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Plan: ${user.entitlementType} (${user.licenseStatus}) • Devices: ${userDevices.size} • Key: ${user.activeLicenseKey ?: "None"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostSilver
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallAdminChip("Assign License") { licensePickerUser = user }
                        if (user.accountStatus == "ACTIVE") {
                            SmallAdminChip("Suspend Account") { adminViewModel.setUserSuspended(user, true) }
                        } else {
                            SmallAdminChip("Restore Account") { adminViewModel.setUserSuspended(user, false) }
                        }
                    }
                }
            }
        }

        item { SectionHeader("Registered Devices (${filteredDevices.size})") }
        if (filteredDevices.isEmpty()) {
            item { GhostEmptyState(Icons.Outlined.PhoneAndroid, "No Registered Devices", "Device registrations sync automatically.") }
        } else {
            items(filteredDevices, key = { "d_${it.id.ifBlank { it.userId + it.deviceId }}" }) { dev ->
                GhostCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.deviceModel, style = MaterialTheme.typography.titleSmall, color = GhostWhite)
                            Text("${dev.userEmail} • ${dev.androidVersion} (SDK ${dev.sdkInt})", style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                            Text("ID: ${dev.deviceId} • App v${dev.appVersion}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
                        }
                        StatusBadge(
                            label = dev.status,
                            active = dev.status == "ACTIVE",
                            activeColor = GhostSuccess,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (dev.status == "ACTIVE") {
                        SmallAdminChip("Revoke Device Access") { adminViewModel.setDeviceRevoked(dev, true) }
                    } else {
                        SmallAdminChip("Restore Device Access") { adminViewModel.setDeviceRevoked(dev, false) }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminIdentityTab(
    adminViewModel: GhostAdminViewModel,
    config: GlobalAppConfig
) {
    var assistantName by remember(config.assistantName) { mutableStateOf(config.assistantName) }
    var greetingBanner by remember(config.greetingBanner) { mutableStateOf(config.greetingBanner) }
    var defaultWakeWord by remember(config.defaultWakeWord) { mutableStateOf(config.defaultWakeWord) }
    var personalityPrompt by remember(config.personalityPrompt) { mutableStateOf(config.personalityPrompt) }
    var malePitch by remember(config.maleVoicePitch) { mutableFloatStateOf(config.maleVoicePitch.toFloat()) }
    var maleRate by remember(config.maleVoiceRate) { mutableFloatStateOf(config.maleVoiceRate.toFloat()) }
    var appTagline by remember(config.appTagline) { mutableStateOf(config.appTagline) }
    var splashHeadline by remember(config.splashHeadline) { mutableStateOf(config.splashHeadline) }
    var splashSubtitle by remember(config.splashSubtitle) { mutableStateOf(config.splashSubtitle) }
    var allowUserRename by remember(config.allowUserAssistantRename) { mutableStateOf(config.allowUserAssistantRename) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GhostCard(accentBorder = true) {
                Text("Custom Ghost Identity & Branding", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Applies live across Splash Screen, Dashboard greeting, AI system persona, and deep male voice defaults.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = assistantName,
                    onValueChange = { assistantName = it },
                    label = { Text("Assistant Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = greetingBanner,
                    onValueChange = { greetingBanner = it },
                    label = { Text("User-Facing Greeting Banner") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = defaultWakeWord,
                    onValueChange = { defaultWakeWord = it },
                    label = { Text("Default Wake Word") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = personalityPrompt,
                    onValueChange = { personalityPrompt = it },
                    label = { Text("AI Personality Instruction") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("Male Voice Pitch (${String.format("%.2f", malePitch)} — Male Only)", style = MaterialTheme.typography.labelLarge, color = GhostSilver)
                Slider(
                    value = malePitch,
                    onValueChange = { malePitch = it },
                    valueRange = 0.55f..0.90f,
                    colors = SliderDefaults.colors(thumbColor = GhostCrimson, activeTrackColor = GhostCrimson)
                )
                Text("Male Voice Speed (${String.format("%.2f", maleRate)})", style = MaterialTheme.typography.labelLarge, color = GhostSilver)
                Slider(
                    value = maleRate,
                    onValueChange = { maleRate = it },
                    valueRange = 0.70f..1.30f,
                    colors = SliderDefaults.colors(thumbColor = GhostCrimson, activeTrackColor = GhostCrimson)
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = appTagline,
                    onValueChange = { appTagline = it },
                    label = { Text("App Branding Tagline") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = splashHeadline,
                    onValueChange = { splashHeadline = it },
                    label = { Text("Splash Screen Headline") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = splashSubtitle,
                    onValueChange = { splashSubtitle = it },
                    label = { Text("Splash Screen Subtitle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Allow Users to Personalize Assistant Name", style = MaterialTheme.typography.bodyMedium, color = GhostWhite, modifier = Modifier.weight(1f))
                    Switch(
                        checked = allowUserRename,
                        onCheckedChange = { allowUserRename = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                GhostPrimaryButton(
                    text = "Save Custom Ghost Identity",
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.fillMaxWidth().testTag("admin_save_identity_button"),
                    onClick = {
                        adminViewModel.saveCustomIdentity(
                            config.copy(
                                assistantName = assistantName,
                                greetingBanner = greetingBanner,
                                defaultWakeWord = defaultWakeWord,
                                personalityPrompt = personalityPrompt,
                                maleVoicePitch = malePitch.toDouble(),
                                maleVoiceRate = maleRate.toDouble(),
                                appTagline = appTagline,
                                splashHeadline = splashHeadline,
                                splashSubtitle = splashSubtitle,
                                allowUserAssistantRename = allowUserRename
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
fun AdminReleasesTab(
    adminViewModel: GhostAdminViewModel,
    releases: List<ApkReleaseRecord>
) {
    val clipboard = LocalClipboardManager.current
    val fmt = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }

    var versionName by remember { mutableStateOf("1.1.0") }
    var versionCode by remember { mutableStateOf((BuildConfig.VERSION_CODE + 1).toString()) }
    var releaseNotes by remember { mutableStateOf("") }
    var downloadUrl by remember { mutableStateOf("") }
    var signingStatus by remember { mutableStateOf("APK Signature Scheme v2 Verified") }
    var buildStatus by remember { mutableStateOf(ReleaseBuildStatus.PUBLISHED) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GhostCard(accentBorder = true) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Installed App Build", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Text("v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE}) • ${BuildConfig.BUILD_TYPE.uppercase()}", style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    }
                    StatusBadge(label = "SIGNED APK", active = true, activeColor = GhostSuccess)
                }
            }
        }

        item {
            GhostCard {
                Text("Publish APK Release Metadata", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Note: Android devices cannot compile APKs on-device. Build & sign your updated APK via Gradle CLI, upload it to your authorized distribution host, and publish the release entry below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = versionName,
                        onValueChange = { versionName = it },
                        label = { Text("New Version") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = ghostTextFieldColors()
                    )
                    OutlinedTextField(
                        value = versionCode,
                        onValueChange = { versionCode = it.filter { c -> c.isDigit() } },
                        label = { Text("Version Code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = ghostTextFieldColors()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = downloadUrl,
                    onValueChange = { downloadUrl = it },
                    label = { Text("APK Download URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = signingStatus,
                    onValueChange = { signingStatus = it },
                    label = { Text("Signing Status") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = releaseNotes,
                    onValueChange = { releaseNotes = it },
                    label = { Text("Release Notes & Changelog") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReleaseBuildStatus.entries.forEach { st ->
                        FilterChip(
                            selected = buildStatus == st,
                            onClick = { buildStatus = st },
                            label = { Text(st.name) },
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
                    text = "Publish Release Entry",
                    icon = Icons.Outlined.SystemUpdateAlt,
                    enabled = versionName.isNotBlank() && releaseNotes.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_publish_release_button"),
                    onClick = {
                        adminViewModel.publishApkRelease(
                            versionName = versionName,
                            versionCode = versionCode.toIntOrNull() ?: (BuildConfig.VERSION_CODE + 1),
                            releaseNotes = releaseNotes,
                            buildStatus = buildStatus,
                            downloadUrl = downloadUrl,
                            signingStatus = signingStatus
                        )
                        releaseNotes = ""
                    }
                )
            }
        }

        item {
            GhostCard {
                Text("Documented Build & Signing Workflow", style = MaterialTheme.typography.titleSmall, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                val workflow = """
                    1. Build Signed APK: ./gradlew :app:assembleRelease (or :app:assembleDebug)
                    2. Verify Signature: apksigner verify --verbose GHOST_AI.apk
                    3. Host GHOST_AI.apk over HTTPS and paste URL above
                    4. Export Source Archive: zip -r GHOST_AI_SOURCE.zip .
                """.trimIndent()
                Text(workflow, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                Spacer(modifier = Modifier.height(8.dp))
                GhostOutlinedButton(
                    text = "Copy CLI Workflow",
                    icon = Icons.Outlined.ContentCopy,
                    onClick = { clipboard.setText(AnnotatedString(workflow)) }
                )
            }
        }

        item { SectionHeader("APK Version History (${releases.size})") }
        if (releases.isEmpty()) {
            item { GhostEmptyState(Icons.Outlined.NewReleases, "No Published Releases", "Publish your first APK release above.") }
        } else {
            items(releases, key = { it.id.ifBlank { "${it.versionName}_${it.versionCode}" } }) { rel ->
                GhostCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("v${rel.versionName} (Code ${rel.versionCode})", style = MaterialTheme.typography.titleSmall, color = GhostWhite, fontWeight = FontWeight.Bold)
                        StatusBadge(label = rel.buildStatus, active = rel.buildStatus == "PUBLISHED", activeColor = GhostSuccess, inactiveColor = GhostWarning)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(rel.releaseNotes, style = MaterialTheme.typography.bodySmall, color = GhostSilver)
                    if (rel.downloadUrl.isNotBlank()) {
                        Text("URL: ${rel.downloadUrl}", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                    }
                    Text(
                        "${rel.signingStatus} • ${if (rel.releasedAtMillis > 0L) fmt.format(Date(rel.releasedAtMillis)) else "Pending"} • By ${rel.publishedBy}",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostDimGrey
                    )
                }
            }
        }
    }
}
