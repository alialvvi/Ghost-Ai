package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.admin.EntitlementStatus
import com.example.admin.GlobalAppConfig
import com.example.auth.signOut
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostAdminViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun LicenseGateScreen(
    adminViewModel: GhostAdminViewModel,
    onOpenSuperAdmin: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val entitlement by adminViewModel.effectiveEntitlement.collectAsStateWithLifecycle()
    val globalConfig by adminViewModel.globalConfig.collectAsStateWithLifecycle()
    val isBusy by adminViewModel.isBusy.collectAsStateWithLifecycle()
    val banner by adminViewModel.bannerMessage.collectAsStateWithLifecycle()
    val error by adminViewModel.errorMessage.collectAsStateWithLifecycle()
    val userRecord by adminViewModel.currentUserRecord.collectAsStateWithLifecycle()

    var licenseKeyInput by remember { mutableStateOf("") }
    val userEmail = Firebase.auth.currentUser?.email.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        Image(
            painter = painterResource(id = R.drawable.ghost_official_logo),
            contentDescription = "GHOST AI Official Logo",
            modifier = Modifier
                .size(110.dp)
                .clip(RoundedCornerShape(24.dp))
                .border(1.5.dp, GhostCrimson, RoundedCornerShape(24.dp)),
            contentScale = ContentScale.Crop
        )

        Text(
            text = globalConfig.assistantName.ifBlank { "GHOST AI" },
            style = MaterialTheme.typography.displaySmall,
            color = GhostWhite,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = entitlement.headline,
            style = MaterialTheme.typography.titleLarge,
            color = GhostCrimsonBright,
            textAlign = TextAlign.Center
        )
        Text(
            text = entitlement.detail,
            style = MaterialTheme.typography.bodyMedium,
            color = GhostSilver,
            textAlign = TextAlign.Center
        )

        if (!banner.isNullOrBlank()) {
            GhostSuccessBanner(message = banner!!)
        }
        if (!error.isNullOrBlank()) {
            GhostErrorBanner(message = error!!)
        }
        if (isBusy) {
            GhostLoadingBanner("Verifying with GHOST license server...")
        }

        val blockedCompletely = entitlement.status == EntitlementStatus.SUSPENDED ||
            entitlement.status == EntitlementStatus.DEVICE_REVOKED

        if (!blockedCompletely) {
            GhostCard(accentBorder = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Key, contentDescription = null, tint = GhostCrimsonBright)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Activate License Key", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Enter a key issued by the Super Admin. Activation binds securely to this Google account and device ID.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = licenseKeyInput,
                    onValueChange = { licenseKeyInput = it.uppercase() },
                    label = { Text("License Key (e.g. GHOST-30D-XXXX-XXXX-XXXX)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("license_key_input"),
                    colors = ghostTextFieldColors()
                )
                Spacer(modifier = Modifier.height(12.dp))
                GhostPrimaryButton(
                    text = "Verify & Activate License",
                    icon = Icons.Outlined.VerifiedUser,
                    enabled = !isBusy && licenseKeyInput.trim().length >= 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activate_license_button"),
                    onClick = { adminViewModel.activateLicenseKey(licenseKeyInput) }
                )
            }

            val canTryTrial = globalConfig.trialEnabled &&
                (userRecord == null || !userRecord!!.trialUsed) &&
                entitlement.status == EntitlementStatus.UNLICENSED

            GhostCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Free Trial Access", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    StatusBadge(
                        label = if (globalConfig.trialEnabled) "${globalConfig.trialDurationDays}D TRIAL ON" else "TRIAL OFF",
                        active = globalConfig.trialEnabled,
                        activeColor = GhostSuccess,
                        inactiveColor = GhostSilver
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when {
                        !globalConfig.trialEnabled -> "Free trials are currently disabled by the Super Admin."
                        userRecord?.trialUsed == true -> "Trial already claimed for this account or device."
                        else -> "Start your ${globalConfig.trialDurationDays}-day server-verified trial. Anti-abuse device binding applies."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                if (canTryTrial) {
                    Spacer(modifier = Modifier.height(12.dp))
                    GhostOutlinedButton(
                        text = "Start ${globalConfig.trialDurationDays}-Day Free Trial",
                        icon = Icons.Outlined.Bolt,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("start_trial_button"),
                        onClick = { adminViewModel.startFreeTrial() }
                    )
                }
            }
        } else {
            GhostErrorBanner(
                message = "Access restricted by administrator. Contact Super Admin for account or device restoration."
            )
        }

        GhostCard {
            Text("Session & Hardware Binding", style = MaterialTheme.typography.titleSmall, color = GhostWhite)
            Spacer(modifier = Modifier.height(6.dp))
            Text("Account: ${userEmail.ifBlank { "Signed-in Google User" }}", style = MaterialTheme.typography.bodySmall, color = GhostSilver)
            Text("Device ID: ${adminViewModel.deviceFingerprint}", style = MaterialTheme.typography.labelSmall, color = GhostDimGrey)
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                GhostOutlinedButton(
                    text = "Super Admin",
                    icon = Icons.Outlined.AdminPanelSettings,
                    modifier = Modifier.weight(1f).testTag("gate_admin_button"),
                    onClick = onOpenSuperAdmin
                )
                GhostOutlinedButton(
                    text = "Sign Out",
                    icon = Icons.AutoMirrored.Outlined.Logout,
                    modifier = Modifier.weight(1f).testTag("gate_sign_out_button"),
                    onClick = { signOut(credentialManager, scope) { onSignedOut() } }
                )
            }
        }
    }
}
