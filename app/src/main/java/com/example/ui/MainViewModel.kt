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
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.RepoBookmarkEntity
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
import com.example.proxy.LocalHttpProxyServer
import com.example.proxy.LocalProxyService
import com.example.proxy.ProxyRuntimeManager
import com.example.proxy.ProxyRuntimeState
import com.example.proxy.ProxyStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
    private var fallbackServer: LocalHttpProxyServer? = null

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
        }
        viewModelScope.launch {
            AgentRepository.workspaceVersion.collect {
                refreshWorkspaceFiles()
            }
        }
    }

    fun startLocalProxy() {
        val port = riceConfig.value.proxyPort
        runCatching { LocalProxyService.start(getApplication(), port) }
            .onFailure {
                // Fallback to direct in-process proxy server if ForegroundService start is restricted
                startInProcessFallback(port)
            }
        viewModelScope.launch {
            repeat(6) {
                delay(350)
                if (proxyState.value.status == ProxyStatus.RUNNING) {
                    refreshModelsFromEndpoint(proxyState.value.localUrl)
                    return@launch
                }
            }
            if (proxyState.value.status != ProxyStatus.RUNNING) {
                startInProcessFallback(port)
                refreshModelsFromEndpoint(proxyState.value.localUrl)
            }
        }
    }

    private fun startInProcessFallback(port: Int) {
        viewModelScope.launch {
            val res = syncService.syncFromRepo()
            ProxyRuntimeManager.updateSyncedCounts(res.providersCount, res.modelsCount, res.summary)
            fallbackServer?.stop()
            val srv = LocalHttpProxyServer(getApplication(), port)
            fallbackServer = srv
            srv.start()
                .onSuccess {
                    ProxyRuntimeManager.setStatus(ProxyStatus.RUNNING, port = port, summary = res.summary)
                }
                .onFailure { err ->
                    ProxyRuntimeManager.setStatus(
                        ProxyStatus.ERROR,
                        port = port,
                        errorMessage = err.message ?: "Failed to bind port $port"
                    )
                }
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
        streamJob?.cancel()
        streamJob = null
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
            // Auto-start embedded local proxy if user sends a message while stopped
            if (!cfg.useExternalServer && proxyState.value.status != ProxyStatus.RUNNING) {
                startLocalProxy()
                var waited = 0
                while (proxyState.value.status != ProxyStatus.RUNNING && waited < 4000) {
                    delay(200)
                    waited += 200
                }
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

            // Update session title if first message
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

            val turns = historyMsgs.map { m ->
                SimpleChatTurn(
                    role = m.role,
                    content = if (m.id == userMsg.id) userPromptWithContext else m.content
                )
            }

            _isStreaming.value = true
            _streamingText.value = ""
            _streamingThinking.value = ""

            var finalTokensIn = 0
            var finalTokensOut = 0
            var streamErr: String? = null

            proxyClient.streamMessages(
                baseUrl = activeEndpointUrl(),
                modelId = selectedModelSpec,
                systemPrompt = session?.systemPrompt ?: "You are a concise, expert software engineer.",
                messages = turns
            ).collect { evt ->
                when (evt) {
                    is StreamChunkEvent.ThinkingDelta -> _streamingThinking.update { it + evt.text }
                    is StreamChunkEvent.TextDelta -> _streamingText.update { it + evt.text }
                    is StreamChunkEvent.Completed -> {
                        finalTokensIn = evt.inputTokens
                        finalTokensOut = evt.outputTokens
                    }
                    is StreamChunkEvent.Error -> {
                        streamErr = evt.message
                    }
                }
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
}
