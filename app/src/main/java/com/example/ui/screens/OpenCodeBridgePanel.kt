package com.example.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opencode.OpenCodeConnectionStatus
import com.example.opencode.OpenCodePermissionReply
import com.example.opencode.OpenCodePinnedRelease
import com.example.opencode.OpenCodeRuntimeState
import com.example.opencode.RuntimeMode
import com.example.ui.theme.LocalRiceTokens

@Composable
fun OpenCodeBridgePanel(
    state: OpenCodeRuntimeState,
    remoteUrlDraft: String,
    nativeSetupCommand: String,
    prootSetupCommand: String,
    onSelectRuntimeMode: (RuntimeMode) -> Unit,
    onUpdateRemoteUrl: (String) -> Unit,
    onUpdateServerPassword: (String) -> Unit,
    onRefreshTermuxCheck: () -> Unit,
    onRequestSafFolder: () -> Unit,
    onLaunchTermuxServer: () -> Unit,
    onProbeHealth: () -> Unit,
    onCreateSession: () -> Unit,
    onSendTestPrompt: (String) -> Unit,
    onInterruptSession: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshMessages: () -> Unit,
    onRunDeviceTest: (String) -> Unit,
    onRunAllDeviceTests: () -> Unit,
    verificationReportText: String,
    onResolvePermission: (OpenCodePermissionReply) -> Unit,
    onToggleChecklist: (String, Boolean) -> Unit,
    onSyncWorkspace: () -> Unit = {},
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val clipboard = LocalClipboardManager.current
    var passwordInput by remember { mutableStateOf("") }
    var promptInput by remember { mutableStateOf("Create hello.txt in the workspace and read it back.") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Runtime Mode Selector & Stop-Gate Banner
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
                        text = "OPENCODE V2 BRIDGE // ENGINE & SYNC",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Text(
                        text = "Pinned: v${OpenCodePinnedRelease.OPENCODE_VERSION} (${OpenCodePinnedRelease.TERMUX_BIONIC_REPO} ${OpenCodePinnedRelease.TERMUX_BIONIC_BATCH_TAG} · ${OpenCodePinnedRelease.TERMUX_PACKAGE_ARCH})",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        color = tokens.textMuted
                    )
                    Text(
                        text = "SHA-256: ${OpenCodePinnedRelease.TERMUX_PACKAGE_SHA256.take(16)}… · SDK: ${OpenCodePinnedRelease.PINNED_NPM_CLI_PACKAGE}",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.sp,
                        color = tokens.textMuted
                    )
                }
                val statusColor = when (state.status) {
                    OpenCodeConnectionStatus.HEALTHY -> tokens.statusGreen
                    OpenCodeConnectionStatus.CONNECTING,
                    OpenCodeConnectionStatus.LAUNCHING_TERMUX,
                    OpenCodeConnectionStatus.DEGRADED -> tokens.statusAmber
                    OpenCodeConnectionStatus.ERROR -> tokens.statusRed
                    else -> tokens.textMuted
                }
                Text(
                    text = state.status.label.uppercase(),
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = statusColor
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.statusAmber.copy(alpha = 0.12f))
                    .border(1.dp, tokens.statusAmber.copy(alpha = 0.5f), shape)
                    .padding(10.dp)
            ) {
                Text(
                    text = "Select OpenCode Local/Remote to route Chat through OpenCode V2 (v2.3.2) via ArchCode's /v1/llm zero-key & BYOK proxy. Legacy ArchCode Engine stays ready as 1-tap fallback.",
                    fontFamily = tokens.uiFont,
                    fontSize = 11.5.sp,
                    color = tokens.textPrimary
                )
            }

            RuntimeMode.entries.forEach { mode ->
                val selected = state.runtimeMode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(if (selected) tokens.accent.copy(alpha = 0.15f) else tokens.surfaceAlt)
                        .border(1.dp, if (selected) tokens.accent else tokens.border, shape)
                        .clickable { onSelectRuntimeMode(mode) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        contentDescription = mode.label,
                        tint = if (selected) tokens.accent else tokens.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.label,
                            fontFamily = tokens.codeFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) tokens.accent else tokens.textPrimary
                        )
                        Text(
                            text = mode.subtitle,
                            fontFamily = tokens.uiFont,
                            fontSize = 11.sp,
                            color = tokens.textMuted
                        )
                    }
                }
            }
        }

        // Termux Diagnostics, Workspace SAF & Setup Instructions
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
                    text = "ON-DEVICE TERMUX & WORKSPACE",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
                TextButton(
                    onClick = onRefreshTermuxCheck,
                    modifier = Modifier.testTag("refresh_termux_check_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = tokens.accent)
                    Spacer(Modifier.width(4.dp))
                    Text("Check", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                }
            }

            Text(
                text = "Termux: ${if (state.termuxCheck.termuxInstalled) "YES" else "NO"} · RUN_COMMAND: ${if (state.termuxCheck.runCommandPermissionGranted) "GRANTED" else "NOT GRANTED"}",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                color = if (state.termuxCheck.termuxInstalled && state.termuxCheck.runCommandPermissionGranted) tokens.statusGreen else tokens.textPrimary
            )
            Text(
                text = "Workspace (${state.termuxCheck.sharedWorkspacePath}): ${state.sharedWorkspaceDetail}",
                fontFamily = tokens.codeFont,
                fontSize = 10.5.sp,
                color = when (state.sharedWorkspaceAccessible) {
                    true -> tokens.statusGreen
                    false -> tokens.statusAmber
                    null -> tokens.textMuted
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRequestSafFolder,
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("grant_opencode_saf_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.statusGreen)
                    Spacer(Modifier.width(4.dp))
                    Text("Grant SAF Folder", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusGreen)
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(nativeSetupCommand))
                        onNotify("Copied Termux Native Bionic v2.3.2 setup script")
                    },
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("copy_opencode_bionic_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.accent)
                    Spacer(Modifier.width(4.dp))
                    Text("Bionic Script", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(prootSetupCommand))
                        onNotify("Copied PRoot fallback v2.3.2 script")
                    },
                    shape = shape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("copy_opencode_proot_button")
                ) {
                    Text("PRoot", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.secondaryAccent)
                }
            }

            Button(
                onClick = onLaunchTermuxServer,
                shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("launch_termux_opencode_button")
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Launch opencode serve in Termux", fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = onSyncWorkspace,
                shape = shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("sync_opencode_workspace_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.secondaryAccent)
                Spacer(Modifier.width(6.dp))
                Text("Sync opencode.json & AGENTS.md to Workspace", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.secondaryAccent)
            }

            state.workspaceSyncDetail?.let { syncInfo ->
                Text(
                    text = "Workspace Sync: $syncInfo",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.statusGreen
                )
            }
        }

        // Connection, Auth & Manual Protocol Controls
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
                text = "SERVER BRIDGE & MANUAL CONTROLS",
                fontFamily = tokens.codeFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )

            if (state.runtimeMode == RuntimeMode.OPENCODE_REMOTE) {
                OutlinedTextField(
                    value = remoteUrlDraft,
                    onValueChange = onUpdateRemoteUrl,
                    label = { Text("Remote OpenCode V2 URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.accent,
                        unfocusedBorderColor = tokens.border,
                        focusedTextColor = tokens.textPrimary,
                        unfocusedTextColor = tokens.textPrimary
                    )
                )
            } else {
                val cr = state.contractReport
                Text(
                    text = "Endpoint: ${state.baseUrl} · Reported ver: ${cr.reportedServerVersion} · Session: ${state.activeSessionId ?: "none"}",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
                Text(
                    text = "Flavor: ${cr.flavor.label} · ExpLog: ${state.supportsExperimentalLog ?: "unprobed"} (seq=${state.lastLogSequence}) · InterruptInDoc: ${cr.supportsInterrupt}",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.sp,
                    color = tokens.secondaryAccent
                )
            }

            OutlinedTextField(
                value = passwordInput,
                onValueChange = {
                    passwordInput = it
                    onUpdateServerPassword(it)
                },
                label = { Text("OPENCODE_SERVER_PASSWORD (RAM only)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("opencode_password_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = tokens.accent,
                    unfocusedBorderColor = tokens.border,
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onProbeHealth,
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("opencode_probe_health_button")
                ) {
                    Text("Discover V2", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onCreateSession,
                    shape = shape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("opencode_create_session_button")
                ) {
                    Text("New Session", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                }
                OutlinedButton(
                    onClick = onRefreshMessages,
                    shape = shape,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("opencode_fetch_messages_button")
                ) {
                    Text("Msgs", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.secondaryAccent)
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = shape,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("opencode_disconnect_button")
                ) {
                    Text("Close", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                }
            }

            OutlinedTextField(
                value = promptInput,
                onValueChange = { promptInput = it },
                label = { Text("Verification Prompt") },
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = tokens.accent,
                    unfocusedBorderColor = tokens.border,
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onSendTestPrompt(promptInput) },
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("opencode_send_prompt_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Send Prompt", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onInterruptSession,
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.statusRed, contentColor = tokens.background),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("opencode_interrupt_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Interrupt", fontFamily = tokens.codeFont, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            state.lastError?.let { err ->
                Text(
                    text = err,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.statusRed
                )
            }

            if (state.lastAssistantPreview.isNotBlank()) {
                Text(
                    text = state.lastAssistantPreview,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surfaceAlt)
                        .padding(10.dp)
                )
            }
        }

        // Interactive permission.asked handler
        state.pendingPermission?.let { req ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.statusAmber.copy(alpha = 0.14f))
                    .border(1.dp, tokens.statusAmber, shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = tokens.statusAmber, modifier = Modifier.size(16.dp))
                    Text(
                        text = "OPENCODE PERMISSION REQUEST: ${req.summary}",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.statusAmber
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onResolvePermission(OpenCodePermissionReply.ONCE) },
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Allow Once", fontFamily = tokens.codeFont, fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { onResolvePermission(OpenCodePermissionReply.ALWAYS) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Always", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent) }
                    OutlinedButton(
                        onClick = { onResolvePermission(OpenCodePermissionReply.REJECT) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Reject", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusRed) }
                }
            }
        }

        // Phase 1C.2 Live Device Verification Workflow (T1..T8 + Signoff Checklist)
        OpenCodeVerificationSuiteCard(
            state = state,
            verificationReportText = verificationReportText,
            onRunDeviceTest = onRunDeviceTest,
            onRunAllDeviceTests = onRunAllDeviceTests,
            onToggleChecklist = onToggleChecklist,
            onNotify = onNotify
        )

        // Phase 2 Provider Preservation & Sanitized opencode.json Preview
        OpenCodeProviderPreservationCard(
            state = state,
            onNotify = onNotify
        )

        if (state.recentEvents.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .border(1.dp, tokens.border, shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "OPENCODE EVENT LOG (${state.recentEvents.size})",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
                state.recentEvents.take(10).forEach { ev ->
                    Text(
                        text = "${ev.timestamp} [${ev.eventType}] ${ev.summary}",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        color = if (ev.isError) tokens.statusRed else tokens.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
