package com.example.automation

import android.media.AudioManager

sealed interface CommandIntent {
    data object VolumeUp : CommandIntent
    data object VolumeDown : CommandIntent
    data object Mute : CommandIntent
    data object Unmute : CommandIntent
    data class SetBrightness(val percent: Int) : CommandIntent
    data class SetDnd(val enabled: Boolean) : CommandIntent
    data class SetAutoRotate(val enabled: Boolean) : CommandIntent
    data class SetRinger(val mode: Int) : CommandIntent
    data class ToggleFlashlight(val enable: Boolean?) : CommandIntent
    data object WakeScreen : CommandIntent
    data class OpenApp(val target: String) : CommandIntent
    data class NavigateInApp(val route: String, val label: String) : CommandIntent
    data class OpenDialer(val number: String?) : CommandIntent
    data object OpenCamera : CommandIntent
    data object TellTime : CommandIntent
    data object StopListening : CommandIntent
    data object TakeScreenshot : CommandIntent
    data object OpenNotifications : CommandIntent
    data object OpenQuickSettings : CommandIntent
    data class OpenSettings(val panel: SettingsPanel) : CommandIntent

    // Accessibility
    data class TapText(val target: String) : CommandIntent
    data class TapBadge(val number: Int) : CommandIntent
    data object ScrollDown : CommandIntent
    data object ScrollUp : CommandIntent
    data object SwipeLeft : CommandIntent
    data object SwipeRight : CommandIntent
    data object Back : CommandIntent
    data object Home : CommandIntent
    data object Recents : CommandIntent
    data class TypeText(val text: String) : CommandIntent
    data object ClearText : CommandIntent
    data object DeleteLastWord : CommandIntent
    data object ReadScreen : CommandIntent
    data object StopAutomation : CommandIntent

    // Memory & Productivity
    data class RememberFact(val text: String) : CommandIntent
    data class ForgetFact(val query: String) : CommandIntent
    data class SearchMemory(val query: String) : CommandIntent
    data object ShowMemory : CommandIntent
    data class CreateNote(val content: String) : CommandIntent
    data class CreateTask(val title: String) : CommandIntent
    data class RunMacro(val macroName: String) : CommandIntent

    // Communications
    data class ConfirmCall(val target: String) : CommandIntent
    data class ConfirmWhatsApp(val target: String, val message: String) : CommandIntent
    data class ConfirmSms(val target: String, val message: String) : CommandIntent

    // Online Search & Media Queries
    data class SearchWeb(val query: String) : CommandIntent
    data class SearchYouTube(val query: String) : CommandIntent

    // Fallback to Gemini AI
    data object GeneralAiQuery : CommandIntent
}

object GhostCommandInterpreter {

    private fun stripLeadingConnectorWords(raw: String): String {
        return raw.trim(' ', ':', '.', '?')
            .replace(Regex("^(for|about|on)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun parse(rawInput: String): CommandIntent {
        val text = rawInput.trim()
        val lower = text.lowercase()

        return when {
            // Stop / Pause Voice Listening vs Automation
            lower == "stop listening" || lower == "stop voice" || lower == "stop mic" ||
                lower == "stop microphone" || lower == "band karo" || lower == "sunna band karo" ||
                lower == "pause listening" || lower.contains("सुनना बंद") || lower == "बंद करो" ||
                lower.contains("سننا بند") ->
                CommandIntent.StopListening

            // Stop Automation
            lower == "stop" || lower.contains("stop automation") || lower == "bas karo" ->
                CommandIntent.StopAutomation

            // Tell Current Time
            lower.contains("tell me the time") || lower.contains("what time is it") ||
                lower.contains("what is the time") || lower.contains("current time") ||
                lower == "time" || lower.contains("time kya hai") || lower.contains("time batao") ||
                lower.contains("kya time hua") || lower.contains("samay kya") || lower.contains("waqt kya") ||
                lower.contains("waqt bata") || lower.contains("समय") || lower.contains("वक्त") ||
                lower.contains("وقت") ->
                CommandIntent.TellTime

            // Volume
            lower.contains("volume up") || lower.contains("increase volume") || lower.contains("awaz barhao") ->
                CommandIntent.VolumeUp
            lower.contains("volume down") || lower.contains("decrease volume") || lower.contains("awaz kam") ->
                CommandIntent.VolumeDown
            lower == "unmute" || lower.contains("unmute volume") ->
                CommandIntent.Unmute
            lower == "mute" || lower.contains("mute volume") || lower.contains("awaz band") ->
                CommandIntent.Mute

            // Brightness
            lower.contains("brightness up") || lower.contains("increase brightness") ->
                CommandIntent.SetBrightness(85)
            lower.contains("brightness down") || lower.contains("decrease brightness") ->
                CommandIntent.SetBrightness(35)
            lower.contains("brightness") -> {
                val pct = Regex("\\d{1,3}").find(lower)?.value?.toIntOrNull() ?: 70
                CommandIntent.SetBrightness(pct)
            }

            // Flashlight (specific ON/OFF phrases checked before generic toggle)
            lower.contains("turn on flashlight") || lower.contains("turn flashlight on") ||
                lower.contains("flashlight on") || lower.contains("torch on") ||
                lower.contains("turn on torch") || lower.contains("turn torch on") ||
                lower.contains("flashlight jalao") ->
                CommandIntent.ToggleFlashlight(true)
            lower.contains("turn off flashlight") || lower.contains("turn flashlight off") ||
                lower.contains("flashlight off") || lower.contains("torch off") ||
                lower.contains("turn off torch") || lower.contains("turn torch off") ||
                lower.contains("flashlight band") ->
                CommandIntent.ToggleFlashlight(false)
            lower.contains("flashlight") || lower.contains("torch") ->
                CommandIntent.ToggleFlashlight(null)

            // DND & Ringer & Auto-rotation
            lower.contains("dnd on") || lower.contains("do not disturb on") ->
                CommandIntent.SetDnd(true)
            lower.contains("dnd off") || lower.contains("do not disturb off") ->
                CommandIntent.SetDnd(false)
            lower.contains("auto rotation on") || lower.contains("auto rotate on") ->
                CommandIntent.SetAutoRotate(true)
            lower.contains("auto rotation off") || lower.contains("auto rotate off") ->
                CommandIntent.SetAutoRotate(false)
            lower.contains("vibrate mode") || lower == "vibrate" ->
                CommandIntent.SetRinger(AudioManager.RINGER_MODE_VIBRATE)
            lower.contains("silent mode") -> CommandIntent.SetRinger(AudioManager.RINGER_MODE_SILENT)
            lower.contains("normal ringer") -> CommandIntent.SetRinger(AudioManager.RINGER_MODE_NORMAL)
            lower.contains("wake screen") -> CommandIntent.WakeScreen

            // Accessibility navigation & gestures
            lower == "back" || lower == "go back" || lower == "peeche" -> CommandIntent.Back
            lower == "home" || lower == "go home" -> CommandIntent.Home
            lower == "recents" || lower == "recent apps" -> CommandIntent.Recents
            lower.contains("screenshot") -> CommandIntent.TakeScreenshot
            lower.contains("read screen") || lower.contains("screen parho") -> CommandIntent.ReadScreen
            lower.contains("scroll down") || lower.contains("neeche scroll") -> CommandIntent.ScrollDown
            lower.contains("scroll up") || lower.contains("upar scroll") -> CommandIntent.ScrollUp
            lower.contains("swipe left") -> CommandIntent.SwipeLeft
            lower.contains("swipe right") -> CommandIntent.SwipeRight
            lower.contains("clear text") -> CommandIntent.ClearText
            lower.contains("delete last word") -> CommandIntent.DeleteLastWord
            lower.startsWith("type ") -> CommandIntent.TypeText(text.drop(5).trim())
            lower.startsWith("tap ") || lower.startsWith("click ") -> {
                val arg = text.substringAfter(' ').trim()
                val num = arg.toIntOrNull()
                if (num != null) CommandIntent.TapBadge(num) else CommandIntent.TapText(arg)
            }

            // Notification shade / Quick Settings / System Settings panels
            lower.contains("notification shade") || lower.contains("open notifications") ->
                CommandIntent.OpenNotifications
            lower.contains("quick settings") -> CommandIntent.OpenQuickSettings
            lower.contains("battery settings") -> CommandIntent.OpenSettings(SettingsPanel.BATTERY)
            lower.contains("wifi settings") || lower.contains("wi-fi settings") ||
                lower == "wifi on" || lower == "wifi off" ||
                lower == "wi-fi on" || lower == "wi-fi off" ||
                lower.contains("turn on wifi") || lower.contains("turn off wifi") ->
                CommandIntent.OpenSettings(SettingsPanel.WIFI)
            lower.contains("bluetooth settings") ||
                lower == "bluetooth on" || lower == "bluetooth off" ||
                lower.contains("turn on bluetooth") || lower.contains("turn off bluetooth") ->
                CommandIntent.OpenSettings(SettingsPanel.BLUETOOTH)
            lower.contains("hotspot settings") -> CommandIntent.OpenSettings(SettingsPanel.HOTSPOT)
            lower.contains("airplane mode") -> CommandIntent.OpenSettings(SettingsPanel.AIRPLANE_MODE)
            lower.contains("mobile network") -> CommandIntent.OpenSettings(SettingsPanel.MOBILE_NETWORK)
            lower.contains("security settings") -> CommandIntent.OpenSettings(SettingsPanel.SECURITY)
            lower.contains("app lock") -> CommandIntent.OpenSettings(SettingsPanel.APP_LOCK_OR_DETAILS)
            lower.contains("autostart") -> CommandIntent.OpenSettings(SettingsPanel.AUTOSTART_BATTERY)
            lower == "system settings" || lower == "open system settings" ||
                lower == "android settings" || lower == "open android settings" ||
                lower == "phone settings" || lower == "open phone settings" ||
                lower == "device settings" ->
                CommandIntent.OpenSettings(SettingsPanel.MAIN_SETTINGS)

            // In-App GHOST AI Screen Navigation
            lower == "open settings" || lower == "settings" || lower == "open app settings" ||
                lower == "go to settings" || lower == "settings kholo" ->
                CommandIntent.NavigateInApp("settings", "Settings")
            lower == "open dashboard" || lower == "go to dashboard" || lower == "dashboard" ||
                lower == "open home" || lower == "go to home" || lower == "dashboard kholo" ->
                CommandIntent.NavigateInApp("dashboard", "Dashboard")
            lower == "open chat" || lower == "open ai chat" || lower == "go to chat" ->
                CommandIntent.NavigateInApp("chat", "AI Chat")
            lower == "open voice" || lower == "open voice assistant" || lower == "open voice hud" ->
                CommandIntent.NavigateInApp("voice", "Voice Assistant")
            lower == "open permissions" || lower == "open permission center" ->
                CommandIntent.NavigateInApp("permissions", "Permission Center")
            lower == "open companion" || lower == "open floating companion" ->
                CommandIntent.NavigateInApp("floating_companion", "Floating Companion")

            // Camera & Dialer
            lower == "open camera" || lower == "launch camera" || lower == "camera kholo" ||
                lower == "open the camera" ->
                CommandIntent.OpenCamera
            lower == "dial" || lower == "dialer" || lower == "open dialer" || lower == "open phone dialer" ->
                CommandIntent.OpenDialer(null)
            lower.startsWith("dial ") ->
                CommandIntent.OpenDialer(text.drop(5).trim().ifBlank { null })

            // Memory commands
            lower.startsWith("remember this") || lower.startsWith("remember that") || lower.startsWith("yaad rakho") -> {
                val body = text.substringAfter("this", text.substringAfter("that", text.substringAfter("rakho", text))).trim(' ', ':')
                CommandIntent.RememberFact(body.ifBlank { text })
            }
            lower.startsWith("forget ") || lower.startsWith("bhool jao ") ->
                CommandIntent.ForgetFact(text.substringAfter(' ').trim())
            lower.startsWith("search my memory") || lower.startsWith("search memory") ->
                CommandIntent.SearchMemory(text.substringAfter("memory").trim())
            lower.contains("show saved facts") || lower.contains("show my memory") ->
                CommandIntent.ShowMemory

            // Notes / Tasks / Macros
            lower.startsWith("add note ") || lower.startsWith("save note ") ->
                CommandIntent.CreateNote(text.substringAfter("note ").trim())
            lower.startsWith("add task ") || lower.startsWith("create task ") ->
                CommandIntent.CreateTask(text.substringAfter("task ").trim())
            lower.contains("morning briefing") -> CommandIntent.RunMacro("Morning Briefing")
            lower.contains("bedtime") || lower.contains("wind down") -> CommandIntent.RunMacro("Bedtime Wind-Down")
            lower.contains("driving focus") -> CommandIntent.RunMacro("Driving Focus")
            lower.contains("deep work") -> CommandIntent.RunMacro("Deep Work")

            // Calls & Messages (confirmation gated)
            lower.startsWith("call ") -> CommandIntent.ConfirmCall(text.drop(5).trim())
            lower.startsWith("whatsapp ") -> {
                val rest = text.drop(9).trim()
                val parts = rest.split(":", limit = 2)
                CommandIntent.ConfirmWhatsApp(parts[0].trim(), parts.getOrNull(1)?.trim().orEmpty())
            }
            lower.startsWith("sms ") || lower.startsWith("text ") -> {
                val rest = text.substringAfter(' ').trim()
                val parts = rest.split(":", limit = 2)
                CommandIntent.ConfirmSms(parts[0].trim(), parts.getOrNull(1)?.trim().orEmpty())
            }

            // Online Web & YouTube Search
            lower.startsWith("search youtube ") || lower.startsWith("youtube search ") || lower.startsWith("play on youtube ") -> {
                val ytIdx = lower.indexOf("youtube")
                val rawAfter = if (ytIdx >= 0) text.substring(ytIdx + "youtube".length) else text.substringAfter(' ')
                val trimmedAfter = rawAfter.trimStart()
                val afterSearch = if (trimmedAfter.startsWith("search", ignoreCase = true)) {
                    trimmedAfter.drop("search".length)
                } else {
                    trimmedAfter
                }
                val query = stripLeadingConnectorWords(afterSearch)
                CommandIntent.SearchYouTube(query.ifBlank { text })
            }
            lower.startsWith("youtube ") -> {
                val query = stripLeadingConnectorWords(text.drop(8))
                CommandIntent.SearchYouTube(query.ifBlank { text })
            }
            lower.startsWith("search google ") || lower.startsWith("google ") ||
                lower.startsWith("search web ") || lower.startsWith("search internet ") ||
                lower.startsWith("search online ") -> {
                val stripped = text.substringAfter(' ').trim()
                    .removePrefix("google ").removePrefix("Google ")
                    .removePrefix("web ").removePrefix("Web ")
                    .removePrefix("internet ").removePrefix("Internet ")
                    .removePrefix("online ").removePrefix("Online ")
                val query = stripLeadingConnectorWords(stripped)
                CommandIntent.SearchWeb(query.ifBlank { text })
            }

            // App launcher aliases: open / kholo / launch / start
            lower.startsWith("open ") || lower.startsWith("launch ") || lower.startsWith("start ") -> {
                val target = text.substringAfter(' ').trim()
                CommandIntent.OpenApp(target)
            }
            lower.endsWith(" kholo") -> {
                val target = text.dropLast(6).trim()
                CommandIntent.OpenApp(target)
            }

            else -> CommandIntent.GeneralAiQuery
        }
    }
}
