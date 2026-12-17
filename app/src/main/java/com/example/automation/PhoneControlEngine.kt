package com.example.automation

import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActionOutcome(
    val success: Boolean,
    val message: String,
    val openedSettingsOnly: Boolean = false
)

data class InstalledAppInfo(
    val label: String,
    val packageName: String
)

class PhoneControlEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    fun volumeUp(): ActionOutcome {
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return ActionOutcome(true, "Media volume raised to $current / $max.")
    }

    fun volumeDown(): ActionOutcome {
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return ActionOutcome(true, "Media volume lowered to $current / $max.")
    }

    fun muteVolume(): ActionOutcome {
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
        return ActionOutcome(true, "Media audio muted.")
    }

    fun unmuteVolume(): ActionOutcome {
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        return ActionOutcome(true, "Media audio unmuted.")
    }

    fun setBrightnessPercent(percent: Int): ActionOutcome {
        val clamped = percent.coerceIn(5, 100)
        if (!Settings.System.canWrite(appContext)) {
            openIntent(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${appContext.packageName}")
            })
            return ActionOutcome(
                success = false,
                message = "Opened Modify System Settings panel. Grant permission first; brightness was not changed directly.",
                openedSettingsOnly = true
            )
        }
        val value = (clamped * 255) / 100
        Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        return ActionOutcome(true, "Screen brightness set to $clamped%.")
    }

    fun setAutoRotation(enabled: Boolean): ActionOutcome {
        if (!Settings.System.canWrite(appContext)) {
            openIntent(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${appContext.packageName}")
            })
            return ActionOutcome(
                success = false,
                message = "Opened Modify System Settings panel. Auto-rotation requires Write Settings access.",
                openedSettingsOnly = true
            )
        }
        Settings.System.putInt(appContext.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
        return ActionOutcome(true, "Auto-rotation turned ${if (enabled) "ON" else "OFF"}.")
    }

    fun setRingerMode(mode: Int): ActionOutcome {
        if (mode == AudioManager.RINGER_MODE_SILENT && !notificationManager.isNotificationPolicyAccessGranted) {
            openIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return ActionOutcome(
                success = false,
                message = "Opened Do Not Disturb Access settings. Silent ringer mode requires DND policy permission.",
                openedSettingsOnly = true
            )
        }
        return try {
            audioManager.ringerMode = mode
            val label = when (mode) {
                AudioManager.RINGER_MODE_SILENT -> "Silent"
                AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
                else -> "Normal"
            }
            ActionOutcome(true, "Ringer mode set to $label.")
        } catch (e: SecurityException) {
            openIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            ActionOutcome(false, "Opened DND Policy settings because ringer change was restricted.", openedSettingsOnly = true)
        }
    }

    fun setDoNotDisturb(enabled: Boolean): ActionOutcome {
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            openIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return ActionOutcome(
                success = false,
                message = "Opened Do Not Disturb Access settings. Grant policy permission before toggling DND.",
                openedSettingsOnly = true
            )
        }
        val filter = if (enabled) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        notificationManager.setInterruptionFilter(filter)
        return ActionOutcome(true, "Do Not Disturb turned ${if (enabled) "ON (Priority)" else "OFF"}.")
    }

    fun toggleFlashlight(enable: Boolean? = null): ActionOutcome {
        return try {
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (cameraId == null) {
                return ActionOutcome(false, "No camera flash hardware available on this device.")
            }
            val next = enable ?: !_torchEnabled.value
            cameraManager.setTorchMode(cameraId, next)
            _torchEnabled.value = next
            ActionOutcome(true, "Flashlight turned ${if (next) "ON" else "OFF"}.")
        } catch (e: Exception) {
            ActionOutcome(false, "Unable to control flashlight: ${e.localizedMessage}")
        }
    }

    fun wakeScreenBriefly(): ActionOutcome {
        return try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "GhostAI::WakeScreen"
            )
            wl.acquire(4_000L)
            wl.release()
            ActionOutcome(true, "Wake-screen pulse dispatched.")
        } catch (e: Exception) {
            ActionOutcome(false, "Wake screen not permitted on this device: ${e.localizedMessage}")
        }
    }

    fun launchDialer(phoneNumber: String? = null): ActionOutcome {
        val intent = Intent(Intent.ACTION_DIAL).apply {
            if (!phoneNumber.isNullOrBlank()) {
                data = Uri.parse("tel:${Uri.encode(phoneNumber)}")
            }
        }
        return if (openIntent(intent)) {
            ActionOutcome(true, "Opened phone dialer.")
        } else {
            ActionOutcome(false, "No dialer app available on this device.")
        }
    }

    fun launchSystemCamera(): ActionOutcome {
        return if (openIntent(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) {
            ActionOutcome(true, "Opened system camera.")
        } else {
            ActionOutcome(false, "No camera application available.")
        }
    }

    fun getLaunchableApps(): List<InstalledAppInfo> {
        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == appContext.packageName) return@mapNotNull null
            val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
            InstalledAppInfo(label = label, packageName = pkg)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    fun openAppByNameOrPackage(query: String): ActionOutcome {
        val clean = query.trim().lowercase()
        if (clean.isBlank()) return ActionOutcome(false, "Please specify an app name to launch.")
        val apps = getLaunchableApps()
        val match = apps.firstOrNull { it.label.lowercase() == clean || it.packageName.lowercase() == clean }
            ?: apps.firstOrNull { it.label.lowercase().contains(clean) || it.packageName.lowercase().contains(clean) }

        if (match == null) {
            return ActionOutcome(false, "Could not find an installed launchable app matching \"$query\".")
        }
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return ActionOutcome(false, "App ${match.label} does not expose a launch activity.")
        return if (openIntent(launchIntent)) {
            ActionOutcome(true, "Launched ${match.label}.")
        } else {
            ActionOutcome(false, "Failed to start ${match.label}.")
        }
    }

    fun openNotificationShade(): ActionOutcome {
        val service = GhostAccessibilityService.instance
            ?: return ActionOutcome(
                false,
                "Accessibility Service is disabled. Enable GHOST AI Accessibility Service to open Notification Shade."
            )
        val ok = service.performNotifications()
        return ActionOutcome(ok, if (ok) "Opened Notification Shade." else "Failed to open Notification Shade.")
    }

    fun openQuickSettings(): ActionOutcome {
        val service = GhostAccessibilityService.instance
            ?: return ActionOutcome(
                false,
                "Accessibility Service is disabled. Enable GHOST AI Accessibility Service to open Quick Settings."
            )
        val ok = service.performQuickSettings()
        return ActionOutcome(ok, if (ok) "Opened Quick Settings." else "Failed to open Quick Settings.")
    }

    fun takeScreenshotWithConsent(): ActionOutcome {
        val service = GhostAccessibilityService.instance
        if (service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val ok = service.performScreenshot()
            return ActionOutcome(
                ok,
                if (ok) "Triggered Android Accessibility screenshot." else "Accessibility screenshot failed."
            )
        }
        return ActionOutcome(
            success = false,
            message = "Screenshot requires GHOST AI Accessibility Service (Android 9+) or Live Screen Vision consent.",
            openedSettingsOnly = false
        )
    }

    fun openSettingsPanel(panel: SettingsPanel): ActionOutcome {
        val intent = when (panel) {
            SettingsPanel.BATTERY -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            SettingsPanel.WIFI -> Intent(Settings.ACTION_WIFI_SETTINGS)
            SettingsPanel.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            SettingsPanel.HOTSPOT -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            SettingsPanel.AIRPLANE_MODE -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            SettingsPanel.MOBILE_NETWORK -> Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
            SettingsPanel.SECURITY -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            SettingsPanel.APP_LOCK_OR_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${appContext.packageName}")
            }
            SettingsPanel.AUTOSTART_BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            SettingsPanel.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            SettingsPanel.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:${appContext.packageName}")
            }
            SettingsPanel.WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${appContext.packageName}")
            }
            SettingsPanel.DND_ACCESS -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            SettingsPanel.NOTIFICATION_LISTENER -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            SettingsPanel.MAIN_SETTINGS -> Intent(Settings.ACTION_SETTINGS)
        }

        val opened = openIntent(intent)
        return if (opened) {
            ActionOutcome(
                success = true,
                message = "Opened ${panel.displayName} settings panel (Android requires manual confirmation here; no restricted system toggle was altered silently).",
                openedSettingsOnly = true
            )
        } else {
            openIntent(Intent(Settings.ACTION_SETTINGS))
            ActionOutcome(
                success = false,
                message = "${panel.displayName} panel unavailable on this OEM; opened main Android Settings instead.",
                openedSettingsOnly = true
            )
        }
    }

    fun hasInternet(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isBluetoothEnabled(): Boolean {
        return try {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun openWebSearch(query: String): ActionOutcome {
        val clean = query.trim()
        if (clean.isBlank()) return ActionOutcome(false, "Please specify a search query.")
        if (!hasInternet()) {
            return ActionOutcome(
                success = false,
                message = "Internet is offline. Web search requires an active internet connection."
            )
        }
        val url = "https://www.google.com/search?q=${Uri.encode(clean)}"
        return if (openIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            ActionOutcome(true, "Opened web search for \"$clean\".")
        } else {
            ActionOutcome(false, "No web browser available to open search results.")
        }
    }

    fun openYouTubeSearch(query: String): ActionOutcome {
        val clean = query.trim()
        if (clean.isBlank()) return ActionOutcome(false, "Please specify what to search on YouTube.")
        if (!hasInternet()) {
            return ActionOutcome(
                success = false,
                message = "Internet is offline. YouTube search requires an active internet connection."
            )
        }
        val url = "https://www.youtube.com/results?search_query=${Uri.encode(clean)}"
        val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.google.android.youtube")
        }
        return if (openIntent(ytIntent) || openIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            ActionOutcome(true, "Opened YouTube search for \"$clean\".")
        } else {
            ActionOutcome(false, "Could not launch YouTube or browser for search.")
        }
    }

    fun getCurrentFormattedTime(): ActionOutcome {
        val formatter = java.text.SimpleDateFormat("h:mm a 'on' EEEE, MMMM d", java.util.Locale.getDefault())
        val formatted = formatter.format(java.util.Date())
        return ActionOutcome(true, "The current time is $formatted.")
    }

    fun hasCameraHardware(): Boolean {
        return try {
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        } catch (_: Exception) {
            false
        }
    }

    fun isWebSearchAvailable(): Boolean {
        if (!hasInternet()) return false
        return canResolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))
    }

    fun isYouTubeSearchAvailable(): Boolean {
        if (!hasInternet()) return false
        val url = Uri.parse("https://www.youtube.com/results?search_query=test")
        val ytAppIntent = Intent(Intent.ACTION_VIEW, url).setPackage("com.google.android.youtube")
        return canResolveActivity(ytAppIntent) || canResolveActivity(Intent(Intent.ACTION_VIEW, url))
    }

    private fun canResolveActivity(intent: Intent): Boolean {
        return try {
            val pm = appContext.packageManager
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            resolved.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    private fun openIntent(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

enum class SettingsPanel(val displayName: String) {
    BATTERY("Battery Saver"),
    WIFI("Wi-Fi"),
    BLUETOOTH("Bluetooth"),
    HOTSPOT("Hotspot & Wireless"),
    AIRPLANE_MODE("Airplane Mode"),
    MOBILE_NETWORK("Mobile Network"),
    SECURITY("Security"),
    APP_LOCK_OR_DETAILS("App Lock & Details"),
    AUTOSTART_BATTERY("Autostart & Battery Optimization"),
    ACCESSIBILITY("Accessibility"),
    OVERLAY("Display Over Other Apps"),
    WRITE_SETTINGS("Modify System Settings"),
    DND_ACCESS("Do Not Disturb Access"),
    NOTIFICATION_LISTENER("Notification Listener Access"),
    MAIN_SETTINGS("Android System Settings")
}
