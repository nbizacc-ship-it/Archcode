package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.AgentConfig
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolLog
import com.example.agent.AgentWorkspaceFile
import com.example.agent.intelligence.GraphEdgeEntity
import com.example.agent.intelligence.GraphNodeEntity
import com.example.agent.intelligence.GrowthSnapshotEntity
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.agent.intelligence.SubAgentRunEntity
import com.example.agent.intelligence.TrainerDrillEntity
import com.example.agent.intelligence.TrainerRuntimeStatus
import com.example.agent.rsi.RsiState
import com.example.agent.subagent.ActiveWorkerState
import com.example.computeruse.SafetyDashboardState
import com.example.computeruse.ScreenCaptureState
import com.example.data.local.AgentTaskEntity
import com.example.data.local.ToolExecutionLogEntity
import com.example.opencode.OpenCodePermissionReply
import com.example.opencode.OpenCodeRuntimeState
import com.example.opencode.RuntimeMode
import com.example.ui.theme.LocalRiceTokens

@Composable
fun AgentStudioScreen(
    agentConfig: AgentConfig,
    workspaceFiles: List<AgentWorkspaceFile>,
    toolLogs: List<AgentToolLog>,
    proxyPort: Int,
    safetyDashboard: SafetyDashboardState,
    screenCaptureState: ScreenCaptureState,
    recentTasks: List<AgentTaskEntity>,
    persistedLogs: List<ToolExecutionLogEntity>,
    onRefreshWorkspace: () -> Unit,
    onUpdateConfig: ((AgentConfig) -> AgentConfig) -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onAddSkill: (String, String, String) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onToggleMcp: (String, Boolean) -> Unit,
    onAddMcp: (String, String, String, String) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onTestMcp: (String) -> Unit,
    onRunPhoneTest: () -> Unit,
    onOpenLocalUrl: (String) -> Unit,
    onDeleteWorkspaceFile: (String) -> Unit,
    onResetDefaults: () -> Unit,
    onToggleComputerUse: (Boolean) -> Unit,
    onSetConfirmationPolicy: (Boolean) -> Unit,
    onStartComputerUseTask: (String) -> Unit,
    onEmergencyStop: () -> Unit,
    onResolveApproval: (String, Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onStopScreenCapture: () -> Unit,
    onRequestSafFolder: () -> Unit,
    onRemoveSafFolder: (String) -> Unit,
    onStopProcess: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onRefreshDashboard: () -> Unit,
    openCodeState: OpenCodeRuntimeState,
    openCodeRemoteUrl: String,
    openCodeNativeCommand: String,
    openCodeProotCommand: String,
    onSelectRuntimeMode: (RuntimeMode) -> Unit,
    onUpdateOpenCodeRemoteUrl: (String) -> Unit,
    onUpdateOpenCodePassword: (String) -> Unit,
    onRefreshTermuxCheck: () -> Unit,
    onLaunchTermuxOpenCode: () -> Unit,
    onProbeOpenCodeHealth: () -> Unit,
    onCreateOpenCodeSession: () -> Unit,
    onSendOpenCodeTestPrompt: (String) -> Unit,
    onInterruptOpenCodeSession: () -> Unit,
    onDisconnectOpenCode: () -> Unit,
    onRefreshOpenCodeMessages: () -> Unit,
    onRunOpenCodeDeviceTest: (String) -> Unit,
    onRunAllOpenCodeDeviceTests: () -> Unit,
    openCodeVerificationReport: String,
    onResolveOpenCodePermission: (OpenCodePermissionReply) -> Unit,
    onToggleOpenCodeChecklist: (String, Boolean) -> Unit,
    onSyncOpenCodeWorkspace: () -> Unit = {},
    rsiState: RsiState = RsiState(),
    onRefreshRsi: () -> Unit = {},
    onSaveRsiMarkdown: (String) -> Unit = {},
    onToggleRsiPin: (String) -> Unit = {},
    onDeleteRsiRule: (String) -> Unit = {},
    onRestoreRsiSnapshot: (Int) -> Unit = {},
    onResetRsiPlaybook: () -> Unit = {},
    onReflectRsiNow: () -> Unit = {},
    graphNodes: List<GraphNodeEntity> = emptyList(),
    graphEdges: List<GraphEdgeEntity> = emptyList(),
    trainerDrills: List<TrainerDrillEntity> = emptyList(),
    growthSnapshots: List<GrowthSnapshotEntity> = emptyList(),
    subAgentRuns: List<SubAgentRunEntity> = emptyList(),
    activeSubAgents: List<ActiveWorkerState> = emptyList(),
    trainerStatus: TrainerRuntimeStatus = TrainerRuntimeStatus(),
    onRunTrainerDrill: () -> Unit = {},
    onToggleGraphNodePin: (String) -> Unit = {},
    onDeleteGraphNode: (String) -> Unit = {},
    onPruneIntelligenceGraph: () -> Unit = {},
    onExportIntelligenceGraph: () -> Unit = {},
    onResetIntelligenceDb: () -> Unit = {},
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var selectedTab by remember { mutableIntStateOf(0) }
    var instructionsDraft by remember(agentConfig.systemInstructions) { mutableStateOf(agentConfig.systemInstructions) }
    var showAddSkillDialog by remember { mutableStateOf(false) }
    var showAddMcpDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshWorkspace()
        onRefreshDashboard()
        onRefreshRsi()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AGENT HUB // TOOLS · SKILLS · MCP",
                            fontFamily = tokens.codeFont,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent
                        )
                        Text(
                            text = "Real tool execution, localhost web hosting, open-source skills, MCP servers, and phone telemetry.",
                            fontFamily = tokens.uiFont,
                            fontSize = 12.sp,
                            color = tokens.textMuted
                        )
                    }
                    IconButton(onClick = {
                        onResetDefaults()
                        onNotify("Reset agent instructions, skills & MCPs to defaults")
                    }) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset agent defaults", tint = tokens.textMuted)
                    }
                }
                val showRsiChip = agentConfig.rsiShowStatusBadges && agentConfig.rsiEnabled
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showRsiChip) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(tokens.accent.copy(alpha = 0.14f))
                                .border(1.dp, tokens.accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .clickable { selectedTab = 5 }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("rsi_header_status_chip"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = "Open RSI playbook", tint = tokens.accent, modifier = Modifier.size(14.dp))
                            val deltaSuffix = if (rsiState.lastDeltaBadge.isNotBlank()) " · ${rsiState.lastDeltaBadge}" else ""
                            Text(
                                text = "RSI v${rsiState.version}$deltaSuffix · ${rsiState.tokenEstimate}/${agentConfig.rsiTokenCap} tok",
                                fontFamily = tokens.codeFont,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.accent
                            )
                        }
                    }
                    val headerMetrics = remember(trainerDrills, graphNodes.size, graphEdges.size, trainerStatus.currentTier) {
                        ReasoningGraphEngine.computeRollingMetrics(trainerDrills, graphNodes.size, graphEdges.size, trainerStatus.currentTier)
                    }
                    val passPct = (headerMetrics.rollingPassRate * 100).toInt()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(tokens.secondaryAccent.copy(alpha = 0.14f))
                            .border(1.dp, tokens.secondaryAccent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable { selectedTab = 6 }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("intelligence_header_iq_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Hub, contentDescription = "Open Intelligence graph", tint = tokens.secondaryAccent, modifier = Modifier.size(14.dp))
                        Text(
                            text = "IQ: ${graphNodes.size}n · ${passPct}% · T${trainerStatus.currentTier}",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.secondaryAccent
                        )
                    }
                }

                AgentToggleRow(
                    title = "General-Purpose Agent Loop",
                    subtitle = "Automatically run workspace, web & phone tools before replying",
                    checked = agentConfig.agentModeEnabled,
                    tag = "toggle_agent_mode",
                    onCheckedChange = { enabled -> onUpdateConfig { it.copy(agentModeEnabled = enabled) } }
                )
                AgentToggleRow(
                    title = "Mobile Phone Tools",
                    subtitle = "Battery, network, storage, clipboard, open URLs/maps & alerts",
                    checked = agentConfig.allowPhoneTools,
                    tag = "toggle_phone_tools",
                    onCheckedChange = { enabled -> onUpdateConfig { it.copy(allowPhoneTools = enabled) } }
                )
                AgentToggleRow(
                    title = "Live Web & GitHub Research",
                    subtitle = "DuckDuckGo/Wikipedia/GitHub search & URL content fetcher",
                    checked = agentConfig.allowWebTools,
                    tag = "toggle_web_tools",
                    onCheckedChange = { enabled -> onUpdateConfig { it.copy(allowWebTools = enabled) } }
                )
                AgentToggleRow(
                    title = "Autonomous Computer Use (${AgentSkillsCatalog.builtInTools().size} Tools)",
                    subtitle = "Human gestures, typing, screen-off WakeLock, audio/alarms, Vision, SAF & shell",
                    checked = agentConfig.allowComputerUse,
                    tag = "toggle_computer_use",
                    onCheckedChange = onToggleComputerUse
                )
                AgentToggleRow(
                    title = "Confirm Consequential Actions",
                    subtitle = "Require explicit Approve/Deny dialog for shell, delete, move, rename, drafts",
                    checked = agentConfig.requireApprovalForConsequential,
                    tag = "toggle_confirm_consequential",
                    onCheckedChange = onSetConfirmationPolicy
                )
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tabs = listOf(
                    "Computer Use" to Icons.Default.TouchApp,
                    "OpenCode V2" to Icons.Default.Terminal,
                    "Localhost Sites (${workspaceFiles.size})" to Icons.Default.Language,
                    "Skills & CLAUDE.md (${agentConfig.skills.count { it.isEnabled }}/${agentConfig.skills.size})" to Icons.Default.Extension,
                    "MCP & Tools (${agentConfig.mcpServers.count { it.isEnabled }}/${agentConfig.mcpServers.size})" to Icons.Default.Hub,
                    "RSI.md (v${rsiState.version})" to Icons.Default.AutoAwesome,
                    "Intelligence (${graphNodes.size}n)" to Icons.Default.Hub
                )
                tabs.forEachIndexed { idx, (label, icon) ->
                    val selected = selectedTab == idx
                    Row(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(shape)
                            .background(if (selected) tokens.accent.copy(alpha = 0.18f) else tokens.surface)
                            .border(1.dp, if (selected) tokens.accent else tokens.border, shape)
                            .clickable { selectedTab = idx }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(icon, contentDescription = label, tint = if (selected) tokens.accent else tokens.textMuted, modifier = Modifier.size(16.dp))
                        Text(
                            text = label,
                            fontFamily = tokens.codeFont,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) tokens.accent else tokens.textPrimary
                        )
                    }
                }
            }
        }

        if (selectedTab == 0) {
            item {
                ComputerUsePanel(
                    safetyDashboard = safetyDashboard,
                    screenCaptureState = screenCaptureState,
                    recentTasks = recentTasks,
                    persistedLogs = persistedLogs,
                    onStartTask = onStartComputerUseTask,
                    onEmergencyStop = onEmergencyStop,
                    onResolveApproval = onResolveApproval,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestScreenCapture = onRequestScreenCapture,
                    onStopScreenCapture = onStopScreenCapture,
                    onRequestSafFolder = onRequestSafFolder,
                    onRemoveSafFolder = onRemoveSafFolder,
                    onStopProcess = onStopProcess,
                    onDeleteTask = onDeleteTask,
                    onRefreshDashboard = onRefreshDashboard
                )
            }
        }

        if (selectedTab == 1) {
            item {
                OpenCodeBridgePanel(
                    state = openCodeState,
                    remoteUrlDraft = openCodeRemoteUrl,
                    nativeSetupCommand = openCodeNativeCommand,
                    prootSetupCommand = openCodeProotCommand,
                    onSelectRuntimeMode = onSelectRuntimeMode,
                    onUpdateRemoteUrl = onUpdateOpenCodeRemoteUrl,
                    onUpdateServerPassword = onUpdateOpenCodePassword,
                    onRefreshTermuxCheck = onRefreshTermuxCheck,
                    onRequestSafFolder = onRequestSafFolder,
                    onLaunchTermuxServer = onLaunchTermuxOpenCode,
                    onProbeHealth = onProbeOpenCodeHealth,
                    onCreateSession = onCreateOpenCodeSession,
                    onSendTestPrompt = onSendOpenCodeTestPrompt,
                    onInterruptSession = onInterruptOpenCodeSession,
                    onDisconnect = onDisconnectOpenCode,
                    onRefreshMessages = onRefreshOpenCodeMessages,
                    onRunDeviceTest = onRunOpenCodeDeviceTest,
                    onRunAllDeviceTests = onRunAllOpenCodeDeviceTests,
                    verificationReportText = openCodeVerificationReport,
                    onResolvePermission = onResolveOpenCodePermission,
                    onToggleChecklist = onToggleOpenCodeChecklist,
                    onSyncWorkspace = onSyncOpenCodeWorkspace,
                    onNotify = onNotify
                )
            }
        }

        if (selectedTab == 2) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LIVE LOCALHOST WORKSPACE (:${proxyPort}/preview/)",
                            fontFamily = tokens.codeFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.secondaryAccent
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = onRefreshWorkspace, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh workspace", tint = tokens.accent, modifier = Modifier.size(18.dp))
                            }
                            Button(
                                onClick = { onOpenLocalUrl("http://127.0.0.1:$proxyPort/preview/") },
                                shape = shape,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                                modifier = Modifier.testTag("open_preview_root_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Open /preview/", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (workspaceFiles.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(tokens.surfaceAlt)
                                .padding(14.dp)
                        ) {
                            Text(
                                text = "No hosted files yet. Ask the agent in Chat or Chrome (e.g. \"Make me a cozy portfolio website\") and it will save real HTML/CSS/JS here and serve it live on http://127.0.0.1:$proxyPort/preview/index.html.",
                                fontFamily = tokens.uiFont,
                                fontSize = 12.sp,
                                color = tokens.textMuted
                            )
                        }
                    } else {
                        workspaceFiles.forEach { file ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(tokens.surfaceAlt)
                                    .border(1.dp, tokens.border, shape)
                                    .clickable { onOpenLocalUrl(file.previewUrl) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Language, contentDescription = null, tint = tokens.statusGreen, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.path,
                                        fontFamily = tokens.codeFont,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${file.sizeBytes} bytes · ${file.previewUrl}",
                                        fontFamily = tokens.codeFont,
                                        fontSize = 10.5.sp,
                                        color = tokens.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { onOpenLocalUrl(file.previewUrl) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Chrome", tint = tokens.accent, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = {
                                        onDeleteWorkspaceFile(file.path)
                                        onNotify("Removed ${file.path}")
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete file", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                            Text(
                                text = "LIVE TOOL EXECUTION LOG",
                                fontFamily = tokens.codeFont,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.accent
                            )
                        }
                        OutlinedButton(
                            onClick = onRunPhoneTest,
                            shape = shape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("test_phone_status_button")
                        ) {
                            Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.secondaryAccent)
                            Spacer(Modifier.width(4.dp))
                            Text("Test Phone Tool", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.secondaryAccent)
                        }
                    }
                    if (toolLogs.isEmpty()) {
                        Text(
                            text = "No tool calls executed yet. Tap 'Test Phone Tool' or ask the Agent to build a site or check battery/network.",
                            fontFamily = tokens.uiFont,
                            fontSize = 12.sp,
                            color = tokens.textMuted
                        )
                    } else {
                        toolLogs.take(12).forEach { log ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(tokens.surfaceAlt)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(log.time, fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.textMuted)
                                Text(
                                    text = log.toolName,
                                    fontFamily = tokens.codeFont,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (log.isError) tokens.statusRed else tokens.statusGreen
                                )
                                Text(
                                    text = log.summary,
                                    fontFamily = tokens.codeFont,
                                    fontSize = 10.5.sp,
                                    color = tokens.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (selectedTab == 3) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AGENT SYSTEM INSTRUCTIONS (CLAUDE.md)",
                            fontFamily = tokens.codeFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.secondaryAccent
                        )
                        Button(
                            onClick = {
                                onUpdateConfig { it.copy(systemInstructions = instructionsDraft) }
                                onNotify("Saved agent instructions")
                            },
                            shape = shape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                            modifier = Modifier.testTag("save_instructions_button")
                        ) {
                            Text("Save", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    OutlinedTextField(
                        value = instructionsDraft,
                        onValueChange = { instructionsDraft = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = tokens.accent,
                            unfocusedBorderColor = tokens.border,
                            focusedTextColor = tokens.textPrimary,
                            unfocusedTextColor = tokens.textPrimary
                        )
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "PRELOADED & CUSTOM SKILLS",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    OutlinedButton(
                        onClick = { showAddSkillDialog = true },
                        shape = shape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("add_skill_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
                        Spacer(Modifier.width(4.dp))
                        Text("New Skill", fontFamily = tokens.codeFont, fontSize = 11.5.sp, color = tokens.accent)
                    }
                }
            }

            items(agentConfig.skills, key = { it.id }) { skill ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, if (skill.isEnabled) tokens.accent.copy(alpha = 0.55f) else tokens.border, shape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = skill.name,
                                fontFamily = tokens.codeFont,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = skill.source,
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.secondaryAccent
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (skill.id.startsWith("custom_")) {
                                IconButton(onClick = { onDeleteSkill(skill.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove skill", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                                }
                            }
                            Switch(
                                checked = skill.isEnabled,
                                onCheckedChange = { onToggleSkill(skill.id, it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = tokens.accent, checkedTrackColor = tokens.accent.copy(alpha = 0.3f))
                            )
                        }
                    }
                    Text(
                        text = skill.description,
                        fontFamily = tokens.uiFont,
                        fontSize = 12.sp,
                        color = tokens.textMuted
                    )
                }
            }
        }

        if (selectedTab == 4) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "MCP SERVERS (LOCAL & REMOTE HTTP)",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    OutlinedButton(
                        onClick = { showAddMcpDialog = true },
                        shape = shape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("add_mcp_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
                        Spacer(Modifier.width(4.dp))
                        Text("Add MCP URL", fontFamily = tokens.codeFont, fontSize = 11.5.sp, color = tokens.accent)
                    }
                }
            }

            items(agentConfig.mcpServers, key = { it.id }) { srv ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, if (srv.isEnabled) tokens.statusGreen.copy(alpha = 0.55f) else tokens.border, shape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = srv.name,
                                fontFamily = tokens.codeFont,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "${srv.sourceRepo} · ${srv.url}",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.secondaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!srv.isBuiltIn) {
                                TextButton(
                                    onClick = { onTestMcp(srv.id) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Test", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                                }
                                if (srv.id !in setOf("mcp_context7", "mcp_deepwiki_remote")) {
                                    IconButton(onClick = { onDeleteMcp(srv.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete MCP", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            Switch(
                                checked = srv.isEnabled,
                                onCheckedChange = { onToggleMcp(srv.id, it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = tokens.statusGreen, checkedTrackColor = tokens.statusGreen.copy(alpha = 0.3f))
                            )
                        }
                    }
                    Text(
                        text = srv.description,
                        fontFamily = tokens.uiFont,
                        fontSize = 12.sp,
                        color = tokens.textMuted
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = if (srv.isEnabled) tokens.statusGreen else tokens.textMuted, modifier = Modifier.size(13.dp))
                        Text(
                            text = "${srv.lastStatus} · Tools: ${srv.discoveredTools.joinToString(", ").ifBlank { "none yet" }}",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.5.sp,
                            color = tokens.textPrimary
                        )
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Build, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                        Text(
                            text = "PRELOADED TOOLKIT (${AgentSkillsCatalog.builtInTools().size} TOOLS)",
                            fontFamily = tokens.codeFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent
                        )
                    }
                    AgentSkillsCatalog.builtInTools().forEach { tool ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(tokens.surfaceAlt)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tool.name,
                                fontFamily = tokens.codeFont,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.secondaryAccent
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tool.category, fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.accent)
                                Text(tool.description, fontFamily = tokens.uiFont, fontSize = 11.5.sp, color = tokens.textMuted)
                            }
                        }
                    }
                }
            }
        }

        if (selectedTab == 5) {
            item {
                RsiPlaybookSection(
                    agentConfig = agentConfig,
                    rsiState = rsiState,
                    onUpdateConfig = onUpdateConfig,
                    onRefresh = onRefreshRsi,
                    onSaveMarkdown = onSaveRsiMarkdown,
                    onTogglePin = onToggleRsiPin,
                    onDeleteRule = onDeleteRsiRule,
                    onRestoreSnapshot = onRestoreRsiSnapshot,
                    onResetPlaybook = onResetRsiPlaybook,
                    onReflectNow = onReflectRsiNow
                )
            }
        }

        if (selectedTab == 6) {
            item {
                IntelligenceHubSection(
                    agentConfig = agentConfig,
                    nodes = graphNodes,
                    edges = graphEdges,
                    drills = trainerDrills,
                    snapshots = growthSnapshots,
                    subAgentRuns = subAgentRuns,
                    activeWorkers = activeSubAgents,
                    trainerStatus = trainerStatus,
                    onUpdateConfig = onUpdateConfig,
                    onRunDrillNow = onRunTrainerDrill,
                    onTogglePinNode = onToggleGraphNodePin,
                    onDeleteNode = onDeleteGraphNode,
                    onPruneWeakNodes = onPruneIntelligenceGraph,
                    onExportGraph = onExportIntelligenceGraph,
                    onResetIntelligenceDb = onResetIntelligenceDb
                )
            }
        }
    }

    if (showAddSkillDialog) {
        var sName by remember { mutableStateOf("") }
        var sDesc by remember { mutableStateOf("") }
        var sInst by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSkillDialog = false },
            containerColor = tokens.surface,
            title = { Text("Add Custom Skill", fontFamily = tokens.codeFont, color = tokens.accent, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sName, onValueChange = { sName = it }, label = { Text("Skill Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sDesc, onValueChange = { sDesc = it }, label = { Text("Short Description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sInst, onValueChange = { sInst = it }, label = { Text("Agent Instructions for this Skill") }, modifier = Modifier.fillMaxWidth().height(110.dp))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (sName.isNotBlank() && sInst.isNotBlank()) {
                            onAddSkill(sName.trim(), sDesc.trim(), sInst.trim())
                            showAddSkillDialog = false
                            onNotify("Added custom skill: $sName")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background)
                ) { Text("Save Skill") }
            },
            dismissButton = { TextButton(onClick = { showAddSkillDialog = false }) { Text("Cancel", color = tokens.textMuted) } }
        )
    }

    if (showAddMcpDialog) {
        var mName by remember { mutableStateOf("") }
        var mUrl by remember { mutableStateOf("https://") }
        var mAuth by remember { mutableStateOf("") }
        var mDesc by remember { mutableStateOf("") }
        var mError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddMcpDialog = false },
            containerColor = tokens.surface,
            title = { Text("Add Remote HTTP MCP", fontFamily = tokens.codeFont, color = tokens.accent, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = mName, onValueChange = { mName = it; mError = null }, label = { Text("Server Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = mUrl, onValueChange = { mUrl = it; mError = null }, label = { Text("Streamable-HTTP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = mAuth, onValueChange = { mAuth = it }, label = { Text("Optional Authorization Header") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = mDesc, onValueChange = { mDesc = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    mError?.let { errText ->
                        Text(errText, fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedName = mName.trim()
                        val trimmedUrl = mUrl.trim()
                        val uri = runCatching { java.net.URI(trimmedUrl) }.getOrNull()
                        val scheme = uri?.scheme?.lowercase().orEmpty()
                        val host = uri?.host?.lowercase().orEmpty()
                        val err = when {
                            trimmedName.isBlank() -> "Enter a server name."
                            host.isBlank() || (scheme != "https" && scheme != "http") -> "Enter a valid https:// (or localhost http://) URL."
                            host == "169.254.169.254" || host == "metadata.google.internal" -> "Blocked cloud metadata address."
                            scheme == "http" && host != "127.0.0.1" && host != "localhost" -> "Remote MCP servers must use https://."
                            else -> null
                        }
                        if (err != null) {
                            mError = err
                        } else {
                            onAddMcp(trimmedName, trimmedUrl, mAuth.trim(), mDesc.trim())
                            showAddMcpDialog = false
                            onNotify("Added MCP server: $trimmedName")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background)
                ) { Text("Add MCP") }
            },
            dismissButton = { TextButton(onClick = { showAddMcpDialog = false }) { Text("Cancel", color = tokens.textMuted) } }
        )
    }
}

@Composable
private fun AgentToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalRiceTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(tokens.cornerRadius))
            .background(tokens.surfaceAlt)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontFamily = tokens.codeFont, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            Text(subtitle, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(checkedThumbColor = tokens.accent, checkedTrackColor = tokens.accent.copy(alpha = 0.3f))
        )
    }
}
