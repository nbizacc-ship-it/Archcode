package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentConfig
import com.example.agent.AgentRepository
import com.example.agent.AgentSkill
import com.example.agent.AgentToolCall
import com.example.agent.AgentToolExecutor
import com.example.agent.AgentToolLog
import com.example.agent.AgentWorkspaceFile
import com.example.agent.McpClientManager
import com.example.agent.McpServerConfig
import com.example.agent.intelligence.GraphEdgeEntity
import com.example.agent.intelligence.GraphNodeEntity
import com.example.agent.intelligence.GrowthSnapshotEntity
import com.example.agent.intelligence.IntelligenceRepository
import com.example.agent.intelligence.SubAgentRunEntity
import com.example.agent.intelligence.TrainerDrillEntity
import com.example.agent.intelligence.TrainerRuntimeStatus
import com.example.agent.rsi.RsiReflector
import com.example.agent.rsi.RsiRepository
import com.example.agent.rsi.RsiState
import com.example.agent.subagent.ActiveWorkerState
import com.example.agent.subagent.SubAgentOrchestrator
import com.example.agent.trainer.OnlineTrainerScheduler
import com.example.computeruse.AccessibilityController
import com.example.computeruse.ComputerUseEngine
import com.example.computeruse.ComputerUseLoopCallbacks
import com.example.computeruse.SafFileController
import com.example.computeruse.SafetyDashboardState
import com.example.computeruse.SafetyPolicyManager
import com.example.computeruse.ScreenCaptureManager
import com.example.computeruse.ScreenCaptureService
import com.example.computeruse.ScreenCaptureState
import com.example.computeruse.TerminalExecutionEngine
import com.example.data.local.AgentTaskEntity
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.RepoBookmarkEntity
import com.example.data.local.ToolExecutionLogEntity
import com.example.data.network.AnthropicProxyClient
import com.example.data.network.GitHubFileContent
import com.example.data.network.GitHubRepoMeta
import com.example.data.network.GitHubRepository
import com.example.data.network.GitHubTreeItem
import com.example.data.network.ProxyModelInfo
import com.example.data.network.RepoProviderSyncService
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RicePreferencesRepository
import com.example.data.preferences.RicePreset
import com.example.opencode.OpenCodeChatAdapter
import com.example.opencode.OpenCodePermissionReply
import com.example.opencode.OpenCodeRuntimeManager
import com.example.opencode.OpenCodeRuntimeState
import com.example.opencode.RuntimeMode
import com.example.proxy.LocalHttpProxyServer
import com.example.proxy.LocalProxyService
import com.example.proxy.ProxyRuntimeManager
import com.example.proxy.ProxyRuntimeState
import com.example.proxy.ProxyStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AttachedRepoFile(
    val repo: String,
    val path: String,
    val content: String
)

data class GitHubUiState(
    val owner: String = "alishahryar1",
    val repo: String = "free-claude-code",
    val branch: String = "main",
    val path: String = "",
    val meta: GitHubRepoMeta? = null,
    val branches: List<String> = listOf("main"),
    val items: List<GitHubTreeItem> = emptyList(),
    val openedFile: GitHubFileContent? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val riceRepo = RicePreferencesRepository(application)
    private val syncService = RepoProviderSyncService(application)
    private val proxyClient = AnthropicProxyClient()
    private val githubRepo = GitHubRepository()
    private val agentRepo = AgentRepository(application)
    private val mcpClient = McpClientManager()
    private val openCodeManager = OpenCodeRuntimeManager(application)
    private val openCodeChatAdapter = OpenCodeChatAdapter(openCodeManager)
    private val rsiRepo = RsiRepository.getInstance(application)
    private val rsiReflector = RsiReflector(application)
    private val intelRepo = IntelligenceRepository.getInstance(application)
    private val trainerScheduler = OnlineTrainerScheduler.getInstance(application)

    val riceConfig: StateFlow<RiceConfig> = riceRepo.riceConfigFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        RiceConfig()
    )

    val agentConfig: StateFlow<AgentConfig> = agentRepo.configFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        AgentConfig()
    )

    val agentToolLogs: StateFlow<List<AgentToolLog>> = AgentRepository.toolLogs

    private val _workspaceFiles = MutableStateFlow<List<AgentWorkspaceFile>>(emptyList())
    val workspaceFiles: StateFlow<List<AgentWorkspaceFile>> = _workspaceFiles.asStateFlow()

    val safetyDashboard: StateFlow<SafetyDashboardState> = SafetyPolicyManager.state
    val screenCaptureState: StateFlow<ScreenCaptureState> = ScreenCaptureManager.state
    val openCodeState: StateFlow<OpenCodeRuntimeState> = openCodeManager.state
    val rsiState: StateFlow<RsiState> = rsiRepo.state

    val graphNodes: StateFlow<List<GraphNodeEntity>> = intelRepo.nodesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val graphEdges: StateFlow<List<GraphEdgeEntity>> = intelRepo.edgesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val trainerDrills: StateFlow<List<TrainerDrillEntity>> = intelRepo.drillsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val growthSnapshots: StateFlow<List<GrowthSnapshotEntity>> = intelRepo.growthSnapshotsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val subAgentRuns: StateFlow<List<SubAgentRunEntity>> = intelRepo.subAgentRunsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val activeSubAgents: StateFlow<List<ActiveWorkerState>> = SubAgentOrchestrator.activeWorkers
    val trainerStatus: StateFlow<TrainerRuntimeStatus> = intelRepo.trainerStatus

    val recentTasks: StateFlow<List<AgentTaskEntity>> = db.taskDao().observeRecentTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val persistedToolLogs: StateFlow<List<ToolExecutionLogEntity>> = db.taskDao().observeRecentToolLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val proxyState: StateFlow<ProxyRuntimeState> = ProxyRuntimeManager.state

    val providers: StateFlow<List<ProviderConfigEntity>> = db.providerConfigDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessions: StateFlow<List<ChatSessionEntity>> = db.chatDao().observeSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalTokens: StateFlow<Int> = db.chatDao().observeTotalTokens()
        .combine(flowOf(0)) { sum, _ -> sum ?: 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val bookmarks: StateFlow<List<RepoBookmarkEntity>> = db.repoBookmarkDao().observeBookmarks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sid ->
            if (sid == null) flowOf(emptyList()) else db.chatDao().observeMessages(sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _streamingThinking = MutableStateFlow("")
    val streamingThinking: StateFlow<String> = _streamingThinking.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<AttachedRepoFile>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachedRepoFile>> = _pendingAttachments.asStateFlow()

    private val _discoveredModels = MutableStateFlow<List<ProxyModelInfo>>(emptyList())
    val discoveredModels: StateFlow<List<ProxyModelInfo>> = _discoveredModels.asStateFlow()

    private val _githubState = MutableStateFlow(GitHubUiState())
    val githubState: StateFlow<GitHubUiState> = _githubState.asStateFlow()

    private var streamJob: Job? = null
    @Volatile private var fallbackServer: LocalHttpProxyServer? = null
    private val proxyEnsureMutex = Mutex()

    init {
        viewModelScope.launch {
            syncService.ensureSeeded()
            val firebaseReady = runCatching {
                com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()
            }.getOrDefault(false)
            val currentProv = db.providerConfigDao().getById(riceConfig.value.activeProviderId)
            val needsZeroKeySwitch = currentProv == null ||
                (currentProv.apiFormat == "FIREBASE_AI" && !firebaseReady) ||
                (currentProv.apiFormat != "FIREBASE_AI" && currentProv.id != "pollinations" && currentProv.id != "ollama" && currentProv.apiKey.isBlank())
            if (needsZeroKeySwitch) {
                if (firebaseReady) {
                    riceRepo.updateConfig {
                        it.copy(activeProviderId = "sandbox_gemini", activeModelId = "gemini-4-hydrogen")
                    }
                } else {
                    riceRepo.updateConfig {
                        it.copy(activeProviderId = "pollinations", activeModelId = "openai-fast")
                    }
                }
            } else if (com.example.data.network.RepoProviderSyncService.isRetiredModel(currentProv.id, riceConfig.value.activeModelId)) {
                riceRepo.updateConfig {
                    it.copy(activeModelId = currentProv.defaultModelId)
                }
            }
            val firstId = "session_default"
            if (db.chatDao().getSession(firstId) == null) {
                db.chatDao().upsertSession(
                    ChatSessionEntity(
                        id = firstId,
                        title = "free-claude-code Workspace",
                        modelId = riceConfig.value.activeModelId,
                        providerId = riceConfig.value.activeProviderId
                    )
                )
            }
            if (_activeSessionId.value == null) {
                _activeSessionId.value = firstId
            }
            loadRepo("alishahryar1", "free-claude-code")
            if (proxyState.value.status != ProxyStatus.RUNNING) {
                startInProcessFallback(riceConfig.value.proxyPort)
            }
        }
        viewModelScope.launch {
            AgentRepository.workspaceVersion.collect {
                refreshWorkspaceFiles()
            }
        }
        viewModelScope.launch {
            agentRepo.configFlow.collect { cfg ->
                SafetyPolicyManager.setConfirmationPolicy(cfg.requireApprovalForConsequential)
            }
        }
        viewModelScope.launch {
            riceRepo.riceConfigFlow.collect { cfg ->
                openCodeManager.setRuntimeMode(RuntimeMode.fromId(cfg.runtimeModeId), cfg.openCodeRemoteUrl)
            }
        }
        viewModelScope.launch {
            db.providerConfigDao().observeAll().collect { list ->
                openCodeManager.updateConfiguredProviders(list)
            }
        }
        viewModelScope.launch {
            rsiRepo.ensureInitialized(agentConfig.value.rsiTokenCap)
        }
        viewModelScope.launch {
            intelRepo.ensureBootstrapped()
        }
        viewModelScope.launch {
            agentRepo.configFlow
                .distinctUntilChanged { a, b ->
                    a.trainerEnabled == b.trainerEnabled &&
                        a.trainerIntervalMinutes == b.trainerIntervalMinutes
                }
                .collect { cfg ->
                    if (cfg.trainerEnabled) {
                        trainerScheduler.startOrReschedule(
                            getAgentConfig = { agentConfig.value },
                            getProviders = { db.providerConfigDao().getAllOnce() },
                            getActiveProviderId = { riceConfig.value.activeProviderId },
                            getActiveModelId = { riceConfig.value.activeModelId }
                        )
                    } else {
                        trainerScheduler.stop()
                    }
                }
        }
        refreshComputerUseDashboard()
    }

    fun startLocalProxy() {
        val port = riceConfig.value.proxyPort
        viewModelScope.launch {
            val ready = ensureLocalProxyListening(port)
            runCatching { LocalProxyService.start(getApplication(), port) }
            if (ready) {
                refreshModelsFromEndpoint("http://127.0.0.1:$port")
            }
        }
    }

    private fun startInProcessFallback(port: Int) {
        viewModelScope.launch {
            ensureLocalProxyListening(port)
        }
    }

    private suspend fun ensureLocalProxyListening(port: Int): Boolean = proxyEnsureMutex.withLock {
        withContext(Dispatchers.IO) {
            if (ProxyRuntimeManager.isPortListening(port, 180)) {
                if (proxyState.value.status != ProxyStatus.RUNNING || proxyState.value.port != port) {
                    ProxyRuntimeManager.setStatus(ProxyStatus.RUNNING, port = port)
                }
                return@withContext true
            }
            fallbackServer?.stop()
            val srv = LocalHttpProxyServer(getApplication(), port)
            val startRes = srv.start()
            if (startRes.isSuccess) {
                fallbackServer = srv
                ProxyRuntimeManager.setStatus(
                    ProxyStatus.RUNNING,
                    port = port,
                    summary = "Localhost proxy ready — syncing provider catalogs..."
                )
                viewModelScope.launch {
                    runCatching { syncService.syncFromRepo() }.onSuccess { res ->
                        ProxyRuntimeManager.updateSyncedCounts(res.providersCount, res.modelsCount, res.summary)
                    }
                }
                return@withContext true
            }
            srv.destroy()
            if (ProxyRuntimeManager.isPortListening(port, 200)) {
                ProxyRuntimeManager.setStatus(ProxyStatus.RUNNING, port = port)
                return@withContext true
            }
            ProxyRuntimeManager.setStatus(
                ProxyStatus.ERROR,
                port = port,
                errorMessage = startRes.exceptionOrNull()?.message ?: "Failed to bind port $port"
            )
            false
        }
    }

    fun stopLocalProxy() {
        fallbackServer?.stop()
        fallbackServer = null
        runCatching { LocalProxyService.stop(getApplication()) }
        ProxyRuntimeManager.setStatus(ProxyStatus.STOPPED)
    }

    fun syncRepoProviders() {
        viewModelScope.launch {
            val res = syncService.syncFromRepo()
            ProxyRuntimeManager.updateSyncedCounts(res.providersCount, res.modelsCount, res.summary)
            if (proxyState.value.status == ProxyStatus.RUNNING) {
                refreshModelsFromEndpoint(proxyState.value.localUrl)
            }
        }
    }

    fun activeEndpointUrl(): String {
        val cfg = riceConfig.value
        return if (cfg.useExternalServer && cfg.externalServerUrl.isNotBlank()) {
            cfg.externalServerUrl.trim().trimEnd('/')
        } else {
            "http://127.0.0.1:${cfg.proxyPort}"
        }
    }

    fun testAndRefreshEndpoint() {
        viewModelScope.launch {
            refreshModelsFromEndpoint(activeEndpointUrl())
        }
    }

    private suspend fun refreshModelsFromEndpoint(baseUrl: String) {
        proxyClient.pingAndFetchModels(baseUrl)
            .onSuccess { (latency, models) ->
                ProxyRuntimeManager.recordLatency(latency)
                _discoveredModels.value = models
            }
    }

    fun saveProviderConfig(provider: ProviderConfigEntity) {
        viewModelScope.launch {
            db.providerConfigDao().upsert(provider)
            if (proxyState.value.status == ProxyStatus.RUNNING) {
                refreshModelsFromEndpoint(proxyState.value.localUrl)
            }
        }
    }

    fun selectModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            riceRepo.updateConfig {
                it.copy(activeProviderId = providerId, activeModelId = modelId)
            }
            val sid = _activeSessionId.value ?: return@launch
            val session = db.chatDao().getSession(sid) ?: return@launch
            db.chatDao().upsertSession(session.copy(providerId = providerId, modelId = modelId))
        }
    }

    fun createNewSession() {
        viewModelScope.launch {
            val id = "sess_${UUID.randomUUID().toString().take(8)}"
            val cfg = riceConfig.value
            db.chatDao().upsertSession(
                ChatSessionEntity(
                    id = id,
                    title = "Session ${sessions.value.size + 1}",
                    modelId = "${cfg.activeProviderId}/${cfg.activeModelId}",
                    providerId = cfg.activeProviderId
                )
            )
            _activeSessionId.value = id
            _chatError.value = null
        }
    }

    fun selectSession(sessionId: String) {
        _activeSessionId.value = sessionId
        _chatError.value = null
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            db.chatDao().deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                val remaining = db.chatDao().observeSessions()
                // Create fresh session if needed
                createNewSession()
            }
        }
    }

    fun clearActiveSessionMessages() {
        val sid = _activeSessionId.value ?: return
        viewModelScope.launch {
            db.chatDao().clearMessages(sid)
            _chatError.value = null
        }
    }

    fun removePendingAttachment(path: String) {
        _pendingAttachments.update { list -> list.filterNot { it.path == path } }
    }

    fun clearChatError() {
        _chatError.value = null
    }

    fun stopStreaming() {
        val activeSid = _activeSessionId.value
        val activeMode = RuntimeMode.fromId(riceConfig.value.runtimeModeId)
        streamJob?.cancel()
        streamJob = null
        if (activeMode != RuntimeMode.LEGACY_ARCHCODE && !activeSid.isNullOrBlank()) {
            viewModelScope.launch {
                openCodeChatAdapter.interruptActiveTurn(activeSid)
            }
        }
        val partialText = _streamingText.value
        val partialThinking = _streamingThinking.value
        if (activeMode != RuntimeMode.LEGACY_ARCHCODE && !activeSid.isNullOrBlank() &&
            (partialText.isNotBlank() || partialThinking.isNotBlank())
        ) {
            val cfg = riceConfig.value
            viewModelScope.launch {
                db.chatDao().upsertMessage(
                    ChatMessageEntity(
                        id = "msg_${UUID.randomUUID().toString().take(10)}",
                        sessionId = activeSid,
                        role = "assistant",
                        content = partialText.ifBlank { "[Interrupted]" },
                        thinkingText = partialThinking,
                        modelUsed = "${cfg.activeProviderId}/${cfg.activeModelId}"
                    )
                )
            }
        }
        _streamingText.value = ""
        _streamingThinking.value = ""
        _isStreaming.value = false
    }

    fun sendMessage(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || _isStreaming.value) return

        // Handle slash commands locally
        if (trimmed.equals("/clear", ignoreCase = true)) {
            clearActiveSessionMessages()
            return
        }
        if (trimmed.startsWith("/model ", ignoreCase = true)) {
            val target = trimmed.removePrefix("/model ").trim()
            if (target.isNotEmpty()) {
                val providerId = if ("/" in target) target.substringBefore("/") else riceConfig.value.activeProviderId
                val modelId = if ("/" in target) target.substringAfter("/") else target
                selectModel(providerId, modelId)
            }
            return
        }

        val sid = _activeSessionId.value ?: return
        val cfg = riceConfig.value
        val activeRuntimeMode = RuntimeMode.fromId(cfg.runtimeModeId)
        val attachments = _pendingAttachments.value
        _pendingAttachments.value = emptyList()
        _chatError.value = null

        val userPromptWithContext = buildString {
            if (attachments.isNotEmpty()) {
                append("Attached repository files for context:\n\n")
                attachments.forEach { file ->
                    append("```${file.path.substringAfterLast('.', "")}\n// ${file.repo}:${file.path}\n${file.content.take(8000)}\n```\n\n")
                }
            }
            append(trimmed)
        }

        val attachmentNamesJson = JSONArray().apply {
            attachments.forEach { put(JSONObject().put("repo", it.repo).put("path", it.path)) }
        }.toString()

        val selectedModelSpec = if (cfg.activeModelId.contains("/") && cfg.activeModelId.startsWith("${cfg.activeProviderId}/")) {
            cfg.activeModelId
        } else if (cfg.activeProviderId.isNotBlank() && !cfg.activeModelId.startsWith("claude-")) {
            "${cfg.activeProviderId}/${cfg.activeModelId}"
        } else {
            cfg.activeModelId
        }

        streamJob = viewModelScope.launch {
            // Always verify the embedded loopback proxy is actually listening (never trust stale RUNNING state).
            if (!cfg.useExternalServer) {
                ensureLocalProxyListening(cfg.proxyPort)
            }

            val userMsg = ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(10)}",
                sessionId = sid,
                role = "user",
                content = trimmed,
                attachedFilesJson = attachmentNamesJson,
                modelUsed = selectedModelSpec
            )
            db.chatDao().upsertMessage(userMsg)

            val session = db.chatDao().getSession(sid)
            val historyMsgs = db.chatDao().getMessagesOnce(sid)
            if (session != null && historyMsgs.size <= 1) {
                db.chatDao().upsertSession(
                    session.copy(
                        title = trimmed.take(38),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            _isStreaming.value = true
            _streamingText.value = ""
            _streamingThinking.value = ""

            if (activeRuntimeMode != RuntimeMode.LEGACY_ARCHCODE) {
                if (openCodeManager.isLegacyTaskBlockingOpenCode()) {
                    _chatError.value = "Legacy Computer Use task is running. Stop it before sending OpenCode chat turns."
                    _isStreaming.value = false
                    return@launch
                }

                val currentProviders = db.providerConfigDao().getAllOnce()
                val currentAgentCfg = agentRepo.getConfigOnce()
                openCodeManager.syncWorkspaceConfigSuspend(
                    providers = currentProviders,
                    agentConfig = currentAgentCfg,
                    proxyPort = cfg.proxyPort
                )

                val outcome = openCodeChatAdapter.executeChatTurn(
                    archCodeSessionId = sid,
                    sessionTitle = session?.title ?: trimmed.take(38),
                    promptText = userPromptWithContext,
                    providerId = cfg.activeProviderId,
                    modelId = cfg.activeModelId,
                    directory = openCodeState.value.termuxCheck.sharedWorkspacePath,
                    onTextDelta = { delta -> _streamingText.update { it + delta } },
                    onThinkingDelta = { delta -> _streamingThinking.update { it + delta } },
                    onError = { errMsg -> _chatError.value = errMsg }
                )

                val finalText = outcome.assistantText.ifBlank { _streamingText.value }
                val finalThinking = outcome.thinkingTrace.ifBlank { _streamingThinking.value }
                if (finalText.isNotBlank() || finalThinking.isNotBlank()) {
                    db.chatDao().upsertMessage(
                        ChatMessageEntity(
                            id = "msg_${UUID.randomUUID().toString().take(10)}",
                            sessionId = sid,
                            role = "assistant",
                            content = finalText.ifBlank { "[OpenCode finished without text output]" },
                            thinkingText = finalThinking,
                            modelUsed = "opencode:$selectedModelSpec"
                        )
                    )
                }
                if (outcome.errorMessage != null) {
                    _chatError.value = outcome.errorMessage
                }
                refreshWorkspaceFiles()
                _streamingText.value = ""
                _streamingThinking.value = ""
                _isStreaming.value = false
                return@launch
            }

            val turns = historyMsgs.map { m ->
                SimpleChatTurn(
                    role = m.role,
                    content = if (m.id == userMsg.id) userPromptWithContext else m.content
                )
            }

            var finalTokensIn = 0
            var finalTokensOut = 0
            var streamErr: String? = null

            val targetBaseUrl = activeEndpointUrl()
            val sysPrompt = session?.systemPrompt ?: "You are a concise, expert software engineer."
            var attempt = 0
            while (attempt < 2) {
                attempt++
                streamErr = null
                proxyClient.streamMessages(
                    baseUrl = targetBaseUrl,
                    modelId = selectedModelSpec,
                    systemPrompt = sysPrompt,
                    messages = turns
                ).collect { evt ->
                    when (evt) {
                        is StreamChunkEvent.ThinkingDelta -> _streamingThinking.update { it + evt.text }
                        is StreamChunkEvent.TextDelta -> _streamingText.update { it + evt.text }
                        is StreamChunkEvent.FunctionCalls -> Unit
                        is StreamChunkEvent.Completed -> {
                            finalTokensIn = evt.inputTokens
                            finalTokensOut = evt.outputTokens
                        }
                        is StreamChunkEvent.Error -> {
                            streamErr = evt.message
                        }
                    }
                }
                val isLocalConnRefused = !cfg.useExternalServer &&
                    _streamingText.value.isBlank() &&
                    _streamingThinking.value.isBlank() &&
                    streamErr != null &&
                    (streamErr.orEmpty().contains("Failed to connect", ignoreCase = true) ||
                        streamErr.orEmpty().contains("ECONNREFUSED", ignoreCase = true) ||
                        streamErr.orEmpty().contains("Connection refused", ignoreCase = true))
                if (attempt == 1 && isLocalConnRefused) {
                    ensureLocalProxyListening(cfg.proxyPort)
                    delay(120)
                    continue
                }
                break
            }

            val accText = _streamingText.value
            val accThinking = _streamingThinking.value
            if (accText.isNotBlank() || accThinking.isNotBlank()) {
                db.chatDao().upsertMessage(
                    ChatMessageEntity(
                        id = "msg_${UUID.randomUUID().toString().take(10)}",
                        sessionId = sid,
                        role = "assistant",
                        content = accText.ifBlank { "[Empty response]" },
                        thinkingText = accThinking,
                        modelUsed = selectedModelSpec,
                        tokensIn = finalTokensIn,
                        tokensOut = finalTokensOut
                    )
                )
            }
            if (streamErr != null) {
                _chatError.value = streamErr
            }
            refreshWorkspaceFiles()
            _streamingText.value = ""
            _streamingThinking.value = ""
            _isStreaming.value = false
        }
    }

    // --- GitHub Explorer ---

    fun parseAndOpenRepo(input: String) {
        val cleaned = input.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .substringBefore("?")
            .trim('/')
        val parts = cleaned.split("/").filter { it.isNotBlank() }
        if (parts.size >= 2) {
            loadRepo(parts[0], parts[1])
        } else {
            _githubState.update { it.copy(error = "Enter owner/repo (e.g. alishahryar1/free-claude-code)") }
        }
    }

    fun loadRepo(owner: String, repo: String) {
        viewModelScope.launch {
            _githubState.update {
                it.copy(owner = owner, repo = repo, path = "", openedFile = null, isLoading = true, error = null)
            }
            val token = riceConfig.value.githubToken
            val metaRes = githubRepo.fetchRepoMeta(owner, repo, token)
            val meta = metaRes.getOrNull()
            val branch = meta?.defaultBranch ?: "main"
            val branches = githubRepo.fetchBranches(owner, repo, token).getOrDefault(listOf(branch))
            val contentsRes = githubRepo.fetchContents(owner, repo, "", branch, token)

            if (meta != null) {
                db.repoBookmarkDao().upsert(
                    RepoBookmarkEntity(
                        id = "${meta.owner}/${meta.repo}",
                        owner = meta.owner,
                        repo = meta.repo,
                        defaultBranch = branch,
                        description = meta.description,
                        lastVisitedAt = System.currentTimeMillis()
                    )
                )
            }

            _githubState.update {
                it.copy(
                    owner = meta?.owner ?: owner,
                    repo = meta?.repo ?: repo,
                    branch = branch,
                    meta = meta,
                    branches = branches.ifEmpty { listOf(branch) },
                    items = contentsRes.getOrDefault(emptyList()),
                    isLoading = false,
                    error = metaRes.exceptionOrNull()?.message ?: contentsRes.exceptionOrNull()?.message
                )
            }
        }
    }

    fun selectBranch(branch: String) {
        val st = _githubState.value
        viewModelScope.launch {
            _githubState.update { it.copy(branch = branch, path = "", openedFile = null, isLoading = true, error = null) }
            val res = githubRepo.fetchContents(st.owner, st.repo, "", branch, riceConfig.value.githubToken)
            _githubState.update {
                it.copy(items = res.getOrDefault(emptyList()), isLoading = false, error = res.exceptionOrNull()?.message)
            }
        }
    }

    fun openTreeItem(item: GitHubTreeItem) {
        val st = _githubState.value
        val token = riceConfig.value.githubToken
        viewModelScope.launch {
            _githubState.update { it.copy(isLoading = true, error = null) }
            if (item.type == "dir") {
                val res = githubRepo.fetchContents(st.owner, st.repo, item.path, st.branch, token)
                _githubState.update {
                    it.copy(
                        path = item.path,
                        openedFile = null,
                        items = res.getOrDefault(emptyList()),
                        isLoading = false,
                        error = res.exceptionOrNull()?.message
                    )
                }
            } else {
                val res = githubRepo.fetchFileContent(st.owner, st.repo, item.path, st.branch, token)
                _githubState.update {
                    it.copy(
                        openedFile = res.getOrNull(),
                        isLoading = false,
                        error = res.exceptionOrNull()?.message
                    )
                }
            }
        }
    }

    fun navigateRepoToPath(targetPath: String) {
        val st = _githubState.value
        viewModelScope.launch {
            _githubState.update { it.copy(path = targetPath, openedFile = null, isLoading = true, error = null) }
            val res = githubRepo.fetchContents(st.owner, st.repo, targetPath, st.branch, riceConfig.value.githubToken)
            _githubState.update {
                it.copy(items = res.getOrDefault(emptyList()), isLoading = false, error = res.exceptionOrNull()?.message)
            }
        }
    }

    fun navigateRepoUp(): Boolean {
        val st = _githubState.value
        if (st.openedFile != null) {
            _githubState.update { it.copy(openedFile = null) }
            return true
        }
        if (st.path.isNotEmpty()) {
            val parent = st.path.substringBeforeLast('/', "")
            navigateRepoToPath(parent)
            return true
        }
        return false
    }

    fun attachOpenedFileToChat(): Boolean {
        val st = _githubState.value
        val file = st.openedFile ?: return false
        if (file.isBinary) return false
        val attachment = AttachedRepoFile(
            repo = "${st.owner}/${st.repo}",
            path = file.path,
            content = file.text
        )
        _pendingAttachments.update { current ->
            (current.filterNot { it.path == attachment.path } + attachment).takeLast(4)
        }
        return true
    }

    // --- Rice Studio ---

    fun updateRice(transform: (RiceConfig) -> RiceConfig) {
        viewModelScope.launch {
            riceRepo.updateConfig(transform)
        }
    }

    fun applyPreset(preset: RicePreset) {
        viewModelScope.launch {
            riceRepo.applyPreset(preset)
        }
    }

    fun importDotfiles(rawJson: String): Result<Unit> {
        val parsed = RiceConfig.fromDotfilesJson(rawJson, riceConfig.value)
        return parsed.map { next ->
            viewModelScope.launch {
                riceRepo.updateConfig { next }
            }
        }
    }

    // --- General-Purpose Agent Hub ---

    private fun currentExecutor(): AgentToolExecutor =
        AgentToolExecutor(getApplication(), riceConfig.value.proxyPort)

    fun refreshWorkspaceFiles() {
        _workspaceFiles.value = currentExecutor().listWorkspaceFiles()
    }

    fun updateAgentConfig(transform: (AgentConfig) -> AgentConfig) {
        viewModelScope.launch {
            agentRepo.updateConfig(transform)
        }
    }

    fun refreshRsiPlaybook() {
        viewModelScope.launch {
            rsiRepo.refreshFromDisk(agentConfig.value.rsiTokenCap)
        }
    }

    fun saveRsiMarkdown(rawMarkdown: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            rsiRepo.saveManualMarkdown(rawMarkdown, agentConfig.value.rsiTokenCap)
                .onSuccess { st -> onResult("Saved RSI.md v${st.version} (${st.tokenEstimate}/${st.tokenCap} tok)") }
                .onFailure { err -> onResult("Save failed: ${err.message ?: "invalid content"}") }
        }
    }

    fun toggleRsiRulePin(ruleId: String) {
        viewModelScope.launch {
            rsiRepo.toggleRulePin(ruleId, agentConfig.value.rsiTokenCap)
        }
    }

    fun deleteRsiRule(ruleId: String) {
        viewModelScope.launch {
            rsiRepo.deleteRule(ruleId, agentConfig.value.rsiTokenCap)
        }
    }

    fun restoreRsiSnapshot(version: Int, onResult: (String) -> Unit) {
        viewModelScope.launch {
            rsiRepo.restoreSnapshot(version, agentConfig.value.rsiTokenCap)
                .onSuccess { st -> onResult("Restored v$version as RSI v${st.version}") }
                .onFailure { err -> onResult("Restore failed: ${err.message}") }
        }
    }

    fun resetRsiPlaybook(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val st = rsiRepo.resetToStarter(agentConfig.value.rsiTokenCap)
            onResult("Reset RSI playbook to v${st.version}")
        }
    }

    fun reflectRsiNow(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val trace = rsiRepo.getLastTrace()
            if (trace == null) {
                onResult("Run a task first so there is a trace to reflect on.")
                return@launch
            }
            val allProviders = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
            val cfg = riceConfig.value
            val selectedProv = allProviders.firstOrNull { it.id == cfg.activeProviderId }
                ?: allProviders.firstOrNull { it.id == "pollinations" || it.apiFormat == "FIREBASE_AI" || (it.apiKey.isNotBlank() && it.apiKey != "zero-key") }
            if (selectedProv == null) {
                onResult("No usable provider enabled for reflection.")
                return@launch
            }
            val model = if (selectedProv.id == cfg.activeProviderId && cfg.activeModelId.isNotBlank()) {
                cfg.activeModelId
            } else {
                selectedProv.defaultModelId
            }
            val res = rsiReflector.runReflectionNow(
                trace = trace,
                provider = selectedProv,
                targetModel = model,
                allProviders = allProviders,
                tokenCap = agentConfig.value.rsiTokenCap
            )
            onResult(res?.summary ?: "Reflection complete (no new delta).")
        }
    }

    fun toggleAgentSkill(skillId: String, enabled: Boolean) {
        updateAgentConfig { cfg ->
            cfg.copy(skills = cfg.skills.map { if (it.id == skillId) it.copy(isEnabled = enabled) else it })
        }
    }

    fun addCustomSkill(name: String, description: String, instructions: String) {
        val skill = AgentSkill(
            id = "custom_${UUID.randomUUID().toString().take(6)}",
            name = name,
            source = "Custom Skill",
            description = description.ifBlank { instructions.take(72) },
            instructions = instructions,
            isEnabled = true
        )
        updateAgentConfig { cfg -> cfg.copy(skills = cfg.skills + skill) }
    }

    fun deleteSkill(skillId: String) {
        updateAgentConfig { cfg -> cfg.copy(skills = cfg.skills.filterNot { it.id == skillId }) }
    }

    fun toggleMcpServer(mcpId: String, enabled: Boolean) {
        updateAgentConfig { cfg ->
            cfg.copy(mcpServers = cfg.mcpServers.map { if (it.id == mcpId) it.copy(isEnabled = enabled) else it })
        }
    }

    fun addMcpServer(name: String, url: String, authHeader: String, description: String) {
        val srv = McpServerConfig(
            id = "mcp_${UUID.randomUUID().toString().take(6)}",
            name = name,
            sourceRepo = "Custom HTTP MCP",
            url = url,
            authHeader = authHeader,
            description = description.ifBlank { "Custom remote MCP endpoint" },
            isBuiltIn = false,
            isEnabled = true,
            lastStatus = "Added (tap Test)"
        )
        updateAgentConfig { cfg -> cfg.copy(mcpServers = cfg.mcpServers + srv) }
    }

    fun deleteMcpServer(mcpId: String) {
        updateAgentConfig { cfg -> cfg.copy(mcpServers = cfg.mcpServers.filterNot { it.id == mcpId && !it.isBuiltIn }) }
    }

    fun testMcpServer(mcpId: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val srv = agentConfig.value.mcpServers.firstOrNull { it.id == mcpId } ?: return@launch
            mcpClient.discoverTools(srv)
                .onSuccess { tools ->
                    val names = tools.map { it.toolName }
                    updateAgentConfig { cfg ->
                        cfg.copy(mcpServers = cfg.mcpServers.map {
                            if (it.id == mcpId) it.copy(discoveredTools = names, lastStatus = "Connected (${names.size} tools)", isEnabled = true) else it
                        })
                    }
                    onResult("MCP connected: ${names.size} tools discovered")
                }
                .onFailure { err ->
                    updateAgentConfig { cfg ->
                        cfg.copy(mcpServers = cfg.mcpServers.map {
                            if (it.id == mcpId) it.copy(lastStatus = "Error: ${err.message?.take(50)}") else it
                        })
                    }
                    onResult("MCP test failed: ${err.message}")
                }
        }
    }

    fun runQuickPhoneCheck(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val out = currentExecutor().executeToolCall(
                AgentToolCall("device_status", "{}"),
                agentConfig.value
            )
            onResult(out.lines().take(4).joinToString(" "))
        }
    }

    fun deleteWorkspaceFile(path: String) {
        currentExecutor().deleteWorkspaceFile(path)
        refreshWorkspaceFiles()
    }

    fun resetAgentDefaults() {
        updateAgentConfig { AgentConfig() }
    }

    // --- Mobile Computer Use Engine ---

    private fun currentSafController(): SafFileController =
        SafFileController(getApplication(), riceConfig.value.proxyPort)

    fun refreshComputerUseDashboard() {
        viewModelScope.launch {
            SafetyPolicyManager.refreshDashboard(getApplication(), currentSafController())
        }
    }

    fun toggleAllowComputerUse(enabled: Boolean) {
        updateAgentConfig { it.copy(allowComputerUse = enabled) }
    }

    fun setConfirmationPolicy(requireConfirmation: Boolean) {
        SafetyPolicyManager.setConfirmationPolicy(requireConfirmation)
        updateAgentConfig { it.copy(requireApprovalForConsequential = requireConfirmation) }
    }

    fun resolveToolApproval(approvalId: String, approved: Boolean) {
        SafetyPolicyManager.resolveApproval(approvalId, approved)
        refreshComputerUseDashboard()
    }

    fun emergencyStopComputerUse() {
        SafetyPolicyManager.emergencyStop(getApplication())
        streamJob?.cancel()
        streamJob = null
        _isStreaming.value = false
        refreshComputerUseDashboard()
    }

    fun openAccessibilitySettings() {
        AccessibilityController.openAccessibilitySettings(getApplication())
    }

    fun onMediaProjectionConsentResult(resultCode: Int, data: Intent?) {
        if (resultCode == android.app.Activity.RESULT_OK && data != null) {
            ScreenCaptureService.startWithConsent(getApplication(), resultCode, data)
            viewModelScope.launch {
                delay(450)
                refreshComputerUseDashboard()
            }
        }
    }

    fun stopScreenCapture() {
        ScreenCaptureManager.stopCapture(getApplication())
        refreshComputerUseDashboard()
    }

    fun onSafFolderPicked(uri: Uri) {
        viewModelScope.launch {
            currentSafController().registerGrantedTreeUri(uri)
            refreshComputerUseDashboard()
            openCodeManager.refreshTermuxDiagnostics()
        }
    }

    fun removeSafFolder(id: String) {
        viewModelScope.launch {
            currentSafController().removeGrantedRoot(id)
            refreshComputerUseDashboard()
            openCodeManager.refreshTermuxDiagnostics()
        }
    }

    fun stopTerminalProcess(processId: String) {
        TerminalExecutionEngine(getApplication()).stopProcess(processId)
        refreshComputerUseDashboard()
    }

    fun deleteAgentTask(taskId: String) {
        viewModelScope.launch {
            db.taskDao().deleteTask(taskId)
        }
    }

    fun startComputerUseTask(rawGoal: String, onNotify: (String) -> Unit = {}) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return
        viewModelScope.launch {
            val allProviders = db.providerConfigDao().getAllOnce().filter { it.isEnabled }
            val cfg = riceConfig.value
            val agentCfg = agentConfig.value
            val firebaseReady = runCatching {
                com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()
            }.getOrDefault(false)

            val selectedProv = allProviders.firstOrNull { it.id == cfg.activeProviderId }
            val chosenPair: Pair<ProviderConfigEntity, String>? = when {
                selectedProv != null && selectedProv.apiFormat == "FIREBASE_AI" && firebaseReady -> {
                    selectedProv to cfg.activeModelId.ifBlank { selectedProv.defaultModelId }
                }
                selectedProv != null && (selectedProv.id == "pollinations" || (selectedProv.apiKey.isNotBlank() && selectedProv.apiKey != "zero-key")) -> {
                    selectedProv to cfg.activeModelId.ifBlank { selectedProv.defaultModelId }
                }
                else -> {
                    val fb = allProviders.firstOrNull {
                        (it.apiFormat == "FIREBASE_AI" && firebaseReady) ||
                            it.id == "pollinations" ||
                            (it.apiKey.isNotBlank() && it.apiKey != "zero-key" && it.id != "ollama")
                    }
                    fb?.let { it to it.defaultModelId }
                }
            }

            if (chosenPair == null) {
                onNotify("No usable AI provider enabled. Check Provider Keys or enable Pollinations Zero-Key.")
                return@launch
            }

            val (provider, targetModel) = chosenPair
            val taskId = "task_${UUID.randomUUID().toString().take(8)}"
            SafetyPolicyManager.resetEmergencyFlag()
            SafetyPolicyManager.setConfirmationPolicy(agentCfg.requireApprovalForConsequential)

            val engine = ComputerUseEngine(getApplication(), cfg.proxyPort)
            val job = viewModelScope.launch {
                try {
                    val outcome = engine.runAutonomousLoop(
                        taskId = taskId,
                        goal = goal,
                        provider = provider,
                        targetModel = targetModel,
                        allProviders = allProviders,
                        baseSystemPrompt = "",
                        initialTurns = listOf(SimpleChatTurn("user", goal)),
                        agentConfig = agentCfg,
                        callbacks = ComputerUseLoopCallbacks(
                            onToolStart = { _, _ -> refreshComputerUseDashboard() },
                            onToolFinished = { _, _, _, _ -> refreshComputerUseDashboard() }
                        )
                    )
                    when (outcome) {
                        is ComputerUseEngine.LoopOutcome.Completed -> onNotify("Computer Use task completed")
                        is ComputerUseEngine.LoopOutcome.Stopped -> onNotify("Computer Use task stopped")
                        is ComputerUseEngine.LoopOutcome.Error -> onNotify("Task failed: ${outcome.message.take(90)}")
                    }
                } finally {
                    SafetyPolicyManager.clearTaskJob(taskId)
                    refreshComputerUseDashboard()
                }
            }
            SafetyPolicyManager.registerTaskJob(taskId, goal, job)
            onNotify("Started autonomous task: ${goal.take(48)}")
        }
    }

    fun ensureProxyRunningAndOpenUrl(url: String) {
        viewModelScope.launch {
            if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
                if (proxyState.value.status != ProxyStatus.RUNNING) {
                    startLocalProxy()
                    var waited = 0
                    while (proxyState.value.status != ProxyStatus.RUNNING && waited < 3500) {
                        delay(200)
                        waited += 200
                    }
                }
            }
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                getApplication<Application>().startActivity(intent)
            }
        }
    }

    // --- OpenCode V2 Runtime Bridge (Phase 1 Diagnostic & Non-Primary) ---

    fun selectRuntimeMode(mode: RuntimeMode) {
        updateRice { it.copy(runtimeModeId = mode.id) }
        openCodeManager.setRuntimeMode(mode, riceConfig.value.openCodeRemoteUrl)
    }

    fun updateOpenCodeRemoteUrl(url: String) {
        updateRice { it.copy(openCodeRemoteUrl = url.trim()) }
        openCodeManager.setRemoteUrl(url)
    }

    fun updateOpenCodeServerPassword(password: String) {
        openCodeManager.setServerPassword(password)
    }

    fun refreshTermuxCheck() {
        openCodeManager.refreshTermuxDiagnostics()
    }

    fun openCodeNativeSetupCommand(): String = openCodeManager.buildNativeBionicSetupCommand()

    fun openCodeProotSetupCommand(): String = openCodeManager.buildProotFallbackSetupCommand()

    fun launchTermuxOpenCode(onNotify: (String) -> Unit = {}) {
        openCodeManager.launchTermuxServe()
            .onSuccess { onNotify(it) }
            .onFailure { onNotify(it.message ?: "Failed to launch Termux OpenCode") }
    }

    fun probeOpenCodeHealth() {
        openCodeManager.probeHealthOnce()
    }

    fun createOpenCodeSession() {
        openCodeManager.createVerificationSession()
    }

    fun sendOpenCodeTestPrompt(prompt: String) {
        openCodeManager.sendVerificationPrompt(prompt)
    }

    fun interruptOpenCodeSession() {
        openCodeManager.interruptActiveSession()
    }

    fun disconnectOpenCode() {
        openCodeManager.disconnect()
    }

    fun resolveOpenCodePermission(reply: OpenCodePermissionReply) {
        openCodeManager.resolvePermission(reply)
    }

    fun toggleOpenCodeChecklist(itemId: String, verified: Boolean) {
        openCodeManager.toggleChecklistVerified(itemId, verified)
    }

    fun refreshOpenCodeMessages() {
        openCodeManager.refreshSessionMessages()
    }

    fun runOpenCodeDeviceTest(testId: String) {
        openCodeManager.runSingleDeviceTest(testId)
    }

    fun runAllOpenCodeDeviceTests() {
        openCodeManager.runAllDeviceVerificationTests()
    }

    fun syncOpenCodeWorkspace(onNotify: (String) -> Unit = {}) {
        viewModelScope.launch {
            val res = openCodeManager.syncWorkspaceConfigSuspend(
                providers = db.providerConfigDao().getAllOnce(),
                agentConfig = agentRepo.getConfigOnce(),
                proxyPort = riceConfig.value.proxyPort
            )
            onNotify(res.detail)
        }
    }

    fun openCodeVerificationReport(): String = openCodeManager.buildVerificationReportText()

    // --- Intelligence DB, Reasoning Graph & Online Trainer ---

    fun runTrainerDrillNow(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = trainerScheduler.runSingleDrillNow(
                agentConfig = agentConfig.value,
                providers = db.providerConfigDao().getAllOnce(),
                activeProviderId = riceConfig.value.activeProviderId,
                activeModelId = riceConfig.value.activeModelId
            )
            if (res != null) {
                onResult("Drill ${res.outcome} (${res.score}/100) · Tier ${res.tier}")
            } else {
                onResult(intelRepo.trainerStatus.value.lastMessage)
            }
        }
    }

    fun toggleGraphNodePin(nodeId: String) {
        viewModelScope.launch {
            intelRepo.togglePinNode(nodeId)
        }
    }

    fun deleteGraphNode(nodeId: String) {
        viewModelScope.launch {
            intelRepo.deleteNode(nodeId)
        }
    }

    fun pruneIntelligenceGraph(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val removed = intelRepo.pruneWeakNodes()
            onResult(if (removed > 0) "Pruned $removed weak graph node(s)" else "Graph is already clean")
        }
    }

    fun exportIntelligenceGraph(onResult: (String) -> Unit) {
        viewModelScope.launch {
            intelRepo.exportToSharedFolder()
                .onSuccess { path -> onResult("Exported graph JSON to $path") }
                .onFailure { err -> onResult("Export failed: ${err.message ?: "storage error"}") }
        }
    }

    fun resetIntelligenceDb(onResult: (String) -> Unit) {
        viewModelScope.launch {
            intelRepo.resetIntelligenceDatabase()
            onResult("Intelligence DB reset to starter graph")
        }
    }

    override fun onCleared() {
        trainerScheduler.stop()
        runCatching { fallbackServer?.destroy() }
        fallbackServer = null
        super.onCleared()
    }
}
