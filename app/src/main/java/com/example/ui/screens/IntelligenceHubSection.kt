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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.agent.intelligence.GraphEdgeEntity
import com.example.agent.intelligence.GraphNodeEntity
import com.example.agent.intelligence.GraphNodeKind
import com.example.agent.intelligence.GrowthSnapshotEntity
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.agent.intelligence.SubAgentRunEntity
import com.example.agent.intelligence.TrainerDrillEntity
import com.example.agent.intelligence.TrainerRuntimeStatus
import com.example.agent.subagent.ActiveWorkerState
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun IntelligenceHubSection(
    agentConfig: AgentConfig,
    nodes: List<GraphNodeEntity>,
    edges: List<GraphEdgeEntity>,
    drills: List<TrainerDrillEntity>,
    snapshots: List<GrowthSnapshotEntity>,
    subAgentRuns: List<SubAgentRunEntity>,
    activeWorkers: List<ActiveWorkerState>,
    trainerStatus: TrainerRuntimeStatus,
    onUpdateConfig: ((AgentConfig) -> AgentConfig) -> Unit,
    onRunDrillNow: () -> Unit,
    onTogglePinNode: (String) -> Unit,
    onDeleteNode: (String) -> Unit,
    onPruneWeakNodes: () -> Unit,
    onExportGraph: () -> Unit,
    onResetIntelligenceDb: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var selectedKindFilter by remember { mutableStateOf("ALL") }
    var selectedDrillFilter by remember { mutableStateOf("ALL") }
    var inspectedNode by remember { mutableStateOf<GraphNodeEntity?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(trainerStatus.nextDrillAtMs) {
        while (trainerStatus.nextDrillAtMs > 0L) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val metrics = remember(drills, nodes.size, edges.size, trainerStatus.currentTier) {
        ReasoningGraphEngine.computeRollingMetrics(drills, nodes.size, edges.size, trainerStatus.currentTier)
    }

    val filteredNodes = remember(nodes, selectedKindFilter) {
        if (selectedKindFilter == "ALL") nodes else nodes.filter { it.kind == selectedKindFilter }
    }
    val filteredNodeIds = remember(filteredNodes) { filteredNodes.map { it.id }.toSet() }
    val filteredEdges = remember(edges, filteredNodeIds) {
        edges.filter { it.fromNodeId in filteredNodeIds && it.toNodeId in filteredNodeIds }
    }

    val filteredDrills = remember(drills, selectedDrillFilter) {
        when (selectedDrillFilter) {
            "PASS" -> drills.filter { it.outcome == "PASS" || it.outcome == "RECOVERED" }
            "FAIL" -> drills.filter { it.outcome == "FAIL" }
            else -> drills
        }
    }

    val countdownText = remember(trainerStatus.nextDrillAtMs, nowMs, agentConfig.trainerEnabled, trainerStatus.isRunningDrill) {
        when {
            !agentConfig.trainerEnabled -> "Paused"
            trainerStatus.isRunningDrill -> "Running..."
            trainerStatus.nextDrillAtMs <= 0L -> "Scheduled"
            else -> {
                val remSec = ((trainerStatus.nextDrillAtMs - nowMs) / 1000L).coerceAtLeast(0L)
                val min = remSec / 60
                val sec = remSec % 60
                "${min}m ${sec.toString().padStart(2, '0')}s"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Metrics Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IntelStatCard("NODES", "${metrics.nodeCount}", "${metrics.edgeCount} links", tokens.accent, Modifier.weight(1f))
            IntelStatCard("PASS RATE", "${(metrics.rollingPassRate * 100).toInt()}%", "avg ${metrics.avgDrillScore.toInt()}", tokens.statusGreen, Modifier.weight(1f))
            IntelStatCard("TIER", "T${metrics.currentTier}/5", "${(metrics.errorEliminationRate * 100).toInt()}% clean", tokens.statusAmber, Modifier.weight(1f))
        }

        // 2. Trainer + Sub-Agent Controls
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ONLINE TRAINER & ORCHESTRATOR",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Text(
                        text = "Next drill: $countdownText · Today: ${trainerStatus.drillsToday}/${agentConfig.trainerMaxDailyDrills}",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.textMuted
                    )
                }
                if (trainerStatus.isRunningDrill) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = tokens.accent)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surfaceAlt)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = trainerStatus.lastMessage,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = if (trainerStatus.backoffActive) tokens.statusAmber else tokens.textPrimary
                )
            }

            IntelToggleRow(
                title = "Parallel Safe Sub-Agents (Max 3)",
                subtitle = "Delegate read/research/file tasks while main agent focuses on the big picture",
                checked = agentConfig.subAgentsEnabled,
                tag = "toggle_subagents",
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(subAgentsEnabled = enabled) } }
            )
            IntelToggleRow(
                title = "Continuous Online Trainer",
                subtitle = "Fixed-interval sandboxed drills while app is open & online (preempted by user tasks)",
                checked = agentConfig.trainerEnabled,
                tag = "toggle_trainer",
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(trainerEnabled = enabled) } }
            )
            IntelToggleRow(
                title = "Reasoning Graph Hint Injection",
                subtitle = "Inject top-K 1–2 hop graph chains (~280 tok cap) into every task prompt",
                checked = agentConfig.graphInjectionEnabled,
                tag = "toggle_graph_inject",
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(graphInjectionEnabled = enabled) } }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Interval:", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                listOf(5, 10, 15, 30).forEach { mins ->
                    val selected = agentConfig.trainerIntervalMinutes == mins
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(if (selected) tokens.accent.copy(alpha = 0.2f) else tokens.surfaceAlt)
                            .border(1.dp, if (selected) tokens.accent else tokens.border, shape)
                            .clickable { onUpdateConfig { it.copy(trainerIntervalMinutes = mins) } }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${mins}m",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) tokens.accent else tokens.textPrimary
                        )
                    }
                }
            }

            Button(
                onClick = onRunDrillNow,
                enabled = !trainerStatus.isRunningDrill,
                shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("run_trainer_drill_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Run Sandboxed Drill Now", fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 3. Interactive Reasoning & Pattern-Matching Graph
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Hub, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                Text(
                    text = "REASONING GRAPH (${filteredNodes.size} nodes · ${filteredEdges.size} edges)",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val filterItems = listOf("ALL" to "All") + GraphNodeKind.entries.map { it.wire to it.displayLabel }
                filterItems.forEach { (key, label) ->
                    val sel = selectedKindFilter == key
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(if (sel) tokens.accent.copy(alpha = 0.2f) else tokens.surfaceAlt)
                            .border(1.dp, if (sel) tokens.accent else tokens.border, shape)
                            .clickable { selectedKindFilter = key }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontFamily = tokens.codeFont, fontSize = 11.sp, color = if (sel) tokens.accent else tokens.textPrimary)
                    }
                }
            }

            ReasoningGraphCanvas(
                nodes = filteredNodes,
                edges = filteredEdges,
                selectedNodeId = inspectedNode?.id,
                onSelectNode = { node -> inspectedNode = node }
            )
            Text(
                text = "Pinch to zoom, drag to pan, and tap any node to inspect links, win/fail stats, pin, or delete.",
                fontFamily = tokens.uiFont,
                fontSize = 11.sp,
                color = tokens.textMuted
            )
        }

        // 4. Growth Trend Chart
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
                text = "EXPONENTIAL GROWTH TREND",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent
            )
            GrowthTrendChart(snapshots = snapshots)
        }

        // 5. Sub-Agent Workers Monitor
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
                text = "SUB-AGENT WORKERS (${activeWorkers.size} active · ${subAgentRuns.size} logged)",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            if (activeWorkers.isNotEmpty()) {
                activeWorkers.forEach { w ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.accent.copy(alpha = 0.14f))
                            .border(1.dp, tokens.accent.copy(alpha = 0.5f), shape)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.accent)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${w.role} · step ${w.step}", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tokens.accent)
                            Text(w.goal, fontFamily = tokens.uiFont, fontSize = 11.5.sp, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (subAgentRuns.isEmpty() && activeWorkers.isEmpty()) {
                Text(
                    text = "No sub-agent delegations yet. Ask a broad multi-part question and the main agent can fan out up to 3 parallel safe workers.",
                    fontFamily = tokens.uiFont,
                    fontSize = 11.5.sp,
                    color = tokens.textMuted
                )
            } else {
                subAgentRuns.take(8).forEach { run ->
                    val statusColor = when (run.status) {
                        "COMPLETED" -> tokens.statusGreen
                        "RUNNING" -> tokens.accent
                        else -> tokens.statusRed
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${run.role} · ${run.status}", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = statusColor)
                            Text("${run.stepCount}s · ${run.durationMs}ms", fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.textMuted)
                        }
                        Text(run.goal, fontFamily = tokens.uiFont, fontSize = 11.5.sp, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (run.resultSummary.isNotBlank()) {
                            Text(run.resultSummary, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // 6. Trainer Test Ledger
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
                    text = "TRAINER TEST LEDGER (${filteredDrills.size})",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL", "PASS", "FAIL").forEach { flt ->
                        val sel = selectedDrillFilter == flt
                        Text(
                            text = flt,
                            fontFamily = tokens.codeFont,
                            fontSize = 10.5.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            color = if (sel) tokens.accent else tokens.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (sel) tokens.accent.copy(alpha = 0.16f) else tokens.surfaceAlt)
                                .clickable { selectedDrillFilter = flt }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            if (filteredDrills.isEmpty()) {
                Text(
                    text = "Waiting for first drill — tap Run Sandboxed Drill Now or wait for the fixed-interval timer.",
                    fontFamily = tokens.uiFont,
                    fontSize = 11.5.sp,
                    color = tokens.textMuted
                )
            } else {
                val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
                filteredDrills.take(15).forEach { drill ->
                    val oColor = when (drill.outcome) {
                        "PASS" -> tokens.statusGreen
                        "RECOVERED" -> tokens.statusAmber
                        else -> tokens.statusRed
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = "T${drill.tier} · ${drill.outcome} (${drill.score}%)",
                                fontFamily = tokens.codeFont,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = oColor
                            )
                            Text(
                                text = "${fmt.format(Date(drill.createdAtMs))} · +${drill.graphUpdatesCount} graph",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.sp,
                                color = tokens.textMuted
                            )
                        }
                        Text(drill.scenarioTitle, fontFamily = tokens.uiFont, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                        Text(drill.feedbackNote, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // 7. Isolated Intelligence DB Maintenance
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onExportGraph,
                shape = shape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_intel_db_button")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
                Spacer(Modifier.width(4.dp))
                Text("Export", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
            }
            OutlinedButton(
                onClick = onPruneWeakNodes,
                shape = shape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("prune_intel_db_button")
            ) {
                Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.statusAmber)
                Spacer(Modifier.width(4.dp))
                Text("Prune", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusAmber)
            }
            OutlinedButton(
                onClick = { showResetConfirm = true },
                shape = shape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("reset_intel_db_button")
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = "Reset Intelligence DB", modifier = Modifier.size(16.dp), tint = tokens.statusRed)
            }
        }
    }

    inspectedNode?.let { node ->
        val linkedEdges = edges.filter { it.fromNodeId == node.id || it.toNodeId == node.id }
        val nodeById = nodes.associateBy { it.id }
        AlertDialog(
            onDismissRequest = { inspectedNode = null },
            containerColor = tokens.surface,
            title = {
                Text(
                    text = "${node.label} (${node.kind})",
                    fontFamily = tokens.codeFont,
                    fontSize = 14.sp,
                    color = tokens.accent,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(node.detail, fontFamily = tokens.uiFont, fontSize = 12.5.sp, color = tokens.textPrimary)
                    Text(
                        text = "Domain: ${node.domain} · Tier ${node.tier} · Conf ${String.format(Locale.US, "%.2f", node.confidence)} (w=${node.wins} f=${node.fails})",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.secondaryAccent
                    )
                    if (linkedEdges.isNotEmpty()) {
                        Text("Linked Reasoning Chains (${linkedEdges.size}):", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                        linkedEdges.take(6).forEach { e ->
                            val otherId = if (e.fromNodeId == node.id) e.toNodeId else e.fromNodeId
                            val otherLabel = nodeById[otherId]?.label ?: otherId
                            Text(
                                text = "• ${e.relation} (${String.format(Locale.US, "%.2f", e.weight)}) ↔ $otherLabel",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.textPrimary
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            onTogglePinNode(node.id)
                            inspectedNode = node.copy(pinned = !node.pinned)
                        }) {
                            Icon(
                                imageVector = if (node.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                contentDescription = if (node.pinned) "Unpin node" else "Pin node",
                                tint = if (node.pinned) tokens.accent else tokens.textMuted
                            )
                        }
                        if (node.kind != "DOMAIN") {
                            IconButton(onClick = {
                                onDeleteNode(node.id)
                                inspectedNode = null
                            }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete node", tint = tokens.statusRed)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedNode = null }) {
                    Text("Close", fontFamily = tokens.codeFont, color = tokens.accent)
                }
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = tokens.surface,
            title = {
                Text("Reset Intelligence DB?", fontFamily = tokens.codeFont, color = tokens.statusRed, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Clears only trainer drill history, sub-agent logs, and the reasoning graph (re-seeding core nodes). Chats, providers, API keys, and RSI.md are untouched.",
                    fontFamily = tokens.uiFont,
                    color = tokens.textPrimary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetIntelligenceDb()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.statusRed, contentColor = tokens.background)
                ) {
                    Text("Reset DB", fontFamily = tokens.codeFont, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel", fontFamily = tokens.codeFont, color = tokens.textMuted)
                }
            }
        )
    }
}

@Composable
private fun IntelStatCard(
    title: String,
    value: String,
    subtitle: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    Column(
        modifier = modifier
            .clip(shape)
            .background(tokens.surface)
            .border(1.dp, accent.copy(alpha = 0.45f), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontFamily = tokens.codeFont, fontSize = 9.5.sp, color = tokens.textMuted)
        Text(value, fontFamily = tokens.codeFont, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = accent)
        Text(subtitle, fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun IntelToggleRow(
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
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            Text(subtitle, fontFamily = tokens.uiFont, fontSize = 11.sp, color = tokens.textMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.background,
                checkedTrackColor = tokens.accent
            )
        )
    }
}
