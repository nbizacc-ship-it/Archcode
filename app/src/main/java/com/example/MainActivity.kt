package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.proxy.configureAppCheck
import com.example.ui.MainViewModel
import com.example.ui.components.AdaptiveBottomDock
import com.example.ui.components.AdaptiveSideRail
import com.example.ui.components.AppRoutes
import com.example.ui.components.WaybarStatusStrip
import com.example.ui.screens.AgentStudioScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.GitHubExplorerScreen
import com.example.ui.screens.ModelSwitcherBottomSheet
import com.example.ui.screens.ProxyLauncherScreen
import com.example.ui.screens.RiceStudioScreen
import com.example.ui.theme.ArchCodeTheme
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        setContent {
            ArchCodeApp()
        }
    }
}

@Composable
fun ArchCodeApp(vm: MainViewModel = viewModel()) {
    val riceConfig by vm.riceConfig.collectAsStateWithLifecycle()
    val proxyState by vm.proxyState.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeSessionId by vm.activeSessionId.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val totalTokens by vm.totalTokens.collectAsStateWithLifecycle()
    val isStreaming by vm.isStreaming.collectAsStateWithLifecycle()
    val streamingText by vm.streamingText.collectAsStateWithLifecycle()
    val streamingThinking by vm.streamingThinking.collectAsStateWithLifecycle()
    val chatError by vm.chatError.collectAsStateWithLifecycle()
    val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    val discoveredModels by vm.discoveredModels.collectAsStateWithLifecycle()
    val githubState by vm.githubState.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val agentConfig by vm.agentConfig.collectAsStateWithLifecycle()
    val workspaceFiles by vm.workspaceFiles.collectAsStateWithLifecycle()
    val agentToolLogs by vm.agentToolLogs.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showGlobalModelSheet by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ -> vm.startLocalProxy() }
    )

    fun startProxyWithPermissionCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        vm.startLocalProxy()
    }

    fun showToast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppRoutes.PROXY

    fun navigateTab(route: String) {
        if (route == currentRoute) return
        navController.navigate(route) {
            popUpTo(AppRoutes.PROXY) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    ArchCodeTheme(riceConfig = riceConfig) {
        val tokens = LocalRiceTokens.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.background)
        ) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = tokens.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    WaybarStatusStrip(
                        proxyState = proxyState,
                        activeModel = riceConfig.activeModelId,
                        totalTokens = totalTokens,
                        activeRepoBranch = githubState.branch,
                        onModelClick = { showGlobalModelSheet = true },
                        onStatusClick = { navigateTab(AppRoutes.PROXY) }
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        AdaptiveBottomDock(
                            currentRoute = currentRoute,
                            onNavigate = ::navigateTab
                        )
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        AdaptiveSideRail(
                            currentRoute = currentRoute,
                            onNavigate = ::navigateTab
                        )
                    }

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = AppRoutes.PROXY,
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 840.dp)
                        ) {
                            composable(AppRoutes.PROXY) {
                                ProxyLauncherScreen(
                                    proxyState = proxyState,
                                    riceConfig = riceConfig,
                                    providers = providers,
                                    totalTokens = totalTokens,
                                    onStartProxy = ::startProxyWithPermissionCheck,
                                    onStopProxy = vm::stopLocalProxy,
                                    onSyncRepo = vm::syncRepoProviders,
                                    onSaveProvider = vm::saveProviderConfig,
                                    onUpdateRice = vm::updateRice,
                                    onOpenChatTab = { navigateTab(AppRoutes.CHAT) },
                                    onOpenRiceTab = { navigateTab(AppRoutes.RICE) },
                                    onNotify = ::showToast
                                )
                            }
                            composable(AppRoutes.CHAT) {
                                ChatScreen(
                                    riceConfig = riceConfig,
                                    proxyState = proxyState,
                                    providers = providers,
                                    sessions = sessions,
                                    activeSessionId = activeSessionId,
                                    messages = messages,
                                    totalTokens = totalTokens,
                                    isStreaming = isStreaming,
                                    streamingText = streamingText,
                                    streamingThinking = streamingThinking,
                                    chatError = chatError,
                                    pendingAttachments = pendingAttachments,
                                    discoveredModels = discoveredModels,
                                    showModelSheet = showGlobalModelSheet,
                                    onSetShowModelSheet = { showGlobalModelSheet = it },
                                    onSendMessage = vm::sendMessage,
                                    onStopStreaming = vm::stopStreaming,
                                    onSelectModel = vm::selectModel,
                                    onNewSession = vm::createNewSession,
                                    onSelectSession = vm::selectSession,
                                    onDeleteSession = vm::deleteSession,
                                    onRemoveAttachment = vm::removePendingAttachment,
                                    onDismissError = vm::clearChatError,
                                    onOpenRepos = { navigateTab(AppRoutes.REPOS) },
                                    onOpenProxy = { navigateTab(AppRoutes.PROXY) },
                                    onNotify = ::showToast
                                )
                            }
                            composable(AppRoutes.AGENT) {
                                AgentStudioScreen(
                                    agentConfig = agentConfig,
                                    workspaceFiles = workspaceFiles,
                                    toolLogs = agentToolLogs,
                                    proxyPort = riceConfig.proxyPort,
                                    onRefreshWorkspace = vm::refreshWorkspaceFiles,
                                    onUpdateConfig = vm::updateAgentConfig,
                                    onToggleSkill = vm::toggleAgentSkill,
                                    onAddSkill = vm::addCustomSkill,
                                    onDeleteSkill = vm::deleteSkill,
                                    onToggleMcp = vm::toggleMcpServer,
                                    onAddMcp = vm::addMcpServer,
                                    onDeleteMcp = vm::deleteMcpServer,
                                    onTestMcp = { id -> vm.testMcpServer(id, ::showToast) },
                                    onRunPhoneTest = { vm.runQuickPhoneCheck(::showToast) },
                                    onOpenLocalUrl = vm::ensureProxyRunningAndOpenUrl,
                                    onDeleteWorkspaceFile = vm::deleteWorkspaceFile,
                                    onResetDefaults = vm::resetAgentDefaults,
                                    onNotify = ::showToast
                                )
                            }
                            composable(AppRoutes.REPOS) {
                                GitHubExplorerScreen(
                                    state = githubState,
                                    bookmarks = bookmarks,
                                    githubToken = riceConfig.githubToken,
                                    onOpenRepoInput = vm::parseAndOpenRepo,
                                    onSelectBookmark = vm::loadRepo,
                                    onSelectBranch = vm::selectBranch,
                                    onOpenItem = vm::openTreeItem,
                                    onNavigatePath = vm::navigateRepoToPath,
                                    onNavigateUp = vm::navigateRepoUp,
                                    onAttachFileToChat = {
                                        if (vm.attachOpenedFileToChat()) {
                                            showToast("Attached file to Chat context")
                                            navigateTab(AppRoutes.CHAT)
                                        }
                                    },
                                    onSaveGitHubToken = { tok ->
                                        vm.updateRice { it.copy(githubToken = tok) }
                                        showToast("GitHub token updated")
                                    }
                                )
                            }
                            composable(AppRoutes.RICE) {
                                RiceStudioScreen(
                                    riceConfig = riceConfig,
                                    proxyState = proxyState,
                                    providers = providers,
                                    totalTokens = totalTokens,
                                    onUpdateRice = vm::updateRice,
                                    onApplyPreset = vm::applyPreset,
                                    onImportDotfiles = vm::importDotfiles,
                                    onNotify = ::showToast
                                )
                            }
                        }
                    }
                }
            }

            if (showGlobalModelSheet && currentRoute != AppRoutes.CHAT) {
                ModelSwitcherBottomSheet(
                    providers = providers,
                    discoveredModels = discoveredModels,
                    activeProviderId = riceConfig.activeProviderId,
                    activeModelId = riceConfig.activeModelId,
                    onSelect = { provId, modId ->
                        vm.selectModel(provId, modId)
                        showGlobalModelSheet = false
                        showToast("Switched to $modId")
                    },
                    onDismiss = { showGlobalModelSheet = false }
                )
            }
        }
    }
}
