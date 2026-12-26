package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
    val rsiState by vm.rsiState.collectAsStateWithLifecycle()
    val graphNodes by vm.graphNodes.collectAsStateWithLifecycle()
    val graphEdges by vm.graphEdges.collectAsStateWithLifecycle()
    val trainerDrills by vm.trainerDrills.collectAsStateWithLifecycle()
    val growthSnapshots by vm.growthSnapshots.collectAsStateWithLifecycle()
    val subAgentRuns by vm.subAgentRuns.collectAsStateWithLifecycle()
    val activeSubAgents by vm.activeSubAgents.collectAsStateWithLifecycle()
    val trainerStatus by vm.trainerStatus.collectAsStateWithLifecycle()
    val safetyDashboard by vm.safetyDashboard.collectAsStateWithLifecycle()
    val screenCaptureState by vm.screenCaptureState.collectAsStateWithLifecycle()
    val recentTasks by vm.recentTasks.collectAsStateWithLifecycle()
    val persistedToolLogs by vm.persistedToolLogs.collectAsStateWithLifecycle()
    val openCodeState by vm.openCodeState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showGlobalModelSheet by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ -> vm.startLocalProxy() }
    )

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { res ->
            vm.onMediaProjectionConsentResult(res.resultCode, res.data)
            if (res.resultCode == android.app.Activity.RESULT_OK) {
                snackbarHostState.currentSnackbarData?.dismiss()
                scope.launch { snackbarHostState.showSnackbar("Screen Vision active") }
            }
        }
    )

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                vm.onSafFolderPicked(uri)
                scope.launch { snackbarHostState.showSnackbar("Granted folder access to ArchCode Agent") }
            }
        }
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    com.example.agent.trainer.OnlineTrainerScheduler.isAppForeground = true
                    vm.refreshComputerUseDashboard()
                    vm.refreshTermuxCheck()
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    com.example.agent.trainer.OnlineTrainerScheduler.isAppForeground = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
    val currentRoute = backStackEntry?.destination?.route ?: AppRoutes.CHAT

    fun navigateTab(route: String) {
        if (route == currentRoute) return
        navController.navigate(route) {
            popUpTo(AppRoutes.CHAT) { saveState = true }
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
                    Column(modifier = Modifier.fillMaxWidth()) {
                        WaybarStatusStrip(
                            proxyState = proxyState,
                            activeModel = riceConfig.activeModelId,
                            totalTokens = totalTokens,
                            activeRepoBranch = githubState.branch,
                            onModelClick = { showGlobalModelSheet = true },
                            onStatusClick = { navigateTab(AppRoutes.PROXY) }
                        )
                        if (safetyDashboard.isTaskRunning) {
                            val barShape = RoundedCornerShape(tokens.cornerRadius)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .clip(barShape)
                                    .background(tokens.accent.copy(alpha = 0.14f))
                                    .border(1.dp, tokens.accent.copy(alpha = 0.6f), barShape)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "AGENT: ${safetyDashboard.activeTaskCurrentAction}",
                                    fontFamily = tokens.codeFont,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        vm.emergencyStopComputerUse()
                                        showToast("Emergency STOP triggered")
                                    },
                                    shape = barShape,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.statusRed,
                                        contentColor = tokens.background
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .testTag("global_emergency_stop_button")
                                ) {
                                    Icon(Icons.Default.StopCircle, contentDescription = "Emergency stop", modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("STOP", fontFamily = tokens.codeFont, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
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
                            startDestination = AppRoutes.CHAT,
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
                                    onNotify = ::showToast,
                                    openCodeState = openCodeState,
                                    onSelectRuntimeMode = vm::selectRuntimeMode,
                                    onResolveOpenCodePermission = vm::resolveOpenCodePermission,
                                    onOpenAgentHub = { navigateTab(AppRoutes.AGENT) },
                                    accessibilityReady = safetyDashboard.accessibilityBound,
                                    onEnableAccessibility = {
                                        vm.openAccessibilitySettings()
                                        showToast("Enable 'ArchCode Computer Use' for live taps, Gboard & Send")
                                    }
                                )
                            }
                            composable(AppRoutes.AGENT) {
                                AgentStudioScreen(
                                    agentConfig = agentConfig,
                                    workspaceFiles = workspaceFiles,
                                    toolLogs = agentToolLogs,
                                    proxyPort = riceConfig.proxyPort,
                                    safetyDashboard = safetyDashboard,
                                    screenCaptureState = screenCaptureState,
                                    recentTasks = recentTasks,
                                    persistedLogs = persistedToolLogs,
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
                                    onToggleComputerUse = vm::toggleAllowComputerUse,
                                    onSetConfirmationPolicy = vm::setConfirmationPolicy,
                                    onStartComputerUseTask = { goal -> vm.startComputerUseTask(goal, ::showToast) },
                                    onEmergencyStop = {
                                        vm.emergencyStopComputerUse()
                                        showToast("Emergency STOP executed")
                                    },
                                    onResolveApproval = vm::resolveToolApproval,
                                    onOpenAccessibilitySettings = {
                                        vm.openAccessibilitySettings()
                                        showToast("Enable 'ArchCode Computer Use' in Accessibility Settings")
                                    },
                                    onRequestScreenCapture = {
                                        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                                    },
                                    onStopScreenCapture = {
                                        vm.stopScreenCapture()
                                        showToast("Screen Capture stopped")
                                    },
                                    onRequestSafFolder = { safFolderLauncher.launch(null) },
                                    onRemoveSafFolder = vm::removeSafFolder,
                                    onStopProcess = vm::stopTerminalProcess,
                                    onDeleteTask = vm::deleteAgentTask,
                                    onRefreshDashboard = vm::refreshComputerUseDashboard,
                                    openCodeState = openCodeState,
                                    openCodeRemoteUrl = riceConfig.openCodeRemoteUrl,
                                    openCodeNativeCommand = vm.openCodeNativeSetupCommand(),
                                    openCodeProotCommand = vm.openCodeProotSetupCommand(),
                                    onSelectRuntimeMode = vm::selectRuntimeMode,
                                    onUpdateOpenCodeRemoteUrl = vm::updateOpenCodeRemoteUrl,
                                    onUpdateOpenCodePassword = vm::updateOpenCodeServerPassword,
                                    onRefreshTermuxCheck = vm::refreshTermuxCheck,
                                    onLaunchTermuxOpenCode = { vm.launchTermuxOpenCode(::showToast) },
                                    onProbeOpenCodeHealth = vm::probeOpenCodeHealth,
                                    onCreateOpenCodeSession = vm::createOpenCodeSession,
                                    onSendOpenCodeTestPrompt = vm::sendOpenCodeTestPrompt,
                                    onInterruptOpenCodeSession = vm::interruptOpenCodeSession,
                                    onDisconnectOpenCode = vm::disconnectOpenCode,
                                    onRefreshOpenCodeMessages = vm::refreshOpenCodeMessages,
                                    onRunOpenCodeDeviceTest = vm::runOpenCodeDeviceTest,
                                    onRunAllOpenCodeDeviceTests = vm::runAllOpenCodeDeviceTests,
                                    openCodeVerificationReport = vm.openCodeVerificationReport(),
                                    onResolveOpenCodePermission = vm::resolveOpenCodePermission,
                                    onToggleOpenCodeChecklist = vm::toggleOpenCodeChecklist,
                                    onSyncOpenCodeWorkspace = { vm.syncOpenCodeWorkspace(::showToast) },
                                    rsiState = rsiState,
                                    onRefreshRsi = vm::refreshRsiPlaybook,
                                    onSaveRsiMarkdown = { md -> vm.saveRsiMarkdown(md, ::showToast) },
                                    onToggleRsiPin = vm::toggleRsiRulePin,
                                    onDeleteRsiRule = vm::deleteRsiRule,
                                    onRestoreRsiSnapshot = { ver -> vm.restoreRsiSnapshot(ver, ::showToast) },
                                    onResetRsiPlaybook = { vm.resetRsiPlaybook(::showToast) },
                                    onReflectRsiNow = { vm.reflectRsiNow(::showToast) },
                                    graphNodes = graphNodes,
                                    graphEdges = graphEdges,
                                    trainerDrills = trainerDrills,
                                    growthSnapshots = growthSnapshots,
                                    subAgentRuns = subAgentRuns,
                                    activeSubAgents = activeSubAgents,
                                    trainerStatus = trainerStatus,
                                    onRunTrainerDrill = { vm.runTrainerDrillNow(::showToast) },
                                    onToggleGraphNodePin = vm::toggleGraphNodePin,
                                    onDeleteGraphNode = vm::deleteGraphNode,
                                    onPruneIntelligenceGraph = { vm.pruneIntelligenceGraph(::showToast) },
                                    onExportIntelligenceGraph = { vm.exportIntelligenceGraph(::showToast) },
                                    onResetIntelligenceDb = { vm.resetIntelligenceDb(::showToast) },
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

            safetyDashboard.pendingApproval?.let { pending ->
                AlertDialog(
                    onDismissRequest = { vm.resolveToolApproval(pending.id, false) },
                    containerColor = tokens.surface,
                    icon = { Icon(Icons.Default.Security, contentDescription = null, tint = tokens.statusAmber) },
                    title = {
                        Text(
                            text = "Confirm Action: ${pending.canonicalToolName}",
                            fontFamily = tokens.codeFont,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(pending.reason, fontFamily = tokens.uiFont, fontSize = 13.sp, color = tokens.textPrimary)
                            Text(
                                text = pending.argsSummary,
                                fontFamily = tokens.codeFont,
                                fontSize = 11.sp,
                                color = tokens.textMuted,
                                maxLines = 6,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { vm.resolveToolApproval(pending.id, true) },
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
                            modifier = Modifier.testTag("dialog_approve_tool_button")
                        ) {
                            Text("Approve", fontFamily = tokens.codeFont, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        OutlinedButton(
                            onClick = { vm.resolveToolApproval(pending.id, false) },
                            modifier = Modifier.testTag("dialog_deny_tool_button")
                        ) {
                            Text("Deny", fontFamily = tokens.codeFont, color = tokens.statusRed)
                        }
                    }
                )
            }
        }
    }
}
