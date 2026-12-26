package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ProxyModelInfo(
    val id: String,
    val label: String,
    val ownedBy: String
)

sealed class StreamChunkEvent {
    data class ThinkingDelta(val text: String) : StreamChunkEvent()
    data class TextDelta(val text: String) : StreamChunkEvent()
    data class FunctionCalls(val calls: List<com.example.agent.AgentToolCall>) : StreamChunkEvent()
    data class Completed(val inputTokens: Int, val outputTokens: Int) : StreamChunkEvent()
    data class Error(val message: String) : StreamChunkEvent()
}

data class SimpleChatTurn(
    val role: String,
    val content: String
)

class AnthropicProxyClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun pingAndFetchModels(baseUrl: String): Result<Pair<Long, List<ProxyModelInfo>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanBase = baseUrl.trim().trimEnd('/')
                val start = System.currentTimeMillis()
                val req = Request.Builder()
                    .url("$cleanBase/v1/models")
                    .addHeader("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val latency = System.currentTimeMillis() - start
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: $body")
                    }
                    val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                    val models = buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val id = obj.optString("id")
                            if (id.isNotBlank()) {
                                add(
                                    ProxyModelInfo(
                                        id = id,
                                        label = obj.optString("label", id),
                                        ownedBy = obj.optString("owned_by", "proxy")
                                    )
                                )
                            }
                        }
                    }
                    latency to models
                }
            }
        }

    fun streamMessages(
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        messages: List<SimpleChatTurn>,
        maxTokens: Int = 4096,
        temperature: Double = 0.4,
        apiKey: String = ""
    ): Flow<StreamChunkEvent> = callbackFlow {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            trySend(StreamChunkEvent.Error("Invalid server URL: must start with http:// or https://"))
            close()
            awaitClose { }
            return@callbackFlow
        }
        val payload = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("stream", true)
            if (systemPrompt.isNotBlank()) {
                put("system", systemPrompt)
            }
            val msgArray = JSONArray()
            messages.forEach { m ->
                msgArray.put(JSONObject().put("role", m.role).put("content", m.content))
            }
            put("messages", msgArray)
        }

        val req = runCatching {
            val reqBuilder = Request.Builder()
                .url("$cleanBase/v1/messages")
                .addHeader("Content-Type", "application/json")
                .addHeader("anthropic-version", "2023-06-01")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
            if (apiKey.isNotBlank()) {
                reqBuilder.addHeader("x-api-key", apiKey)
            }
            reqBuilder.build()
        }.getOrElse { err ->
            trySend(StreamChunkEvent.Error("Invalid endpoint URL: ${err.message ?: "malformed URL"}"))
            close()
            awaitClose { }
            return@callbackFlow
        }

        val call: Call = client.newCall(req)
        val thread = Thread {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = resp.body?.string().orEmpty()
                        val parsed = runCatching {
                            JSONObject(err).optJSONObject("error")?.optString("message")
                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}: $err"
                        trySend(StreamChunkEvent.Error(parsed))
                        close()
                        return@use
                    }

                    val source = resp.body?.source()
                    if (source == null) {
                        trySend(StreamChunkEvent.Error("Empty response stream"))
                        close()
                        return@use
                    }

                    var inTokens = 0
                    var outTokens = 0
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val evt = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        when (evt.optString("type")) {
                            "message_start" -> {
                                val usage = evt.optJSONObject("message")?.optJSONObject("usage")
                                if (usage != null) {
                                    inTokens = usage.optInt("input_tokens", inTokens)
                                }
                            }
                            "content_block_delta" -> {
                                val delta = evt.optJSONObject("delta")
                                when (delta?.optString("type")) {
                                    "thinking_delta" -> {
                                        val t = delta.optString("thinking")
                                        if (t.isNotEmpty()) trySend(StreamChunkEvent.ThinkingDelta(t))
                                    }
                                    "text_delta" -> {
                                        val t = delta.optString("text")
                                        if (t.isNotEmpty()) trySend(StreamChunkEvent.TextDelta(t))
                                    }
                                }
                            }
                            "message_delta" -> {
                                val usage = evt.optJSONObject("usage")
                                if (usage != null) {
                                    inTokens = usage.optInt("input_tokens", inTokens)
                                    outTokens = usage.optInt("output_tokens", outTokens)
                                }
                            }
                            "error" -> {
                                val msg = evt.optJSONObject("error")?.optString("message") ?: "Stream error"
                                trySend(StreamChunkEvent.Error(msg))
                            }
                        }
                    }
                    trySend(StreamChunkEvent.Completed(inTokens, outTokens))
                    close()
                }
            } catch (e: Exception) {
                if (!call.isCanceled()) {
                    trySend(StreamChunkEvent.Error(e.message ?: "Connection failed"))
                }
                close()
            }
        }
        thread.start()

        awaitClose {
            call.cancel()
        }
    }
}
