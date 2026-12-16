package com.example

import com.example.admin.*
import org.junit.Assert.*
import org.junit.Test

class GhostCoreTests {

    @Test
    fun adminPasswordHashingAndVerification_succeedsAndRejectsTampering() {
        assertNotNull(LicenseCrypto.validateAdminPasswordStrength("short"))
        assertNotNull(LicenseCrypto.validateAdminPasswordStrength("alllowercase123"))
        assertNotNull(LicenseCrypto.validateAdminPasswordStrength("NoDigitsHere"))
        assertNull(LicenseCrypto.validateAdminPasswordStrength("GhostVault2026Secure"))

        val hashed = LicenseCrypto.hashPassword("GhostVault2026Secure")
        assertTrue(hashed.saltHex.length == 32)
        assertTrue(hashed.hashHex.length == 64)
        assertTrue(
            LicenseCrypto.verifyPassword(
                password = "GhostVault2026Secure",
                saltHex = hashed.saltHex,
                expectedHashHex = hashed.hashHex,
                iterations = hashed.iterations
            )
        )
        assertFalse(
            LicenseCrypto.verifyPassword(
                password = "WrongPassword123",
                saltHex = hashed.saltHex,
                expectedHashHex = hashed.hashHex,
                iterations = hashed.iterations
            )
        )
    }

    @Test
    fun licenseKeyGenerationAndSignatureVerification_coverAllPlans() {
        val seenKeys = mutableSetOf<String>()
        LicensePlanType.entries.forEach { plan ->
            val key = LicenseCrypto.generateLicenseKey(plan)
            assertTrue("Expected GHOST-${plan.shortBadge} prefix, got $key", key.startsWith("GHOST-${plan.shortBadge}-"))
            assertTrue("Key length check failed for $key", key.length >= 20)
            assertTrue("Duplicate key generated: $key", seenKeys.add(key))

            val sig1 = LicenseCrypto.computeLicenseSignature(
                licenseKey = key,
                planType = plan.code,
                durationDays = plan.defaultDays,
                lifetime = plan.lifetime,
                expiresAtMillis = 1_900_000_000_000L,
                createdBy = INITIAL_SUPER_ADMIN_EMAIL
            )
            val sig2 = LicenseCrypto.computeLicenseSignature(
                licenseKey = key,
                planType = plan.code,
                durationDays = plan.defaultDays,
                lifetime = plan.lifetime,
                expiresAtMillis = 1_900_000_000_000L,
                createdBy = "  $INITIAL_SUPER_ADMIN_EMAIL "
            )
            val tampered = LicenseCrypto.computeLicenseSignature(
                licenseKey = key,
                planType = LicensePlanType.LIFETIME.code,
                durationDays = plan.defaultDays,
                lifetime = true,
                expiresAtMillis = 0L,
                createdBy = INITIAL_SUPER_ADMIN_EMAIL
            )
            assertEquals(sig1, sig2)
            assertNotEquals(sig1, tampered)
        }
    }

    @Test
    fun deviceFingerprintHash_isDeterministicAndPrefixed() {
        val fp1 = LicenseCrypto.hashDeviceFingerprint("pixel_android_id_abc123")
        val fp2 = LicenseCrypto.hashDeviceFingerprint("pixel_android_id_abc123")
        val fpOther = LicenseCrypto.hashDeviceFingerprint("pixel_android_id_xyz999")
        assertEquals(fp1, fp2)
        assertNotEquals(fp1, fpOther)
        assertTrue(fp1.startsWith("dev_"))
    }

    @Test
    fun entitlementEvaluator_handlesSuperAdminTrialLicenseSuspensionAndRevocation() {
        val now = 1_750_000_000_000L
        val enabledConfig = GlobalAppConfig(trialEnabled = true, trialDurationDays = 7)
        val disabledConfig = GlobalAppConfig(trialEnabled = false, trialDurationDays = 7)

        // 1. Super Admin always authorized
        val adminEnt = EntitlementEvaluator.evaluate(
            userEmail = INITIAL_SUPER_ADMIN_EMAIL,
            isVerifiedAdmin = true,
            userRecord = null,
            deviceRecord = null,
            globalConfig = disabledConfig,
            nowMillis = now
        )
        assertEquals(EntitlementStatus.SUPER_ADMIN, adminEnt.status)
        assertTrue(adminEnt.hasAppAccess)

        // 2. Unlicensed new user
        val unlicensed = EntitlementEvaluator.evaluate(
            userEmail = "user@example.com",
            isVerifiedAdmin = false,
            userRecord = RegisteredUserRecord(userId = "u1", email = "user@example.com"),
            deviceRecord = RegisteredDeviceRecord(deviceId = "d1", status = "ACTIVE"),
            globalConfig = enabledConfig,
            nowMillis = now
        )
        assertEquals(EntitlementStatus.UNLICENSED, unlicensed.status)
        assertFalse(unlicensed.hasAppAccess)

        // 3. Active trial when trialEnabled = true, paused when trialEnabled = false
        val trialUser = RegisteredUserRecord(
            userId = "u1",
            email = "user@example.com",
            entitlementType = "TRIAL",
            licenseStatus = "TRIAL_ACTIVE",
            trialUsed = true,
            trialExpiresAtMillis = now + 3 * DAY_IN_MILLIS
        )
        val activeTrial = EntitlementEvaluator.evaluate("user@example.com", false, trialUser, null, enabledConfig, now)
        assertEquals(EntitlementStatus.TRIAL_ACTIVE, activeTrial.status)
        assertTrue(activeTrial.hasAppAccess)

        val pausedTrial = EntitlementEvaluator.evaluate("user@example.com", false, trialUser, null, disabledConfig, now)
        assertEquals(EntitlementStatus.TRIAL_EXPIRED, pausedTrial.status)
        assertFalse(pausedTrial.hasAppAccess)

        val expiredTrial = EntitlementEvaluator.evaluate(
            "user@example.com",
            false,
            trialUser.copy(trialExpiresAtMillis = now - 1000L),
            null,
            enabledConfig,
            now
        )
        assertEquals(EntitlementStatus.TRIAL_EXPIRED, expiredTrial.status)
        assertFalse(expiredTrial.hasAppAccess)

        // 4. Paid license active, expired, and lifetime
        val licensedUser = RegisteredUserRecord(
            userId = "u2",
            email = "pro@example.com",
            entitlementType = "LICENSED",
            activeLicenseKey = "GHOST-30D-ABCD-EFGH-JKLM",
            licenseStatus = "ACTIVE",
            entitlementExpiresAtMillis = now + 10 * DAY_IN_MILLIS
        )
        val activeLic = EntitlementEvaluator.evaluate("pro@example.com", false, licensedUser, null, disabledConfig, now)
        assertEquals(EntitlementStatus.LICENSED, activeLic.status)
        assertTrue(activeLic.hasAppAccess)

        val expiredLic = EntitlementEvaluator.evaluate(
            "pro@example.com",
            false,
            licensedUser.copy(entitlementExpiresAtMillis = now - 1L),
            null,
            disabledConfig,
            now
        )
        assertEquals(EntitlementStatus.LICENSE_EXPIRED, expiredLic.status)
        assertFalse(expiredLic.hasAppAccess)

        val lifetimeLic = EntitlementEvaluator.evaluate(
            "pro@example.com",
            false,
            licensedUser.copy(lifetimeLicensed = true, entitlementExpiresAtMillis = 0L),
            null,
            disabledConfig,
            now
        )
        assertEquals(EntitlementStatus.LICENSED, lifetimeLic.status)
        assertTrue(lifetimeLic.lifetime)
        assertTrue(lifetimeLic.hasAppAccess)

        // 5. Device revoked & Account suspended block access even with lifetime license
        val devRevoked = EntitlementEvaluator.evaluate(
            "pro@example.com",
            false,
            licensedUser.copy(lifetimeLicensed = true),
            RegisteredDeviceRecord(deviceId = "d1", status = "REVOKED"),
            enabledConfig,
            now
        )
        assertEquals(EntitlementStatus.DEVICE_REVOKED, devRevoked.status)
        assertFalse(devRevoked.hasAppAccess)

        val userSuspended = EntitlementEvaluator.evaluate(
            "pro@example.com",
            false,
            licensedUser.copy(accountStatus = "SUSPENDED", lifetimeLicensed = true),
            RegisteredDeviceRecord(deviceId = "d1", status = "ACTIVE"),
            enabledConfig,
            now
        )
        assertEquals(EntitlementStatus.SUSPENDED, userSuspended.status)
        assertFalse(userSuspended.hasAppAccess)
    }

    @Test
    fun licenseCsvExporter_formatsHeaderAndEscapesQuotes() {
        val csv = LicenseCsvExporter.toCsv(
            listOf(
                LicenseRecord(
                    licenseKey = "GHOST-30D-ABCD-EFGH-JKLM",
                    planType = LicensePlanType.THIRTY_DAYS.code,
                    durationDays = 30,
                    lifetime = false,
                    status = LicenseStatus.ACTIVE.name,
                    assignedUserId = "uid1",
                    assignedEmail = "test@example.com",
                    boundDeviceId = "dev_123",
                    expiresAtMillis = 123456L,
                    activatedAtMillis = 120000L,
                    activationCount = 1,
                    createdBy = INITIAL_SUPER_ADMIN_EMAIL,
                    notes = "VIP \"Founder\" key"
                )
            )
        )
        val lines = csv.lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("licenseKey,planType,durationDays"))
        assertTrue(lines[1].contains("\"GHOST-30D-ABCD-EFGH-JKLM\""))
        assertTrue(lines[1].contains("\"VIP \"\"Founder\"\" key\""))
    }

    @Test
    fun authValidator_enforcesEmailPasswordAndConfirmRules() {
        assertTrue(com.example.auth.GhostAuthValidator.isValidEmail("operator@gmail.com"))
        assertFalse(com.example.auth.GhostAuthValidator.isValidEmail("not-an-email"))
        assertFalse(com.example.auth.GhostAuthValidator.isValidEmail(""))

        assertNotNull(com.example.auth.GhostAuthValidator.validateRegistration("A", "a@gmail.com", "Ghost2026", "Ghost2026"))
        assertNotNull(com.example.auth.GhostAuthValidator.validateRegistration("Ali", "bad-email", "Ghost2026", "Ghost2026"))
        assertNotNull(com.example.auth.GhostAuthValidator.validateRegistration("Ali", "a@gmail.com", "short1", "short1"))
        assertNotNull(com.example.auth.GhostAuthValidator.validateRegistration("Ali", "a@gmail.com", "NoDigitsHere", "NoDigitsHere"))
        assertNotNull(com.example.auth.GhostAuthValidator.validateRegistration("Ali", "a@gmail.com", "Ghost2026", "Different2026"))
        assertNull(com.example.auth.GhostAuthValidator.validateRegistration("Ali", "a@gmail.com", "Ghost2026", "Ghost2026"))

        assertNotNull(com.example.auth.GhostAuthValidator.validatePasswordChange("OldPass1", "OldPass1", "OldPass1"))
        assertNotNull(com.example.auth.GhostAuthValidator.validatePasswordChange("OldPass1", "NewPass2", "Mismatch2"))
        assertNull(com.example.auth.GhostAuthValidator.validatePasswordChange("OldPass1", "NewPass2", "NewPass2"))
    }

    @Test
    fun authValidator_mapsFirebaseErrorCodesCleanly() {
        assertTrue(
            com.example.auth.GhostAuthValidator.mapAuthErrorCode("ERROR_OPERATION_NOT_ALLOWED", null)
                .contains("Firebase Console", ignoreCase = true)
        )
        assertTrue(
            com.example.auth.GhostAuthValidator.mapAuthErrorCode("ERROR_EMAIL_ALREADY_IN_USE", null)
                .contains("already exists", ignoreCase = true)
        )
        assertTrue(
            com.example.auth.GhostAuthValidator.mapAuthErrorCode("ERROR_INVALID_CREDENTIAL", null)
                .contains("Invalid email or password", ignoreCase = true)
        )
        assertTrue(
            com.example.auth.GhostAuthValidator.mapAuthErrorCode("ERROR_USER_TOKEN_EXPIRED", null)
                .contains("expired", ignoreCase = true)
        )
        assertTrue(
            com.example.auth.GhostAuthValidator.mapAuthErrorCode("ERROR_REQUIRES_RECENT_LOGIN", null)
                .contains("sign out and sign back in", ignoreCase = true)
        )
    }

    @Test
    fun entitlementEvaluator_rejectsUnverifiedSuperAdminEmailEscalation() {
        val blocked = EntitlementEvaluator.evaluate(
            userEmail = INITIAL_SUPER_ADMIN_EMAIL,
            isVerifiedAdmin = true,
            userRecord = null,
            deviceRecord = null,
            globalConfig = GlobalAppConfig(trialEnabled = true),
            nowMillis = 1_750_000_000_000L,
            isEmailVerified = false
        )
        assertNotEquals(EntitlementStatus.SUPER_ADMIN, blocked.status)
        assertFalse(blocked.hasAppAccess)
    }

    @Test
    fun geminiErrorFormatter_classifiesQuotaTimeoutAppCheckAndNetwork() {
        assertTrue(
            com.example.ai.GhostAiRepository.formatFriendlyError(RuntimeException("HTTP 429 resource_exhausted"))
                .contains("quota", ignoreCase = true)
        )
        assertTrue(
            com.example.ai.GhostAiRepository.formatFriendlyError(RuntimeException("401 App Check token invalid"))
                .contains("App Check", ignoreCase = true)
        )
        assertTrue(
            com.example.ai.GhostAiRepository.formatFriendlyError(RuntimeException("Unable to resolve host generativelanguage.googleapis.com"))
                .contains("internet", ignoreCase = true)
        )
        assertTrue(
            com.example.ai.GhostAiRepository.formatFriendlyError(RuntimeException("Deadline exceeded timed out"))
                .contains("timed out", ignoreCase = true)
        )
    }
}
