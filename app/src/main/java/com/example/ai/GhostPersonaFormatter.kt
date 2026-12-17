package com.example.ai

import com.example.data.preferences.GhostCustomNameVault
import com.example.data.preferences.LanguageMode
import java.util.Calendar

/**
 * Formats natural, non-repetitive personalized responses across English, Urdu, and Roman Urdu
 * for text conversations, voice replies, and floating companion interactions.
 */
object GhostPersonaFormatter {

    fun buildCustomNameSystemRule(customName: String, languageMode: LanguageMode): String {
        val clean = GhostCustomNameVault.sanitizeCustomName(customName)
        if (clean.isEmpty()) {
            return "The user has not set a custom nickname; respond naturally without inventing or guessing a name."
        }
        val example = when (languageMode) {
            LanguageMode.ROMAN_URDU -> "\"Ji $clean, main sun raha hoon.\" or \"Bilkul $clean, abhi check karta hoon.\""
            LanguageMode.URDU -> "\"جی $clean، میں سن رہا ہوں۔\" or \"بالکل $clean، ابھی دیکھتا ہوں۔\""
            LanguageMode.HINDI -> "\"जी $clean, मैं सुन रहा हूँ।\" or \"बिल्कुल $clean, अभी देखता हूँ।\""
            LanguageMode.ENGLISH -> "\"Yes $clean, I'm listening.\" or \"Got it, $clean.\""
        }
        return """
            Custom User Name Preference: The user chose to be called "$clean".
            Personalization Rules (STRICT):
            - Address the user naturally as "$clean" at appropriate moments (such as warm greetings, acknowledgments like $example, or important confirmations).
            - Do NOT overuse or repeat "$clean" in every sentence or every turn; use it at most once in a reply and skip it in routine back-and-forth turns so you sound human.
            - Adapt smoothly between Urdu, Roman Urdu, and English using "$clean" naturally in the active language.
            - Never alter, reference as changed, or confuse the user's Firebase account name or email.
        """.trimIndent()
    }

    fun formatDashboardGreeting(
        customName: String,
        fallbackName: String,
        languageMode: LanguageMode,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): String {
        val name = GhostCustomNameVault.sanitizeCustomName(customName)
            .ifBlank { fallbackName.trim().ifBlank { "Operator" } }
        return when (languageMode) {
            LanguageMode.URDU -> "السلام علیکم، $name"
            LanguageMode.ROMAN_URDU -> "Assalam-o-Alaikum, $name"
            LanguageMode.HINDI -> "नमस्ते, $name"
            LanguageMode.ENGLISH -> {
                val period = when {
                    hourOfDay < 12 -> "Good morning"
                    hourOfDay < 17 -> "Good afternoon"
                    else -> "Good evening"
                }
                "$period, $name"
            }
        }
    }

    fun formatListeningAcknowledgement(customName: String, languageMode: LanguageMode): String {
        val clean = GhostCustomNameVault.sanitizeCustomName(customName)
        return when (languageMode) {
            LanguageMode.ROMAN_URDU -> if (clean.isNotEmpty()) "Ji $clean, main sun raha hoon." else "Ji, main sun raha hoon."
            LanguageMode.URDU -> if (clean.isNotEmpty()) "جی $clean، میں سن رہا ہوں۔" else "جی، میں سن رہا ہوں۔"
            LanguageMode.HINDI -> if (clean.isNotEmpty()) "जी $clean, मैं सुन रहा हूँ।" else "जी, मैं सुन रहा हूँ।"
            LanguageMode.ENGLISH -> if (clean.isNotEmpty()) "Yes $clean, I'm listening." else "Yes, I'm listening."
        }
    }

    fun formatPausedMessage(customName: String, languageMode: LanguageMode): String {
        val clean = GhostCustomNameVault.sanitizeCustomName(customName)
        return when (languageMode) {
            LanguageMode.ROMAN_URDU -> if (clean.isNotEmpty()) "Theek hai $clean, pause kar diya hai." else "Hands-free listening paused."
            LanguageMode.URDU -> if (clean.isNotEmpty()) "ٹھیک ہے $clean، میں نے آواز روک دی ہے۔" else "آواز عارضی طور پر بند ہے۔"
            LanguageMode.HINDI -> if (clean.isNotEmpty()) "ठीक है $clean, सुनना अभी रोक दिया है।" else "सुनना अस्थायी रूप से रुका है।"
            LanguageMode.ENGLISH -> if (clean.isNotEmpty()) "Paused for now, $clean." else "Hands-free paused."
        }
    }

    fun formatVoiceTestSample(customName: String, languageMode: LanguageMode): String {
        val clean = GhostCustomNameVault.sanitizeCustomName(customName)
        return when (languageMode) {
            LanguageMode.ROMAN_URDU -> if (clean.isNotEmpty()) {
                "Ji $clean, main sun raha hoon. Ghost AI ka natural male voice tayyar hai — batayein aaj kya madad karoon?"
            } else {
                "Assalam-o-Alaikum! Ghost AI online hai. Batayein, aaj main aap ki kya madad karoon?"
            }
            LanguageMode.URDU -> if (clean.isNotEmpty()) {
                "جی $clean، میں سن رہا ہوں۔ گھوسٹ اے آئی کی قدرتی آواز تیار ہے، بتائیے کیا حکم ہے؟"
            } else {
                "السلام علیکم۔ میں گھوسٹ اے آئی ہوں، آپ کا نیچرل میل وائس اسسٹنٹ۔"
            }
            LanguageMode.HINDI -> if (clean.isNotEmpty()) {
                "जी $clean, मैं सुन रहा हूँ। घोस्ट एआई की पुरुष आवाज़ तैयार है, बताइए क्या मदद करूँ?"
            } else {
                "नमस्ते। मैं घोस्ट एआई हूँ, आपका वॉइस असिस्टेंट तैयार है।"
            }
            LanguageMode.ENGLISH -> if (clean.isNotEmpty()) {
                "Yes $clean, I'm listening. Natural male voice synthesis is active and ready whenever you need me."
            } else {
                "Ghost AI online. Natural male voice synthesis is active, calibrated, and ready for your command."
            }
        }
    }

    fun formatSamplePreview(customName: String, languageMode: LanguageMode): String {
        return formatListeningAcknowledgement(customName, languageMode)
    }

    fun personalizeCommandOutcome(
        outcome: String,
        customName: String,
        languageMode: LanguageMode,
        includeNameNow: Boolean
    ): String {
        val trimmed = outcome.trim()
        val clean = GhostCustomNameVault.sanitizeCustomName(customName)
        if (!includeNameNow || clean.isEmpty() || trimmed.isEmpty()) return trimmed
        if (trimmed.contains(clean, ignoreCase = true)) return trimmed
        // Don't double-address error/restriction banners that read awkwardly with a prefix
        if (trimmed.startsWith("Confirmation required", ignoreCase = true) ||
            trimmed.startsWith("No saved facts", ignoreCase = true) ||
            trimmed.startsWith("Accessibility Service", ignoreCase = true)
        ) {
            return trimmed
        }
        return when (languageMode) {
            LanguageMode.ROMAN_URDU -> "Ji $clean — $trimmed"
            LanguageMode.URDU -> "جی $clean، $trimmed"
            LanguageMode.HINDI -> "जी $clean, $trimmed"
            LanguageMode.ENGLISH -> "Done, $clean. $trimmed"
        }
    }
}

/**
 * Prevents Ghost AI from awkwardly repeating the user's custom name in every consecutive local reply.
 */
class NaturalNameThrottler(
    private val minIntervalMs: Long = 45_000L,
    private val minTurnsBetweenUses: Int = 3
) {
    private var lastUsedAtMs: Long = 0L
    private var turnsSinceLastUse: Int = minTurnsBetweenUses

    @Synchronized
    fun shouldIncludeName(
        customName: String,
        forceOnGreeting: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (GhostCustomNameVault.sanitizeCustomName(customName).isEmpty()) return false
        val enoughTimeElapsed = lastUsedAtMs == 0L || (nowMs - lastUsedAtMs) >= minIntervalMs
        val enoughTurnsPassed = turnsSinceLastUse >= minTurnsBetweenUses
        return if (forceOnGreeting || enoughTimeElapsed || enoughTurnsPassed) {
            lastUsedAtMs = nowMs
            turnsSinceLastUse = 0
            true
        } else {
            turnsSinceLastUse++
            false
        }
    }

    @Synchronized
    fun recordExternalNamedReply(nowMs: Long = System.currentTimeMillis()) {
        lastUsedAtMs = nowMs
        turnsSinceLastUse = 0
    }

    @Synchronized
    fun reset() {
        lastUsedAtMs = 0L
        turnsSinceLastUse = minTurnsBetweenUses
    }
}
