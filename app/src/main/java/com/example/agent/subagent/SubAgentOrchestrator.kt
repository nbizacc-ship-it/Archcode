package com.example.agent.subagent

import android.content.Context
import com.example.agent.AgentConfig
import com.example.agent.AgentToolCall
import com.example.agent.AgentToolExecutor
import com.example.agent.intelligence.IntelligenceRepository
import com.example.agent.intelligence.SubAgentRunEntity
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.SafetyPolicyManager
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Parallel safe sub-agent orchestrator (Orchestrator–Workers pattern).
 * Spawns up to 3 concurrent depth-1 workers limited strictly to safe read/research tools
 * so the main agent never suffers tap collisions, recursion storms, or lost focus.
 */
class SubAgentOrchestrator(
    private val context: Context,
    private val toolExecutor: AgentToolExecutor
) {
    private val appContext = context.applicationContext
    private val intelRepo = IntelligenceRepository.getInstance(appContext)
    private val sandboxGemini = SandboxGeminiProvider(appContext)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun spawnBatch(
        parentTaskId: String?,
        specs: List<SubAgentTaskSpec>,
        agentConfig: AgentConfig,
        provider: ProviderConfigEntity,
        targetModel: String,
        allProviders: List<ProviderConfigEntity>,
        currentDepth: Int = 0
    ): List<SubAgentWorkerResult> {
        if (currentDepth >= SubAgentPolicy.MAX_NESTING_DEPTH) {
            return listOf(
                SubAgentWorkerResult(
                    id = "denied_depth",
                    role = "orchestrator",
                    goal = "nested spawn",
                    status = "FAILED",
                    stepCount = 0,
                    durationMs = 0L,
                    summary = "",
                    error = "Max sub-agent nesting depth (${SubAgentPolicy.MAX_NESTING_DEPTH}) reached."
                )
            )
        }
        val cappedSpecs = specs
            .filter { it.goal.isNotBlank() }
            .take(SubAgentPolicy.MAX_PARALLEL_WORKERS)
        if (cappedSpecs.isEmpty()) return emptyList()

        return coroutineScope {
            cappedSpecs.map { spec ->
                async(Dispatchers.IO) {
                    runSingleWorker(
                        parentTaskId = parentTaskId ?: "adhoc_${UUID.randomUUID().toString().take(6)}",
                        spec = spec,
                        agentConfig = agentConfig,
                        provider = provider,
                        targetModel = targetModel,
                        allProviders = allProviders
                    )
                }
            }.awaitAll()
        }
    }

    private suspend fun runSingleWorker(
        parentTaskId: String,
        spec: SubAgentTaskSpec,
        agentConfig: AgentConfig,
        provider: ProviderConfigEntity,
        targetModel: String,
        allProviders: List<ProviderConfigEntity>
    ): SubAgentWorkerResult {
        val startedMs = System.currentTimeMillis()
        val allowedTools = SubAgentPolicy.filterAllowedTools(spec.requestedTools, spec.role)
        val workerActive = ActiveWorkerState(
            id = spec.id,
            role = spec.role.displayName,
            goal = spec.goal.take(90),
            status = "RUNNING",
            step = 0,
            startedAtMs = startedMs
        )
        _activeWorkers.update { (it.filterNot { w -> w.id == spec.id } + workerActive).takeLast(SubAgentPolicy.MAX_PARALLEL_WORKERS) }
        runCatching {
            intelRepo.upsertSubAgentRun(
                SubAgentRunEntity(
                    id = spec.id,
                    parentTaskId = parentTaskId,
                    role = spec.role.displayName,
                    goal = spec.goal.take(240),
                    allowedToolsCsv = allowedTools.joinToString(","),
                    status = "RUNNING",
                    createdAtMs = startedMs
                )
            )
        }

        val toolsUsed = mutableListOf<String>()
        var steps = 0
        val workerConfig = agentConfig.copy(
            allowComputerUse = true,
            allowPhoneTools = true,
            allowWebTools = true,
            requireApprovalForConsequential = true,
            rsiAutoReflect = false
        )

        val result = try {
            withTimeoutOrNull(SubAgentPolicy.WORKER_TIMEOUT_MS) {
                val allowedSpecs = allowedTools.mapNotNull { ComputerUseToolRegistry.findSpec(it) }
                val systemPrompt = buildWorkerSystemPrompt(spec, allowedTools)
                val history = mutableListOf(SimpleChatTurn("user", spec.goal))
                var finalAnswer = ""

                for (step in 0 until SubAgentPolicy.MAX_STEPS_PER_WORKER) {
                    if (SafetyPolicyManager.isStopRequested()) {
                        return@withTimeoutOrNull SubAgentWorkerResult(
                            id = spec.id,
                            role = spec.role.displayName,
                            goal = spec.goal,
                            status = "CANCELLED",
                            stepCount = step,
                            durationMs = System.currentTimeMillis() - startedMs,
                            summary = "Cancelled by Emergency STOP.",
                            toolsUsed = toolsUsed.distinct()
                        )
                    }
                    steps = step + 1
                    _activeWorkers.update { list ->
                        list.map { if (it.id == spec.id) it.copy(step = steps) else it }
                    }

                    val turnText = invokeWorkerModel(provider, targetModel, allProviders, systemPrompt, history)
                    if (turnText.isNullOrBlank()) {
                        break
                    }

                    val calls = AgentToolExecutor.parseToolCalls(turnText)
                    if (calls.isEmpty() || step == SubAgentPolicy.MAX_STEPS_PER_WORKER - 1) {
                        finalAnswer = AgentToolExecutor.stripToolCalls(turnText).ifBlank { turnText }.trim()
                        break
                    }

                    val resultsBlock = StringBuilder()
                    for (call in calls.take(2)) {
                        val canonical = ComputerUseToolRegistry.resolveCanonicalName(call.name)
                        if (!SubAgentPolicy.isToolSafeForWorker(canonical)) {
                            resultsBlock.appendLine("<tool_result name=\"$canonical\">")
                            resultsBlock.appendLine("""{"ok":false,"error":"Blocked: sub-agents may only run safe read/research tools."}""")
                            resultsBlock.appendLine("</tool_result>")
                            continue
                        }
                        toolsUsed.add(canonical)
                        val out = toolExecutor.executeToolCall(
                            call = AgentToolCall(canonical, call.argsJson, call.callId),
                            config = workerConfig,
                            taskId = "${parentTaskId}_${spec.id}",
                            stepIndex = step
                        )
                        resultsBlock.appendLine("<tool_result name=\"$canonical\">")
                        resultsBlock.appendLine(out.take(2400))
                        resultsBlock.appendLine("</tool_result>")
                    }

                    history.add(SimpleChatTurn("assistant", turnText.take(1500)))
                    history.add(SimpleChatTurn("user", "${resultsBlock.toString().trim()}\n\nSynthesize your concise factual findings for the main agent now."))
                }

                SubAgentWorkerResult(
                    id = spec.id,
                    role = spec.role.displayName,
                    goal = spec.goal,
                    status = if (finalAnswer.isNotBlank()) "COMPLETED" else "FAILED",
                    stepCount = steps,
                    durationMs = System.currentTimeMillis() - startedMs,
                    summary = finalAnswer.take(900).ifBlank { "Worker finished without returning findings." },
                    toolsUsed = toolsUsed.distinct(),
                    error = if (finalAnswer.isBlank()) "Empty model output" else ""
                )
            } ?: SubAgentWorkerResult(
                id = spec.id,
                role = spec.role.displayName,
                goal = spec.goal,
                status = "TIMED_OUT",
                stepCount = steps,
                durationMs = System.currentTimeMillis() - startedMs,
                summary = "Timed out after ${SubAgentPolicy.WORKER_TIMEOUT_MS / 1000}s.",
                toolsUsed = toolsUsed.distinct(),
                error = "Timeout"
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            SubAgentWorkerResult(
                id = spec.id,
                role = spec.role.displayName,
                goal = spec.goal,
                status = "CANCELLED",
                stepCount = steps,
                durationMs = System.currentTimeMillis() - startedMs,
                summary = "Worker cancelled.",
                toolsUsed = toolsUsed.distinct()
            )
        } catch (ex: Exception) {
            SubAgentWorkerResult(
                id = spec.id,
                role = spec.role.displayName,
                goal = spec.goal,
                status = "FAILED",
                stepCount = steps,
                durationMs = System.currentTimeMillis() - startedMs,
                summary = "",
                toolsUsed = toolsUsed.distinct(),
                error = "${ex.javaClass.simpleName}: ${ex.message ?: "unexpected error"}"
            )
        } finally {
            _activeWorkers.update { list -> list.filterNot { it.id == spec.id } }
        }

        withContext(NonCancellable) {
            runCatching {
                intelRepo.upsertSubAgentRun(
                    SubAgentRunEntity(
                        id = spec.id,
                        parentTaskId = parentTaskId,
                        role = result.role,
                        goal = result.goal.take(240),
                        allowedToolsCsv = allowedTools.joinToString(","),
                        status = result.status,
                        stepCount = result.stepCount,
                        durationMs = result.durationMs,
                        resultSummary = result.summary.take(900),
                        errorMessage = result.error.take(240),
                        createdAtMs = startedMs
                    )
                )
            }
        }
        return result
    }

    private fun buildWorkerSystemPrompt(spec: SubAgentTaskSpec, allowedTools: List<String>): String = buildString {
        appendLine("You are an ArchCode Sub-Agent (${spec.role.displayName}). Depth=1 (cannot spawn further sub-agents).")
        appendLine(spec.role.focusPrompt)
        appendLine("STRICT SAFETY: Only read/inspect/research. Never attempt UI taps, typing, shell commands, or file writes.")
        appendLine("To invoke a safe tool, output: <tool_call>{\"name\":\"tool_name\",\"args\":{...}}</tool_call>")
        appendLine("Allowed tools: ${allowedTools.joinToString(", ")}")
        appendLine("When ready, reply with a concise, high-signal summary (bullet points, under 180 words) for the main agent.")
    }

    private suspend fun invokeWorkerModel(
        primary: ProviderConfigEntity,
        primaryModel: String,
        allProviders: List<ProviderConfigEntity>,
        systemPrompt: String,
        turns: List<SimpleChatTurn>
    ): String? = withContext(Dispatchers.IO) {
        val candidates = buildList {
            if (primary.id == "google_aistudio") add(primary to "gemini-3.5-flash-lite")
            add(primary to primaryModel)
            val fbReady = isFirebaseReady()
            allProviders.filter { it.isEnabled && it.id != primary.id }.forEach { other ->
                val usable = when {
                    other.apiFormat == "FIREBASE_AI" -> fbReady
                    other.id == "pollinations" -> true
                    other.id == "ollama" -> false
                    else -> other.apiKey.isNotBlank() && other.apiKey != "zero-key"
                }
                if (usable) add(other to other.defaultModelId)
            }
        }.distinctBy { "${it.first.id}/${it.second}" }.take(3)

        for ((prov, model) in candidates) {
            val out = if (prov.apiFormat == "FIREBASE_AI") {
                if (!isFirebaseReady()) continue
                val sb = StringBuilder()
                var err = false
                sandboxGemini.streamChat(model, systemPrompt, turns, null, emptyList()).collect { evt ->
                    when (evt) {
                        is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                        is StreamChunkEvent.Error -> err = true
                        else -> Unit
                    }
                }
                if (err && sb.isEmpty()) null else sb.toString()
            } else {
                callOpenAi(prov, model, systemPrompt, turns)
            }
            if (!out.isNullOrBlank()) return@withContext out
        }
        null
    }

    private fun callOpenAi(
        provider: ProviderConfigEntity,
        model: String,
        systemPrompt: String,
        turns: List<SimpleChatTurn>
    ): String? = runCatching {
        val url = if (provider.apiFormat == "OPENAI_DIRECT") provider.baseUrl.trimEnd('/') else "${provider.baseUrl.trimEnd('/')}/chat/completions"
        val msgs = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            turns.forEach { t -> put(JSONObject().put("role", t.role).put("content", t.content)) }
        }
        val payload = JSONObject().apply {
            put("model", model)
            put("messages", msgs)
            put("stream", false)
            put("max_tokens", 520)
            put("temperature", 0.3)
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
            req.addHeader("Authorization", "Bearer ${provider.apiKey}")
        }
        httpClient.newCall(req.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = resp.body?.string().orEmpty()
            JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
        }
    }.getOrNull()

    private fun isFirebaseReady(): Boolean = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) FirebaseApp.initializeApp(appContext)
        FirebaseApp.getApps(appContext).isNotEmpty()
    }.getOrDefault(false)

    companion object {
        private val _activeWorkers = MutableStateFlow<List<ActiveWorkerState>>(emptyList())
        val activeWorkers: StateFlow<List<ActiveWorkerState>> = _activeWorkers.asStateFlow()

        /**
         * Parses `workers` JSON array argument passed to `agent.spawn_subagents`.
         */
        fun parseWorkerSpecs(args: JSONObject): List<SubAgentTaskSpec> {
            val rawWorkers = args.optJSONArray("workers")
                ?: args.optString("workers").trim().takeIf { it.startsWith("[") }?.let {
                    runCatching { JSONArray(it) }.getOrNull()
                }
                ?: return emptyList()
            val out = mutableListOf<SubAgentTaskSpec>()
            for (i in 0 until rawWorkers.length().coerceAtMost(SubAgentPolicy.MAX_PARALLEL_WORKERS)) {
                val obj = rawWorkers.optJSONObject(i) ?: continue
                val goal = obj.optString("goal").trim()
                if (goal.isBlank()) continue
                val role = SubAgentRole.fromWire(obj.optString("role", "researcher"))
                val reqTools = mutableListOf<String>()
                obj.optJSONArray("tools")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        arr.optString(j).trim().takeIf { it.isNotBlank() }?.let(reqTools::add)
                    }
                }
                out.add(
                    SubAgentTaskSpec(
                        id = "sub_${UUID.randomUUID().toString().take(6)}",
                        role = role,
                        goal = goal,
                        requestedTools = reqTools
                    )
                )
            }
            return out
        }

        fun formatResultsJson(results: List<SubAgentWorkerResult>): String {
            val arr = JSONArray()
            results.forEach { r ->
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("role", r.role)
                    put("goal", r.goal)
                    put("status", r.status)
                    put("steps", r.stepCount)
                    put("duration_ms", r.durationMs)
                    put("tools_used", JSONArray(r.toolsUsed))
                    put("summary", r.summary)
                    if (r.error.isNotBlank()) put("error", r.error)
                })
            }
            return JSONObject().apply {
                put("ok", results.any { it.status == "COMPLETED" })
                put("workers_completed", results.count { it.status == "COMPLETED" })
                put("workers_total", results.size)
                put("results", arr)
            }.toString()
        }
    }
}
