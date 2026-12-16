package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.admin.*
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AdminAuthUiState {
    data object Checking : AdminAuthUiState
    data class Unauthorized(val reason: String) : AdminAuthUiState
    data object FirstTimeSetup : AdminAuthUiState
    data class PasswordRequired(val email: String, val failedAttempts: Int, val lockoutUntilMillis: Long) : AdminAuthUiState
    data class Unlocked(val adminEmail: String) : AdminAuthUiState
}

class GhostAdminViewModel(
    private val appContext: Context,
    private val userId: String
) : ViewModel() {

    val repo = GhostAdminRepository(appContext)
    val deviceFingerprint: String = repo.getOrCreateDeviceFingerprint()

    val globalConfig: StateFlow<GlobalAppConfig> = repo.observeGlobalAppConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GlobalAppConfig())

    val currentUserRecord: StateFlow<RegisteredUserRecord?> = repo.observeCurrentUserRecord(userId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val currentDeviceRecord: StateFlow<RegisteredDeviceRecord?> = repo.observeCurrentDeviceRecord(userId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val apkReleases: StateFlow<List<ApkReleaseRecord>> = repo.observeApkReleases()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isVerifiedAdmin = MutableStateFlow(false)
    val isVerifiedAdmin: StateFlow<Boolean> = _isVerifiedAdmin.asStateFlow()

    val effectiveEntitlement: StateFlow<EffectiveEntitlement> = combine(
        _isVerifiedAdmin,
        currentUserRecord,
        currentDeviceRecord,
        globalConfig
    ) { adminVerified, userRec, devRec, config ->
        val user = Firebase.auth.currentUser
        EntitlementEvaluator.evaluate(
            userEmail = user?.email,
            isVerifiedAdmin = adminVerified,
            userRecord = userRec,
            deviceRecord = devRec,
            globalConfig = config,
            isEmailVerified = user?.isEmailVerified == true
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        EntitlementEvaluator.evaluate(
            userEmail = Firebase.auth.currentUser?.email,
            isVerifiedAdmin = false,
            userRecord = null,
            deviceRecord = null,
            globalConfig = GlobalAppConfig(),
            isEmailVerified = Firebase.auth.currentUser?.isEmailVerified == true
        )
    )

    private val _adminAuthState = MutableStateFlow<AdminAuthUiState>(AdminAuthUiState.Checking)
    val adminAuthState: StateFlow<AdminAuthUiState> = _adminAuthState.asStateFlow()

    private val _allUsers = MutableStateFlow<List<RegisteredUserRecord>>(emptyList())
    val allUsers: StateFlow<List<RegisteredUserRecord>> = _allUsers.asStateFlow()

    private val _allDevices = MutableStateFlow<List<RegisteredDeviceRecord>>(emptyList())
    val allDevices: StateFlow<List<RegisteredDeviceRecord>> = _allDevices.asStateFlow()

    private val _allLicenses = MutableStateFlow<List<LicenseRecord>>(emptyList())
    val allLicenses: StateFlow<List<LicenseRecord>> = _allLicenses.asStateFlow()

    private val _trialAbuseLocks = MutableStateFlow<List<TrialAbuseLockRecord>>(emptyList())
    val trialAbuseLocks: StateFlow<List<TrialAbuseLockRecord>> = _trialAbuseLocks.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<AdminAuditLogRecord>>(emptyList())
    val auditLogs: StateFlow<List<AdminAuditLogRecord>> = _auditLogs.asStateFlow()

    private val _selectedLicenseHistory = MutableStateFlow<List<LicenseHistoryEvent>>(emptyList())
    val selectedLicenseHistory: StateFlow<List<LicenseHistoryEvent>> = _selectedLicenseHistory.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _initialSyncDone = MutableStateFlow(false)
    val initialSyncDone: StateFlow<Boolean> = _initialSyncDone.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var adminStreamsJob: Job? = null

    init {
        viewModelScope.launch {
            _isVerifiedAdmin.value = repo.isCurrentUserVerifiedSuperAdmin()
            repo.ensureUserAndDeviceRegistered()
            _initialSyncDone.value = true
        }
    }

    fun clearMessages() {
        _bannerMessage.value = null
        _errorMessage.value = null
    }

    fun startFreeTrial() {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.startFreeTrial()
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "Free trial activated and bound to this device."
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Failed to start trial."
            }
        }
    }

    fun activateLicenseKey(key: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.activateLicenseKey(key)
            _isBusy.value = false
            res.onSuccess { lic ->
                _bannerMessage.value = "License ${lic.licenseKey} verified & bound to this device."
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "License activation failed."
            }
        }
    }

    fun checkAdminPortalAccess() {
        viewModelScope.launch {
            if (_adminAuthState.value is AdminAuthUiState.Unlocked) return@launch
            _adminAuthState.value = AdminAuthUiState.Checking
            val user = Firebase.auth.currentUser
            if (user == null) {
                _adminAuthState.value = AdminAuthUiState.Unauthorized("Sign in with Google first as $INITIAL_SUPER_ADMIN_EMAIL.")
                return@launch
            }
            val eligible = repo.isCurrentUserVerifiedSuperAdmin()
            _isVerifiedAdmin.value = eligible
            if (!eligible) {
                repo.logUnauthorizedAdminAttempt("Unauthorized user ${user.email ?: user.uid} opened Super Admin Portal")
                _adminAuthState.value = AdminAuthUiState.Unauthorized(
                    "Access Denied: ${user.email ?: "Current account"} is not an authorized Super Admin. Attempt has been audited."
                )
                return@launch
            }
            repo.fetchAdminVault()
                .onSuccess { vault ->
                    if (vault == null) {
                        _adminAuthState.value = AdminAuthUiState.FirstTimeSetup
                    } else {
                        _adminAuthState.value = AdminAuthUiState.PasswordRequired(
                            email = user.email ?: INITIAL_SUPER_ADMIN_EMAIL,
                            failedAttempts = vault.failedAttempts,
                            lockoutUntilMillis = vault.lockoutUntilMillis
                        )
                    }
                }
                .onFailure { err ->
                    _adminAuthState.value = AdminAuthUiState.Unauthorized(err.localizedMessage ?: "Failed to verify Super Admin vault.")
                }
        }
    }

    fun setupInitialAdminPassword(password: String, confirm: String) {
        if (password != confirm) {
            _errorMessage.value = "Passwords do not match."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.setupInitialAdminVault(password)
            _isBusy.value = false
            res.onSuccess { vault ->
                _adminAuthState.value = AdminAuthUiState.Unlocked(vault.ownerEmail)
                _bannerMessage.value = "Super Admin Vault configured securely."
                startAdminStreams()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Setup failed."
            }
        }
    }

    fun loginSuperAdmin(email: String, password: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.loginAdminWithPassword(email, password)
            _isBusy.value = false
            res.onSuccess {
                _adminAuthState.value = AdminAuthUiState.Unlocked(Firebase.auth.currentUser?.email ?: INITIAL_SUPER_ADMIN_EMAIL)
                _bannerMessage.value = "Super Admin session unlocked."
                startAdminStreams()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Authentication failed."
                val vault = repo.fetchAdminVault().getOrNull()
                if (vault != null) {
                    _adminAuthState.value = AdminAuthUiState.PasswordRequired(
                        email = Firebase.auth.currentUser?.email ?: INITIAL_SUPER_ADMIN_EMAIL,
                        failedAttempts = vault.failedAttempts,
                        lockoutUntilMillis = vault.lockoutUntilMillis
                    )
                }
            }
        }
    }

    fun changeAdminPassword(currentPassword: String, newPassword: String, confirmPassword: String) {
        if (newPassword != confirmPassword) {
            _errorMessage.value = "New passwords do not match."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.changeAdminPassword(currentPassword, newPassword)
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "Super Admin password rotated successfully."
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Password change failed."
            }
        }
    }

    fun resetAdminPasswordAfterReauth(newPassword: String, confirmPassword: String) {
        if (newPassword != confirmPassword) {
            _errorMessage.value = "Passwords do not match."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repo.resetAdminPasswordAfterReauth(newPassword)
            _isBusy.value = false
            res.onSuccess {
                _adminAuthState.value = AdminAuthUiState.Unlocked(Firebase.auth.currentUser?.email ?: INITIAL_SUPER_ADMIN_EMAIL)
                _bannerMessage.value = "Super Admin password reset & unlocked."
                startAdminStreams()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Password reset failed."
            }
        }
    }

    fun logoutAdmin() {
        viewModelScope.launch {
            adminStreamsJob?.cancel()
            adminStreamsJob = null
            repo.recordAdminLogout()
            _adminAuthState.value = AdminAuthUiState.Checking
            _bannerMessage.value = "Super Admin session locked."
        }
    }

    private fun startAdminStreams() {
        adminStreamsJob?.cancel()
        adminStreamsJob = viewModelScope.launch {
            launch { repo.observeAllUsers().collect { _allUsers.value = it } }
            launch { repo.observeAllDevices().collect { _allDevices.value = it } }
            launch { repo.observeAllLicenses().collect { _allLicenses.value = it } }
            launch { repo.observeTrialAbuseLocks().collect { _trialAbuseLocks.value = it } }
            launch { repo.observeAdminAuditLogs().collect { _auditLogs.value = it } }
        }
    }

    fun generateLicense(
        plan: LicensePlanType,
        customDays: Int?,
        customExpiresAtMillis: Long?,
        assignToUser: RegisteredUserRecord?,
        notes: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.generateLicense(plan, customDays, customExpiresAtMillis, assignToUser, notes)
            _isBusy.value = false
            res.onSuccess { lic ->
                _bannerMessage.value = "Generated license: ${lic.licenseKey}"
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Failed to generate license."
            }
        }
    }

    fun updateLicenseLifecycle(license: LicenseRecord, status: LicenseStatus, unbindDevice: Boolean = false) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.updateLicenseLifecycle(license, status, unbindDevice)
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "${license.licenseKey} -> ${status.name}"
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "License update failed."
            }
        }
    }

    fun assignLicenseToUser(license: LicenseRecord, user: RegisteredUserRecord) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.assignLicenseToUser(license, user)
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "Assigned ${license.licenseKey} to ${user.email}"
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Assignment failed."
            }
        }
    }

    fun loadLicenseHistory(licenseKey: String) {
        viewModelScope.launch {
            repo.fetchLicenseHistory(licenseKey)
                .onSuccess { _selectedLicenseHistory.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun exportLicensesCsvToUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val csv = LicenseCsvExporter.toCsv(_allLicenses.value)
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    }
                }
                _bannerMessage.value = "Exported ${_allLicenses.value.size} license records."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errorMessage.value = "CSV export failed: ${e.localizedMessage}"
            }
        }
    }

    fun convertTrialToPaid(user: RegisteredUserRecord, plan: LicensePlanType, customDays: Int? = null) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.convertTrialToPaidLicense(user, plan, customDays)
            _isBusy.value = false
            res.onSuccess { lic ->
                _bannerMessage.value = "Converted ${user.email} to ${plan.label} (${lic.licenseKey})"
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Conversion failed."
            }
        }
    }

    fun setUserSuspended(user: RegisteredUserRecord, suspended: Boolean) {
        viewModelScope.launch {
            repo.setUserAccountStatus(user, suspended)
                .onSuccess { _bannerMessage.value = "${user.email} ${if (suspended) "suspended" else "restored"}." }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun setDeviceRevoked(device: RegisteredDeviceRecord, revoked: Boolean) {
        viewModelScope.launch {
            repo.setDeviceAccessStatus(device, revoked)
                .onSuccess { _bannerMessage.value = "${device.deviceModel} ${if (revoked) "revoked" else "restored"}." }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun clearTrialAbuseLock(deviceId: String) {
        viewModelScope.launch {
            repo.clearTrialAbuseLock(deviceId)
                .onSuccess { _bannerMessage.value = "Cleared trial hardware lock $deviceId" }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun saveTrialPolicy(enabled: Boolean, durationDays: Int, eligibilityMode: TrialEligibilityMode) {
        viewModelScope.launch {
            _isBusy.value = true
            val updated = globalConfig.value.copy(
                trialEnabled = enabled,
                trialDurationDays = durationDays.coerceIn(1, 90),
                trialEligibilityMode = eligibilityMode.name
            )
            val res = repo.saveGlobalAppConfig(
                updated,
                "TRIAL_POLICY_UPDATED",
                "Trial=${if (enabled) "ON" else "OFF"}, Days=$durationDays, Mode=${eligibilityMode.name}"
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Trial policy saved." }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun saveCustomIdentity(updated: GlobalAppConfig) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.saveGlobalAppConfig(
                updated,
                "GHOST_IDENTITY_UPDATED",
                "Updated Ghost Identity (${updated.assistantName}, wake='${updated.defaultWakeWord}')"
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Custom Ghost Identity saved & live." }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun publishApkRelease(
        versionName: String,
        versionCode: Int,
        releaseNotes: String,
        buildStatus: ReleaseBuildStatus,
        downloadUrl: String,
        signingStatus: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.publishApkRelease(versionName, versionCode, releaseNotes, buildStatus, downloadUrl, signingStatus)
            _isBusy.value = false
            res.onSuccess { rel ->
                _bannerMessage.value = "Published release v${rel.versionName} (${rel.versionCode})."
            }.onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    override fun onCleared() {
        adminStreamsJob?.cancel()
        super.onCleared()
    }
}
