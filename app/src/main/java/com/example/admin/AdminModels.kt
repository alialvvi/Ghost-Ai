package com.example.admin

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

const val INITIAL_SUPER_ADMIN_EMAIL = "alialvvi28@gmail.com"
const val MAX_ADMIN_LOGIN_ATTEMPTS = 5
const val ADMIN_LOCKOUT_MILLIS = 5 * 60 * 1000L // 5 minutes rate-limit window
const val DAY_IN_MILLIS = 86_400_000L

enum class LicensePlanType(
    val code: String,
    val label: String,
    val defaultDays: Int,
    val lifetime: Boolean,
    val shortBadge: String
) {
    SEVEN_DAYS("7_DAYS", "7-Day License", 7, false, "7D"),
    FIFTEEN_DAYS("15_DAYS", "15-Day License", 15, false, "15D"),
    THIRTY_DAYS("30_DAYS", "30-Day License", 30, false, "30D"),
    NINETY_DAYS("90_DAYS", "90-Day License", 90, false, "90D"),
    ONE_EIGHTY_DAYS("180_DAYS", "180-Day License", 180, false, "180D"),
    THREE_SIXTY_FIVE_DAYS("365_DAYS", "365-Day License", 365, false, "365D"),
    LIFETIME("LIFETIME", "Lifetime License", 0, true, "LIFE"),
    CUSTOM("CUSTOM", "Custom Expiry Date", 30, false, "CUST");

    companion object {
        fun fromCode(raw: String): LicensePlanType =
            entries.firstOrNull { it.code == raw } ?: CUSTOM
    }
}

enum class LicenseStatus {
    ACTIVE,
    EXPIRED,
    SUSPENDED,
    REVOKED,
    DEACTIVATED;

    companion object {
        fun fromRaw(raw: String): LicenseStatus =
            entries.firstOrNull { it.name == raw } ?: DEACTIVATED
    }
}

enum class TrialEligibilityMode(val label: String) {
    ALL_NEW_USERS("All New Google Accounts"),
    VERIFIED_ONLY("Verified Google Accounts Only"),
    ADMIN_INVITE_ONLY("Admin Grant / Invite Only");

    companion object {
        fun fromRaw(raw: String): TrialEligibilityMode =
            entries.firstOrNull { it.name == raw } ?: ALL_NEW_USERS
    }
}

enum class ReleaseBuildStatus {
    PUBLISHED,
    STAGED,
    ARCHIVED,
    BUILDING;

    companion object {
        fun fromRaw(raw: String): ReleaseBuildStatus =
            entries.firstOrNull { it.name == raw } ?: STAGED
    }
}

@Keep
@IgnoreExtraProperties
data class AdminMember(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val role: String = "SUPER_ADMIN",
    val active: Boolean = true,
    val addedBy: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AdminSecurityVault(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val ownerEmail: String = "",
    val saltBase64: String = "",
    val verifierHashBase64: String = "",
    val algorithm: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = 120_000,
    val failedAttempts: Int = 0,
    val lockoutUntilMillis: Long = 0L,
    val passwordVersion: Int = 1,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RegisteredUserRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val accountStatus: String = "ACTIVE",
    val entitlementType: String = "NONE",
    val activeLicenseKey: String? = null,
    val licenseStatus: String = "NONE",
    val trialStartedAtMillis: Long = 0L,
    val trialExpiresAtMillis: Long = 0L,
    val trialUsed: Boolean = false,
    val entitlementExpiresAtMillis: Long = 0L,
    val lifetimeLicensed: Boolean = false,
    val primaryDeviceId: String = "",
    val lastSeenAtMillis: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RegisteredDeviceRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val userEmail: String = "",
    val deviceId: String = "",
    val deviceModel: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 29,
    val appVersion: String = "1.0",
    val status: String = "ACTIVE",
    val boundLicenseKey: String = "",
    val lastActiveAtMillis: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LicenseRecord(
    @DocumentId val id: String = "",
    val licenseKey: String = "",
    val planType: String = LicensePlanType.THIRTY_DAYS.code,
    val durationDays: Int = 30,
    val lifetime: Boolean = false,
    val status: String = LicenseStatus.ACTIVE.name,
    val assignedUserId: String = "",
    val assignedEmail: String = "",
    val boundDeviceId: String = "",
    val expiresAtMillis: Long = 0L,
    val activatedAtMillis: Long = 0L,
    val lastVerifiedAtMillis: Long = 0L,
    val activationCount: Int = 0,
    val notes: String = "",
    val signature: String = "",
    val createdBy: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LicenseHistoryEvent(
    @DocumentId val id: String = "",
    val action: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val deviceId: String = "",
    val details: String = "",
    val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TrialAbuseLockRecord(
    @DocumentId val id: String = "",
    val deviceId: String = "",
    val firstUserId: String = "",
    val lockedAtMillis: Long = 0L,
    val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class GlobalAppConfig(
    @DocumentId val id: String = "",
    val assistantName: String = "GHOST AI",
    val greetingBanner: String = "System Armed • Awaiting Command",
    val defaultWakeWord: String = "Hey Ghost",
    val personalityPrompt: String = "Deep-voiced, calm, tactical, futuristic male personal AI assistant.",
    val maleVoicePitch: Double = 0.72,
    val maleVoiceRate: Double = 0.94,
    val appTagline: String = "YOUR PERSONAL AI ASSISTANT",
    val splashHeadline: String = "GHOST AI",
    val splashSubtitle: String = "PERSONAL AI OPERATING SYSTEM",
    val allowUserAssistantRename: Boolean = true,
    val trialEnabled: Boolean = true,
    val trialDurationDays: Int = 7,
    val trialEligibilityMode: String = TrialEligibilityMode.ALL_NEW_USERS.name,
    val updatedBy: String = INITIAL_SUPER_ADMIN_EMAIL,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ApkReleaseRecord(
    @DocumentId val id: String = "",
    val versionName: String = "1.0",
    val versionCode: Int = 1,
    val releaseNotes: String = "",
    val buildStatus: String = ReleaseBuildStatus.PUBLISHED.name,
    val downloadUrl: String = "",
    val signingStatus: String = "Signed APK",
    val minAndroidSdk: Int = 24,
    val releasedAtMillis: Long = 0L,
    val publishedBy: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AdminAuditLogRecord(
    @DocumentId val id: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val action: String = "",
    val targetType: String = "",
    val targetId: String = "",
    val details: String = "",
    val severity: String = "INFO",
    val createdAt: Timestamp? = null
)

enum class EntitlementStatus {
    SUPER_ADMIN,
    LICENSED,
    TRIAL_ACTIVE,
    TRIAL_EXPIRED,
    LICENSE_EXPIRED,
    SUSPENDED,
    DEVICE_REVOKED,
    UNLICENSED
}

data class EffectiveEntitlement(
    val status: EntitlementStatus,
    val hasAppAccess: Boolean,
    val headline: String,
    val detail: String,
    val expiresAtMillis: Long,
    val lifetime: Boolean,
    val licenseKey: String? = null
)

object EntitlementEvaluator {
    fun evaluate(
        userEmail: String?,
        isVerifiedAdmin: Boolean,
        userRecord: RegisteredUserRecord?,
        deviceRecord: RegisteredDeviceRecord?,
        globalConfig: GlobalAppConfig,
        nowMillis: Long = System.currentTimeMillis(),
        isEmailVerified: Boolean = true
    ): EffectiveEntitlement {
        if (isEmailVerified && (isVerifiedAdmin || (!userEmail.isNullOrBlank() && userEmail.equals(INITIAL_SUPER_ADMIN_EMAIL, ignoreCase = true)))) {
            return EffectiveEntitlement(
                status = EntitlementStatus.SUPER_ADMIN,
                hasAppAccess = true,
                headline = "Super Admin Authorized",
                detail = "Unrestricted administrative and assistant access",
                expiresAtMillis = 0L,
                lifetime = true
            )
        }
        if (userRecord != null && userRecord.accountStatus == "SUSPENDED") {
            return EffectiveEntitlement(
                status = EntitlementStatus.SUSPENDED,
                hasAppAccess = false,
                headline = "Account Suspended",
                detail = "Your account has been suspended by the Super Admin.",
                expiresAtMillis = 0L,
                lifetime = false,
                licenseKey = userRecord.activeLicenseKey
            )
        }
        if (deviceRecord != null && deviceRecord.status == "REVOKED") {
            return EffectiveEntitlement(
                status = EntitlementStatus.DEVICE_REVOKED,
                hasAppAccess = false,
                headline = "Device Access Revoked",
                detail = "This device has been revoked by the Super Admin.",
                expiresAtMillis = 0L,
                lifetime = false,
                licenseKey = userRecord?.activeLicenseKey
            )
        }
        if (userRecord != null && userRecord.entitlementType == "LICENSED") {
            return when {
                userRecord.licenseStatus in listOf("SUSPENDED", "REVOKED") -> EffectiveEntitlement(
                    status = EntitlementStatus.SUSPENDED,
                    hasAppAccess = false,
                    headline = "License ${userRecord.licenseStatus.lowercase().replaceFirstChar { it.uppercase() }}",
                    detail = "License ${userRecord.activeLicenseKey.orEmpty()} is no longer active.",
                    expiresAtMillis = userRecord.entitlementExpiresAtMillis,
                    lifetime = false,
                    licenseKey = userRecord.activeLicenseKey
                )
                userRecord.lifetimeLicensed && userRecord.licenseStatus == "ACTIVE" -> EffectiveEntitlement(
                    status = EntitlementStatus.LICENSED,
                    hasAppAccess = true,
                    headline = "Lifetime License Active",
                    detail = "Key: ${userRecord.activeLicenseKey.orEmpty()}",
                    expiresAtMillis = 0L,
                    lifetime = true,
                    licenseKey = userRecord.activeLicenseKey
                )
                userRecord.licenseStatus == "ACTIVE" && userRecord.entitlementExpiresAtMillis > nowMillis -> EffectiveEntitlement(
                    status = EntitlementStatus.LICENSED,
                    hasAppAccess = true,
                    headline = "Active License",
                    detail = "Key: ${userRecord.activeLicenseKey.orEmpty()}",
                    expiresAtMillis = userRecord.entitlementExpiresAtMillis,
                    lifetime = false,
                    licenseKey = userRecord.activeLicenseKey
                )
                else -> EffectiveEntitlement(
                    status = EntitlementStatus.LICENSE_EXPIRED,
                    hasAppAccess = false,
                    headline = "License Expired",
                    detail = "Activate a new license key to continue using GHOST AI.",
                    expiresAtMillis = userRecord.entitlementExpiresAtMillis,
                    lifetime = false,
                    licenseKey = userRecord.activeLicenseKey
                )
            }
        }
        if (userRecord != null && userRecord.entitlementType == "TRIAL") {
            if (!globalConfig.trialEnabled) {
                return EffectiveEntitlement(
                    status = EntitlementStatus.TRIAL_EXPIRED,
                    hasAppAccess = false,
                    headline = "Trial System Paused",
                    detail = "Trials are disabled by the administrator. Activate a license key to continue.",
                    expiresAtMillis = userRecord.trialExpiresAtMillis,
                    lifetime = false
                )
            }
            return if (userRecord.licenseStatus == "TRIAL_ACTIVE" && userRecord.trialExpiresAtMillis > nowMillis) {
                EffectiveEntitlement(
                    status = EntitlementStatus.TRIAL_ACTIVE,
                    hasAppAccess = true,
                    headline = "Free Trial Active",
                    detail = "Ends in ${((userRecord.trialExpiresAtMillis - nowMillis) / DAY_IN_MILLIS).coerceAtLeast(0L) + 1} day(s)",
                    expiresAtMillis = userRecord.trialExpiresAtMillis,
                    lifetime = false
                )
            } else {
                EffectiveEntitlement(
                    status = EntitlementStatus.TRIAL_EXPIRED,
                    hasAppAccess = false,
                    headline = "Free Trial Expired",
                    detail = "Your trial period has ended. Enter a license key to unlock GHOST AI.",
                    expiresAtMillis = userRecord.trialExpiresAtMillis,
                    lifetime = false
                )
            }
        }
        return EffectiveEntitlement(
            status = EntitlementStatus.UNLICENSED,
            hasAppAccess = false,
            headline = "Activation Required",
            detail = if (globalConfig.trialEnabled) {
                "Start your ${globalConfig.trialDurationDays}-day free trial or activate a license key."
            } else {
                "Enter a Super Admin issued license key to unlock GHOST AI."
            },
            expiresAtMillis = 0L,
            lifetime = false
        )
    }
}

object LicenseCrypto {
    private val random = SecureRandom()
    private const val KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    data class PasswordHashResult(
        val saltHex: String,
        val hashHex: String,
        val iterations: Int
    )

    fun generateLicenseKey(plan: LicensePlanType): String {
        fun chunk(len: Int): String = buildString(len) {
            repeat(len) {
                append(KEY_ALPHABET[random.nextInt(KEY_ALPHABET.length)])
            }
        }
        return "GHOST-${plan.shortBadge}-${chunk(4)}-${chunk(4)}-${chunk(4)}"
    }

    fun computeLicenseSignature(
        licenseKey: String,
        planType: String,
        durationDays: Int,
        lifetime: Boolean,
        expiresAtMillis: Long,
        createdBy: String
    ): String {
        val canonical = "$licenseKey|$planType|$durationDays|$lifetime|$expiresAtMillis|${createdBy.lowercase().trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return toHex(digest).uppercase()
    }

    fun hashDeviceFingerprint(rawSeed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(rawSeed.toByteArray(Charsets.UTF_8))
        return "dev_${toHex(digest).take(32)}"
    }

    fun hashPassword(password: String, existingSaltHex: String? = null, iterations: Int = 120_000): PasswordHashResult {
        val salt = if (existingSaltHex != null) {
            fromHex(existingSaltHex)
        } else {
            ByteArray(16).also { random.nextBytes(it) }
        }
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return PasswordHashResult(
            saltHex = toHex(salt),
            hashHex = toHex(derived),
            iterations = iterations
        )
    }

    fun verifyPassword(password: String, saltHex: String, expectedHashHex: String, iterations: Int): Boolean {
        return try {
            val derived = hashPassword(password, existingSaltHex = saltHex, iterations = iterations)
            MessageDigest.isEqual(
                fromHex(derived.hashHex),
                fromHex(expectedHashHex)
            )
        } catch (_: Exception) {
            false
        }
    }

    fun validateAdminPasswordStrength(password: String): String? {
        if (password.length < 10) return "Password must be at least 10 characters."
        if (!password.any { it.isUpperCase() }) return "Include at least 1 uppercase letter."
        if (!password.any { it.isLowerCase() }) return "Include at least 1 lowercase letter."
        if (!password.any { it.isDigit() }) return "Include at least 1 digit."
        return null
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }
}

object LicenseCsvExporter {
    fun toCsv(licenses: List<LicenseRecord>): String {
        val header = "licenseKey,planType,durationDays,lifetime,status,assignedUserId,assignedEmail,boundDeviceId,expiresAtMillis,activatedAtMillis,activationCount,createdBy,notes"
        val rows = licenses.map { lic ->
            listOf(
                lic.licenseKey,
                lic.planType,
                lic.durationDays.toString(),
                lic.lifetime.toString(),
                lic.status,
                lic.assignedUserId,
                lic.assignedEmail,
                lic.boundDeviceId,
                lic.expiresAtMillis.toString(),
                lic.activatedAtMillis.toString(),
                lic.activationCount.toString(),
                lic.createdBy,
                lic.notes
            ).joinToString(",") { cell ->
                "\"${cell.replace("\"", "\"\"")}\""
            }
        }
        return (listOf(header) + rows).joinToString("\n")
    }
}
