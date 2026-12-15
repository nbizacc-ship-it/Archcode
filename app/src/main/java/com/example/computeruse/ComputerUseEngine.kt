package com.example.computeruse

import android.content.Context
import android.graphics.Bitmap
import com.example.agent.AgentConfig
import com.example.agent.AgentToolCall
import com.example.agent.AgentToolExecutor
import com.example.data.local.AgentTaskEntity
import com.example.data.local.AppDatabase
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ComputerUseLoopCallbacks(
    val onTextDelta: (String) -> Unit = {},
    val onToolStart: (step: Int, call: AgentToolCall) -> Unit = { _, _ -> },
    val onToolFinished: (step: Int, call: AgentToolCall, result: String, isError: Boolean) -> Unit = { _, _, _, _ -> },
    val onReasoningStep: (step: Int, summary: String, currentAction: String) -> Unit = { _, _, _ -> }
)

class ComputerUseEngine(
    private val context: Context,
    private val port: Int = 8082
) {
    private val appContext = context.applicationContext
    private val db = AppDatabase.getInstance(appContext)
    private val sandboxGemini = SandboxGeminiProvider(appContext)
    val toolExecutor = AgentToolExecutor(appContext, port)

    private val upstreamClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    sealed interface LoopOutcome {
        data class Completed(
            val finalText: String,
            val inTokens: Int,
            val outTokens: Int,
            val providerLabel: String
        ) : LoopOutcome

        data class Stopped(
            val partialText: String,
            val inTokens: Int,
            val outTokens: Int,
            val providerLabel: String
        ) : LoopOutcome

        data class Error(
            val httpStatus: Int,
            val message: String
        ) : LoopOutcome
    }

    private sealed interface OpenAiHistoryItem {
        data class Plain(val role: String, val content: String) : OpenAiHistoryItem
        data class AssistantToolCalls(val content: String?, val toolCalls: JSONArray) : OpenAiHistoryItem
        data class ToolResult(val toolCallId: String, val name: String, val content: String) : OpenAiHistoryItem
    }

    private data class SingleTurnResult(
        val httpStatus: Int,
        val text: String?,
        val toolCalls: List<AgentToolCall> = emptyList(),
        val assistantToolCallsJson: JSONArray? = null,
        val inputTokens: Int = 0,
        val outputTokens: Int = 0,
        val errorMessage: String? = null,
        val providerLabel: String = ""
    )

    suspend fun runAutonomousLoop(
        taskId: String?,
        goal: String,
        provider: ProviderConfigEntity,
        targetModel: String,
        allProviders: List<ProviderConfigEntity>,
        baseSystemPrompt: String,
        initialTurns: List<SimpleChatTurn>,
        agentConfig: AgentConfig,
        maxTokens: Int = 4096,
        temperature: Double = 0.4,
        callbacks: ComputerUseLoopCallbacks
    ): LoopOutcome {
        val activeSpecs = toolExecutor.activeToolSpecs(agentConfig)
        val openAiTools = ComputerUseToolRegistry.toOpenAiToolsArray(activeSpecs)
        val augmentedSystemXml = toolExecutor.buildAgentSystemPrompt(baseSystemPrompt, agentConfig, nativeToolsMode = false)
        val augmentedSystemNative = toolExecutor.buildAgentSystemPrompt(baseSystemPrompt, agentConfig, nativeToolsMode = true)
        val maxSteps = agentConfig.maxToolSteps.coerceIn(1, 16)

        val plainTurns = initialTurns.toMutableList()
        val openAiHistory: MutableList<OpenAiHistoryItem> =
            initialTurns.map { OpenAiHistoryItem.Plain(it.role, it.content) }.toMutableList()

        val executedSummaries = mutableListOf<String>()
        val traceBuilder = StringBuilder()
        var totalIn = 0
        var totalOut = 0
        var lastProviderLabel = "${provider.shortTag}/$targetModel"
        var attachFreshScreenshot = false

        if (taskId != null) {
            upsertTaskEntity(
                id = taskId,
                goal = goal,
                status = "RUNNING",
                modelId = "${provider.id}/$targetModel",
                reasoning = "Inspecting context and planning first step...",
                action = "Starting agent loop",
                step = 0,
                maxSteps = maxSteps
            )
        }

        try {
            for (step in 0 until maxSteps) {
                if (SafetyPolicyManager.isStopRequested()) {
                    val stoppedMsg = "Stopped by user."
                    if (taskId != null) {
                        upsertTaskEntity(taskId, goal, "STOPPED", lastProviderLabel, "Emergency stop triggered", stoppedMsg, step, maxSteps, finalReport = stoppedMsg)
                    }
                    return LoopOutcome.Stopped(traceBuilder.toString(), totalIn, totalOut, lastProviderLabel)
                }

                val screenshotBmp = if (attachFreshScreenshot) {
                    ScreenCaptureManager.loadLatestCaptureBitmap(1024)
                } else {
                    null
                }
                attachFreshScreenshot = false

                val turnResult = invokeModelTurnWithFailover(
                    primaryProvider = provider,
                    primaryModel = targetModel,
                    allProviders = allProviders,
                    xmlSystemPrompt = augmentedSystemXml,
                    nativeSystemPrompt = augmentedSystemNative,
                    plainTurns = plainTurns,
                    openAiHistory = openAiHistory,
                    activeSpecs = activeSpecs,
                    openAiTools = openAiTools,
                    maxTokens = maxTokens,
                    temperature = temperature,
                    attachedScreenshot = screenshotBmp,
                    allowFailover = true
                )
                screenshotBmp?.recycle()

                if (turnResult.httpStatus != 200 && turnResult.text == null && turnResult.toolCalls.isEmpty()) {
                    val errMsg = turnResult.errorMessage ?: "Agent request failed (HTTP ${turnResult.httpStatus})"
                    if (step > 0 && executedSummaries.isNotEmpty()) {
                        val summary = buildVerifiedExecutionSummary(executedSummaries)
                        callbacks.onTextDelta(summary)
                        val combined = if (traceBuilder.isNotEmpty()) "${traceBuilder}$summary" else summary
                        if (taskId != null) {
                            upsertTaskEntity(taskId, goal, "COMPLETED", lastProviderLabel, "Completed tools (upstream follow-up rate-limited)", "Done", step, maxSteps, finalReport = combined)
                        }
                        return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
                    }
                    if (taskId != null) {
                        upsertTaskEntity(taskId, goal, "FAILED", lastProviderLabel, "Model turn failed", errMsg.take(120), step, maxSteps, finalReport = errMsg)
                    }
                    return LoopOutcome.Error(turnResult.httpStatus, errMsg)
                }

                totalIn += turnResult.inputTokens
                totalOut += turnResult.outputTokens
                if (turnResult.providerLabel.isNotBlank()) lastProviderLabel = turnResult.providerLabel

                val rawText = turnResult.text.orEmpty()
                val xmlCalls = if (turnResult.toolCalls.isEmpty()) {
                    AgentToolExecutor.parseToolCalls(rawText)
                } else {
                    emptyList()
                }
                val calls = if (turnResult.toolCalls.isNotEmpty()) turnResult.toolCalls else xmlCalls

                if (calls.isEmpty() || step == maxSteps - 1) {
                    val cleaned = AgentToolExecutor.stripToolCalls(rawText).ifBlank {
                        if (executedSummaries.isNotEmpty()) buildVerifiedExecutionSummary(executedSummaries) else rawText
                    }
                    callbacks.onReasoningStep(step, cleaned.take(220), "Completed")
                    callbacks.onTextDelta(cleaned)
                    val combined = if (traceBuilder.isNotEmpty()) "${traceBuilder}$cleaned" else cleaned
                    if (taskId != null) {
                        upsertTaskEntity(
                            id = taskId,
                            goal = goal,
                            status = "COMPLETED",
                            modelId = lastProviderLabel,
                            reasoning = cleaned.take(220),
                            action = "Completed",
                            step = step + 1,
                            maxSteps = maxSteps,
                            finalReport = combined
                        )
                    }
                    return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
                }

                val preText = AgentToolExecutor.stripToolCalls(rawText)
                val reasoningNote = preText.ifBlank {
                    "Executing ${calls.joinToString(", ") { ComputerUseToolRegistry.resolveCanonicalName(it.name) }}"
                }
                callbacks.onReasoningStep(step, reasoningNote.take(220), calls.first().name)
                SafetyPolicyManager.updateTaskProgress(reasoningNote.take(220), "Running ${calls.first().name}")
                if (taskId != null) {
                    upsertTaskEntity(
                        id = taskId,
                        goal = goal,
                        status = "RUNNING",
                        modelId = lastProviderLabel,
                        reasoning = reasoningNote.take(220),
                        action = "Step ${step + 1}: ${calls.first().name}",
                        step = step + 1,
                        maxSteps = maxSteps
                    )
                }

                if (preText.isNotBlank()) {
                    val chunk = "$preText\n\n"
                    traceBuilder.append(chunk)
                    callbacks.onTextDelta(chunk)
                }

                if (turnResult.assistantToolCallsJson != null) {
                    openAiHistory.add(OpenAiHistoryItem.AssistantToolCalls(preText.ifBlank { null }, turnResult.assistantToolCallsJson))
                } else {
                    openAiHistory.add(OpenAiHistoryItem.Plain("assistant", rawText))
                }

                val xmlResultsBlock = StringBuilder()
                for (call in calls) {
                    if (SafetyPolicyManager.isStopRequested()) break
                    val canonical = ComputerUseToolRegistry.resolveCanonicalName(call.name)
                    callbacks.onToolStart(step, call.copy(name = canonical))
                    val startNotice = "⚙ Running $canonical...\n"
                    traceBuilder.append(startNotice)
                    callbacks.onTextDelta(startNotice)

                    val toolOutput = toolExecutor.executeToolCall(call, agentConfig, taskId = taskId, stepIndex = step)
                    val parsedOut = runCatching { JSONObject(toolOutput) }.getOrNull()
                    val isErr = if (parsedOut != null && parsedOut.has("ok")) {
                        !parsedOut.optBoolean("ok", true)
                    } else {
                        toolOutput.startsWith("Error:")
                    }

                    val previewUrl = parsedOut?.optString("preview_url").orEmpty()
                    val shortSummary = buildString {
                        val firstLine = toolOutput.lines()
                            .firstOrNull { l -> val t = l.trim(); t.isNotBlank() && t != "{" && t != "}" }
                            ?.take(150) ?: "Done"
                        append(firstLine)
                        if (previewUrl.isNotBlank() && !firstLine.contains(previewUrl)) {
                            append(" -> $previewUrl")
                        }
                    }
                    executedSummaries.add("$canonical: $shortSummary")
                    callbacks.onToolFinished(step, call.copy(name = canonical), toolOutput, isErr)

                    val doneNotice = "${if (isErr) "✗" else "✓"} $shortSummary\n\n"
                    traceBuilder.append(doneNotice)
                    callbacks.onTextDelta(doneNotice)

                    if (canonical == "device.capture_screen" || canonical == "device.get_screen") {
                        attachFreshScreenshot = true
                    }

                    if (turnResult.assistantToolCallsJson != null) {
                        openAiHistory.add(
                            OpenAiHistoryItem.ToolResult(
                                toolCallId = call.callId.ifBlank { "call_$step" },
                                name = call.name,
                                content = toolOutput
                            )
                        )
                    }
                    xmlResultsBlock.appendLine("<tool_result name=\"$canonical\">")
                    xmlResultsBlock.appendLine(toolOutput)
                    xmlResultsBlock.appendLine("</tool_result>")
                }

                plainTurns.add(SimpleChatTurn("assistant", rawText.ifBlank { "Calling tools: ${calls.joinToString { it.name }}" }))
                plainTurns.add(
                    SimpleChatTurn(
                        "user",
                        "${xmlResultsBlock.toString().trim()}\n\nUse these verified tool outputs to continue or write a concise final response (include any http://127.0.0.1:$port/preview/... URLs)."
                    )
                )
                if (turnResult.assistantToolCallsJson == null) {
                    openAiHistory.add(OpenAiHistoryItem.Plain("user", plainTurns.last().content))
                }

                if (taskId != null) {
                    saveCheckpoint(
                        taskId = taskId,
                        step = step,
                        pkg = ArchCodeAccessibilityService.runtimeState.value.activePackage,
                        summary = executedSummaries.lastOrNull().orEmpty()
                    )
                }
            }

            val fallbackFinal = buildVerifiedExecutionSummary(executedSummaries)
            callbacks.onTextDelta(fallbackFinal)
            val combined = "${traceBuilder}$fallbackFinal"
            if (taskId != null) {
                upsertTaskEntity(taskId, goal, "COMPLETED", lastProviderLabel, "Completed max steps", "Done", maxSteps, maxSteps, finalReport = combined)
            }
            return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (taskId != null) {
                upsertTaskEntity(taskId, goal, "STOPPED", lastProviderLabel, "Task cancelled", "Stopped", 0, maxSteps)
            }
            return LoopOutcome.Stopped(traceBuilder.toString(), totalIn, totalOut, lastProviderLabel)
        }
    }

    private suspend fun invokeModelTurnWithFailover(
        primaryProvider: ProviderConfigEntity,
        primaryModel: String,
        allProviders: List<ProviderConfigEntity>,
        xmlSystemPrompt: String,
        nativeSystemPrompt: String,
        plainTurns: List<SimpleChatTurn>,
        openAiHistory: List<OpenAiHistoryItem>,
        activeSpecs: List<RegisteredToolSpec>,
        openAiTools: JSONArray,
        maxTokens: Int,
        temperature: Double,
        attachedScreenshot: Bitmap?,
        allowFailover: Boolean
    ): SingleTurnResult {
        val candidates = buildCandidateQueue(primaryProvider, primaryModel, allProviders)
        var lastError: SingleTurnResult? = null

        for ((candProvider, candModel) in candidates) {
            val res = if (candProvider.apiFormat == "FIREBASE_AI") {
                if (!isFirebaseReady()) continue
                callFirebaseNonStreaming(
                    targetModel = candModel,
                    systemPrompt = nativeSystemPrompt,
                    turns = plainTurns,
                    attachedImage = attachedScreenshot,
                    toolSpecs = activeSpecs,
                    shortTag = candProvider.shortTag
                )
            } else {
                callOpenAiWithTools(candProvider, candModel, xmlSystemPrompt, openAiHistory, openAiTools, maxTokens, temperature)
            }
            if (res.httpStatus == 200) return res
            lastError = res

            val retryable = candProvider.apiFormat == "FIREBASE_AI" ||
                res.httpStatus == 402 ||
                res.httpStatus == 429 ||
                res.httpStatus >= 500
            if (!allowFailover || !retryable) {
                return res
            }
        }

        return lastError ?: SingleTurnResult(502, null, errorMessage = "All enabled providers failed or were rate-limited.")
    }

    private fun buildCandidateQueue(
        primary: ProviderConfigEntity,
        primaryModel: String,
        allProviders: List<ProviderConfigEntity>
    ): List<Pair<ProviderConfigEntity, String>> {
        val list = mutableListOf<Pair<ProviderConfigEntity, String>>()
        list.add(primary to primaryModel)

        val firebaseReady = isFirebaseReady()
        allProviders.filter { it.isEnabled && it.id != primary.id }.forEach { other ->
            val usable = when {
                other.apiFormat == "FIREBASE_AI" -> firebaseReady
                other.id == "pollinations" -> true
                other.id == "ollama" -> false
                else -> other.apiKey.isNotBlank() && other.apiKey != "zero-key"
            }
            if (usable) {
                list.add(other to other.defaultModelId)
            }
        }
        return list.distinctBy { "${it.first.id}/${it.second}" }
    }

    private suspend fun callFirebaseNonStreaming(
        targetModel: String,
        systemPrompt: String,
        turns: List<SimpleChatTurn>,
        attachedImage: Bitmap?,
        toolSpecs: List<RegisteredToolSpec>,
        shortTag: String
    ): SingleTurnResult {
        val sb = StringBuilder()
        val calls = mutableListOf<AgentToolCall>()
        var inTok = 0
        var outTok = 0
        var errMsg: String? = null
        sandboxGemini.streamChat(
            requestedModel = targetModel,
            systemPrompt = systemPrompt,
            turns = turns,
            attachedImage = attachedImage,
            toolSpecs = toolSpecs
        ).collect { evt ->
            when (evt) {
                is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                is StreamChunkEvent.FunctionCalls -> calls.addAll(evt.calls)
                is StreamChunkEvent.Completed -> {
                    inTok = evt.inputTokens
                    outTok = evt.outputTokens
                }
                is StreamChunkEvent.Error -> errMsg = evt.message
                is StreamChunkEvent.ThinkingDelta -> Unit
            }
        }
        return if (errMsg != null && sb.isEmpty() && calls.isEmpty()) {
            SingleTurnResult(502, null, errorMessage = errMsg, providerLabel = "$shortTag/$targetModel")
        } else {
            SingleTurnResult(
                httpStatus = 200,
                text = sb.toString(),
                toolCalls = calls,
                inputTokens = inTok,
                outputTokens = outTok,
                providerLabel = "$shortTag/$targetModel"
            )
        }
    }

    private suspend fun callOpenAiWithTools(
        provider: ProviderConfigEntity,
        targetModel: String,
        systemPrompt: String,
        history: List<OpenAiHistoryItem>,
        openAiTools: JSONArray,
        maxTokens: Int,
        temperature: Double
    ): SingleTurnResult = withContext(Dispatchers.IO) {
        val targetUrl = if (provider.apiFormat == "OPENAI_DIRECT") {
            provider.baseUrl.trimEnd('/')
        } else {
            "${provider.baseUrl.trimEnd('/')}/chat/completions"
        }

        fun buildPayload(includeTools: Boolean): JSONObject {
            val msgs = JSONArray()
            if (systemPrompt.isNotBlank()) {
                msgs.put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            history.forEach { item ->
                when (item) {
                    is OpenAiHistoryItem.Plain -> {
                        msgs.put(JSONObject().put("role", item.role).put("content", item.content))
                    }
                    is OpenAiHistoryItem.AssistantToolCalls -> {
                        msgs.put(JSONObject().apply {
                            put("role", "assistant")
                            if (item.content != null) put("content", item.content) else put("content", JSONObject.NULL)
                            put("tool_calls", item.toolCalls)
                        })
                    }
                    is OpenAiHistoryItem.ToolResult -> {
                        if (includeTools) {
                            msgs.put(JSONObject().apply {
                                put("role", "tool")
                                put("tool_call_id", item.toolCallId)
                                put("name", item.name)
                                put("content", item.content)
                            })
                        } else {
                            msgs.put(JSONObject().put("role", "user").put("content", "<tool_result name=\"${item.name}\">\n${item.content}\n</tool_result>"))
                        }
                    }
                }
            }
            return JSONObject().apply {
                put("model", targetModel)
                put("messages", msgs)
                put("stream", false)
                put("max_tokens", maxTokens)
                put("temperature", temperature)
                if (includeTools && openAiTools.length() > 0) {
                    put("tools", openAiTools)
                    put("tool_choice", "auto")
                }
            }
        }

        fun execRequest(payload: JSONObject): Pair<Int, String> {
            val builder = Request.Builder()
                .url(targetUrl)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
            if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
                builder.addHeader("Authorization", "Bearer ${provider.apiKey}")
            }
            if (provider.id == "openrouter") {
                builder.addHeader("HTTP-Referer", "https://github.com/alishahryar1/free-claude-code")
                builder.addHeader("X-Title", "ArchCode Computer Use")
            }
            return upstreamClient.newCall(builder.build()).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        }

        runCatching {
            var (code, raw) = execRequest(buildPayload(includeTools = true))
            if (code == 400 && openAiTools.length() > 0 &&
                (raw.contains("tool", ignoreCase = true) || raw.contains("function", ignoreCase = true))
            ) {
                val retry = execRequest(buildPayload(includeTools = false))
                code = retry.first
                raw = retry.second
            }

            if (code !in 200..299) {
                val parsedErr = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                val friendly = if (provider.id == "pollinations" && code == 402) {
                    "Pollinations free zero-key tier limit reached (1 reply / 45s per IP). Add a free OpenRouter/Groq key for rapid bursts, or retry in a moment."
                } else {
                    "${provider.name} ($code): $parsedErr"
                }
                return@withContext SingleTurnResult(
                    httpStatus = code,
                    text = null,
                    errorMessage = friendly,
                    providerLabel = "${provider.shortTag}/$targetModel"
                )
            }

            val obj = JSONObject(raw)
            val msgObj = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val rawContent = if (msgObj == null || msgObj.isNull("content")) "" else msgObj.optString("content", "")
            val parsedCalls = AgentToolExecutor.parseOpenAiToolCalls(msgObj)
            val usage = obj.optJSONObject("usage")
            SingleTurnResult(
                httpStatus = 200,
                text = rawContent,
                toolCalls = parsedCalls,
                assistantToolCallsJson = if (parsedCalls.isNotEmpty()) msgObj?.optJSONArray("tool_calls") else null,
                inputTokens = usage?.optInt("prompt_tokens", 0) ?: 0,
                outputTokens = usage?.optInt("completion_tokens", 0) ?: 0,
                providerLabel = "${provider.shortTag}/$targetModel"
            )
        }.getOrElse { err ->
            SingleTurnResult(
                httpStatus = 502,
                text = null,
                errorMessage = "Failed to connect to ${provider.baseUrl}: ${err.message}",
                providerLabel = "${provider.shortTag}/$targetModel"
            )
        }
    }

    private fun buildVerifiedExecutionSummary(summaries: List<String>): String = buildString {
        appendLine("Executed ${summaries.size} verified action(s):")
        summaries.forEach { appendLine("• $it") }
    }.trim()

    private fun isFirebaseReady(): Boolean = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        FirebaseApp.getApps(appContext).isNotEmpty()
    }.getOrDefault(false)

    private suspend fun upsertTaskEntity(
        id: String,
        goal: String,
        status: String,
        modelId: String,
        reasoning: String,
        action: String,
        step: Int,
        maxSteps: Int,
        finalReport: String = ""
    ) {
        runCatching {
            db.taskDao().upsertTask(
                AgentTaskEntity(
                    id = id,
                    goal = goal,
                    status = status,
                    modelId = modelId,
                    currentStep = step,
                    maxSteps = maxSteps,
                    reasoningSummary = reasoning,
                    lastAction = action,
                    finalReport = finalReport,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun saveCheckpoint(
        taskId: String,
        step: Int,
        pkg: String,
        summary: String
    ) {
        runCatching {
            db.taskDao().insertCheckpoint(
                TaskCheckpointEntity(
                    id = "cp_${UUID.randomUUID().toString().take(8)}",
                    taskId = taskId,
                    stepIndex = step,
                    screenPackage = pkg,
                    stateSummary = summary.take(300)
                )
            )
        }
    }
}
