package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.ProxyModelInfo
import com.example.data.preferences.MessageStyle
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import com.example.opencode.OpenCodeConnectionStatus
import com.example.opencode.OpenCodePermissionReply
import com.example.opencode.OpenCodeRuntimeState
import com.example.opencode.RuntimeMode
import com.example.proxy.ProxyRuntimeState
import com.example.ui.AttachedRepoFile
import com.example.ui.components.MarkdownMessageContent
import com.example.ui.theme.LocalRiceTokens
import com.example.ui.widgets.RiceAnimatedWidget
import com.example.ui.widgets.WidgetTelemetry

@Composable
fun ChatScreen(
    riceConfig: RiceConfig,
    proxyState: ProxyRuntimeState,
    providers: List<ProviderConfigEntity>,
    sessions: List<ChatSessionEntity>,
    activeSessionId: String?,
    messages: List<ChatMessageEntity>,
    totalTokens: Int,
    isStreaming: Boolean,
    streamingText: String,
    streamingThinking: String,
    chatError: String?,
    pendingAttachments: List<AttachedRepoFile>,
    discoveredModels: List<ProxyModelInfo>,
    showModelSheet: Boolean,
    onSetShowModelSheet: (Boolean) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onSelectModel: (String, String) -> Unit,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onDismissError: () -> Unit,
    onOpenRepos: () -> Unit,
    onOpenProxy: () -> Unit,
    onNotify: (String) -> Unit,
    openCodeState: OpenCodeRuntimeState = OpenCodeRuntimeState(),
    onSelectRuntimeMode: (RuntimeMode) -> Unit = {},
    onResolveOpenCodePermission: (OpenCodePermissionReply) -> Unit = {},
    onOpenAgentHub: () -> Unit = {},
    accessibilityReady: Boolean = true,
    onEnableAccessibility: () -> Unit = {}
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val listState = rememberLazyListState()
    var inputText by remember { mutableStateOf("") }

    LaunchedEffect(messages.size, streamingText.length) {
        if (messages.isNotEmpty() || isStreaming) {
            val targetIdx = (messages.size + if (isStreaming) 1 else 0).coerceAtLeast(1) - 1
            listState.animateScrollToItem(targetIdx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .imePadding()
    ) {
        // Session Tabs + Model Switcher Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                sessions.forEach { sess ->
                    val selected = sess.id == activeSessionId
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .background(if (selected) tokens.accent.copy(alpha = 0.16f) else tokens.surface)
                            .border(
                                1.dp,
                                if (selected) tokens.accent else tokens.border,
                                shape
                            )
                            .clickable { onSelectSession(sess.id) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = sess.title.take(18),
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            color = if (selected) tokens.accent else tokens.textMuted,
                            maxLines = 1
                        )
                        if (sessions.size > 1) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Delete session",
                                tint = tokens.textMuted,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clickable { onDeleteSession(sess.id) }
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = onNewSession,
                modifier = Modifier
                    .size(48.dp)
                    .clip(shape)
                    .background(tokens.surface)
                    .border(1.dp, tokens.border, shape)
            ) {
                Icon(Icons.Default.Add, contentDescription = "New session", tint = tokens.accent, modifier = Modifier.size(18.dp))
            }
            var showEngineMenu by remember { mutableStateOf(false) }
            val isOpenCodeActive = openCodeState.runtimeMode != RuntimeMode.LEGACY_ARCHCODE
            val engineTint = when {
                !isOpenCodeActive -> tokens.textMuted
                openCodeState.status == OpenCodeConnectionStatus.HEALTHY -> tokens.statusGreen
                openCodeState.status == OpenCodeConnectionStatus.ERROR -> tokens.statusRed
                else -> tokens.statusAmber
            }
            Box {
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(shape)
                        .background(if (isOpenCodeActive) engineTint.copy(alpha = 0.14f) else tokens.surface)
                        .border(1.dp, engineTint.copy(alpha = 0.7f), shape)
                        .clickable { showEngineMenu = true }
                        .padding(horizontal = 8.dp)
                        .testTag("chat_engine_switcher_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = "Switch agent engine", tint = engineTint, modifier = Modifier.size(15.dp))
                    Text(
                        text = if (isOpenCodeActive) "OC" else "LEGACY",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = engineTint
                    )
                }
                DropdownMenu(
                    expanded = showEngineMenu,
                    onDismissRequest = { showEngineMenu = false }
                ) {
                    RuntimeMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (openCodeState.runtimeMode == mode) "✓ ${mode.label}" else mode.label,
                                    fontFamily = tokens.codeFont,
                                    fontSize = 12.sp
                                )
                            },
                            onClick = {
                                showEngineMenu = false
                                onSelectRuntimeMode(mode)
                                onNotify("Engine: ${mode.label}")
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "OpenCode Bridge & Setup →",
                                fontFamily = tokens.codeFont,
                                fontSize = 12.sp,
                                color = tokens.accent
                            )
                        },
                        onClick = {
                            showEngineMenu = false
                            onOpenAgentHub()
                        }
                    )
                }
            }
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clip(shape)
                    .background(tokens.surface)
                    .border(1.dp, tokens.secondaryAccent.copy(alpha = 0.7f), shape)
                    .clickable { onSetShowModelSheet(true) }
                    .padding(horizontal = 10.dp)
                    .testTag("model_switcher_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = "Switch provider model", tint = tokens.secondaryAccent, modifier = Modifier.size(16.dp))
                Text(
                    text = riceConfig.activeProviderId.uppercase(),
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
            }
        }

        if (riceConfig.showWidgetDock) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                RiceAnimatedWidget(
                    widgetId = RiceWidgetId.fromId(riceConfig.activeWidgetId),
                    telemetry = WidgetTelemetry(
                        proxyState = proxyState,
                        isStreaming = isStreaming,
                        activeModel = riceConfig.activeModelId,
                        totalTokens = totalTokens,
                        providers = providers
                    ),
                    compactPreview = true
                )
            }
        }

        var hideAccBanner by remember { mutableStateOf(false) }
        if (!accessibilityReady && !hideAccBanner) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 3.dp)
                    .clip(shape)
                    .background(tokens.statusAmber.copy(alpha = 0.14f))
                    .border(1.dp, tokens.statusAmber.copy(alpha = 0.65f), shape)
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Enable Accessibility for live taps, Gboard & Send",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onEnableAccessibility,
                    modifier = Modifier.testTag("chat_enable_accessibility_button")
                ) {
                    Text(
                        text = "ENABLE",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.statusAmber
                    )
                }
                IconButton(
                    onClick = { hideAccBanner = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss setup notice", tint = tokens.textMuted, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Messages List or Empty State
        if (messages.isEmpty() && !isStreaming) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "~/free-claude-code",
                        fontFamily = tokens.codeFont,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Text(
                        text = if (openCodeState.runtimeMode != RuntimeMode.LEGACY_ARCHCODE) {
                            "Engine: ${openCodeState.runtimeMode.label} (${openCodeState.status.label}). Workspace files appear live at /preview/."
                        } else {
                            "Ready on your phone — zero tweaking needed. Ask me to open apps, type with Gboard, check Send, check battery, or build live web apps."
                        },
                        fontFamily = tokens.uiFont,
                        fontSize = 13.sp,
                        color = tokens.textMuted
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val quickPrompts = listOf(
                            "Battery & storage" to "Check my phone battery, storage, RAM, and screen state",
                            "Open Chrome" to "Open Chrome and tell me what is on screen",
                            "Gboard demo" to "Open a note app, pop up Gboard, type Hello from ArchCode, and check Send"
                        )
                        quickPrompts.forEach { (label, prompt) ->
                            Text(
                                text = label,
                                fontFamily = tokens.codeFont,
                                fontSize = 11.sp,
                                color = tokens.accent,
                                modifier = Modifier
                                    .clip(shape)
                                    .background(tokens.accent.copy(alpha = 0.12f))
                                    .border(1.dp, tokens.accent.copy(alpha = 0.45f), shape)
                                    .clickable { onSendMessage(prompt) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onOpenProxy) {
                            Text("Provider Keys", fontFamily = tokens.codeFont, fontSize = 11.5.sp)
                        }
                        TextButton(onClick = onOpenRepos) {
                            Text("GitHub Repos", fontFamily = tokens.codeFont, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    ChatBubbleCard(
                        role = msg.role,
                        content = msg.content,
                        thinkingText = msg.thinkingText,
                        modelLabel = msg.modelUsed,
                        onNotify = onNotify
                    )
                }
                if (isStreaming) {
                    item {
                        ChatBubbleCard(
                            role = "assistant",
                            content = streamingText.ifEmpty { "Thinking & routing..." },
                            thinkingText = streamingThinking,
                            modelLabel = riceConfig.activeModelId,
                            isStreaming = true,
                            onNotify = onNotify
                        )
                    }
                }
            }
        }

        // OpenCode Permission Request Inline Prompt
        if (openCodeState.runtimeMode != RuntimeMode.LEGACY_ARCHCODE) {
            openCodeState.pendingPermission?.let { req ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(shape)
                        .background(tokens.statusAmber.copy(alpha = 0.14f))
                        .border(1.dp, tokens.statusAmber, shape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Security, contentDescription = "Permission required", tint = tokens.statusAmber, modifier = Modifier.size(16.dp))
                        Text(
                            text = "OpenCode asks permission: ${req.summary}",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.statusAmber
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onResolveOpenCodePermission(OpenCodePermissionReply.ONCE) },
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chat_perm_allow_once")
                        ) { Text("Allow Once", fontFamily = tokens.codeFont, fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { onResolveOpenCodePermission(OpenCodePermissionReply.ALWAYS) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chat_perm_always")
                        ) { Text("Always", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent) }
                        OutlinedButton(
                            onClick = { onResolveOpenCodePermission(OpenCodePermissionReply.REJECT) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chat_perm_reject")
                        ) { Text("Reject", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusRed) }
                    }
                }
            }
        }

        // Error Banner
        if (chatError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(shape)
                    .background(tokens.statusRed.copy(alpha = 0.14f))
                    .border(1.dp, tokens.statusRed, shape)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = chatError,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.statusRed,
                    modifier = Modifier.weight(1f)
                )
                if (openCodeState.runtimeMode != RuntimeMode.LEGACY_ARCHCODE) {
                    TextButton(onClick = {
                        onSelectRuntimeMode(RuntimeMode.LEGACY_ARCHCODE)
                        onDismissError()
                        onNotify("Switched back to Legacy ArchCode Engine")
                    }) {
                        Text("Use Legacy", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusGreen)
                    }
                    TextButton(onClick = onOpenAgentHub) {
                        Text("OpenCode Hub", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                    }
                } else {
                    TextButton(onClick = {
                        onSelectModel("sandbox_gemini", "gemini-4-hydrogen")
                        onDismissError()
                    }) {
                        Text("Zero-Key AI", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusGreen)
                    }
                    TextButton(onClick = onOpenProxy) {
                        Text("Keys", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
                    }
                }
                IconButton(onClick = onDismissError, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = tokens.statusRed, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Attached Repo Context Chips
        if (pendingAttachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                pendingAttachments.forEach { file ->
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .background(tokens.accent.copy(alpha = 0.15f))
                            .border(1.dp, tokens.accent, shape)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = file.path.substringAfterLast('/'),
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            color = tokens.accent
                        )
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove attachment",
                            tint = tokens.accent,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { onRemoveAttachment(file.path) }
                        )
                    }
                }
            }
        }

        // Quick Slash / Coding Action Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "Explain" to "Explain how this code works step by step:\n",
                "Refactor" to "Refactor this cleanly for performance and readability:\n",
                "Tests" to "Write comprehensive unit tests for:\n",
                "/clear" to "/clear"
            ).forEach { (label, fill) ->
                Text(
                    text = label,
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted,
                    modifier = Modifier
                        .clip(shape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, shape)
                        .clickable {
                            if (fill == "/clear") {
                                onSendMessage("/clear")
                            } else {
                                inputText = fill + inputText
                            }
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }

        // Composer Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    val modeTag = if (openCodeState.runtimeMode != RuntimeMode.LEGACY_ARCHCODE) "OpenCode · " else ""
                    Text(
                        text = "Prompt (${modeTag}${riceConfig.activeModelId.substringAfter("/")})...",
                        fontFamily = tokens.codeFont,
                        fontSize = 12.sp,
                        color = tokens.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                maxLines = 5,
                shape = shape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = tokens.surface,
                    unfocusedContainerColor = tokens.surface,
                    focusedBorderColor = tokens.accent,
                    unfocusedBorderColor = tokens.border,
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("chat_input")
            )
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(shape)
                    .background(if (isStreaming) tokens.statusRed else tokens.accent)
                    .clickable {
                        if (isStreaming) {
                            onStopStreaming()
                        } else if (inputText.isNotBlank()) {
                            val toSend = inputText
                            inputText = ""
                            onSendMessage(toSend)
                        }
                    }
                    .testTag("send_message_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isStreaming) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                    contentDescription = if (isStreaming) "Stop generating" else "Send message",
                    tint = tokens.background
                )
            }
        }
    }

    if (showModelSheet) {
        ModelSwitcherBottomSheet(
            providers = providers,
            discoveredModels = discoveredModels,
            activeProviderId = riceConfig.activeProviderId,
            activeModelId = riceConfig.activeModelId,
            onSelect = { provId, modId ->
                onSelectModel(provId, modId)
                onSetShowModelSheet(false)
            },
            onDismiss = { onSetShowModelSheet(false) }
        )
    }
}

@Composable
private fun ChatBubbleCard(
    role: String,
    content: String,
    thinkingText: String,
    modelLabel: String,
    isStreaming: Boolean = false,
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val isUser = role == "user"
    var showThinking by remember { mutableStateOf(false) }

    val containerBg = when (tokens.messageStyle) {
        MessageStyle.TILED_TERMINAL -> if (isUser) tokens.surfaceAlt else tokens.surface
        MessageStyle.MINIMAL_STREAM -> if (isUser) tokens.surface else tokens.background
        MessageStyle.EDITORIAL_CARD -> if (isUser) tokens.accent.copy(alpha = 0.14f) else tokens.surface
    }
    val borderColor = if (isUser) tokens.accent.copy(alpha = 0.5f) else tokens.border

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerBg)
            .then(
                if (tokens.borderWidth > 0.dp && tokens.messageStyle != MessageStyle.MINIMAL_STREAM) {
                    Modifier.border(tokens.borderWidth, borderColor, shape)
                } else {
                    Modifier
                }
            )
            .padding(tokens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isUser) "YOU" else "${modelLabel.substringAfter("/")} ${if (isStreaming) "●" else ""}",
                fontFamily = tokens.codeFont,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (isUser) tokens.accent else tokens.secondaryAccent
            )
            if (!isUser && !isStreaming) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy response",
                    tint = tokens.textMuted,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable {
                            clipboard.setText(AnnotatedString(content))
                            onNotify("Response copied")
                        }
                )
            }
        }

        if (thinkingText.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(tokens.background)
                    .clickable { showThinking = !showThinking }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Psychology, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(14.dp))
                    Text("Thinking trace", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.textMuted)
                }
                Icon(
                    imageVector = if (showThinking) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle thinking",
                    tint = tokens.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            AnimatedVisibility(visible = showThinking) {
                Text(
                    text = thinkingText,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted,
                    modifier = Modifier.padding(4.dp)
                )
            }
        }

        MarkdownMessageContent(text = content, onCopyCode = onNotify)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSwitcherBottomSheet(
    providers: List<ProviderConfigEntity>,
    discoveredModels: List<ProxyModelInfo>,
    activeProviderId: String,
    activeModelId: String,
    onSelect: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var filter by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Provider & Model Switcher",
                fontFamily = tokens.uiFont,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text("Filter models or providers...", fontFamily = tokens.codeFont, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            LazyColumn(
                modifier = Modifier.height(400.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                providers.filter { it.isEnabled }.forEach { prov ->
                    val models = prov.availableModelsCsv.split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .filter {
                            filter.isBlank() ||
                                it.contains(filter, true) ||
                                prov.name.contains(filter, true) ||
                                prov.shortTag.contains(filter, true) ||
                                (filter.equals("free", ignoreCase = true) && prov.isFreeTier)
                        }

                    if (models.isNotEmpty()) {
                        item(key = "header_${prov.id}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${prov.name} (${prov.shortTag}) · ${models.size}",
                                    fontFamily = tokens.codeFont,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.secondaryAccent
                                )
                                val context = androidx.compose.ui.platform.LocalContext.current
                                val firebaseReady = remember {
                                    runCatching { com.google.firebase.FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
                                }
                                val isZeroKey = prov.id == "pollinations" || (prov.apiFormat == "FIREBASE_AI" && firebaseReady)
                                val ready = isZeroKey || (prov.apiKey.isNotBlank() && prov.apiKey != "zero-key" && prov.id != "ollama")
                                Text(
                                    text = when {
                                        isZeroKey -> "ZERO-KEY READY"
                                        prov.id == "ollama" -> "LOCAL :11434"
                                        ready -> "READY"
                                        else -> "NEEDS KEY"
                                    },
                                    fontFamily = tokens.codeFont,
                                    fontSize = 10.sp,
                                    color = if (ready) tokens.statusGreen else tokens.statusAmber
                                )
                            }
                        }
                        items(models, key = { "${prov.id}_$it" }) { modelId ->
                            val isSelected = prov.id == activeProviderId && modelId == activeModelId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(if (isSelected) tokens.accent.copy(alpha = 0.16f) else tokens.surfaceAlt)
                                    .border(1.dp, if (isSelected) tokens.accent else tokens.border, shape)
                                    .clickable { onSelect(prov.id, modelId) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = modelId,
                                    fontFamily = tokens.codeFont,
                                    fontSize = 12.sp,
                                    color = if (isSelected) tokens.accent else tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Text("ACTIVE", fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
