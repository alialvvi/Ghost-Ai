package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.admin.INITIAL_SUPER_ADMIN_EMAIL
import com.example.auth.onGoogleSignInClicked
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.AdminAuthUiState
import com.example.viewmodel.GhostAdminViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun AdminAuthScreen(
    adminViewModel: GhostAdminViewModel,
    onBack: () -> Unit,
    onExitSignedOut: () -> Unit = onBack
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val authState by adminViewModel.adminAuthState.collectAsStateWithLifecycle()
    val isBusy by adminViewModel.isBusy.collectAsStateWithLifecycle()
    val banner by adminViewModel.bannerMessage.collectAsStateWithLifecycle()
    val error by adminViewModel.errorMessage.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        adminViewModel.checkAdminPortalAccess()
    }

    if (authState is AdminAuthUiState.Unlocked) {
        AdminPortalScreen(
            adminViewModel = adminViewModel,
            onBackToApp = onBack,
            onAdminLoggedOut = {
                adminViewModel.logoutAdmin()
                onBack()
            }
        )
        return
    }

    var emailInput by remember { mutableStateOf(Firebase.auth.currentUser?.email ?: INITIAL_SUPER_ADMIN_EMAIL) }
    var passwordInput by remember { mutableStateOf("") }
    var confirmPasswordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var resetNewPass by remember { mutableStateOf("") }
    var resetConfirmPass by remember { mutableStateOf("") }
    var reauthVerifiedForReset by remember { mutableStateOf(false) }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = {
                showResetDialog = false
                reauthVerifiedForReset = false
                resetNewPass = ""
                resetConfirmPass = ""
            },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.LockReset, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Reset Super Admin Password", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!reauthVerifiedForReset) {
                        Text(
                            "Re-authenticate with your authorized Google account ($INITIAL_SUPER_ADMIN_EMAIL) to prove ownership before setting a new Vault password.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostSilver
                        )
                        GhostPrimaryButton(
                            text = "Verify via Google Sign-In",
                            icon = Icons.Outlined.VerifiedUser,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    onAuthSuccess = {
                                        if (Firebase.auth.currentUser?.email.equals(INITIAL_SUPER_ADMIN_EMAIL, ignoreCase = true)) {
                                            reauthVerifiedForReset = true
                                        }
                                    },
                                    onAuthError = {},
                                    scope = scope
                                )
                            }
                        )
                    } else {
                        Text(
                            "Identity verified. Enter a new strong Vault password (min 10 chars, upper + lower + digit).",
                            style = MaterialTheme.typography.bodySmall,
                            color = GhostSuccess
                        )
                        OutlinedTextField(
                            value = resetNewPass,
                            onValueChange = { resetNewPass = it },
                            label = { Text("New Vault Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            colors = ghostTextFieldColors()
                        )
                        OutlinedTextField(
                            value = resetConfirmPass,
                            onValueChange = { resetConfirmPass = it },
                            label = { Text("Confirm Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            colors = ghostTextFieldColors()
                        )
                    }
                }
            },
            confirmButton = {
                if (reauthVerifiedForReset) {
                    TextButton(
                        enabled = resetNewPass.length >= 10 && resetNewPass == resetConfirmPass,
                        onClick = {
                            adminViewModel.resetAdminPasswordAfterReauth(resetNewPass, resetConfirmPass)
                            showResetDialog = false
                            reauthVerifiedForReset = false
                            resetNewPass = ""
                            resetConfirmPass = ""
                        }
                    ) { Text("Reset Password", color = GhostCrimsonBright) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    reauthVerifiedForReset = false
                }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = GhostWhite)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column {
                Text("SUPER ADMIN PORTAL", style = MaterialTheme.typography.titleLarge, color = GhostWhite, fontWeight = FontWeight.Bold)
                Text("Zero-Trust Command & Licensing Gateway", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
            }
        }

        Image(
            painter = painterResource(id = R.drawable.ghost_official_logo),
            contentDescription = "GHOST AI Super Admin Emblem",
            modifier = Modifier
                .size(100.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(1.5.dp, GhostCrimson, RoundedCornerShape(22.dp)),
            contentScale = ContentScale.Crop
        )

        if (!banner.isNullOrBlank()) GhostSuccessBanner(message = banner!!)
        if (!error.isNullOrBlank()) GhostErrorBanner(message = error!!)
        if (isBusy) GhostLoadingBanner("Verifying Super Admin credentials...")

        when (val state = authState) {
            AdminAuthUiState.Checking -> {
                GhostCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = GhostCrimson, strokeWidth = 2.dp)
                        Text("Checking Firebase Super Admin authorization...", color = GhostSilver)
                    }
                }
            }

            is AdminAuthUiState.Unauthorized -> {
                GhostCard(accentBorder = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.GppBad, contentDescription = null, tint = GhostCrimsonBright)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Unauthorized Access Rejected", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(state.reason, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                    Spacer(modifier = Modifier.height(14.dp))
                    GhostPrimaryButton(
                        text = "Sign In with Authorized Google Account",
                        icon = Icons.Outlined.Security,
                        modifier = Modifier.fillMaxWidth().testTag("admin_google_switch_button"),
                        onClick = {
                            onGoogleSignInClicked(
                                context = context,
                                credentialManager = credentialManager,
                                onAuthSuccess = { adminViewModel.checkAdminPortalAccess() },
                                onAuthError = {},
                                scope = scope
                            )
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    GhostOutlinedButton(
                        text = "Return to App",
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onExitSignedOut
                    )
                }
            }

            AdminAuthUiState.FirstTimeSetup -> {
                GhostCard(accentBorder = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.EnhancedEncryption, contentDescription = null, tint = GhostCrimsonBright)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("First-Time Super Admin Setup", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Create your private Super Admin Vault password for $INITIAL_SUPER_ADMIN_EMAIL. It is salted & hashed with PBKDF2-HMAC-SHA256 in Firestore—never stored in the APK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostSilver
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("New Super Admin Password (10+ chars, Aa1)") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = "Toggle visibility", tint = GhostSilver)
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("admin_setup_password"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = confirmPasswordInput,
                        onValueChange = { confirmPasswordInput = it },
                        label = { Text("Confirm Password") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("admin_setup_confirm"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    GhostPrimaryButton(
                        text = "Initialize Super Admin Vault",
                        icon = Icons.Outlined.Shield,
                        enabled = !isBusy && passwordInput.length >= 10 && confirmPasswordInput.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("admin_setup_submit"),
                        onClick = { adminViewModel.setupInitialAdminPassword(passwordInput, confirmPasswordInput) }
                    )
                }
            }

            is AdminAuthUiState.PasswordRequired -> {
                val now = System.currentTimeMillis()
                val lockedOut = state.lockoutUntilMillis > now
                GhostCard(accentBorder = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Super Admin Login", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        StatusBadge(
                            label = if (lockedOut) "RATE LIMITED" else "VERIFIED EMAIL",
                            active = !lockedOut,
                            activeColor = GhostSuccess,
                            inactiveColor = GhostCrimsonBright
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        label = { Text("Super Admin Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("admin_login_email"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Vault Password") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = "Toggle password", tint = GhostSilver)
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("admin_login_password"),
                        colors = ghostTextFieldColors()
                    )
                    if (state.failedAttempts > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Failed attempts: ${state.failedAttempts} / 5",
                            style = MaterialTheme.typography.labelSmall,
                            color = GhostWarning
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    GhostPrimaryButton(
                        text = "Unlock Admin Console",
                        icon = Icons.Outlined.AdminPanelSettings,
                        enabled = !isBusy && !lockedOut && passwordInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("admin_login_submit"),
                        onClick = { adminViewModel.loginSuperAdmin(emailInput, passwordInput) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = { showResetDialog = true },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Forgot / Reset Vault Password", color = GhostSilver)
                    }
                }
            }

            is AdminAuthUiState.Unlocked -> Unit
        }

        Text(
            text = "Authorized Super Admin: $INITIAL_SUPER_ADMIN_EMAIL • Server-verified Firestore rules",
            style = MaterialTheme.typography.labelSmall,
            color = GhostDimGrey,
            textAlign = TextAlign.Center
        )
    }
}
