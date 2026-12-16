package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

enum class MemoryCategory(val label: String) {
    PERSONAL("Personal"),
    PREFERENCES("Preferences"),
    FAMILY("Family"),
    WORK("Work"),
    VEHICLE("Vehicle")
}

enum class TaskPriority(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High")
}

enum class RepeatRule(val label: String) {
    ONCE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly")
}

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val modelName: String = "gemini-4-hydrogen",
    val lastMessagePreview: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val sessionId: String,
    val role: String, // "user", "model", "system"
    val content: String,
    val actionSummary: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "memory_facts")
data class MemoryFactEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val category: String = MemoryCategory.PERSONAL.name,
    val title: String,
    val content: String,
    val tagsCsv: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val content: String,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val notes: String = "",
    val completed: Boolean = false,
    val priority: String = TaskPriority.MEDIUM.name,
    val dueAtMillis: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val triggerAtMillis: Long,
    val repeatRule: String = RepeatRule.ONCE.name,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val name: String,
    val description: String,
    val category: String = "CUSTOM",
    val stepsJson: String = "[]",
    val requiresConfirmation: Boolean = true,
    val isBuiltIn: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "automation_logs")
data class AutomationLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val source: String, // "MACRO", "PHONE_CONTROL", "ACCESSIBILITY", "VISION", "VOICE"
    val summary: String,
    val status: String, // "SUCCESS", "RESTRICTED", "BLOCKED", "ERROR"
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "coding_sessions")
data class CodingSessionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val language: String = "Kotlin",
    val code: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "wiki_entries")
data class WikiEntryEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val topic: String = "General",
    val summary: String = "",
    val body: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "diagnostic_logs")
data class DiagnosticLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString().replace("-", ""),
    val level: String, // "INFO", "WARN", "ERROR"
    val component: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)
