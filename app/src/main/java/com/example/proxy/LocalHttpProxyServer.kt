package com.example.proxy

import android.content.Context
import com.example.agent.AgentConfig
import com.example.agent.AgentRepository
import com.example.agent.AgentSkill
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolCall
import com.example.agent.AgentToolExecutor
import com.example.agent.AgentWorkspaceFile
import com.example.agent.McpClientManager
import com.example.agent.McpServerConfig
import com.example.agent.intelligence.IntelligenceRepository
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.agent.rsi.RsiRepository
import com.example.agent.trainer.OnlineTrainerScheduler
import com.example.computeruse.ComputerUseEngine
import com.example.computeruse.ComputerUseLoopCallbacks
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.RegisteredToolSpec
import com.example.computeruse.SafetyPolicyManager
import com.example.computeruse.ScreenCaptureManager
import com.example.computeruse.ToolParamSpec
import com.example.data.local.AppDatabase
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

class LocalHttpProxyServer(
    private val context: Context,
    private val port: Int = 8082
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = AppDatabase.getInstance(context)
    private val sandboxGemini = SandboxGeminiProvider(context.applicationContext)
    private val agentRepo = AgentRepository(context.applicationContext)
    private val rsiRepo = RsiRepository.getInstance(context.applicationContext)
    private val intelRepo = IntelligenceRepository.getInstance(context.applicationContext)
    private val trainerScheduler = OnlineTrainerScheduler.getInstance(context.applicationContext)
    private val computerUseEngine = ComputerUseEngine(context.applicationContext, port)
    private val toolExecutor = computerUseEngine.toolExecutor
    private val mcpClient = McpClientManager()
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val upstreamClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val webConsoleBytes: ByteArray by lazy {
        context.assets.open("web_console.html").use { it.readBytes() }
    }

    fun start(): Result<Unit> = runCatching {
        stop()
        val socket = ServerSocket().apply {
            reuseAddress = true
            // Bind strictly to loopback so no other device on Wi-Fi/LAN can reach local agent routes
            bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 50)
        }
        serverSocket = socket
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch { handleClient(client) }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
        ProxyRuntimeManager.appendLog(
            method = "BOOT",
            path = "127.0.0.1:$port",
            detail = "Embedded proxy bound and listening",
            incrementRequests = false
        )
    }

    fun stop() {
        runCatching { acceptJob?.cancel() }
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob = null
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    private fun isFirebaseReady(): Boolean = runCatching {
        if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) {
            com.google.firebase.FirebaseApp.initializeApp(context)
        }
        com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
    }.getOrDefault(false)

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 90_000
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())
            val request = readHttpRequest(input) ?: return
            val originHeader = request.headers["origin"]
            val allowedOrigin = allowedCorsOriginFor(originHeader, port)

            if (request.method == "OPTIONS") {
                if (!originHeader.isNullOrBlank() && allowedOrigin == null) {
                    writeJson(output, 403, JSONObject().put("error", "Forbidden cross-origin request.").toString(), null)
                    return
                }
                writeResponse(output, 204, "text/plain", ByteArray(0), allowedOrigin)
                return
            }

            // Block cross-origin state-changing requests from arbitrary websites open in the browser
            if (request.method == "POST" && !originHeader.isNullOrBlank() && allowedOrigin == null) {
                writeJson(output, 403, JSONObject().put("error", "Forbidden cross-origin request.").toString(), null)
                return
            }

            try {
            when {
                request.method == "GET" && (request.path == "/" || request.path == "/index.html") -> {
                    ProxyRuntimeManager.appendLog("GET", request.path, "Served Chrome Web Console")
                    writeResponse(output, 200, "text/html; charset=utf-8", webConsoleBytes)
                }

                request.method == "GET" && (request.path == "/preview" || request.path.startsWith("/preview/")) -> {
                    serveWorkspacePreview(request.path, output)
                }

                request.method == "GET" && request.path == "/api/workspace" -> {
                    writeJson(output, 200, workspaceFilesJson().toString())
                }

                request.method == "GET" && request.path == "/api/agent" -> {
                    val cfg = agentRepo.getConfigOnce()
                    rsiRepo.ensureInitialized(cfg.rsiTokenCap)
                    writeJson(output, 200, agentStateJson(cfg).toString())
                }

                request.method == "POST" && request.path == "/api/agent" -> {
                    handleAgentApiPost(request.body, output)
                }

                request.method == "GET" && request.path == "/api/intelligence" -> {
                    writeJson(output, 200, intelligenceStateJson().toString(), allowedOrigin)
                }

                request.method == "POST" && request.path == "/api/intelligence" -> {
                    handleIntelligencePost(request.body, output, allowedOrigin)
                }

                request.method == "GET" && request.path == "/api/computer-use" -> {
                    handleComputerUseGet(output)
                }

                request.method == "POST" && request.path == "/api/computer-use" -> {
                    handleComputerUsePost(request.body, output)
                }

                request.method == "GET" && request.path == "/health" -> {
                    val providers = db.providerConfigDao().getAllOnce()
                    val startedAt = ProxyRuntimeManager.state.value.startedAtMs ?: System.currentTimeMillis()
                    val agentCfg = agentRepo.getConfigOnce()
                    SafetyPolicyManager.refreshDashboard(context.applicationContext, toolExecutor.safFiles)
                    val dash = SafetyPolicyManager.state.value
                    val json = JSONObject().apply {
                        put("status", "ok")
                        put("repo", "alishahryar1/free-claude-code")
                        put("port", port)
                        put("providers_loaded", providers.size)
                        put("agent_mode", agentCfg.agentModeEnabled)
                        put("computer_use_enabled", agentCfg.allowComputerUse)
                        put("accessibility_bound", dash.accessibilityBound)
                        put("screen_capture_active", dash.screenCaptureActive)
                        put("tools_count", ComputerUseToolRegistry.allTools.size)
                        put("workspace_files", toolExecutor.listWorkspaceFiles().size)
                        put("uptime_sec", (System.currentTimeMillis() - startedAt) / 1000)
                    }
                    writeJson(output, 200, json.toString())
                }

                request.method == "GET" && (request.path == "/v1/models" || request.path == "/v1/llm/models") -> {
                    val providers = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
                    val dataArr = JSONArray()
                    val firebaseReady = isFirebaseReady()

                    if (firebaseReady) {
                        providers.firstOrNull { it.apiFormat == "FIREBASE_AI" }?.let { sb ->
                            sb.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { modelId ->
                                dataArr.put(JSONObject().apply {
                                    put("id", "${sb.id}/$modelId")
                                    put("object", "model")
                                    put("owned_by", sb.name)
                                    put("label", "Gemini (Zero-Key): $modelId")
                                })
                            }
                        }
                    }

                    listOf(
                        "claude-sonnet-4-20250514" to "Claude Sonnet Tier (Auto Zero-Key)",
                        "claude-opus-4-20250514" to "Claude Opus Tier (Auto Zero-Key)",
                        "claude-3-5-haiku-20241022" to "Claude Haiku Tier (Auto Zero-Key)"
                    ).forEach { (id, label) ->
                        dataArr.put(JSONObject().apply {
                            put("id", id)
                            put("object", "model")
                            put("owned_by", "free-claude-code-router")
                            put("label", label)
                        })
                    }

                    providers.firstOrNull { it.id == "pollinations" }?.let { pol ->
                        pol.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { modelId ->
                            dataArr.put(JSONObject().apply {
                                put("id", "${pol.id}/$modelId")
                                put("object", "model")
                                put("owned_by", pol.name)
                                put("label", "Pollinations (Zero-Key): $modelId")
                            })
                        }
                    }

                    providers.filter { it.apiFormat != "FIREBASE_AI" && it.id != "pollinations" }.forEach { p ->
                        p.availableModelsCsv.split(",")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .forEach { modelId ->
                                dataArr.put(JSONObject().apply {
                                    put("id", "${p.id}/$modelId")
                                    put("object", "model")
                                    put("owned_by", p.name)
                                    val suffix = when {
                                        p.id == "ollama" -> " (requires local Ollama :11434)"
                                        p.apiKey.isBlank() || p.apiKey == "zero-key" -> " (needs free key)"
                                        else -> " (KEY READY)"
                                    }
                                    put("label", "${p.shortTag}: $modelId$suffix")
                                })
                            }
                    }

                    if (!firebaseReady) {
                        providers.firstOrNull { it.apiFormat == "FIREBASE_AI" }?.let { sb ->
                            sb.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { modelId ->
                                dataArr.put(JSONObject().apply {
                                    put("id", "${sb.id}/$modelId")
                                    put("object", "model")
                                    put("owned_by", sb.name)
                                    put("label", "Gemini (auto-fallback active): $modelId")
                                })
                            }
                        }
                    }

                    val resp = JSONObject().apply {
                        put("object", "list")
                        put("data", dataArr)
                    }
                    ProxyRuntimeManager.appendLog("GET", "/v1/models", "Returned ${dataArr.length()} routed models")
                    writeJson(output, 200, resp.toString())
                }

                request.method == "GET" && request.path == "/api/providers" -> {
                    val providers = db.providerConfigDao().getAllOnce()
                    val firebaseReady = isFirebaseReady()
                    val arr = JSONArray()
                    providers.forEach { p ->
                        arr.put(JSONObject().apply {
                            put("id", p.id)
                            put("name", p.name)
                            put("shortTag", p.shortTag)
                            put("baseUrl", p.baseUrl)
                            put("defaultModelId", p.defaultModelId)
                            put("mappedTier", p.mappedTier)
                            put("isEnabled", p.isEnabled)
                            put("isFreeTier", p.isFreeTier)
                            put("signupHint", p.signupHint)
                            val ready = when {
                                p.apiFormat == "FIREBASE_AI" -> firebaseReady
                                p.id == "pollinations" -> true
                                p.id == "ollama" -> true
                                else -> p.apiKey.isNotBlank() && p.apiKey != "zero-key"
                            }
                            put("hasKey", ready)
                        })
                    }
                    writeJson(output, 200, arr.toString())
                }

                request.method == "POST" && request.path == "/api/providers" -> {
                    val body = runCatching { JSONObject(request.body) }.getOrNull()
                    if (body == null) {
                        writeJson(output, 400, JSONObject().put("error", "Invalid JSON body").toString(), allowedOrigin)
                        return
                    }
                    val id = body.optString("id")
                    val existing = db.providerConfigDao().getById(id)
                    if (existing != null) {
                        val updated = existing.copy(
                            apiKey = if (body.has("apiKey")) body.optString("apiKey") else existing.apiKey,
                            isEnabled = if (body.has("isEnabled")) body.optBoolean("isEnabled") else existing.isEnabled,
                            defaultModelId = if (body.has("defaultModelId")) body.optString("defaultModelId") else existing.defaultModelId
                        )
                        db.providerConfigDao().upsert(updated)
                        ProxyRuntimeManager.appendLog("POST", "/api/providers", "Updated ${updated.name}")
                        writeJson(output, 200, JSONObject().put("ok", true).toString(), allowedOrigin)
                    } else {
                        writeJson(output, 404, JSONObject().put("error", "Provider not found").toString(), allowedOrigin)
                    }
                }

                request.method == "POST" && (request.path == "/v1/messages" || request.path == "/v1/chat/completions" || request.path == "/v1/llm/chat/completions") -> {
                    handleMessagesProxy(request, output)
                }

                else -> {
                    writeJson(output, 404, JSONObject().put("error", "Not found: ${request.path}").toString())
                }
            }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ex: Exception) {
                runCatching {
                    writeJson(
                        output,
                        500,
                        JSONObject().put("error", ex.message ?: "Internal proxy error").toString(),
                        allowedOrigin
                    )
                }
            }
        }
    }

    private suspend fun handleMessagesProxy(request: ParsedHttpRequest, output: OutputStream) {
        val isAnthropicFormat = request.path == "/v1/messages"
        val reqJson = runCatching { JSONObject(request.body) }.getOrElse {
            writeJson(output, 400, JSONObject().put("error", "Invalid JSON body").toString())
            return
        }

        val requestedModel = reqJson.optString("model", "claude-sonnet-4-20250514")
        val stream = reqJson.optBoolean("stream", false)
        val providers = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
        val (provider, targetModel) = resolveProviderAndModel(requestedModel, providers)

        if (provider == null) {
            writeJson(
                output,
                400,
                JSONObject().put("error", JSONObject().put("message", "No enabled providers configured.")).toString()
            )
            return
        }

        val isKeylessProvider = provider.apiFormat == "FIREBASE_AI" ||
            provider.id == "ollama" ||
            provider.id == "pollinations" ||
            provider.apiFormat == "OPENAI_DIRECT"
        if (!isKeylessProvider && (provider.apiKey.isBlank() || provider.apiKey == "zero-key")) {
            val hintMsg = "Provider '${provider.name}' requires a free API key (${provider.signupHint}), or switch to a Zero-Key model (Pollinations / Claude Auto Zero-Key)."
            ProxyRuntimeManager.appendLog("POST", request.path, "Missing key for ${provider.shortTag}", isError = true)
            writeJson(
                output,
                401,
                JSONObject().put("error", JSONObject().put("type", "authentication_error").put("message", hintMsg)).toString()
            )
            return
        }

        val agentConfig = agentRepo.getConfigOnce()
        val forceLlmPassthrough = request.path.startsWith("/v1/llm/") || request.headers["x-archcode-passthrough"] == "1"
        val useAgentLoop = !forceLlmPassthrough && agentConfig.agentModeEnabled && !reqJson.optBoolean("disable_agent", false)
        if (useAgentLoop) {
            val zeroKeyFallback = providers.firstOrNull { it.id == "pollinations" && it.isEnabled }
            handleAgentConversation(
                reqJson = reqJson,
                isAnthropicFormat = isAnthropicFormat,
                stream = stream,
                provider = provider,
                targetModel = targetModel,
                zeroKeyFallback = zeroKeyFallback,
                agentConfig = agentConfig,
                output = output,
                path = request.path
            )
            return
        }

        // Route built-in Zero-Key Gemini (with automatic failover to Zero-Key Pollinations if unavailable)
        if (provider.apiFormat == "FIREBASE_AI") {
            val zeroKeyFallback = providers.firstOrNull { it.id == "pollinations" && it.isEnabled }
            if (!isFirebaseReady() && zeroKeyFallback != null) {
                ProxyRuntimeManager.appendLog("POST", request.path, "Firebase unavailable -> routing via Pollinations Zero-Key")
                forwardToOpenAiProvider(reqJson, isAnthropicFormat, stream, zeroKeyFallback, zeroKeyFallback.defaultModelId, output, request.path)
                return
            }
            handleFirebaseAiRoute(reqJson, isAnthropicFormat, stream, targetModel, zeroKeyFallback, output, request.path)
            return
        }

        forwardToOpenAiProvider(reqJson, isAnthropicFormat, stream, provider, targetModel, output, request.path)
    }

    private data class AgentModelTurnResult(
        val text: String? = null,
        val httpStatus: Int = 200,
        val errorMessage: String? = null,
        val inputTokens: Int = 0,
        val outputTokens: Int = 0,
        val providerLabel: String = ""
    )

    private suspend fun handleAgentConversation(
        reqJson: JSONObject,
        isAnthropicFormat: Boolean,
        stream: Boolean,
        provider: ProviderConfigEntity,
        targetModel: String,
        zeroKeyFallback: ProviderConfigEntity?,
        agentConfig: AgentConfig,
        output: OutputStream,
        path: String
    ) {
        val baseSystem = extractSystemPrompt(reqJson)
        val conversation = extractChatTurns(reqJson)
        val allProviders = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
        val msgId = "msg_${UUID.randomUUID().toString().take(12)}"
        val taskId = "task_${UUID.randomUUID().toString().take(8)}"
        val goal = conversation.lastOrNull { it.role == "user" }?.content?.take(140) ?: "Agent task"
        val startTime = System.currentTimeMillis()
        val outputLock = Any()
        var sseStarted = false

        fun ensureSseStarted() {
            if (!stream || sseStarted) return
            sseStarted = true
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                "Cache-Control: no-cache\r\n" +
                "X-Content-Type-Options: nosniff\r\n" +
                "Referrer-Policy: no-referrer\r\n" +
                "Connection: close\r\n\r\n"
            output.write(headers.toByteArray(StandardCharsets.UTF_8))
            output.flush()
            if (isAnthropicFormat) {
                output.write(
                    ("event: message_start\ndata: " + JSONObject().put("type", "message_start").put(
                        "message",
                        JSONObject()
                            .put("id", msgId)
                            .put("type", "message")
                            .put("role", "assistant")
                            .put("model", targetModel)
                            .put("content", JSONArray())
                            .put("usage", JSONObject().put("input_tokens", 0).put("output_tokens", 0))
                    ) + "\n\n").toByteArray(StandardCharsets.UTF_8)
                )
                output.write(
                    ("event: content_block_start\ndata: " + JSONObject()
                        .put("type", "content_block_start")
                        .put("index", 0)
                        .put("content_block", JSONObject().put("type", "text").put("text", "")) + "\n\n")
                        .toByteArray(StandardCharsets.UTF_8)
                )
                output.flush()
            }
        }

        fun emitDelta(text: String) {
            if (!stream || text.isEmpty()) return
            synchronized(outputLock) {
                ensureSseStarted()
                if (isAnthropicFormat) {
                    val data = JSONObject()
                        .put("type", "content_block_delta")
                        .put("index", 0)
                        .put("delta", JSONObject().put("type", "text_delta").put("text", text))
                    output.write("event: content_block_delta\ndata: $data\n\n".toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                } else {
                    val chunk = JSONObject().apply {
                        put("id", msgId)
                        put("object", "chat.completion.chunk")
                        put("model", targetModel)
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject()
                                    .put("index", 0)
                                    .put("delta", JSONObject().put("content", text))
                            )
                        )
                    }
                    output.write("data: $chunk\n\n".toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                }
            }
        }

        fun emitToolEvent(eventName: String, payload: JSONObject) {
            if (!stream) return
            synchronized(outputLock) {
                ensureSseStarted()
                if (isAnthropicFormat) {
                    output.write("event: $eventName\ndata: $payload\n\n".toByteArray(StandardCharsets.UTF_8))
                } else {
                    output.write("data: $payload\n\n".toByteArray(StandardCharsets.UTF_8))
                }
                output.flush()
            }
        }

        fun finishSse(inTokens: Int, outTokens: Int) {
            if (!stream) return
            synchronized(outputLock) {
                ensureSseStarted()
                if (isAnthropicFormat) {
                    output.write(
                        ("event: content_block_stop\ndata: " + JSONObject().put("type", "content_block_stop").put("index", 0) + "\n\n")
                            .toByteArray(StandardCharsets.UTF_8)
                    )
                    output.write(
                        ("event: message_delta\ndata: " + JSONObject()
                            .put("type", "message_delta")
                            .put("delta", JSONObject().put("stop_reason", "end_turn"))
                            .put("usage", JSONObject().put("input_tokens", inTokens).put("output_tokens", outTokens)) + "\n\n")
                            .toByteArray(StandardCharsets.UTF_8)
                    )
                    output.write(("event: message_stop\ndata: " + JSONObject().put("type", "message_stop") + "\n\n").toByteArray(StandardCharsets.UTF_8))
                } else {
                    output.write("data: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                }
                output.flush()
            }
        }

        SafetyPolicyManager.resetEmergencyFlag()
        SafetyPolicyManager.setConfirmationPolicy(agentConfig.requireApprovalForConsequential)
        val currentJob = kotlin.coroutines.coroutineContext[Job]
        if (currentJob != null) {
            SafetyPolicyManager.registerTaskJob(taskId, goal, currentJob)
        }

        val outcome = try {
            computerUseEngine.runAutonomousLoop(
                taskId = taskId,
                goal = goal,
                provider = provider,
                targetModel = targetModel,
                allProviders = if (zeroKeyFallback != null && allProviders.none { it.id == zeroKeyFallback.id }) {
                    allProviders + zeroKeyFallback
                } else {
                    allProviders
                },
                baseSystemPrompt = baseSystem,
                initialTurns = conversation,
                agentConfig = agentConfig,
                maxTokens = reqJson.optInt("max_tokens", 4096),
                temperature = reqJson.optDouble("temperature", 0.4),
                callbacks = ComputerUseLoopCallbacks(
                    onTextDelta = { txt -> emitDelta(txt) },
                    onToolStart = { step, call ->
                        emitToolEvent(
                            "tool_progress",
                            JSONObject()
                                .put("type", "tool_progress")
                                .put("step", step + 1)
                                .put("tool", call.name)
                                .put("status", "running")
                        )
                    },
                    onToolFinished = { step, call, result, isError ->
                        val summaryLine = result.lines()
                            .firstOrNull { l -> val t = l.trim(); t.isNotBlank() && t != "{" && t != "}" }
                            ?.take(140) ?: "Done"
                        emitToolEvent(
                            "tool_result",
                            JSONObject()
                                .put("type", "tool_result")
                                .put("step", step + 1)
                                .put("tool", call.name)
                                .put("is_error", isError)
                                .put("summary", summaryLine)
                        )
                    },
                    onReasoningStep = { step, summary, action ->
                        emitToolEvent(
                            "tool_progress",
                            JSONObject()
                                .put("type", "tool_progress")
                                .put("step", step + 1)
                                .put("tool", action)
                                .put("status", "reasoning")
                                .put("summary", summary)
                        )
                    }
                )
            )
        } finally {
            SafetyPolicyManager.clearTaskJob(taskId)
        }

        val elapsed = System.currentTimeMillis() - startTime
        when (outcome) {
            is ComputerUseEngine.LoopOutcome.Completed -> {
                ProxyRuntimeManager.recordLatency(elapsed)
                ProxyRuntimeManager.appendLog("POST", path, "Agent (${outcome.providerLabel}) · ${elapsed}ms")
                if (stream) {
                    finishSse(outcome.inTokens, outcome.outTokens)
                } else {
                    writeNonStreamingAgentResponse(output, isAnthropicFormat, targetModel, outcome.finalText, outcome.inTokens, outcome.outTokens)
                }
            }
            is ComputerUseEngine.LoopOutcome.Stopped -> {
                ProxyRuntimeManager.recordLatency(elapsed)
                ProxyRuntimeManager.appendLog("POST", path, "Agent stopped by user")
                if (stream) {
                    emitDelta("\n[Stopped by user]\n")
                    finishSse(outcome.inTokens, outcome.outTokens)
                } else {
                    writeNonStreamingAgentResponse(
                        output,
                        isAnthropicFormat,
                        targetModel,
                        outcome.partialText.ifBlank { "Stopped by user." },
                        outcome.inTokens,
                        outcome.outTokens
                    )
                }
            }
            is ComputerUseEngine.LoopOutcome.Error -> {
                ProxyRuntimeManager.appendLog("POST", path, "Agent error: ${outcome.message}", isError = true)
                if (stream && sseStarted) {
                    synchronized(outputLock) {
                        if (isAnthropicFormat) {
                            val errEvt = JSONObject().put("type", "error")
                                .put("error", JSONObject().put("type", "api_error").put("message", outcome.message))
                            output.write("event: error\ndata: $errEvt\n\n".toByteArray(StandardCharsets.UTF_8))
                        } else {
                            output.write("data: ${JSONObject().put("error", JSONObject().put("message", outcome.message))}\n\n".toByteArray(StandardCharsets.UTF_8))
                        }
                        output.flush()
                    }
                } else {
                    writeJson(
                        output,
                        outcome.httpStatus.coerceIn(400, 599),
                        JSONObject().put("error", JSONObject().put("type", "upstream_error").put("message", outcome.message)).toString()
                    )
                }
            }
        }
    }

    private fun writeNonStreamingAgentResponse(
        output: OutputStream,
        isAnthropicFormat: Boolean,
        model: String,
        content: String,
        inTokens: Int,
        outTokens: Int
    ) {
        if (isAnthropicFormat) {
            val resp = JSONObject().apply {
                put("id", "msg_${UUID.randomUUID().toString().take(12)}")
                put("type", "message")
                put("role", "assistant")
                put("model", model)
                put("content", JSONArray().put(JSONObject().put("type", "text").put("text", content)))
                put("stop_reason", "end_turn")
                put("usage", JSONObject().put("input_tokens", inTokens).put("output_tokens", outTokens))
            }
            writeJson(output, 200, resp.toString())
        } else {
            val resp = JSONObject().apply {
                put("id", "chatcmpl_${UUID.randomUUID().toString().take(12)}")
                put("object", "chat.completion")
                put("model", model)
                put(
                    "choices",
                    JSONArray().put(
                        JSONObject()
                            .put("index", 0)
                            .put("message", JSONObject().put("role", "assistant").put("content", content))
                            .put("finish_reason", "stop")
                    )
                )
            }
            writeJson(output, 200, resp.toString())
        }
    }

    private fun resolveSharedOpenCodeFile(relPath: String): File? {
        val cleaned = relPath.trim().trimStart('/')
        val sharedRoot = File("/storage/emulated/0/Documents/ArchCode").canonicalFile
        if (!sharedRoot.exists() || !sharedRoot.isDirectory) return null
        if (cleaned.isBlank()) return sharedRoot
        val target = File(sharedRoot, cleaned).canonicalFile
        if (!target.path.startsWith(sharedRoot.path + File.separator) && target != sharedRoot) return null
        return target
    }

    private fun listSharedOpenCodeFiles(): List<AgentWorkspaceFile> {
        val sharedRoot = File("/storage/emulated/0/Documents/ArchCode").canonicalFile
        if (!sharedRoot.exists() || !sharedRoot.isDirectory) return emptyList()
        return runCatching {
            sharedRoot.walkTopDown()
                .maxDepth(4)
                .filter { it.isFile && !it.name.startsWith(".") }
                .map { file ->
                    val rel = file.relativeTo(sharedRoot).path.replace(File.separatorChar, '/')
                    AgentWorkspaceFile(
                        path = rel,
                        sizeBytes = file.length(),
                        modifiedAtMs = file.lastModified(),
                        previewUrl = "http://127.0.0.1:$port/preview/$rel"
                    )
                }
                .take(120)
                .toList()
        }.getOrDefault(emptyList())
    }

    private fun mergedPreviewFiles(): List<AgentWorkspaceFile> {
        val internal = toolExecutor.listWorkspaceFiles()
        val internalPaths = internal.map { it.path }.toSet()
        val shared = listSharedOpenCodeFiles().filterNot { it.path in internalPaths }
        return (internal + shared).sortedByDescending { it.modifiedAtMs }
    }

    private fun serveWorkspacePreview(rawPath: String, output: OutputStream) {
        val rawRel = rawPath.removePrefix("/preview").trimStart('/')
        val decodedRel = runCatching { URLDecoder.decode(rawRel, "UTF-8") }.getOrDefault(rawRel)

        if (decodedRel.isBlank()) {
            val indexFile = toolExecutor.resolveSafeWorkspaceFile("index.html")
                ?.takeIf { it.exists() && it.isFile }
                ?: resolveSharedOpenCodeFile("index.html")?.takeIf { it.exists() && it.isFile }
            if (indexFile != null) {
                val bytes = runCatching { indexFile.readBytes() }.getOrDefault(ByteArray(0))
                ProxyRuntimeManager.appendLog("GET", rawPath, "Served localhost /preview/index.html")
                writeResponse(output, 200, "text/html; charset=utf-8", bytes)
                return
            }
            val files = mergedPreviewFiles()
            val listHtml = buildString {
                append("<!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
                append("<title>ArchCode Localhost Preview</title>")
                append("<style>body{background:#11111b;color:#cdd6f4;font-family:monospace;padding:24px;max-width:760px;margin:auto;}")
                append("a{color:#89b4fa;text-decoration:none;}a:hover{text-decoration:underline;}")
                append(".card{background:#181825;border:1px solid #313244;border-radius:10px;padding:16px;margin-top:14px;}")
                append(".row{padding:8px 0;border-bottom:1px solid #313244;display:flex;justify-content:space-between;}</style></head><body>")
                append("<h2>ArchCode Localhost Workspace (/preview/)</h2>")
                append("<p><a href='/'>← Back to ArchCode Chat</a></p><div class='card'>")
                if (files.isEmpty()) {
                    append("<p>No files saved in workspace yet. Ask OpenCode or Agent in chat to build a website or save a document!</p>")
                } else {
                    files.forEach { f ->
                        val safePath = escapeHtml(f.path)
                        append("<div class='row'><a href='/preview/$safePath'>$safePath</a><span>${f.sizeBytes} B</span></div>")
                    }
                }
                append("</div></body></html>")
            }
            writeResponse(output, 200, "text/html; charset=utf-8", listHtml.toByteArray(StandardCharsets.UTF_8))
            return
        }

        val target = toolExecutor.resolveSafeWorkspaceFile(decodedRel)
            ?.takeIf { it.exists() && it.isFile }
            ?: resolveSharedOpenCodeFile(decodedRel)?.takeIf { it.exists() && it.isFile }
        if (target == null) {
            val safeRel = escapeHtml(decodedRel)
            val notFoundHtml = "<!DOCTYPE html><html><body style='background:#11111b;color:#cdd6f4;font-family:monospace;padding:24px;'><h3>404 · File not found in workspace</h3><p>$safeRel</p><p><a href='/preview/' style='color:#89b4fa;'>Browse workspace</a> · <a href='/' style='color:#fab387;'>Back to Chat</a></p></body></html>"
            writeResponse(output, 404, "text/html; charset=utf-8", notFoundHtml.toByteArray(StandardCharsets.UTF_8))
            return
        }

        val mime = when (target.extension.lowercase()) {
            "html", "htm" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "md", "txt", "csv", "py", "kt", "xml" -> "text/plain; charset=utf-8"
            else -> "application/octet-stream"
        }
        val bytes = runCatching { target.readBytes() }.getOrDefault(ByteArray(0))
        ProxyRuntimeManager.appendLog("GET", rawPath, "Served ${target.name} (${bytes.size}B)")
        writeResponse(output, 200, mime, bytes)
    }

    private fun workspaceFilesJson(): JSONArray {
        val arr = JSONArray()
        mergedPreviewFiles().forEach { f ->
            arr.put(
                JSONObject().apply {
                    put("path", f.path)
                    put("sizeBytes", f.sizeBytes)
                    put("modifiedAtMs", f.modifiedAtMs)
                    put("previewUrl", f.previewUrl)
                }
            )
        }
        return arr
    }

    private fun agentStateJson(cfg: AgentConfig): JSONObject {
        val skillsArr = JSONArray()
        cfg.skills.forEach { s ->
            skillsArr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("source", s.source)
                    put("description", s.description)
                    put("instructions", s.instructions)
                    put("isEnabled", s.isEnabled)
                }
            )
        }
        val mcpArr = JSONArray()
        cfg.mcpServers.forEach { m ->
            mcpArr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("sourceRepo", m.sourceRepo)
                    put("url", m.url)
                    put("description", m.description)
                    put("isBuiltIn", m.isBuiltIn)
                    put("isEnabled", m.isEnabled)
                    put("lastStatus", m.lastStatus)
                    put("discoveredTools", JSONArray(m.discoveredTools))
                }
            )
        }
        val toolsArr = JSONArray()
        AgentSkillsCatalog.builtInTools().forEach { t ->
            toolsArr.put(
                JSONObject().apply {
                    put("name", t.name)
                    put("category", t.category)
                    put("description", t.description)
                }
            )
        }
        val logsArr = JSONArray()
        AgentRepository.toolLogs.value.take(20).forEach { l ->
            logsArr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("time", l.time)
                    put("toolName", l.toolName)
                    put("summary", l.summary)
                    put("isError", l.isError)
                }
            )
        }
        val rsi = rsiRepo.state.value
        val rsiSnapshotsArr = JSONArray()
        rsi.snapshots.take(20).forEach { snap ->
            rsiSnapshotsArr.put(
                JSONObject().apply {
                    put("version", snap.version)
                    put("timestampMs", snap.timestampMs)
                    put("triggerTaskGoal", snap.triggerTaskGoal)
                    put("deltaSummary", snap.deltaSummary)
                    put("tokenEstimate", snap.tokenEstimate)
                    put("source", snap.source)
                }
            )
        }
        val rsiRulesArr = JSONArray()
        rsi.rules.forEach { r ->
            rsiRulesArr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("kind", r.kind.name)
                    put("scope", r.scope)
                    put("text", r.text)
                    put("confidence", r.confidence)
                    put("wins", r.wins)
                    put("fails", r.fails)
                    put("pinned", r.pinned)
                }
            )
        }
        val rsiJson = JSONObject().apply {
            put("version", rsi.version)
            put("markdown", rsi.markdownContent)
            put("tokenEstimate", rsi.tokenEstimate)
            put("tokenCap", cfg.rsiTokenCap)
            put("syncTarget", rsi.syncTarget.label)
            put("syncPath", rsi.syncPathLabel)
            put("lastStatus", rsi.lastStatus)
            put("lastDeltaBadge", rsi.lastDeltaBadge)
            put("isReflecting", rsi.isReflecting)
            put("rules", rsiRulesArr)
            put("snapshots", rsiSnapshotsArr)
        }
        return JSONObject().apply {
            put("agentModeEnabled", cfg.agentModeEnabled)
            put("allowPhoneTools", cfg.allowPhoneTools)
            put("allowWebTools", cfg.allowWebTools)
            put("allowComputerUse", cfg.allowComputerUse)
            put("requireApprovalForConsequential", cfg.requireApprovalForConsequential)
            put("maxToolSteps", cfg.maxToolSteps)
            put("systemInstructions", cfg.systemInstructions)
            put("rsiEnabled", cfg.rsiEnabled)
            put("rsiAutoReflect", cfg.rsiAutoReflect)
            put("rsiTokenCap", cfg.rsiTokenCap)
            put("rsi", rsiJson)
            put("skills", skillsArr)
            put("mcpServers", mcpArr)
            put("tools", toolsArr)
            put("workspaceFiles", workspaceFilesJson())
            put("logs", logsArr)
        }
    }

    private suspend fun handleAgentApiPost(rawBody: String, output: OutputStream) {
        val body = runCatching { JSONObject(rawBody) }.getOrNull()
        if (body == null) {
            writeJson(output, 400, JSONObject().put("error", "Invalid JSON").toString())
            return
        }
        val action = body.optString("action", "save_config")
        var mcpResultMsg = ""
        when (action) {
            "toggle_skill" -> {
                val id = body.optString("skillId")
                val enabled = body.optBoolean("isEnabled", true)
                agentRepo.updateConfig { cfg ->
                    cfg.copy(skills = cfg.skills.map { if (it.id == id) it.copy(isEnabled = enabled) else it })
                }
            }
            "add_skill" -> {
                val name = body.optString("name").trim()
                val instructions = body.optString("instructions").trim()
                if (name.isNotBlank() && instructions.isNotBlank()) {
                    val skill = AgentSkill(
                        id = "custom_${UUID.randomUUID().toString().take(6)}",
                        name = name,
                        source = "User Custom Skill",
                        description = body.optString("description").trim().ifBlank { instructions.take(70) },
                        instructions = instructions,
                        isEnabled = true
                    )
                    agentRepo.updateConfig { cfg -> cfg.copy(skills = cfg.skills + skill) }
                }
            }
            "delete_skill" -> {
                val id = body.optString("skillId")
                agentRepo.updateConfig { cfg -> cfg.copy(skills = cfg.skills.filterNot { it.id == id }) }
            }
            "toggle_mcp" -> {
                val id = body.optString("mcpId")
                val enabled = body.optBoolean("isEnabled", true)
                agentRepo.updateConfig { cfg ->
                    cfg.copy(mcpServers = cfg.mcpServers.map { if (it.id == id) it.copy(isEnabled = enabled) else it })
                }
            }
            "add_mcp" -> {
                val name = body.optString("name").trim()
                val url = body.optString("url").trim()
                if (name.isNotBlank() && url.isNotBlank()) {
                    val srv = McpServerConfig(
                        id = "mcp_${UUID.randomUUID().toString().take(6)}",
                        name = name,
                        sourceRepo = "Custom HTTP MCP",
                        url = url,
                        authHeader = body.optString("authHeader").trim(),
                        description = body.optString("description").trim().ifBlank { "Custom remote MCP endpoint" },
                        isBuiltIn = false,
                        isEnabled = true,
                        lastStatus = "Added (tap Test)"
                    )
                    agentRepo.updateConfig { cfg -> cfg.copy(mcpServers = cfg.mcpServers + srv) }
                }
            }
            "delete_mcp" -> {
                val id = body.optString("mcpId")
                agentRepo.updateConfig { cfg -> cfg.copy(mcpServers = cfg.mcpServers.filterNot { it.id == id && !it.isBuiltIn }) }
            }
            "test_mcp" -> {
                val id = body.optString("mcpId")
                val cfg = agentRepo.getConfigOnce()
                val srv = cfg.mcpServers.firstOrNull { it.id == id }
                if (srv != null) {
                    val res = mcpClient.discoverTools(srv)
                    res.onSuccess { tools ->
                        val names = tools.map { it.toolName }
                        mcpResultMsg = "Connected: ${names.size} tools (${names.joinToString(", ")})"
                        agentRepo.updateConfig { cur ->
                            cur.copy(mcpServers = cur.mcpServers.map {
                                if (it.id == id) it.copy(discoveredTools = names, lastStatus = "Connected (${names.size} tools)", isEnabled = true) else it
                            })
                        }
                    }.onFailure { err ->
                        mcpResultMsg = "Error: ${err.message}"
                        agentRepo.updateConfig { cur ->
                            cur.copy(mcpServers = cur.mcpServers.map {
                                if (it.id == id) it.copy(lastStatus = "Error: ${err.message?.take(60)}") else it
                            })
                        }
                    }
                }
            }
            "delete_file" -> {
                toolExecutor.deleteWorkspaceFile(body.optString("path"))
            }
            "rsi_refresh" -> {
                rsiRepo.refreshFromDisk(agentRepo.getConfigOnce().rsiTokenCap)
            }
            "rsi_save" -> {
                val cap = agentRepo.getConfigOnce().rsiTokenCap
                val res = rsiRepo.saveManualMarkdown(body.optString("markdown"), cap)
                mcpResultMsg = res.fold(
                    onSuccess = { "Saved RSI.md v${it.version}" },
                    onFailure = { "Error: ${it.message ?: "invalid RSI.md"}" }
                )
            }
            "rsi_pin" -> {
                val cap = agentRepo.getConfigOnce().rsiTokenCap
                rsiRepo.toggleRulePin(body.optString("ruleId"), cap)
            }
            "rsi_delete" -> {
                val cap = agentRepo.getConfigOnce().rsiTokenCap
                rsiRepo.deleteRule(body.optString("ruleId"), cap)
            }
            "rsi_restore" -> {
                val cap = agentRepo.getConfigOnce().rsiTokenCap
                val ver = body.optInt("version", -1)
                val res = rsiRepo.restoreSnapshot(ver, cap)
                mcpResultMsg = res.fold(
                    onSuccess = { "Restored v$ver as v${it.version}" },
                    onFailure = { "Error: ${it.message ?: "restore failed"}" }
                )
            }
            "rsi_reset" -> {
                val cap = agentRepo.getConfigOnce().rsiTokenCap
                val st = rsiRepo.resetToStarter(cap)
                mcpResultMsg = "Reset RSI.md to v${st.version}"
            }
            "reset_defaults" -> {
                agentRepo.updateConfig { AgentConfig() }
            }
            else -> {
                agentRepo.updateConfig { cur ->
                    cur.copy(
                        agentModeEnabled = if (body.has("agentModeEnabled")) body.optBoolean("agentModeEnabled") else cur.agentModeEnabled,
                        allowPhoneTools = if (body.has("allowPhoneTools")) body.optBoolean("allowPhoneTools") else cur.allowPhoneTools,
                        allowWebTools = if (body.has("allowWebTools")) body.optBoolean("allowWebTools") else cur.allowWebTools,
                        allowComputerUse = if (body.has("allowComputerUse")) body.optBoolean("allowComputerUse") else cur.allowComputerUse,
                        requireApprovalForConsequential = if (body.has("requireApprovalForConsequential")) body.optBoolean("requireApprovalForConsequential") else cur.requireApprovalForConsequential,
                        maxToolSteps = if (body.has("maxToolSteps")) body.optInt("maxToolSteps").coerceIn(1, 16) else cur.maxToolSteps,
                        systemInstructions = if (body.has("systemInstructions")) body.optString("systemInstructions") else cur.systemInstructions,
                        rsiEnabled = if (body.has("rsiEnabled")) body.optBoolean("rsiEnabled") else cur.rsiEnabled,
                        rsiAutoReflect = if (body.has("rsiAutoReflect")) body.optBoolean("rsiAutoReflect") else cur.rsiAutoReflect,
                        rsiTokenCap = if (body.has("rsiTokenCap")) body.optInt("rsiTokenCap").coerceIn(200, 1600) else cur.rsiTokenCap,
                        subAgentsEnabled = if (body.has("subAgentsEnabled")) body.optBoolean("subAgentsEnabled") else cur.subAgentsEnabled,
                        trainerEnabled = if (body.has("trainerEnabled")) body.optBoolean("trainerEnabled") else cur.trainerEnabled,
                        trainerIntervalMinutes = if (body.has("trainerIntervalMinutes")) body.optInt("trainerIntervalMinutes").coerceIn(5, 60) else cur.trainerIntervalMinutes,
                        graphInjectionEnabled = if (body.has("graphInjectionEnabled")) body.optBoolean("graphInjectionEnabled") else cur.graphInjectionEnabled
                    )
                }
                SafetyPolicyManager.setConfirmationPolicy(agentRepo.getConfigOnce().requireApprovalForConsequential)
            }
        }
        val latest = agentRepo.getConfigOnce()
        val resp = agentStateJson(latest).apply {
            put("ok", true)
            if (mcpResultMsg.isNotBlank()) put("message", mcpResultMsg)
        }
        writeJson(output, 200, resp.toString())
    }

    private suspend fun intelligenceStateJson(): JSONObject {
        intelRepo.ensureBootstrapped()
        val cfg = agentRepo.getConfigOnce()
        val nodes = intelRepo.getAllNodesOnce()
        val edges = intelRepo.edgesFlow.first()
        val drills = intelRepo.getRecentDrillsOnce(25)
        val runs = intelRepo.subAgentRunsFlow.first().take(15)
        val status = intelRepo.trainerStatus.value
        val metrics = ReasoningGraphEngine.computeRollingMetrics(drills, nodes.size, edges.size, status.currentTier)

        val nodesArr = JSONArray()
        nodes.sortedByDescending { (if (it.pinned) 10.0 else 0.0) + it.confidence }.take(30).forEach { n ->
            nodesArr.put(JSONObject().apply {
                put("id", n.id)
                put("kind", n.kind)
                put("label", n.label)
                put("detail", n.detail)
                put("domain", n.domain)
                put("confidence", n.confidence)
                put("wins", n.wins)
                put("fails", n.fails)
                put("pinned", n.pinned)
            })
        }
        val drillsArr = JSONArray()
        drills.forEach { d ->
            drillsArr.put(JSONObject().apply {
                put("id", d.id)
                put("tier", d.tier)
                put("category", d.category)
                put("scenarioTitle", d.scenarioTitle)
                put("outcome", d.outcome)
                put("score", d.score)
                put("errorClass", d.errorClass)
                put("latencyMs", d.durationMs)
            })
        }
        val runsArr = JSONArray()
        runs.forEach { r ->
            runsArr.put(JSONObject().apply {
                put("id", r.id)
                put("role", r.role)
                put("objective", r.goal)
                put("status", r.status)
                put("durationMs", r.durationMs)
                put("summary", r.resultSummary)
            })
        }
        return JSONObject().apply {
            put("nodeCount", nodes.size)
            put("edgeCount", edges.size)
            put("rollingPassRate", metrics.rollingPassRate)
            put("errorEliminationRate", metrics.errorEliminationRate)
            put("avgDrillScore", metrics.avgDrillScore)
            put("currentTier", status.currentTier)
            put("drillsToday", status.drillsToday)
            put("isRunningDrill", status.isRunningDrill)
            put("lastMessage", status.lastMessage)
            put("subAgentsEnabled", cfg.subAgentsEnabled)
            put("trainerEnabled", cfg.trainerEnabled)
            put("trainerIntervalMinutes", cfg.trainerIntervalMinutes)
            put("graphInjectionEnabled", cfg.graphInjectionEnabled)
            put("nodes", nodesArr)
            put("drills", drillsArr)
            put("subAgentRuns", runsArr)
        }
    }

    private suspend fun handleIntelligencePost(rawBody: String, output: OutputStream, allowedOrigin: String?) {
        val body = runCatching { JSONObject(rawBody) }.getOrNull()
        if (body == null) {
            writeJson(output, 400, JSONObject().put("error", "Invalid JSON").toString(), allowedOrigin)
            return
        }
        val action = body.optString("action")
        var msg = ""
        when (action) {
            "run_drill" -> {
                val cfg = agentRepo.getConfigOnce()
                val providers = db.providerConfigDao().getAllOnce()
                val fbReady = isFirebaseReady()
                val activeProv = providers.firstOrNull { OnlineTrainerScheduler.isProviderUsableForDrill(it, fbReady) }
                val res = trainerScheduler.runSingleDrillNow(
                    agentConfig = cfg,
                    providers = providers,
                    activeProviderId = activeProv?.id ?: "pollinations",
                    activeModelId = activeProv?.defaultModelId ?: "openai-fast"
                )
                msg = if (res != null) "Drill ${res.outcome} (${res.score}/100) · Tier ${res.tier}" else intelRepo.trainerStatus.value.lastMessage
            }
            "prune" -> {
                val count = intelRepo.pruneWeakNodes()
                msg = if (count > 0) "Pruned $count weak node(s)" else "Graph is already clean"
            }
            "export" -> {
                msg = intelRepo.exportToSharedFolder().fold(
                    onSuccess = { "Exported to $it" },
                    onFailure = { "Error: ${it.message ?: "export failed"}" }
                )
            }
            "reset" -> {
                intelRepo.resetIntelligenceDatabase()
                msg = "Intelligence DB reset"
            }
            "toggle_pin" -> {
                intelRepo.togglePinNode(body.optString("nodeId"))
                msg = "Updated pin"
            }
            "delete_node" -> {
                intelRepo.deleteNode(body.optString("nodeId"))
                msg = "Deleted node"
            }
            else -> {
                writeJson(output, 400, JSONObject().put("error", "Unknown intelligence action").toString(), allowedOrigin)
                return
            }
        }
        val resp = intelligenceStateJson().apply {
            put("ok", true)
            put("message", msg)
        }
        writeJson(output, 200, resp.toString(), allowedOrigin)
    }

    private suspend fun buildComputerUseStateJson(): JSONObject {
        SafetyPolicyManager.refreshDashboard(context.applicationContext, toolExecutor.safFiles)
        val dash = SafetyPolicyManager.state.value
        val screen = ScreenCaptureManager.state.value
        val cfg = agentRepo.getConfigOnce()
        val tasks = runCatching { db.taskDao().observeRecentTasks().first() }.getOrDefault(emptyList())

        val safArr = JSONArray()
        dash.grantedSafFolders.forEach { r ->
            safArr.put(JSONObject().put("id", r.id).put("label", r.label))
        }
        val procArr = JSONArray()
        dash.runningProcesses.forEach { p ->
            procArr.put(
                JSONObject()
                    .put("processId", p.processId)
                    .put("command", p.command)
                    .put("status", p.status)
                    .put("exitCode", p.exitCode ?: -1)
                    .put("outputPreview", p.outputPreview)
            )
        }
        val actArr = JSONArray()
        dash.recentActions.take(20).forEach { a ->
            actArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("time", a.time)
                    .put("toolName", a.toolName)
                    .put("status", a.status)
                    .put("summary", a.summary)
                    .put("isError", a.isError)
            )
        }
        val tasksArr = JSONArray()
        tasks.take(10).forEach { t ->
            tasksArr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("goal", t.goal)
                    .put("status", t.status)
                    .put("modelId", t.modelId)
                    .put("currentStep", t.currentStep)
                    .put("maxSteps", t.maxSteps)
                    .put("reasoningSummary", t.reasoningSummary)
                    .put("lastAction", t.lastAction)
                    .put("finalReport", t.finalReport.take(500))
            )
        }
        return JSONObject().apply {
            put("accessibilityEnabled", dash.accessibilityEnabled)
            put("accessibilityBound", dash.accessibilityBound)
            put("activeWindowPackage", dash.activeWindowPackage)
            put("screenCaptureActive", dash.screenCaptureActive)
            put("lastCapturePreviewUrl", screen.lastCapturePreviewUrl)
            put("lastCaptureWidth", screen.lastCaptureWidth)
            put("lastCaptureHeight", screen.lastCaptureHeight)
            put("notificationsGranted", dash.notificationsGranted)
            put("proxyRunning", dash.proxyRunning)
            put("allowComputerUse", cfg.allowComputerUse)
            put("requireApprovalForConsequential", cfg.requireApprovalForConsequential)
            put("isTaskRunning", dash.isTaskRunning)
            put("activeTaskId", dash.activeTaskId ?: JSONObject.NULL)
            put("activeTaskGoal", dash.activeTaskGoal)
            put("activeTaskReasoning", dash.activeTaskReasoning)
            put("activeTaskCurrentAction", dash.activeTaskCurrentAction)
            put("emergencyStopTriggered", dash.emergencyStopTriggered)
            put("toolsCount", ComputerUseToolRegistry.allTools.size)
            dash.pendingApproval?.let { apr ->
                put(
                    "pendingApproval",
                    JSONObject()
                        .put("id", apr.id)
                        .put("toolName", apr.canonicalToolName)
                        .put("category", apr.category)
                        .put("reason", apr.reason)
                        .put("argsSummary", apr.argsSummary)
                )
            }
            put("grantedSafFolders", safArr)
            put("runningProcesses", procArr)
            put("recentActions", actArr)
            put("recentTasks", tasksArr)
        }
    }

    private suspend fun handleComputerUseGet(output: OutputStream) {
        writeJson(output, 200, buildComputerUseStateJson().toString())
    }

    private suspend fun handleComputerUsePost(rawBody: String, output: OutputStream) {
        val body = runCatching { JSONObject(rawBody) }.getOrNull()
        if (body == null) {
            writeJson(output, 400, JSONObject().put("error", "Invalid JSON").toString())
            return
        }
        when (body.optString("action")) {
            "emergency_stop" -> {
                val count = SafetyPolicyManager.emergencyStop(context.applicationContext)
                ProxyRuntimeManager.appendLog("POST", "/api/computer-use", "Emergency STOP triggered ($count halted)")
            }
            "resolve_approval" -> {
                val id = body.optString("approvalId")
                val approved = body.optBoolean("approved", false)
                SafetyPolicyManager.resolveApproval(id, approved)
            }
            "set_confirmation_policy" -> {
                val req = body.optBoolean("requireConfirmation", true)
                SafetyPolicyManager.setConfirmationPolicy(req)
                agentRepo.updateConfig { it.copy(requireApprovalForConsequential = req) }
            }
            "stop_process" -> {
                toolExecutor.terminal.stopProcess(body.optString("processId"))
            }
            "remove_saf_root" -> {
                toolExecutor.safFiles.removeGrantedRoot(body.optString("id"))
            }
            "delete_task" -> {
                val tid = body.optString("taskId")
                if (tid.isNotBlank()) db.taskDao().deleteTask(tid)
            }
            "run_task" -> {
                val goal = body.optString("goal").trim()
                val requestedModel = body.optString("model", "claude-sonnet-4-20250514")
                if (goal.isBlank()) {
                    writeJson(output, 400, JSONObject().put("error", "Goal is required").toString())
                    return
                }
                val providers = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
                val (provider, targetModel) = resolveProviderAndModel(requestedModel, providers)
                if (provider == null) {
                    writeJson(output, 400, JSONObject().put("error", "No enabled providers").toString())
                    return
                }
                val cfg = agentRepo.getConfigOnce()
                val taskId = "task_${UUID.randomUUID().toString().take(8)}"
                SafetyPolicyManager.resetEmergencyFlag()
                SafetyPolicyManager.setConfirmationPolicy(cfg.requireApprovalForConsequential)
                val job = scope.launch {
                    try {
                        computerUseEngine.runAutonomousLoop(
                            taskId = taskId,
                            goal = goal,
                            provider = provider,
                            targetModel = targetModel,
                            allProviders = providers,
                            baseSystemPrompt = "",
                            initialTurns = listOf(SimpleChatTurn("user", goal)),
                            agentConfig = cfg,
                            callbacks = ComputerUseLoopCallbacks()
                        )
                    } finally {
                        SafetyPolicyManager.clearTaskJob(taskId)
                    }
                }
                SafetyPolicyManager.registerTaskJob(taskId, goal, job)
                val resp = buildComputerUseStateJson().apply {
                    put("ok", true)
                    put("taskId", taskId)
                }
                writeJson(output, 200, resp.toString())
                return
            }
        }
        val resp = buildComputerUseStateJson().apply { put("ok", true) }
        writeJson(output, 200, resp.toString())
    }

    private fun forwardToOpenAiProvider(
        reqJson: JSONObject,
        isAnthropicFormat: Boolean,
        stream: Boolean,
        provider: ProviderConfigEntity,
        targetModel: String,
        output: OutputStream,
        path: String
    ) {
        val openAiPayload = if (isAnthropicFormat) {
            convertAnthropicToOpenAi(reqJson, targetModel)
        } else {
            JSONObject(reqJson.toString()).apply { put("model", targetModel) }
        }

        val targetUrl = if (provider.apiFormat == "OPENAI_DIRECT") {
            provider.baseUrl.trimEnd('/')
        } else {
            "${provider.baseUrl.trimEnd('/')}/chat/completions"
        }
        val startTime = System.currentTimeMillis()
        val okReqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("Content-Type", "application/json")
            .post(openAiPayload.toString().toRequestBody("application/json".toMediaType()))

        if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
            okReqBuilder.addHeader("Authorization", "Bearer ${provider.apiKey}")
        }
        if (provider.id == "openrouter") {
            okReqBuilder.addHeader("HTTP-Referer", "https://github.com/alishahryar1/free-claude-code")
            okReqBuilder.addHeader("X-Title", "ArchCode Proxy")
        }

        try {
            upstreamClient.newCall(okReqBuilder.build()).execute().use { resp ->
                val latency = System.currentTimeMillis() - startTime
                ProxyRuntimeManager.recordLatency(latency)

                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val parsedMsg = runCatching {
                        JSONObject(errBody).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: errBody
                    val friendly = when {
                        provider.id == "pollinations" && resp.code == 402 ->
                            "Pollinations free zero-key tier limit reached (1 reply / 45s per IP). Wait a moment and resend, or add a free OpenRouter/Groq key for rapid bursts."
                        provider.id == "nvidia_nim" && resp.code == 404 ->
                            "NVIDIA NIM 404 for $targetModel — this model isn't enabled for your key or the endpoint moved. Tap Sync in Providers to load live models from integrate.api.nvidia.com/v1, or regenerate your key at build.nvidia.com with Public API Endpoints enabled."
                        provider.id == "google_aistudio" && (resp.code == 429 || resp.code == 413 || parsedMsg.contains("token", ignoreCase = true) || parsedMsg.contains("prompt", ignoreCase = true)) ->
                            "Google AI Studio free-tier limit ($targetModel): $parsedMsg — try gemini-3.5-flash-lite / gemini-3.1-flash-lite or wait ~60s."
                        else ->
                            "${provider.name} (${resp.code}): $parsedMsg"
                    }
                    ProxyRuntimeManager.appendLog(
                        "POST",
                        path,
                        "${provider.shortTag}/$targetModel HTTP ${resp.code}",
                        isError = true
                    )
                    writeJson(
                        output,
                        resp.code,
                        JSONObject().put(
                            "error",
                            JSONObject().put("type", "upstream_error").put("message", friendly)
                        ).toString()
                    )
                    return
                }

                ProxyRuntimeManager.appendLog(
                    "POST",
                    path,
                    "${provider.shortTag}/$targetModel · ${latency}ms"
                )

                if (stream) {
                    val source = resp.body?.source() ?: return
                    if (isAnthropicFormat) {
                        streamOpenAiToAnthropicSse(source, output, targetModel)
                    } else {
                        streamRawSse(source, output)
                    }
                } else {
                    val rawBody = resp.body?.string().orEmpty()
                    if (isAnthropicFormat) {
                        writeJson(output, 200, convertOpenAiResponseToAnthropic(rawBody, targetModel))
                    } else {
                        writeJson(output, 200, rawBody)
                    }
                }
            }
        } catch (e: Exception) {
            ProxyRuntimeManager.appendLog("POST", path, "Upstream failed: ${e.message}", isError = true)
            writeJson(
                output,
                502,
                JSONObject().put("error", JSONObject().put("type", "proxy_error").put("message", e.message ?: "Upstream failure")).toString()
            )
        }
    }

    private suspend fun handleFirebaseAiRoute(
        reqJson: JSONObject,
        isAnthropicFormat: Boolean,
        stream: Boolean,
        targetModel: String,
        zeroKeyFallback: ProviderConfigEntity?,
        output: OutputStream,
        path: String
    ) {
        val systemText = extractSystemPrompt(reqJson)
        val turns = extractChatTurns(reqJson)
        val incomingTools = extractToolSpecs(reqJson)
        val startTime = System.currentTimeMillis()

        if (stream) {
            val msgId = "msg_${UUID.randomUUID().toString().take(12)}"
            var headersSent = false
            fun ensureSseStarted() {
                if (headersSent) return
                headersSent = true
                val headers = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/event-stream; charset=utf-8\r\n" +
                    "Cache-Control: no-cache\r\n" +
                    "X-Content-Type-Options: nosniff\r\n" +
                    "Referrer-Policy: no-referrer\r\n" +
                    "Connection: close\r\n\r\n"
                output.write(headers.toByteArray(StandardCharsets.UTF_8))
                output.flush()
                if (isAnthropicFormat) {
                    output.write(
                        ("event: message_start\ndata: " + JSONObject().put("type", "message_start").put(
                            "message",
                            JSONObject()
                                .put("id", msgId)
                                .put("type", "message")
                                .put("role", "assistant")
                                .put("model", targetModel)
                                .put("content", JSONArray())
                                .put("usage", JSONObject().put("input_tokens", 0).put("output_tokens", 0))
                        ) + "\n\n").toByteArray(StandardCharsets.UTF_8)
                    )
                    output.write(
                        ("event: content_block_start\ndata: " + JSONObject()
                            .put("type", "content_block_start")
                            .put("index", 0)
                            .put("content_block", JSONObject().put("type", "text").put("text", "")) + "\n\n")
                            .toByteArray(StandardCharsets.UTF_8)
                    )
                    output.flush()
                }
            }
            fun sendAnthropicEvent(event: String, data: JSONObject) {
                ensureSseStarted()
                output.write("event: $event\ndata: $data\n\n".toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }

            var inTokens = 0
            var outTokens = 0
            var firstTokenRecorded = false
            var failOverToPollinations = false
            val streamCalls = mutableListOf<AgentToolCall>()

            sandboxGemini.streamChat(targetModel, systemText, turns, toolSpecs = incomingTools).collect { evt ->
                if (!firstTokenRecorded && (evt is StreamChunkEvent.TextDelta || evt is StreamChunkEvent.FunctionCalls)) {
                    firstTokenRecorded = true
                    ProxyRuntimeManager.recordLatency(System.currentTimeMillis() - startTime)
                }
                when (evt) {
                    is StreamChunkEvent.TextDelta -> {
                        ensureSseStarted()
                        if (isAnthropicFormat) {
                            sendAnthropicEvent(
                                "content_block_delta",
                                JSONObject()
                                    .put("type", "content_block_delta")
                                    .put("index", 0)
                                    .put("delta", JSONObject().put("type", "text_delta").put("text", evt.text))
                            )
                        } else {
                            val chunk = JSONObject().apply {
                                put("id", msgId)
                                put("object", "chat.completion.chunk")
                                put("model", targetModel)
                                put(
                                    "choices",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("index", 0)
                                            .put("delta", JSONObject().put("content", evt.text))
                                    )
                                )
                            }
                            output.write("data: $chunk\n\n".toByteArray(StandardCharsets.UTF_8))
                            output.flush()
                        }
                    }
                    is StreamChunkEvent.FunctionCalls -> {
                        streamCalls.addAll(evt.calls)
                        ensureSseStarted()
                        if (isAnthropicFormat) {
                            evt.calls.forEachIndexed { idx, fc ->
                                val blockIdx = idx + 1
                                sendAnthropicEvent(
                                    "content_block_start",
                                    JSONObject()
                                        .put("type", "content_block_start")
                                        .put("index", blockIdx)
                                        .put(
                                            "content_block",
                                            JSONObject()
                                                .put("type", "tool_use")
                                                .put("id", fc.callId.ifBlank { "toolu_${UUID.randomUUID().toString().take(8)}" })
                                                .put("name", fc.name)
                                                .put("input", JSONObject())
                                        )
                                )
                                sendAnthropicEvent(
                                    "content_block_delta",
                                    JSONObject()
                                        .put("type", "content_block_delta")
                                        .put("index", blockIdx)
                                        .put("delta", JSONObject().put("type", "input_json_delta").put("partial_json", fc.argsJson))
                                )
                                sendAnthropicEvent(
                                    "content_block_stop",
                                    JSONObject().put("type", "content_block_stop").put("index", blockIdx)
                                )
                            }
                        } else {
                            val tcArr = JSONArray().apply {
                                evt.calls.forEachIndexed { idx, fc ->
                                    put(
                                        JSONObject()
                                            .put("index", idx)
                                            .put("id", fc.callId.ifBlank { "call_$idx" })
                                            .put("type", "function")
                                            .put(
                                                "function",
                                                JSONObject()
                                                    .put("name", fc.name)
                                                    .put("arguments", fc.argsJson)
                                            )
                                    )
                                }
                            }
                            val chunk = JSONObject().apply {
                                put("id", msgId)
                                put("object", "chat.completion.chunk")
                                put("model", targetModel)
                                put(
                                    "choices",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("index", 0)
                                            .put("delta", JSONObject().put("tool_calls", tcArr))
                                    )
                                )
                            }
                            output.write("data: $chunk\n\n".toByteArray(StandardCharsets.UTF_8))
                            output.flush()
                        }
                    }
                    is StreamChunkEvent.ThinkingDelta -> Unit
                    is StreamChunkEvent.Completed -> {
                        inTokens = evt.inputTokens
                        outTokens = evt.outputTokens
                    }
                    is StreamChunkEvent.Error -> {
                        if (!headersSent && zeroKeyFallback != null) {
                            failOverToPollinations = true
                        } else {
                            ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel: ${evt.message}", isError = true)
                            ensureSseStarted()
                            if (isAnthropicFormat) {
                                sendAnthropicEvent(
                                    "error",
                                    JSONObject().put("type", "error")
                                        .put("error", JSONObject().put("type", "api_error").put("message", evt.message))
                                )
                            } else {
                                output.write(
                                    "data: ${JSONObject().put("error", JSONObject().put("message", evt.message))}\n\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                output.flush()
                            }
                        }
                    }
                }
            }

            if (failOverToPollinations && zeroKeyFallback != null) {
                ProxyRuntimeManager.appendLog("POST", path, "Gemini restricted -> auto failover to Pollinations Zero-Key")
                forwardToOpenAiProvider(reqJson, isAnthropicFormat, true, zeroKeyFallback, zeroKeyFallback.defaultModelId, output, path)
                return
            }

            ensureSseStarted()
            if (isAnthropicFormat) {
                sendAnthropicEvent("content_block_stop", JSONObject().put("type", "content_block_stop").put("index", 0))
                sendAnthropicEvent(
                    "message_delta",
                    JSONObject()
                        .put("type", "message_delta")
                        .put("delta", JSONObject().put("stop_reason", if (streamCalls.isNotEmpty()) "tool_use" else "end_turn"))
                        .put("usage", JSONObject().put("input_tokens", inTokens).put("output_tokens", outTokens))
                )
                sendAnthropicEvent("message_stop", JSONObject().put("type", "message_stop"))
            } else {
                output.write("data: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }
            ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel · ${System.currentTimeMillis() - startTime}ms")
        } else {
            val sb = StringBuilder()
            val nonStreamCalls = mutableListOf<AgentToolCall>()
            var inTokens = 0
            var outTokens = 0
            var errMsg: String? = null
            sandboxGemini.streamChat(targetModel, systemText, turns, toolSpecs = incomingTools).collect { evt ->
                when (evt) {
                    is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                    is StreamChunkEvent.FunctionCalls -> nonStreamCalls.addAll(evt.calls)
                    is StreamChunkEvent.Completed -> {
                        inTokens = evt.inputTokens
                        outTokens = evt.outputTokens
                    }
                    is StreamChunkEvent.Error -> errMsg = evt.message
                    is StreamChunkEvent.ThinkingDelta -> Unit
                }
            }
            if (errMsg != null && sb.isEmpty() && nonStreamCalls.isEmpty() && zeroKeyFallback != null) {
                ProxyRuntimeManager.appendLog("POST", path, "Gemini restricted -> auto failover to Pollinations Zero-Key")
                forwardToOpenAiProvider(reqJson, isAnthropicFormat, false, zeroKeyFallback, zeroKeyFallback.defaultModelId, output, path)
                return
            }
            ProxyRuntimeManager.recordLatency(System.currentTimeMillis() - startTime)
            if (errMsg != null && sb.isEmpty() && nonStreamCalls.isEmpty()) {
                ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel: $errMsg", isError = true)
                writeJson(
                    output,
                    502,
                    JSONObject().put("error", JSONObject().put("type", "api_error").put("message", errMsg)).toString()
                )
            } else {
                ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel · ${System.currentTimeMillis() - startTime}ms")
                if (isAnthropicFormat) {
                    val contentArr = JSONArray().apply {
                        if (sb.isNotEmpty()) {
                            put(JSONObject().put("type", "text").put("text", sb.toString()))
                        }
                        nonStreamCalls.forEach { fc ->
                            put(
                                JSONObject()
                                    .put("type", "tool_use")
                                    .put("id", fc.callId.ifBlank { "toolu_${UUID.randomUUID().toString().take(8)}" })
                                    .put("name", fc.name)
                                    .put("input", runCatching { JSONObject(fc.argsJson) }.getOrDefault(JSONObject()))
                            )
                        }
                        if (length() == 0) {
                            put(JSONObject().put("type", "text").put("text", ""))
                        }
                    }
                    val resp = JSONObject().apply {
                        put("id", "msg_${UUID.randomUUID().toString().take(12)}")
                        put("type", "message")
                        put("role", "assistant")
                        put("model", targetModel)
                        put("content", contentArr)
                        put("stop_reason", if (nonStreamCalls.isNotEmpty()) "tool_use" else "end_turn")
                        put("usage", JSONObject().put("input_tokens", inTokens).put("output_tokens", outTokens))
                    }
                    writeJson(output, 200, resp.toString())
                } else {
                    val msgJson = JSONObject()
                        .put("role", "assistant")
                        .put("content", sb.toString())
                    if (nonStreamCalls.isNotEmpty()) {
                        val tcArr = JSONArray().apply {
                            nonStreamCalls.forEachIndexed { idx, fc ->
                                put(
                                    JSONObject()
                                        .put("id", fc.callId.ifBlank { "call_$idx" })
                                        .put("type", "function")
                                        .put(
                                            "function",
                                            JSONObject()
                                                .put("name", fc.name)
                                                .put("arguments", fc.argsJson)
                                        )
                                )
                            }
                        }
                        msgJson.put("tool_calls", tcArr)
                    }
                    val resp = JSONObject().apply {
                        put("id", "chatcmpl_${UUID.randomUUID().toString().take(12)}")
                        put("object", "chat.completion")
                        put("model", targetModel)
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject()
                                    .put("index", 0)
                                    .put("message", msgJson)
                                    .put("finish_reason", if (nonStreamCalls.isNotEmpty()) "tool_calls" else "stop")
                            )
                        )
                    }
                    writeJson(output, 200, resp.toString())
                }
            }
        }
    }

    private fun extractToolSpecs(reqJson: JSONObject): List<RegisteredToolSpec> {
        val arr = reqJson.optJSONArray("tools") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val fn = obj.optJSONObject("function")
                val name = fn?.optString("name").orEmpty().ifBlank { obj.optString("name") }.trim()
                if (name.isBlank()) continue
                val desc = fn?.optString("description").orEmpty().ifBlank { obj.optString("description") }
                val schema = fn?.optJSONObject("parameters") ?: obj.optJSONObject("input_schema") ?: obj.optJSONObject("parameters")
                val props = schema?.optJSONObject("properties")
                val reqSet = buildSet {
                    val reqArr = schema?.optJSONArray("required")
                    if (reqArr != null) {
                        for (r in 0 until reqArr.length()) {
                            add(reqArr.optString(r))
                        }
                    }
                }
                val params = buildList {
                    if (props != null) {
                        val keys = props.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val pObj = props.optJSONObject(k)
                            add(
                                ToolParamSpec(
                                    name = k,
                                    type = pObj?.optString("type", "string").orEmpty().ifBlank { "string" },
                                    description = pObj?.optString("description", k).orEmpty(),
                                    required = k in reqSet
                                )
                            )
                        }
                    }
                }
                add(
                    RegisteredToolSpec(
                        canonicalName = name,
                        wireName = name,
                        category = "Proxy",
                        description = desc.ifBlank { name },
                        params = params
                    )
                )
            }
        }
    }

    private fun extractSystemPrompt(reqJson: JSONObject): String {
        val systemField = reqJson.opt("system")
        val direct = when (systemField) {
            is String -> systemField
            is JSONArray -> buildString {
                for (i in 0 until systemField.length()) {
                    val item = systemField.optJSONObject(i)
                    if (item != null && item.has("text")) append(item.optString("text")).append("\n")
                }
            }.trim()
            else -> ""
        }
        if (direct.isNotBlank()) return direct
        val msgs = reqJson.optJSONArray("messages") ?: return ""
        return buildString {
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                if (m.optString("role") == "system") {
                    append(m.optString("content")).append("\n")
                }
            }
        }.trim()
    }

    private fun extractChatTurns(reqJson: JSONObject): List<SimpleChatTurn> {
        val msgs = reqJson.optJSONArray("messages") ?: return emptyList()
        return buildList {
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                val role = m.optString("role", "user")
                val contentAny = m.opt("content")
                val textContent = when (contentAny) {
                    is String -> contentAny
                    is JSONArray -> buildString {
                        for (j in 0 until contentAny.length()) {
                            val block = contentAny.optJSONObject(j)
                            if (block != null && block.optString("type") == "text") {
                                append(block.optString("text"))
                            }
                        }
                    }
                    else -> contentAny?.toString().orEmpty()
                }
                when (role) {
                    "user" -> add(SimpleChatTurn("user", textContent))
                    "assistant" -> {
                        val toolCalls = m.optJSONArray("tool_calls")
                        val formatted = if (toolCalls != null && toolCalls.length() > 0 && textContent.isBlank()) {
                            buildString {
                                for (tcIdx in 0 until toolCalls.length()) {
                                    val fn = toolCalls.optJSONObject(tcIdx)?.optJSONObject("function")
                                    append("Calling tool ${fn?.optString("name")} with ${fn?.optString("arguments")}\n")
                                }
                            }.trim()
                        } else {
                            textContent
                        }
                        if (formatted.isNotBlank()) add(SimpleChatTurn("assistant", formatted))
                    }
                    "tool" -> {
                        val toolCallId = m.optString("tool_call_id", "tool")
                        add(SimpleChatTurn("user", "[Tool Result ($toolCallId)]:\n$textContent"))
                    }
                }
            }
        }
    }

    private fun resolveProviderAndModel(
        requestedModel: String,
        providers: List<ProviderConfigEntity>
    ): Pair<ProviderConfigEntity?, String> {
        if ("/" in requestedModel) {
            val prefix = requestedModel.substringBefore("/")
            val rest = requestedModel.substringAfter("/")
            val direct = providers.firstOrNull { it.id.equals(prefix, ignoreCase = true) }
            if (direct != null) return direct to rest
        }

        val firebaseReady = isFirebaseReady()
        val readyPool = providers.filter {
            (it.apiFormat == "FIREBASE_AI" && firebaseReady) ||
                it.id == "pollinations" ||
                (it.apiKey.isNotBlank() && it.apiKey != "zero-key" && it.id != "ollama")
        }
        val pool = readyPool.ifEmpty { providers }

        val exactModelOwner = pool.firstOrNull { p ->
            p.availableModelsCsv.split(",").any { it.trim().equals(requestedModel, ignoreCase = true) }
        }
        if (exactModelOwner != null) return exactModelOwner to requestedModel

        // Auto-route Claude Code tier names across ready providers:
        // 1) User-keyed external providers -> 2) Built-in Gemini Zero-Key -> 3) Pollinations Zero-Key
        val externalReady = readyPool.filter {
            it.apiFormat != "FIREBASE_AI" && it.id != "pollinations" && it.id != "ollama"
        }
        val tier = when {
            requestedModel.contains("opus", ignoreCase = true) -> "opus"
            requestedModel.contains("haiku", ignoreCase = true) -> "haiku"
            else -> "sonnet"
        }
        val chosen = externalReady.firstOrNull { it.mappedTier.equals(tier, ignoreCase = true) }
            ?: externalReady.firstOrNull()
            ?: readyPool.firstOrNull { it.apiFormat == "FIREBASE_AI" }
            ?: readyPool.firstOrNull { it.id == "pollinations" }
            ?: pool.firstOrNull()
        return chosen to (chosen?.defaultModelId ?: requestedModel)
    }

    private fun convertAnthropicToOpenAi(anthropic: JSONObject, targetModel: String): JSONObject {
        val openAiMessages = JSONArray()
        val systemText = extractSystemPrompt(anthropic)
        if (systemText.isNotBlank()) {
            openAiMessages.put(JSONObject().put("role", "system").put("content", systemText))
        }
        extractChatTurns(anthropic).forEach { turn ->
            openAiMessages.put(JSONObject().put("role", turn.role).put("content", turn.content))
        }
        return JSONObject().apply {
            put("model", targetModel)
            put("messages", openAiMessages)
            put("stream", anthropic.optBoolean("stream", false))
            if (anthropic.has("max_tokens")) put("max_tokens", anthropic.optInt("max_tokens", 4096))
            if (anthropic.has("temperature")) put("temperature", anthropic.optDouble("temperature", 0.7))
        }
    }

    private fun convertOpenAiResponseToAnthropic(rawOpenAi: String, model: String): String {
        val obj = runCatching { JSONObject(rawOpenAi) }.getOrNull()
        val contentText = obj?.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            ?: rawOpenAi
        val usage = obj?.optJSONObject("usage")
        return JSONObject().apply {
            put("id", "msg_${UUID.randomUUID().toString().take(12)}")
            put("type", "message")
            put("role", "assistant")
            put("model", model)
            put(
                "content",
                JSONArray().put(
                    JSONObject().put("type", "text").put("text", contentText)
                )
            )
            put("stop_reason", "end_turn")
            put(
                "usage",
                JSONObject()
                    .put("input_tokens", usage?.optInt("prompt_tokens", 0) ?: 0)
                    .put("output_tokens", usage?.optInt("completion_tokens", 0) ?: 0)
            )
        }.toString()
    }

    private fun streamOpenAiToAnthropicSse(
        source: okio.BufferedSource,
        output: OutputStream,
        model: String
    ) {
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.flush()

        fun sendEvent(event: String, data: JSONObject) {
            val frame = "event: $event\ndata: $data\n\n"
            output.write(frame.toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }

        val msgId = "msg_${UUID.randomUUID().toString().take(12)}"
        sendEvent(
            "message_start",
            JSONObject().put("type", "message_start").put(
                "message",
                JSONObject()
                    .put("id", msgId)
                    .put("type", "message")
                    .put("role", "assistant")
                    .put("model", model)
                    .put("content", JSONArray())
                    .put("usage", JSONObject().put("input_tokens", 0).put("output_tokens", 0))
            )
        )
        sendEvent(
            "content_block_start",
            JSONObject()
                .put("type", "content_block_start")
                .put("index", 0)
                .put("content_block", JSONObject().put("type", "text").put("text", ""))
        )

        var outputTokens = 0
        var inputTokens = 0

        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty() || payload == "[DONE]") continue
            val chunk = runCatching { JSONObject(payload) }.getOrNull() ?: continue
            val usage = chunk.optJSONObject("usage")
            if (usage != null) {
                inputTokens = usage.optInt("prompt_tokens", inputTokens)
                outputTokens = usage.optInt("completion_tokens", outputTokens)
            }
            val delta = chunk.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
            val reasoning = delta.optString("reasoning_content", "")
            val text = delta.optString("content", "")
            if (reasoning.isNotEmpty()) {
                sendEvent(
                    "content_block_delta",
                    JSONObject()
                        .put("type", "content_block_delta")
                        .put("index", 0)
                        .put("delta", JSONObject().put("type", "thinking_delta").put("thinking", reasoning))
                )
            }
            if (text.isNotEmpty()) {
                outputTokens += (text.length / 4).coerceAtLeast(1)
                sendEvent(
                    "content_block_delta",
                    JSONObject()
                        .put("type", "content_block_delta")
                        .put("index", 0)
                        .put("delta", JSONObject().put("type", "text_delta").put("text", text))
                )
            }
        }

        sendEvent("content_block_stop", JSONObject().put("type", "content_block_stop").put("index", 0))
        sendEvent(
            "message_delta",
            JSONObject()
                .put("type", "message_delta")
                .put("delta", JSONObject().put("stop_reason", "end_turn"))
                .put("usage", JSONObject().put("input_tokens", inputTokens).put("output_tokens", outputTokens))
        )
        sendEvent("message_stop", JSONObject().put("type", "message_stop"))
    }

    private fun streamRawSse(source: okio.BufferedSource, output: OutputStream) {
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.flush()
        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            output.write("$line\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }
    }

    private fun writeJson(output: OutputStream, status: Int, json: String, allowedOrigin: String? = null) {
        writeResponse(output, status, "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8), allowedOrigin)
    }

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        allowedOrigin: String? = null
    ) {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val corsHeader = if (!allowedOrigin.isNullOrBlank()) {
            "Access-Control-Allow-Origin: $allowedOrigin\r\nVary: Origin\r\n"
        } else {
            ""
        }
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "X-Frame-Options: DENY\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            corsHeader +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, Authorization, x-api-key, anthropic-version\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun readHttpRequest(input: InputStream): ParsedHttpRequest? {
        val headerBuf = ByteArrayOutputStream()
        var cur: Int
        var lineCount = 0
        var emptyLineSeen = false

        val headerLines = mutableListOf<String>()
        while (true) {
            cur = input.read()
            if (cur == -1) break
            if (cur == '\n'.code) {
                val rawLine = headerBuf.toString("UTF-8").trimEnd('\r')
                headerBuf.reset()
                if (rawLine.isEmpty()) {
                    if (lineCount > 0) {
                        emptyLineSeen = true
                        break
                    }
                } else {
                    if (lineCount >= MAX_HEADER_COUNT) return null
                    headerLines.add(rawLine)
                    lineCount++
                }
            } else {
                if (headerBuf.size() >= MAX_HEADER_LINE_BYTES) return null
                headerBuf.write(cur)
            }
        }
        if (!emptyLineSeen || headerLines.isEmpty()) return null

        val requestLine = headerLines.first().split(" ")
        if (requestLine.size < 2) return null
        val method = requestLine[0].uppercase()
        val path = requestLine[1].substringBefore("?")
        val headers = mutableMapOf<String, String>()
        headerLines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        val rawContentLen = headers["content-length"]?.trim()
        val contentLengthLong = if (rawContentLen.isNullOrEmpty()) 0L else (rawContentLen.toLongOrNull() ?: return null)
        if (contentLengthLong < 0L || contentLengthLong > MAX_REQUEST_BODY_BYTES.toLong()) return null
        val contentLength = contentLengthLong.toInt()
        val bodyBytes = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        return ParsedHttpRequest(
            method = method,
            path = path,
            headers = headers,
            body = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8)
        )
    }

    companion object {
        private const val MAX_HEADER_COUNT = 128
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val MAX_REQUEST_BODY_BYTES = 10 * 1024 * 1024

        internal fun escapeHtml(raw: String): String = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

        internal fun allowedCorsOriginFor(origin: String?, port: Int): String? {
            if (origin.isNullOrBlank()) return null
            val trimmed = origin.trim().trimEnd('/')
            val allowed = setOf("http://127.0.0.1:$port", "http://localhost:$port")
            return trimmed.takeIf { it in allowed }
        }
    }
}
