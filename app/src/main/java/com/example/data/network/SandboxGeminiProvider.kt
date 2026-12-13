package com.example.data.network

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "SandboxGeminiProvider"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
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

class SandboxGeminiProvider(private val context: Context) {

    private fun ensureFirebaseReady(): Boolean {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            FirebaseApp.getApps(context).isNotEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "FirebaseApp initialization failed", e)
            false
        }
    }

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        systemPrompt: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = if (systemPrompt.isNotBlank()) {
            content { text(systemPrompt) }
        } else {
            null
        }
    )

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    fun streamChat(
        requestedModel: String,
        systemPrompt: String,
        turns: List<SimpleChatTurn>,
        attachedImage: android.graphics.Bitmap? = null
    ): Flow<StreamChunkEvent> = flow {
        if (!ensureFirebaseReady()) {
            emit(
                StreamChunkEvent.Error(
                    "Built-in Sandbox AI is not bundled in this GitHub build (missing google-services.json). " +
                        "Tap 'Provider Keys' to paste a free API key (e.g. OpenRouter, Groq, NVIDIA NIM, or Google AI Studio), " +
                        "or download the APK via AI Studio → Settings → Generate APK."
                )
            )
            return@flow
        }

        val normalizedPrimary = when {
            requestedModel.contains("3.5-flash-lite", ignoreCase = true) -> "gemini-3.5-flash-lite"
            requestedModel.contains("3.8-flash", ignoreCase = true) -> "gemini-3.8-flash"
            else -> "gemini-4-hydrogen"
        }
        val primaryLevel = if (normalizedPrimary == "gemini-3.5-flash-lite") {
            ThinkingLevel.MINIMAL
        } else {
            ThinkingLevel.LOW
        }

        val primary by lazy { buildModel(normalizedPrimary, primaryLevel, systemPrompt) }
        val fallback by lazy { buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, systemPrompt) }

        val validTurns = turns.filter { it.content.isNotBlank() }
        val lastUserText = validTurns.lastOrNull { it.role == "user" }?.content ?: "Hello"
        val historyTurns = if (validTurns.size > 1) validTurns.dropLast(1) else emptyList()
        val historyContent = historyTurns.map { turn ->
            val role = if (turn.role == "assistant") "model" else "user"
            content(role) { text(turn.content) }
        }

        val inTokens = (turns.sumOf { it.content.length } / 4).coerceAtLeast(1)
        var outChars = 0

        suspend fun runStream(model: GenerativeModel) {
            val chat = model.startChat(history = historyContent)
            val flow = if (attachedImage != null) {
                chat.sendMessageStream(content("user") {
                    image(attachedImage)
                    text(lastUserText)
                })
            } else {
                chat.sendMessageStream(lastUserText)
            }
            flow.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    outChars += delta.length
                    emit(StreamChunkEvent.TextDelta(delta))
                }
            }
        }

        try {
            if (normalizedPrimary == "gemini-3.5-flash-lite") {
                withTimeout(FALLBACK_TIMEOUT_MS) { runStream(fallback) }
            } else {
                var needFallback = false
                try {
                    withTimeout(PRIMARY_TIMEOUT_MS) { runStream(primary) }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    Log.w(TAG, "Primary model timed out; falling back to gemini-3.5-flash-lite", e)
                    needFallback = outChars == 0
                    if (!needFallback) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (outChars == 0 && isTransientFailure(e)) {
                        Log.w(TAG, "Primary model transient failure; falling back to gemini-3.5-flash-lite", e)
                        needFallback = true
                    } else {
                        throw e
                    }
                }
                if (needFallback) {
                    withTimeout(FALLBACK_TIMEOUT_MS) { runStream(fallback) }
                }
            }
            emit(StreamChunkEvent.Completed(inTokens, (outChars / 4).coerceAtLeast(1)))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Sandbox Gemini timed out", e)
            emit(StreamChunkEvent.Error("Generation timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Sandbox Gemini failed", e)
            val msg = e.localizedMessage ?: "Sandbox Gemini request failed."
            val friendly = if (msg.contains("403") || msg.contains("App Check", ignoreCase = true)) {
                "Sandbox AI App Check is restricted outside the AI Studio emulator. Tap 'Provider Keys' to add a free OpenRouter, Groq, or Google AI Studio API key."
            } else {
                msg
            }
            emit(StreamChunkEvent.Error(friendly))
        }
    }
}
