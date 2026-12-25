package com.example.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class McpRemoteTool(
    val serverId: String,
    val serverName: String,
    val toolName: String,
    val description: String,
    val inputSchemaJson: String
)

class McpClientManager {
    private val rpcId = AtomicInteger(1)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun discoverTools(server: McpServerConfig): Result<List<McpRemoteTool>> = withContext(Dispatchers.IO) {
        runCatching {
            if (server.isBuiltIn || !server.url.startsWith("http")) {
                return@runCatching server.discoveredTools.map { t ->
                    McpRemoteTool(
                        serverId = server.id,
                        serverName = server.name,
                        toolName = t,
                        description = "Built-in tool provided by ${server.name}",
                        inputSchemaJson = "{}"
                    )
                }
            }

            val sessionHeader = initializeSession(server)

            val listReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rpcId.getAndIncrement())
                put("method", "tools/list")
                put("params", JSONObject())
            }
            val respJson = postJsonRpc(server, listReq, sessionHeader).getOrThrow()
            val error = respJson.optJSONObject("error")
            if (error != null) {
                error(error.optString("message", "MCP tools/list failed"))
            }
            val toolsArr = respJson.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
            buildList {
                for (i in 0 until toolsArr.length()) {
                    val obj = toolsArr.optJSONObject(i) ?: continue
                    val name = obj.optString("name")
                    if (name.isNotBlank()) {
                        add(
                            McpRemoteTool(
                                serverId = server.id,
                                serverName = server.name,
                                toolName = name,
                                description = obj.optString("description", "MCP tool"),
                                inputSchemaJson = obj.optJSONObject("inputSchema")?.toString() ?: "{}"
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        argumentsJson: JSONObject
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionHeader = initializeSession(server)
            val callReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rpcId.getAndIncrement())
                put("method", "tools/call")
                put(
                    "params",
                    JSONObject().apply {
                        put("name", toolName)
                        put("arguments", argumentsJson)
                    }
                )
            }
            val respJson = postJsonRpc(server, callReq, sessionHeader).getOrThrow()
            val error = respJson.optJSONObject("error")
            if (error != null) {
                error("MCP error: ${error.optString("message", error.toString())}")
            }
            val resultObj = respJson.optJSONObject("result") ?: return@runCatching respJson.toString()
            val contentArr = resultObj.optJSONArray("content")
            if (contentArr != null && contentArr.length() > 0) {
                buildString {
                    for (i in 0 until contentArr.length()) {
                        val item = contentArr.optJSONObject(i) ?: continue
                        if (item.has("text")) appendLine(item.optString("text"))
                        else appendLine(item.toString())
                    }
                }.trim()
            } else {
                resultObj.toString()
            }
        }
    }

    private fun validateMcpUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
            ?: error("Invalid MCP server URL.")
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https" && scheme != "http") {
            error("MCP server URL must use https:// or http://.")
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) error("MCP server URL must include a host.")
        if (host == "169.254.169.254" || host == "metadata.google.internal") {
            error("Blocked cloud metadata address in MCP URL.")
        }
        if (scheme == "http" && host != "127.0.0.1" && host != "localhost") {
            error("Remote MCP servers must use https:// (http:// is allowed only for localhost/127.0.0.1).")
        }
        return trimmed
    }

    private fun initializeSession(server: McpServerConfig): String? {
        val safeUrl = runCatching { validateMcpUrl(server.url) }.getOrNull() ?: return null
        val initReq = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", rpcId.getAndIncrement())
            put("method", "initialize")
            put(
                "params",
                JSONObject().apply {
                    put("protocolVersion", "2024-11-05")
                    put("capabilities", JSONObject())
                    put(
                        "clientInfo",
                        JSONObject().put("name", "ArchCode-Android").put("version", "1.0")
                    )
                }
            )
        }
        return runCatching {
            val builder = Request.Builder()
                .url(safeUrl)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json, text/event-stream")
                .post(initReq.toString().toRequestBody("application/json".toMediaType()))
            if (server.authHeader.isNotBlank()) {
                builder.addHeader("Authorization", server.authHeader.trim())
            }
            client.newCall(builder.build()).execute().use { resp ->
                resp.header("mcp-session-id")
            }
        }.getOrNull()
    }

    private fun postJsonRpc(
        server: McpServerConfig,
        payload: JSONObject,
        sessionId: String?
    ): Result<JSONObject> = runCatching {
        val safeUrl = validateMcpUrl(server.url)
        val builder = Request.Builder()
            .url(safeUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (!sessionId.isNullOrBlank()) {
            builder.addHeader("mcp-session-id", sessionId)
        }
        if (server.authHeader.isNotBlank()) {
            builder.addHeader("Authorization", server.authHeader.trim())
        }
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}: ${raw.take(300)}")
            }
            val trimmed = raw.trim()
            if (trimmed.startsWith("{")) {
                JSONObject(trimmed)
            } else {
                val lastData = trimmed.lines()
                    .filter { it.startsWith("data:") }
                    .map { it.removePrefix("data:").trim() }
                    .lastOrNull { it.startsWith("{") }
                    ?: error("Empty MCP JSON-RPC payload")
                JSONObject(lastData)
            }
        }
    }
}
