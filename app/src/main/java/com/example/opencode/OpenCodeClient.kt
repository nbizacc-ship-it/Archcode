package com.example.opencode

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

sealed class OpenCodeClientException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class RuntimeNotReachable(val url: String, cause: Throwable? = null) :
        OpenCodeClientException(
            "OpenCode runtime not reachable at $url (start 'opencode serve --hostname 127.0.0.1 --port 4096' in Termux)",
            cause
        )

    class Unauthorized(message: String = "OpenCode rejected credentials (401/403). Check OPENCODE_SERVER_PASSWORD.") :
        OpenCodeClientException(message)

    class PermissionExpired(val requestId: String, detail: String = "Permission request expired or not found") :
        OpenCodeClientException("Permission $requestId expired: $detail")

    class HttpFailure(val code: Int, val detail: String) :
        OpenCodeClientException("OpenCode HTTP $code: $detail")

    class ProtocolError(message: String, cause: Throwable? = null) :
        OpenCodeClientException(message, cause)
}

class OpenCodeClient(
    private val baseUrlProvider: () -> String,
    private val usernameProvider: () -> String = { OpenCodePinnedRelease.DEFAULT_SERVER_USERNAME },
    private val passwordProvider: () -> String = { "" },
    private val httpClient: OkHttpClient = defaultClient()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        isLenient = true
    }

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val createSessionAdapter = moshi.adapter(OpenCodeCreateSessionRequest::class.java)
    private val promptRequestAdapter = moshi.adapter(OpenCodePromptRequest::class.java)
    private val permissionReplyAdapter = moshi.adapter(OpenCodePermissionReplyRequest::class.java)
    private val sessionAdapter = moshi.adapter(OpenCodeSession::class.java)
    private val sessionListAdapter = moshi.adapter<List<OpenCodeSession>>(
        Types.newParameterizedType(List::class.java, OpenCodeSession::class.java)
    )

    @Volatile
    private var discoveredFlavor: OpenCodeApiFlavor = OpenCodeApiFlavor.V2_API_PREFIX

    @Volatile
    private var lastResponseWasWrapped: Boolean = false

    fun currentFlavor(): OpenCodeApiFlavor = discoveredFlavor

    private fun normalizedBaseUrl(): String {
        val raw = baseUrlProvider().trim().ifBlank { OpenCodePinnedRelease.DEFAULT_LOCAL_BASE_URL }
        return raw.trimEnd('/')
    }

    private fun Request.Builder.applyAuthHeaders(directory: String? = null): Request.Builder {
        val password = passwordProvider()
        if (password.isNotEmpty()) {
            val user = usernameProvider().ifBlank { OpenCodePinnedRelease.DEFAULT_SERVER_USERNAME }
            header("Authorization", Credentials.basic(user, password))
        }
        if (!directory.isNullOrBlank()) {
            header("x-opencode-directory", directory)
        }
        return this
    }

    internal fun unwrapDataEnvelope(rawBody: String): Pair<JsonElement, Boolean> {
        val root = runCatching { json.parseToJsonElement(rawBody) }
            .getOrElse { err ->
                throw OpenCodeClientException.ProtocolError("Malformed JSON response: ${err.message}", err)
            }
        val obj = root as? JsonObject
        val dataNode = obj?.get("data")
        return if (dataNode != null) {
            lastResponseWasWrapped = true
            dataNode to true
        } else {
            root to false
        }
    }

    /**
     * Probes /doc (OpenAPI 3.1) and /api/info vs /global/health to discover the actual
     * contract served by the live OpenCode runtime without assuming V1 or V2 blindly.
     */
    suspend fun discoverContract(): Result<OpenCodeContractReport> = executeRequest { base ->
        var openApiVersion: String? = null
        var paths = emptyList<String>()

        val docReq = Request.Builder()
            .url("$base/doc")
            .get()
            .applyAuthHeaders()
            .build()
        runCatching {
            httpClient.newCall(docReq).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw OpenCodeClientException.Unauthorized("OpenCode rejected auth (${resp.code}) on /doc")
                }
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val rootObj = json.parseToJsonElement(body).jsonObject
                        openApiVersion = rootObj["info"]?.asObjOrNull()?.stringOrNull("version")
                        paths = rootObj["paths"]?.asObjOrNull()?.keys?.sorted().orEmpty()
                    }
                }
            }
        }.onFailure { err ->
            if (err is OpenCodeClientException.Unauthorized) throw err
        }

        val infoProbe = runCatching { fetchInfoPath(base, "/api/info") }
        val healthProbe = if (infoProbe.isFailure && infoProbe.exceptionOrNull() !is OpenCodeClientException.Unauthorized) {
            runCatching { fetchInfoPath(base, "/global/health") }
        } else {
            if (paths.any { it == "/global/health" }) runCatching { fetchInfoPath(base, "/global/health") } else Result.failure(IllegalStateException("skipped"))
        }

        val infoAuthErr = infoProbe.exceptionOrNull()
        if (infoAuthErr is OpenCodeClientException.Unauthorized) {
            throw infoAuthErr
        }

        val primaryHealth = infoProbe.getOrNull() ?: healthProbe.getOrNull()
        val hasApiPrefix = paths.any { it.startsWith("/api/") } || infoProbe.isSuccess
        val flavor = when {
            hasApiPrefix -> OpenCodeApiFlavor.V2_API_PREFIX
            paths.isNotEmpty() || healthProbe.isSuccess -> OpenCodeApiFlavor.V1_COMPAT_PREFIX
            else -> OpenCodeApiFlavor.UNKNOWN
        }
        if (flavor != OpenCodeApiFlavor.UNKNOWN) {
            discoveredFlavor = flavor
        }

        val supportsInterruptPath = paths.any { it.startsWith("/api/session/") && it.endsWith("/interrupt") } ||
            paths.isEmpty() && hasApiPrefix
        val supportsExpLogPath = paths.any { it.startsWith("/api/experimental/session/") && it.endsWith("/log") }

        OpenCodeContractReport(
            flavor = flavor,
            reportedServerVersion = primaryHealth?.version?.takeIf { it.isNotBlank() }
                ?: openApiVersion
                ?: "unknown",
            openApiSpecVersion = openApiVersion,
            dataWrappedResponses = lastResponseWasWrapped,
            supportsApiInfo = infoProbe.isSuccess || paths.contains("/api/info"),
            supportsGlobalHealth = healthProbe.isSuccess || paths.contains("/global/health"),
            supportsApiSession = paths.any { it.startsWith("/api/session") } || hasApiPrefix,
            supportsInterrupt = supportsInterruptPath,
            supportsExperimentalSessionLog = supportsExpLogPath,
            supportsApiPermission = paths.any { it.startsWith("/api/permission") || it.contains("/permission/") } || hasApiPrefix,
            supportsProviderDiscovery = paths.any { it.startsWith("/api/provider") || it == "/provider" } || hasApiPrefix,
            supportsModelDiscovery = paths.any { it.startsWith("/api/model") || it == "/model" } || hasApiPrefix,
            supportsAgentDiscovery = paths.any { it.startsWith("/api/agent") || it == "/agent" } || hasApiPrefix,
            discoveredPaths = paths,
            authReceipt = primaryHealth?.receipt
        )
    }

    private fun fetchInfoPath(base: String, path: String): OpenCodeHealth {
        val startedAt = System.currentTimeMillis()
        val req = Request.Builder()
            .url("$base$path")
            .get()
            .applyAuthHeaders()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            ensureSuccess(resp.code, body)
            val (node, _) = unwrapDataEnvelope(body)
            val obj = node as? JsonObject
                ?: throw OpenCodeClientException.ProtocolError("Expected JSON object from $path")
            val version = obj.stringOrNull("version").orEmpty()
            val hostname = obj.stringOrNull("hostname").orEmpty()
            val healthy = obj.boolOrNull("healthy")
                ?: obj.stringOrNull("status")?.equals("ok", ignoreCase = true)
                ?: version.isNotBlank()
            return OpenCodeHealth(
                healthy = healthy,
                version = version,
                hostname = hostname,
                endpointUsed = path,
                receipt = OpenCodeHttpReceipt(
                    route = "GET $path",
                    httpStatus = resp.code,
                    sanitizedBody = sanitizeResponseText(body),
                    elapsedMs = System.currentTimeMillis() - startedAt
                )
            )
        }
    }

    suspend fun health(): Result<OpenCodeHealth> = executeRequest { base ->
        val primaryPath = if (discoveredFlavor == OpenCodeApiFlavor.V1_COMPAT_PREFIX) "/global/health" else "/api/info"
        val fallbackPath = if (primaryPath == "/api/info") "/global/health" else "/api/info"

        try {
            fetchInfoPath(base, primaryPath)
        } catch (err: OpenCodeClientException.HttpFailure) {
            if (err.code == 404) {
                val res = fetchInfoPath(base, fallbackPath)
                if (fallbackPath == "/global/health") discoveredFlavor = OpenCodeApiFlavor.V1_COMPAT_PREFIX
                res
            } else {
                throw err
            }
        }
    }

    suspend fun listSessions(directory: String? = null): Result<List<OpenCodeSession>> =
        listSessionsWithReceipt(directory).map { it.first }

    suspend fun listSessionsWithReceipt(directory: String? = null): Result<Pair<List<OpenCodeSession>, OpenCodeHttpReceipt>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/session", directory) },
            fallback = { getJsonRaw(base, "/session", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        val list = runCatching { sessionListAdapter.fromJson(node.toString()) ?: emptyList() }
            .getOrElse { err -> throw OpenCodeClientException.ProtocolError("Invalid session list JSON: ${err.message}", err) }
        list to OpenCodeHttpReceipt("GET ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    suspend fun createSession(title: String? = null, directory: String? = null): Result<OpenCodeSession> =
        createSessionWithReceipt(title, directory).map { it.first }

    suspend fun createSessionWithReceipt(
        title: String? = null,
        directory: String? = null
    ): Result<Pair<OpenCodeSession, OpenCodeHttpReceipt>> = executeRequest { base ->
        val reqDto = OpenCodeCreateSessionRequest(
            title = title?.takeIf { it.isNotBlank() },
            location = directory?.takeIf { it.isNotBlank() }?.let { OpenCodeSessionLocation(it) }
        )
        val bodyJson = createSessionAdapter.toJson(reqDto)
        val raw = executeWithV2FallbackRaw(
            primary = { postJsonRaw(base, "/api/session", bodyJson, directory) },
            fallback = { postJsonRaw(base, "/session", bodyJson, directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        val session = runCatching { sessionAdapter.fromJson(node.toString()) ?: error("Empty session JSON") }
            .getOrElse { err -> throw OpenCodeClientException.ProtocolError("Invalid createSession JSON: ${err.message}", err) }
        session to OpenCodeHttpReceipt("POST ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    suspend fun listMessages(sessionId: String, directory: String? = null): Result<List<OpenCodeMessageSummary>> =
        listMessagesWithReceipt(sessionId, directory).map { it.first }

    suspend fun listMessagesWithReceipt(
        sessionId: String,
        directory: String? = null
    ): Result<Pair<List<OpenCodeMessageSummary>, OpenCodeHttpReceipt>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/session/$sessionId/message", directory) },
            fallback = { getJsonRaw(base, "/session/$sessionId/message", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        val arr = node as? JsonArray
            ?: throw OpenCodeClientException.ProtocolError("Expected array of messages")
        val msgs = arr.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val info = obj["info"]?.asObjOrNull() ?: obj
            val id = info.stringOrNull("id") ?: return@mapNotNull null
            val role = info.stringOrNull("role") ?: "assistant"
            val parts = obj["parts"]?.asArrayOrNull().orEmpty()
            val textBuilder = StringBuilder()
            val tools = mutableListOf<String>()
            var allToolsDone = true
            parts.forEach { p ->
                val pObj = p as? JsonObject ?: return@forEach
                when (pObj.stringOrNull("type")) {
                    "text" -> pObj.stringOrNull("text")?.let { textBuilder.append(it) }
                    "tool" -> {
                        pObj.stringOrNull("tool")?.let { tools.add(it) }
                        val state = pObj["state"]?.asObjOrNull()?.stringOrNull("status")
                        if (state == "running" || state == "pending") {
                            allToolsDone = false
                        }
                    }
                }
            }
            val timeObj = info["time"]?.asObjOrNull()
            val hasCompletedTime = timeObj?.get("completed") != null
            val hasFinish = info.stringOrNull("finish") != null
            val isCompleted = if (role == "assistant") {
                hasCompletedTime || hasFinish || (allToolsDone && textBuilder.isNotBlank())
            } else {
                true
            }
            OpenCodeMessageSummary(
                id = id,
                role = role,
                text = textBuilder.toString(),
                toolCalls = tools,
                completed = isCompleted
            )
        }
        msgs to OpenCodeHttpReceipt("GET ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    suspend fun sendPromptAsync(
        sessionId: String,
        text: String,
        providerId: String? = null,
        modelId: String? = null,
        agent: String? = null,
        directory: String? = null
    ): Result<Unit> = sendPromptAsyncWithReceipt(sessionId, text, providerId, modelId, agent, directory).map { Unit }

    suspend fun sendPromptAsyncWithReceipt(
        sessionId: String,
        text: String,
        providerId: String? = null,
        modelId: String? = null,
        agent: String? = null,
        directory: String? = null
    ): Result<OpenCodeHttpReceipt> = executeRequest { base ->
        val modelRef = if (!providerId.isNullOrBlank() && !modelId.isNullOrBlank()) {
            OpenCodeModelRef(providerID = providerId, modelID = modelId)
        } else {
            null
        }
        val payload = OpenCodePromptRequest(
            parts = listOf(OpenCodePromptPart(type = "text", text = text)),
            agent = agent?.takeIf { it.isNotBlank() },
            model = modelRef
        )
        val payloadJson = promptRequestAdapter.toJson(payload)
        val paths = if (discoveredFlavor == OpenCodeApiFlavor.V1_COMPAT_PREFIX) {
            listOf("/session/$sessionId/prompt_async", "/api/session/$sessionId/prompt")
        } else {
            listOf("/api/session/$sessionId/prompt", "/api/session/$sessionId/prompt_async")
        }
        val raw = postFirstSupportedRaw(base, paths, payloadJson, directory)
        OpenCodeHttpReceipt("POST ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    /**
     * V2 canonical cancellation endpoint: POST /api/session/{sessionID}/interrupt.
     * Intentionally does NOT fall back to old V1 /abort route so pinned 2.3.2 behavior
     * is observed honestly without masking route mismatches.
     */
    suspend fun interruptSession(
        sessionId: String,
        directory: String? = null
    ): Result<OpenCodeInterruptResult> = executeRequest { base ->
        val path = "/api/session/$sessionId/interrupt"
        val raw = postJsonRaw(base, path, "{}", directory)
        val trimmed = raw.body.trim()
        val interrupted = when {
            trimmed == "true" -> true
            trimmed == "false" -> false
            trimmed.isEmpty() -> raw.code in 200..299 && raw.code != 204
            else -> {
                val (node, _) = unwrapDataEnvelope(trimmed)
                (node as? JsonPrimitive)?.booleanOrNull
                    ?: (node as? JsonObject)?.boolOrNull("interrupted")
                    ?: (node as? JsonObject)?.boolOrNull("aborted")
                    ?: false
            }
        }
        OpenCodeInterruptResult(
            interrupted = interrupted,
            wasIdle = !interrupted,
            httpStatus = raw.code,
            routeUsed = "POST $path",
            sanitizedBody = sanitizeResponseText(raw.body)
        )
    }

    /**
     * Probes/fetches per-session durable event log: GET /api/experimental/session/{sessionID}/log.
     * If pinned 2.3.2 returns 404 or 501, returns supported=false with the real HTTP status rather than failing.
     */
    suspend fun fetchSessionLog(
        sessionId: String,
        afterSeq: Long? = null,
        limit: Int = 100,
        directory: String? = null
    ): Result<OpenCodeSessionLogResult> = executeRequest { base ->
        val query = buildString {
            append("?limit=").append(limit.coerceIn(1, 500))
            if (afterSeq != null && afterSeq > 0L) {
                append("&after=").append(afterSeq)
            }
        }
        val pathWithQuery = "/api/experimental/session/$sessionId/log$query"
        val startedAt = System.currentTimeMillis()
        val req = Request.Builder()
            .url("$base$pathWithQuery")
            .get()
            .applyAuthHeaders(directory)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                throw OpenCodeClientException.Unauthorized("OpenCode server rejected auth (${resp.code})")
            }
            if (resp.code == 404 || resp.code == 501) {
                return@executeRequest OpenCodeSessionLogResult(
                    supported = false,
                    routeUsed = "GET $pathWithQuery",
                    httpStatus = resp.code,
                    entries = emptyList(),
                    lastSeq = afterSeq ?: 0L,
                    sanitizedBody = sanitizeResponseText(body)
                )
            }
            ensureSuccess(resp.code, body)
            val (node, _) = unwrapDataEnvelope(body)
            val arr = when (node) {
                is JsonArray -> node
                is JsonObject -> node["entries"]?.asArrayOrNull()
                    ?: node["logs"]?.asArrayOrNull()
                    ?: node["events"]?.asArrayOrNull()
                    ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }
            var highestSeq = afterSeq ?: 0L
            val parsedEntries = arr.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val seq = obj.longOrNull("seq")
                    ?: obj.longOrNull("sequence")
                    ?: obj.longOrNull("index")
                    ?: ((afterSeq ?: 0L) + idx + 1L)
                if (seq > highestSeq) highestSeq = seq
                val parsedEvent = parseEventObject(
                    payloadSource = obj,
                    sseEventName = obj.stringOrNull("event") ?: obj.stringOrNull("type"),
                    eventId = obj.stringOrNull("id") ?: seq.toString(),
                    seq = seq,
                    rawData = sanitizeResponseText(obj.toString())
                )
                val summary = buildString {
                    append("#").append(seq).append(" ").append(parsedEvent.eventType)
                    parsedEvent.toolName?.let { append(" tool=$it(${parsedEvent.toolStatus ?: "?"})") }
                    parsedEvent.textDelta?.takeIf { it.isNotBlank() }?.let { append(" '${it.take(36)}'") }
                    parsedEvent.errorMessage?.let { append(" err=$it") }
                }
                OpenCodeSessionLogEntry(
                    seq = seq,
                    eventType = parsedEvent.eventType,
                    sessionId = parsedEvent.sessionId ?: sessionId,
                    summary = summary,
                    textDelta = parsedEvent.textDelta,
                    toolName = parsedEvent.toolName,
                    toolStatus = parsedEvent.toolStatus,
                    permissionRequest = parsedEvent.permissionRequest,
                    errorMessage = parsedEvent.errorMessage,
                    rawSanitized = sanitizeResponseText(obj.toString())
                )
            }
            OpenCodeSessionLogResult(
                supported = true,
                routeUsed = "GET $pathWithQuery (elapsed ${System.currentTimeMillis() - startedAt}ms)",
                httpStatus = resp.code,
                entries = parsedEntries,
                lastSeq = highestSeq,
                sanitizedBody = sanitizeResponseText(body)
            )
        }
    }

    suspend fun listPendingPermissions(directory: String? = null): Result<List<OpenCodePermissionRequest>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/permission/request", directory) },
            fallback = { getJsonRaw(base, "/api/permission", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        val arr = node as? JsonArray ?: return@executeRequest emptyList()
        arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val reqId = obj.stringOrNull("id") ?: obj.stringOrNull("requestID") ?: return@mapNotNull null
            val sesId = obj.stringOrNull("sessionID") ?: ""
            val perm = obj.stringOrNull("permission") ?: obj.stringOrNull("action") ?: "tool"
            val patterns = obj["patterns"]?.asArrayOrNull()?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            OpenCodePermissionRequest(
                requestId = reqId,
                sessionId = sesId,
                permission = perm,
                patterns = patterns,
                summary = if (patterns.isEmpty()) perm else "$perm (${patterns.joinToString(", ")})"
            )
        }
    }

    suspend fun replyPermission(
        sessionId: String,
        requestId: String,
        reply: OpenCodePermissionReply,
        message: String? = null,
        directory: String? = null
    ): Result<Boolean> = executeRequest { base ->
        val payload = OpenCodePermissionReplyRequest(
            reply = reply.wireValue,
            response = reply.wireValue,
            message = message?.takeIf { it.isNotBlank() }
        )
        val payloadJson = permissionReplyAdapter.toJson(payload)
        val v2SessionPath = if (sessionId.isNotBlank()) "/api/session/$sessionId/permission/$requestId/reply" else null
        val candidates = listOfNotNull(
            v2SessionPath,
            "/api/permission/$requestId/reply",
            "/permission/$requestId/reply"
        )
        var last404Detail = ""
        for ((index, path) in candidates.withIndex()) {
            try {
                val raw = postJsonRaw(base, path, payloadJson, directory)
                val body = raw.body
                if (body.isBlank()) return@executeRequest true
                val trimmed = body.trim()
                if (trimmed == "true") return@executeRequest true
                if (trimmed == "false") return@executeRequest false
                val (node, _) = unwrapDataEnvelope(trimmed)
                return@executeRequest (node as? JsonPrimitive)?.booleanOrNull ?: true
            } catch (err: OpenCodeClientException.HttpFailure) {
                if (err.code == 410) {
                    throw OpenCodeClientException.PermissionExpired(requestId, err.detail)
                }
                if (err.code == 404) {
                    last404Detail = err.detail
                    val looksExpired = err.detail.contains("expired", ignoreCase = true) ||
                        (err.detail.contains("not found", ignoreCase = true) && err.detail.contains("permission", ignoreCase = true))
                    if (looksExpired || index == candidates.lastIndex) {
                        throw OpenCodeClientException.PermissionExpired(requestId, last404Detail)
                    }
                    continue
                }
                throw err
            }
        }
        throw OpenCodeClientException.PermissionExpired(requestId, last404Detail)
    }

    suspend fun listProviders(directory: String? = null): Result<List<OpenCodeProviderInfo>> =
        listProvidersWithReceipt(directory).map { it.first }

    suspend fun listProvidersWithReceipt(directory: String? = null): Result<Pair<List<OpenCodeProviderInfo>, OpenCodeHttpReceipt>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/provider", directory) },
            fallback = { getJsonRaw(base, "/provider", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        parseProvidersPayload(node) to OpenCodeHttpReceipt("GET ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    suspend fun listModels(directory: String? = null): Result<List<OpenCodeModelInfo>> =
        listModelsWithReceipt(directory).map { it.first }

    suspend fun listModelsWithReceipt(directory: String? = null): Result<Pair<List<OpenCodeModelInfo>, OpenCodeHttpReceipt>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/model", directory) },
            fallback = { getJsonRaw(base, "/model", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        parseModelsPayload(node) to OpenCodeHttpReceipt("GET ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    suspend fun listAgents(directory: String? = null): Result<List<OpenCodeAgentInfo>> =
        listAgentsWithReceipt(directory).map { it.first }

    suspend fun listAgentsWithReceipt(directory: String? = null): Result<Pair<List<OpenCodeAgentInfo>, OpenCodeHttpReceipt>> = executeRequest { base ->
        val raw = executeWithV2FallbackRaw(
            primary = { getJsonRaw(base, "/api/agent", directory) },
            fallback = { getJsonRaw(base, "/agent", directory) }
        )
        val (node, _) = unwrapDataEnvelope(raw.body)
        val arr = node as? JsonArray
            ?: (node as? JsonObject)?.get("agents")?.asArrayOrNull()
            ?: throw OpenCodeClientException.ProtocolError("Expected array of agents")
        val agents = arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNull("id") ?: obj.stringOrNull("name") ?: return@mapNotNull null
            OpenCodeAgentInfo(
                id = id,
                name = obj.stringOrNull("name") ?: id,
                description = obj.stringOrNull("description").orEmpty(),
                mode = obj.stringOrNull("mode") ?: "primary"
            )
        }
        agents to OpenCodeHttpReceipt("GET ${raw.path}", raw.code, sanitizeResponseText(raw.body), raw.elapsedMs)
    }

    fun subscribeEvents(lastEventId: String? = null, directory: String? = null): Flow<OpenCodeEvent> = flow {
        val base = normalizedBaseUrl()
        val sseClient = httpClient.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        val paths = if (discoveredFlavor == OpenCodeApiFlavor.V1_COMPAT_PREFIX) {
            listOf("/global/event", "/api/event")
        } else {
            listOf("/api/event", "/global/event")
        }

        var connected = false
        for ((idx, path) in paths.withIndex()) {
            val reqBuilder = Request.Builder()
                .url("$base$path")
                .get()
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .applyAuthHeaders(directory)
            if (!lastEventId.isNullOrBlank()) {
                reqBuilder.header("Last-Event-ID", lastEventId)
            }
            try {
                sseClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 404 && idx < paths.lastIndex) {
                        return@use
                    }
                    if (!resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        ensureSuccess(resp.code, body)
                    }
                    connected = true
                    val source = resp.body?.source()
                        ?: throw OpenCodeClientException.ProtocolError("Empty SSE response body")
                    var currentEventName: String? = null
                    var currentEventId: String? = null
                    val dataLines = mutableListOf<String>()

                    suspend fun flushEvent() {
                        if (dataLines.isEmpty()) {
                            currentEventName = null
                            return
                        }
                        val joined = dataLines.joinToString("\n")
                        dataLines.clear()
                        val parsed = parseSsePayload(currentEventName, currentEventId, joined)
                        currentEventName = null
                        emit(parsed)
                    }

                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> flushEvent()
                            line.startsWith(":") -> Unit
                            line.startsWith("id:") -> currentEventId = line.removePrefix("id:").trim()
                            line.startsWith("event:") -> currentEventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> dataLines.add(line.removePrefix("data:").trimStart())
                        }
                    }
                    flushEvent()
                }
                if (connected) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConnectException) {
                throw OpenCodeClientException.RuntimeNotReachable(base, e)
            } catch (e: IOException) {
                if (e is OpenCodeClientException) throw e
                throw OpenCodeClientException.RuntimeNotReachable(base, e)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun parseProvidersPayload(node: JsonElement): List<OpenCodeProviderInfo> {
        val arr = when (node) {
            is JsonArray -> node
            is JsonObject -> node["all"]?.asArrayOrNull() ?: node["providers"]?.asArrayOrNull()
            else -> null
        } ?: throw OpenCodeClientException.ProtocolError("Expected provider list in response")

        val connectedIds = (node as? JsonObject)?.get("connected")?.asArrayOrNull()
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.toSet()
            .orEmpty()

        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNull("id") ?: return@mapNotNull null
            val name = obj.stringOrNull("name") ?: id
            val authRequired = obj.boolOrNull("authRequired")
                ?: obj["env"]?.asArrayOrNull()?.isNotEmpty()
                ?: true
            val connected = obj.boolOrNull("connected") ?: (id in connectedIds)
            val available = obj.boolOrNull("available") ?: connected || !authRequired
            val freeTierEligible = obj.boolOrNull("freeTierEligible") ?: false
            val pricingTier = obj.stringOrNull("pricingTier") ?: if (freeTierEligible) "free" else "unknown"
            val toolCallSupported = obj.boolOrNull("toolCallSupported") ?: true
            val modelIds = when (val modelsNode = obj["models"]) {
                is JsonObject -> modelsNode.keys.toList()
                is JsonArray -> modelsNode.mapNotNull { (it as? JsonObject)?.stringOrNull("id") ?: it.jsonPrimitive.contentOrNull }
                else -> emptyList()
            }
            OpenCodeProviderInfo(
                id = id,
                name = name,
                pricingTier = pricingTier,
                authRequired = authRequired,
                freeTierEligible = freeTierEligible,
                toolCallSupported = toolCallSupported,
                available = available,
                modelIds = modelIds
            )
        }
    }

    private fun parseModelsPayload(node: JsonElement): List<OpenCodeModelInfo> {
        val arr = when (node) {
            is JsonArray -> node
            is JsonObject -> node["models"]?.asArrayOrNull()
            else -> null
        } ?: throw OpenCodeClientException.ProtocolError("Expected model list in response")

        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNull("id") ?: obj.stringOrNull("modelID") ?: return@mapNotNull null
            val providerId = obj.stringOrNull("providerID") ?: obj.stringOrNull("providerId") ?: "unknown"
            val name = obj.stringOrNull("name") ?: id
            val costObj = obj["cost"]?.asObjOrNull()
            val inputCost = costObj?.get("input")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            val isZeroPrice = obj.boolOrNull("isZeroPrice") ?: (inputCost == 0.0)
            val authRequired = obj.boolOrNull("authRequired") ?: true
            val freeTierEligible = obj.boolOrNull("freeTierEligible") ?: (isZeroPrice && !authRequired)
            val toolCallSupported = obj.boolOrNull("toolCallSupported")
                ?: obj["capabilities"]?.asObjOrNull()?.boolOrNull("toolcall")
                ?: obj.boolOrNull("tool_call")
                ?: true
            val available = obj.boolOrNull("available") ?: true
            val ctxWindow = obj["limit"]?.asObjOrNull()?.intOrNull("context")
                ?: obj.intOrNull("contextWindow")
                ?: 0
            OpenCodeModelInfo(
                id = id,
                providerId = providerId,
                name = name,
                contextWindow = ctxWindow,
                isZeroPrice = isZeroPrice,
                authRequired = authRequired,
                freeTierEligible = freeTierEligible,
                toolCallSupported = toolCallSupported,
                available = available
            )
        }
    }

    private data class RawHttpPayload(
        val path: String,
        val code: Int,
        val body: String,
        val elapsedMs: Long
    )

    private fun executeWithV2FallbackRaw(
        primary: () -> RawHttpPayload,
        fallback: () -> RawHttpPayload
    ): RawHttpPayload {
        return try {
            primary()
        } catch (err: OpenCodeClientException.HttpFailure) {
            if (err.code == 404) {
                fallback()
            } else {
                throw err
            }
        }
    }

    private fun postFirstSupportedRaw(
        base: String,
        paths: List<String>,
        payloadJson: String,
        directory: String?
    ): RawHttpPayload {
        var lastError: OpenCodeClientException.HttpFailure? = null
        for (path in paths) {
            try {
                return postJsonRaw(base, path, payloadJson, directory)
            } catch (err: OpenCodeClientException.HttpFailure) {
                if (err.code == 404) {
                    lastError = err
                    continue
                }
                throw err
            }
        }
        throw lastError ?: OpenCodeClientException.HttpFailure(404, "No compatible endpoint found in $paths")
    }

    private fun getJsonRaw(base: String, path: String, directory: String?): RawHttpPayload {
        val startedAt = System.currentTimeMillis()
        val req = Request.Builder()
            .url("$base$path")
            .get()
            .applyAuthHeaders(directory)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            ensureSuccess(resp.code, body)
            return RawHttpPayload(path, resp.code, body, System.currentTimeMillis() - startedAt)
        }
    }

    private fun postJsonRaw(base: String, path: String, bodyJson: String, directory: String?): RawHttpPayload {
        val startedAt = System.currentTimeMillis()
        val req = Request.Builder()
            .url("$base$path")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .applyAuthHeaders(directory)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            ensureSuccess(resp.code, body)
            return RawHttpPayload(path, resp.code, body, System.currentTimeMillis() - startedAt)
        }
    }

    private suspend fun <T> executeRequest(block: (String) -> T): Result<T> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        try {
            Result.success(block(base))
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenCodeClientException) {
            Result.failure(e)
        } catch (e: ConnectException) {
            Result.failure(OpenCodeClientException.RuntimeNotReachable(base, e))
        } catch (e: SocketTimeoutException) {
            Result.failure(OpenCodeClientException.HttpFailure(408, "Request timed out contacting $base"))
        } catch (e: IOException) {
            Result.failure(OpenCodeClientException.RuntimeNotReachable(base, e))
        } catch (e: Exception) {
            Result.failure(OpenCodeClientException.ProtocolError(e.message ?: "Unexpected client failure", e))
        }
    }

    private fun ensureSuccess(code: Int, body: String) {
        if (code in 200..299) return
        if (code == 401 || code == 403) {
            throw OpenCodeClientException.Unauthorized("OpenCode server rejected auth ($code)")
        }
        throw OpenCodeClientException.HttpFailure(code, sanitizeResponseText(body, 240).ifBlank { "HTTP error $code" })
    }

    internal fun parseSsePayload(sseEventName: String?, eventId: String?, rawData: String): OpenCodeEvent {
        val rootObj = runCatching { json.parseToJsonElement(rawData).jsonObject }.getOrNull()
        val seq = rootObj?.longOrNull("seq") ?: rootObj?.longOrNull("sequence")
        return parseEventObject(rootObj, sseEventName, eventId, seq, sanitizeResponseText(rawData))
    }

    private fun parseEventObject(
        payloadSource: JsonObject?,
        sseEventName: String?,
        eventId: String?,
        seq: Long?,
        rawData: String
    ): OpenCodeEvent {
        val payloadObj = payloadSource?.get("data")?.asObjOrNull()
            ?: payloadSource?.get("payload")?.asObjOrNull()
            ?: payloadSource
        val eventType = payloadObj?.stringOrNull("type")
            ?: payloadObj?.stringOrNull("event")
            ?: sseEventName?.takeIf { it.isNotBlank() }
            ?: "message"
        val props = payloadObj?.get("properties")?.asObjOrNull() ?: payloadObj

        val resolvedSeq = seq
            ?: payloadObj?.longOrNull("seq")
            ?: props?.longOrNull("seq")
            ?: eventId?.toLongOrNull()

        val partObj = props?.get("part")?.asObjOrNull()
        val sessionId = props?.stringOrNull("sessionID")
            ?: props?.stringOrNull("sessionId")
            ?: partObj?.stringOrNull("sessionID")
            ?: props?.get("info")?.asObjOrNull()?.stringOrNull("sessionID")
            ?: props?.get("info")?.asObjOrNull()?.stringOrNull("id")

        val delta = props?.stringOrNull("delta")
            ?: partObj?.takeIf { it.stringOrNull("type") == "text" }?.stringOrNull("text")

        val toolName = partObj?.takeIf { it.stringOrNull("type") == "tool" }?.stringOrNull("tool")
            ?: props?.stringOrNull("tool")
        val toolStatus = partObj?.get("state")?.asObjOrNull()?.stringOrNull("status")
            ?: props?.stringOrNull("status")

        val statusType = props?.get("status")?.asObjOrNull()?.stringOrNull("type")
        val isIdle = eventType == "session.idle" ||
            (eventType == "session.status" && statusType == "idle") ||
            (eventType == "message.updated" && props?.get("info")?.asObjOrNull()?.stringOrNull("finish") != null)

        val permissionRequest = if (eventType == "permission.asked" || eventType == "permission.updated") {
            val reqId = props?.stringOrNull("id") ?: props?.stringOrNull("requestID")
            val permSession = sessionId.orEmpty()
            val permName = props?.stringOrNull("permission")
                ?: props?.stringOrNull("action")
                ?: props?.stringOrNull("type")
                ?: "tool"
            val patterns = props?.get("patterns")?.asArrayOrNull()?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            if (!reqId.isNullOrBlank()) {
                OpenCodePermissionRequest(
                    requestId = reqId,
                    sessionId = permSession,
                    permission = permName,
                    patterns = patterns,
                    summary = if (patterns.isEmpty()) permName else "$permName (${patterns.joinToString(", ")})"
                )
            } else {
                null
            }
        } else {
            null
        }

        val errorMsg = props?.get("error")?.asObjOrNull()?.get("data")?.asObjOrNull()?.stringOrNull("message")
            ?: props?.get("error")?.asObjOrNull()?.stringOrNull("message")
            ?: if (eventType == "session.error") props?.stringOrNull("message") else null

        return OpenCodeEvent(
            eventType = eventType,
            eventId = eventId,
            seq = resolvedSeq,
            sessionId = sessionId,
            textDelta = delta,
            toolName = toolName,
            toolStatus = toolStatus,
            isSessionIdle = isIdle,
            permissionRequest = permissionRequest,
            errorMessage = errorMsg,
            rawData = rawData
        )
    }

    private fun JsonElement.asObjOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray
    private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.longOrNull(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val HEADER_SECRET_REGEX = Regex("(?i)(Authorization\\s*[:=]\\s*(Basic|Bearer)\\s+)[^\\s,;\"']+|\\b(Basic|Bearer)\\s+[A-Za-z0-9+/=._\\-]{8,}")
        private val TOKEN_PREFIX_REGEX = Regex("\\b(nvapi-[A-Za-z0-9_\\-]+|oc_sk_[A-Za-z0-9_\\-]+|sk-[A-Za-z0-9_\\-]{8,}|AIza[A-Za-z0-9_\\-]{10,}|gsk_[A-Za-z0-9_\\-]{8,}|csk-[A-Za-z0-9_\\-]{8,}|AQ\\.[A-Za-z0-9._\\-]{10,})")
        private val JSON_SECRET_FIELD_REGEX = Regex("(?i)\"(api[_-]?key|password|secret|token|authorization|OPENCODE_SERVER_PASSWORD)\"\\s*:\\s*\"[^\"]*\"")

        fun sanitizeResponseText(raw: String, maxLen: Int = 360): String {
            if (raw.isBlank()) return ""
            var cleaned = raw
            cleaned = JSON_SECRET_FIELD_REGEX.replace(cleaned) { mr ->
                val fieldName = mr.groupValues[1]
                "\"$fieldName\":\"[REDACTED]\""
            }
            cleaned = HEADER_SECRET_REGEX.replace(cleaned, "[REDACTED_AUTH]")
            cleaned = TOKEN_PREFIX_REGEX.replace(cleaned, "[REDACTED_KEY]")
            return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen) + "…"
        }

        fun isLoopbackUrl(url: String): Boolean {
            val parsed = url.trim().toHttpUrlOrNull() ?: return false
            val host = parsed.host.lowercase()
            return host == "127.0.0.1" || host == "localhost" || host == "::1"
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
