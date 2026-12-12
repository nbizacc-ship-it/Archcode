package com.example.proxy

import android.content.Context
import com.example.agent.AgentConfig
import com.example.agent.AgentRepository
import com.example.agent.AgentSkill
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolExecutor
import com.example.agent.McpClientManager
import com.example.agent.McpServerConfig
import com.example.data.local.AppDatabase
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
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
import java.io.InputStream
import java.io.OutputStream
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
    private val toolExecutor = AgentToolExecutor(context.applicationContext, port)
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
            bind(InetSocketAddress(port), 50)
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

            if (request.method == "OPTIONS") {
                writeResponse(output, 204, "text/plain", ByteArray(0))
                return
            }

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
                    writeJson(output, 200, agentStateJson(cfg).toString())
                }

                request.method == "POST" && request.path == "/api/agent" -> {
                    handleAgentApiPost(request.body, output)
                }

                request.method == "GET" && request.path == "/health" -> {
                    val providers = db.providerConfigDao().getAllOnce()
                    val startedAt = ProxyRuntimeManager.state.value.startedAtMs ?: System.currentTimeMillis()
                    val agentCfg = agentRepo.getConfigOnce()
                    val json = JSONObject().apply {
                        put("status", "ok")
                        put("repo", "alishahryar1/free-claude-code")
                        put("port", port)
                        put("providers_loaded", providers.size)
                        put("agent_mode", agentCfg.agentModeEnabled)
                        put("workspace_files", toolExecutor.listWorkspaceFiles().size)
                        put("uptime_sec", (System.currentTimeMillis() - startedAt) / 1000)
                    }
                    writeJson(output, 200, json.toString())
                }

                request.method == "GET" && request.path == "/v1/models" -> {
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
                    val body = JSONObject(request.body)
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
                        writeJson(output, 200, JSONObject().put("ok", true).toString())
                    } else {
                        writeJson(output, 404, JSONObject().put("error", "Provider not found").toString())
                    }
                }

                request.method == "POST" && (request.path == "/v1/messages" || request.path == "/v1/chat/completions") -> {
                    handleMessagesProxy(request, output)
                }

                else -> {
                    writeJson(output, 404, JSONObject().put("error", "Not found: ${request.path}").toString())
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
        val useAgentLoop = agentConfig.agentModeEnabled && !reqJson.optBoolean("disable_agent", false)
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
        val augmentedSystem = toolExecutor.buildAgentSystemPrompt(baseSystem, agentConfig)
        val conversation = extractChatTurns(reqJson).toMutableList()
        val maxSteps = agentConfig.maxToolSteps.coerceIn(1, 8)
        val msgId = "msg_${UUID.randomUUID().toString().take(12)}"
        val startTime = System.currentTimeMillis()
        var sseStarted = false

        fun ensureSseStarted() {
            if (!stream || sseStarted) return
            sseStarted = true
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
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

        fun finishSse(inTokens: Int, outTokens: Int) {
            if (!stream) return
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

        val fullTrace = StringBuilder()
        val executedSummaries = mutableListOf<String>()
        var totalIn = 0
        var totalOut = 0

        for (step in 0 until maxSteps) {
            val turnResult = invokeSingleModelTurn(
                provider = provider,
                targetModel = targetModel,
                zeroKeyFallback = zeroKeyFallback,
                systemPrompt = augmentedSystem,
                turns = conversation,
                reqJson = reqJson
            )

            if (turnResult.text == null) {
                val errMsg = turnResult.errorMessage ?: "Agent request failed"
                if (step > 0 && executedSummaries.isNotEmpty()) {
                    val fallbackFinal = buildString {
                        appendLine("Completed actions:")
                        executedSummaries.forEach { appendLine("• $it") }
                        val indexFile = toolExecutor.listWorkspaceFiles().firstOrNull { it.path.equals("index.html", ignoreCase = true) }
                        if (indexFile != null) {
                            appendLine("\nOpen live website: ${indexFile.previewUrl}")
                        }
                    }.trim()
                    if (stream) {
                        emitDelta(fallbackFinal)
                        finishSse(totalIn, totalOut)
                    } else {
                        val combined = if (fullTrace.isNotEmpty()) "${fullTrace}$fallbackFinal" else fallbackFinal
                        writeNonStreamingAgentResponse(output, isAnthropicFormat, targetModel, combined, totalIn, totalOut)
                    }
                    ProxyRuntimeManager.recordLatency(System.currentTimeMillis() - startTime)
                    ProxyRuntimeManager.appendLog("POST", path, "Agent completed ${executedSummaries.size} tool(s)")
                    return
                }

                ProxyRuntimeManager.appendLog("POST", path, "Agent error: $errMsg", isError = true)
                if (stream && sseStarted) {
                    if (isAnthropicFormat) {
                        val errEvt = JSONObject().put("type", "error")
                            .put("error", JSONObject().put("type", "api_error").put("message", errMsg))
                        output.write("event: error\ndata: $errEvt\n\n".toByteArray(StandardCharsets.UTF_8))
                    } else {
                        output.write("data: ${JSONObject().put("error", JSONObject().put("message", errMsg))}\n\n".toByteArray(StandardCharsets.UTF_8))
                    }
                    output.flush()
                } else {
                    writeJson(
                        output,
                        turnResult.httpStatus.coerceIn(400, 599),
                        JSONObject().put("error", JSONObject().put("type", "upstream_error").put("message", errMsg)).toString()
                    )
                }
                return
            }

            totalIn += turnResult.inputTokens
            totalOut += turnResult.outputTokens
            val rawReply = turnResult.text
            val calls = AgentToolExecutor.parseToolCalls(rawReply)

            if (calls.isEmpty() || step == maxSteps - 1) {
                val cleaned = AgentToolExecutor.stripToolCalls(rawReply).ifBlank {
                    if (executedSummaries.isNotEmpty()) executedSummaries.joinToString("\n") else rawReply
                }
                if (stream) {
                    emitDelta(cleaned)
                    finishSse(totalIn, totalOut)
                } else {
                    val combined = if (fullTrace.isNotEmpty()) "${fullTrace}$cleaned" else cleaned
                    writeNonStreamingAgentResponse(output, isAnthropicFormat, targetModel, combined, totalIn, totalOut)
                }
                ProxyRuntimeManager.recordLatency(System.currentTimeMillis() - startTime)
                ProxyRuntimeManager.appendLog("POST", path, "Agent (${turnResult.providerLabel}) · ${System.currentTimeMillis() - startTime}ms")
                return
            }

            val preText = AgentToolExecutor.stripToolCalls(rawReply)
            if (preText.isNotBlank()) {
                val chunk = "$preText\n\n"
                fullTrace.append(chunk)
                emitDelta(chunk)
            }

            val resultsBlock = StringBuilder()
            for (call in calls) {
                val startNotice = "⚙ Running ${call.name}...\n"
                fullTrace.append(startNotice)
                emitDelta(startNotice)

                val toolOutput = toolExecutor.executeToolCall(call, agentConfig)
                val shortSummary = toolOutput.lines().firstOrNull { it.isNotBlank() }?.take(180) ?: "Done"
                executedSummaries.add("${call.name}: $shortSummary")

                val doneNotice = "✓ $shortSummary\n\n"
                fullTrace.append(doneNotice)
                emitDelta(doneNotice)

                resultsBlock.appendLine("<tool_result name=\"${call.name}\">")
                resultsBlock.appendLine(toolOutput)
                resultsBlock.appendLine("</tool_result>")
            }

            conversation.add(SimpleChatTurn("assistant", rawReply))
            conversation.add(
                SimpleChatTurn(
                    "user",
                    "${resultsBlock.toString().trim()}\n\nNow write a helpful, concise final response for the user using only these verified results (and include any clickable http://127.0.0.1:$port/preview/... URLs if files were saved)."
                )
            )
        }
    }

    private suspend fun invokeSingleModelTurn(
        provider: ProviderConfigEntity,
        targetModel: String,
        zeroKeyFallback: ProviderConfigEntity?,
        systemPrompt: String,
        turns: List<SimpleChatTurn>,
        reqJson: JSONObject
    ): AgentModelTurnResult {
        if (provider.apiFormat == "FIREBASE_AI") {
            if (isFirebaseReady()) {
                val sb = StringBuilder()
                var inTok = 0
                var outTok = 0
                var err: String? = null
                sandboxGemini.streamChat(targetModel, systemPrompt, turns).collect { evt ->
                    when (evt) {
                        is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                        is StreamChunkEvent.Completed -> {
                            inTok = evt.inputTokens
                            outTok = evt.outputTokens
                        }
                        is StreamChunkEvent.Error -> err = evt.message
                        is StreamChunkEvent.ThinkingDelta -> Unit
                    }
                }
                if (sb.isNotEmpty() || err == null) {
                    return AgentModelTurnResult(
                        text = sb.toString(),
                        httpStatus = 200,
                        inputTokens = inTok,
                        outputTokens = outTok,
                        providerLabel = "Gemini/$targetModel"
                    )
                }
                if (zeroKeyFallback == null) {
                    return AgentModelTurnResult(httpStatus = 502, errorMessage = err ?: "Gemini failed")
                }
            }
            if (zeroKeyFallback != null) {
                return callOpenAiNonStreaming(zeroKeyFallback, zeroKeyFallback.defaultModelId, systemPrompt, turns, reqJson)
            }
            return AgentModelTurnResult(httpStatus = 502, errorMessage = "Firebase AI unavailable and no fallback enabled.")
        }
        return callOpenAiNonStreaming(provider, targetModel, systemPrompt, turns, reqJson)
    }

    private fun callOpenAiNonStreaming(
        provider: ProviderConfigEntity,
        targetModel: String,
        systemPrompt: String,
        turns: List<SimpleChatTurn>,
        reqJson: JSONObject
    ): AgentModelTurnResult {
        val openAiMessages = JSONArray()
        if (systemPrompt.isNotBlank()) {
            openAiMessages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        turns.forEach { t ->
            openAiMessages.put(JSONObject().put("role", t.role).put("content", t.content))
        }
        val payload = JSONObject().apply {
            put("model", targetModel)
            put("messages", openAiMessages)
            put("stream", false)
            put("max_tokens", reqJson.optInt("max_tokens", 4096))
            if (reqJson.has("temperature")) put("temperature", reqJson.optDouble("temperature", 0.5))
        }
        val targetUrl = if (provider.apiFormat == "OPENAI_DIRECT") {
            provider.baseUrl.trimEnd('/')
        } else {
            "${provider.baseUrl.trimEnd('/')}/chat/completions"
        }
        val builder = Request.Builder()
            .url(targetUrl)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
            builder.addHeader("Authorization", "Bearer ${provider.apiKey}")
        }
        if (provider.id == "openrouter") {
            builder.addHeader("HTTP-Referer", "https://github.com/alishahryar1/free-claude-code")
            builder.addHeader("X-Title", "ArchCode Proxy")
        }

        return try {
            upstreamClient.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val parsedMsg = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                    val friendly = if (provider.id == "pollinations" && resp.code == 402) {
                        "Pollinations free zero-key tier limit reached (1 reply / 45s per IP). Wait a moment and resend, or add a free OpenRouter/Groq key for rapid multi-step agent turns."
                    } else {
                        "${provider.name} (${resp.code}): $parsedMsg"
                    }
                    return AgentModelTurnResult(httpStatus = resp.code, errorMessage = friendly)
                }
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                val text = obj?.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?: raw
                val usage = obj?.optJSONObject("usage")
                AgentModelTurnResult(
                    text = text,
                    httpStatus = 200,
                    inputTokens = usage?.optInt("prompt_tokens", 0) ?: 0,
                    outputTokens = usage?.optInt("completion_tokens", 0) ?: 0,
                    providerLabel = "${provider.shortTag}/$targetModel"
                )
            }
        } catch (e: Exception) {
            AgentModelTurnResult(httpStatus = 502, errorMessage = e.message ?: "Upstream network error")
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

    private fun serveWorkspacePreview(rawPath: String, output: OutputStream) {
        val rawRel = rawPath.removePrefix("/preview").trimStart('/')
        val decodedRel = runCatching { URLDecoder.decode(rawRel, "UTF-8") }.getOrDefault(rawRel)

        if (decodedRel.isBlank()) {
            val indexFile = toolExecutor.resolveSafeWorkspaceFile("index.html")
            if (indexFile != null && indexFile.exists() && indexFile.isFile) {
                val bytes = runCatching { indexFile.readBytes() }.getOrDefault(ByteArray(0))
                ProxyRuntimeManager.appendLog("GET", rawPath, "Served localhost /preview/index.html")
                writeResponse(output, 200, "text/html; charset=utf-8", bytes)
                return
            }
            val files = toolExecutor.listWorkspaceFiles()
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
                    append("<p>No files saved in workspace yet. Ask the Agent in chat to build a website or save a document!</p>")
                } else {
                    files.forEach { f ->
                        append("<div class='row'><a href='/preview/${f.path}'>${f.path}</a><span>${f.sizeBytes} B</span></div>")
                    }
                }
                append("</div></body></html>")
            }
            writeResponse(output, 200, "text/html; charset=utf-8", listHtml.toByteArray(StandardCharsets.UTF_8))
            return
        }

        val target = toolExecutor.resolveSafeWorkspaceFile(decodedRel)
        if (target == null || !target.exists() || !target.isFile) {
            val notFoundHtml = "<!DOCTYPE html><html><body style='background:#11111b;color:#cdd6f4;font-family:monospace;padding:24px;'><h3>404 · File not found in workspace</h3><p>$decodedRel</p><p><a href='/preview/' style='color:#89b4fa;'>Browse workspace</a> · <a href='/' style='color:#fab387;'>Back to Chat</a></p></body></html>"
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
        toolExecutor.listWorkspaceFiles().forEach { f ->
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
        return JSONObject().apply {
            put("agentModeEnabled", cfg.agentModeEnabled)
            put("allowPhoneTools", cfg.allowPhoneTools)
            put("allowWebTools", cfg.allowWebTools)
            put("maxToolSteps", cfg.maxToolSteps)
            put("systemInstructions", cfg.systemInstructions)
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
            "reset_defaults" -> {
                agentRepo.updateConfig { AgentConfig() }
            }
            else -> {
                agentRepo.updateConfig { cur ->
                    cur.copy(
                        agentModeEnabled = if (body.has("agentModeEnabled")) body.optBoolean("agentModeEnabled") else cur.agentModeEnabled,
                        allowPhoneTools = if (body.has("allowPhoneTools")) body.optBoolean("allowPhoneTools") else cur.allowPhoneTools,
                        allowWebTools = if (body.has("allowWebTools")) body.optBoolean("allowWebTools") else cur.allowWebTools,
                        maxToolSteps = if (body.has("maxToolSteps")) body.optInt("maxToolSteps").coerceIn(1, 8) else cur.maxToolSteps,
                        systemInstructions = if (body.has("systemInstructions")) body.optString("systemInstructions") else cur.systemInstructions
                    )
                }
            }
        }
        val latest = agentRepo.getConfigOnce()
        val resp = agentStateJson(latest).apply {
            put("ok", true)
            if (mcpResultMsg.isNotBlank()) put("message", mcpResultMsg)
        }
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
                    val friendly = if (provider.id == "pollinations" && resp.code == 402) {
                        "Pollinations free zero-key tier limit reached (1 reply / 45s per IP). Wait a moment and resend, or add a free OpenRouter/Groq key for rapid bursts."
                    } else {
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
                    "Access-Control-Allow-Origin: *\r\n" +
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

            sandboxGemini.streamChat(targetModel, systemText, turns).collect { evt ->
                if (!firstTokenRecorded && evt is StreamChunkEvent.TextDelta) {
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
                        .put("delta", JSONObject().put("stop_reason", "end_turn"))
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
            var inTokens = 0
            var outTokens = 0
            var errMsg: String? = null
            sandboxGemini.streamChat(targetModel, systemText, turns).collect { evt ->
                when (evt) {
                    is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                    is StreamChunkEvent.Completed -> {
                        inTokens = evt.inputTokens
                        outTokens = evt.outputTokens
                    }
                    is StreamChunkEvent.Error -> errMsg = evt.message
                    is StreamChunkEvent.ThinkingDelta -> Unit
                }
            }
            if (errMsg != null && sb.isEmpty() && zeroKeyFallback != null) {
                ProxyRuntimeManager.appendLog("POST", path, "Gemini restricted -> auto failover to Pollinations Zero-Key")
                forwardToOpenAiProvider(reqJson, isAnthropicFormat, false, zeroKeyFallback, zeroKeyFallback.defaultModelId, output, path)
                return
            }
            ProxyRuntimeManager.recordLatency(System.currentTimeMillis() - startTime)
            if (errMsg != null && sb.isEmpty()) {
                ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel: $errMsg", isError = true)
                writeJson(
                    output,
                    502,
                    JSONObject().put("error", JSONObject().put("type", "api_error").put("message", errMsg)).toString()
                )
            } else {
                ProxyRuntimeManager.appendLog("POST", path, "AI/$targetModel · ${System.currentTimeMillis() - startTime}ms")
                if (isAnthropicFormat) {
                    val resp = JSONObject().apply {
                        put("id", "msg_${UUID.randomUUID().toString().take(12)}")
                        put("type", "message")
                        put("role", "assistant")
                        put("model", targetModel)
                        put("content", JSONArray().put(JSONObject().put("type", "text").put("text", sb.toString())))
                        put("stop_reason", "end_turn")
                        put("usage", JSONObject().put("input_tokens", inTokens).put("output_tokens", outTokens))
                    }
                    writeJson(output, 200, resp.toString())
                } else {
                    val resp = JSONObject().apply {
                        put("id", "chatcmpl_${UUID.randomUUID().toString().take(12)}")
                        put("object", "chat.completion")
                        put("model", targetModel)
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject()
                                    .put("index", 0)
                                    .put("message", JSONObject().put("role", "assistant").put("content", sb.toString()))
                                    .put("finish_reason", "stop")
                            )
                        )
                    }
                    writeJson(output, 200, resp.toString())
                }
            }
        }
    }

    private fun extractSystemPrompt(reqJson: JSONObject): String {
        val systemField = reqJson.opt("system")
        return when (systemField) {
            is String -> systemField
            is JSONArray -> buildString {
                for (i in 0 until systemField.length()) {
                    val item = systemField.optJSONObject(i)
                    if (item != null && item.has("text")) append(item.optString("text")).append("\n")
                }
            }.trim()
            else -> ""
        }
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
                if (role == "user" || role == "assistant") {
                    add(SimpleChatTurn(role, textContent))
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
            "Access-Control-Allow-Origin: *\r\n" +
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
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.flush()
        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            output.write("$line\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }
    }

    private fun writeJson(output: OutputStream, status: Int, json: String) {
        writeResponse(output, status, "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeResponse(output: OutputStream, status: Int, contentType: String, body: ByteArray) {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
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
                    headerLines.add(rawLine)
                    lineCount++
                }
            } else {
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
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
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
}
