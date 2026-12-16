package com.example.permissions

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.automation.GhostAccessibilityService
import com.example.comms.GhostNotificationListenerService
import com.example.overlay.GhostOverlayService
import com.example.vision.ScreenCaptureService
import com.example.voice.GhostVoiceService

enum class PermissionKind {
    RUNTIME,
    SPECIAL_SETTINGS,
    ZERO_PERMISSION_API,
    BATTERY_BACKGROUND_PAGE
}

enum class PermissionCategory(val label: String) {
    VOICE("Microphone & Voice"),
    CAMERA("Camera & Images"),
    COMMS("Contacts & Comms"),
    CALENDAR("Calendar & Reminders"),
    LOCATION("Location"),
    BLUETOOTH("Bluetooth & Nearby"),
    BACKGROUND("Notifications & Background"),
    DISPLAY("Display & System"),
    ACCESSIBILITY("Accessibility Automation"),
    SCREEN_CAPTURE("Screen Capture"),
    BATTERY("Battery & Auto-Start")
}

data class GhostPermissionItem(
    val id: String,
    val title: String,
    val category: PermissionCategory,
    val explanation: String,
    val featureAffected: String,
    val troubleshooting: String,
    val kind: PermissionKind,
    val runtimePermission: String? = null,
    val runtimePermissionsGroup: List<String> = emptyList(),
    val minApi: Int = 24,
    val isGranted: Boolean = false,
    val statusBadge: String = if (isGranted) "GRANTED" else "ACTION NEEDED"
)

data class BackgroundOperationStatus(
    val batteryOptimizationExempt: Boolean,
    val backgroundRestricted: Boolean,
    val powerSaveMode: Boolean,
    val screenInteractive: Boolean,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val voiceServiceRunning: Boolean,
    val overlayServiceRunning: Boolean,
    val screenCaptureRunning: Boolean,
    val micPermissionGranted: Boolean,
    val notificationPermissionGranted: Boolean,
    val speechRecognitionAvailable: Boolean,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val isOppoOrColorOs: Boolean,
    val screenOffListeningPermitted: Boolean,
    val screenOffStatusDetail: String
)

object GhostPermissionCatalog {

    fun evaluateAll(context: Context): List<GhostPermissionItem> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val speechAvailable = try {
            SpeechRecognizer.isRecognitionAvailable(context)
        } catch (_: Exception) {
            false
        }

        val micGranted = hasRuntime(context, Manifest.permission.RECORD_AUDIO)
        val camGranted = hasRuntime(context, Manifest.permission.CAMERA)
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasRuntime(context, Manifest.permission.POST_NOTIFICATIONS)
        } else true

        val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasRuntime(context, Manifest.permission.BLUETOOTH_CONNECT) &&
                hasRuntime(context, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            hasRuntime(context, Manifest.permission.BLUETOOTH)
        }

        val locGranted = hasRuntime(context, Manifest.permission.ACCESS_COARSE_LOCATION) ||
            hasRuntime(context, Manifest.permission.ACCESS_FINE_LOCATION)

        val raw = listOf(
            // A. Microphone and Voice
            GhostPermissionItem(
                id = "mic",
                title = "Microphone (RECORD_AUDIO)",
                category = PermissionCategory.VOICE,
                explanation = "Required for Ghost Voice speech recognition, wake-word detection while active, and Floating Companion voice capture. Never records audio silently.",
                featureAffected = "Voice commands, Talk to GHOST, Floating Companion listening, and hands-free wake word cannot listen.",
                troubleshooting = "Tap Allow Permission, or open App Settings -> Permissions -> Microphone -> Allow only while using app. Check Android 10+ mic privacy indicator.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.RECORD_AUDIO,
                isGranted = micGranted
            ),
            GhostPermissionItem(
                id = "voice_engine",
                title = "Speech Recognition & Male TTS Engine",
                category = PermissionCategory.VOICE,
                explanation = "Uses Android SpeechRecognizer and Text-to-Speech (calibrated deep male voice) for spoken commands and replies.",
                featureAffected = "Offline/online voice transcription or spoken responses fall back to text-only if no device speech service is installed.",
                troubleshooting = "Ensure Google App / Speech Services by Google is enabled and offline English/Urdu language packs are downloaded in Android System -> Languages & Input.",
                kind = PermissionKind.ZERO_PERMISSION_API,
                isGranted = speechAvailable,
                statusBadge = if (speechAvailable) "AVAILABLE" else "UNAVAILABLE"
            ),

            // B. Camera and Images
            GhostPermissionItem(
                id = "camera",
                title = "Camera (Front & Rear)",
                category = PermissionCategory.CAMERA,
                explanation = "Used strictly when you open Camera Intelligence or Visual Scan for CameraX live preview, QR scanning, OCR, and visual Q&A.",
                featureAffected = "Live CameraX capture and Visual Scan are disabled until Camera access is granted.",
                troubleshooting = "Grant Camera when prompted, or open App Settings -> Permissions -> Camera.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.CAMERA,
                isGranted = camGranted
            ),
            GhostPermissionItem(
                id = "photo_picker",
                title = "Android Photo Picker & SAF Documents",
                category = PermissionCategory.CAMERA,
                explanation = "Uses Android's zero-permission PickVisualMedia Photo Picker and Storage Access Framework (SAF) instead of broad external storage access.",
                featureAffected = "None — always available without granting READ_EXTERNAL_STORAGE or READ_MEDIA_IMAGES.",
                troubleshooting = "Strictly Google Play Policy compliant: select individual images or PDFs directly in the system picker.",
                kind = PermissionKind.ZERO_PERMISSION_API,
                isGranted = true,
                statusBadge = "ZERO-PERM READY"
            ),

            // C. Contacts and Communication
            GhostPermissionItem(
                id = "contacts",
                title = "Contacts (READ_CONTACTS)",
                category = PermissionCategory.COMMS,
                explanation = "Looks up saved contact phone numbers by name when you confirm a call, SMS, or WhatsApp action. Contact creation uses Android's Contacts Intent safely.",
                featureAffected = "Voice lookup by contact name is unavailable; you can still dial or message raw phone numbers via system Dialer/SMS.",
                troubleshooting = "Requested only when using Contacts lookup or Comms automation. Grant in App Settings -> Permissions -> Contacts.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.READ_CONTACTS,
                isGranted = hasRuntime(context, Manifest.permission.READ_CONTACTS)
            ),
            GhostPermissionItem(
                id = "phone",
                title = "Phone Calls (CALL_PHONE)",
                category = PermissionCategory.COMMS,
                explanation = "Allows direct call initiation strictly after explicit confirmation. Without it, GHOST opens the system Dialer safely with the number prefilled.",
                featureAffected = "Direct call placement falls back to opening the Android Dialer screen.",
                troubleshooting = "Optional permission: grant Phone permission only if you want immediate confirmed calling.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.CALL_PHONE,
                isGranted = hasRuntime(context, Manifest.permission.CALL_PHONE)
            ),
            GhostPermissionItem(
                id = "call_log",
                title = "Call Log Summary (Optional)",
                category = PermissionCategory.COMMS,
                explanation = "Reads missed/recent call summaries only when you explicitly inspect calls inside Automation & Comms.",
                featureAffected = "Missed call badge summaries in Comms remain hidden; calling and dialer still work.",
                troubleshooting = "Play Policy notice: only request if you need in-app call history summaries.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.READ_CALL_LOG,
                isGranted = hasRuntime(context, Manifest.permission.READ_CALL_LOG)
            ),
            GhostPermissionItem(
                id = "sms",
                title = "SMS Messaging (Optional SEND/READ_SMS)",
                category = PermissionCategory.COMMS,
                explanation = "Optional on-demand SMS dispatch after explicit confirmation. Without it, GHOST opens your default SMS app prefilled via Intent.ACTION_SENDTO.",
                featureAffected = "Direct background SMS send falls back to opening your default SMS composer.",
                troubleshooting = "Play Policy compliant: SMS composer fallback works with zero SMS permissions.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.SEND_SMS,
                runtimePermissionsGroup = listOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS),
                isGranted = hasRuntime(context, Manifest.permission.SEND_SMS) && hasRuntime(context, Manifest.permission.READ_SMS)
            ),

            // D. Calendar and Reminders
            GhostPermissionItem(
                id = "calendar",
                title = "Calendar (READ & WRITE_CALENDAR)",
                category = PermissionCategory.CALENDAR,
                explanation = "Reads upcoming agenda items for Morning Briefing and Reminders, and supports creating calendar events.",
                featureAffected = "Device Calendar agenda list stays empty; local Room reminders and AlarmManager still work.",
                troubleshooting = "Allow Calendar access in App Settings -> Permissions -> Calendar.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.READ_CALENDAR,
                runtimePermissionsGroup = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                isGranted = hasRuntime(context, Manifest.permission.READ_CALENDAR) && hasRuntime(context, Manifest.permission.WRITE_CALENDAR)
            ),
            GhostPermissionItem(
                id = "exact_alarm",
                title = "Exact Alarms (SCHEDULE_EXACT_ALARM)",
                category = PermissionCategory.CALENDAR,
                explanation = "Ensures scheduled reminders fire at the exact minute requested on Android 12+.",
                featureAffected = "Reminders may be batched or delayed by Android Doze if revoked.",
                troubleshooting = "Tap Allow Permission to open Alarms & Reminders special access settings.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
            ),

            // E. Location
            GhostPermissionItem(
                id = "location",
                title = "Location (Coarse / Fine — Contextual)",
                category = PermissionCategory.LOCATION,
                explanation = "Requested only when you ask for local weather or driving context. Background location is intentionally NOT requested to protect privacy.",
                featureAffected = "Weather uses your configured city setting instead of GPS coordinates.",
                troubleshooting = "Enable 'While using the app' in App Settings -> Permissions -> Location.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = Manifest.permission.ACCESS_COARSE_LOCATION,
                runtimePermissionsGroup = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
                isGranted = locGranted
            ),

            // F. Bluetooth and Nearby Devices
            GhostPermissionItem(
                id = "bluetooth",
                title = "Bluetooth & Nearby Devices",
                category = PermissionCategory.BLUETOOTH,
                explanation = "Detects Bluetooth headsets/devices and supports audio routing (scoped with neverForLocation on Android 12+).",
                featureAffected = "Bluetooth headset discovery/status may show unavailable; Bluetooth Settings panel shortcut still works.",
                troubleshooting = "On Android 12+, allow 'Nearby devices'. On Android 10, ensure Bluetooth is enabled in System Settings.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else Manifest.permission.BLUETOOTH,
                runtimePermissionsGroup = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                } else {
                    listOf(Manifest.permission.BLUETOOTH)
                },
                isGranted = btGranted
            ),

            // G. Notifications & Background Operation
            GhostPermissionItem(
                id = "notifications",
                title = "Post Notifications",
                category = PermissionCategory.BACKGROUND,
                explanation = "Shows transparent foreground notifications while Voice, Floating Companion, or Live Vision runs, plus scheduled Reminders.",
                featureAffected = "Reminder alerts and transparent foreground service notifications may not appear on Android 13+.",
                troubleshooting = "Allow Notifications in App Settings -> Notifications.",
                kind = PermissionKind.RUNTIME,
                runtimePermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
                isGranted = notifGranted
            ),
            GhostPermissionItem(
                id = "notif_listener",
                title = "Notification Listener Access",
                category = PermissionCategory.BACKGROUND,
                explanation = "Reads incoming alerts for Morning Briefing, Driving Focus, and inline quick replies when explicitly enabled by you.",
                featureAffected = "Live Notification Reader and notification quick replies stay inactive.",
                troubleshooting = "Android Settings -> Notification Access -> Toggle GHOST AI ON.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = GhostNotificationListenerService.isConnected.value
            ),

            // H. Display & System Controls
            GhostPermissionItem(
                id = "overlay",
                title = "Display Over Other Apps (Floating Companion)",
                category = PermissionCategory.DISPLAY,
                explanation = "Required for the movable neon-red GHOST Floating Companion orb, compact assistant panel, and accessibility numbered badges.",
                featureAffected = "Floating Companion bubble cannot render over other apps.",
                troubleshooting = "Tap Allow Permission -> toggle 'Allow display over other apps' for GHOST AI. On Android 10 Go/OEM builds, confirm in Special App Access.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = Settings.canDrawOverlays(context)
            ),
            GhostPermissionItem(
                id = "write_settings",
                title = "Modify System Settings (WRITE_SETTINGS)",
                category = PermissionCategory.DISPLAY,
                explanation = "Allows direct screen brightness slider updates and auto-rotation toggling.",
                featureAffected = "Brightness and rotation commands open the Settings panel instead of adjusting directly.",
                troubleshooting = "Tap Allow Permission -> enable 'Allow modifying system settings' for GHOST AI.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = Settings.System.canWrite(context)
            ),
            GhostPermissionItem(
                id = "dnd",
                title = "Do Not Disturb Policy Access",
                category = PermissionCategory.DISPLAY,
                explanation = "Allows toggling Do Not Disturb and Silent ringer modes in Phone Control and Bedtime/Deep Work macros.",
                featureAffected = "DND and Silent ringer commands open Android's DND Access page instead of switching automatically.",
                troubleshooting = "Enable GHOST AI under Do Not Disturb access in Android Settings.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = nm.isNotificationPolicyAccessGranted
            ),

            // I. Accessibility Automation
            GhostPermissionItem(
                id = "accessibility",
                title = "Accessibility Automation Service",
                category = PermissionCategory.ACCESSIBILITY,
                explanation = "Manually enabled by you in Android Accessibility Settings to read visible screen labels, show numbered badges, tap, scroll, enter/clear text, and execute user-approved macros.",
                featureAffected = "Screen reading, tap-by-badge, scroll, typing, Back/Home/Recents automation gestures are disabled.",
                troubleshooting = "Open Android Accessibility Settings -> Downloaded Services -> GHOST AI -> Toggle ON. On Android 13+, tap 'Allow restricted settings' in App Info if greyed out.",
                kind = PermissionKind.SPECIAL_SETTINGS,
                isGranted = GhostAccessibilityService.isConnected.value
            ),

            // J. Screen Capture
            GhostPermissionItem(
                id = "media_projection",
                title = "Live Screen Capture (MediaProjection)",
                category = PermissionCategory.SCREEN_CAPTURE,
                explanation = "Requires explicit Android system consent dialog every time you start a Live Vision screen capture session. Never bypassed silently.",
                featureAffected = "Live Screen Vision bitmap OCR/UI inspection stays inactive until you approve a capture session.",
                troubleshooting = "Start Live Vision inside the Live Screen Vision tab and accept Android's 'Start recording or casting' system prompt.",
                kind = PermissionKind.ZERO_PERMISSION_API,
                isGranted = ScreenCaptureService.isActive.value,
                statusBadge = if (ScreenCaptureService.isActive.value) "SESSION LIVE" else "CONSENT ON DEMAND"
            ),

            // K. Battery & Auto-Start
            GhostPermissionItem(
                id = "battery_opt",
                title = "Battery Optimization & OEM Auto-Start",
                category = PermissionCategory.BATTERY,
                explanation = "Requests user-approved battery optimization exemption and guides OPPO/ColorOS Android 10 and OEM auto-start setup so foreground Voice and Floating Companion stay responsive.",
                featureAffected = "OEM battery savers (especially ColorOS/MIUI/EMUI) may kill background voice or floating services when screen is off.",
                troubleshooting = "Open Background & Battery Operations page -> Request Battery Exemption -> Set Battery Usage to 'Unrestricted' / 'Allow background activity'.",
                kind = PermissionKind.BATTERY_BACKGROUND_PAGE,
                isGranted = pm.isIgnoringBatteryOptimizations(context.packageName),
                statusBadge = if (pm.isIgnoringBatteryOptimizations(context.packageName)) "EXEMPTED" else "OPTIMIZED"
            )
        )
        return raw.filter { Build.VERSION.SDK_INT >= it.minApi }
    }

    fun evaluateBackgroundOperation(context: Context): BackgroundOperationStatus {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val batteryOptExempt = pm.isIgnoringBatteryOptimizations(context.packageName)
        val bgRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            am.isBackgroundRestricted
        } else false

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val micGranted = hasRuntime(context, Manifest.permission.RECORD_AUDIO)
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasRuntime(context, Manifest.permission.POST_NOTIFICATIONS)
        } else true
        val speechOk = try { SpeechRecognizer.isRecognitionAvailable(context) } catch (_: Exception) { false }
        val voiceRunning = GhostVoiceService.isRunning.value

        val mfg = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        val isOppo = mfg.contains("oppo", true) || mfg.contains("realme", true) ||
            mfg.contains("oneplus", true) || brand.contains("oppo", true)

        val screenOffReady = micGranted && notifGranted && voiceRunning && batteryOptExempt && !bgRestricted && speechOk
        val detail = when {
            !micGranted -> "Microphone permission missing."
            !notifGranted -> "Post Notifications permission required for Android 13+ microphone service."
            !voiceRunning -> "Hands-Free Foreground Voice Service is stopped."
            bgRestricted -> "System marked GHOST AI as Background Restricted."
            !batteryOptExempt -> "Battery optimization active — OEM may pause service while screen is off."
            !speechOk -> "Device speech recognition unavailable."
            else -> "Ready where Android & OEM permit foreground microphone operation (hardware DSP wake-on-screen-off varies by OEM)."
        }

        return BackgroundOperationStatus(
            batteryOptimizationExempt = batteryOptExempt,
            backgroundRestricted = bgRestricted,
            powerSaveMode = pm.isPowerSaveMode,
            screenInteractive = pm.isInteractive,
            batteryPercent = pct,
            isCharging = charging,
            voiceServiceRunning = voiceRunning,
            overlayServiceRunning = GhostOverlayService.isRunning.value,
            screenCaptureRunning = ScreenCaptureService.isActive.value,
            micPermissionGranted = micGranted,
            notificationPermissionGranted = notifGranted,
            speechRecognitionAvailable = speechOk,
            manufacturer = mfg,
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            isOppoOrColorOs = isOppo,
            screenOffListeningPermitted = screenOffReady,
            screenOffStatusDetail = detail
        )
    }

    fun openSpecialSettings(context: Context, permissionId: String) {
        val intent = when (permissionId) {
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "notif_listener" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            "write_settings" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
            "dnd" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "exact_alarm" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            } else Intent(Settings.ACTION_SETTINGS)
            "battery_opt" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
        launchSafely(context, intent)
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        launchSafely(context, intent)
    }

    private fun launchSafely(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun hasRuntime(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}
