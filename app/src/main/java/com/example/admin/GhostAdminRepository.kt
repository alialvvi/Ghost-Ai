package com.example.admin

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.example.BuildConfig
import com.example.R
import com.example.data.remote.OperationType
import com.example.data.remote.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class GhostAdminRepository(private val appContext: Context) {

    val db: FirebaseFirestore = FirebaseFirestore.getInstance(
        appContext.applicationContext.getString(R.string.firestore_database_id)
    )
    private val auth = Firebase.auth

    @SuppressLint("HardwareIds")
    fun getOrCreateDeviceFingerprint(): String {
        val prefs = appContext.getSharedPreferences("ghost_device_identity", Context.MODE_PRIVATE)
        val cached = prefs.getString("device_fp", null)
        if (!cached.isNullOrBlank()) return cached

        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val rawSeed = if (androidId.isNotBlank()) {
            "${appContext.packageName}|$androidId|${Build.BOARD}|${Build.BRAND}"
        } else {
            "${appContext.packageName}|${UUID.randomUUID()}|${Build.MODEL}"
        }
        val fp = LicenseCrypto.hashDeviceFingerprint(rawSeed)
        prefs.edit().putString("device_fp", fp).apply()
        return fp
    }

    private fun requireSignedInUser() =
        auth.currentUser ?: throw IllegalStateException("Google Sign-In is required.")

    suspend fun isCurrentUserVerifiedSuperAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        if (!user.isEmailVerified) return false
        if (user.email.equals(INITIAL_SUPER_ADMIN_EMAIL, ignoreCase = true)) return true
        return try {
            val snap = db.collection("admins").document(user.uid).get().await()
            snap.exists() && snap.getBoolean("active") == true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun logUnauthorizedAdminAttempt(details: String) {
        val user = auth.currentUser ?: return
        val logId = "unauth_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val path = "adminAuditLogs/$logId"
        try {
            db.collection("adminAuditLogs").document(logId).set(
                mapOf(
                    "actorUid" to user.uid,
                    "actorEmail" to (user.email ?: "unknown"),
                    "action" to "UNAUTHORIZED_ADMIN_ATTEMPT",
                    "targetType" to "ADMIN_PORTAL",
                    "targetId" to "superAdmin",
                    "details" to details.take(1000),
                    "severity" to "WARN",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    suspend fun fetchAdminVault(): Result<AdminSecurityVault?> {
        val path = "adminSecurity/superAdminVault"
        return try {
            if (!isCurrentUserVerifiedSuperAdmin()) {
                return Result.failure(SecurityException("Unauthorized: Verified Super Admin account required."))
            }
            val snap = db.collection("adminSecurity").document("superAdminVault").get().await()
            val vault = if (snap.exists()) {
                snap.toObject(AdminSecurityVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else {
                null
            }
            Result.success(vault)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun setupInitialAdminVault(password: String): Result<AdminSecurityVault> {
        val path = "adminSecurity/superAdminVault"
        return try {
            val user = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) {
                logUnauthorizedAdminAttempt("Unauthorized first-time vault setup attempt by ${user.email}")
                return Result.failure(SecurityException("Unauthorized: Super Admin role required."))
            }
            LicenseCrypto.validateAdminPasswordStrength(password)?.let {
                return Result.failure(IllegalArgumentException(it))
            }
            val ref = db.collection("adminSecurity").document("superAdminVault")
            if (ref.get().await().exists()) {
                return Result.failure(IllegalStateException("Super Admin Vault is already initialized."))
            }
            val hashed = LicenseCrypto.hashPassword(password)
            val payload = mapOf(
                "ownerUid" to user.uid,
                "ownerEmail" to (user.email ?: INITIAL_SUPER_ADMIN_EMAIL),
                "saltBase64" to hashed.saltHex,
                "verifierHashBase64" to hashed.hashHex,
                "algorithm" to "PBKDF2WithHmacSHA256",
                "iterations" to hashed.iterations,
                "failedAttempts" to 0,
                "lockoutUntilMillis" to 0L,
                "passwordVersion" to 1,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).await()
            writeAuditLog("ADMIN_VAULT_INITIALIZED", "ADMIN_VAULT", "superAdminVault", "First-time Super Admin password configured", "INFO")
            val created = ref.get().await().toObject(AdminSecurityVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)!!
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun loginAdminWithPassword(emailInput: String, password: String): Result<Unit> {
        val path = "adminSecurity/superAdminVault"
        return try {
            val user = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) {
                logUnauthorizedAdminAttempt("Non-admin login attempt (${emailInput.trim()})")
                return Result.failure(SecurityException("Unauthorized: Only verified Super Admin ($INITIAL_SUPER_ADMIN_EMAIL) can access Admin Console."))
            }
            if (!emailInput.trim().equals(user.email.orEmpty(), ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("Email must match signed-in Super Admin account (${user.email})."))
            }
            val ref = db.collection("adminSecurity").document("superAdminVault")
            val snap = ref.get().await()
            val vault = snap.toObject(AdminSecurityVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Admin vault not initialized yet."))

            val now = System.currentTimeMillis()
            if (vault.lockoutUntilMillis > now) {
                val secs = ((vault.lockoutUntilMillis - now) / 1000L).coerceAtLeast(1L)
                return Result.failure(SecurityException("Rate limit active. Try again in ${secs}s."))
            }

            val valid = LicenseCrypto.verifyPassword(password, vault.saltBase64, vault.verifierHashBase64, vault.iterations)
            if (!valid) {
                val nextAttempts = vault.failedAttempts + 1
                val lockout = if (nextAttempts >= MAX_ADMIN_LOGIN_ATTEMPTS) now + ADMIN_LOCKOUT_MILLIS else 0L
                ref.update(
                    mapOf(
                        "failedAttempts" to nextAttempts,
                        "lockoutUntilMillis" to lockout,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                writeAuditLog(
                    "ADMIN_LOGIN_FAILED",
                    "ADMIN_VAULT",
                    "superAdminVault",
                    "Failed Super Admin login attempt #$nextAttempts",
                    if (lockout > 0L) "CRITICAL" else "WARN"
                )
                return if (lockout > 0L) {
                    Result.failure(SecurityException("Too many failed attempts. Locked for 5 minutes."))
                } else {
                    val remaining = (MAX_ADMIN_LOGIN_ATTEMPTS - nextAttempts).coerceAtLeast(0)
                    Result.failure(SecurityException("Invalid Super Admin password ($remaining attempts remaining)."))
                }
            }

            ref.update(
                mapOf(
                    "failedAttempts" to 0,
                    "lockoutUntilMillis" to 0L,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("ADMIN_LOGIN_SUCCESS", "ADMIN_VAULT", "superAdminVault", "Super Admin session unlocked", "INFO")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun changeAdminPassword(currentPassword: String, newPassword: String): Result<Unit> {
        val path = "adminSecurity/superAdminVault"
        return try {
            if (!isCurrentUserVerifiedSuperAdmin()) {
                return Result.failure(SecurityException("Unauthorized."))
            }
            LicenseCrypto.validateAdminPasswordStrength(newPassword)?.let {
                return Result.failure(IllegalArgumentException(it))
            }
            val ref = db.collection("adminSecurity").document("superAdminVault")
            val vault = ref.get().await().toObject(AdminSecurityVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Vault not found."))
            if (!LicenseCrypto.verifyPassword(currentPassword, vault.saltBase64, vault.verifierHashBase64, vault.iterations)) {
                writeAuditLog("ADMIN_PASSWORD_CHANGE_FAILED", "ADMIN_VAULT", "superAdminVault", "Incorrect current password supplied", "WARN")
                return Result.failure(SecurityException("Current Super Admin password is incorrect."))
            }
            val hashed = LicenseCrypto.hashPassword(newPassword)
            ref.update(
                mapOf(
                    "saltBase64" to hashed.saltHex,
                    "verifierHashBase64" to hashed.hashHex,
                    "iterations" to hashed.iterations,
                    "failedAttempts" to 0,
                    "lockoutUntilMillis" to 0L,
                    "passwordVersion" to (vault.passwordVersion + 1),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("ADMIN_PASSWORD_CHANGED", "ADMIN_VAULT", "superAdminVault", "Password rotated to v${vault.passwordVersion + 1}", "INFO")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun resetAdminPasswordAfterReauth(newPassword: String): Result<Unit> {
        val path = "adminSecurity/superAdminVault"
        return try {
            val user = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) {
                return Result.failure(SecurityException("Unauthorized."))
            }
            LicenseCrypto.validateAdminPasswordStrength(newPassword)?.let {
                return Result.failure(IllegalArgumentException(it))
            }
            val ref = db.collection("adminSecurity").document("superAdminVault")
            val snap = ref.get().await()
            val hashed = LicenseCrypto.hashPassword(newPassword)
            if (snap.exists()) {
                val currentVer = snap.getLong("passwordVersion")?.toInt() ?: 1
                ref.update(
                    mapOf(
                        "ownerEmail" to (user.email ?: INITIAL_SUPER_ADMIN_EMAIL),
                        "saltBase64" to hashed.saltHex,
                        "verifierHashBase64" to hashed.hashHex,
                        "iterations" to hashed.iterations,
                        "failedAttempts" to 0,
                        "lockoutUntilMillis" to 0L,
                        "passwordVersion" to (currentVer + 1),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "ownerUid" to user.uid,
                        "ownerEmail" to (user.email ?: INITIAL_SUPER_ADMIN_EMAIL),
                        "saltBase64" to hashed.saltHex,
                        "verifierHashBase64" to hashed.hashHex,
                        "algorithm" to "PBKDF2WithHmacSHA256",
                        "iterations" to hashed.iterations,
                        "failedAttempts" to 0,
                        "lockoutUntilMillis" to 0L,
                        "passwordVersion" to 1,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            writeAuditLog("ADMIN_PASSWORD_RESET", "ADMIN_VAULT", "superAdminVault", "Vault password reset after verified Google re-authentication", "WARN")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun recordAdminLogout() {
        try {
            if (isCurrentUserVerifiedSuperAdmin()) {
                writeAuditLog("ADMIN_LOGOUT", "ADMIN_VAULT", "superAdminVault", "Super Admin session locked/logged out", "INFO")
            }
        } catch (_: Exception) {
        }
    }

    // --- USER & DEVICE REGISTRATION + HEARTBEAT ---

    suspend fun ensureUserAndDeviceRegistered(): Result<Unit> {
        val user = auth.currentUser ?: return Result.failure(IllegalStateException("Not signed in"))
        val uid = user.uid
        val email = user.email.orEmpty().take(180)
        val displayName = (user.displayName ?: email.substringBefore('@')).ifBlank { "GHOST Operator" }.take(120)
        val deviceId = getOrCreateDeviceFingerprint()
        val deviceDocId = "${uid}_$deviceId".take(128)
        val now = System.currentTimeMillis()
        val userPath = "registeredUsers/$uid"
        val devicePath = "registeredDevices/$deviceDocId"

        return try {
            val userRef = db.collection("registeredUsers").document(uid)
            val userSnap = userRef.get().await()
            if (!userSnap.exists()) {
                userRef.set(
                    mapOf(
                        "userId" to uid,
                        "email" to email,
                        "displayName" to displayName,
                        "accountStatus" to "ACTIVE",
                        "entitlementType" to "NONE",
                        "licenseStatus" to "NONE",
                        "trialStartedAtMillis" to 0L,
                        "trialExpiresAtMillis" to 0L,
                        "trialUsed" to false,
                        "entitlementExpiresAtMillis" to 0L,
                        "lifetimeLicensed" to false,
                        "primaryDeviceId" to deviceId,
                        "lastSeenAtMillis" to now,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                userRef.update(
                    mapOf(
                        "displayName" to displayName,
                        "primaryDeviceId" to deviceId,
                        "lastSeenAtMillis" to now,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val devRef = db.collection("registeredDevices").document(deviceDocId)
            val devSnap = devRef.get().await()
            val activeLicenseKey = userSnap.getString("activeLicenseKey").orEmpty()
            val modelName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }.take(120)
            val androidVer = "Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}".take(40)
            if (!devSnap.exists()) {
                devRef.set(
                    mapOf(
                        "userId" to uid,
                        "userEmail" to email,
                        "deviceId" to deviceId,
                        "deviceModel" to modelName,
                        "androidVersion" to androidVer,
                        "sdkInt" to Build.VERSION.SDK_INT,
                        "appVersion" to BuildConfig.VERSION_NAME.take(40),
                        "status" to "ACTIVE",
                        "boundLicenseKey" to activeLicenseKey.take(48),
                        "lastActiveAtMillis" to now,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else if (devSnap.getString("status") != "REVOKED") {
                devRef.update(
                    mapOf(
                        "userEmail" to email,
                        "deviceModel" to modelName,
                        "androidVersion" to androidVer,
                        "sdkInt" to Build.VERSION.SDK_INT,
                        "appVersion" to BuildConfig.VERSION_NAME.take(40),
                        "boundLicenseKey" to activeLicenseKey.take(48),
                        "lastActiveAtMillis" to now,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$userPath | $devicePath")
            Result.failure(e)
        }
    }

    fun observeCurrentUserRecord(uid: String): Flow<RegisteredUserRecord?> = flow {
        val path = "registeredUsers/$uid"
        emitAll(
            db.collection("registeredUsers").document(uid)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(RegisteredUserRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error as Exception, OperationType.GET, path)
                    }
                    emit(null)
                }
        )
    }

    fun observeCurrentDeviceRecord(uid: String): Flow<RegisteredDeviceRecord?> = flow {
        val docId = "${uid}_${getOrCreateDeviceFingerprint()}".take(128)
        val path = "registeredDevices/$docId"
        emitAll(
            db.collection("registeredDevices").document(docId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(RegisteredDeviceRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error as Exception, OperationType.GET, path)
                    }
                    emit(null)
                }
        )
    }

    fun observeGlobalAppConfig(): Flow<GlobalAppConfig> = flow {
        val path = "appConfig/global"
        emitAll(
            db.collection("appConfig").document("global")
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(GlobalAppConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: GlobalAppConfig()
                    } else {
                        GlobalAppConfig()
                    }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error as Exception, OperationType.GET, path)
                    emit(GlobalAppConfig())
                }
        )
    }

    fun observeApkReleases(): Flow<List<ApkReleaseRecord>> = flow {
        val path = "apkReleases"
        emitAll(
            db.collection("apkReleases")
                .orderBy("versionCode", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(ApkReleaseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error as Exception, OperationType.LIST, path)
                    emit(emptyList())
                }
        )
    }

    // --- USER TRIAL START & LICENSE ACTIVATION (SERVER-VERIFIED ATOMIC BATCHES) ---

    suspend fun startFreeTrial(): Result<Unit> {
        val user = requireSignedInUser()
        val uid = user.uid
        val deviceId = getOrCreateDeviceFingerprint()
        val now = System.currentTimeMillis()
        return try {
            ensureUserAndDeviceRegistered()
            val configSnap = db.collection("appConfig").document("global").get().await()
            val config = configSnap.toObject(GlobalAppConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Trial policy has not been configured by the administrator yet."))
            if (!config.trialEnabled) {
                return Result.failure(IllegalStateException("Free trials are currently disabled by the Super Admin."))
            }
            if (config.trialEligibilityMode == TrialEligibilityMode.ADMIN_INVITE_ONLY.name) {
                return Result.failure(IllegalStateException("Trials are currently by Super Admin assignment only."))
            }
            if (config.trialEligibilityMode == TrialEligibilityMode.VERIFIED_ONLY.name && !user.isEmailVerified) {
                return Result.failure(IllegalStateException("Verified Google email required for trial access."))
            }

            val lockRef = db.collection("trialAbuseLocks").document(deviceId)
            if (lockRef.get().await().exists()) {
                return Result.failure(SecurityException("Trial already claimed on this device. Repeat trial abuse is blocked."))
            }
            val userRef = db.collection("registeredUsers").document(uid)
            val userRecord = userRef.get().await().toObject(RegisteredUserRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("User registration missing."))
            if (userRecord.trialUsed) {
                return Result.failure(SecurityException("Free trial already used on this account."))
            }

            val trialDays = config.trialDurationDays.coerceIn(1, 90)
            val expiresAt = now + trialDays * DAY_IN_MILLIS

            val batch = db.batch()
            batch.set(
                lockRef,
                mapOf(
                    "deviceId" to deviceId,
                    "firstUserId" to uid,
                    "lockedAtMillis" to now,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userRef,
                mapOf(
                    "entitlementType" to "TRIAL",
                    "licenseStatus" to "TRIAL_ACTIVE",
                    "trialStartedAtMillis" to now,
                    "trialExpiresAtMillis" to expiresAt,
                    "trialUsed" to true,
                    "entitlementExpiresAtMillis" to expiresAt,
                    "primaryDeviceId" to deviceId,
                    "lastSeenAtMillis" to now,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "registeredUsers/$uid | trialAbuseLocks/$deviceId")
            Result.failure(e)
        }
    }

    suspend fun activateLicenseKey(rawKey: String): Result<LicenseRecord> {
        val user = requireSignedInUser()
        val uid = user.uid
        val email = user.email.orEmpty()
        val key = rawKey.trim().uppercase()
        if (!key.matches(Regex("^[a-zA-Z0-9_\\-]{10,48}$"))) {
            return Result.failure(IllegalArgumentException("Invalid license key format."))
        }
        val deviceId = getOrCreateDeviceFingerprint()
        val now = System.currentTimeMillis()
        val licPath = "licenses/$key"

        return try {
            ensureUserAndDeviceRegistered()
            val licRef = db.collection("licenses").document(key)
            val snap = licRef.get().await()
            val lic = snap.toObject(LicenseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalArgumentException("License key not found on server."))

            if (lic.status != LicenseStatus.ACTIVE.name) {
                return Result.failure(SecurityException("License cannot be activated (status: ${lic.status})."))
            }
            if (!lic.lifetime && lic.expiresAtMillis in 1..now) {
                return Result.failure(SecurityException("This license key has already expired."))
            }
            val expectedSig = LicenseCrypto.computeLicenseSignature(
                lic.licenseKey,
                lic.planType,
                lic.durationDays,
                lic.lifetime,
                lic.expiresAtMillis,
                lic.createdBy
            )
            if (lic.signature != expectedSig) {
                return Result.failure(SecurityException("Server license signature verification failed."))
            }
            if (lic.assignedUserId.isNotBlank() && lic.assignedUserId != uid) {
                return Result.failure(SecurityException("License is assigned to another user account."))
            }
            if (lic.boundDeviceId.isNotBlank() && lic.boundDeviceId != deviceId) {
                return Result.failure(SecurityException("License is already bound to another device (${lic.boundDeviceId.take(10)}...)."))
            }

            val userRef = db.collection("registeredUsers").document(uid)
            val devRef = db.collection("registeredDevices").document("${uid}_$deviceId".take(128))
            val historyId = "act_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val historyRef = licRef.collection("history").document(historyId)

            val batch = db.batch()
            batch.update(
                licRef,
                mapOf(
                    "assignedUserId" to uid,
                    "assignedEmail" to email.take(180),
                    "boundDeviceId" to deviceId,
                    "activatedAtMillis" to if (lic.activatedAtMillis > 0L) lic.activatedAtMillis else now,
                    "lastVerifiedAtMillis" to now,
                    "activationCount" to (lic.activationCount + 1),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userRef,
                mapOf(
                    "activeLicenseKey" to key,
                    "entitlementType" to "LICENSED",
                    "licenseStatus" to "ACTIVE",
                    "entitlementExpiresAtMillis" to lic.expiresAtMillis,
                    "lifetimeLicensed" to lic.lifetime,
                    "primaryDeviceId" to deviceId,
                    "lastSeenAtMillis" to now,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                historyRef,
                mapOf(
                    "action" to "ACTIVATED",
                    "actorUid" to uid,
                    "actorEmail" to email.take(180),
                    "deviceId" to deviceId,
                    "details" to "Activated on ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            runCatching {
                devRef.update(
                    mapOf(
                        "boundLicenseKey" to key,
                        "lastActiveAtMillis" to now,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val updatedLic = licRef.get().await().toObject(LicenseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: lic
            Result.success(updatedLic)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, licPath)
            Result.failure(e)
        }
    }

    // --- SUPER ADMIN REAL-TIME STREAMS ---

    fun observeAllUsers(): Flow<List<RegisteredUserRecord>> = observeAdminCollection("registeredUsers", "lastSeenAtMillis")
    fun observeAllDevices(): Flow<List<RegisteredDeviceRecord>> = observeAdminCollection("registeredDevices", "lastActiveAtMillis")
    fun observeAllLicenses(): Flow<List<LicenseRecord>> = observeAdminCollection("licenses", "createdAt")
    fun observeTrialAbuseLocks(): Flow<List<TrialAbuseLockRecord>> = observeAdminCollection("trialAbuseLocks", "lockedAtMillis")
    fun observeAdminAuditLogs(): Flow<List<AdminAuditLogRecord>> = observeAdminCollection("adminAuditLogs", "createdAt", limit = 100)

    private inline fun <reified T> observeAdminCollection(
        collection: String,
        orderByField: String,
        limit: Long = 200
    ): Flow<List<T>> = flow {
        emitAll(
            db.collection(collection)
                .orderBy(orderByField, Query.Direction.DESCENDING)
                .limit(limit)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error as Exception, OperationType.LIST, collection)
                    emit(emptyList())
                }
        )
    }

    suspend fun fetchLicenseHistory(licenseKey: String): Result<List<LicenseHistoryEvent>> {
        val path = "licenses/$licenseKey/history"
        return try {
            val snap = db.collection("licenses").document(licenseKey).collection("history")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .get()
                .await()
            Result.success(snap.toObjects(LicenseHistoryEvent::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    // --- SUPER ADMIN MUTATIONS ---

    suspend fun generateLicense(
        plan: LicensePlanType,
        customDays: Int? = null,
        customExpiresAtMillis: Long? = null,
        assignToUser: RegisteredUserRecord? = null,
        notes: String = ""
    ): Result<LicenseRecord> {
        return try {
            val admin = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) {
                return Result.failure(SecurityException("Unauthorized: Super Admin role required."))
            }
            val now = System.currentTimeMillis()
            val durationDays = when {
                plan.lifetime -> 0
                plan == LicensePlanType.CUSTOM && customExpiresAtMillis != null && customExpiresAtMillis > now -> {
                    (((customExpiresAtMillis - now) / DAY_IN_MILLIS).toInt() + 1).coerceIn(1, 36500)
                }
                plan == LicensePlanType.CUSTOM -> (customDays ?: 30).coerceIn(1, 36500)
                else -> plan.defaultDays
            }
            val expiresAtMillis = when {
                plan.lifetime -> 0L
                plan == LicensePlanType.CUSTOM && customExpiresAtMillis != null && customExpiresAtMillis > now -> customExpiresAtMillis
                else -> now + durationDays * DAY_IN_MILLIS
            }

            val key = LicenseCrypto.generateLicenseKey(plan)
            val createdBy = (admin.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180)
            val signature = LicenseCrypto.computeLicenseSignature(
                licenseKey = key,
                planType = plan.code,
                durationDays = durationDays,
                lifetime = plan.lifetime,
                expiresAtMillis = expiresAtMillis,
                createdBy = createdBy
            )

            val assignedUid = assignToUser?.userId.orEmpty().take(128)
            val assignedEmail = assignToUser?.email.orEmpty().take(180)

            val licRef = db.collection("licenses").document(key)
            val batch = db.batch()
            batch.set(
                licRef,
                mapOf(
                    "licenseKey" to key,
                    "planType" to plan.code,
                    "durationDays" to durationDays,
                    "lifetime" to plan.lifetime,
                    "status" to LicenseStatus.ACTIVE.name,
                    "assignedUserId" to assignedUid,
                    "assignedEmail" to assignedEmail,
                    "boundDeviceId" to "",
                    "expiresAtMillis" to expiresAtMillis,
                    "activatedAtMillis" to 0L,
                    "lastVerifiedAtMillis" to 0L,
                    "activationCount" to 0,
                    "notes" to notes.trim().take(500),
                    "signature" to signature,
                    "createdBy" to createdBy,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val eventId = "gen_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            batch.set(
                licRef.collection("history").document(eventId),
                mapOf(
                    "action" to "GENERATED",
                    "actorUid" to admin.uid,
                    "actorEmail" to createdBy,
                    "deviceId" to "",
                    "details" to "Plan ${plan.label}${if (assignedEmail.isNotBlank()) " assigned to $assignedEmail" else ""}",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            if (assignToUser != null) {
                batch.update(
                    db.collection("registeredUsers").document(assignToUser.userId),
                    mapOf(
                        "activeLicenseKey" to key,
                        "entitlementType" to "LICENSED",
                        "licenseStatus" to "ACTIVE",
                        "entitlementExpiresAtMillis" to expiresAtMillis,
                        "lifetimeLicensed" to plan.lifetime,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()

            writeAuditLog(
                "LICENSE_GENERATED",
                "LICENSE",
                key,
                "Generated ${plan.label} (${if (plan.lifetime) "Lifetime" else "${durationDays}d"})${if (assignedEmail.isNotBlank()) " for $assignedEmail" else ""}",
                "INFO"
            )
            val created = licRef.get().await().toObject(LicenseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)!!
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "licenses")
            Result.failure(e)
        }
    }

    suspend fun updateLicenseLifecycle(
        license: LicenseRecord,
        newStatus: LicenseStatus,
        unbindDevice: Boolean = false
    ): Result<Unit> {
        return try {
            val admin = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) {
                return Result.failure(SecurityException("Unauthorized."))
            }
            val adminEmail = (admin.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180)
            val licRef = db.collection("licenses").document(license.licenseKey)
            val newDeviceId = if (unbindDevice) "" else license.boundDeviceId
            val batch = db.batch()
            batch.update(
                licRef,
                mapOf(
                    "status" to newStatus.name,
                    "boundDeviceId" to newDeviceId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val evId = "evt_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            batch.set(
                licRef.collection("history").document(evId),
                mapOf(
                    "action" to "STATUS_${newStatus.name}",
                    "actorUid" to admin.uid,
                    "actorEmail" to adminEmail,
                    "deviceId" to newDeviceId,
                    "details" to "Updated status ${license.status} -> ${newStatus.name}${if (unbindDevice) " (device unbound)" else ""}",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            if (license.assignedUserId.isNotBlank()) {
                val mappedUserLicStatus = when (newStatus) {
                    LicenseStatus.ACTIVE -> "ACTIVE"
                    LicenseStatus.EXPIRED -> "EXPIRED"
                    LicenseStatus.SUSPENDED -> "SUSPENDED"
                    LicenseStatus.REVOKED, LicenseStatus.DEACTIVATED -> "REVOKED"
                }
                batch.update(
                    db.collection("registeredUsers").document(license.assignedUserId),
                    mapOf(
                        "licenseStatus" to mappedUserLicStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            writeAuditLog(
                "LICENSE_${newStatus.name}",
                "LICENSE",
                license.licenseKey,
                "Status changed to ${newStatus.name}${if (unbindDevice) " + unbound device" else ""}",
                if (newStatus == LicenseStatus.REVOKED || newStatus == LicenseStatus.SUSPENDED) "WARN" else "INFO"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "licenses/${license.licenseKey}")
            Result.failure(e)
        }
    }

    suspend fun assignLicenseToUser(license: LicenseRecord, user: RegisteredUserRecord): Result<Unit> {
        return try {
            val admin = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            val adminEmail = (admin.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180)
            val licRef = db.collection("licenses").document(license.licenseKey)
            val batch = db.batch()
            batch.update(
                licRef,
                mapOf(
                    "assignedUserId" to user.userId,
                    "assignedEmail" to user.email.take(180),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                db.collection("registeredUsers").document(user.userId),
                mapOf(
                    "activeLicenseKey" to license.licenseKey,
                    "entitlementType" to "LICENSED",
                    "licenseStatus" to license.status,
                    "entitlementExpiresAtMillis" to license.expiresAtMillis,
                    "lifetimeLicensed" to license.lifetime,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val evId = "assign_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            batch.set(
                licRef.collection("history").document(evId),
                mapOf(
                    "action" to "ASSIGNED",
                    "actorUid" to admin.uid,
                    "actorEmail" to adminEmail,
                    "deviceId" to license.boundDeviceId,
                    "details" to "Assigned to ${user.email}",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            writeAuditLog("LICENSE_ASSIGNED", "LICENSE", license.licenseKey, "Assigned license to ${user.email}", "INFO")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "licenses/${license.licenseKey}")
            Result.failure(e)
        }
    }

    suspend fun convertTrialToPaidLicense(user: RegisteredUserRecord, plan: LicensePlanType, customDays: Int? = null): Result<LicenseRecord> {
        val result = generateLicense(
            plan = plan,
            customDays = customDays,
            assignToUser = user,
            notes = "Converted from Free Trial by Super Admin"
        )
        if (result.isSuccess) {
            writeAuditLog(
                "TRIAL_CONVERTED",
                "USER",
                user.userId,
                "Converted ${user.email} trial to ${plan.label} (${result.getOrNull()?.licenseKey})",
                "INFO"
            )
        }
        return result
    }

    suspend fun setUserAccountStatus(user: RegisteredUserRecord, suspended: Boolean): Result<Unit> {
        return try {
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            val status = if (suspended) "SUSPENDED" else "ACTIVE"
            db.collection("registeredUsers").document(user.userId).update(
                mapOf(
                    "accountStatus" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog(
                if (suspended) "USER_SUSPENDED" else "USER_RESTORED",
                "USER",
                user.userId,
                "${user.email} set to $status",
                if (suspended) "WARN" else "INFO"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "registeredUsers/${user.userId}")
            Result.failure(e)
        }
    }

    suspend fun setDeviceAccessStatus(device: RegisteredDeviceRecord, revoked: Boolean): Result<Unit> {
        return try {
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            val docId = device.id.ifBlank { "${device.userId}_${device.deviceId}" }
            val status = if (revoked) "REVOKED" else "ACTIVE"
            db.collection("registeredDevices").document(docId).update(
                mapOf(
                    "status" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog(
                if (revoked) "DEVICE_REVOKED" else "DEVICE_RESTORED",
                "DEVICE",
                docId,
                "${device.deviceModel} (${device.userEmail}) set to $status",
                if (revoked) "WARN" else "INFO"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "registeredDevices/${device.id}")
            Result.failure(e)
        }
    }

    suspend fun saveGlobalAppConfig(config: GlobalAppConfig, auditAction: String, auditDetails: String): Result<Unit> {
        val path = "appConfig/global"
        return try {
            val admin = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            val adminEmail = (admin.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180)
            val ref = db.collection("appConfig").document("global")
            val payload = mapOf(
                "assistantName" to config.assistantName.trim().ifBlank { "GHOST AI" }.take(40),
                "greetingBanner" to config.greetingBanner.trim().ifBlank { "System Armed • Awaiting Command" }.take(160),
                "defaultWakeWord" to config.defaultWakeWord.trim().ifBlank { "Hey Ghost" }.take(40),
                "personalityPrompt" to config.personalityPrompt.trim().ifBlank { "Deep-voiced, calm, tactical male assistant." }.take(600),
                "maleVoicePitch" to config.maleVoicePitch.coerceIn(0.55, 0.90),
                "maleVoiceRate" to config.maleVoiceRate.coerceIn(0.70, 1.30),
                "appTagline" to config.appTagline.trim().ifBlank { "YOUR PERSONAL AI ASSISTANT" }.take(100),
                "splashHeadline" to config.splashHeadline.trim().ifBlank { "GHOST AI" }.take(80),
                "splashSubtitle" to config.splashSubtitle.trim().ifBlank { "PERSONAL AI OPERATING SYSTEM" }.take(100),
                "allowUserAssistantRename" to config.allowUserAssistantRename,
                "trialEnabled" to config.trialEnabled,
                "trialDurationDays" to config.trialDurationDays.coerceIn(1, 90),
                "trialEligibilityMode" to config.trialEligibilityMode,
                "updatedBy" to adminEmail,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (ref.get().await().exists()) {
                ref.update(payload).await()
            } else {
                ref.set(payload).await()
            }
            writeAuditLog(auditAction, "APP_CONFIG", "global", auditDetails, "INFO")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun publishApkRelease(
        versionName: String,
        versionCode: Int,
        releaseNotes: String,
        buildStatus: ReleaseBuildStatus,
        downloadUrl: String,
        signingStatus: String
    ): Result<ApkReleaseRecord> {
        return try {
            val admin = requireSignedInUser()
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            val adminEmail = (admin.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180)
            val id = "rel_v${versionName.replace(Regex("[^a-zA-Z0-9]"), "_")}_c${versionCode}_${System.currentTimeMillis() % 10000}".take(120)
            val ref = db.collection("apkReleases").document(id)
            val now = System.currentTimeMillis()
            ref.set(
                mapOf(
                    "versionName" to versionName.trim().ifBlank { BuildConfig.VERSION_NAME }.take(32),
                    "versionCode" to versionCode.coerceAtLeast(1),
                    "releaseNotes" to releaseNotes.trim().ifBlank { "GHOST AI release" }.take(4000),
                    "buildStatus" to buildStatus.name,
                    "downloadUrl" to downloadUrl.trim().take(500),
                    "signingStatus" to signingStatus.trim().ifBlank { "Signed APK" }.take(120),
                    "minAndroidSdk" to BuildConfig.VERSION_CODE.coerceAtLeast(24).let { 24 },
                    "releasedAtMillis" to now,
                    "publishedBy" to adminEmail,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog(
                "APK_RELEASE_RECORDED",
                "APK_RELEASE",
                id,
                "v$versionName ($versionCode) [${buildStatus.name}]",
                "INFO"
            )
            val created = ref.get().await().toObject(ApkReleaseRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)!!
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "apkReleases")
            Result.failure(e)
        }
    }

    suspend fun clearTrialAbuseLock(deviceId: String): Result<Unit> {
        return try {
            if (!isCurrentUserVerifiedSuperAdmin()) return Result.failure(SecurityException("Unauthorized."))
            db.collection("trialAbuseLocks").document(deviceId).delete().await()
            writeAuditLog("TRIAL_LOCK_CLEARED", "TRIAL_LOCK", deviceId, "Admin reset hardware trial lock for $deviceId", "WARN")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "trialAbuseLocks/$deviceId")
            Result.failure(e)
        }
    }

    private suspend fun writeAuditLog(
        action: String,
        targetType: String,
        targetId: String,
        details: String,
        severity: String
    ) {
        val user = auth.currentUser ?: return
        val logId = "log_${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
        runCatching {
            db.collection("adminAuditLogs").document(logId).set(
                mapOf(
                    "actorUid" to user.uid,
                    "actorEmail" to (user.email ?: INITIAL_SUPER_ADMIN_EMAIL).take(180),
                    "action" to action.take(80),
                    "targetType" to targetType.take(60),
                    "targetId" to targetId.take(128),
                    "details" to details.take(1000),
                    "severity" to severity,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }
}
