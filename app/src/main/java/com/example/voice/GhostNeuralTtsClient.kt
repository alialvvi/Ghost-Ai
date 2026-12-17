package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import android.util.Log
import com.example.ai.AiEngineMode
import com.example.ai.GeminiKeyStore
import com.example.data.preferences.LanguageMode
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

private const val TAG = "GhostNeuralTtsClient"
private const val GEMINI_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val DEFAULT_SAMPLE_RATE = 24_000

data class NeuralMaleVoiceSpec(
    val id: String,
    val label: String,
    val description: String
)

val GEMINI_MALE_VOICES = listOf(
    NeuralMaleVoiceSpec("Charon", "Charon (Warm Calm Male)", "Deep, natural & conversational — recommended default"),
    NeuralMaleVoiceSpec("Orus", "Orus (Firm Tactical Male)", "Crisp, commanding executive tone"),
    NeuralMaleVoiceSpec("Fenrir", "Fenrir (Expressive Male)", "Dynamic emphasis & emotional warmth"),
    NeuralMaleVoiceSpec("Puck", "Puck (Conversational Male)", "Upbeat & approachable natural flow")
)

data class SynthesizedAudio(
    val pcm16Mono: ByteArray,
    val sampleRateHz: Int,
    val voiceUsed: String,
    val backendUsed: String
)

class GhostNeuralTtsClient(
    context: Context,
    private val keyStore: GeminiKeyStore = GeminiKeyStore(context)
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var stopRequested = false

    fun stopPlayback() {
        stopRequested = true
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
                track.stop()
            } catch (_: Exception) {
            } finally {
                try {
                    track.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    suspend fun synthesizeAndPlay(
        text: String,
        languageMode: LanguageMode,
        voiceName: String,
        speechRate: Float,
        onStart: () -> Unit,
        onAmplitude: (Float) -> Unit,
        onSpectrum: (List<Float>) -> Unit = {},
        onComplete: () -> Unit
    ): Result<String> {
        stopRequested = false
        val safeVoice = GEMINI_MALE_VOICES.firstOrNull { it.id.equals(voiceName, ignoreCase = true) }?.id ?: "Charon"
        val prompt = buildTtsPrompt(text, languageMode, speechRate)

        val audioResult = try {
            synthesizeAudio(prompt, safeVoice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }

        if (stopRequested) {
            return Result.success("Playback cancelled before start")
        }

        return withContext(Dispatchers.IO) {
            try {
                onStart()
                playPcmMono(audioResult.pcm16Mono, audioResult.sampleRateHz, onAmplitude, onSpectrum)
                onComplete()
                Result.success("${audioResult.backendUsed} (${audioResult.voiceUsed})")
            } catch (e: CancellationException) {
                stopPlayback()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack playback failed: ${e.message}")
                Result.failure(e)
            }
        }
    }

    internal suspend fun playPcm16MonoBlocking(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        onAmplitude: (Float) -> Unit,
        onSpectrum: (List<Float>) -> Unit
    ) = withContext(Dispatchers.IO) {
        stopRequested = false
        playPcmMono(pcmBytes, sampleRateHz, onAmplitude, onSpectrum)
    }

    private suspend fun synthesizeAudio(prompt: String, voiceName: String): SynthesizedAudio {
        keyStore.refresh()
        val personalKey = if (keyStore.getActiveEngineMode() == AiEngineMode.PERSONAL_API_KEY) {
            keyStore.getDecryptedApiKeyOrNull()
        } else null

        if (!personalKey.isNullOrBlank()) {
            return synthesizeViaRest(personalKey, prompt, voiceName)
        }

        return synthesizeViaFirebaseAi(prompt, voiceName)
    }

    @OptIn(PublicPreviewAPI::class)
    private suspend fun synthesizeViaFirebaseAi(prompt: String, voiceName: String): SynthesizedAudio =
        withTimeout(8_000L) {
            val model = Firebase.ai.generativeModel(
                modelName = GEMINI_TTS_MODEL,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(voiceName))
                }
            )
            val response = model.generateContent(prompt)
            val audioPart = response.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
                ?: throw IllegalStateException("Gemini TTS returned no audio part.")

            val (pcm, sampleRate) = normalizeAudioToPcm16(audioPart.inlineData, audioPart.mimeType)
            SynthesizedAudio(
                pcm16Mono = pcm,
                sampleRateHz = sampleRate,
                voiceUsed = voiceName,
                backendUsed = "Gemini Neural Male TTS"
            )
        }

    private suspend fun synthesizeViaRest(
        apiKey: String,
        prompt: String,
        voiceName: String
    ): SynthesizedAudio = withContext(Dispatchers.IO) {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_TTS_MODEL:generateContent"
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", voiceName)
                            )
                        )
                    )
                }
            )
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                throw IllegalStateException("TTS HTTP ${resp.code}: ${errMsg.ifBlank { resp.message }}")
            }
            val root = JSONObject(raw)
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini REST TTS returned no content parts.")

            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val inline = p.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType")
                val dataB64 = inline.optString("data")
                if (mime.startsWith("audio/", ignoreCase = true) && dataB64.isNotBlank()) {
                    val rawBytes = Base64.decode(dataB64, Base64.DEFAULT)
                    val (pcm, rate) = normalizeAudioToPcm16(rawBytes, mime)
                    return@withContext SynthesizedAudio(
                        pcm16Mono = pcm,
                        sampleRateHz = rate,
                        voiceUsed = voiceName,
                        backendUsed = "Gemini Neural Male TTS"
                    )
                }
            }
            throw IllegalStateException("Gemini REST TTS response contained no audio inlineData.")
        }
    }

    private fun playPcmMono(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        onAmplitude: (Float) -> Unit,
        onSpectrum: (List<Float>) -> Unit
    ) {
        if (pcmBytes.size < 2 || stopRequested) return

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            val chunkSize = 1024
            var offset = 0
            while (offset < pcmBytes.size && !stopRequested) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, len)
                if (written < 0) break
                val (rms, bands) = computePcmMetrics(pcmBytes, offset, len, bandCount = 12)
                onAmplitude(rms)
                onSpectrum(bands)
                offset += len
            }
            if (!stopRequested) {
                // Allow hardware buffer to drain cleanly
                val tailWaitMs = ((minBuf.toFloat() / (sampleRateHz * 2f)) * 1000f).toLong().coerceIn(60L, 220L)
                Thread.sleep(tailWaitMs)
            }
        } finally {
            onAmplitude(0f)
            onSpectrum(ZERO_SPECTRUM)
            if (activeTrack === track) {
                activeTrack = null
            }
            try {
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun computePcmRms(buf: ByteArray, offset: Int, len: Int): Float =
        computePcmMetrics(buf, offset, len, bandCount = 1).first

    companion object {
        internal val ZERO_SPECTRUM: List<Float> = List(12) { 0f }

        internal fun computePcmMetrics(
            buf: ByteArray,
            offset: Int,
            len: Int,
            bandCount: Int = 12
        ): Pair<Float, List<Float>> {
            val end = minOf(buf.size, offset + len)
            val sampleCount = (end - offset) / 2
            if (sampleCount <= 0) return 0f to List(bandCount) { 0f }

            var sumSq = 0.0
            var lowSumSq = 0.0
            var highSumSq = 0.0
            var prevNorm = 0.0

            val subSq = DoubleArray(bandCount)
            val subCounts = IntArray(bandCount)

            var idx = offset
            var sampleIdx = 0
            while (idx + 1 < end) {
                val lo = buf[idx].toInt() and 0xFF
                val hi = buf[idx + 1].toInt()
                val sample = (hi shl 8) or lo
                val norm = sample / 32768.0
                val low = (norm + prevNorm) * 0.5
                val high = (norm - prevNorm) * 0.7

                sumSq += norm * norm
                lowSumSq += low * low
                highSumSq += high * high
                prevNorm = norm

                val b = ((sampleIdx * bandCount) / sampleCount).coerceIn(0, bandCount - 1)
                subSq[b] += norm * norm
                subCounts[b]++

                idx += 2
                sampleIdx++
            }

            val totalRms = (sqrt(sumSq / sampleCount).toFloat() * 3.8f).coerceIn(0f, 1f)
            val lowEnergy = (sqrt(lowSumSq / sampleCount).toFloat() * 3.8f).coerceIn(0f, 1f)
            val highEnergy = (sqrt(highSumSq / sampleCount).toFloat() * 4.2f).coerceIn(0f, 1f)

            val bands = MutableList(bandCount) { b ->
                val sliceRms = if (subCounts[b] > 0) {
                    (sqrt(subSq[b] / subCounts[b]).toFloat() * 3.8f).coerceIn(0f, 1f)
                } else {
                    totalRms
                }
                val t = if (bandCount <= 1) 0.5f else b.toFloat() / (bandCount - 1).toFloat()
                // Weight lower bars toward vocal chest/fundamental resonance and higher bars toward crisp consonant modulation
                val spectralWeight = (1f - t) * lowEnergy * 0.35f + t * highEnergy * 0.35f
                (sliceRms * 0.65f + spectralWeight).coerceIn(0f, 1f)
            }
            return totalRms to bands
        }
        internal fun buildTtsPrompt(text: String, languageMode: LanguageMode, speechRate: Float): String {
            val paceHint = when {
                speechRate < 0.88f -> "measured, relaxed conversational pace"
                speechRate > 1.08f -> "crisp, energetic conversational pace"
                else -> "natural, poised conversational pace"
            }
            val langHint = when (languageMode) {
                LanguageMode.URDU -> "Speak clear, warm Pakistani Urdu with natural phrasing, smooth pauses at punctuation, and genuine human emotion."
                LanguageMode.ROMAN_URDU -> "Read this Roman Urdu and English smoothly in a natural Pakistani conversational accent with expressive inflection and clear pauses."
                LanguageMode.HINDI -> "Speak clear, natural conversational Hindi with smooth pauses at punctuation and warm male delivery."
                LanguageMode.ENGLISH -> "Speak in a calm, confident, emotionally expressive deep male voice with subtle warmth, emphasis, and natural pauses."
            }
            return """
                Read the exact text below aloud verbatim. Do not add extra words, greetings, or commentary.
                Style: $langHint Use a $paceHint.
                
                Text:
                $text
            """.trimIndent()
        }

        internal fun normalizeAudioToPcm16(bytes: ByteArray, mimeType: String): Pair<ByteArray, Int> {
            val parsedRate = Regex("rate=(\\d+)").find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()
            // Check RIFF/WAVE header
            if (bytes.size > 44 &&
                bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte()
            ) {
                val wavRate = (bytes[24].toInt() and 0xFF) or
                    ((bytes[25].toInt() and 0xFF) shl 8) or
                    ((bytes[26].toInt() and 0xFF) shl 16) or
                    ((bytes[27].toInt() and 0xFF) shl 24)
                val finalRate = if (wavRate in 8000..96000) wavRate else (parsedRate ?: DEFAULT_SAMPLE_RATE)
                return bytes.copyOfRange(44, bytes.size) to finalRate
            }
            return bytes to (parsedRate ?: DEFAULT_SAMPLE_RATE)
        }
    }
}
