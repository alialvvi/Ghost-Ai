package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryFactEntity
import com.example.data.preferences.LanguageMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "GhostAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class GhostAiModelSpec(
    val id: String,
    val label: String,
    val description: String
)

val SUPPORTED_GHOST_MODELS = listOf(
    GhostAiModelSpec("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship speed & multimodal reasoning (Default)"),
    GhostAiModelSpec("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Ultra-fast low-latency assistant"),
    GhostAiModelSpec("gemini-3.8-flash", "Gemini 3.8 Flash", "General-purpose flash intelligence")
)

class GhostAiRepository(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    init {
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isOnline.value = true
                }

                override fun onLost(network: Network) {
                    _isOnline.value = checkCurrentConnectivity()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback: ${e.message}")
        }
    }

    private fun checkCurrentConnectivity(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun thinkingLevelForModel(modelName: String): ThinkingLevel = when (modelName) {
        "gemini-3.5-flash-lite" -> ThinkingLevel.MINIMAL
        else -> ThinkingLevel.LOW // gemini-4-hydrogen and gemini-3.8-flash reject MINIMAL
    }

    @Volatile
    private var assistantIdentityName: String = "GHOST AI"

    @Volatile
    private var customPersonalityPrompt: String = ""

    @Volatile
    private var preferredUserNickname: String = ""

    fun updateAssistantIdentity(name: String, personalityPrompt: String, userNickname: String = "") {
        assistantIdentityName = name.ifBlank { "GHOST AI" }
        customPersonalityPrompt = personalityPrompt.trim()
        preferredUserNickname = userNickname.trim()
    }

    private fun buildSystemInstruction(languageMode: LanguageMode, memories: List<MemoryFactEntity>): Content {
        val memoryBlock = if (memories.isEmpty()) {
            "No saved personal facts yet."
        } else {
            memories.take(20).joinToString("\n") { "- [${it.category}] ${it.title}: ${it.content}" }
        }
        val langInstruction = when (languageMode) {
            LanguageMode.ENGLISH -> "Respond primarily in crisp, authoritative English."
            LanguageMode.URDU -> "Respond in natural, clear Urdu (اردو script) with accurate technical terms when needed."
            LanguageMode.ROMAN_URDU -> "Respond in natural Roman Urdu (e.g., 'Bilkul, main abhi check karta hoon...') mixed with clear English tech terms."
        }
        val identityLine = if (customPersonalityPrompt.isNotBlank()) {
            customPersonalityPrompt
        } else {
            "Personality: tactical, composed, sharp, loyal, never robotic filler."
        }
        val nicknameLine = if (preferredUserNickname.isNotBlank()) {
            "Address the user naturally as \"$preferredUserNickname\" when appropriate."
        } else {
            ""
        }
        return content {
            text(
                """
                You are $assistantIdentityName, a deep-voiced, calm, futuristic male personal AI assistant running natively on Android.
                $identityLine
                $nicknameLine
                $langInstruction
                Capabilities & Honesty Rules:
                - You can interpret phone commands, accessibility actions, memory operations, notes/tasks/reminders, macros, live screen vision, camera intelligence, web/YouTube search, and workspace tasks.
                - Never claim a restricted Android action succeeded if only a settings panel was opened or permission is required.
                - Ask concise follow-up questions if an ambiguous request lacks required parameters (e.g., contact name, time, or target app).
                User Long-Term Memory Context:
                $memoryBlock
                """.trimIndent()
            )
        }
    }

    private fun createGenerativeModel(
        modelName: String,
        systemInstruction: Content? = null,
        responseSchema: Schema? = null,
        maxTokens: Int? = null
    ): GenerativeModel {
        val level = thinkingLevelForModel(modelName)
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
                if (responseSchema != null) {
                    responseMimeType = "application/json"
                    this.responseSchema = responseSchema
                    maxOutputTokens = maxTokens ?: 4096
                } else if (maxTokens != null) {
                    maxOutputTokens = maxTokens
                }
            },
            systemInstruction = systemInstruction
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primaryModelName: String,
        systemInstruction: Content? = null,
        responseSchema: Schema? = null,
        maxTokens: Int? = null,
        block: suspend (GenerativeModel) -> T
    ): T {
        val primary = createGenerativeModel(primaryModelName, systemInstruction, responseSchema, maxTokens)
        if (primaryModelName == "gemini-3.5-flash-lite") {
            return withTimeout(FALLBACK_TIMEOUT_MS) { block(primary) }
        }
        val fallback = createGenerativeModel("gemini-3.5-flash-lite", systemInstruction, responseSchema, maxTokens)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $primaryModelName timed out; falling back to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model $primaryModelName hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    fun streamChatReply(
        modelName: String,
        languageMode: LanguageMode,
        memories: List<MemoryFactEntity>,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): Flow<String> = flow {
        val sys = buildSystemInstruction(languageMode, memories)
        val chatHistory = history.takeLast(14).mapNotNull { msg ->
            when (msg.role) {
                "user" -> content("user") { text(msg.content) }
                "model" -> content("model") { text(msg.content) }
                else -> null
            }
        }
        val accumulated = StringBuilder()
        runWithFallback(modelName, systemInstruction = sys) { model ->
            val chat = model.startChat(history = chatHistory)
            accumulated.clear()
            chat.sendMessageStream(userPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }
    }

    fun streamTextPrompt(
        modelName: String = "gemini-4-hydrogen",
        systemPrompt: String? = null,
        prompt: String
    ): Flow<String> = flow {
        val sys = systemPrompt?.let { content { text(it) } }
        val accumulated = StringBuilder()
        runWithFallback(modelName, systemInstruction = sys) { model ->
            accumulated.clear()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }
    }

    fun streamMultimodalBitmap(
        modelName: String = "gemini-4-hydrogen",
        bitmap: Bitmap,
        prompt: String,
        systemPrompt: String? = null
    ): Flow<String> = flow {
        val scaled = scaleBitmapIfNeeded(bitmap, maxDim = 1600)
        val sys = systemPrompt?.let { content { text(it) } }
        val inputContent = content {
            image(scaled)
            text(prompt)
        }
        val accumulated = StringBuilder()
        runWithFallback(modelName, systemInstruction = sys) { model ->
            accumulated.clear()
            model.generateContentStream(inputContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Vision model returned an empty response.")
        }
    }

    suspend fun generateStructuredJson(
        modelName: String = "gemini-4-hydrogen",
        schema: Schema,
        prompt: String,
        maxTokens: Int = 4096
    ): String {
        return runWithFallback(
            primaryModelName = modelName,
            responseSchema = schema,
            maxTokens = maxTokens
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
    }

    suspend fun pingGemini(modelName: String): GeminiDiagnosticResult {
        val start = System.currentTimeMillis()
        if (!isOnline.value) {
            return GeminiDiagnosticResult(
                success = false,
                modelUsed = modelName,
                latencyMs = 0L,
                detail = "Device reports no active internet connection."
            )
        }
        return try {
            val reply = StringBuilder()
            streamTextPrompt(
                modelName = modelName,
                prompt = "Respond with only the words: GHOST ONLINE"
            ).collect { partial ->
                reply.clear()
                reply.append(partial)
            }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            GeminiDiagnosticResult(
                success = true,
                modelUsed = modelName,
                latencyMs = elapsed,
                detail = reply.toString().trim().take(80).ifBlank { "GHOST ONLINE" }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            GeminiDiagnosticResult(
                success = false,
                modelUsed = modelName,
                latencyMs = elapsed,
                detail = formatFriendlyError(e)
            )
        }
    }

    private fun scaleBitmapIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val width = src.width
        val height = src.height
        if (width <= maxDim && height <= maxDim) return src
        val ratio = minOf(maxDim.toFloat() / width, maxDim.toFloat() / height)
        val newW = (width * ratio).toInt().coerceAtLeast(1)
        val newH = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    companion object {
        fun formatFriendlyError(error: Throwable): String {
            val msg = error.message.orEmpty()
            val lower = msg.lowercase()
            return when {
                error is QuotaExceededException || "quota" in lower || "429" in lower || "resource_exhausted" in lower ->
                    "Gemini quota or rate limit reached. Wait a moment or switch to Gemini 3.5 Flash-Lite in Settings."
                error is RequestTimeoutException || error is TimeoutCancellationException || "timed out" in lower || "deadline exceeded" in lower ->
                    "Gemini request timed out. Check connection stability and retry."
                "app check" in lower || "401" in lower || "403" in lower ->
                    "Firebase App Check or AI Logic authorization failed. Verify release/debug App Check token and internet connectivity."
                "unknownhost" in lower || "unable to resolve host" in lower || "failed to connect" in lower || "network" in lower ->
                    "Unable to reach Gemini cloud servers. Verify your internet connection."
                "503" in lower || "overloaded" in lower || "unavailable" in lower ->
                    "Gemini service is temporarily busy. Please retry shortly."
                msg.isNotBlank() -> msg
                else -> "Gemini AI request failed."
            }
        }

        val studyPackSchema = Schema.obj(
            properties = mapOf(
                "topic" to Schema.string("Study topic title"),
                "summary" to Schema.string("Clear conceptual explanation"),
                "flashcards" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "front" to Schema.string("Question or prompt"),
                            "back" to Schema.string("Concise answer")
                        )
                    )
                ),
                "quiz" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "question" to Schema.string("Multiple choice question"),
                            "options" to Schema.array(Schema.string("Choice option")),
                            "correctIndex" to Schema.integer("Zero-based index of the correct option"),
                            "explanation" to Schema.string("Why this answer is correct")
                        )
                    )
                ),
                "studyPlanSteps" to Schema.array(Schema.string("Actionable study step"))
            )
        )

        val marketingCampaignSchema = Schema.obj(
            properties = mapOf(
                "campaignName" to Schema.string("Campaign title"),
                "targetAudience" to Schema.string("Target persona"),
                "hooks" to Schema.array(Schema.string("Viral hook or headline")),
                "captions" to Schema.array(Schema.string("Social media post captions")),
                "calendarDays" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "day" to Schema.string("Day label"),
                            "channel" to Schema.string("Platform"),
                            "deliverable" to Schema.string("Content deliverable")
                        )
                    )
                ),
                "reportSummary" to Schema.string("Executive marketing strategy report")
            )
        )
    }
}

data class GeminiDiagnosticResult(
    val success: Boolean,
    val modelUsed: String,
    val latencyMs: Long,
    val detail: String
)
