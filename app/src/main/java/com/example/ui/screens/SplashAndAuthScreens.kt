package com.example.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.auth.attemptAutoSignIn
import com.example.auth.onGoogleSignInClicked
import com.example.auth.registerWithEmailPassword
import com.example.auth.reloadAndRefreshVerification
import com.example.auth.resendVerificationEmail
import com.example.auth.sendPasswordReset
import com.example.auth.signInWithEmailPassword
import com.example.auth.signOut
import com.example.ui.components.GhostCard
import com.example.ui.components.GhostErrorBanner
import com.example.ui.components.GhostOutlinedButton
import com.example.ui.components.GhostPrimaryButton
import com.example.ui.components.GhostSuccessBanner
import com.example.ui.components.PulsingCrimsonGlowBox
import com.example.ui.components.StatusBadge
import com.example.ui.components.ghostTextFieldColors
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun GhostDeveloperBrandingFooter(
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(GhostCrimson.copy(alpha = 0.08f))
            .border(1.dp, GhostCrimson.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(50))
                .background(GhostCrimsonBright)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Developed by Ali",
            style = MaterialTheme.typography.labelMedium,
            color = GhostWhite,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

private data class SplashSparkSeed(
    val angleRad: Float,
    val baseRadiusFactor: Float,
    val speedFactor: Float,
    val radiusPx: Float,
    val isAccent: Boolean
)

private val SPLASH_SPARK_SEEDS = List(16) { idx ->
    val angle = (idx * (2.0 * kotlin.math.PI / 16.0)).toFloat()
    SplashSparkSeed(
        angleRad = angle,
        baseRadiusFactor = 0.24f + ((idx % 4) * 0.08f),
        speedFactor = 0.55f + ((idx % 3) * 0.22f),
        radiusPx = if (idx % 3 == 0) 3.6f else 2.2f,
        isAccent = idx % 2 == 0
    )
}

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val logoScale = remember { Animatable(0.82f) }
    val contentAlpha = remember { Animatable(0f) }
    val brandingAlpha = remember { Animatable(0f) }
    val brandingOffsetY = remember { Animatable(14f) }
    val sweepProgress = remember { Animatable(0f) }

    val infiniteTransition = rememberInfiniteTransition(label = "ghostStartupEffects")
    val ringPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "neonRingPulse"
    )
    val glowBreathe by infiniteTransition.animateFloat(
        initialValue = 0.20f,
        targetValue = 0.42f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "neonGlowBreathe"
    )

    LaunchedEffect(Unit) {
        launch {
            logoScale.animateTo(1f, animationSpec = spring(dampingRatio = 0.68f, stiffness = 260f))
        }
        launch {
            contentAlpha.animateTo(1f, animationSpec = tween(durationMillis = 480))
        }
        launch {
            sweepProgress.animateTo(1f, animationSpec = tween(durationMillis = 980, easing = FastOutSlowInEasing))
        }
        delay(220)
        launch {
            brandingAlpha.animateTo(1f, animationSpec = tween(durationMillis = 420))
        }
        launch {
            brandingOffsetY.animateTo(0f, animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing))
        }
        delay(1280)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .drawBehind {
                val cx = size.width / 2f
                val cy = size.height * 0.43f
                val baseDim = size.minDimension

                // 1. Red neon ambient aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            GhostCrimson.copy(alpha = glowBreathe),
                            GhostCrimsonDeep.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = baseDim * 0.68f
                    ),
                    center = Offset(cx, cy),
                    radius = baseDim * 0.68f
                )

                // 2. Smooth expanding red neon energy ring
                val ringRadius = baseDim * (0.22f + ringPulse * 0.34f)
                drawCircle(
                    color = GhostCrimsonBright.copy(alpha = (1f - ringPulse) * 0.42f),
                    radius = ringRadius,
                    center = Offset(cx, cy),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx())
                )

                // 3. Lightweight particle embers (deterministic, zero per-frame allocations)
                SPLASH_SPARK_SEEDS.forEach { seed ->
                    val drift = (ringPulse * seed.speedFactor) % 1f
                    val r = baseDim * (seed.baseRadiusFactor + drift * 0.24f)
                    val px = cx + kotlin.math.cos(seed.angleRad) * r
                    val py = cy + kotlin.math.sin(seed.angleRad) * r
                    val particleAlpha = (1f - drift) * contentAlpha.value * 0.72f
                    drawCircle(
                        color = if (seed.isAccent) {
                            GhostCrimsonBright.copy(alpha = particleAlpha)
                        } else {
                            GhostWhite.copy(alpha = particleAlpha * 0.65f)
                        },
                        radius = seed.radiusPx.dp.toPx(),
                        center = Offset(px, py)
                    )
                }

                // 4. Sweeping diagonal neon light highlight
                val sweepX = size.width * (-0.2f + sweepProgress.value * 1.4f)
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, GhostCrimsonBright.copy(alpha = 0.22f), Color.Transparent),
                        start = Offset(sweepX - 80f, 0f),
                        end = Offset(sweepX + 80f, size.height * 0.75f)
                    ),
                    start = Offset(sweepX - 80f, 0f),
                    end = Offset(sweepX + 80f, size.height * 0.75f),
                    strokeWidth = 42.dp.toPx()
                )
            }
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(horizontal = 32.dp)
                .offset(y = (-24).dp)
                .scale(logoScale.value)
                .alpha(contentAlpha.value)
        ) {
            PulsingCrimsonGlowBox(active = true, modifier = Modifier.size(214.dp)) {
                Image(
                    painter = painterResource(id = R.drawable.ghost_official_logo),
                    contentDescription = "GHOST AI Official Logo",
                    modifier = Modifier
                        .size(182.dp)
                        .clip(RoundedCornerShape(36.dp))
                        .border(1.8.dp, GhostCrimsonBright.copy(alpha = 0.88f), RoundedCornerShape(36.dp)),
                    contentScale = ContentScale.Crop
                )
            }
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = "GHOST AI",
                style = MaterialTheme.typography.displayLarge,
                color = GhostWhite,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "PERSONAL AI OPERATING SYSTEM",
                style = MaterialTheme.typography.labelMedium,
                color = GhostCrimsonBright,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(22.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .width(172.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = GhostCrimsonBright,
                trackColor = GhostCharcoal
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .offset(y = brandingOffsetY.value.dp)
                .alpha(brandingAlpha.value)
        ) {
            GhostDeveloperBrandingFooter(
                modifier = Modifier.testTag("splash_developer_branding")
            )
        }
    }
}

private enum class AuthModeTab { LOGIN, REGISTER }

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
    onOpenSuperAdmin: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isLoading by remember { mutableStateOf(false) }
    var checkingAuto by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    var selectedTab by remember { mutableStateOf(AuthModeTab.LOGIN) }

    // Login state
    var loginEmail by remember { mutableStateOf("") }
    var loginPassword by remember { mutableStateOf("") }
    var showLoginPassword by remember { mutableStateOf(false) }

    // Registration state
    var fullName by remember { mutableStateOf("") }
    var regEmail by remember { mutableStateOf("") }
    var regPassword by remember { mutableStateOf("") }
    var regConfirmPassword by remember { mutableStateOf("") }
    var showRegPassword by remember { mutableStateOf(false) }
    var showRegConfirm by remember { mutableStateOf(false) }

    // Forgot password dialog
    var showResetDialog by remember { mutableStateOf(false) }
    var resetEmail by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                checkingAuto = false
                onAuthSuccess()
            },
            onUnauthenticated = {
                checkingAuto = false
            },
            scope = scope
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = GhostCharcoal,
            icon = { Icon(Icons.Outlined.LockReset, contentDescription = null, tint = GhostCrimsonBright) },
            title = { Text("Reset Account Password", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter your registered email address and Firebase will send a secure password reset link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GhostSilver
                    )
                    OutlinedTextField(
                        value = resetEmail,
                        onValueChange = { resetEmail = it },
                        label = { Text("Registered Email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth().testTag("auth_reset_email_input"),
                        colors = ghostTextFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isLoading && resetEmail.isNotBlank(),
                    onClick = {
                        val target = resetEmail.trim()
                        showResetDialog = false
                        isLoading = true
                        errorMessage = null
                        successMessage = null
                        scope.launch {
                            val res = sendPasswordReset(target)
                            isLoading = false
                            res.onSuccess {
                                successMessage = "Password reset link sent to $target. Check your inbox or spam folder."
                            }.onFailure { err ->
                                errorMessage = err.localizedMessage ?: "Failed to send password reset email."
                            }
                        }
                    }
                ) { Text("Send Reset Link", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .safeDrawingPadding()
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_hero_grid),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .alpha(0.38f),
            contentScale = ContentScale.Crop
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            PulsingCrimsonGlowBox(active = true, modifier = Modifier.size(136.dp)) {
                Image(
                    painter = painterResource(id = R.drawable.ghost_official_logo),
                    contentDescription = "GHOST AI Official Logo",
                    modifier = Modifier
                        .size(112.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.5.dp, GhostCrimson, RoundedCornerShape(24.dp)),
                    contentScale = ContentScale.Crop
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "GHOST AI",
                style = MaterialTheme.typography.displayMedium,
                color = GhostWhite
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Sign in or create a verified operator account to unlock Gemini AI, cloud sync, and device control.",
                style = MaterialTheme.typography.bodySmall,
                color = GhostSilver,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 460.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            GhostCard(accentBorder = true, modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp)) {
                if (errorMessage != null) {
                    GhostErrorBanner(
                        message = errorMessage!!,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
                if (successMessage != null) {
                    GhostSuccessBanner(
                        message = successMessage!!,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }

                // 1. Continue with Google (Gmail)
                Button(
                    onClick = {
                        errorMessage = null
                        successMessage = null
                        isLoading = true
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                isLoading = false
                                onAuthSuccess()
                            },
                            onAuthError = { msg ->
                                isLoading = false
                                errorMessage = msg
                            },
                            scope = scope,
                            onAuthCancelled = {
                                isLoading = false
                            }
                        )
                    },
                    enabled = !isLoading && !checkingAuto,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("google_sign_in_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GhostCrimson,
                        contentColor = GhostWhite
                    )
                ) {
                    if (isLoading || checkingAuto) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = GhostWhite,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(if (checkingAuto) "Checking session..." else "Authenticating...")
                    } else {
                        Icon(Icons.Outlined.AccountCircle, contentDescription = null)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Continue with Google (Gmail)", style = MaterialTheme.typography.labelLarge)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = GhostSurfaceBorder)
                    Text(
                        "  OR EMAIL ACCOUNT  ",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostSilver
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f), color = GhostSurfaceBorder)
                }
                Spacer(modifier = Modifier.height(12.dp))

                // 2. Login / Create Account Tabs
                TabRow(
                    selectedTabIndex = selectedTab.ordinal,
                    containerColor = GhostObsidian,
                    contentColor = GhostWhite,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == AuthModeTab.LOGIN,
                        onClick = {
                            selectedTab = AuthModeTab.LOGIN
                            errorMessage = null
                            successMessage = null
                        },
                        modifier = Modifier.testTag("auth_tab_login"),
                        text = { Text("Login") }
                    )
                    Tab(
                        selected = selectedTab == AuthModeTab.REGISTER,
                        onClick = {
                            selectedTab = AuthModeTab.REGISTER
                            errorMessage = null
                            successMessage = null
                        },
                        modifier = Modifier.testTag("auth_tab_register"),
                        text = { Text("Create Account") }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (selectedTab == AuthModeTab.LOGIN) {
                    OutlinedTextField(
                        value = loginEmail,
                        onValueChange = { loginEmail = it },
                        label = { Text("Email Address") },
                        leadingIcon = { Icon(Icons.Outlined.Email, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth().testTag("auth_email_input"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = loginPassword,
                        onValueChange = { loginPassword = it },
                        label = { Text("Password") },
                        leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                        singleLine = true,
                        visualTransformation = if (showLoginPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(
                                onClick = { showLoginPassword = !showLoginPassword },
                                modifier = Modifier.testTag("auth_toggle_login_password")
                            ) {
                                Icon(
                                    imageVector = if (showLoginPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showLoginPassword) "Hide password" else "Show password",
                                    tint = GhostSilver
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
                        colors = ghostTextFieldColors()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                resetEmail = loginEmail.trim()
                                showResetDialog = true
                            },
                            modifier = Modifier.testTag("auth_forgot_password_button")
                        ) {
                            Text("Forgot Password?", color = GhostCrimsonBright)
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    GhostOutlinedButton(
                        text = "Login with Email & Password",
                        icon = Icons.Outlined.Login,
                        enabled = !isLoading && !checkingAuto,
                        modifier = Modifier.fillMaxWidth().testTag("auth_email_login_button"),
                        onClick = {
                            errorMessage = null
                            successMessage = null
                            isLoading = true
                            scope.launch {
                                val res = signInWithEmailPassword(loginEmail, loginPassword)
                                isLoading = false
                                res.onSuccess {
                                    onAuthSuccess()
                                }.onFailure { err ->
                                    errorMessage = err.localizedMessage ?: "Sign-in failed."
                                }
                            }
                        }
                    )
                } else {
                    OutlinedTextField(
                        value = fullName,
                        onValueChange = { fullName = it },
                        label = { Text("Full Name") },
                        leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("auth_fullname_input"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = regEmail,
                        onValueChange = { regEmail = it },
                        label = { Text("Email Address (Gmail or other provider)") },
                        leadingIcon = { Icon(Icons.Outlined.Email, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth().testTag("auth_reg_email_input"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = regPassword,
                        onValueChange = { regPassword = it },
                        label = { Text("Password (min 8 chars, letter + number)") },
                        leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                        singleLine = true,
                        visualTransformation = if (showRegPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showRegPassword = !showRegPassword }) {
                                Icon(
                                    imageVector = if (showRegPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showRegPassword) "Hide password" else "Show password",
                                    tint = GhostSilver
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("auth_reg_password_input"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = regConfirmPassword,
                        onValueChange = { regConfirmPassword = it },
                        label = { Text("Confirm Password") },
                        leadingIcon = { Icon(Icons.Outlined.VerifiedUser, contentDescription = null) },
                        singleLine = true,
                        visualTransformation = if (showRegConfirm) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showRegConfirm = !showRegConfirm }) {
                                Icon(
                                    imageVector = if (showRegConfirm) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showRegConfirm) "Hide confirm password" else "Show confirm password",
                                    tint = GhostSilver
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("auth_reg_confirm_input"),
                        colors = ghostTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    GhostPrimaryButton(
                        text = "Create Account",
                        icon = Icons.Outlined.PersonAdd,
                        enabled = !isLoading && !checkingAuto,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "auth_create_account_button",
                        onClick = {
                            errorMessage = null
                            successMessage = null
                            isLoading = true
                            scope.launch {
                                val res = registerWithEmailPassword(fullName, regEmail, regPassword, regConfirmPassword)
                                isLoading = false
                                res.onSuccess {
                                    onAuthSuccess()
                                }.onFailure { err ->
                                    errorMessage = err.localizedMessage ?: "Registration failed."
                                }
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                TextButton(
                    onClick = onOpenSuperAdmin,
                    modifier = Modifier.testTag("auth_super_admin_button")
                ) {
                    Icon(Icons.Outlined.Security, contentDescription = null, tint = GhostCrimsonBright, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Super Admin Portal", color = GhostSilver)
                }
                Text(
                    text = "No hardcoded credentials • Firebase Auth, App Check & AES-256-GCM",
                    style = MaterialTheme.typography.labelSmall,
                    color = GhostDimGrey,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                GhostDeveloperBrandingFooter(
                    modifier = Modifier.testTag("auth_developer_branding")
                )
            }
        }
    }
}

@Composable
fun EmailVerificationGateScreen(
    userEmail: String,
    onVerified: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var busy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var errorBanner by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ghost_official_logo),
                contentDescription = "GHOST AI Logo",
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.5.dp, GhostCrimson, RoundedCornerShape(22.dp)),
                contentScale = ContentScale.Crop
            )

            Text("Verify Your Email", style = MaterialTheme.typography.headlineLarge, color = GhostWhite)
            StatusBadge(label = "EMAIL UNVERIFIED", active = false, inactiveColor = GhostWarning)

            GhostCard(accentBorder = true, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "A verification link was sent to:",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = userEmail.ifBlank { "your registered email" },
                    style = MaterialTheme.typography.titleMedium,
                    color = GhostWhite
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Open the verification link in your email inbox (also check Spam), then tap Continue below. Access to GHOST AI, Gemini Cloud, and licenses remains locked until verification completes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(14.dp))

                if (errorBanner != null) {
                    GhostErrorBanner(message = errorBanner!!, modifier = Modifier.padding(bottom = 10.dp))
                }
                if (statusBanner != null) {
                    GhostSuccessBanner(message = statusBanner!!, modifier = Modifier.padding(bottom = 10.dp))
                }

                GhostPrimaryButton(
                    text = if (busy) "Checking Verification..." else "I've Verified — Continue",
                    icon = Icons.Outlined.MarkEmailRead,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "verify_check_button",
                    onClick = {
                        busy = true
                        errorBanner = null
                        statusBanner = null
                        scope.launch {
                            val res = reloadAndRefreshVerification()
                            busy = false
                            res.onSuccess { verified ->
                                if (verified) {
                                    onVerified()
                                } else {
                                    errorBanner = "Email is still unverified. Click the link in your inbox first, then tap Continue."
                                }
                            }.onFailure { err ->
                                errorBanner = err.localizedMessage ?: "Verification check failed."
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))
                GhostOutlinedButton(
                    text = "Resend Verification Email",
                    icon = Icons.Outlined.ForwardToInbox,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("verify_resend_button"),
                    onClick = {
                        busy = true
                        errorBanner = null
                        statusBanner = null
                        scope.launch {
                            val res = resendVerificationEmail()
                            busy = false
                            res.onSuccess {
                                statusBanner = "Verification email re-sent to ${userEmail.ifBlank { "your address" }}."
                            }.onFailure { err ->
                                errorBanner = err.localizedMessage ?: "Unable to resend verification email."
                            }
                        }
                    }
                )
            }

            GhostOutlinedButton(
                text = "Sign Out / Switch Account",
                icon = Icons.AutoMirrored.Outlined.Logout,
                modifier = Modifier.fillMaxWidth().testTag("verify_signout_button"),
                onClick = { signOut(credentialManager, scope) { onSignedOut() } }
            )
        }
    }
}

