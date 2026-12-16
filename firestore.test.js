const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_ghost_123";
const BOB_UID = "bob_ghost_456";
const ADMIN_UID = "super_admin_ali";
const ADMIN_EMAIL = "alialvvi28@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function superAdminDb() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
}

function spoofedUnverifiedAdminDb() {
  return testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user cannot read or write any user or admin collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").set({
      userId: ALICE_UID,
      category: "PERSONAL",
      title: "Passport",
      content: "Expires 2030",
      tags: ["travel"],
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(unauthDb.collection("adminSecurity").doc("superAdminVault").get());
  await assertFails(unauthDb.collection("licenses").get());
  await assertFails(unauthDb.collection("appConfig").doc("global").get());
});

test("Owner can create, list, update, and delete MemoryFact with strict Kotlin schema", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  const created = new Date(Date.now() - 10000);
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("memories");

  await assertSucceeds(col.get());
  await assertSucceeds(
    col.doc("mem_1").set({
      userId: ALICE_UID,
      category: "VEHICLE",
      title: "Car Service",
      content: "Synthetic oil 5W-30 every 5000km",
      tags: ["car", "maintenance"],
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    col.doc("mem_1").update({
      content: "Synthetic oil 5W-30 every 6000km",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    col.doc("mem_2").set({
      id: "mem_2",
      userId: ALICE_UID,
      category: "PERSONAL",
      title: "Bad ID",
      content: "Should fail",
      tags: [],
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    col.doc("mem_1").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(col.doc("mem_1").delete());
});

test("Cross-user isolation blocks Bob from Alice collections", async () => {
  const created = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      userId: ALICE_UID,
      title: "Secret Note",
      content: "Private",
      pinned: true,
      createdAt: created,
      updatedAt: created,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true }).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").get());
});

test("Unauthorized user and unverified email spoof are rejected from Super Admin collections", async () => {
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true }).firestore();
  const spoofDb = spoofedUnverifiedAdminDb();
  const now = new Date(Date.now() - 1000);

  const vaultPayload = {
    ownerUid: BOB_UID,
    ownerEmail: "bob@example.com",
    saltBase64: "AAAAAAAAAAAAAAAAAAAAAA==",
    verifierHashBase64: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    algorithm: "PBKDF2WithHmacSHA256",
    iterations: 120000,
    failedAttempts: 0,
    lockoutUntilMillis: 0,
    passwordVersion: 1,
    createdAt: now,
    updatedAt: now,
  };

  await assertFails(bobDb.collection("adminSecurity").doc("superAdminVault").set(vaultPayload));
  await assertFails(spoofDb.collection("adminSecurity").doc("superAdminVault").set(vaultPayload));
  await assertFails(bobDb.collection("licenses").get());
  await assertFails(spoofDb.collection("licenses").get());
  await assertFails(bobDb.collection("registeredUsers").get());
  await assertFails(bobDb.collection("adminAuditLogs").get());

  // Unauthorized user can only log UNAUTHORIZED_ADMIN_ATTEMPT, never arbitrary admin actions or reads
  await assertSucceeds(
    bobDb.collection("adminAuditLogs").doc("audit_unauth_1").set({
      actorUid: BOB_UID,
      actorEmail: "bob@example.com",
      action: "UNAUTHORIZED_ADMIN_ATTEMPT",
      targetType: "ADMIN_PORTAL",
      targetId: "superAdmin",
      details: "Non-admin user attempted Super Admin entry",
      severity: "WARN",
      createdAt: now,
    })
  );
  await assertFails(
    bobDb.collection("adminAuditLogs").doc("audit_fake_1").set({
      actorUid: BOB_UID,
      actorEmail: "bob@example.com",
      action: "LICENSE_CREATED",
      targetType: "LICENSE",
      targetId: "GHOST-FAKE",
      details: "Spoofed action",
      severity: "INFO",
      createdAt: now,
    })
  );
});

test("Verified Super Admin can configure vault, generate licenses, manage config, publish APK release, and log audits", async () => {
  const adminDb = superAdminDb();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    adminDb.collection("adminSecurity").doc("superAdminVault").set({
      ownerUid: ADMIN_UID,
      ownerEmail: ADMIN_EMAIL,
      saltBase64: "BBBBBBBBBBBBBBBBBBBBBB==",
      verifierHashBase64: "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
      algorithm: "PBKDF2WithHmacSHA256",
      iterations: 120000,
      failedAttempts: 0,
      lockoutUntilMillis: 0,
      passwordVersion: 1,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    adminDb.collection("appConfig").doc("global").set({
      assistantName: "GHOST AI",
      greetingBanner: "System Armed",
      defaultWakeWord: "Hey Ghost",
      personalityPrompt: "Composed tactical male assistant",
      maleVoicePitch: 0.72,
      maleVoiceRate: 0.94,
      appTagline: "PERSONAL AI OPERATING SYSTEM",
      splashHeadline: "GHOST AI",
      splashSubtitle: "NEURAL CORE ACTIVE",
      allowUserAssistantRename: true,
      trialEnabled: true,
      trialDurationDays: 7,
      trialEligibilityMode: "ALL_NEW_USERS",
      updatedBy: ADMIN_EMAIL,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    adminDb.collection("licenses").doc("GHOST-30D-ABCD-EFGH").set({
      licenseKey: "GHOST-30D-ABCD-EFGH",
      planType: "30_DAYS",
      durationDays: 30,
      lifetime: false,
      status: "ACTIVE",
      assignedUserId: "",
      assignedEmail: "",
      boundDeviceId: "",
      expiresAtMillis: Date.now() + 30 * 86400000,
      activatedAtMillis: 0,
      lastVerifiedAtMillis: 0,
      activationCount: 0,
      notes: "VIP release",
      signature: "SIG1234567890ABCDEF",
      createdBy: ADMIN_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    adminDb.collection("apkReleases").doc("rel_v1_1_0").set({
      versionName: "1.1.0",
      versionCode: 2,
      releaseNotes: "Super Admin console, licensing, and custom Ghost branding.",
      buildStatus: "PUBLISHED",
      downloadUrl: "https://example.com/GHOST_AI_v1.1.0.apk",
      signingStatus: "APK Signature Scheme v2 Verified",
      minAndroidSdk: 24,
      releasedAtMillis: Date.now(),
      publishedBy: ADMIN_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(adminDb.collection("licenses").get());
  await assertSucceeds(adminDb.collection("apkReleases").get());
});

test("User trial start enforces global trialEnabled and hardware trialAbuseLocks, blocking repeat abuse", async () => {
  const adminDb = superAdminDb();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true }).firestore();
  const now = new Date(Date.now() - 2000);
  const nowMs = Date.now();
  const deviceHash = "dev_hash_9876543210";

  // Admin enables 7-day trial
  await assertSucceeds(
    adminDb.collection("appConfig").doc("global").set({
      assistantName: "GHOST AI",
      greetingBanner: "System Armed",
      defaultWakeWord: "Hey Ghost",
      personalityPrompt: "Tactical male AI",
      maleVoicePitch: 0.72,
      maleVoiceRate: 0.94,
      appTagline: "PERSONAL AI OPERATING SYSTEM",
      splashHeadline: "GHOST AI",
      splashSubtitle: "NEURAL CORE ACTIVE",
      allowUserAssistantRename: true,
      trialEnabled: true,
      trialDurationDays: 7,
      trialEligibilityMode: "ALL_NEW_USERS",
      updatedBy: ADMIN_EMAIL,
      updatedAt: now,
    })
  );

  // Alice cannot self-grant LICENSED on profile create
  await assertFails(
    aliceDb.collection("registeredUsers").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      accountStatus: "ACTIVE",
      entitlementType: "LICENSED",
      licenseStatus: "ACTIVE",
      trialStartedAtMillis: 0,
      trialExpiresAtMillis: 0,
      trialUsed: false,
      entitlementExpiresAtMillis: 0,
      lifetimeLicensed: true,
      primaryDeviceId: deviceHash,
      lastSeenAtMillis: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid initial NONE registration succeeds
  await assertSucceeds(
    aliceDb.collection("registeredUsers").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      accountStatus: "ACTIVE",
      entitlementType: "NONE",
      licenseStatus: "NONE",
      trialStartedAtMillis: 0,
      trialExpiresAtMillis: 0,
      trialUsed: false,
      entitlementExpiresAtMillis: 0,
      lifetimeLicensed: false,
      primaryDeviceId: deviceHash,
      lastSeenAtMillis: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Atomic batch: create trialAbuseLocks + update registeredUsers to 7-day trial
  const batch = aliceDb.batch();
  const trialExpires = nowMs + 7 * 86400000;
  batch.set(aliceDb.collection("trialAbuseLocks").doc(deviceHash), {
    deviceId: deviceHash,
    firstUserId: ALICE_UID,
    lockedAtMillis: nowMs,
    createdAt: now,
  });
  batch.update(aliceDb.collection("registeredUsers").doc(ALICE_UID), {
    entitlementType: "TRIAL",
    licenseStatus: "TRIAL_ACTIVE",
    trialStartedAtMillis: nowMs,
    trialExpiresAtMillis: trialExpires,
    trialUsed: true,
    entitlementExpiresAtMillis: trialExpires,
    primaryDeviceId: deviceHash,
    lastSeenAtMillis: nowMs,
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(batch.commit());

  // Bob on the SAME device cannot bypass hardware trial lock
  await assertSucceeds(
    bobDb.collection("registeredUsers").doc(BOB_UID).set({
      userId: BOB_UID,
      email: "bob@example.com",
      displayName: "Bob",
      accountStatus: "ACTIVE",
      entitlementType: "NONE",
      licenseStatus: "NONE",
      trialStartedAtMillis: 0,
      trialExpiresAtMillis: 0,
      trialUsed: false,
      entitlementExpiresAtMillis: 0,
      lifetimeLicensed: false,
      primaryDeviceId: deviceHash,
      lastSeenAtMillis: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );

  const bobBatch = bobDb.batch();
  bobBatch.update(bobDb.collection("registeredUsers").doc(BOB_UID), {
    entitlementType: "TRIAL",
    licenseStatus: "TRIAL_ACTIVE",
    trialStartedAtMillis: nowMs,
    trialExpiresAtMillis: trialExpires,
    trialUsed: true,
    entitlementExpiresAtMillis: trialExpires,
    primaryDeviceId: deviceHash,
    lastSeenAtMillis: nowMs,
    updatedAt: new Date(Date.now() - 500),
  });
  await assertFails(bobBatch.commit());
});

test("Atomic license activation binds user and device and blocks hijacking from another user or device", async () => {
  const adminDb = superAdminDb();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true }).firestore();
  const now = new Date(Date.now() - 2000);
  const nowMs = Date.now();
  const key = "GHOST-LIFETIME-9911";
  const aliceDev = "alice_device_abc123";
  const bobDev = "bob_device_xyz987";

  await assertSucceeds(
    adminDb.collection("licenses").doc(key).set({
      licenseKey: key,
      planType: "LIFETIME",
      durationDays: 0,
      lifetime: true,
      status: "ACTIVE",
      assignedUserId: "",
      assignedEmail: "",
      boundDeviceId: "",
      expiresAtMillis: 0,
      activatedAtMillis: 0,
      lastVerifiedAtMillis: 0,
      activationCount: 0,
      notes: "Founder license",
      signature: "SIG9999999999999999",
      createdBy: ADMIN_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("registeredUsers").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      accountStatus: "ACTIVE",
      entitlementType: "NONE",
      licenseStatus: "NONE",
      trialStartedAtMillis: 0,
      trialExpiresAtMillis: 0,
      trialUsed: false,
      entitlementExpiresAtMillis: 0,
      lifetimeLicensed: false,
      primaryDeviceId: aliceDev,
      lastSeenAtMillis: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );

  const activateBatch = aliceDb.batch();
  activateBatch.update(aliceDb.collection("licenses").doc(key), {
    assignedUserId: ALICE_UID,
    assignedEmail: "alice@example.com",
    boundDeviceId: aliceDev,
    activatedAtMillis: nowMs,
    lastVerifiedAtMillis: nowMs,
    activationCount: 1,
    updatedAt: new Date(Date.now() - 500),
  });
  activateBatch.update(aliceDb.collection("registeredUsers").doc(ALICE_UID), {
    activeLicenseKey: key,
    entitlementType: "LICENSED",
    licenseStatus: "ACTIVE",
    entitlementExpiresAtMillis: 0,
    lifetimeLicensed: true,
    primaryDeviceId: aliceDev,
    lastSeenAtMillis: nowMs,
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(activateBatch.commit());

  // Bob cannot claim Alice's already-bound license key on Bob's device
  await assertFails(
    bobDb.collection("licenses").doc(key).update({
      assignedUserId: BOB_UID,
      assignedEmail: "bob@example.com",
      boundDeviceId: bobDev,
      activatedAtMillis: nowMs,
      lastVerifiedAtMillis: nowMs,
      activationCount: 2,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
