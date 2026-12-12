package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.preferences.NavDockStyle
import com.example.proxy.ProxyRuntimeState
import com.example.proxy.ProxyStatus
import com.example.ui.theme.LocalRiceTokens

data class NavDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

object AppRoutes {
    const val PROXY = "proxy"
    const val CHAT = "chat"
    const val AGENT = "agent"
    const val REPOS = "repos"
    const val RICE = "rice"

    val destinations = listOf(
        NavDestination(PROXY, "Proxy", Icons.Filled.PowerSettingsNew, Icons.Outlined.PowerSettingsNew, "nav_proxy"),
        NavDestination(CHAT, "Chat", Icons.Filled.Forum, Icons.Outlined.Forum, "nav_chat"),
        NavDestination(AGENT, "Agent", Icons.Filled.Build, Icons.Outlined.Build, "nav_agent"),
        NavDestination(REPOS, "Repos", Icons.Filled.Code, Icons.Outlined.Code, "nav_repos"),
        NavDestination(RICE, "Rice", Icons.Filled.Tune, Icons.Outlined.Tune, "nav_rice")
    )
}

@Composable
fun WaybarStatusStrip(
    proxyState: ProxyRuntimeState,
    activeModel: String,
    totalTokens: Int,
    activeRepoBranch: String,
    onModelClick: () -> Unit,
    onStatusClick: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val cfg = tokens.config
    val shape = RoundedCornerShape(tokens.cornerRadius)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.background)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Brand & Live Status Pill
        val statusColor = when (proxyState.status) {
            ProxyStatus.RUNNING -> tokens.statusGreen
            ProxyStatus.SYNCING_REPO -> tokens.statusAmber
            ProxyStatus.ERROR -> tokens.statusRed
            ProxyStatus.STOPPED -> tokens.textMuted
        }
        Row(
            modifier = Modifier
                .clip(shape)
                .background(tokens.surface)
                .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                .clickable(onClick = onStatusClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Text(
                text = when (proxyState.status) {
                    ProxyStatus.RUNNING -> ":${proxyState.port} ON"
                    ProxyStatus.SYNCING_REPO -> "SYNC..."
                    ProxyStatus.ERROR -> "ERR"
                    ProxyStatus.STOPPED -> "OFFLINE"
                },
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = statusColor
            )
            if (cfg.showWaybarPing && proxyState.lastLatencyMs != null) {
                Text(
                    text = "${proxyState.lastLatencyMs}ms",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
        }

        if (cfg.showWaybarModel) {
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .clickable(onClick = onModelClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = activeModel.substringAfter("/").take(22),
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (cfg.showWaybarTokens) {
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${totalTokens}tok",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.secondaryAccent
                )
            }
        }

        if (cfg.showWaybarBranch) {
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "⎇ $activeRepoBranch",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
        }
    }
}

@Composable
fun AdaptiveBottomDock(
    currentRoute: String,
    onNavigate: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val isFloating = tokens.navStyle == NavDockStyle.FLOATING_DOCK
    val outerModifier = if (isFloating) {
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .background(tokens.surface)
            .navigationBarsPadding()
    }
    val containerShape = if (isFloating) RoundedCornerShape(tokens.cornerRadius + 6.dp) else RoundedCornerShape(0.dp)

    Box(modifier = outerModifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(containerShape)
                .background(tokens.surface)
                .then(
                    if (tokens.borderWidth > 0.dp) {
                        Modifier.border(tokens.borderWidth, tokens.border, containerShape)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppRoutes.destinations.forEach { dest ->
                val selected = currentRoute == dest.route
                val itemShape = RoundedCornerShape(tokens.cornerRadius)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(itemShape)
                        .background(if (selected) tokens.accent.copy(alpha = 0.16f) else tokens.surface)
                        .clickable { onNavigate(dest.route) }
                        .testTag(dest.testTag),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                        contentDescription = dest.label,
                        tint = if (selected) tokens.accent else tokens.textMuted,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = dest.label,
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) tokens.accent else tokens.textMuted
                    )
                }
            }
        }
    }
}

@Composable
fun AdaptiveSideRail(
    currentRoute: String,
    onNavigate: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    NavigationRail(
        containerColor = tokens.surface,
        contentColor = tokens.textPrimary
    ) {
        Spacer(Modifier.height(12.dp))
        AppRoutes.destinations.forEach { dest ->
            val selected = currentRoute == dest.route
            NavigationRailItem(
                selected = selected,
                onClick = { onNavigate(dest.route) },
                modifier = Modifier.testTag(dest.testTag),
                icon = {
                    Icon(
                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                        contentDescription = dest.label,
                        tint = if (selected) tokens.accent else tokens.textMuted
                    )
                },
                label = {
                    Text(
                        text = dest.label,
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = if (selected) tokens.accent else tokens.textMuted
                    )
                }
            )
        }
    }
}

@Composable
fun MarkdownMessageContent(
    text: String,
    onCopyCode: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val segments = parseMarkdownSegments(text)
    val detectedLinks = Regex("""https?://[^\s)\]>'"`]+""").findAll(text)
        .map { it.value.trimEnd('.', ',', ';', '!') }
        .distinct()
        .take(4)
        .toList()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { seg ->
            when (seg) {
                is MarkdownSegment.Prose -> {
                    if (seg.text.isNotBlank()) {
                        Text(
                            text = seg.text.trimEnd(),
                            fontFamily = tokens.uiFont,
                            fontSize = (14f * tokens.fontScale).sp,
                            lineHeight = (20f * tokens.fontScale).sp,
                            color = tokens.textPrimary
                        )
                    }
                }
                is MarkdownSegment.CodeBlock -> {
                    val codeShape = RoundedCornerShape(tokens.cornerRadius)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(codeShape)
                            .background(tokens.background)
                            .border(1.dp, tokens.border, codeShape)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(tokens.surfaceAlt)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = seg.language.ifBlank { "code" },
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.secondaryAccent
                            )
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(seg.code))
                                    onCopyCode("Code copied")
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy code",
                                    tint = tokens.textMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(
                                text = seg.code,
                                fontFamily = tokens.codeFont,
                                fontSize = (12f * tokens.fontScale).sp,
                                lineHeight = (17f * tokens.fontScale).sp,
                                color = tokens.textPrimary
                            )
                        }
                    }
                }
            }
        }
        if (detectedLinks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                detectedLinks.forEach { url ->
                    val isLocal = url.contains("127.0.0.1") || url.contains("localhost")
                    val label = if (isLocal) "Open Local Site (${url.substringAfter("/preview/", "preview")})" else "Open Link"
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(tokens.cornerRadius))
                            .background(tokens.accent.copy(alpha = 0.16f))
                            .border(1.dp, tokens.accent.copy(alpha = 0.7f), RoundedCornerShape(tokens.cornerRadius))
                            .clickable {
                                runCatching { uriHandler.openUri(url) }
                                    .onFailure { onCopyCode("Link: $url") }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = label,
                            tint = tokens.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = label,
                            fontFamily = tokens.codeFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private sealed class MarkdownSegment {
    data class Prose(val text: String) : MarkdownSegment()
    data class CodeBlock(val language: String, val code: String) : MarkdownSegment()
}

private fun parseMarkdownSegments(raw: String): List<MarkdownSegment> {
    val lines = raw.lines()
    val result = mutableListOf<MarkdownSegment>()
    val proseBuf = StringBuilder()
    val codeBuf = StringBuilder()
    var inCode = false
    var lang = ""

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                if (proseBuf.isNotEmpty()) {
                    result.add(MarkdownSegment.Prose(proseBuf.toString()))
                    proseBuf.clear()
                }
                lang = trimmed.removePrefix("```").trim()
                inCode = true
            } else {
                result.add(MarkdownSegment.CodeBlock(lang, codeBuf.toString().trimEnd()))
                codeBuf.clear()
                lang = ""
                inCode = false
            }
        } else if (inCode) {
            codeBuf.append(line).append("\n")
        } else {
            proseBuf.append(line).append("\n")
        }
    }
    if (inCode && codeBuf.isNotEmpty()) {
        result.add(MarkdownSegment.CodeBlock(lang, codeBuf.toString().trimEnd()))
    }
    if (proseBuf.isNotEmpty()) {
        result.add(MarkdownSegment.Prose(proseBuf.toString()))
    }
    return result
}
