package com.example.opencode

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

data class OpenCodeTurnOutcome(
    val openCodeSessionId: String,
    val assistantText: String,
    val thinkingTrace: String,
    val toolCalls: List<String>,
    val interrupted: Boolean = false,
    val errorMessage: String? = null
)

class OpenCodeChatAdapter(
    private val runtimeManager: OpenCodeRuntimeManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMap = ConcurrentHashMap<String, String>()
    private val lastStreamedTextByPart = ConcurrentHashMap<String, String>()

    fun mappedOpenCodeSessionId(archCodeSessionId: String): String? = sessionMap[archCodeSessionId]

    fun mapModelRef(providerId: String, modelId: String, discoveredProviders: List<OpenCodeProviderInfo>): OpenCodeModelRef {
        val normalizedProv = providerId.trim()
        val normalizedModel = modelId.trim()
        if (normalizedProv.isBlank() || normalizedModel.isBlank()) {
            return OpenCodeModelRef("archcode-proxy", "sandbox_gemini/gemini-4-hydrogen")
        }
        val proxySupported = discoveredProviders.any { it.id == "archcode-proxy" && it.available }
        if (proxySupported || normalizedProv == "sandbox_gemini" || normalizedProv == "nvidia_nim" || normalizedProv == "google_aistudio") {
            val cleanModel = normalizedModel.removePrefix("$normalizedProv/")
            return OpenCodeModelRef(
                providerID = "archcode-proxy",
                modelID = "$normalizedProv/$cleanModel"
            )
        }
        val directMatch = discoveredProviders.firstOrNull { it.id.equals(normalizedProv, ignoreCase = true) && it.available }
        if (directMatch != null) {
            return OpenCodeModelRef(
                providerID = directMatch.id,
                modelID = normalizedModel.removePrefix("${directMatch.id}/")
            )
        }
        val cleanModel = normalizedModel.removePrefix("$normalizedProv/")
        return OpenCodeModelRef(
            providerID = "archcode-proxy",
            modelID = "$normalizedProv/$cleanModel"
        )
    }

    suspend fun ensureSession(
        archCodeSessionId: String,
        title: String,
        directory: String
    ): Result<String> {
        val existing = sessionMap[archCodeSessionId]
        if (!existing.isNullOrBlank()) {
            val sessions = runtimeManager.client.listSessions(directory).getOrNull()
            if (sessions != null && sessions.any { it.id == existing }) {
                return Result.success(existing)
            }
        }
        val created = runtimeManager.client.createSession(title = title.take(40).ifBlank { "ArchCode Session" }, directory = directory)
        return created.map { ses ->
            sessionMap[archCodeSessionId] = ses.id
            ses.id
        }
    }

    suspend fun executeChatTurn(
        archCodeSessionId: String,
        sessionTitle: String,
        promptText: String,
        providerId: String,
        modelId: String,
        directory: String,
        onTextDelta: (String) -> Unit,
        onThinkingDelta: (String) -> Unit,
        onError: (String) -> Unit
    ): OpenCodeTurnOutcome {
        val state = runtimeManager.state.value
        if (state.status != OpenCodeConnectionStatus.HEALTHY) {
            val connectRes = runtimeManager.discoverAndConnectSuspend()
            if (connectRes.isFailure) {
                val msg = connectRes.exceptionOrNull()?.message
                    ?: "OpenCode server not reachable at ${state.baseUrl}."
                return OpenCodeTurnOutcome(
                    openCodeSessionId = "",
                    assistantText = "",
                    thinkingTrace = "",
                    toolCalls = emptyList(),
                    errorMessage = msg
                )
            }
        }

        val sesId = ensureSession(archCodeSessionId, sessionTitle, directory).getOrElse { err ->
            val msg = err.message ?: "Failed to create OpenCode session"
            onError(msg)
            return OpenCodeTurnOutcome(
                openCodeSessionId = "",
                assistantText = "",
                thinkingTrace = "",
                toolCalls = emptyList(),
                errorMessage = msg
            )
        }

        val discovered = runtimeManager.state.value.discoveredProviders
        val modelRef = mapModelRef(providerId, modelId, discovered)
        val priorMessageCount = runtimeManager.client.listMessages(sesId, directory).getOrNull()?.size ?: 0

        val textAccumulator = StringBuffer()
        val thinkingAccumulator = StringBuffer()
        val toolsSeen = Collections.synchronizedSet(linkedSetOf<String>())
        val doneSignal = CompletableDeferred<Unit>()
        val turnError = AtomicReference<String?>(null)
        lastStreamedTextByPart.clear()

        val sseJob: Job = scope.launch {
            try {
                runtimeManager.client.subscribeEvents(directory = directory).collect { ev ->
                    runtimeManager.handleIncomingEvent(ev)
                    val evSession = ev.sessionId
                    if (!evSession.isNullOrBlank() && evSession != sesId) return@collect

                    if (!ev.toolName.isNullOrBlank()) {
                        toolsSeen.add(ev.toolName)
                        val line = "[tool:${ev.toolName}] ${ev.toolStatus ?: "running"}\n"
                        thinkingAccumulator.append(line)
                        onThinkingDelta(line)
                    }
                    if (!ev.textDelta.isNullOrEmpty()) {
                        textAccumulator.append(ev.textDelta)
                        onTextDelta(ev.textDelta)
                    }
                    if (ev.errorMessage != null) {
                        turnError.set(ev.errorMessage)
                        doneSignal.complete(Unit)
                    }
                    if (ev.isSessionIdle) {
                        doneSignal.complete(Unit)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Handled by message/log polling reconciliation below
            }
        }

        var pollJob: Job? = null
        try {
            val admitRes = runtimeManager.client.sendPromptAsyncWithReceipt(
                sessionId = sesId,
                text = promptText,
                providerId = modelRef.providerID,
                modelId = modelRef.modelID,
                agent = "build",
                directory = directory
            )
            if (admitRes.isFailure) {
                val msg = admitRes.exceptionOrNull()?.message ?: "Prompt admission failed"
                onError(msg)
                return OpenCodeTurnOutcome(
                    openCodeSessionId = sesId,
                    assistantText = "",
                    thinkingTrace = thinkingAccumulator.toString(),
                    toolCalls = synchronized(toolsSeen) { toolsSeen.toList() },
                    errorMessage = msg
                )
            }

            // Wait for SSE completion or reconcile via experimental log + /message polling
            pollJob = scope.launch {
                var seqCursor = runtimeManager.state.value.lastLogSequence
                delay(800L)
                while (!doneSignal.isCompleted) {
                    val logRes = runtimeManager.client.fetchSessionLog(sesId, afterSeq = seqCursor, directory = directory).getOrNull()
                    if (logRes != null && logRes.supported) {
                        seqCursor = logRes.lastSeq
                        if (logRes.entries.any { it.eventType == "session.idle" || it.errorMessage != null }) {
                            doneSignal.complete(Unit)
                            break
                        }
                    }
                    val msgs = runtimeManager.client.listMessages(sesId, directory).getOrNull().orEmpty()
                    if (msgs.size > priorMessageCount) {
                        val lastAssistant = msgs.lastOrNull { it.role == "assistant" }
                        if (lastAssistant != null && lastAssistant.completed && lastAssistant.text.isNotBlank()) {
                            doneSignal.complete(Unit)
                            break
                        }
                    }
                    delay(750L)
                }
            }

            withTimeoutOrNull(180_000L) {
                doneSignal.await()
            }
        } finally {
            pollJob?.cancel()
            sseJob.cancel()
        }

        // Final authoritative retrieval from GET /api/session/{id}/message
        val finalMsgs = runtimeManager.client.listMessages(sesId, directory).getOrNull().orEmpty()
        val finalAssistant = if (finalMsgs.size > priorMessageCount) {
            finalMsgs.drop(priorMessageCount).lastOrNull { it.role == "assistant" }
        } else {
            finalMsgs.lastOrNull { it.role == "assistant" }
        }

        if (finalAssistant != null) {
            finalAssistant.toolCalls.forEach { toolsSeen.add(it) }
        }
        val snapshotTools = synchronized(toolsSeen) { toolsSeen.toList() }
        val finalText = finalAssistant?.text?.takeIf { it.isNotBlank() } ?: textAccumulator.toString()
        val finalThinking = buildString {
            append(thinkingAccumulator.toString())
            if (snapshotTools.isNotEmpty() && isEmpty()) {
                append("OpenCode tools executed: ${snapshotTools.joinToString(", ")}")
            }
        }.trim()

        return OpenCodeTurnOutcome(
            openCodeSessionId = sesId,
            assistantText = finalText,
            thinkingTrace = finalThinking,
            toolCalls = snapshotTools,
            errorMessage = turnError.get()
        )
    }

    suspend fun interruptActiveTurn(archCodeSessionId: String): Result<OpenCodeInterruptResult> {
        val openCodeSid = sessionMap[archCodeSessionId]
            ?: runtimeManager.state.value.activeSessionId
            ?: return Result.failure(IllegalStateException("No active OpenCode session to interrupt"))
        return runtimeManager.interruptSessionSuspend(openCodeSid)
    }
}
