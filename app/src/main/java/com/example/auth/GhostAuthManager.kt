package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val TAG = "GhostAuth"

object GhostAuthValidator {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun isValidEmail(email: String): Boolean {
        val clean = email.trim()
        return clean.isNotEmpty() && clean.length <= 254 && EMAIL_REGEX.matches(clean)
    }

    fun validateRegistration(
        fullName: String,
        email: String,
        password: String,
        confirmPassword: String
    ): String? {
        if (fullName.trim().length < 2) return "Enter your full name (at least 2 characters)."
        if (!isValidEmail(email)) return "Enter a valid email address."
        val pwdErr = validatePasswordStrength(password)
        if (pwdErr != null) return pwdErr
        if (password != confirmPassword) return "Password and confirmation do not match."
        return null
    }

    fun validateLogin(email: String, password: String): String? {
        if (!isValidEmail(email)) return "Enter a valid email address."
        if (password.isEmpty()) return "Enter your password."
        return null
    }

    fun validatePasswordStrength(password: String): String? {
        if (password.length < 8) return "Password must be at least 8 characters."
        if (!password.any { it.isLetter() }) return "Password must include at least 1 letter."
        if (!password.any { it.isDigit() }) return "Password must include at least 1 number."
        return null
    }

    fun validatePasswordChange(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String
    ): String? {
        if (currentPassword.isEmpty()) return "Enter your current password."
        val pwdErr = validatePasswordStrength(newPassword)
        if (pwdErr != null) return pwdErr
        if (newPassword == currentPassword) return "New password must differ from current password."
        if (newPassword != confirmPassword) return "New passwords do not match."
        return null
    }

    fun mapAuthErrorCode(code: String?, fallbackMessage: String?): String {
        return when (code) {
            "ERROR_OPERATION_NOT_ALLOWED" ->
                "Email/Password authentication is disabled in Firebase Console. Enable Email/Password under Authentication → Sign-in method, or use Continue with Google."
            "ERROR_EMAIL_ALREADY_IN_USE" ->
                "An account with this email already exists. Try logging in or using Forgot Password."
            "ERROR_WEAK_PASSWORD" ->
                "Password is too weak. Use at least 8 characters with letters and numbers."
            "ERROR_INVALID_EMAIL" ->
                "Please enter a valid email address."
            "ERROR_INVALID_CREDENTIAL",
            "ERROR_WRONG_PASSWORD",
            "ERROR_USER_NOT_FOUND" ->
                "Invalid email or password. Check your credentials or tap Forgot Password."
            "ERROR_USER_DISABLED" ->
                "This account has been disabled by an administrator."
            "ERROR_USER_TOKEN_EXPIRED",
            "ERROR_INVALID_USER_TOKEN" ->
                "Your session expired or was revoked. Please sign in again."
            "ERROR_TOO_MANY_REQUESTS" ->
                "Too many authentication attempts. Please wait a few minutes and try again."
            "ERROR_REQUIRES_RECENT_LOGIN" ->
                "For security, please sign out and sign back in before changing your password."
            "ERROR_NETWORK_REQUEST_FAILED" ->
                "Network error reaching Firebase Authentication. Verify your connection and try again."
            else -> {
                val msg = fallbackMessage.orEmpty()
                when {
                    msg.contains("OPERATION_NOT_ALLOWED", ignoreCase = true) ->
                        "Email/Password authentication is disabled in Firebase Console. Enable Email/Password under Authentication → Sign-in method, or use Continue with Google."
                    msg.contains("network", ignoreCase = true) ->
                        "Network error reaching Firebase Authentication. Verify your connection and try again."
                    msg.isNotBlank() -> msg
                    else -> "Authentication failed. Please try again."
                }
            }
        }
    }

    fun mapThrowable(error: Throwable): String {
        val code = (error as? FirebaseAuthException)?.errorCode
        if (error is FirebaseNetworkException) {
            return mapAuthErrorCode("ERROR_NETWORK_REQUEST_FAILED", error.localizedMessage)
        }
        return mapAuthErrorCode(code, error.localizedMessage)
    }
}

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun hasPasswordProvider(user: FirebaseUser?): Boolean {
    if (user == null) return false
    return user.providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID }
}

fun authProviderLabel(user: FirebaseUser?): String {
    if (user == null) return "Signed Out"
    val providers = user.providerData.map { it.providerId }.toSet()
    val hasGoogle = GoogleAuthProvider.PROVIDER_ID in providers
    val hasEmail = EmailAuthProvider.PROVIDER_ID in providers
    return when {
        hasGoogle && hasEmail -> "Google + Email"
        hasGoogle -> "Google"
        hasEmail -> "Email & Password"
        else -> "Firebase Auth"
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    val existing = Firebase.auth.currentUser
    if (existing != null) {
        scope.launch {
            try {
                existing.getIdToken(false).await()
                onAuthSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Existing session token check failed; signing out", e)
                Firebase.auth.signOut()
                onUnauthenticated()
            }
        }
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed", e)
            onAuthError(GhostAuthValidator.mapThrowable(e))
        }
    }
}

suspend fun registerWithEmailPassword(
    fullName: String,
    email: String,
    password: String,
    confirmPassword: String
): Result<FirebaseUser> {
    GhostAuthValidator.validateRegistration(fullName, email, password, confirmPassword)?.let {
        return Result.failure(IllegalArgumentException(it))
    }
    return try {
        val result = Firebase.auth.createUserWithEmailAndPassword(email.trim(), password).await()
        val user = result.user ?: return Result.failure(IllegalStateException("Account created without user profile."))
        val profileUpdates = UserProfileChangeRequest.Builder()
            .setDisplayName(fullName.trim())
            .build()
        user.updateProfile(profileUpdates).await()
        user.sendEmailVerification().await()
        user.reload().await()
        Result.success(Firebase.auth.currentUser ?: user)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Email registration failed", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun signInWithEmailPassword(
    email: String,
    password: String
): Result<FirebaseUser> {
    GhostAuthValidator.validateLogin(email, password)?.let {
        return Result.failure(IllegalArgumentException(it))
    }
    return try {
        val result = Firebase.auth.signInWithEmailAndPassword(email.trim(), password).await()
        val user = result.user ?: return Result.failure(IllegalStateException("Login succeeded without user object."))
        user.reload().await()
        user.getIdToken(true).await()
        Result.success(Firebase.auth.currentUser ?: user)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Email login failed", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun sendPasswordReset(email: String): Result<Unit> {
    if (!GhostAuthValidator.isValidEmail(email)) {
        return Result.failure(IllegalArgumentException("Enter a valid email address to reset your password."))
    }
    return try {
        Firebase.auth.sendPasswordResetEmail(email.trim()).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Password reset failed", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun resendVerificationEmail(): Result<Unit> {
    val user = Firebase.auth.currentUser
        ?: return Result.failure(IllegalStateException("No active account found."))
    return try {
        user.sendEmailVerification().await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Failed to resend verification email", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun reloadAndRefreshVerification(): Result<Boolean> {
    val user = Firebase.auth.currentUser
        ?: return Result.failure(IllegalStateException("Session ended. Please sign in again."))
    return try {
        user.reload().await()
        user.getIdToken(true).await()
        val refreshed = Firebase.auth.currentUser
        Result.success(refreshed?.isEmailVerified == true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Failed to reload verification state", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun updateUserDisplayName(newDisplayName: String): Result<Unit> {
    val clean = newDisplayName.trim()
    if (clean.length < 2) {
        return Result.failure(IllegalArgumentException("Full name must be at least 2 characters."))
    }
    val user = Firebase.auth.currentUser
        ?: return Result.failure(IllegalStateException("Sign in required to update profile."))
    return try {
        val update = UserProfileChangeRequest.Builder()
            .setDisplayName(clean)
            .build()
        user.updateProfile(update).await()
        user.reload().await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Failed to update display name", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

suspend fun changeEmailPassword(
    currentPassword: String,
    newPassword: String,
    confirmPassword: String
): Result<Unit> {
    GhostAuthValidator.validatePasswordChange(currentPassword, newPassword, confirmPassword)?.let {
        return Result.failure(IllegalArgumentException(it))
    }
    val user = Firebase.auth.currentUser
        ?: return Result.failure(IllegalStateException("Sign in required."))
    val email = user.email
        ?: return Result.failure(IllegalStateException("Account has no email associated."))
    if (!hasPasswordProvider(user)) {
        return Result.failure(IllegalStateException("Password changes apply only to Email/Password accounts. Manage Google passwords at myaccount.google.com."))
    }
    return try {
        val credential = EmailAuthProvider.getCredential(email, currentPassword)
        user.reauthenticate(credential).await()
        user.updatePassword(newPassword).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Failed to change password", e)
        Result.failure(IllegalStateException(GhostAuthValidator.mapThrowable(e), e))
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
