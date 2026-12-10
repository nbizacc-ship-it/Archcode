package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ProviderConfigEntity
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import com.example.proxy.ProxyRuntimeState
import com.example.proxy.ProxyStatus
import com.example.ui.theme.LocalRiceTokens
import com.example.ui.widgets.RiceAnimatedWidget
import com.example.ui.widgets.WidgetTelemetry

@Composable
fun ProxyLauncherScreen(
    proxyState: ProxyRuntimeState,
    riceConfig: RiceConfig,
    providers: List<ProviderConfigEntity>,
    totalTokens: Int,
    onStartProxy: () -> Unit,
    onStopProxy: () -> Unit,
    onSyncRepo: () -> Unit,
    onSaveProvider: (ProviderConfigEntity) -> Unit,
    onUpdateRice: ((RiceConfig) -> RiceConfig) -> Unit,
    onOpenChatTab: () -> Unit,
    onOpenRiceTab: () -> Unit,
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(tokens.cornerRadius)

    var editingProvider by remember { mutableStateOf<ProviderConfigEntity?>(null) }
    var externalUrlDraft by remember(riceConfig.externalServerUrl) { mutableStateOf(riceConfig.externalServerUrl) }
    var portDraft by remember(riceConfig.proxyPort) { mutableStateOf(riceConfig.proxyPort.toString()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionGap)
    ) {
        if (riceConfig.showWidgetDock) {
            item {
                RiceAnimatedWidget(
                    widgetId = RiceWidgetId.fromId(riceConfig.activeWidgetId),
                    telemetry = WidgetTelemetry(
                        proxyState = proxyState,
                        isStreaming = false,
                        activeModel = riceConfig.activeModelId,
                        totalTokens = totalTokens,
                        providers = providers
                    ),
                    onClick = onOpenRiceTab
                )
            }
        }

        // HERO: One-Tap Start -> Localhost URL for Chrome
        item {
            val isRunning = proxyState.status == ProxyStatus.RUNNING
            val isSyncing = proxyState.status == ProxyStatus.SYNCING_REPO
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "free-claude-code Launcher",
                            fontFamily = tokens.uiFont,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = proxyState.repoSyncSummary,
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            color = tokens.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onSyncRepo,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Sync repo providers",
                            tint = tokens.accent
                        )
                    }
                }

                // Giant crisp Start / Stop Button
                Button(
                    onClick = {
                        if (isRunning || isSyncing) onStopProxy() else onStartProxy()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("start_proxy_button"),
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRunning) tokens.statusRed else tokens.accent,
                        contentColor = tokens.background
                    )
                ) {
                    Icon(
                        imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when (proxyState.status) {
                            ProxyStatus.STOPPED -> "START LOCALHOST & LOAD REPO"
                            ProxyStatus.SYNCING_REPO -> "LOADING PROVIDERS..."
                            ProxyStatus.RUNNING -> "STOP LOCALHOST SERVER"
                            ProxyStatus.ERROR -> "RETRY START SERVER"
                        },
                        fontFamily = tokens.codeFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                if (proxyState.errorMessage != null) {
                    Text(
                        text = "Error: ${proxyState.errorMessage}",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.5.sp,
                        color = tokens.statusRed
                    )
                }

                // Copy-pastable Localhost Box for Chrome
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.background)
                        .border(
                            1.dp,
                            if (isRunning) tokens.statusGreen.copy(alpha = 0.7f) else tokens.border,
                            shape
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isRunning) "OPEN THIS IN CHROME" else "LOCALHOST TARGET ADDRESS",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isRunning) tokens.statusGreen else tokens.textMuted
                        )
                        Text(
                            text = "POST /v1/messages",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            color = tokens.secondaryAccent
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = proxyState.localUrl,
                            fontFamily = tokens.codeFont,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(proxyState.localUrl))
                                onNotify("Copied ${proxyState.localUrl}")
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("copy_localhost_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy localhost URL",
                                tint = tokens.accent
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(proxyState.localUrl))
                                onNotify("Copied ${proxyState.localUrl} for Chrome")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = shape
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy URL", fontFamily = tokens.codeFont, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                if (!isRunning) onStartProxy()
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(proxyState.localUrl))
                                    context.startActivity(intent)
                                }.onFailure {
                                    onNotify("Copy URL and open in Chrome")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_chrome_button"),
                            shape = shape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.secondaryAccent,
                                contentColor = tokens.background
                            )
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Chrome", fontFamily = tokens.codeFont, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Alternate localhost alias + native chat shortcut
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Alt: ${proxyState.altLocalUrl}",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.5.sp,
                            color = tokens.textMuted,
                            modifier = Modifier.clickable {
                                clipboard.setText(AnnotatedString(proxyState.altLocalUrl))
                                onNotify("Copied ${proxyState.altLocalUrl}")
                            }
                        )
                        Text(
                            text = "Or use Native Chat →",
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent,
                            modifier = Modifier
                                .clickable(onClick = onOpenChatTab)
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Port & External Server / Termux Bridge Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Remote / Termux Server Override",
                            fontFamily = tokens.uiFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Optional: route native chat to an external free-claude-code URL",
                            fontFamily = tokens.uiFont,
                            fontSize = 11.5.sp,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = riceConfig.useExternalServer,
                        onCheckedChange = { checked ->
                            onUpdateRice { it.copy(useExternalServer = checked) }
                        }
                    )
                }

                AnimatedVisibility(visible = riceConfig.useExternalServer) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = externalUrlDraft,
                            onValueChange = {
                                externalUrlDraft = it
                                onUpdateRice { cfg -> cfg.copy(externalServerUrl = it) }
                            },
                            label = { Text("free-claude-code Server URL", fontFamily = tokens.codeFont, fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { v ->
                            portDraft = v.filter { it.isDigit() }.take(5)
                            portDraft.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { p ->
                                onUpdateRice { it.copy(proxyPort = p) }
                            }
                        },
                        label = { Text("Local Port", fontFamily = tokens.codeFont, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.width(120.dp)
                    )
                    OutlinedButton(
                        onClick = {
                            val cmd = "git clone https://github.com/alishahryar1/free-claude-code && cd free-claude-code && uvicorn server:app --port ${riceConfig.proxyPort}"
                            clipboard.setText(AnnotatedString(cmd))
                            onNotify("Copied Termux launch command")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = shape
                    ) {
                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Termux Cmd", fontFamily = tokens.codeFont, fontSize = 11.5.sp)
                    }
                }
            }
        }

        // Section Header: Free Providers from Repo
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "REPO FREE PROVIDERS (${providers.size})",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
                Text(
                    text = "Tap any provider to paste API key",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
        }

        items(providers, key = { it.id }) { provider ->
            val hasKey = when {
                provider.apiFormat == "FIREBASE_AI" ->
                    remember(provider.id) { com.google.firebase.FirebaseApp.getApps(context).isNotEmpty() }
                provider.id == "pollinations" -> true
                provider.id == "ollama" -> false
                else -> provider.apiKey.isNotBlank() && provider.apiKey != "zero-key"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .clickable { editingProvider = provider }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(tokens.surfaceAlt)
                            .border(1.dp, if (hasKey) tokens.statusGreen else tokens.border, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = provider.shortTag,
                            fontFamily = tokens.codeFont,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (hasKey) tokens.statusGreen else tokens.accent
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = provider.name,
                                fontFamily = tokens.uiFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "[${provider.mappedTier}]",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.sp,
                                color = tokens.secondaryAccent
                            )
                        }
                        Text(
                            text = provider.defaultModelId,
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            color = tokens.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (hasKey) Icons.Default.Check else Icons.Default.Key,
                        contentDescription = if (hasKey) "Configured" else "Add API key",
                        tint = if (hasKey) tokens.statusGreen else tokens.statusAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Switch(
                        checked = provider.isEnabled,
                        onCheckedChange = { enabled ->
                            onSaveProvider(provider.copy(isEnabled = enabled))
                        }
                    )
                }
            }
        }

        // Live Request Logs
        if (proxyState.logs.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.surface)
                        .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                        .padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "PROXY LOGS (${proxyState.requestCount} requests)",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    proxyState.logs.take(8).forEach { log ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(log.time, fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.textMuted)
                            Text(
                                log.method,
                                fontFamily = tokens.codeFont,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (log.isError) tokens.statusRed else tokens.secondaryAccent
                            )
                            Text(
                                "${log.path} · ${log.detail}",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.sp,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    editingProvider?.let { target ->
        ProviderKeyDialog(
            provider = target,
            onDismiss = { editingProvider = null },
            onSave = { updated ->
                onSaveProvider(updated)
                editingProvider = null
                onNotify("Saved ${updated.name}")
            }
        )
    }
}

@Composable
private fun ProviderKeyDialog(
    provider: ProviderConfigEntity,
    onDismiss: () -> Unit,
    onSave: (ProviderConfigEntity) -> Unit
) {
    val tokens = LocalRiceTokens.current
    var apiKey by remember { mutableStateOf(provider.apiKey) }
    var baseUrl by remember { mutableStateOf(provider.baseUrl) }
    var defaultModel by remember { mutableStateOf(provider.defaultModelId) }
    var revealKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        title = {
            Text(provider.name, fontFamily = tokens.uiFont, color = tokens.textPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = provider.signupHint,
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.secondaryAccent
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (stored locally)", fontSize = 11.sp) },
                    singleLine = true,
                    visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { revealKey = !revealKey }) {
                            Text(if (revealKey) "Hide" else "Show", fontSize = 10.sp)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    label = { Text("Default Model ID", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Upstream Base URL", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        provider.copy(
                            apiKey = apiKey.trim(),
                            baseUrl = baseUrl.trim(),
                            defaultModelId = defaultModel.trim()
                        )
                    )
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
