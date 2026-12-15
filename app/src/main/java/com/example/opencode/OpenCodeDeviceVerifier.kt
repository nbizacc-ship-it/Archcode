package com.example.opencode

import com.example.computeruse.SafFileController
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class OpenCodeDeviceVerifier(
    private val client: OpenCodeClient,
    private val safController: SafFileController?,
    private val sharedWorkspacePathProvider: () -> String,
    private val interruptSessionAction: suspend (String) -> Result<OpenCodeInterruptResult>,
    private val resolvePermissionAction: suspend (OpenCodePermissionRequest, OpenCodePermissionReply) -> Result<Boolean>,
    private val reattachAfterRestartAction: suspend (String?) -> Result<String>,
    private val isSessionCancelled: (String) -> Boolean,
    private val markSessionActiveForTest: (String) -> Unit,
    private val providerMatrixProvider: () -> List<OpenCodeProviderMigrationItem>,
    private val sanitizeConfigProvider: () -> String,
    private val refreshCatalogsAction: suspend () -> Unit,
    private val onChecklistEvidence: (id: String, verified: Boolean, evidence: String) -> Unit
) {
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    suspend fun probeWorkspaceAccess(): Pair<Boolean, String> {
        val sharedPath = sharedWorkspacePathProvider()
        val safRoots = runCatching { safController?.getGrantedRootsOnce().orEmpty() }.getOrDefault(emptyList())
        val matchingSaf = safRoots.firstOrNull {
            it.label.contains("ArchCode", ignoreCase = true) ||
                it.label.contains("Documents", ignoreCase = true)
        } ?: safRoots.firstOrNull()

        val dir = File(sharedPath)
        val directWritable = runCatching {
            if (!dir.exists()) dir.mkdirs()
            val probe = File(dir, ".archcode_rw_probe")
            probe.writeText("ok")
            val readOk = probe.readText() == "ok"
            probe.delete()
            readOk
        }.getOrDefault(false)

        return when {
            directWritable && matchingSaf != null -> true to "Direct RW OK at $sharedPath + SAF root '${matchingSaf.label}'"
            directWritable -> true to "Direct RW OK at $sharedPath (SAF optional)"
            matchingSaf != null -> true to "SAF root '${matchingSaf.label}' granted (Termux uses ~/storage/shared/Documents/ArchCode)"
            else -> false to "Scoped storage blocks direct read on $sharedPath. Tap 'Grant SAF Folder' and select Documents/ArchCode (and run termux-setup-storage in Termux)."
        }
    }

    suspend fun verifyFileExistsInWorkspace(fileName: String, expectedToken: String): Pair<Boolean, String> {
        val sharedPath = sharedWorkspacePathProvider()
        val directFile = File(sharedPath, fileName)
        val directContent = runCatching {
            if (directFile.exists() && directFile.isFile) directFile.readText() else null
        }.getOrNull()
        if (directContent != null) {
            val matched = directContent.contains(expectedToken)
            return matched to "Direct read ${directFile.absolutePath} (${directFile.length()} bytes, tokenMatch=$matched)"
        }

        val safRoots = runCatching { safController?.getGrantedRootsOnce().orEmpty() }.getOrDefault(emptyList())
        for (root in safRoots) {
            val candidates = listOf("saf://${root.id}/$fileName", "saf://${root.id}/ArchCode/$fileName")
            for (target in candidates) {
                val raw = runCatching { safController?.readFile(target) }.getOrNull().orEmpty()
                val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
                if (ok) {
                    val content = (obj["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val size = (obj["size_bytes"] as? JsonPrimitive)?.longOrNull ?: content.length.toLong()
                    val matched = content.contains(expectedToken)
                    return matched to "SAF read $target ($size bytes, tokenMatch=$matched)"
                }
            }
        }
        return false to "File '$fileName' not readable from Android side yet ($sharedPath or SAF roots=${safRoots.size}). Grant SAF Documents/ArchCode to verify Termux-created files."
    }

    suspend fun runTest(
        testId: String,
        activeSessionId: String?,
        discoveredFlavor: OpenCodeContractReport
    ): DeviceVerificationTestResult {
        val started = System.currentTimeMillis()
        val now = timeFmt.format(Date())
        val baseVer = discoveredFlavor.reportedServerVersion

        fun elapsed() = System.currentTimeMillis() - started

        return when (testId) {
            "t1_runtime_auth" -> {
                val contractRes = client.discoverContract()
                if (contractRes.isFailure) {
                    val err = contractRes.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T1. Runtime Identity & Auth (/doc + /api/info)",
                        description = "Verify server reports pinned v2.3.2, OpenAPI /doc inspection, and Basic Auth enforcement.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "GET /doc, GET /api/info",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code
                            ?: if (err is OpenCodeClientException.Unauthorized) 401 else null,
                        sanitizedResponse = OpenCodeClient.sanitizeResponseText(err?.message.orEmpty()),
                        errorDetail = err?.message ?: "Runtime unreachable",
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val report = contractRes.getOrThrow()
                val versionMatches = report.reportedServerVersion == OpenCodePinnedRelease.OPENCODE_VERSION
                val receipt = report.authReceipt
                if (versionMatches) {
                    onChecklistEvidence("server_version", true, "Reported ${report.reportedServerVersion} (pinned ${OpenCodePinnedRelease.OPENCODE_VERSION})")
                    onChecklistEvidence("server_health", true, "Verified via ${receipt?.route ?: "/api/info"}")
                }
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T1. Runtime Identity & Auth (/doc + /api/info)",
                    description = "Verify server reports pinned v2.3.2, OpenAPI /doc inspection, and Basic Auth enforcement.",
                    status = if (versionMatches && report.supportsApiInfo) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = report.reportedServerVersion,
                    apiRoute = receipt?.route ?: "GET /api/info",
                    httpStatus = receipt?.httpStatus ?: 200,
                    sanitizedResponse = receipt?.sanitizedBody ?: "flavor=${report.flavor.label}, paths=${report.discoveredPaths.size}",
                    relevantEvents = listOf(
                        "flavor=${report.flavor.label}",
                        "openApi=${report.openApiSpecVersion ?: "none"}",
                        "interruptInDoc=${report.supportsInterrupt}",
                        "expLogInDoc=${report.supportsExperimentalSessionLog}"
                    ),
                    errorDetail = if (!versionMatches) "Reported version '${report.reportedServerVersion}' != pinned '${OpenCodePinnedRelease.OPENCODE_VERSION}'" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t2_workspace_session" -> {
                val (wsOk, wsDetail) = probeWorkspaceAccess()
                val targetDir = sharedWorkspacePathProvider()
                val sessionRes = client.createSessionWithReceipt(title = "ArchCode 1C.2 Verify", directory = targetDir)
                if (sessionRes.isFailure) {
                    val err = sessionRes.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T2. Session Create & Shared Workspace Access",
                        description = "Verify shared Documents/ArchCode directory is accessible and create a bound session.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "POST /api/session",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code,
                        sanitizedResponse = OpenCodeClient.sanitizeResponseText(err?.message.orEmpty()),
                        fileOperationResult = wsDetail,
                        errorDetail = err?.message,
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val (session, receipt) = sessionRes.getOrThrow()
                markSessionActiveForTest(session.id)
                onChecklistEvidence("session_create", true, "Session ${session.id} (${receipt.httpStatus})")
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T2. Session Create & Shared Workspace Access",
                    description = "Verify shared Documents/ArchCode directory is accessible and create a bound session.",
                    status = if (wsOk && session.id.isNotBlank()) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = receipt.route,
                    httpStatus = receipt.httpStatus,
                    sanitizedResponse = receipt.sanitizedBody,
                    sessionId = session.id,
                    fileOperationResult = "$wsDetail | session.directory=${session.directory}",
                    errorDetail = if (!wsOk) wsDetail else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t3_prompt_lifecycle" -> {
                val sid = ensureSession(activeSessionId)
                    ?: return failedNoSession(testId, "T3. Separate Admission, Completion & Retrieval", baseVer, now, elapsed())
                val nonce = (System.currentTimeMillis() % 100000L).toString()
                val admissionRes = client.sendPromptAsyncWithReceipt(
                    sessionId = sid,
                    text = "Reply concisely with exact text: ARCHCODE_PING_$nonce (do not run destructive commands)."
                )
                if (admissionRes.isFailure) {
                    val err = admissionRes.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T3. Separate Admission, Completion & Retrieval",
                        description = "Verify POST /api/session/{id}/prompt admission, completion wait, and GET /message separately.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "POST /api/session/$sid/prompt",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code,
                        sanitizedResponse = OpenCodeClient.sanitizeResponseText(err?.message.orEmpty()),
                        sessionId = sid,
                        errorDetail = "Admission failed: ${err?.message}",
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val admitReceipt = admissionRes.getOrThrow()
                val completionResult = awaitAssistantCompletion(sid, timeoutMs = 20_000L)
                val msgRes = client.listMessagesWithReceipt(sid)
                val (msgs, msgReceipt) = msgRes.getOrElse { emptyList<OpenCodeMessageSummary>() to null }
                val lastAssistant = msgs.lastOrNull { it.role == "assistant" }
                val passed = completionResult.completed && lastAssistant != null && lastAssistant.text.isNotBlank()
                if (passed) {
                    onChecklistEvidence("model_response", true, "Admit ${admitReceipt.httpStatus} + Retrieve ${msgReceipt?.httpStatus}")
                }
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T3. Separate Admission, Completion & Retrieval",
                    description = "Verify POST /api/session/{id}/prompt admission, completion wait, and GET /message separately.",
                    status = if (passed) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = "${admitReceipt.route} (${admitReceipt.httpStatus}) -> ${msgReceipt?.route ?: "GET /message"} (${msgReceipt?.httpStatus ?: "?"})",
                    httpStatus = msgReceipt?.httpStatus ?: admitReceipt.httpStatus,
                    sanitizedResponse = OpenCodeClient.sanitizeResponseText(lastAssistant?.text ?: admitReceipt.sanitizedBody),
                    sessionId = sid,
                    relevantEvents = listOf(
                        "1. Admission: ${admitReceipt.route} HTTP ${admitReceipt.httpStatus}",
                        "2. Completion: ${completionResult.via}",
                        "3. Retrieval: ${msgReceipt?.route ?: "failed"} msgs=${msgs.size}"
                    ),
                    errorDetail = if (!passed) "Timed out or empty assistant response after admission (${completionResult.via})" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t4_e2e_file_tool" -> {
                val sid = ensureSession(activeSessionId)
                    ?: return failedNoSession(testId, "T4. End-to-End Agent File Create & Readback", baseVer, now, elapsed())
                val nonce = (System.currentTimeMillis() % 1_000_000L).toString()
                val fileName = "archcode_verify_$nonce.txt"
                val expectedToken = "ARCHCODE_VERIFY_$nonce"
                val prompt = "Create a file named $fileName in the current workspace directory with exact contents '$expectedToken', then read $fileName back and include its exact contents in your response."

                val admitRes = client.sendPromptAsyncWithReceipt(sid, prompt)
                if (admitRes.isFailure) {
                    val err = admitRes.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T4. End-to-End Agent File Create & Readback",
                        description = "Ask OpenCode agent tools to create and read a real nonce file inside shared workspace.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "POST /api/session/$sid/prompt",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code,
                        sessionId = sid,
                        errorDetail = err?.message,
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val admit = admitRes.getOrThrow()
                val completion = awaitAssistantCompletion(sid, timeoutMs = 30_000L)
                val msgRes = client.listMessagesWithReceipt(sid)
                val (msgs, msgReceipt) = msgRes.getOrElse { emptyList<OpenCodeMessageSummary>() to null }
                val assistant = msgs.lastOrNull { it.role == "assistant" }
                val toolsSeen = msgs.flatMap { it.toolCalls }.distinct()
                val modelReadBackOk = assistant?.text?.contains(expectedToken) == true
                val (androidReadOk, fileEvidence) = verifyFileExistsInWorkspace(fileName, expectedToken)

                if (toolsSeen.isNotEmpty()) {
                    onChecklistEvidence("tool_event", true, "Tools observed: ${toolsSeen.joinToString()}")
                }
                val passed = androidReadOk && (modelReadBackOk || toolsSeen.isNotEmpty())
                if (passed) {
                    onChecklistEvidence("workspace_file", true, fileEvidence)
                }

                DeviceVerificationTestResult(
                    id = testId,
                    title = "T4. End-to-End Agent File Create & Readback",
                    description = "Ask OpenCode agent tools to create and read a real nonce file inside shared workspace.",
                    status = if (passed) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = "${admit.route} -> ${msgReceipt?.route ?: "GET /message"}",
                    httpStatus = msgReceipt?.httpStatus ?: admit.httpStatus,
                    sanitizedResponse = OpenCodeClient.sanitizeResponseText(assistant?.text ?: "no assistant message"),
                    sessionId = sid,
                    relevantEvents = listOf(
                        "completion=${completion.via}",
                        "tools=${toolsSeen.ifEmpty { listOf("none") }.joinToString()}",
                        "assistantTokenMatch=$modelReadBackOk"
                    ),
                    fileOperationResult = fileEvidence,
                    errorDetail = if (!passed) "File verification incomplete: $fileEvidence (assistantTokenMatch=$modelReadBackOk)" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t5_event_recovery" -> {
                val sid = ensureSession(activeSessionId)
                    ?: return failedNoSession(testId, "T5. Durable Session Log & Sequence Resync", baseVer, now, elapsed())
                val firstPage = client.fetchSessionLog(sid, afterSeq = 0L, limit = 50)
                if (firstPage.isFailure) {
                    val err = firstPage.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T5. Durable Session Log & Sequence Resync",
                        description = "Probe GET /api/experimental/session/{id}/log in v2.3.2 and verify sequence resync fallback.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "GET /api/experimental/session/$sid/log",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code,
                        sessionId = sid,
                        errorDetail = err?.message,
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val page1 = firstPage.getOrThrow()
                if (!page1.supported) {
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T5. Durable Session Log & Sequence Resync",
                        description = "Probe GET /api/experimental/session/{id}/log in v2.3.2 and verify sequence resync fallback.",
                        status = DeviceVerificationStatus.UNSUPPORTED,
                        runtimeVersion = baseVer,
                        apiRoute = page1.routeUsed,
                        httpStatus = page1.httpStatus,
                        sanitizedResponse = page1.sanitizedBody.ifBlank { "HTTP ${page1.httpStatus} (not exposed in pinned v$baseVer)" },
                        sessionId = sid,
                        relevantEvents = listOf(
                            "experimental_log=unsupported(HTTP ${page1.httpStatus})",
                            "fallback=GET /api/session/$sid/message + GET /api/permission/request"
                        ),
                        errorDetail = "Pinned runtime returned HTTP ${page1.httpStatus} on /api/experimental/session/{id}/log; do not depend on Last-Event-ID replay.",
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val afterCursor = page1.lastSeq
                val deltaPage = client.fetchSessionLog(sid, afterSeq = afterCursor, limit = 50).getOrNull()
                val monotonicOk = deltaPage != null && deltaPage.entries.all { it.seq > afterCursor }
                onChecklistEvidence("event_stream", monotonicOk, "Experimental log active (seq=$afterCursor, delta=${deltaPage?.entries?.size ?: 0})")
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T5. Durable Session Log & Sequence Resync",
                    description = "Probe GET /api/experimental/session/{id}/log in v2.3.2 and verify sequence resync fallback.",
                    status = if (monotonicOk) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = page1.routeUsed,
                    httpStatus = page1.httpStatus,
                    sanitizedResponse = page1.sanitizedBody,
                    sessionId = sid,
                    relevantEvents = listOf(
                        "initialEntries=${page1.entries.size}",
                        "lastSeq=$afterCursor",
                        "deltaAfterCursor=${deltaPage?.entries?.size ?: -1}"
                    ),
                    errorDetail = if (!monotonicOk) "Sequence cursor did not filter entries strictly > $afterCursor" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t6_interrupt_guard" -> {
                val sid = ensureSession(activeSessionId)
                    ?: return failedNoSession(testId, "T6. V2 /interrupt (Idle + Active) & Cancel Guard", baseVer, now, elapsed())
                val idleRes = interruptSessionAction(sid)
                if (idleRes.isFailure) {
                    val err = idleRes.exceptionOrNull()
                    return DeviceVerificationTestResult(
                        id = testId,
                        title = "T6. V2 /interrupt (Idle + Active) & Cancel Guard",
                        description = "Verify POST /api/session/{id}/interrupt idle response and block late post-cancel permissions.",
                        status = DeviceVerificationStatus.FAIL,
                        runtimeVersion = baseVer,
                        apiRoute = "POST /api/session/$sid/interrupt",
                        httpStatus = (err as? OpenCodeClientException.HttpFailure)?.code,
                        sanitizedResponse = OpenCodeClient.sanitizeResponseText(err?.message.orEmpty()),
                        sessionId = sid,
                        errorDetail = err?.message,
                        executedAt = now,
                        durationMs = elapsed()
                    )
                }
                val interruptResult = idleRes.getOrThrow()
                val latePerm = OpenCodePermissionRequest(
                    requestId = "perm_post_cancel_guard_check",
                    sessionId = sid,
                    permission = "shell",
                    patterns = listOf("echo should_not_execute"),
                    summary = "shell (post-cancel guard)"
                )
                val guardBlocked = resolvePermissionAction(latePerm, OpenCodePermissionReply.ONCE).isFailure && isSessionCancelled(sid)
                if (guardBlocked) {
                    onChecklistEvidence(
                        "interrupt_turn",
                        true,
                        "${interruptResult.routeUsed} HTTP ${interruptResult.httpStatus} (interrupted=${interruptResult.interrupted}) + cancel guard blocked"
                    )
                }
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T6. V2 /interrupt (Idle + Active) & Cancel Guard",
                    description = "Verify POST /api/session/{id}/interrupt idle response and block late post-cancel permissions.",
                    status = if (guardBlocked) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = interruptResult.routeUsed,
                    httpStatus = interruptResult.httpStatus,
                    sanitizedResponse = interruptResult.sanitizedBody.ifBlank { "interrupted=${interruptResult.interrupted}" },
                    sessionId = sid,
                    relevantEvents = listOf(
                        "idleOrActiveBody=${interruptResult.sanitizedBody}",
                        "wasIdle=${interruptResult.wasIdle}",
                        "latePermissionBlockedLocally=$guardBlocked"
                    ),
                    errorDetail = if (!guardBlocked) "Cancel permission guard failed to block late approval!" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t7_restart_idempotency" -> {
                val sid = ensureSession(activeSessionId)
                    ?: return failedNoSession(testId, "T7. Restart Reattach (No Duplicate Sessions/Tasks)", baseVer, now, elapsed())
                val beforeSessions = client.listSessionsWithReceipt().getOrNull()?.first.orEmpty()
                val beforeMsgs = client.listMessagesWithReceipt(sid).getOrNull()?.first.orEmpty()
                val reattachRes = reattachAfterRestartAction(sid)
                val afterSessionsReceipt = client.listSessionsWithReceipt()
                val afterSessions = afterSessionsReceipt.getOrNull()?.first.orEmpty()
                val afterMsgs = client.listMessagesWithReceipt(sid).getOrNull()?.first.orEmpty()
                val noDuplicates = afterSessions.size <= beforeSessions.size && afterMsgs.size == beforeMsgs.size
                val passed = reattachRes.isSuccess && noDuplicates
                if (passed) {
                    onChecklistEvidence(
                        "restart_reconnect",
                        true,
                        "Reattached without duplicates (sessions=${afterSessions.size}, msgs=${afterMsgs.size})"
                    )
                }
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T7. Restart Reattach (No Duplicate Sessions/Tasks)",
                    description = "Verify reconnect/reattach after restart creates 0 duplicate sessions or prompt retries.",
                    status = if (passed) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = afterSessionsReceipt.getOrNull()?.second?.route ?: "GET /api/session",
                    httpStatus = afterSessionsReceipt.getOrNull()?.second?.httpStatus,
                    sanitizedResponse = reattachRes.getOrElse { it.message ?: "Reattach failed" },
                    sessionId = sid,
                    relevantEvents = listOf(
                        "sessionsBefore=${beforeSessions.size}",
                        "sessionsAfter=${afterSessions.size}",
                        "messagesBefore=${beforeMsgs.size}",
                        "messagesAfter=${afterMsgs.size}"
                    ),
                    errorDetail = if (!passed) reattachRes.exceptionOrNull()?.message ?: "Duplicate sessions or messages detected" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            "t8_providers_matrix" -> {
                refreshCatalogsAction()
                val provReceipt = client.listProvidersWithReceipt()
                val modelReceipt = client.listModelsWithReceipt()
                val agentReceipt = client.listAgentsWithReceipt()
                val matrix = providerMatrixProvider()
                val sanitizedJson = sanitizeConfigProvider()
                val zeroKeyOk = matrix.any { it.id == "pollinations" && it.zeroKeyPreserved } &&
                    matrix.any { it.id == "sandbox_gemini" && it.zeroKeyPreserved }
                val noLeak = !sanitizedJson.contains("nvapi-") && !sanitizedJson.contains("AIza") && !sanitizedJson.contains("gsk_")
                val liveOk = provReceipt.isSuccess && agentReceipt.isSuccess
                val passed = zeroKeyOk && noLeak && liveOk
                DeviceVerificationTestResult(
                    id = testId,
                    title = "T8. Zero-Key & Provider Preservation Matrix",
                    description = "Verify Pollinations/Gemini zero-key and BYOK configs remain intact alongside /api/provider.",
                    status = if (passed) DeviceVerificationStatus.PASS else DeviceVerificationStatus.FAIL,
                    runtimeVersion = baseVer,
                    apiRoute = provReceipt.getOrNull()?.second?.route ?: "GET /api/provider",
                    httpStatus = provReceipt.getOrNull()?.second?.httpStatus
                        ?: (provReceipt.exceptionOrNull() as? OpenCodeClientException.HttpFailure)?.code,
                    sanitizedResponse = "archCodeProviders=${matrix.size}, liveProviders=${provReceipt.getOrNull()?.first?.size ?: 0}, liveModels=${modelReceipt.getOrNull()?.first?.size ?: 0}, liveAgents=${agentReceipt.getOrNull()?.first?.size ?: 0}",
                    relevantEvents = listOf(
                        "zeroKeyPreserved=$zeroKeyOk",
                        "sanitizedConfigNoSecrets=$noLeak",
                        "agents=${agentReceipt.getOrNull()?.first?.joinToString { it.id } ?: "error"}"
                    ),
                    errorDetail = if (!passed) provReceipt.exceptionOrNull()?.message ?: "Provider matrix verification incomplete" else null,
                    executedAt = now,
                    durationMs = elapsed()
                )
            }

            else -> DeviceVerificationTestResult(
                id = testId,
                title = testId,
                description = "Unknown verification test",
                status = DeviceVerificationStatus.FAIL,
                errorDetail = "Unknown test id '$testId'",
                executedAt = now,
                durationMs = elapsed()
            )
        }
    }

    private suspend fun ensureSession(existingId: String?): String? {
        if (!existingId.isNullOrBlank()) return existingId
        val created = client.createSession(
            title = "ArchCode 1C.2 Verify",
            directory = sharedWorkspacePathProvider()
        ).getOrNull() ?: return null
        markSessionActiveForTest(created.id)
        return created.id
    }

    private fun failedNoSession(
        testId: String,
        title: String,
        runtimeVersion: String,
        now: String,
        elapsedMs: Long
    ) = DeviceVerificationTestResult(
        id = testId,
        title = title,
        description = "",
        status = DeviceVerificationStatus.FAIL,
        runtimeVersion = runtimeVersion,
        apiRoute = "POST /api/session",
        errorDetail = "Could not create or reuse an active OpenCode session.",
        executedAt = now,
        durationMs = elapsedMs
    )

    private data class CompletionWaitResult(val completed: Boolean, val via: String)

    private suspend fun awaitAssistantCompletion(sessionId: String, timeoutMs: Long): CompletionWaitResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        var seqCursor = 0L
        while (System.currentTimeMillis() < deadline) {
            val logRes = client.fetchSessionLog(sessionId, afterSeq = seqCursor, limit = 50).getOrNull()
            if (logRes != null && logRes.supported) {
                seqCursor = logRes.lastSeq
                if (logRes.entries.any { it.eventType == "session.idle" || it.errorMessage != null }) {
                    return CompletionWaitResult(true, "GET /api/experimental/session/$sessionId/log (seq=$seqCursor)")
                }
            }
            val msgs = client.listMessages(sessionId).getOrNull().orEmpty()
            val assistant = msgs.lastOrNull { it.role == "assistant" }
            if (assistant != null && assistant.completed && assistant.text.isNotBlank()) {
                return CompletionWaitResult(true, "GET /api/session/$sessionId/message (completed=true)")
            }
            delay(650L)
        }
        return CompletionWaitResult(false, "timeout after ${timeoutMs}ms")
    }
}
