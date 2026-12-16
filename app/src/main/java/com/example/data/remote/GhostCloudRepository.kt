package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.data.local.*
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class GhostCloudRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Google Sign-In is required for Cloud Sync.")
    }

    fun observeMemories(): Flow<List<FirestoreMemoryFact>> = observeUserSubcollection("memories")
    fun observeNotes(): Flow<List<FirestoreNoteItem>> = observeUserSubcollection("notes")
    fun observeTasks(): Flow<List<FirestoreTaskItem>> = observeUserSubcollection("tasks")
    fun observeReminders(): Flow<List<FirestoreReminderItem>> = observeUserSubcollection("reminders")
    fun observeMacros(): Flow<List<FirestoreMacroRoutine>> = observeUserSubcollection("macros")
    fun observeCodingSessions(): Flow<List<FirestoreCodingSession>> = observeUserSubcollection("codingSessions")
    fun observeWikiEntries(): Flow<List<FirestoreWikiEntry>> = observeUserSubcollection("wikiEntries")

    private inline fun <reified T> observeUserSubcollection(subcollection: String): Flow<List<T>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/$subcollection"
        emitAll(
            db.collection("users").document(uid).collection(subcollection)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun syncCustomUserName(customName: String): Result<Unit> {
        val clean = com.example.data.preferences.GhostCustomNameVault.sanitizeCustomName(customName)
        if (clean.isEmpty()) {
            return clearCustomUserName()
        }
        return upsertDocument(
            subcollection = "memories",
            docId = CUSTOM_USER_NAME_DOC_ID,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "category" to "PREFERENCES",
                    "title" to "What should Ghost AI call you?",
                    "content" to clean,
                    "tags" to listOf("personalization", "custom_user_name"),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "category" to "PREFERENCES",
                "title" to "What should Ghost AI call you?",
                "content" to clean,
                "tags" to listOf("personalization", "custom_user_name"),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun clearCustomUserName(): Result<Unit> {
        return deleteDocument("memories", CUSTOM_USER_NAME_DOC_ID)
    }

    suspend fun fetchCustomUserName(): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$CUSTOM_USER_NAME_DOC_ID"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("memories").document(CUSTOM_USER_NAME_DOC_ID)
            docPath = ref.path
            val snap = ref.get().await()
            val raw = if (snap.exists()) snap.getString("content").orEmpty() else ""
            Result.success(com.example.data.preferences.GhostCustomNameVault.sanitizeCustomName(raw))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    companion object {
        const val CUSTOM_USER_NAME_DOC_ID = "pref_custom_user_name"
    }

    suspend fun syncMemory(fact: MemoryFactEntity): Result<Unit> {
        val tags = fact.tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(10)
        return upsertDocument(
            subcollection = "memories",
            docId = fact.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "category" to fact.category,
                    "title" to fact.title.take(120),
                    "content" to fact.content.take(4000),
                    "tags" to tags,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "category" to fact.category,
                "title" to fact.title.take(120),
                "content" to fact.content.take(4000),
                "tags" to tags,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncNote(note: NoteEntity): Result<Unit> {
        return upsertDocument(
            subcollection = "notes",
            docId = note.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "title" to note.title.take(160),
                    "content" to note.content.take(20000),
                    "pinned" to note.pinned,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "title" to note.title.take(160),
                "content" to note.content.take(20000),
                "pinned" to note.pinned,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncTask(task: TaskEntity): Result<Unit> {
        val baseUpdate = mutableMapOf<String, Any>(
            "title" to task.title.take(180),
            "notes" to task.notes.take(4000),
            "completed" to task.completed,
            "priority" to task.priority,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        task.dueAtMillis?.let { if (it >= 0L) baseUpdate["dueAtMillis"] = it }

        return upsertDocument(
            subcollection = "tasks",
            docId = task.id,
            createPayload = { uid ->
                mutableMapOf<String, Any>(
                    "userId" to uid,
                    "title" to task.title.take(180),
                    "notes" to task.notes.take(4000),
                    "completed" to task.completed,
                    "priority" to task.priority,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).apply {
                    task.dueAtMillis?.let { if (it >= 0L) put("dueAtMillis", it) }
                }
            },
            updatePayload = baseUpdate
        )
    }

    suspend fun syncReminder(reminder: ReminderEntity): Result<Unit> {
        val safeTrigger = reminder.triggerAtMillis.coerceAtLeast(1L)
        return upsertDocument(
            subcollection = "reminders",
            docId = reminder.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "title" to reminder.title.take(180),
                    "triggerAtMillis" to safeTrigger,
                    "repeatRule" to reminder.repeatRule,
                    "enabled" to reminder.enabled,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "title" to reminder.title.take(180),
                "triggerAtMillis" to safeTrigger,
                "repeatRule" to reminder.repeatRule,
                "enabled" to reminder.enabled,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncMacro(macro: MacroEntity): Result<Unit> {
        return upsertDocument(
            subcollection = "macros",
            docId = macro.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "name" to macro.name.take(120),
                    "description" to macro.description.take(1000),
                    "category" to macro.category.take(60),
                    "stepsJson" to macro.stepsJson.ifBlank { "[]" }.take(16000),
                    "requiresConfirmation" to macro.requiresConfirmation,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "name" to macro.name.take(120),
                "description" to macro.description.take(1000),
                "category" to macro.category.take(60),
                "stepsJson" to macro.stepsJson.ifBlank { "[]" }.take(16000),
                "requiresConfirmation" to macro.requiresConfirmation,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncChatSession(session: ChatSessionEntity): Result<Unit> {
        return upsertDocument(
            subcollection = "chatSessions",
            docId = session.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "title" to session.title.take(160),
                    "modelName" to session.modelName.take(80),
                    "lastMessagePreview" to session.lastMessagePreview.take(500),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "title" to session.title.take(160),
                "modelName" to session.modelName.take(80),
                "lastMessagePreview" to session.lastMessagePreview.take(500),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncCodingSession(session: CodingSessionEntity): Result<Unit> {
        return upsertDocument(
            subcollection = "codingSessions",
            docId = session.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "title" to session.title.take(160),
                    "language" to session.language.take(50),
                    "code" to session.code.take(100000),
                    "notes" to session.notes.take(20000),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "title" to session.title.take(160),
                "language" to session.language.take(50),
                "code" to session.code.take(100000),
                "notes" to session.notes.take(20000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun syncWikiEntry(entry: WikiEntryEntity): Result<Unit> {
        return upsertDocument(
            subcollection = "wikiEntries",
            docId = entry.id,
            createPayload = { uid ->
                mapOf(
                    "userId" to uid,
                    "title" to entry.title.take(160),
                    "topic" to entry.topic.take(80),
                    "summary" to entry.summary.take(1000),
                    "body" to entry.body.ifBlank { entry.title }.take(50000),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            },
            updatePayload = mapOf(
                "title" to entry.title.take(160),
                "topic" to entry.topic.take(80),
                "summary" to entry.summary.take(1000),
                "body" to entry.body.ifBlank { entry.title }.take(50000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
    }

    suspend fun deleteDocument(subcollection: String, docId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/$subcollection/$docId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection(subcollection).document(docId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private suspend fun upsertDocument(
        subcollection: String,
        docId: String,
        createPayload: (String) -> Map<String, Any>,
        updatePayload: Map<String, Any>
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/$subcollection/$docId"
        return try {
            val uid = requireUserId()
            require(docId.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) {
                "Invalid document ID format: $docId"
            }
            val ref = db.collection("users").document(uid).collection(subcollection).document(docId)
            docPath = ref.path
            val snapshot = ref.get().await()
            if (snapshot.exists()) {
                ref.update(updatePayload).await()
            } else {
                ref.set(createPayload(uid)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
