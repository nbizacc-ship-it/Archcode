package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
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
import com.example.agent.rsi.RsiRule
import com.example.agent.rsi.RsiRuleKind
import com.example.agent.rsi.RsiSnapshot
import com.example.agent.rsi.RsiState
import com.example.agent.rsi.RsiSyncTarget
import com.example.ui.theme.LocalRiceTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RsiPlaybookSection(
    agentConfig: AgentConfig,
    rsiState: RsiState,
    onUpdateConfig: ((AgentConfig) -> AgentConfig) -> Unit,
    onRefresh: () -> Unit,
    onSaveMarkdown: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteRule: (String) -> Unit,
    onRestoreSnapshot: (Int) -> Unit,
    onResetPlaybook: () -> Unit,
    onReflectNow: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var markdownDraft by remember(rsiState.version, rsiState.markdownContent) {
        mutableStateOf(rsiState.markdownContent)
    }
    var showResetConfirm by remember { mutableStateOf(false) }
    var expandedSnapshotVersion by remember { mutableStateOf<Int?>(null) }

    val tokenCap = agentConfig.rsiTokenCap.coerceIn(200, 1600)
    val usageFraction = (rsiState.tokenEstimate.toFloat() / tokenCap.toFloat()).coerceIn(0f, 1f)
    val barColor = when {
        usageFraction >= 0.90f -> tokens.statusRed
        usageFraction >= 0.70f -> tokens.statusAmber
        else -> tokens.statusGreen
    }
    val syncColor = when (rsiState.syncTarget) {
        RsiSyncTarget.SHARED_AND_SAF, RsiSyncTarget.SHARED_FOLDER -> tokens.statusGreen
        RsiSyncTarget.SAF_MIRROR -> tokens.accent
        RsiSyncTarget.INTERNAL_FALLBACK -> tokens.statusAmber
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Status + Token Budget Card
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
                        text = "RSI PLAYBOOK // RSI.md (v${rsiState.version})",
                        fontFamily = tokens.codeFont,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Text(
                        text = "${rsiState.rules.size} active rules · ${rsiState.syncPathLabel}",
                        fontFamily = tokens.uiFont,
                        fontSize = 11.5.sp,
                        color = tokens.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (rsiState.isReflecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = tokens.accent
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(syncColor.copy(alpha = 0.16f))
                            .border(1.dp, syncColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = rsiState.syncTarget.label,
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = syncColor
                        )
                    }
                }
            }

            // Token budget meter
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Token Budget",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.textMuted
                    )
                    Text(
                        text = "${rsiState.tokenEstimate} / $tokenCap tok",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = barColor
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(tokens.surfaceAlt)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(usageFraction)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor)
                    )
                }
            }

            // Last status banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surfaceAlt)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rsiState.lastError ?: rsiState.lastStatus,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = if (rsiState.lastError != null) tokens.statusRed else tokens.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (rsiState.lastDeltaBadge.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rsiState.lastDeltaBadge,
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.secondaryAccent
                    )
                }
            }

            // Toggles
            RsiToggleRow(
                title = "Enable RSI Memory Injection",
                subtitle = "Inject top-ranked scoped heuristics into every new task prompt",
                checked = agentConfig.rsiEnabled,
                tag = "toggle_rsi_enabled",
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(rsiEnabled = enabled) } }
            )
            RsiToggleRow(
                title = "Reflect After Every Completed Task",
                subtitle = "Async post-task ACE delta reflection (zero reply delay)",
                checked = agentConfig.rsiAutoReflect,
                tag = "toggle_rsi_auto_reflect",
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(rsiAutoReflect = enabled) } }
            )

            // Token cap chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cap:",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
                listOf(400, 600, 900).forEach { cap ->
                    val selected = agentConfig.rsiTokenCap == cap
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(if (selected) tokens.accent.copy(alpha = 0.2f) else tokens.surfaceAlt)
                            .border(1.dp, if (selected) tokens.accent else tokens.border, shape)
                            .clickable { onUpdateConfig { it.copy(rsiTokenCap = cap) } }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${cap}t",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) tokens.accent else tokens.textPrimary
                        )
                    }
                }
            }

            // Quick action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReflectNow,
                    enabled = !rsiState.isReflecting && rsiState.hasLastTrace,
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("rsi_reflect_now_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "Reflect now", modifier = Modifier.size(16.dp), tint = tokens.accent)
                    Spacer(Modifier.width(6.dp))
                    Text("Reflect Now", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                }
                OutlinedButton(
                    onClick = onRefresh,
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("rsi_reload_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload RSI.md", modifier = Modifier.size(16.dp), tint = tokens.textPrimary)
                }
                OutlinedButton(
                    onClick = { showResetConfirm = true },
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("rsi_reset_button")
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = "Reset RSI playbook", modifier = Modifier.size(16.dp), tint = tokens.statusRed)
                }
            }
        }

        // Learned Rules List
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
                text = "LEARNED RULES (${rsiState.rules.size})",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            if (rsiState.rules.isEmpty()) {
                Text(
                    text = "No rules yet. Complete a task and ArchCode will distill reusable heuristics and guardrails automatically.",
                    fontFamily = tokens.uiFont,
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )
            } else {
                rsiState.rules.forEach { rule ->
                    RsiRuleCard(
                        rule = rule,
                        onTogglePin = { onTogglePin(rule.id) },
                        onDelete = { onDeleteRule(rule.id) }
                    )
                }
            }
        }

        // Raw Markdown Editor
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
                    text = "EDIT RAW RSI.md",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
                Button(
                    onClick = { onSaveMarkdown(markdownDraft) },
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("rsi_save_markdown_button")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedTextField(
                value = markdownDraft,
                onValueChange = { markdownDraft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .testTag("rsi_markdown_editor"),
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    color = tokens.textPrimary
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = tokens.accent,
                    unfocusedBorderColor = tokens.border,
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary
                )
            )
            Text(
                text = "Manual plain `- ` bullets are preserved and protected from auto-pruning. Unsafe directives and API keys are automatically scrubbed on save.",
                fontFamily = tokens.uiFont,
                fontSize = 11.sp,
                color = tokens.textMuted
            )
        }

        // Version History & Rollback Ring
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.History, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                Text(
                    text = "VERSION HISTORY (${rsiState.snapshots.size}/20)",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
            }
            if (rsiState.snapshots.isEmpty()) {
                Text(
                    text = "No snapshots recorded yet.",
                    fontFamily = tokens.uiFont,
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )
            } else {
                rsiState.snapshots.forEach { snap ->
                    RsiSnapshotRow(
                        snapshot = snap,
                        isCurrent = snap.version == rsiState.version,
                        expanded = expandedSnapshotVersion == snap.version,
                        onToggleExpand = {
                            expandedSnapshotVersion = if (expandedSnapshotVersion == snap.version) null else snap.version
                        },
                        onRestore = { onRestoreSnapshot(snap.version) }
                    )
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = tokens.surface,
            title = {
                Text("Reset RSI Playbook?", fontFamily = tokens.codeFont, color = tokens.statusRed, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "This replaces the active RSI.md with the starter playbook. Previous versions stay in Version History so you can roll back anytime.",
                    fontFamily = tokens.uiFont,
                    color = tokens.textPrimary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetPlaybook()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.statusRed, contentColor = tokens.background),
                    modifier = Modifier.testTag("rsi_confirm_reset_button")
                ) {
                    Text("Reset", fontFamily = tokens.codeFont, fontWeight = FontWeight.Bold)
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
private fun RsiToggleRow(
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

@Composable
private fun RsiRuleCard(
    rule: RsiRule,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val confColor = when {
        rule.confidence >= 0.80 -> tokens.statusGreen
        rule.confidence >= 0.60 -> tokens.statusAmber
        else -> tokens.statusRed
    }
    val kindColor = if (rule.kind == RsiRuleKind.HEURISTIC) tokens.accent else tokens.secondaryAccent
    val kindLabel = if (rule.kind == RsiRuleKind.HEURISTIC) "DO" else "AVOID"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surfaceAlt)
            .border(1.dp, if (rule.pinned) tokens.accent.copy(alpha = 0.55f) else tokens.border, shape)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "$kindLabel ${rule.id}",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = kindColor
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(confColor.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.2f", rule.confidence),
                        fontFamily = tokens.codeFont,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = confColor
                    )
                }
                Text(
                    text = "w=${rule.wins} f=${rule.fails} · ${rule.scope}",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.sp,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier.testTag("rsi_pin_${rule.id}")
                ) {
                    Icon(
                        imageVector = if (rule.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (rule.pinned) "Unpin ${rule.id}" else "Pin ${rule.id}",
                        tint = if (rule.pinned) tokens.accent else tokens.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("rsi_delete_${rule.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete ${rule.id}",
                        tint = tokens.statusRed,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Text(
            text = rule.text,
            fontFamily = tokens.uiFont,
            fontSize = 12.sp,
            color = tokens.textPrimary,
            modifier = Modifier.padding(end = 6.dp)
        )
    }
}

@Composable
private fun RsiSnapshotRow(
    snapshot: RsiSnapshot,
    isCurrent: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRestore: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val timeText = remember(snapshot.timestampMs) {
        SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(snapshot.timestampMs))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surfaceAlt)
            .border(1.dp, if (isCurrent) tokens.accent.copy(alpha = 0.6f) else tokens.border, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onToggleExpand() },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "v${snapshot.version} · ${snapshot.source}${if (isCurrent) " (current)" else ""}",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isCurrent) tokens.accent else tokens.textPrimary
                )
                Text(
                    text = "$timeText · ${snapshot.deltaSummary} · ${snapshot.tokenEstimate}t · ${snapshot.triggerTaskGoal}",
                    fontFamily = tokens.uiFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!isCurrent) {
                    OutlinedButton(
                        onClick = onRestore,
                        shape = shape,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("rsi_restore_v${snapshot.version}")
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = "Restore v${snapshot.version}", modifier = Modifier.size(15.dp), tint = tokens.accent)
                        Spacer(Modifier.width(4.dp))
                        Text("Restore", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.accent)
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse preview" else "Expand preview",
                    tint = tokens.textMuted,
                    modifier = Modifier.padding(start = 4.dp).size(18.dp)
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.background)
                    .border(1.dp, tokens.border, shape)
                    .padding(8.dp)
            ) {
                Text(
                    text = snapshot.markdownContent.trim(),
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
        }
    }
}
