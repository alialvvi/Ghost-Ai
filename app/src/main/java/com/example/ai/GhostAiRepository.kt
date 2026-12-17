package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Base64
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

private const val TAG = "GhostAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val REST_OVERALL_TIMEOUT_MS = 45_000L
private const val MAX_REST_ATTEMPTS = 3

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

    private val appContext = context.applicationContext
    val keyStore = GeminiKeyStore(appContext)

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    @Volatile
    internal var restApiBaseUrl: String = "https://generativelanguage.googleapis.com"

    @Volatile
    internal var customHttpClient: OkHttpClient? = null

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun activeHttpClient(): OkHttpClient = customHttpClient ?: defaultHttpClient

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

    private fun buildSystemPromptText(languageMode: LanguageMode, memories: List<MemoryFactEntity>): String {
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
        val nicknameLine = GhostPersonaFormatter.buildCustomNameSystemRule(preferredUserNickname, languageMode)
        return """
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
    }

    private fun buildSystemInstruction(languageMode: LanguageMode, memories: List<MemoryFactEntity>): Content {
        return content { text(buildSystemPromptText(languageMode, memories)) }
    }

    private fun normalizeFirebaseModelId(requestedModel: String): String {
        val clean = requestedModel.removePrefix("models/").trim()
        return if (SUPPORTED_GHOST_MODELS.any { it.id == clean }) clean else "gemini-4-hydrogen"
    }

    private fun resolvePersonalRestModel(requestedModel: String): String {
        val verifiedIds = keyStore.verifiedPersonalModels.value.map { it.id }
        val configured = keyStore.getPersonalModelId().removePrefix("models/").trim()
        val reqClean = requestedModel.removePrefix("models/").trim()

        // Prefer the user's saved Personal REST model if verified or non-Firebase alias
        if (configured.isNotBlank() && !isFirebaseInternalAlias(configured)) {
            if (verifiedIds.isEmpty() || verifiedIds.contains(configured)) {
                return configured
            }
        }
        // Only honor requestedModel on REST if it matches a verified REST model ID
        if (reqClean.isNotBlank() && !isFirebaseInternalAlias(reqClean) && verifiedIds.contains(reqClean)) {
            return reqClean
        }
        return verifiedIds.firstOrNull { !isFirebaseInternalAlias(it) }
            ?: configured.takeIf { it.isNotBlank() && !isFirebaseInternalAlias(it) }
            ?: "gemini-2.5-flash"
    }

    private fun isFirebaseInternalAlias(modelId: String): Boolean {
        return modelId == "gemini-4-hydrogen" ||
            modelId == "gemini-3.8-flash" ||
            modelId == "gemini-3.5-flash-lite" ||
            modelId == "gemini-4-argon"
    }

    private fun activePersonalKeyIfEnabled(): String? {
        keyStore.refresh()
        if (keyStore.getActiveEngineMode() != AiEngineMode.PERSONAL_API_KEY) return null
        return keyStore.getDecryptedApiKeyOrNull()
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
        onModelRecovered: ((String) -> Unit)? = null,
        block: suspend (GenerativeModel) -> T
    ): T {
        val normalizedPrimary = normalizeFirebaseModelId(primaryModelName)
        if (normalizedPrimary != primaryModelName) {
            onModelRecovered?.invoke(normalizedPrimary)
        }
        val primary = createGenerativeModel(normalizedPrimary, systemInstruction, responseSchema, maxTokens)
        val fallbackName = if (normalizedPrimary == "gemini-3.5-flash-lite") "gemini-4-hydrogen" else "gemini-3.5-flash-lite"
        val fallback = createGenerativeModel(fallbackName, systemInstruction, responseSchema, maxTokens)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $normalizedPrimary timed out; falling back to $fallbackName", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val isMissingModel = isModelNotFoundError(e)
            if (!isTransientAiFailure(e) && !isMissingModel) throw e
            if (isMissingModel) {
                Log.w(TAG, "Primary model $normalizedPrimary not found; switching to $fallbackName", e)
                onModelRecovered?.invoke(fallbackName)
            } else {
                Log.w(TAG, "Primary model $normalizedPrimary hit transient failure; falling back to $fallbackName", e)
            }
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    fun streamChatReply(
        modelName: String,
        languageMode: LanguageMode,
        memories: List<MemoryFactEntity>,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        onModelRecovered: ((String) -> Unit)? = null
    ): Flow<String> = flow {
        val sysText = buildSystemPromptText(languageMode, memories)
        val personalKey = activePersonalKeyIfEnabled()
        if (personalKey != null) {
            val restModel = resolvePersonalRestModel(modelName)
            val contents = JSONArray()
            history.takeLast(14).forEach { msg ->
                if (msg.role == "user" || msg.role == "model") {
                    contents.put(
                        JSONObject().apply {
                            put("role", msg.role)
                            put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
                        }
                    )
                }
            }
            contents.put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                }
            )
            val text = executeDirectRestGenerate(
                apiKey = personalKey,
                modelId = restModel,
                contents = contents,
                systemInstructionText = sysText,
                responseMimeType = null,
                onModelRecovered = onModelRecovered
            )
            emit(text)
            return@flow
        }

        if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
            throw IllegalStateException("Personal Gemini API key mode is active, but no saved key was found. Configure a key in Settings > AI & API.")
        }

        val sys = content { text(sysText) }
        val chatHistory = history.takeLast(14).mapNotNull { msg ->
            when (msg.role) {
                "user" -> content("user") { text(msg.content) }
                "model" -> content("model") { text(msg.content) }
                else -> null
            }
        }
        val accumulated = StringBuilder()
        runWithFallback(modelName, systemInstruction = sys, onModelRecovered = onModelRecovered) { model ->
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
        prompt: String,
        onModelRecovered: ((String) -> Unit)? = null
    ): Flow<String> = flow {
        val personalKey = activePersonalKeyIfEnabled()
        if (personalKey != null) {
            val restModel = resolvePersonalRestModel(modelName)
            val contents = JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }
            )
            val text = executeDirectRestGenerate(
                apiKey = personalKey,
                modelId = restModel,
                contents = contents,
                systemInstructionText = systemPrompt,
                responseMimeType = null,
                onModelRecovered = onModelRecovered
            )
            emit(text)
            return@flow
        }

        if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
            throw IllegalStateException("Personal Gemini API key mode is active, but no saved key was found. Configure a key in Settings > AI & API.")
        }

        val sys = systemPrompt?.let { content { text(it) } }
        val accumulated = StringBuilder()
        runWithFallback(modelName, systemInstruction = sys, onModelRecovered = onModelRecovered) { model ->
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
        val personalKey = activePersonalKeyIfEnabled()
        if (personalKey != null) {
            val restModel = resolvePersonalRestModel(modelName)
            val jpgBytes = withContext(Dispatchers.Default) {
                ByteArrayOutputStream().use { baos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                    baos.toByteArray()
                }
            }
            val b64 = Base64.encodeToString(jpgBytes, Base64.NO_WRAP)
            val parts = JSONArray()
                .put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", b64)
                    )
                )
                .put(JSONObject().put("text", prompt))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            val text = executeDirectRestGenerate(
                apiKey = personalKey,
                modelId = restModel,
                contents = contents,
                systemInstructionText = systemPrompt,
                responseMimeType = null
            )
            emit(text)
            return@flow
        }

        if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
            throw IllegalStateException("Personal Gemini API key mode is active, but no saved key was found. Configure a key in Settings > AI & API.")
        }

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
        val personalKey = activePersonalKeyIfEnabled()
        if (personalKey != null) {
            val restModel = resolvePersonalRestModel(modelName)
            val schemaHint = when (schema) {
                studyPackSchema -> """Return ONLY raw valid JSON matching {"topic":string,"summary":string,"flashcards":[{"front":string,"back":string}],"quiz":[{"question":string,"options":[string],"correctIndex":int,"explanation":string}],"studyPlanSteps":[string]}."""
                else -> """Return ONLY raw valid JSON matching {"campaignName":string,"targetAudience":string,"hooks":[string],"captions":[string],"calendarDays":[{"day":string,"channel":string,"deliverable":string}],"reportSummary":string}."""
            }
            val contents = JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", "$prompt\n\n$schemaHint")))
                }
            )
            return executeDirectRestGenerate(
                apiKey = personalKey,
                modelId = restModel,
                contents = contents,
                systemInstructionText = null,
                responseMimeType = "application/json",
                maxTokens = maxTokens
            )
        }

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
        keyStore.refresh()
        val start = System.currentTimeMillis()
        if (!isOnline.value) {
            val res = GeminiDiagnosticResult(
                success = false,
                modelUsed = modelName,
                latencyMs = 0L,
                detail = "Device reports no active internet connection."
            )
            if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
                keyStore.recordConnectionTestResult(false, modelName, 0L, res.detail)
            }
            return res
        }

        if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
            val personalModel = keyStore.getPersonalModelId()
            val savedKey = keyStore.getDecryptedApiKeyOrNull()
            return verifyPersonalApiKeyInternal(savedKey, personalModel, persistOutcome = true)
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

    suspend fun testPersonalApiKey(
        candidateKeyOrNull: String?,
        modelId: String = keyStore.getPersonalModelId()
    ): GeminiDiagnosticResult {
        val rawKey = candidateKeyOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: keyStore.getDecryptedApiKeyOrNull()
        val formatErr = rawKey?.let { GeminiKeyStore.validateKeyFormat(it) } ?: "No Gemini API key entered or saved."
        if (rawKey != null && GeminiKeyStore.validateKeyFormat(rawKey) != null) {
            return GeminiDiagnosticResult(false, modelId, 0L, formatErr)
        }
        return verifyPersonalApiKeyInternal(rawKey, modelId, persistOutcome = candidateKeyOrNull.isNullOrBlank() || keyStore.hasSavedApiKey())
    }

    suspend fun fetchSupportedPersonalModels(apiKey: String): List<VerifiedGeminiModel> =
        withContext(Dispatchers.IO) {
            val url = "${restApiBaseUrl.trimEnd('/')}/v1beta/models?pageSize=100"
            val request = Request.Builder()
                .url(url)
                .addHeader("x-goog-api-key", apiKey)
                .get()
                .build()

            withTimeout(20_000L) {
                activeHttpClient().newCall(request).execute().use { resp ->
                    val rawBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val apiMsg = runCatching {
                            JSONObject(rawBody).optJSONObject("error")?.optString("message")
                        }.getOrNull().orEmpty()
                        throw IllegalStateException("HTTP ${resp.code}: ${apiMsg.ifBlank { resp.message }}")
                    }
                    val root = JSONObject(rawBody)
                    val arr = root.optJSONArray("models") ?: JSONArray()
                    val parsed = mutableListOf<VerifiedGeminiModel>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val rawName = obj.optString("name").removePrefix("models/").trim()
                        if (rawName.isBlank()) continue
                        val methodsArr = obj.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                        val supportsGenerate = (0 until methodsArr.length()).any { idx ->
                            methodsArr.optString(idx) == "generateContent"
                        }
                        if (!supportsGenerate) continue

                        val lower = rawName.lowercase()
                        if (!lower.startsWith("gemini-") ||
                            "embedding" in lower ||
                            "imagen" in lower ||
                            "veo" in lower ||
                            "aqa" in lower ||
                            "tts" in lower ||
                            "native-audio" in lower ||
                            "robotics" in lower ||
                            "computer-use" in lower ||
                            lower.startsWith("gemini-1.") ||
                            lower == "gemini-pro"
                        ) {
                            continue
                        }
                        val display = obj.optString("displayName").ifBlank { rawName }
                        val desc = obj.optString("description").take(110)
                            .ifBlank { "Supported for generateContent ($display)" }
                        parsed.add(VerifiedGeminiModel(id = rawName, displayName = display, description = desc))
                    }

                    val ranked = parsed.distinctBy { it.id }.sortedWith(
                        compareBy<VerifiedGeminiModel> { modelPriorityScore(it.id) }.thenBy { it.id }
                    )
                    if (ranked.isNotEmpty()) {
                        keyStore.updateVerifiedPersonalModels(ranked)
                    }
                    ranked
                }
            }
        }

    private fun modelPriorityScore(id: String): Int {
        val l = id.lowercase()
        return when {
            l == "gemini-2.5-flash" -> 0
            l == "gemini-2.5-flash-lite" -> 1
            l == "gemini-2.5-pro" -> 2
            l.startsWith("gemini-3") && "flash" in l -> 3
            l.startsWith("gemini-2.5") -> 4
            l.startsWith("gemini-3") -> 5
            l == "gemini-2.0-flash" -> 6
            l.startsWith("gemini-2.0") -> 7
            else -> 10
        }
    }

    private suspend fun verifyPersonalApiKeyInternal(
        apiKey: String?,
        modelId: String,
        persistOutcome: Boolean
    ): GeminiDiagnosticResult {
        val start = System.currentTimeMillis()
        if (apiKey.isNullOrBlank()) {
            val res = GeminiDiagnosticResult(false, modelId, 0L, "No Personal Gemini API key saved.")
            if (persistOutcome) keyStore.recordConnectionTestResult(false, modelId, 0L, res.detail)
            return res
        }
        if (!isOnline.value) {
            val res = GeminiDiagnosticResult(false, modelId, 0L, "No active internet connection to reach Gemini API.")
            if (persistOutcome) keyStore.recordConnectionTestResult(false, modelId, 0L, res.detail)
            return res
        }
        return try {
            // Query official /v1beta/models list first so we never test against a removed/invalid model
            val verifiedModels = runCatching { fetchSupportedPersonalModels(apiKey) }.getOrElse { emptyList() }
            var selectedModel = modelId.removePrefix("models/").trim().ifBlank { "gemini-2.5-flash" }
            if (verifiedModels.isNotEmpty() && verifiedModels.none { it.id.equals(selectedModel, ignoreCase = true) }) {
                selectedModel = verifiedModels.first().id
                if (persistOutcome) {
                    keyStore.setPersonalModelId(selectedModel)
                }
            }

            val contents = JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", "Reply with only the words: GHOST ONLINE")))
                }
            )
            var finalUsedModel = selectedModel
            val text = executeDirectRestGenerate(
                apiKey = apiKey,
                modelId = selectedModel,
                contents = contents,
                systemInstructionText = null,
                responseMimeType = null,
                maxTokens = 64,
                onModelRecovered = { recovered ->
                    finalUsedModel = recovered
                }
            )
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val detail = "Verified via Gemini REST ($finalUsedModel): ${text.trim().take(48)}"
            if (persistOutcome) keyStore.recordConnectionTestResult(true, finalUsedModel, elapsed, detail)
            GeminiDiagnosticResult(true, finalUsedModel, elapsed, detail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val friendly = formatFriendlyError(e)
            if (persistOutcome) keyStore.recordConnectionTestResult(false, modelId, elapsed, friendly)
            GeminiDiagnosticResult(false, modelId, elapsed, friendly)
        }
    }

    internal suspend fun executeDirectRestGenerate(
        apiKey: String,
        modelId: String,
        contents: JSONArray,
        systemInstructionText: String?,
        responseMimeType: String?,
        maxTokens: Int? = null,
        onModelRecovered: ((String) -> Unit)? = null
    ): String = withTimeout(REST_OVERALL_TIMEOUT_MS) {
        withContext(Dispatchers.IO) {
            var activeModel = modelId.removePrefix("models/").trim().ifBlank { "gemini-2.5-flash" }
            var modelRecoveryAttempted = false
            var lastError: Exception? = null

            val payload = JSONObject().apply {
                put("contents", contents)
                if (!systemInstructionText.isNullOrBlank()) {
                    put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstructionText)))
                    )
                }
                val genCfg = JSONObject()
                if (!responseMimeType.isNullOrBlank()) genCfg.put("responseMimeType", responseMimeType)
                if (maxTokens != null) genCfg.put("maxOutputTokens", maxTokens)
                if (genCfg.length() > 0) put("generationConfig", genCfg)
            }
            val payloadJson = payload.toString()

            var attempt = 0
            while (attempt < MAX_REST_ATTEMPTS) {
                currentCoroutineContext().ensureActive()
                val url = "${restApiBaseUrl.trimEnd('/')}/v1beta/models/$activeModel:generateContent"
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("x-goog-api-key", apiKey)
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                try {
                    return@withContext executeSingleRestCall(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpStatusException) {
                    lastError = e
                    if (e.code == 404 && !modelRecoveryAttempted) {
                        modelRecoveryAttempted = true
                        val discovered = runCatching { fetchSupportedPersonalModels(apiKey) }.getOrElse { emptyList() }
                        val replacement = discovered.firstOrNull { !it.id.equals(activeModel, ignoreCase = true) }?.id
                        if (!replacement.isNullOrBlank()) {
                            Log.w(TAG, "Model $activeModel not found (404); auto-selected verified model $replacement")
                            activeModel = replacement
                            keyStore.setPersonalModelId(replacement)
                            onModelRecovered?.invoke(replacement)
                            continue
                        }
                        throw e
                    }
                    val retryable = e.code == 429 || e.code == 500 || e.code == 503 || e.code == 504
                    if (!retryable || attempt >= MAX_REST_ATTEMPTS - 1) {
                        throw e
                    }
                    attempt++
                    delay(800L * attempt)
                } catch (e: SocketTimeoutException) {
                    lastError = e
                    if (attempt >= MAX_REST_ATTEMPTS - 1) throw e
                    attempt++
                    delay(800L * attempt)
                } catch (e: InterruptedIOException) {
                    lastError = e
                    if (attempt >= MAX_REST_ATTEMPTS - 1) throw e
                    attempt++
                    delay(800L * attempt)
                } catch (e: IOException) {
                    lastError = e
                    if (attempt >= MAX_REST_ATTEMPTS - 1) throw e
                    attempt++
                    delay(800L * attempt)
                }
            }
            throw (lastError ?: IllegalStateException("Gemini API request failed after retries."))
        }
    }

    private fun executeSingleRestCall(request: Request): String {
        activeHttpClient().newCall(request).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val apiMsg = runCatching {
                    JSONObject(rawBody).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                throw HttpStatusException(resp.code, "HTTP ${resp.code}: ${apiMsg.ifBlank { resp.message }}")
            }
            val root = JSONObject(rawBody)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("Gemini API returned no candidates.")
            val first = candidates.optJSONObject(0)
                ?: throw IllegalStateException("Gemini API returned an empty candidate list.")
            val parts = first.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini API candidate contained no content parts.")
            val text = buildString {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.has("text") && !p.optBoolean("thought", false)) {
                        append(p.optString("text"))
                    }
                }
            }
            if (text.isBlank()) {
                throw IllegalStateException("Gemini API returned an empty text response.")
            }
            return text
        }
    }

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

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
        fun isModelNotFoundError(error: Throwable): Boolean {
            val lower = error.message.orEmpty().lowercase()
            return "http 404" in lower ||
                "not found" in lower ||
                "is not supported for generatecontent" in lower ||
                ("models/" in lower && "not" in lower && "found" in lower)
        }

        fun formatFriendlyError(error: Throwable): String {
            val msg = error.message.orEmpty()
            val lower = msg.lowercase()
            return when {
                "api_key_invalid" in lower || "api key not valid" in lower ->
                    "Invalid Gemini API key (rejected by Google Gemini API). Check or replace your key in Settings > AI & API."
                error is QuotaExceededException || "quota" in lower || "429" in lower || "resource_exhausted" in lower ->
                    "Gemini quota or rate limit reached. Wait a moment or switch models in Settings."
                error is RequestTimeoutException ||
                    error is TimeoutCancellationException ||
                    error is SocketTimeoutException ||
                    error is InterruptedIOException ||
                    "timed out" in lower ||
                    "timeout" in lower ||
                    "deadline exceeded" in lower ->
                    "Gemini request timed out. Check connection stability and retry."
                "app check" in lower || "401" in lower || "403" in lower ->
                    "Authorization failed (HTTP 401/403). Verify your App Check token or Gemini API key permissions."
                isModelNotFoundError(error) ->
                    "Selected Gemini model was not found on the endpoint. Open Settings > AI & API to verify supported models."
                "unknownhost" in lower ||
                    "unable to resolve host" in lower ||
                    "failed to connect" in lower ||
                    "connectexception" in lower ||
                    "network" in lower ->
                    "Unable to reach Gemini cloud servers. Verify your internet connection."
                "503" in lower || "500" in lower || "overloaded" in lower || "unavailable" in lower ->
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
