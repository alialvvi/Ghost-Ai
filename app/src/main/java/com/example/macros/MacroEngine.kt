package com.example.macros

import com.example.automation.PhoneControlEngine
import com.example.automation.SettingsPanel
import com.example.comms.CommunicationsManager
import com.example.comms.GhostNotificationListenerService
import com.example.data.local.*
import com.example.data.preferences.GhostSettings
import com.example.voice.GhostVoiceEngine
import com.example.workspaces.MarketDataService
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MacroExecutionReport(
    val macroName: String,
    val summary: String,
    val stepsCompleted: Int,
    val cancelled: Boolean = false
)

class MacroEngine(
    private val phoneControl: PhoneControlEngine,
    private val comms: CommunicationsManager,
    private val voiceEngine: GhostVoiceEngine,
    private val database: GhostDatabase
) {
    @Volatile
    private var stopRequested = false

    fun requestStop() {
        stopRequested = true
    }

    suspend fun ensureBuiltInPresetsSeeded() {
        val existing = database.macroDao().getAllOnce()
        val existingNames = existing.map { it.name }.toSet()

        val presets = listOf(
            MacroEntity(
                id = "preset_morning_briefing",
                name = "Morning Briefing",
                description = "Time/date, configured city weather, active notifications, calendar agenda, and daily reminders.",
                category = "MORNING",
                stepsJson = JSONArray().apply {
                    put(JSONObject().put("type", "BRIEFING"))
                }.toString(),
                requiresConfirmation = false,
                isBuiltIn = true
            ),
            MacroEntity(
                id = "preset_bedtime_winddown",
                name = "Bedtime Wind-Down",
                description = "DND access/toggle, tomorrow's reminder summary, and sleep preparation checklist.",
                category = "BEDTIME",
                stepsJson = JSONArray().apply {
                    put(JSONObject().put("type", "DND_ON"))
                    put(JSONObject().put("type", "BEDTIME_SUMMARY"))
                }.toString(),
                requiresConfirmation = true,
                isBuiltIn = true
            ),
            MacroEntity(
                id = "preset_driving_focus",
                name = "Driving Focus",
                description = "Hands-free driving summary, notification readout, and voice-first safety prompt.",
                category = "DRIVING",
                stepsJson = JSONArray().apply {
                    put(JSONObject().put("type", "DRIVING_HUD"))
                }.toString(),
                requiresConfirmation = false,
                isBuiltIn = true
            ),
            MacroEntity(
                id = "preset_deep_work",
                name = "Deep Work",
                description = "Notification DND check, 25-minute focus briefing, and top uncompleted tasks.",
                category = "FOCUS",
                stepsJson = JSONArray().apply {
                    put(JSONObject().put("type", "DND_ON"))
                    put(JSONObject().put("type", "DEEP_WORK_BRIEF"))
                }.toString(),
                requiresConfirmation = true,
                isBuiltIn = true
            )
        )

        presets.forEach { preset ->
            if (preset.name !in existingNames) {
                database.macroDao().upsert(preset)
            }
        }
    }

    suspend fun runMacro(macro: MacroEntity, settings: GhostSettings): MacroExecutionReport {
        stopRequested = false
        val steps = try {
            JSONArray(macro.stepsJson)
        } catch (_: Exception) {
            JSONArray()
        }

        val logParts = mutableListOf<String>()
        var completedCount = 0

        for (i in 0 until steps.length()) {
            if (stopRequested) {
                logParts.add("Stopped by user at step ${i + 1}.")
                break
            }
            val obj = steps.optJSONObject(i) ?: continue
            val type = obj.optString("type")
            val arg = obj.optString("arg")

            val stepOutcome = when (type) {
                "BRIEFING" -> buildMorningBriefing(settings.weatherCity)
                "BEDTIME_SUMMARY" -> buildBedtimeSummary()
                "DRIVING_HUD" -> buildDrivingSummary()
                "DEEP_WORK_BRIEF" -> buildDeepWorkSummary()
                "DND_ON" -> phoneControl.setDoNotDisturb(true).message
                "DND_OFF" -> phoneControl.setDoNotDisturb(false).message
                "VOLUME_UP" -> phoneControl.volumeUp().message
                "VOLUME_DOWN" -> phoneControl.volumeDown().message
                "FLASHLIGHT_ON" -> phoneControl.toggleFlashlight(true).message
                "FLASHLIGHT_OFF" -> phoneControl.toggleFlashlight(false).message
                "OPEN_APP" -> phoneControl.openAppByNameOrPackage(arg).message
                "OPEN_SETTINGS" -> {
                    val panel = SettingsPanel.entries.firstOrNull { it.name == arg } ?: SettingsPanel.BATTERY
                    phoneControl.openSettingsPanel(panel).message
                }
                "SPEAK" -> {
                    voiceEngine.speak(arg)
                    "Spoke: \"$arg\""
                }
                "WAIT_MS" -> {
                    val ms = arg.toLongOrNull()?.coerceIn(200L, 10_000L) ?: 1000L
                    delay(ms)
                    "Waited ${ms}ms"
                }
                else -> "Executed $type"
            }

            logParts.add(stepOutcome)
            completedCount++
        }

        val finalSummary = logParts.joinToString("\n• ", prefix = "• ")
        if (settings.autoSpeakReplies && !stopRequested) {
            voiceEngine.speak(logParts.firstOrNull() ?: "${macro.name} completed.")
        }

        database.macroDao().insertLog(
            AutomationLogEntity(
                source = "MACRO",
                summary = "${macro.name}: ${logParts.joinToString(" | ").take(220)}",
                status = if (stopRequested) "BLOCKED" else "SUCCESS"
            )
        )

        return MacroExecutionReport(
            macroName = macro.name,
            summary = finalSummary,
            stepsCompleted = completedCount,
            cancelled = stopRequested
        )
    }

    private suspend fun buildMorningBriefing(city: String): String {
        val nowStr = SimpleDateFormat("EEEE, MMM d • h:mm a", Locale.getDefault()).format(Date())
        val weather = MarketDataService.fetchBriefWeather(city)
        val notifs = GhostNotificationListenerService.notifications.value
        val events = comms.getUpcomingCalendarEvents()
        val reminders = database.reminderDao().getAllOnce().filter { it.enabled }

        return buildString {
            append("Morning Briefing ($nowStr). ")
            append("Weather: $weather. ")
            append("Active notifications: ${notifs.size}. ")
            if (events.isNotEmpty()) {
                append("Next event: ${events.first().title}. ")
            } else {
                append("Calendar: no upcoming events accessible. ")
            }
            append("Enabled reminders: ${reminders.size}.")
        }
    }

    private suspend fun buildBedtimeSummary(): String {
        val reminders = database.reminderDao().getAllOnce().filter { it.enabled }
        val openTasks = database.taskDao().getAllOnce().count { !it.completed }
        return "Bedtime Wind-Down ready. You have $openTasks open task(s) and ${reminders.size} scheduled reminder(s) for tomorrow."
    }

    private fun buildDrivingSummary(): String {
        val notifs = GhostNotificationListenerService.notifications.value
        val latest = notifs.firstOrNull()
        return if (latest != null) {
            "Driving Focus active. Latest notification from ${latest.title}: ${latest.text.take(80)}. Voice-first interaction ready."
        } else {
            "Driving Focus active. No unread notifications. Eyes on the road — use Ghost Voice for hands-free commands."
        }
    }

    private suspend fun buildDeepWorkSummary(): String {
        val topTasks = database.taskDao().getAllOnce().filter { !it.completed }.take(3)
        val taskText = if (topTasks.isEmpty()) "No pending tasks." else topTasks.joinToString(", ") { it.title }
        return "Deep Work engaged. Top focus targets: $taskText"
    }
}
