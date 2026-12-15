package com.example.data.network

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.agent.AgentToolCall
import com.example.computeruse.RegisteredToolSpec
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.FunctionCallingConfig
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.ToolConfig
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
import kotlinx.serialization.json.JsonObject
import java.util.UUID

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
        systemPrompt: String,
        tools: List<Tool>? = null
    ): GenerativeModel {
        val hasTools = !tools.isNullOrEmpty()
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            tools = tools,
            toolConfig = if (hasTools) ToolConfig(FunctionCallingConfig.auto()) else null,
            systemInstruction = if (systemPrompt.isNotBlank()) {
                content { text(systemPrompt) }
            } else {
                null
            }
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (isMalformedOrRecoverableStop(e)) return true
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
        attachedImage: Bitmap? = null,
        toolSpecs: List<RegisteredToolSpec> = emptyList()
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

        val nativeTool = buildFirebaseTool(toolSpecs)
        val nativeToolsList = if (nativeTool != null) listOf(nativeTool) else null

        val inTokens = (turns.sumOf { it.content.length } / 4).coerceAtLeast(1)
        var outChars = 0
        val collectedCalls = mutableListOf<AgentToolCall>()

        suspend fun runAttempt(
            modelName: String,
            level: ThinkingLevel,
            toolsForAttempt: List<Tool>?,
            promptOverride: String,
            timeoutMs: Long
        ) {
            val stripXml = !toolsForAttempt.isNullOrEmpty()
            val (normalizedHistory, lastUserText) = normalizeTurnsForGemini(turns, stripXmlToolSyntax = stripXml)
            val historyContent: List<Content> = normalizedHistory.map { turn ->
                val role = if (turn.role == "model" || turn.role == "assistant") "model" else "user"
                content(role) { text(turn.content) }
            }
            val model = buildModel(modelName, level, promptOverride, toolsForAttempt)
            withTimeout(timeoutMs) {
                val chat = model.startChat(history = historyContent)
                val responseFlow = if (attachedImage != null) {
                    chat.sendMessageStream(content("user") {
                        image(attachedImage)
                        text(lastUserText)
                    })
                } else {
                    chat.sendMessageStream(lastUserText)
                }
                responseFlow.collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        outChars += delta.length
                        emit(StreamChunkEvent.TextDelta(delta))
                    }
                    val fcs = chunk.functionCalls
                    if (fcs.isNotEmpty()) {
                        fcs.forEach { fc ->
                            val argsJson = runCatching { JsonObject(fc.args).toString() }.getOrDefault("{}")
                            collectedCalls.add(
                                AgentToolCall(
                                    name = fc.name,
                                    argsJson = argsJson,
                                    callId = fc.id?.takeIf { it.isNotBlank() }
                                        ?: "gem_${UUID.randomUUID().toString().take(8)}"
                                )
                            )
                        }
                    }
                }
            }
        }

        fun xmlSafeRetryPrompt(hadNativeTools: Boolean): String {
            val base = stripNativeToolDirectives(systemPrompt)
            val suffix = if (hadNativeTools || toolSpecs.isNotEmpty()) {
                "\n\nCRITICAL FORMAT RULE: Do NOT emit native function-call tokens. If you need a tool, write ONLY a `<tool_call>{\"name\":\"tool_name\",\"args\":{...}}</tool_call>` block; otherwise reply concisely in plain text."
            } else {
                "\n\nCRITICAL FORMAT RULE: Answer cleanly in plain text only. Do NOT invoke any native function-call tokens."
            }
            return (base + suffix).trim()
        }

        try {
            if (normalizedPrimary == "gemini-3.5-flash-lite") {
                try {
                    runAttempt("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, nativeToolsList, systemPrompt, FALLBACK_TIMEOUT_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (outChars == 0 && collectedCalls.isEmpty() && isMalformedOrRecoverableStop(e)) {
                        Log.w(TAG, "gemini-3.5-flash-lite stopped (${stopReasonOf(e)}); retrying without native tools", e)
                        runAttempt("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, null, xmlSafeRetryPrompt(nativeToolsList != null), FALLBACK_TIMEOUT_MS)
                    } else {
                        throw e
                    }
                }
            } else {
                var needFallbackWithTools = false
                var needPlainXmlRetry = false
                try {
                    runAttempt(normalizedPrimary, primaryLevel, nativeToolsList, systemPrompt, PRIMARY_TIMEOUT_MS)
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    Log.w(TAG, "Primary model timed out; falling back to gemini-3.5-flash-lite", e)
                    needFallbackWithTools = outChars == 0 && collectedCalls.isEmpty()
                    if (!needFallbackWithTools) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (outChars == 0 && collectedCalls.isEmpty() && isTransientFailure(e)) {
                        Log.w(TAG, "Primary model recoverable failure (${stopReasonOf(e) ?: e.javaClass.simpleName}); failing back to gemini-3.5-flash-lite", e)
                        if (isMalformedOrRecoverableStop(e) && nativeToolsList == null) {
                            // No tools were declared yet Gemini tried to emit a function call token -> strip tool directives immediately.
                            needPlainXmlRetry = true
                        } else {
                            needFallbackWithTools = true
                        }
                    } else {
                        throw e
                    }
                }

                if (needFallbackWithTools) {
                    try {
                        runAttempt("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, nativeToolsList, systemPrompt, FALLBACK_TIMEOUT_MS)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (outChars == 0 && collectedCalls.isEmpty() && isMalformedOrRecoverableStop(e)) {
                            Log.w(TAG, "Fallback model also hit ${stopReasonOf(e)}; retrying in clean XML/text mode", e)
                            needPlainXmlRetry = true
                        } else {
                            throw e
                        }
                    }
                }

                if (needPlainXmlRetry) {
                    runAttempt("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, null, xmlSafeRetryPrompt(nativeToolsList != null), FALLBACK_TIMEOUT_MS)
                }
            }

            if (collectedCalls.isNotEmpty()) {
                emit(StreamChunkEvent.FunctionCalls(collectedCalls.toList()))
            }
            emit(StreamChunkEvent.Completed(inTokens, (outChars / 4).coerceAtLeast(1)))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Sandbox Gemini timed out", e)
            emit(StreamChunkEvent.Error("Generation timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ResponseStoppedException) {
            // Last-chance check if partial text or calls existed inside the exception payload
            val partialText = runCatching { e.response.text }.getOrNull().orEmpty()
            val partialCalls = runCatching {
                e.response.functionCalls.map { fc ->
                    AgentToolCall(
                        name = fc.name,
                        argsJson = runCatching { JsonObject(fc.args).toString() }.getOrDefault("{}"),
                        callId = fc.id?.takeIf { it.isNotBlank() } ?: "gem_${UUID.randomUUID().toString().take(8)}"
                    )
                }
            }.getOrDefault(emptyList())

            if (partialText.isNotEmpty() || partialCalls.isNotEmpty()) {
                if (partialText.isNotEmpty() && outChars == 0) {
                    outChars += partialText.length
                    emit(StreamChunkEvent.TextDelta(partialText))
                }
                if (partialCalls.isNotEmpty() && collectedCalls.isEmpty()) {
                    emit(StreamChunkEvent.FunctionCalls(partialCalls))
                }
                emit(StreamChunkEvent.Completed(inTokens, (outChars / 4).coerceAtLeast(1)))
            } else {
                val reason = stopReasonOf(e) ?: "STOPPED"
                Log.e(TAG, "Sandbox Gemini stopped ($reason)", e)
                emit(StreamChunkEvent.Error("Sandbox Gemini stopped ($reason)."))
            }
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

    companion object {
        private fun stopReasonOf(e: Throwable): String? =
            (e as? ResponseStoppedException)?.response?.candidates?.firstOrNull()?.finishReason?.name

        internal fun isMalformedOrRecoverableReason(reason: FinishReason?): Boolean {
            if (reason == null) return true
            return reason == FinishReason.MALFORMED_FUNCTION_CALL ||
                reason == FinishReason.UNEXPECTED_TOOL_CALL ||
                reason == FinishReason.MALFORMED_RESPONSE ||
                reason == FinishReason.MISSING_THOUGHT_SIGNATURE ||
                reason == FinishReason.OTHER ||
                reason == FinishReason.UNKNOWN
        }

        internal fun isMalformedOrRecoverableStop(e: Throwable): Boolean {
            if (e is ResponseStoppedException) {
                return isMalformedOrRecoverableReason(e.response.candidates.firstOrNull()?.finishReason)
            }
            val msg = e.message.orEmpty()
            return msg.contains("MALFORMED_FUNCTION_CALL", ignoreCase = true) ||
                msg.contains("UNEXPECTED_TOOL_CALL", ignoreCase = true)
        }

        internal fun buildFirebaseTool(specs: List<RegisteredToolSpec>): Tool? {
            if (specs.isEmpty()) return null
            val declarations = specs.map { spec ->
                val paramSchemas = buildMap {
                    spec.params.forEach { p ->
                        val desc = p.description.ifBlank { p.name }
                        val schema = when (p.type.lowercase()) {
                            "integer" -> Schema.integer(description = desc)
                            "number", "float", "double" -> Schema.double(description = desc)
                            "boolean" -> Schema.boolean(description = desc)
                            else -> Schema.string(description = desc)
                        }
                        put(p.name, schema)
                    }
                }
                val optionalParams = spec.params.filter { !it.required }.map { it.name }
                FunctionDeclaration(
                    name = spec.wireName,
                    description = "[${spec.canonicalName}] ${spec.description}",
                    parameters = paramSchemas,
                    optionalParameters = optionalParams
                )
            }
            return Tool.functionDeclarations(declarations)
        }

        internal fun normalizeTurnsForGemini(
            turns: List<SimpleChatTurn>,
            stripXmlToolSyntax: Boolean
        ): Pair<List<SimpleChatTurn>, String> {
            val valid = turns.filter { it.content.isNotBlank() }.map { turn ->
                val text = if (stripXmlToolSyntax) {
                    turn.content
                        .replace(Regex("<tool_call>([\\s\\S]*?)</tool_call>", RegexOption.IGNORE_CASE)) { m ->
                            "[Tool call requested: ${m.groupValues[1].trim()}]"
                        }
                        .replace(Regex("<tool_result\\s+name=\"([^\"]*)\">([\\s\\S]*?)</tool_result>", RegexOption.IGNORE_CASE)) { m ->
                            "Observed result for ${m.groupValues[1]}:\n${m.groupValues[2].trim()}"
                        }
                } else {
                    turn.content
                }
                turn.copy(
                    role = if (turn.role == "assistant" || turn.role == "model") "model" else "user",
                    content = text
                )
            }

            if (valid.isEmpty()) return emptyList<SimpleChatTurn>() to "Hello"

            val lastUserIdx = valid.indexOfLast { it.role == "user" }
            var finalUserText = if (lastUserIdx >= 0) valid[lastUserIdx].content else valid.last().content
            val rawHistory = if (lastUserIdx > 0) valid.subList(0, lastUserIdx) else emptyList()

            val merged = mutableListOf<SimpleChatTurn>()
            for (item in rawHistory) {
                val last = merged.lastOrNull()
                if (last != null && last.role == item.role) {
                    merged[merged.lastIndex] = last.copy(content = "${last.content}\n\n${item.content}")
                } else {
                    merged.add(item)
                }
            }
            if (merged.firstOrNull()?.role == "model") {
                merged.add(0, SimpleChatTurn("user", "Session started."))
            }
            if (merged.lastOrNull()?.role == "user") {
                val trailingUser = merged.removeAt(merged.lastIndex)
                finalUserText = "${trailingUser.content}\n\n$finalUserText"
            }
            return merged to finalUserText
        }

        internal fun stripNativeToolDirectives(systemPrompt: String): String {
            return systemPrompt
                .replace(Regex("TOOL INVOCATION MODE:.*"), "")
                .replace("call those native tools directly", "use the available tools via <tool_call> JSON")
                .trim()
        }
    }
}
