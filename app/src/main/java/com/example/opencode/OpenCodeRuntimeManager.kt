package com.example.opencode

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.agent.AgentConfig
import com.example.computeruse.SafFileController
import com.example.computeruse.SafetyPolicyManager
import com.example.data.local.ProviderConfigEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class OpenCodeRuntimeManager(
    private val context: Context? = null,
    initialBaseUrl: String = OpenCodePinnedRelease.DEFAULT_LOCAL_BASE_URL,
    private val safController: SafFileController? = context?.let { SafFileController(it) }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var serverPassword: String = ""
    private var sseJob: Job? = null
    private var healthPollJob: Job? = null
    private var suiteJob: Job? = null
    @Volatile private var lastEventId: String? = null
    @Volatile private var sawSseDisconnect: Boolean = false
    @Volatile private var configuredProviders: List<ProviderConfigEntity> = emptyList()

    private val cancelledSessionIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val seenEventKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val inFlightPromptNonces: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _state = MutableStateFlow(
        OpenCodeRuntimeState(
            baseUrl = initialBaseUrl,
            providerMigrationMatrix = OpenCodeProviderMatrix.buildMigrationMatrix(emptyList()),
            sanitizedOpenCodeConfigJson = OpenCodeProviderMatrix.buildSanitizedOpenCodeConfig(emptyList())
        )
    )
    val state: StateFlow<OpenCodeRuntimeState> = _state.asStateFlow()

    val client = OpenCodeClient(
        baseUrlProvider = { _state.value.baseUrl },
        usernameProvider = { OpenCodePinnedRelease.DEFAULT_SERVER_USERNAME },
        passwordProvider = { serverPassword }
    )

    private val verifier = OpenCodeDeviceVerifier(
        client = client,
        safController = safController,
        sharedWorkspacePathProvider = { _state.value.termuxCheck.sharedWorkspacePath },
        interruptSessionAction = { sid -> interruptSessionSuspend(sid) },
        resolvePermissionAction = { req, reply -> resolvePermissionSuspend(req, reply) },
        reattachAfterRestartAction = { expectedSid -> reattachAfterRestartSuspend(expectedSid) },
        isSessionCancelled = { sid -> sid in cancelledSessionIds },
        markSessionActiveForTest = { sid ->
            cancelledSessionIds.remove(sid)
            _state.update { it.copy(activeSessionId = sid, lastError = null) }
        },
        providerMatrixProvider = { _state.value.providerMigrationMatrix },
        sanitizeConfigProvider = { _state.value.sanitizedOpenCodeConfigJson },
        refreshCatalogsAction = { refreshCatalogsSuspend() },
        onChecklistEvidence = { id, ok, ev -> markChecklist(id, ok, ev) }
    )

    init {
        if (context != null) {
            refreshTermuxDiagnostics()
        }
    }

    fun updateConfiguredProviders(providers: List<ProviderConfigEntity>) {
        configuredProviders = providers
        val matrix = OpenCodeProviderMatrix.buildMigrationMatrix(providers, _state.value.discoveredProviders)
        val configJson = OpenCodeProviderMatrix.buildSanitizedOpenCodeConfig(providers)
        _state.update {
            it.copy(
                providerMigrationMatrix = matrix,
                sanitizedOpenCodeConfigJson = configJson
            )
        }
    }

    fun setRuntimeMode(mode: RuntimeMode, remoteUrl: String? = null) {
        val nextUrl = when (mode) {
            RuntimeMode.LEGACY_ARCHCODE -> OpenCodePinnedRelease.DEFAULT_LOCAL_BASE_URL
            RuntimeMode.OPENCODE_LOCAL -> OpenCodePinnedRelease.DEFAULT_LOCAL_BASE_URL
            RuntimeMode.OPENCODE_REMOTE -> remoteUrl?.trim()?.ifBlank { _state.value.baseUrl }
                ?: _state.value.baseUrl
        }
        _state.update {
            it.copy(
                runtimeMode = mode,
                baseUrl = nextUrl,
                lastError = null
            )
        }
        if (mode == RuntimeMode.LEGACY_ARCHCODE) {
            disconnect()
        }
    }

    fun setRemoteUrl(url: String) {
        if (_state.value.runtimeMode != RuntimeMode.OPENCODE_REMOTE) return
        _state.update { it.copy(baseUrl = url.trim(), lastError = null) }
    }

    fun setServerPassword(password: String) {
        serverPassword = password
        _state.update { it.copy(hasServerPassword = password.isNotEmpty(), lastError = null) }
    }

    fun refreshTermuxDiagnostics() {
        val ctx = context ?: return
        val pm = ctx.packageManager
        val termuxInstalled = runCatching {
            pm.getPackageInfo("com.termux", 0)
            true
        }.getOrDefault(false)

        val permGranted = ContextCompat.checkSelfPermission(
            ctx,
            TERMUX_RUN_COMMAND_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED

        _state.update {
            it.copy(
                termuxCheck = TermuxEnvironmentCheck(
                    termuxInstalled = termuxInstalled,
                    runCommandPermissionDeclared = true,
                    runCommandPermissionGranted = permGranted
                )
            )
        }
        scope.launch {
            val (ok, detail) = verifier.probeWorkspaceAccess()
            _state.update { it.copy(sharedWorkspaceAccessible = ok, sharedWorkspaceDetail = detail) }
        }
    }

    suspend fun syncWorkspaceConfigSuspend(
        providers: List<ProviderConfigEntity>,
        agentConfig: AgentConfig,
        proxyPort: Int
    ): OpenCodeWorkspaceSyncResult {
        val sharedPath = _state.value.termuxCheck.sharedWorkspacePath
        val result = OpenCodeWorkspaceSync.syncToSharedWorkspace(
            sharedPath = sharedPath,
            safController = safController,
            providers = providers,
            agentConfig = agentConfig,
            proxyPort = proxyPort
        )
        _state.update {
            it.copy(
                sharedWorkspaceAccessible = if (result.ok) true else it.sharedWorkspaceAccessible,
                workspaceSyncDetail = result.detail
            )
        }
        appendLog("workspace.sync", result.detail, isError = !result.ok)
        return result
    }

    fun syncWorkspaceConfig(
        providers: List<ProviderConfigEntity>,
        agentConfig: AgentConfig,
        proxyPort: Int,
        onComplete: (OpenCodeWorkspaceSyncResult) -> Unit = {}
    ) {
        scope.launch {
            val res = syncWorkspaceConfigSuspend(providers, agentConfig, proxyPort)
            onComplete(res)
        }
    }

    fun isLegacyTaskBlockingOpenCode(): Boolean = SafetyPolicyManager.state.value.isTaskRunning

    fun buildNativeBionicSetupCommand(): String {
        val pwPart = if (serverPassword.isNotEmpty()) {
            "export OPENCODE_SERVER_PASSWORD=\"$serverPassword\"\n"
        } else {
            "export OPENCODE_SERVER_PASSWORD=\"change-me-local\"\n"
        }
        return """
            # Pinned OpenCode V2 ${OpenCodePinnedRelease.OPENCODE_VERSION} Native Bionic (${OpenCodePinnedRelease.TERMUX_BIONIC_REPO} ${OpenCodePinnedRelease.TERMUX_BIONIC_BATCH_TAG})
            # Expected deb: ${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME} (${OpenCodePinnedRelease.TERMUX_PACKAGE_ARCH})
            # SHA-256: ${OpenCodePinnedRelease.TERMUX_PACKAGE_SHA256}
            pkg update -y && pkg install -y curl ripgrep git
            curl -fsSL -o ${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME} https://github.com/${OpenCodePinnedRelease.TERMUX_BIONIC_REPO}/releases/download/${OpenCodePinnedRelease.TERMUX_BIONIC_BATCH_TAG}/${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME}
            echo "${OpenCodePinnedRelease.TERMUX_PACKAGE_SHA256}  ${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME}" | sha256sum -c -
            dpkg -i ${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME}
            termux-setup-storage
            mkdir -p ~/storage/shared/Documents/ArchCode
            cd ~/storage/shared/Documents/ArchCode
            ${pwPart}opencode --version
            opencode serve --hostname ${OpenCodePinnedRelease.DEFAULT_HOST} --port ${OpenCodePinnedRelease.DEFAULT_PORT}
        """.trimIndent()
    }

    fun buildProotFallbackSetupCommand(): String {
        val pwPart = if (serverPassword.isNotEmpty()) {
            "export OPENCODE_SERVER_PASSWORD=\"$serverPassword\"\n"
        } else {
            "export OPENCODE_SERVER_PASSWORD=\"change-me-local\"\n"
        }
        return """
            # Fallback PRoot setup pinned to exact matching version (${OpenCodePinnedRelease.PINNED_NPM_CLI_PACKAGE}, tag ${OpenCodePinnedRelease.UPSTREAM_SOURCE_TAG})
            pkg update -y && pkg install -y proot-distro
            proot-distro install ubuntu
            proot-distro login ubuntu -- bash -lc '
              apt update && apt install -y curl git nodejs npm ripgrep &&
              npm install -g ${OpenCodePinnedRelease.PINNED_NPM_CLI_PACKAGE} &&
              mkdir -p /root/workspace && cd /root/workspace &&
              ${pwPart}opencode --version &&
              opencode serve --hostname ${OpenCodePinnedRelease.DEFAULT_HOST} --port ${OpenCodePinnedRelease.DEFAULT_PORT}
            '
        """.trimIndent()
    }

    fun launchTermuxServe(): Result<String> {
        val ctx = context ?: return Result.failure(IllegalStateException("Android Context unavailable"))
        refreshTermuxDiagnostics()
        val diag = _state.value.termuxCheck
        if (!diag.termuxInstalled) {
            val msg = "Termux (F-Droid / GitHub release) is not installed on this device."
            _state.update { it.copy(status = OpenCodeConnectionStatus.ERROR, lastError = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        if (!diag.runCommandPermissionGranted) {
            val msg = "Grant 'com.termux.permission.RUN_COMMAND' in Android Settings -> Apps -> ArchCode -> Permissions -> Additional permissions, and set allow-external-apps=true in ~/.termux/termux.properties."
            _state.update { it.copy(status = OpenCodeConnectionStatus.ERROR, lastError = msg) }
            return Result.failure(SecurityException(msg))
        }

        return runCatching {
            val serveArgs = buildString {
                if (serverPassword.isNotEmpty()) {
                    append("OPENCODE_SERVER_PASSWORD='")
                    append(serverPassword.replace("'", "'\\''"))
                    append("' ")
                }
                append("opencode serve --hostname ${OpenCodePinnedRelease.DEFAULT_HOST} --port ${OpenCodePinnedRelease.DEFAULT_PORT}")
            }
            val intent = Intent().apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                action = "com.termux.RUN_COMMAND"
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", serveArgs))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            }
            ctx.startService(intent)
            _state.update {
                it.copy(
                    status = OpenCodeConnectionStatus.LAUNCHING_TERMUX,
                    lastError = null
                )
            }
            appendLog("termux.launch", "Sent RUN_COMMAND to start opencode serve on 127.0.0.1:4096")
            connectWithPolling()
            "Sent Termux RUN_COMMAND; polling 127.0.0.1:4096/api/info"
        }.onFailure { err ->
            val msg = "Termux launch failed: ${err.message ?: err.javaClass.simpleName}. Verify allow-external-apps=true in ~/.termux/termux.properties."
            _state.update { it.copy(status = OpenCodeConnectionStatus.ERROR, lastError = msg) }
            appendLog("termux.error", msg, isError = true)
        }
    }

    fun probeHealthOnce() {
        if (_state.value.runtimeMode == RuntimeMode.OPENCODE_LOCAL && !OpenCodeClient.isLoopbackUrl(_state.value.baseUrl)) {
            _state.update {
                it.copy(
                    status = OpenCodeConnectionStatus.ERROR,
                    lastError = "Local mode refuses non-loopback URL (${it.baseUrl})."
                )
            }
            return
        }
        scope.launch {
            discoverAndConnectSuspend()
        }
    }

    suspend fun discoverAndConnectSuspend(): Result<OpenCodeContractReport> {
        _state.update { it.copy(status = OpenCodeConnectionStatus.CONNECTING, lastError = null) }
        val contractResult = client.discoverContract()
        return contractResult.onSuccess { report ->
            val reportedVer = report.reportedServerVersion
            val isHealthy = report.supportsApiInfo || report.supportsGlobalHealth
            _state.update {
                it.copy(
                    status = if (isHealthy) OpenCodeConnectionStatus.HEALTHY else OpenCodeConnectionStatus.DEGRADED,
                    serverVersion = reportedVer,
                    contractReport = report,
                    supportsExperimentalLog = if (report.supportsExperimentalSessionLog) true else it.supportsExperimentalLog,
                    lastError = null
                )
            }
            appendLog(
                "contract.discovered",
                "flavor=${report.flavor.label} ver=$reportedVer interrupt=${report.supportsInterrupt} expLog=${report.supportsExperimentalSessionLog}"
            )
            if (isHealthy) {
                markChecklist("server_version", true, "Reported v$reportedVer (pinned ${OpenCodePinnedRelease.OPENCODE_VERSION})")
                markChecklist("server_health", true, "Verified via ${report.authReceipt?.route ?: "/api/info"}")
                if (serverPassword.isNotEmpty()) {
                    markChecklist("auth_connectivity", true, "Basic Auth accepted by server")
                }
                refreshCatalogsSuspend()
                ensureEventSubscription()
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    status = OpenCodeConnectionStatus.ERROR,
                    lastError = err.message ?: "Contract discovery failed"
                )
            }
            appendLog("contract.error", err.message ?: "Discovery failed", isError = true)
        }
    }

    private suspend fun refreshCatalogsSuspend() {
        client.listProviders().onSuccess { providers ->
            val matrix = OpenCodeProviderMatrix.buildMigrationMatrix(configuredProviders, providers)
            _state.update { it.copy(discoveredProviders = providers, providerMigrationMatrix = matrix) }
            appendLog("providers", "Discovered ${providers.size} providers")
        }
        client.listModels().onSuccess { models ->
            _state.update { it.copy(discoveredModels = models) }
            appendLog("models", "Discovered ${models.size} models")
        }
        client.listAgents().onSuccess { agents ->
            _state.update { it.copy(discoveredAgents = agents) }
            appendLog("agents", "Discovered ${agents.size} agents")
        }
    }

    fun connectWithPolling(maxAttempts: Int = 8) {
        healthPollJob?.cancel()
        healthPollJob = scope.launch {
            _state.update { it.copy(status = OpenCodeConnectionStatus.CONNECTING, lastError = null) }
            var lastFailure: Throwable? = null
            repeat(maxAttempts) { attempt ->
                val res = discoverAndConnectSuspend()
                if (res.isSuccess) {
                    appendLog("connect", "Connected on attempt ${attempt + 1}")
                    return@launch
                }
                lastFailure = res.exceptionOrNull()
                delay(750L * (attempt + 1).coerceAtMost(4))
            }
            val errText = lastFailure?.message ?: "Timed out waiting for OpenCode health endpoint"
            _state.update { it.copy(status = OpenCodeConnectionStatus.ERROR, lastError = errText) }
            appendLog("connect.timeout", errText, isError = true)
        }
    }

    fun createVerificationSession(title: String = "ArchCode Phase 1C.2 Verify", directory: String? = null) {
        if (isLegacyTaskBlockingOpenCode()) {
            _state.update { it.copy(lastError = "Legacy ArchCode task is active. Stop it before starting an OpenCode session.") }
            return
        }
        scope.launch {
            createVerificationSessionSuspend(title, directory)
        }
    }

    suspend fun createVerificationSessionSuspend(
        title: String = "ArchCode Phase 1C.2 Verify",
        directory: String? = null
    ): Result<OpenCodeSession> {
        val targetDir = directory ?: _state.value.termuxCheck.sharedWorkspacePath
        return client.createSession(title = title, directory = targetDir)
            .onSuccess { session ->
                cancelledSessionIds.remove(session.id)
                _state.update {
                    it.copy(
                        activeSessionId = session.id,
                        lastLogSequence = 0L,
                        lastError = null
                    )
                }
                appendLog("session.created", "id=${session.id} dir=${session.directory}")
                markChecklist("session_create", true, "Created session ${session.id}")
                ensureEventSubscription()
            }
            .onFailure { err ->
                _state.update { it.copy(lastError = err.message) }
                appendLog("session.error", err.message ?: "Session create failed", isError = true)
            }
    }

    fun sendVerificationPrompt(prompt: String, providerId: String? = null, modelId: String? = null) {
        if (isLegacyTaskBlockingOpenCode()) {
            _state.update { it.copy(lastError = "Legacy ArchCode task is running. Only one engine may run at a time.") }
            return
        }
        val sessionId = _state.value.activeSessionId
        if (sessionId.isNullOrBlank()) {
            _state.update { it.copy(lastError = "Create an OpenCode session first.") }
            return
        }
        scope.launch {
            sendVerificationPromptSuspend(sessionId, prompt, providerId, modelId)
        }
    }

    suspend fun sendVerificationPromptSuspend(
        sessionId: String,
        prompt: String,
        providerId: String? = null,
        modelId: String? = null
    ): Result<Unit> {
        val dedupKey = "$sessionId:${prompt.hashCode()}"
        if (!inFlightPromptNonces.add(dedupKey)) {
            return Result.failure(IllegalStateException("Duplicate prompt blocked while identical prompt is in flight."))
        }
        cancelledSessionIds.remove(sessionId)
        _state.update { it.copy(lastAssistantPreview = "", lastError = null) }
        return try {
            client.sendPromptAsyncWithReceipt(
                sessionId = sessionId,
                text = prompt,
                providerId = providerId,
                modelId = modelId
            ).onSuccess { receipt ->
                appendLog("prompt.admitted", "${receipt.route} HTTP ${receipt.httpStatus}")
            }.onFailure { err ->
                _state.update { it.copy(lastError = err.message) }
                appendLog("prompt.error", err.message ?: "Prompt dispatch failed", isError = true)
            }.map { Unit }
        } finally {
            inFlightPromptNonces.remove(dedupKey)
        }
    }

    fun interruptActiveSession() {
        val sessionId = _state.value.activeSessionId ?: return
        scope.launch {
            interruptSessionSuspend(sessionId)
        }
    }

    suspend fun interruptSessionSuspend(sessionId: String): Result<OpenCodeInterruptResult> {
        // Cancellation race guard: block any pending or late-arriving permission approvals BEFORE HTTP interrupt finishes.
        cancelledSessionIds.add(sessionId)
        _state.update { st ->
            val clearPending = st.pendingPermission?.sessionId == sessionId || st.pendingPermission?.sessionId.isNullOrBlank()
            st.copy(
                pendingPermission = if (clearPending) null else st.pendingPermission,
                lastError = null
            )
        }
        return client.interruptSession(sessionId)
            .onSuccess { res ->
                appendLog("session.interrupt", "${res.routeUsed} HTTP ${res.httpStatus} interrupted=${res.interrupted} (wasIdle=${res.wasIdle})")
                markChecklist("interrupt_turn", true, "${res.routeUsed} -> HTTP ${res.httpStatus}, interrupted=${res.interrupted}")
            }
            .onFailure { err ->
                _state.update { it.copy(lastError = err.message) }
                appendLog("interrupt.error", err.message ?: "Interrupt failed", isError = true)
            }
    }

    fun resolvePermission(reply: OpenCodePermissionReply) {
        val pending = _state.value.pendingPermission ?: return
        scope.launch {
            resolvePermissionSuspend(pending, reply)
        }
    }

    suspend fun resolvePermissionSuspend(
        pending: OpenCodePermissionRequest,
        reply: OpenCodePermissionReply
    ): Result<Boolean> {
        val targetSessionId = pending.sessionId.ifBlank { _state.value.activeSessionId.orEmpty() }
        if (targetSessionId.isNotBlank() && targetSessionId in cancelledSessionIds && reply != OpenCodePermissionReply.REJECT) {
            _state.update { it.copy(pendingPermission = null) }
            appendLog(
                "permission.blocked_after_cancel",
                "Blocked ${reply.wireValue} for cancelled session $targetSessionId (${pending.permission})",
                isError = false
            )
            return Result.failure(IllegalStateException("Task was cancelled; permission approval refused locally."))
        }

        return client.replyPermission(targetSessionId, pending.requestId, reply)
            .onSuccess {
                _state.update { it.copy(pendingPermission = null) }
                appendLog("permission.replied", "${pending.permission} -> ${reply.wireValue}")
            }
            .onFailure { err ->
                if (err is OpenCodeClientException.PermissionExpired) {
                    _state.update {
                        it.copy(
                            pendingPermission = null,
                            lastError = "Permission request ${pending.requestId} expired before reply."
                        )
                    }
                    appendLog("permission.expired", err.message ?: "Permission expired", isError = true)
                } else {
                    _state.update { it.copy(lastError = err.message) }
                    appendLog("permission.error", err.message ?: "Permission reply failed", isError = true)
                }
            }
    }

    fun refreshSessionMessages() {
        val sid = _state.value.activeSessionId ?: return
        scope.launch {
            client.listMessagesWithReceipt(sid).onSuccess { (msgs, receipt) ->
                val lastAssistant = msgs.lastOrNull { it.role == "assistant" }
                if (lastAssistant != null && lastAssistant.text.isNotBlank()) {
                    _state.update { it.copy(lastAssistantPreview = lastAssistant.text.takeLast(1200)) }
                    markChecklist("model_response", true, "${receipt.route} HTTP ${receipt.httpStatus}")
                }
            }
        }
    }

    /**
     * Sequence-based resynchronization without relying on Last-Event-ID replay on volatile /api/event.
     * Probing GET /api/experimental/session/{id}/log first and reconciling with GET /message and /permission/request.
     */
    suspend fun resyncSessionStateAfterDisconnect(sessionId: String): Result<Int> {
        var appliedCount = 0
        val currentSeq = _state.value.lastLogSequence
        val logRes = client.fetchSessionLog(sessionId, afterSeq = currentSeq, limit = 100)
        logRes.onSuccess { page ->
            _state.update { it.copy(supportsExperimentalLog = page.supported) }
            if (page.supported) {
                var maxSeq = currentSeq
                page.entries.sortedBy { it.seq }.forEach { entry ->
                    val dedupKey = "log:$sessionId:${entry.seq}"
                    if (seenEventKeys.add(dedupKey)) {
                        appliedCount++
                        applyNormalizedEvent(
                            OpenCodeEvent(
                                eventType = entry.eventType,
                                eventId = entry.seq.toString(),
                                seq = entry.seq,
                                sessionId = entry.sessionId ?: sessionId,
                                textDelta = entry.textDelta,
                                toolName = entry.toolName,
                                toolStatus = entry.toolStatus,
                                isSessionIdle = entry.eventType == "session.idle",
                                permissionRequest = entry.permissionRequest,
                                errorMessage = entry.errorMessage,
                                rawData = entry.rawSanitized
                            )
                        )
                    }
                    if (entry.seq > maxSeq) maxSeq = entry.seq
                }
                _state.update { it.copy(lastLogSequence = maxSeq) }
                appendLog("resync.log", "${page.routeUsed} -> ${page.entries.size} entries (applied=$appliedCount, seq=$maxSeq)")
            } else {
                appendLog("resync.log_unsupported", "${page.routeUsed} returned HTTP ${page.httpStatus}; reconciling via /message")
            }
        }

        // Fallback/supplemental state reconciliation via /message + /permission/request (never creates sessions or replays prompts)
        client.listMessages(sessionId).onSuccess { msgs ->
            val lastAssistant = msgs.lastOrNull { it.role == "assistant" }
            if (lastAssistant != null && lastAssistant.text.isNotBlank()) {
                _state.update { st ->
                    if (st.lastAssistantPreview.isBlank()) st.copy(lastAssistantPreview = lastAssistant.text.takeLast(1200)) else st
                }
            }
        }
        client.listPendingPermissions().onSuccess { perms ->
            val valid = perms.firstOrNull { req ->
                val targetSes = req.sessionId.ifBlank { sessionId }
                targetSes !in cancelledSessionIds
            }
            if (valid != null) {
                _state.update { it.copy(pendingPermission = valid) }
            }
        }
        return Result.success(appliedCount)
    }

    /**
     * Reattaches to an existing runtime after restart without creating duplicate sessions
     * or re-submitting prompts.
     */
    suspend fun reattachAfterRestartSuspend(expectedSessionId: String? = _state.value.activeSessionId): Result<String> {
        val contractRes = discoverAndConnectSuspend()
        if (contractRes.isFailure) {
            return Result.failure(contractRes.exceptionOrNull() ?: IllegalStateException("Restart reconnect failed"))
        }
        val sessions = client.listSessions().getOrElse { err ->
            return Result.failure(err)
        }
        val targetId = expectedSessionId?.takeIf { sid -> sessions.any { it.id == sid } }
        if (targetId != null) {
            resyncSessionStateAfterDisconnect(targetId)
            return Result.success("Reattached to existing session $targetId (total sessions=${sessions.size}, 0 created)")
        }
        return Result.success("Reconnected cleanly after restart (server sessions=${sessions.size}, 0 duplicate sessions created)")
    }

    fun runSingleDeviceTest(testId: String) {
        if (_state.value.isRunningVerificationSuite) return
        suiteJob = scope.launch {
            _state.update { it.copy(isRunningVerificationSuite = true) }
            try {
                executeAndRecordTest(testId)
            } finally {
                _state.update { it.copy(isRunningVerificationSuite = false) }
            }
        }
    }

    fun runAllDeviceVerificationTests() {
        if (_state.value.isRunningVerificationSuite) return
        suiteJob = scope.launch {
            _state.update { it.copy(isRunningVerificationSuite = true) }
            try {
                runAllDeviceVerificationTestsSuspend()
            } finally {
                _state.update { it.copy(isRunningVerificationSuite = false) }
            }
        }
    }

    suspend fun runAllDeviceVerificationTestsSuspend() {
        val ids = _state.value.deviceTests.map { it.id }
        for (id in ids) {
            executeAndRecordTest(id)
        }
    }

    private suspend fun executeAndRecordTest(testId: String) {
        updateTestResult(testId) { it.copy(status = DeviceVerificationStatus.RUNNING, errorDetail = null) }
        val result = verifier.runTest(
            testId = testId,
            activeSessionId = _state.value.activeSessionId,
            discoveredFlavor = _state.value.contractReport
        )
        updateTestResult(testId) { result }
        appendLog("verify.$testId", "${result.status.label}: ${result.apiRoute} (${result.httpStatus ?: "-"})", isError = result.status == DeviceVerificationStatus.FAIL)
    }

    private fun updateTestResult(testId: String, transform: (DeviceVerificationTestResult) -> DeviceVerificationTestResult) {
        _state.update { st ->
            st.copy(deviceTests = st.deviceTests.map { if (it.id == testId) transform(it) else it })
        }
    }

    fun toggleChecklistVerified(itemId: String, verified: Boolean) {
        _state.update { st ->
            st.copy(
                deviceChecklist = st.deviceChecklist.map { item ->
                    if (item.id == itemId) {
                        item.copy(
                            verifiedOnDevice = verified,
                            evidence = if (verified) "Verified by user on device at ${formatTimeNow()}" else "Unverified"
                        )
                    } else {
                        item
                    }
                }
            )
        }
    }

    fun buildVerificationReportText(): String {
        val st = _state.value
        val cr = st.contractReport
        return buildString {
            appendLine("=== ArchCode OpenCode V2 Phase 1C.2 Device Report ===")
            appendLine("Pinned OpenCode Version: ${OpenCodePinnedRelease.OPENCODE_VERSION} (${OpenCodePinnedRelease.UPSTREAM_REPO} ${OpenCodePinnedRelease.UPSTREAM_SOURCE_TAG})")
            appendLine("Pinned Termux Deb: ${OpenCodePinnedRelease.TERMUX_PACKAGE_FILENAME} (${OpenCodePinnedRelease.TERMUX_BIONIC_REPO} ${OpenCodePinnedRelease.TERMUX_BIONIC_BATCH_TAG})")
            appendLine("Termux SHA-256: ${OpenCodePinnedRelease.TERMUX_PACKAGE_SHA256}")
            appendLine("Runtime Mode: ${st.runtimeMode.label} (${st.baseUrl})")
            appendLine("Reported Server Version: ${cr.reportedServerVersion}")
            appendLine("API Flavor: ${cr.flavor.label} | Data-Wrapped: ${cr.dataWrappedResponses} | ExperimentalLog: ${st.supportsExperimentalLog ?: "unprobed"} | LastSeq: ${st.lastLogSequence}")
            appendLine("Shared Workspace: ${st.termuxCheck.sharedWorkspacePath} -> ${st.sharedWorkspaceDetail}")
            appendLine("Device Verification Suite:")
            st.deviceTests.forEach { t ->
                appendLine("  [${t.status.label}] ${t.title}")
                appendLine("     version=${t.runtimeVersion} | route=${t.apiRoute} | http=${t.httpStatus ?: "n/a"} | session=${t.sessionId ?: "none"}")
                if (t.sanitizedResponse.isNotBlank()) appendLine("     response=${t.sanitizedResponse}")
                if (t.relevantEvents.isNotEmpty()) appendLine("     events=${t.relevantEvents.joinToString("; ")}")
                if (!t.fileOperationResult.isNullOrBlank()) appendLine("     file=${t.fileOperationResult}")
                if (!t.errorDetail.isNullOrBlank()) appendLine("     error=${t.errorDetail}")
            }
            appendLine("Provider Preservation Matrix (${st.providerMigrationMatrix.size}):")
            st.providerMigrationMatrix.forEach { p ->
                appendLine("  - ${p.id} [${p.category}] zeroKey=${p.zeroKeyPreserved} compat=${p.openCodeConfigCompatible} -> ${p.mappedOpenCodeId}")
            }
        }.trimEnd()
    }

    fun disconnect() {
        healthPollJob?.cancel()
        sseJob?.cancel()
        sseJob = null
        sawSseDisconnect = false
        _state.update {
            it.copy(
                status = OpenCodeConnectionStatus.DISCONNECTED,
                isStreamingEvents = false,
                reconnectAttempt = 0,
                pendingPermission = null
            )
        }
    }

    private fun ensureEventSubscription() {
        if (sseJob?.isActive == true) return
        sseJob = scope.launch {
            var attempt = 0
            while (true) {
                _state.update { it.copy(isStreamingEvents = true, reconnectAttempt = attempt) }
                try {
                    client.subscribeEvents(lastEventId = lastEventId).collect { ev ->
                        if (sawSseDisconnect) {
                            sawSseDisconnect = false
                            _state.value.activeSessionId?.let { sid ->
                                resyncSessionStateAfterDisconnect(sid)
                            }
                        }
                        attempt = 0
                        _state.update { it.copy(status = OpenCodeConnectionStatus.HEALTHY, reconnectAttempt = 0) }
                        handleEvent(ev)
                    }
                    sawSseDisconnect = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sawSseDisconnect = true
                    _state.update {
                        it.copy(
                            isStreamingEvents = false,
                            status = OpenCodeConnectionStatus.DEGRADED,
                            lastError = e.message ?: "SSE stream disconnected"
                        )
                    }
                    appendLog("sse.disconnected", e.message ?: "Stream closed", isError = true)
                }
                attempt++
                if (attempt > 5) {
                    _state.update { it.copy(isStreamingEvents = false) }
                    break
                }
                delay(1000L * attempt)
            }
        }
    }

    internal fun handleIncomingEvent(ev: OpenCodeEvent) = handleEvent(ev)

    private fun handleEvent(ev: OpenCodeEvent) {
        val dedupKey = ev.seq?.let { "seq:${ev.sessionId ?: ""}:$it" }
            ?: ev.eventId?.let { "sse:$it" }
        if (dedupKey != null && !seenEventKeys.add(dedupKey)) {
            return
        }
        if (seenEventKeys.size > 500) {
            seenEventKeys.clear()
        }
        if (!ev.eventId.isNullOrBlank()) {
            lastEventId = ev.eventId
        }
        ev.seq?.let { s ->
            _state.update { st -> if (s > st.lastLogSequence) st.copy(lastLogSequence = s) else st }
        }
        applyNormalizedEvent(ev)
    }

    private fun applyNormalizedEvent(ev: OpenCodeEvent) {
        val summary = buildString {
            append(ev.eventType)
            ev.toolName?.let { append(" tool=$it(${ev.toolStatus ?: "?"})") }
            ev.textDelta?.takeIf { it.isNotBlank() }?.let { append(" delta='${it.take(40)}'") }
            ev.errorMessage?.let { append(" err=$it") }
        }
        appendLog(ev.eventType, summary, seq = ev.seq, isError = ev.errorMessage != null)
        markChecklist("event_stream", true, "Received ${ev.eventType}${ev.seq?.let { " (seq=$it)" } ?: ""}")

        if (!ev.textDelta.isNullOrEmpty()) {
            _state.update {
                it.copy(lastAssistantPreview = (it.lastAssistantPreview + ev.textDelta).takeLast(1200))
            }
            markChecklist("model_response", true, "Received model text delta")
        }
        if (!ev.toolName.isNullOrBlank()) {
            markChecklist("tool_event", true, "Observed tool '${ev.toolName}' (${ev.toolStatus ?: "running"})")
        }
        ev.permissionRequest?.let { req ->
            val targetSes = req.sessionId.ifBlank { _state.value.activeSessionId.orEmpty() }
            if (targetSes.isNotBlank() && targetSes in cancelledSessionIds) {
                appendLog(
                    "permission.blocked_after_cancel",
                    "Ignored late permission '${req.permission}' for cancelled session $targetSes"
                )
            } else {
                _state.update { it.copy(pendingPermission = req) }
            }
        }
        if (ev.errorMessage != null) {
            _state.update { it.copy(lastError = ev.errorMessage) }
        }
    }

    private fun markChecklist(id: String, verified: Boolean, evidence: String) {
        _state.update { st ->
            st.copy(
                deviceChecklist = st.deviceChecklist.map { item ->
                    if (item.id == id) item.copy(verifiedOnDevice = verified, evidence = evidence) else item
                }
            )
        }
    }

    private fun appendLog(type: String, summary: String, seq: Long? = null, isError: Boolean = false) {
        val entry = OpenCodeEventLogEntry(
            timestamp = formatTimeNow(),
            eventType = type,
            summary = OpenCodeClient.sanitizeResponseText(summary, 240),
            seq = seq,
            isError = isError
        )
        _state.update { st ->
            st.copy(recentEvents = (listOf(entry) + st.recentEvents).take(35))
        }
    }

    companion object {
        const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private val timeFormatter = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US) }
        private fun formatTimeNow(): String = timeFormatter.get()?.format(Date()).orEmpty()
    }
}
