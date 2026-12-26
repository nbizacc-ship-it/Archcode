package com.example.computeruse

import android.content.Context
import android.graphics.Bitmap
import com.example.agent.AgentConfig
import com.example.agent.AgentToolCall
import com.example.agent.AgentToolExecutor
import com.example.agent.rsi.RsiExecutionTrace
import com.example.agent.rsi.RsiPlaybookEngine
import com.example.agent.rsi.RsiReflector
import com.example.agent.rsi.RsiRepository
import com.example.agent.intelligence.IntelligenceRepository
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.agent.subagent.SubAgentOrchestrator
import com.example.agent.trainer.OnlineTrainerScheduler
import com.example.data.local.AgentTaskEntity
import com.example.data.local.AppDatabase
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    private val auditIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rsiRepo = RsiRepository.getInstance(appContext)
    private val rsiReflector = RsiReflector(appContext)
    private val intelRepo = IntelligenceRepository.getInstance(appContext)
    private val trainerScheduler = OnlineTrainerScheduler.getInstance(appContext)
    val toolExecutor = AgentToolExecutor(appContext, port)
    private val subAgentOrchestrator = SubAgentOrchestrator(appContext, toolExecutor)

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
        val compactSpecs = activeSpecs.filter { it.canonicalName in GOOGLE_COMPACT_CORE_TOOLS }.ifEmpty { activeSpecs.take(12) }
        val compactOpenAiTools = ComputerUseToolRegistry.toOpenAiToolsArray(compactSpecs)

        // Preempt any running background training drill so user tasks always have instant priority
        trainerScheduler.preemptActiveDrill()

        // Pre-run sync gate: briefly wait for any trailing reflection so sequential tasks inherit fresh lessons
        val rsiTokenCap = agentConfig.rsiTokenCap.coerceIn(200, 1600)
        val activePkgAtStart = runCatching { ArchCodeAccessibilityService.runtimeState.value.activePackage }.getOrDefault("")
        val rsiFullSlice = if (agentConfig.rsiEnabled) {
            RsiReflector.awaitPendingReflection(1500L)
            runCatching {
                rsiRepo.getPromptSlice(
                    goal = goal,
                    activePackage = activePkgAtStart,
                    maxTokens = rsiTokenCap
                )
            }.getOrDefault("")
        } else {
            ""
        }
        val rsiCompactSlice = if (agentConfig.rsiEnabled) {
            runCatching {
                rsiRepo.getPromptSlice(
                    goal = goal,
                    activePackage = activePkgAtStart,
                    maxTokens = minOf(rsiTokenCap, RsiPlaybookEngine.COMPACT_SLICE_TOKEN_CAP)
                )
            }.getOrDefault("")
        } else {
            ""
        }

        val graphFullSlice = if (agentConfig.graphInjectionEnabled) {
            runCatching {
                intelRepo.getPromptHintsSlice(
                    goal = goal,
                    activePackage = activePkgAtStart,
                    maxTokens = ReasoningGraphEngine.DEFAULT_GRAPH_PROMPT_TOKENS
                )
            }.getOrDefault("")
        } else {
            ""
        }
        val graphCompactSlice = if (agentConfig.graphInjectionEnabled) {
            runCatching {
                intelRepo.getPromptHintsSlice(
                    goal = goal,
                    activePackage = activePkgAtStart,
                    maxTokens = 150
                )
            }.getOrDefault("")
        } else {
            ""
        }

        val augmentedSystemXml = toolExecutor.buildAgentSystemPrompt(
            baseSystemPrompt, agentConfig, nativeToolsMode = false,
            rsiPromptSlice = rsiFullSlice, graphHintsSlice = graphFullSlice
        )
        val augmentedSystemNative = toolExecutor.buildAgentSystemPrompt(
            baseSystemPrompt, agentConfig, nativeToolsMode = true,
            rsiPromptSlice = rsiFullSlice, graphHintsSlice = graphFullSlice
        )
        val compactSystemNative = toolExecutor.buildAgentSystemPrompt(
            baseSystemPrompt, agentConfig, nativeToolsMode = true, compactMode = true,
            rsiPromptSlice = rsiCompactSlice, graphHintsSlice = graphCompactSlice
        )
        val compactSystemXml = toolExecutor.buildAgentSystemPrompt(
            baseSystemPrompt, agentConfig, nativeToolsMode = false, compactMode = true,
            rsiPromptSlice = rsiCompactSlice, graphHintsSlice = graphCompactSlice
        )
        val maxSteps = agentConfig.maxToolSteps.coerceIn(1, 16)

        val plainTurns = initialTurns.toMutableList()
        val openAiHistory: MutableList<OpenAiHistoryItem> =
            initialTurns.map { OpenAiHistoryItem.Plain(it.role, it.content) }.toMutableList()

        val executedSummaries = mutableListOf<String>()
        val toolErrors = mutableListOf<String>()
        val observedPackages = mutableSetOf<String>()
        if (activePkgAtStart.isNotBlank()) observedPackages.add(activePkgAtStart)
        var retryCount = 0
        var usedDelegation = false
        val traceBuilder = StringBuilder()
        val consecutiveFailureCounts = mutableMapOf<String, Int>()
        var totalIn = 0
        var totalOut = 0
        var lastProviderLabel = "${provider.shortTag}/$targetModel"
        var attachFreshScreenshot = false

        fun emitRsiReflection(status: String, finalSummary: String) {
            val succeeded = status == "COMPLETED" || status == "MAX_STEPS_COMPLETED" || status == "PARTIAL_RATE_LIMITED"
            val inferredDomains = ReasoningGraphEngine.inferDomains(goal.lowercase(), activePkgAtStart)
            auditIoScope.launch {
                runCatching {
                    intelRepo.recordLiveTaskOutcome(
                        goal = goal,
                        succeeded = succeeded,
                        domains = inferredDomains,
                        hadErrors = toolErrors.isNotEmpty(),
                        usedDelegation = usedDelegation
                    )
                }
            }
            val trace = RsiExecutionTrace(
                goal = goal,
                outcomeStatus = status,
                toolsSummary = executedSummaries.takeLast(14),
                errors = toolErrors.takeLast(8),
                retries = retryCount,
                foregroundPackages = observedPackages.toList(),
                finalSummary = finalSummary.take(300)
            )
            if (agentConfig.rsiEnabled && agentConfig.rsiAutoReflect) {
                rsiReflector.scheduleReflection(
                    trace = trace,
                    provider = provider,
                    targetModel = targetModel,
                    allProviders = allProviders,
                    tokenCap = rsiTokenCap
                )
            } else if (agentConfig.rsiEnabled) {
                auditIoScope.launch { rsiRepo.recordLastTrace(trace) }
            }
        }

        if (taskId != null) {
            upsertTaskEntityAsync(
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

                val turnResult = try {
                    invokeModelTurnWithFailover(
                        primaryProvider = provider,
                        primaryModel = targetModel,
                        allProviders = allProviders,
                        xmlSystemPrompt = augmentedSystemXml,
                        nativeSystemPrompt = augmentedSystemNative,
                        compactNativeSystemPrompt = compactSystemNative,
                        compactXmlSystemPrompt = compactSystemXml,
                        plainTurns = plainTurns,
                        openAiHistory = openAiHistory,
                        activeSpecs = activeSpecs,
                        openAiTools = openAiTools,
                        compactOpenAiTools = compactOpenAiTools,
                        maxTokens = maxTokens,
                        temperature = temperature,
                        attachedScreenshot = screenshotBmp,
                        allowFailover = true
                    )
                } finally {
                    screenshotBmp?.let { if (!it.isRecycled) it.recycle() }
                }

                if (turnResult.httpStatus != 200 && turnResult.text == null && turnResult.toolCalls.isEmpty()) {
                    val errMsg = turnResult.errorMessage ?: "Agent request failed (HTTP ${turnResult.httpStatus})"
                    if (step > 0 && executedSummaries.isNotEmpty()) {
                        val summary = buildVerifiedExecutionSummary(executedSummaries)
                        callbacks.onTextDelta(summary)
                        val combined = if (traceBuilder.isNotEmpty()) "${traceBuilder}$summary" else summary
                        if (taskId != null) {
                            upsertTaskEntity(taskId, goal, "COMPLETED", lastProviderLabel, "Completed tools (upstream follow-up rate-limited)", "Done", step, maxSteps, finalReport = combined)
                        }
                        emitRsiReflection("PARTIAL_RATE_LIMITED", combined)
                        return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
                    }
                    toolErrors.add(errMsg.take(160))
                    if (taskId != null) {
                        upsertTaskEntity(taskId, goal, "FAILED", lastProviderLabel, "Model turn failed", errMsg.take(120), step, maxSteps, finalReport = errMsg)
                    }
                    emitRsiReflection("FAILED", errMsg)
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
                    emitRsiReflection("COMPLETED", cleaned)
                    return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
                }

                val preText = AgentToolExecutor.stripToolCalls(rawText)
                val reasoningNote = preText.ifBlank {
                    "Executing ${calls.joinToString(", ") { ComputerUseToolRegistry.resolveCanonicalName(it.name) }}"
                }
                callbacks.onReasoningStep(step, reasoningNote.take(220), calls.first().name)
                SafetyPolicyManager.updateTaskProgress(reasoningNote.take(220), "Running ${calls.first().name}")
                if (taskId != null) {
                    upsertTaskEntityAsync(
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

                    val rawToolOutput = if (canonical == "agent.spawn_subagents") {
                        usedDelegation = true
                        val parsedArgs = AgentToolExecutor.parseArgsJsonObject(call.argsJson) ?: JSONObject()
                        val specs = SubAgentOrchestrator.parseWorkerSpecs(parsedArgs)
                        if (!agentConfig.subAgentsEnabled) {
                            JSONObject().put("ok", false).put("error", "Sub-agent delegation is disabled in Control Hub settings.").toString()
                        } else if (specs.isEmpty()) {
                            JSONObject().put("ok", false).put("error", "Provide 1-3 valid worker objects in 'workers' array.").toString()
                        } else {
                            val workerResults = subAgentOrchestrator.spawnBatch(
                                parentTaskId = taskId,
                                specs = specs,
                                agentConfig = agentConfig,
                                provider = provider,
                                targetModel = targetModel,
                                allProviders = allProviders,
                                currentDepth = 0
                            )
                            SubAgentOrchestrator.formatResultsJson(workerResults)
                        }
                    } else {
                        toolExecutor.executeToolCall(call, agentConfig, taskId = taskId, stepIndex = step)
                    }
                    val parsedOut = runCatching { JSONObject(rawToolOutput) }.getOrNull()
                    val isErr = if (parsedOut != null && parsedOut.has("ok")) {
                        !parsedOut.optBoolean("ok", true)
                    } else {
                        rawToolOutput.startsWith("Error:")
                    }

                    val sig = "$canonical:${call.argsJson.trim().take(120)}"
                    val toolOutput = if (isErr) {
                        val failCount = (consecutiveFailureCounts[sig] ?: 0) + 1
                        consecutiveFailureCounts[sig] = failCount
                        if (failCount >= 2) retryCount++
                        if (failCount >= 2 && parsedOut != null && !parsedOut.has("hint")) {
                            parsedOut.put(
                                "hint",
                                "This exact action failed $failCount times. Refresh with ui.get_hierarchy, scroll to reveal the target, or use a different element/approach."
                            ).toString()
                        } else {
                            rawToolOutput
                        }
                    } else {
                        consecutiveFailureCounts.remove(sig)
                        rawToolOutput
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
                    if (isErr) {
                        toolErrors.add("$canonical failed: $shortSummary")
                    }
                    runCatching { ArchCodeAccessibilityService.runtimeState.value.activePackage }
                        .getOrNull()?.takeIf { it.isNotBlank() }?.let { observedPackages.add(it) }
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
                    saveCheckpointAsync(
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
            emitRsiReflection("MAX_STEPS_COMPLETED", fallbackFinal)
            return LoopOutcome.Completed(combined, totalIn, totalOut, lastProviderLabel)
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (taskId != null) {
                upsertTaskEntity(taskId, goal, "STOPPED", lastProviderLabel, "Task cancelled", "Stopped", 0, maxSteps)
            }
            return LoopOutcome.Stopped(traceBuilder.toString(), totalIn, totalOut, lastProviderLabel)
        } catch (e: Exception) {
            val errMsg = "Agent loop error (${e.javaClass.simpleName}): ${e.message ?: "unexpected failure"}"
            toolErrors.add(errMsg.take(160))
            if (taskId != null) {
                upsertTaskEntity(taskId, goal, "FAILED", lastProviderLabel, "Unexpected error", errMsg.take(120), 0, maxSteps, finalReport = errMsg)
            }
            emitRsiReflection("FAILED", errMsg)
            return LoopOutcome.Error(500, errMsg)
        }
    }

    private suspend fun invokeModelTurnWithFailover(
        primaryProvider: ProviderConfigEntity,
        primaryModel: String,
        allProviders: List<ProviderConfigEntity>,
        xmlSystemPrompt: String,
        nativeSystemPrompt: String,
        compactNativeSystemPrompt: String,
        compactXmlSystemPrompt: String,
        plainTurns: List<SimpleChatTurn>,
        openAiHistory: List<OpenAiHistoryItem>,
        activeSpecs: List<RegisteredToolSpec>,
        openAiTools: JSONArray,
        compactOpenAiTools: JSONArray,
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
                callOpenAiWithTools(
                    provider = candProvider,
                    targetModel = candModel,
                    nativeSystemPrompt = nativeSystemPrompt,
                    xmlSystemPrompt = xmlSystemPrompt,
                    compactNativeSystemPrompt = compactNativeSystemPrompt,
                    compactXmlSystemPrompt = compactXmlSystemPrompt,
                    history = openAiHistory,
                    openAiTools = openAiTools,
                    compactOpenAiTools = compactOpenAiTools,
                    maxTokens = maxTokens,
                    temperature = temperature
                )
            }
            if (res.httpStatus == 200) return res
            lastError = res

            val errLower = res.errorMessage.orEmpty().lowercase()
            val retryable = candProvider.apiFormat == "FIREBASE_AI" ||
                res.httpStatus == 402 ||
                res.httpStatus == 408 ||
                res.httpStatus == 413 ||
                res.httpStatus == 429 ||
                res.httpStatus >= 500 ||
                "timeout" in errLower ||
                "reset" in errLower ||
                "non-json" in errLower ||
                isPromptTooLongMessage(errLower)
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

        // Add lighter Google AI Studio free-tier fallback models before switching providers
        if (primary.id == "google_aistudio") {
            listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite").forEach { liteModel ->
                if (!liteModel.equals(primaryModel, ignoreCase = true)) {
                    list.add(primary to liteModel)
                }
            }
        }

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
        nativeSystemPrompt: String,
        xmlSystemPrompt: String,
        compactNativeSystemPrompt: String,
        compactXmlSystemPrompt: String,
        history: List<OpenAiHistoryItem>,
        openAiTools: JSONArray,
        compactOpenAiTools: JSONArray,
        maxTokens: Int,
        temperature: Double
    ): SingleTurnResult = withContext(Dispatchers.IO) {
        val targetUrl = if (provider.apiFormat == "OPENAI_DIRECT") {
            provider.baseUrl.trimEnd('/')
        } else {
            "${provider.baseUrl.trimEnd('/')}/chat/completions"
        }
        val isGoogleAiStudio = provider.id == "google_aistudio" ||
            provider.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)

        fun trimHistory(src: List<OpenAiHistoryItem>, maxTotalChars: Int, maxToolChars: Int): List<OpenAiHistoryItem> {
            val clipped = src.mapIndexed { idx, item ->
                val isRecent = idx >= src.size - 2
                val cap = if (isRecent) maxToolChars else (maxToolChars / 2).coerceAtLeast(600)
                when (item) {
                    is OpenAiHistoryItem.ToolResult ->
                        if (item.content.length > cap) item.copy(content = item.content.take(cap) + "\n...[truncated]") else item
                    is OpenAiHistoryItem.Plain ->
                        if (item.content.length > cap && idx < src.lastIndex) item.copy(content = item.content.take(cap) + "\n...[truncated]") else item
                    is OpenAiHistoryItem.AssistantToolCalls -> item
                }
            }
            val result = mutableListOf<OpenAiHistoryItem>()
            var total = 0
            for (i in clipped.indices.reversed()) {
                val item = clipped[i]
                val est = when (item) {
                    is OpenAiHistoryItem.Plain -> item.content.length
                    is OpenAiHistoryItem.ToolResult -> item.content.length
                    is OpenAiHistoryItem.AssistantToolCalls -> (item.content?.length ?: 0) + item.toolCalls.toString().length
                }
                if (result.isNotEmpty() && total + est > maxTotalChars) break
                result.add(item)
                total += est
            }
            val ordered = result.asReversed()
            // Avoid starting with an orphaned ToolResult without its preceding AssistantToolCalls
            val firstValid = ordered.indexOfFirst { it !is OpenAiHistoryItem.ToolResult }
            return if (firstValid > 0) ordered.drop(firstValid) else ordered
        }

        fun buildPayload(
            includeTools: Boolean,
            toolsArray: JSONArray,
            systemPromptToUse: String,
            historyToUse: List<OpenAiHistoryItem>,
            maxOutTokens: Int
        ): JSONObject {
            val msgs = JSONArray()
            if (systemPromptToUse.isNotBlank()) {
                msgs.put(JSONObject().put("role", "system").put("content", systemPromptToUse))
            }
            historyToUse.forEach { item ->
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
                put("max_tokens", maxOutTokens)
                put("temperature", temperature)
                if (includeTools && toolsArray.length() > 0) {
                    put("tools", toolsArray)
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
            // Never duplicate the 47-tool XML wall alongside the native tools JSON schema!
            val primarySystem = if (isGoogleAiStudio) compactNativeSystemPrompt else nativeSystemPrompt
            val primaryTools = if (isGoogleAiStudio) compactOpenAiTools else openAiTools
            val primaryHistory = if (isGoogleAiStudio) {
                trimHistory(history, maxTotalChars = 12_000, maxToolChars = 2_800)
            } else {
                trimHistory(history, maxTotalChars = 28_000, maxToolChars = 5_000)
            }
            val primaryMaxTokens = if (isGoogleAiStudio) maxTokens.coerceAtMost(2048) else maxTokens

            var (code, raw) = execRequest(
                buildPayload(
                    includeTools = primaryTools.length() > 0,
                    toolsArray = primaryTools,
                    systemPromptToUse = primarySystem,
                    historyToUse = primaryHistory,
                    maxOutTokens = primaryMaxTokens
                )
            )

            // Retry with ultra-compact payload (no tool schemas + trimmed history) on prompt-too-long or 429
            if (code !in 200..299 && (code == 413 || isPromptTooLongMessage(raw) || (isGoogleAiStudio && code == 429))) {
                if (code == 429) delay(350L)
                val ultraTrimmed = trimHistory(history, maxTotalChars = 6_000, maxToolChars = 1_400)
                val retry = execRequest(
                    buildPayload(
                        includeTools = false,
                        toolsArray = JSONArray(),
                        systemPromptToUse = compactXmlSystemPrompt,
                        historyToUse = ultraTrimmed,
                        maxOutTokens = maxTokens.coerceAtMost(1536)
                    )
                )
                code = retry.first
                raw = retry.second
            } else if (code == 400 && primaryTools.length() > 0 &&
                (raw.contains("tool", ignoreCase = true) || raw.contains("function", ignoreCase = true))
            ) {
                val retry = execRequest(
                    buildPayload(
                        includeTools = false,
                        toolsArray = JSONArray(),
                        systemPromptToUse = if (isGoogleAiStudio) compactXmlSystemPrompt else xmlSystemPrompt,
                        historyToUse = primaryHistory,
                        maxOutTokens = primaryMaxTokens
                    )
                )
                code = retry.first
                raw = retry.second
            }

            if (code !in 200..299) {
                val parsedErr = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                val friendly = when {
                    provider.id == "pollinations" && code == 402 ->
                        "Pollinations free zero-key tier limit reached (1 reply / 45s per IP). Add a free OpenRouter/Groq key for rapid bursts, or retry in a moment."
                    provider.id == "nvidia_nim" && code == 404 ->
                        "NVIDIA NIM 404 for $targetModel — this model isn't enabled for your key or the endpoint moved. Tap Sync in Providers to load live models from integrate.api.nvidia.com/v1, or regenerate your key at build.nvidia.com with Public API Endpoints enabled."
                    isGoogleAiStudio && (code == 429 || isPromptTooLongMessage(parsedErr)) ->
                        "Google AI Studio free-tier quota or input-token limit hit for $targetModel. Retried in compact mode — switch to gemini-3.5-flash-lite / gemini-3.1-flash-lite or wait ~60s."
                    else ->
                        "${provider.name} ($code): $parsedErr"
                }
                return@withContext SingleTurnResult(
                    httpStatus = code,
                    text = null,
                    errorMessage = friendly,
                    providerLabel = "${provider.shortTag}/$targetModel"
                )
            }

            val obj = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@withContext SingleTurnResult(
                    httpStatus = 502,
                    text = null,
                    errorMessage = "${provider.name} returned a non-JSON response.",
                    providerLabel = "${provider.shortTag}/$targetModel"
                )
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

    private fun upsertTaskEntityAsync(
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
        auditIoScope.launch {
            upsertTaskEntity(id, goal, status, modelId, reasoning, action, step, maxSteps, finalReport)
        }
    }

    private fun saveCheckpointAsync(
        taskId: String,
        step: Int,
        pkg: String,
        summary: String
    ) {
        auditIoScope.launch {
            saveCheckpoint(taskId, step, pkg, summary)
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

    companion object {
        val GOOGLE_COMPACT_CORE_TOOLS: Set<String> = setOf(
            "device.get_info", "device.get_screen_state", "device.list_apps", "device.launch_app",
            "device.get_screen", "ui.get_hierarchy", "ui.tap", "ui.type_gboard", "ui.check_send",
            "ui.type_text", "ui.scroll", "files.list", "files.read", "files.write",
            "web.search", "browser.get_page_content", "agent.spawn_subagents"
        )

        fun isPromptTooLongMessage(raw: String): Boolean {
            val lower = raw.lowercase()
            return "prompt is too long" in lower ||
                "prompt too long" in lower ||
                "context length" in lower ||
                "maximum context" in lower ||
                "token count exceeds" in lower ||
                "input token" in lower ||
                "request too large" in lower ||
                "payload too large" in lower ||
                "payload size exceeds" in lower ||
                "exceeds the maximum" in lower
        }
    }
}
