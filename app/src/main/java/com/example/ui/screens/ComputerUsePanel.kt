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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.computeruse.AccessibilityController
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.computeruse.SafetyDashboardState
import com.example.computeruse.ScreenCaptureState
import com.example.data.local.AgentTaskEntity
import com.example.data.local.ToolExecutionLogEntity
import com.example.ui.theme.LocalRiceTokens
import java.io.File

@Composable
fun ComputerUsePanel(
    safetyDashboard: SafetyDashboardState,
    screenCaptureState: ScreenCaptureState,
    recentTasks: List<AgentTaskEntity>,
    persistedLogs: List<ToolExecutionLogEntity>,
    onStartTask: (String) -> Unit,
    onEmergencyStop: () -> Unit,
    onResolveApproval: (String, Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onStopScreenCapture: () -> Unit,
    onRequestSafFolder: () -> Unit,
    onRemoveSafFolder: (String) -> Unit,
    onStopProcess: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onRefreshDashboard: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var goalInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Status + Emergency Stop Control Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.surface)
                .border(1.dp, if (safetyDashboard.isTaskRunning) tokens.accent else tokens.border, shape)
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
                        text = "COMPUTER USE // CONTROL HUB",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Text(
                        text = if (safetyDashboard.isTaskRunning) {
                            "Running: ${safetyDashboard.activeTaskCurrentAction}"
                        } else if (safetyDashboard.activeWindowPackage.isNotBlank()) {
                            "Active Window: ${safetyDashboard.activeWindowPackage}"
                        } else {
                            "Permission-controlled UI, Screen Vision, SAF Files & Terminal"
                        },
                        fontFamily = tokens.uiFont,
                        fontSize = 11.5.sp,
                        color = if (safetyDashboard.isTaskRunning) tokens.statusGreen else tokens.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefreshDashboard,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("refresh_computer_use_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh status", tint = tokens.accent)
                    }
                    Button(
                        onClick = onEmergencyStop,
                        shape = shape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.statusRed,
                            contentColor = tokens.background
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("computer_use_stop_all_button")
                    ) {
                        Icon(Icons.Default.StopCircle, contentDescription = "Emergency Stop", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("STOP ALL", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (safetyDashboard.isTaskRunning || safetyDashboard.activeTaskGoal.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surfaceAlt)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (safetyDashboard.activeTaskGoal.isNotBlank()) {
                        Text(
                            text = "Goal: ${safetyDashboard.activeTaskGoal}",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                    }
                    if (safetyDashboard.activeTaskReasoning.isNotBlank()) {
                        Text(
                            text = safetyDashboard.activeTaskReasoning,
                            fontFamily = tokens.uiFont,
                            fontSize = 11.sp,
                            color = tokens.textMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusBadge(
                    label = if (safetyDashboard.accessibilityBound) "Accessibility: BOUND" else if (safetyDashboard.accessibilityEnabled) "Accessibility: ENABLED" else "Accessibility: OFF",
                    ok = safetyDashboard.accessibilityBound || safetyDashboard.accessibilityEnabled
                )
                StatusBadge(
                    label = if (safetyDashboard.screenCaptureActive) "Screen Vision: LIVE" else "Screen Vision: OFF",
                    ok = safetyDashboard.screenCaptureActive
                )
                StatusBadge(
                    label = "SAF Roots: ${safetyDashboard.grantedSafFolders.size}",
                    ok = safetyDashboard.grantedSafFolders.isNotEmpty()
                )
                StatusBadge(
                    label = if (safetyDashboard.proxyRunning) "Proxy: ON" else "Proxy: OFF",
                    ok = safetyDashboard.proxyRunning
                )
            }
        }

        // 2. Inline Approval Banner if consequential action awaits confirmation
        safetyDashboard.pendingApproval?.let { pending ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.statusAmber.copy(alpha = 0.14f))
                    .border(1.5.dp, tokens.statusAmber, shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = tokens.statusAmber, modifier = Modifier.size(18.dp))
                    Text(
                        text = "APPROVAL REQUIRED // ${pending.canonicalToolName}",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.statusAmber
                    )
                }
                Text(pending.reason, fontFamily = tokens.uiFont, fontSize = 12.5.sp, color = tokens.textPrimary)
                Text(pending.argsSummary, fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onResolveApproval(pending.id, true) },
                        shape = shape,
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("approve_tool_action_button")
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Approve", fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onResolveApproval(pending.id, false) },
                        shape = shape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("deny_tool_action_button")
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null, tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Deny", fontFamily = tokens.codeFont, fontSize = 12.sp, color = tokens.statusRed)
                    }
                }
            }
        }

        // 3. Autonomous Goal Runner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.surface)
                .border(1.dp, tokens.border, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "AUTONOMOUS GOAL RUNNER",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent
            )
            OutlinedTextField(
                value = goalInput,
                onValueChange = { goalInput = it },
                placeholder = { Text("e.g. Open Chrome and search Android Jetpack Compose docs", fontSize = 12.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("computer_use_goal_input"),
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = tokens.accent,
                    unfocusedBorderColor = tokens.border,
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary
                )
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val quickGoals = listOf(
                    "Check battery, storage & active UI hierarchy",
                    "Open Chrome and search latest Android docs",
                    "List workspace files & SAF folders",
                    "Launch Calculator and verify screen"
                )
                quickGoals.forEach { preset ->
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .border(1.dp, tokens.border, shape)
                            .clickable { goalInput = preset }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(preset, fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.accent)
                    }
                }
            }
            Button(
                onClick = {
                    val g = goalInput.trim()
                    if (g.isNotEmpty()) {
                        onStartTask(g)
                        goalInput = ""
                    }
                },
                enabled = goalInput.isNotBlank() && !safetyDashboard.isTaskRunning,
                shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("run_autonomous_task_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (safetyDashboard.isTaskRunning) "Task Running..." else "Run Autonomous Task",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 4. Permissions, Screen Vision & SAF Roots
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.surface)
                .border(1.dp, tokens.border, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "PERMISSIONS & SENSORS (ONE-TAP SETUP)",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )

            // Accessibility Row
            PermissionRow(
                icon = Icons.Default.AccessibilityNew,
                title = "Accessibility UI Automation",
                subtitle = if (safetyDashboard.accessibilityBound) "Service connected & observing UI" else "Required for tapping, typing, scrolling & inspecting screens",
                isGranted = safetyDashboard.accessibilityBound || safetyDashboard.accessibilityEnabled,
                actionLabel = if (safetyDashboard.accessibilityBound) "Settings" else "Enable",
                actionTag = "grant_accessibility_button",
                onAction = onOpenAccessibilitySettings
            )

            // Screen Capture Row
            PermissionRow(
                icon = Icons.Default.ScreenshotMonitor,
                title = "Screen Capture Vision (MediaProjection)",
                subtitle = if (safetyDashboard.screenCaptureActive) {
                    "Live (${screenCaptureState.lastCaptureWidth}x${screenCaptureState.lastCaptureHeight}, diff ${"%.1f".format(screenCaptureState.lastDiffPercent)}%)"
                } else {
                    "Optional: Android 11+ Accessibility auto-captures screenshots with no popup"
                },
                isGranted = safetyDashboard.screenCaptureActive,
                actionLabel = if (safetyDashboard.screenCaptureActive) "Stop" else "Grant",
                actionTag = "grant_screen_capture_button",
                onAction = if (safetyDashboard.screenCaptureActive) onStopScreenCapture else onRequestScreenCapture
            )

            // Battery Optimization & XOS 12 Survival Row
            val panelContext = LocalContext.current
            val ignoringBattery = remember(safetyDashboard.accessibilityBound, safetyDashboard.screenCaptureActive) {
                AccessibilityController.isIgnoringBatteryOptimizations(panelContext)
            }
            PermissionRow(
                icon = Icons.Default.BatteryChargingFull,
                title = "Keep Alive (Battery / XOS)",
                subtitle = if (ignoringBattery) {
                    "Unrestricted battery set. On Infinix/XOS, also enable Auto-start in Phone Master & lock app in Recents."
                } else {
                    "Prevents XOS/Android from killing Accessibility mid-task. Tap to allow Unrestricted battery."
                },
                isGranted = ignoringBattery,
                actionLabel = if (ignoringBattery) "Settings" else "Fix",
                actionTag = "battery_optimization_button",
                onAction = { AccessibilityController.openBatteryOptimizationSettings(panelContext) }
            )

            // Live Screen Preview Thumbnail
            val captureFile = remember(screenCaptureState.lastCapturePath) {
                screenCaptureState.lastCapturePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
            }
            if (captureFile != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surfaceAlt)
                        .border(1.dp, tokens.border, shape)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Latest Screen Vision Frame (${screenCaptureState.lastCaptureWidth}x${screenCaptureState.lastCaptureHeight})",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        color = tokens.secondaryAccent
                    )
                    AsyncImage(
                        model = captureFile,
                        contentDescription = "Latest captured device screen frame",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(shape)
                    )
                }
            }

            // SAF Folders Section
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Scoped Storage Folders (SAF)", fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                        Text("Grant Downloads/Documents so agent can organize real files", fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted)
                    }
                }
                OutlinedButton(
                    onClick = onRequestSafFolder,
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("grant_saf_folder_button")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Grant Folder", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                }
            }
            if (safetyDashboard.grantedSafFolders.isNotEmpty()) {
                safetyDashboard.grantedSafFolders.forEach { root ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("saf://${root.id}/", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = tokens.statusGreen)
                            Text(root.label, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted)
                        }
                        IconButton(onClick = { onRemoveSafFolder(root.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Revoke folder", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Running Terminal Processes
            if (safetyDashboard.runningProcesses.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Terminal, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                    Text("TERMINAL PROCESSES", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tokens.accent)
                }
                safetyDashboard.runningProcesses.take(6).forEach { proc ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${proc.processId} · ${proc.status}", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                            Text(proc.command, fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (proc.status == "running") {
                            OutlinedButton(onClick = { onStopProcess(proc.processId) }, shape = shape, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                                Text("Kill", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.statusRed)
                            }
                        }
                    }
                }
            }
        }

        // 5. Recent Autonomous Tasks (Room v2)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.surface)
                .border(1.dp, tokens.border, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "TASK MEMORY & CHECKPOINTS (${recentTasks.size})",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            if (recentTasks.isEmpty()) {
                Text(
                    text = "No autonomous Computer Use tasks recorded yet.",
                    fontFamily = tokens.uiFont,
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )
            } else {
                recentTasks.take(8).forEach { task ->
                    val statusCol = when (task.status) {
                        "COMPLETED" -> tokens.statusGreen
                        "RUNNING" -> tokens.accent
                        "STOPPED" -> tokens.statusAmber
                        else -> tokens.statusRed
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(task.status, fontFamily = tokens.codeFont, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = statusCol)
                                Text("Step ${task.currentStep}/${task.maxSteps} · ${task.modelId}", fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.textMuted)
                            }
                            Text(task.goal, fontFamily = tokens.uiFont, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (task.lastAction.isNotBlank()) {
                                Text(task.lastAction, fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.secondaryAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = { onDeleteTask(task.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete task", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // 6. Persisted Audit Tool Logs
        if (persistedLogs.isNotEmpty() || safetyDashboard.recentActions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .border(1.dp, tokens.border, shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "AUDITED TOOL LOGS (${persistedLogs.size})",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
                persistedLogs.take(10).forEach { log ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = log.toolName,
                            fontFamily = tokens.codeFont,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (log.isError) tokens.statusRed else tokens.statusGreen
                        )
                        Text(
                            text = log.resultSummary,
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("${log.durationMs}ms", fontFamily = tokens.codeFont, fontSize = 9.5.sp, color = tokens.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(label: String, ok: Boolean) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val tint = if (ok) tokens.statusGreen else tokens.textMuted
    Box(
        modifier = Modifier
            .clip(shape)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, fontFamily = tokens.codeFont, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tint)
    }
}

@Composable
private fun PermissionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String,
    actionTag: String,
    onAction: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val accent: Color = if (isGranted) tokens.statusGreen else tokens.statusAmber
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surfaceAlt)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Column {
                Text(title, fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Text(subtitle, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted)
            }
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = onAction,
            shape = shape,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag(actionTag)
        ) {
            Text(actionLabel, fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = accent)
        }
    }
}
